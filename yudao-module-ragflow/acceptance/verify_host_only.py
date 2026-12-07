"""Run the RAGFlow module with Yudao SaaS services and no discoverable Yudao AI service.

Requires Docker, Java, built Gateway and ragflow-server JARs, requests and a local SaaS/RAGFlow
fixture. Creates an empty schema and restricted user on the provided MySQL test container, then
removes both. The original application schema and its grants are not altered.
"""

import argparse
import json
import os
import re
import secrets
import socket
import subprocess
import tempfile
import time
from collections import Counter
from contextlib import ExitStack
from pathlib import Path
from uuid import UUID, uuid4
from zipfile import ZipFile

import requests
from answer_exports import verify_exports
from verify import Portal

CLOUD = Path(__file__).resolve().parents[2]


def docker(*args, data=None, env=None):
    return subprocess.run(
        ["docker", *args],
        input=data,
        capture_output=True,
        text=True,
        check=True,
        env=env,
    ).stdout.strip()


def mysql_admin(name, statement):
    return docker(
        "exec",
        "-i",
        name,
        "sh",
        "-c",
        'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql --default-character-set=utf8mb4 '
        "--batch --skip-column-names -uroot",
        data=statement,
    )


def wait_for(check, description, timeout=90):
    end = time.monotonic() + timeout
    while time.monotonic() < end:
        try:
            if check():
                return
        except (requests.RequestException, subprocess.CalledProcessError):
            pass
        time.sleep(0.6)
    raise RuntimeError("Timed out waiting for " + description)


def stop_process(process):
    if process.poll() is None:
        process.terminate()
        try:
            process.wait(8)
        except subprocess.TimeoutExpired:
            process.kill()
            process.wait()


def fresh_ports():
    with ExitStack() as stack:
        ports = []
        for _ in range(2):
            sock = stack.enter_context(socket.socket())
            sock.bind(("127.0.0.1", 0))
            ports.append(sock.getsockname()[1])
        return ports


def boot(stack, work, label, jar, port, config):
    settings = {
        **config,
        "server.port": port,
        "logging.file.name": str(work / (label + "-app.log")),
    }
    log = stack.enter_context((work / (label + ".log")).open("wb"))
    process = subprocess.Popen(
        ["java", "-Xms96m", "-Xmx384m", "-jar", str(jar)],
        cwd=work,
        stdin=subprocess.DEVNULL,
        stdout=log,
        stderr=log,
        env={**os.environ, "SPRING_APPLICATION_JSON": json.dumps(settings)},
    )
    stack.callback(stop_process, process)

    def ready():
        if process.poll() is not None:
            # Logs remain private. Only copy bounded failure categories into diagnostics.
            text = (work / (label + ".log")).read_text(errors="replace")
            exception = re.findall(
                r"(?:Caused by: )?([a-zA-Z.]+(?:Exception|Error)):", text
            )
            raise RuntimeError(
                f"{label} exited with {process.returncode} ({exception[-1] if exception else 'startup error'})"
            )
        return requests.get(f"http://127.0.0.1:{port}/actuator/health", timeout=2).ok

    return ready


