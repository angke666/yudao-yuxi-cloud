"""Exercise an isolated Yuxi plane via authenticated Yudao employee routes. Use synthetic fixtures."""

import argparse
import json
import os
import sys
import time
from pathlib import Path
from uuid import uuid4

import httpx

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "creation/acceptance"))
from verify import Staff


def exercise(portal, accounts):
    users = {who: Staff(portal, accounts[who]).http for who in ("a-operator", "a-studio", "a-staff", "b-staff")}

    def api(who, method, path, **params):
        response = users[who].request(method, "/ai-platform/studio/api/" + path, **params)
        if not response.is_success:
            raise AssertionError((method, path, response.status_code, response.text[:240]))
        data = response.json()
        assert not (isinstance(data, dict) and isinstance(data.get("code"), int) and data["code"] != 0), (
            method,
            path,
            data.get("code"),
        )
        return data

    def deny(who, path, method="GET", **kwargs):
        r = users[who].request(method, "/ai-platform/studio/api/" + path, **kwargs)
        assert r.status_code == 403 or r.json().get("code") == 403, (path, r.status_code)

    people = {who: api(who, "GET", "auth/me") for who in ("a-operator", "a-studio", "a-staff")}
    assert [p["role"] for p in people.values()] == ["superadmin", "admin", "user"]
    deny("b-staff", "auth/me")
    deny("a-staff", "dashboard/sessions")
    deny("a-studio", "system/model-providers")
    for who in people:
        deny(who, "user/apikey/")
    assert api("a-studio", "GET", "agent") is not None
    for endpoint in (
        "system/model-providers",
        "scheduled-tasks",
        "user/apikey/apps",
        "knowledge/knowledge-bases",
        "dashboard/sessions",
    ):
        deny("a-studio", endpoint)
    deny("a-studio", "agent", "POST", json={"name": "无创建权限的验收请求"})

    result = {
        "native_roles": {k: v["role"] for k, v in people.items()},
        "other_tenant_denied": True,
        "management_denials": True,
        "single_menu_role": {"view_agents": True, "five_other_domains_denied": True, "create_and_delete_denied": True},
        "reads": {},
    }
    for path in (
        "agent",
        "agent/backends",
        "system/model-providers",
        "dashboard/sessions",
        "dashboard/stats/calls/timeseries?type=tokens",
        "knowledge/knowledge-bases",
        "skills/accessible",
        "system/skills",
        "system/tools",
        "system/mcp-servers",
        "scheduled-tasks",
        "projects",
        "workspace/tree",
        "graph/list",
        "background-jobs",
        "v1/agents/sessions",
        "user/sandbox",
    ):
        try:
            api("a-operator", "GET", path)
            result["reads"][path] = "ok"
        except AssertionError as e:
            result["reads"][path] = str(e)[:175]
    tag = uuid4().hex[:8]
    slug = "review-native-" + tag
    manager = "a-operator"
    staff = "a-staff"
    read_scope = {
        "access_level": "user",
        "department_ids": [],
        "user_uids": [people[manager]["uid"], people[staff]["uid"]],
    }
    manage_scope = {**read_scope, "user_uids": [people[manager]["uid"]]}
    share = {"version": 2, "read_scope": read_scope, "manage_scope": manage_scope}
    cid = "studio-local:qwen3-4b-pilot"
    cfg = {
        "context": {
            "model": cid,
            "system_prompt": "使用中文简洁回答。",
            "tools": [],
            "skills": [],
            "preload_skills": [],
            "knowledges": [],
            "mcps": [],
        }
    }
    api(
        manager,
        "POST",
        "agent",
        json={
            "slug": slug,
            "name": "原生页面验收 " + tag,
            "backend_id": "ChatbotAgent",
            "visibility": "shared",
            "share_config": share,
            "config_json": cfg,
        },
    )
    deny("a-studio", "agent/" + slug, "DELETE")
    cfg["context"]["system_prompt"] = "使用中文简洁回答。"
    api(manager, "PUT", "agent/" + slug, json={"config_json": cfg})
    assert (
        api(manager, "GET", "agent/" + slug)["agent"]["config_json"]["context"]["system_prompt"]
        == cfg["context"]["system_prompt"]
    )
    current = api(manager, "GET", "agent/" + slug + "/prompt")
    edited = api(
        manager,
        "PATCH",
        "agent/" + slug + "/prompt",
        json={"text": "简洁回答，保留用户输入的编号。", "revision": current["revision"]},
    )
    assert api(manager, "GET", "agent/" + slug + "/prompt")["revision"] == edited["revision"]
    stale = users[manager].patch(
        "/ai-platform/studio/api/agent/" + slug + "/prompt", json={"text": "过期修改", "revision": current["revision"]}
    )
    assert stale.status_code == 409
    deny("a-studio", "agent/" + slug + "/prompt")
    rejected = users[manager].put("/ai-platform/studio/api/agent/" + slug, json={"config_json": cfg})
    assert rejected.status_code == 409
    assert api(manager, "GET", "agent/" + slug + "/prompt")["revision"] == edited["revision"]
    result["stale_full_form_denied"] = 409
    result["prompt_conflict"] = 409
    result["prompt_write_read"] = True
    session = api(
        staff,
        "POST",
        "v1/agents/sessions",
        headers={"Idempotency-Key": str(uuid4())},
        json={"agent_id": slug, "title": "双端原生工作台", "input": "请原样回复 NW-915。"},
    )
    sid = session["id"]
    path = "v1/agents/sessions/" + sid
    frame_count = 0
    with users[staff].stream(
        "GET", "/ai-platform/studio/api/" + path + "/events", headers={"Accept": "text/event-stream"}, timeout=120
    ) as stream:
        assert stream.headers.get("content-type", "").startswith("text/event-stream")
        for line in stream.iter_lines():
            if not line.startswith("data:"):
                continue
            data = json.loads(line[5:])
            typ = data.get("type")
            if typ == "agent.session.turn.output_text.delta":
                frame_count += 1
            if typ in ("agent.session.turn.completed", "agent.session.turn.failed", "agent.session.turn.cancelled"):
                break
    turns = api(staff, "GET", path + "/turns")["data"]
    turn = api(staff, "GET", path + "/turns/" + turns[0]["id"])
    assert turn["status"] == "completed" and "NW-915" in json.dumps(turn["yuxi"]["output"], ensure_ascii=False)
    result["native_chat"] = {
        "real_delta_frames": frame_count,
        "usage": {k: turn["yuxi"]["usage"].get(k) for k in ("input_tokens", "output_tokens")},
    }
    kb = api(
        manager,
        "POST",
        "knowledge/knowledge-bases",
        json={
            "name": "原生验收 " + tag,
            "description": "合成制度知识库",
            "kb_type": "milvus",
            "embedding_model_spec": "studio-local:qwen3-embedding-pilot",
            "llm_model_spec": cid,
            "share_config": share,
        },
    )["kb_id"]
    kpath = "knowledge/knowledge-bases/" + kb
    up = api(
        manager,
        "POST",
        "knowledge/files/upload",
        params={"kb_id": kb},
        files={"file": ("policy.md", "# 合成制度\n周五登记窗口编号 NATIVE-814。".encode(), "text/markdown")},
    )
    accepted = api(
        manager,
        "POST",
        kpath + "/documents",
        json={
            "items": [up["file_path"]],
            "params": {"content_hashes": {up["file_path"]: up["content_hash"]}, "auto_index": True},
        },
    )
    deadline = time.monotonic() + 180
    while time.monotonic() < deadline:
        rows = api(manager, "GET", kpath + "/documents")["items"]
        if rows and (rows[0].get("status") == "indexed" or "fail" in str(rows[0].get("status"))):
            break
        time.sleep(1)
    assert rows and rows[0]["status"] == "indexed", rows[0].get("status") if rows else None
    hits = api(staff, "POST", "v1/knowledge/tools/query_kb", json={"kb_id": kb, "query_text": "周五登记窗口编号"})
    assert "NATIVE-814" in json.dumps(hits, ensure_ascii=False)
    origins = users[staff].get(
        "/ai-platform/studio/api/agent/threads/" + sid + "/input-origins",
        params={"input_ids": session["yuxi"]["receipt"]["input_id"]},
    )
    # A page of old messages must be restorable using native web identity, including its hidden routes.
    nav = api(staff, "GET", "agent/threads/" + sid + "/navigation")
    assert origins.status_code == 200 and isinstance(nav, dict)
    result["native_history_web_scope"] = True
    result["knowledge"] = {"upload": True, "indexed": True, "retrieval_found_marker": True}
    failures = {path: value for path, value in result["reads"].items() if value != "ok"}
    assert not failures, failures
    return result


if __name__ == "__main__":
    p = argparse.ArgumentParser()
    p.add_argument("--portal", required=True)
    p.add_argument("--accounts", required=True, type=Path)
    p.add_argument("--out", required=True, type=Path)
    a = p.parse_args()
    result = exercise(a.portal, json.loads(a.accounts.read_text()))
    a.out.write_text(json.dumps(result, ensure_ascii=False, indent=2) + "\n")
    print(result)