def verify(opts):
    accounts = json.loads(opts.accounts.read_text())
    account = accounts[opts.account]
    all_bindings = json.loads(opts.bindings.read_text())
    binding = all_bindings[str(account["tenantId"])]
    tenants = {str(account["tenantId"])}
    if opts.with_exports:
        tenants.update(
            str(accounts[key]["tenantId"])
            for key in (opts.same_tenant_peer, opts.other_tenant_peer)
        )
    gateway = CLOUD / "yudao-gateway/target/yudao-gateway.jar"
    adapter = CLOUD / "yudao-module-ragflow/target/ragflow-server.jar"
    for jar in (gateway, adapter):
        if not jar.is_file():
            raise RuntimeError("Build the gateway and integration module first")
    with ZipFile(adapter) as package:
        assert not any(
            path.startswith("BOOT-INF/lib/yudao-module-ai-")
            for path in package.namelist()
        )
    container = opts.mysql_container
    unique = uuid4().hex[:12]
    schema = "ai_trial_" + unique
    db_user = "trial_" + unique
    password = secrets.token_hex(24)

    def sql_in_trial(statement):
        return docker(
            "exec",
            "-i",
            "-e",
            "MYSQL_PWD",
            container,
            "mysql",
            "--default-character-set=utf8mb4",
            "--batch",
            "--skip-column-names",
            "-u" + db_user,
            schema,
            data=statement,
            env={**os.environ, "MYSQL_PWD": password},
        )

    sql = (CLOUD / "sql/mysql/ruoyi-vue-pro.sql").read_text()
    menu = re.search(
        r"^CREATE TABLE `system_menu`.*?^\) ENGINE[^\n]*;",
        sql,
        re.MULTILINE | re.DOTALL,
    )
    if menu is None:
        raise RuntimeError("Could not find the host's public system_menu table schema")
    integration = (CLOUD / "sql/mysql/ragflow-integration.sql").read_text()
    with ExitStack() as stack:
        work = (
            opts.logs
            if opts.logs is not None
            else Path(
                stack.enter_context(tempfile.TemporaryDirectory(prefix="saas-ai-core-"))
            )
        )
        work.mkdir(mode=0o700, parents=True, exist_ok=True)
        mysql_admin(container, f"CREATE DATABASE `{schema}` CHARACTER SET utf8mb4;")
        stack.callback(mysql_admin, container, f"DROP DATABASE `{schema}`;")
        mysql_admin(
            container, f"CREATE USER '{db_user}'@'%' IDENTIFIED BY '{password}';"
        )
        stack.callback(mysql_admin, container, f"DROP USER '{db_user}'@'%';")
        mysql_admin(container, f"GRANT ALL ON `{schema}`.* TO '{db_user}'@'%';")
        db_port = docker("port", container, "3306/tcp").rsplit(":", 1)[1]
        sql_in_trial(menu.group() + "\n" + integration)
        sql_in_trial(integration)
        menu_install = (CLOUD / "sql/mysql/ragflow-workspace-menus.sql").read_text()
        sql_in_trial(menu_install)
        sql_in_trial(menu_install)
        menu_paths = sql_in_trial(
            "SELECT m.path FROM system_menu m JOIN system_menu root ON m.parent_id=root.id "
            "WHERE root.path='/ragflow' AND m.type=2 AND m.deleted=0 ORDER BY m.path;"
        ).splitlines()
        assert set(menu_paths) == {
            "assistant",
            "agents",
            "knowledge",
            "workflows",
            "models",
            "studio",
        }
        tables = sql_in_trial("SHOW TABLES;").splitlines()
        assert set(tables) == {
            "ragflow_session",
            "ragflow_turn",
            "ragflow_workflow",
            "system_menu",
        }, tables
        api_port, gate_port = fresh_ports()
        locations = {
            "system-server": opts.system,
            "infra-server": opts.infra,
            "ragflow-server": f"http://127.0.0.1:{api_port}",
        }
        settings = {
            "server.address": "127.0.0.1",
            "spring.cloud.nacos.config.enabled": False,
            "spring.cloud.nacos.config.import-check.enabled": False,
            "spring.cloud.nacos.discovery.enabled": False,
            "spring.cloud.service-registry.auto-registration.enabled": False,
            "spring.boot.admin.client.enabled": False,
            "yudao.security.mock-enable": False,
            "yudao.captcha.enable": False,
            "yudao.websocket.enable": False,
            "yudao.api-encrypt.enable": False,
            "xxl.job.enabled": False,
            "spring.data.redis.host": opts.redis_host,
            "spring.data.redis.port": opts.redis_port,
            "spring.data.redis.password": os.environ.get(
                "YUDAO_TEST_REDIS_PASSWORD", ""
            ),
            "spring.datasource.dynamic.primary": "master",
            "spring.datasource.druid.stat-view-servlet.enabled": False,
            "spring.datasource.dynamic.druid.initial-size": 1,
            "management.endpoints.web.exposure.include": "health",
            "management.health.defaults.enabled": False,
            "logging.level.root": "WARN",
        }
        for name, uri in locations.items():
            prefix = f"spring.cloud.discovery.client.simple.instances.{name}[0]."
            settings[prefix + "uri"] = uri
            settings[prefix + "metadata.version"] = "1.0.0"
        for ds in ("master", "slave"):
            prefix = f"spring.datasource.dynamic.datasource.{ds}."
            settings.update(
                {
                    prefix
                    + "url": f"jdbc:mysql://127.0.0.1:{db_port}/{schema}?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=Asia/Shanghai",
                    prefix + "username": db_user,
                    prefix + "password": password,
                    prefix + "driver-class-name": "com.mysql.cj.jdbc.Driver",
                }
            )
        engine_config = {
            **settings,
            "yudao.ragflow.base-url": opts.engine,
            **{
                f"yudao.ragflow.tenants[{tenant}].{k}": v
                for tenant in tenants
                for k, v in all_bindings[tenant].items()
            },
        }
        adapter_ready = boot(
            stack, work, "integration", adapter, api_port, engine_config
        )
        # The normal grayLb scheme expects Nacos-specific instances. Use Spring's standard
        # lb scheme with the fixed local discovery map while retaining the real auth filters.
        gateway_config = dict(settings)
        for index, (api, service) in enumerate(
            (
                ("system", "system-server"),
                ("infra", "infra-server"),
                ("ragflow", "ragflow-server"),
                ("ai1", "ai-server"),
            )
        ):
            prefix = f"spring.cloud.gateway.server.webflux.routes[{index}]."
            gateway_config[prefix + "id"] = "isolated-" + api
            gateway_config[prefix + "uri"] = "lb://" + service
            gateway_config[prefix + "predicates[0]"] = "Path=/admin-api/" + api + "/**"
        gateway_ready = boot(stack, work, "gateway", gateway, gate_port, gateway_config)
        wait_for(adapter_ready, "isolated adapter")
        wait_for(gateway_ready, "isolated gateway")
        base = f"http://127.0.0.1:{gate_port}/admin-api"
        actor = Portal(base, account)
        legacy = actor.http.get(
            base + "/ai1/workflow/page", params={"pageNo": 1, "pageSize": 1}, timeout=12
        ).json()
        assert legacy.get("code") == 503 and "ai-server" in str(legacy.get("msg")), (
            "Old service unexpectedly available"
        )
        assistants = actor.call("GET", "/ragflow/assistants")
        assert any(item["code"] == opts.assistant for item in assistants)
        session = actor.call(
            "POST",
            "/ragflow/sessions",
            json={
                "assistant": opts.assistant,
                "requestId": str(uuid4()),
                "title": "独立 AI 服务验收",
            },
        )["id"]
        try:
            reply, events, _ = actor.ask(
                session, {"requestId": str(uuid4()), "question": opts.question}
            )
            assert (
                events[0] == "started"
                and events[-1] == "done"
                and events.count("delta") > 1
            )
            assert all(s in reply["answer"] for s in opts.expect) and reply["sources"]
            hist = actor.call("GET", "/ragflow/sessions/" + session + "/messages")
            assert len(hist) == 1 and hist[0]["answer"] == reply["answer"]
            result = {
                "scope": "独立网关和 AI 适配服务。复用已授权的芋道 SaaS 身份、Redis、RAGFlow 与本地模型。",
                "discovery_services": sorted(locations),
                "legacy_ai_route_code": legacy["code"],
                "database_tables": tables,
                "reapplied_schema": True,
                "independent_workspace_routes": [
                    "/ragflow/" + path for path in menu_paths
                ],
                "old_ai_module_in_adapter_jar": False,
                "authenticated_with_saas": True,
                "confirmed_answer_terms": opts.expect,
                "answer_events": dict(Counter(events)),
                "citations_present": True,
                "history_matches": True,
            }
            if opts.with_exports:
                schema_export = (
                    CLOUD / "sql/mysql/ragflow-answer-artifacts.sql"
                ).read_text()
                sql_in_trial(schema_export)
                sql_in_trial(schema_export)
                answered = str(UUID(hist[0]["id"]))
                # Exercise takeover of an interrupted claim and retry after a prior failed render
                # inside this disposable database. No existing application data is modified.
                for fmt, status in (("txt", "rendering"), ("html", "failed")):
                    sql_in_trial(
                        "INSERT INTO eap_answer_artifact(id,tenant_id,owner_id,session_id,turn_id,format,status,lease_until) "
                        + f"SELECT '{uuid4()}',tenant_id,user_id,id,'{answered}','{fmt}','{status}',"
                        + f"TIMESTAMPADD(MINUTE,-1,CURRENT_TIMESTAMP(3)) FROM ragflow_session WHERE id='{UUID(session)}';"
                    )
                local_peer = Portal(base, accounts[opts.same_tenant_peer])
                foreign = Portal(base, accounts[opts.other_tenant_peer])
                result["answer_artifacts"] = verify_exports(
                    actor, local_peer, foreign, session, answered, opts.expect
                )
                count = sql_in_trial(
                    "SELECT count(*) FROM eap_answer_artifact WHERE status='ready';"
                )
                assert count == "5"
                result["answer_artifacts"].update(
                    {
                        "recovered_prior_failed_and_expired_claims": True,
                        "distinct_persisted_files": int(count),
                    }
                )
                notation_turn = str(uuid4())
                # Isolated fixture for document fidelity, separate from the real model answer.
                sql_in_trial(
                    "INSERT INTO ragflow_turn (session_id,id,question,answer,status,sources) VALUES "
                    + f"('{UUID(session)}','{notation_turn}','符号说明','<em>示例</em> & JSON','done','[]');"
                )
                escaped = actor.call(
                    "POST",
                    f"/ragflow/sessions/{session}/messages/{notation_turn}/exports",
                    json={"format": "html"},
                )
                html = actor.http.get(
                    base + "/ragflow/exports/" + escaped["id"] + "/content", timeout=15
                ).content.decode("utf-8")
                assert (
                    "&lt;em&gt;示例&lt;/em&gt;" in html and "<em>示例</em>" not in html
                )
                result["answer_artifacts"][
                    "literal_markup_remains_visible_text_in_html"
                ] = True
                result["database_tables_after_enabling_exports"] = sql_in_trial(
                    "SHOW TABLES;"
                ).splitlines()
        finally:
            ids = sql_in_trial(
                "SELECT agent_id,remote_id FROM ragflow_session WHERE id='"
                + str(UUID(session))
                + "';"
            ).split("\t")
            if len(ids) == 2 and ids[1] != "NULL":
                if not all(re.fullmatch(r"[A-Za-z0-9_-]+", x) for x in ids):
                    raise RuntimeError("Unexpected engine session reference")
                response = requests.delete(
                    opts.engine.rstrip("/")
                    + f"/api/v1/agents/{ids[0]}/sessions/{ids[1]}",
                    headers={"Authorization": "Bearer " + binding["api-key"]},
                    timeout=12,
                )
                assert response.ok and response.json().get("code") == 0, (
                    "Could not retire the temporary engine session"
                )
    return result


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--logs",
        type=Path,
        help="Optional private directory for local startup diagnostics",
    )
    parser.add_argument("--accounts", type=Path, required=True)
    parser.add_argument("--bindings", type=Path, required=True)
    parser.add_argument("--account", default="a-staff")
    parser.add_argument("--assistant", default="guide")
    parser.add_argument(
        "--with-exports",
        action="store_true",
        help="Exercise the private artifact module after the core-only chat check",
    )
    parser.add_argument("--same-tenant-peer", default="a-operator")
    parser.add_argument("--other-tenant-peer", default="b-operator")
    parser.add_argument("--system", default="http://127.0.0.1:18892")
    parser.add_argument("--infra", default="http://127.0.0.1:18896")
    parser.add_argument("--engine", default="http://127.0.0.1:18881")
    parser.add_argument("--redis-host", default="127.0.0.1")
    parser.add_argument("--redis-port", type=int, default=18894)
    parser.add_argument(
        "--mysql-container",
        default="eap-yudao-ragflow-mysql-1",
        help="Authorized local MySQL 8 test container with loopback port mapping",
    )
    parser.add_argument(
        "--question", default="本机构周六补办资料在哪个柜台、几点截止？请查办事指南。"
    )
    parser.add_argument("--expect", action="append")
    parser.add_argument("--result", type=Path)
    options = parser.parse_args()
    options.expect = options.expect or ["银杉柜台", "16:20"]
    output = json.dumps(verify(options), ensure_ascii=False, indent=2)
    if options.result:
        options.result.write_text(output + "\n")
    print(output)
