"""Verify the MySQL installation using a disposable Compose project and empty databases."""

import os
import secrets
import subprocess
from pathlib import Path
from uuid import uuid4

HERE = Path(__file__).resolve().parent
SQL = HERE.parents[1] / "sql/mysql"
TABLES = {
    "ai_platform_release",
    "ai_platform_release_engine",
    "ai_platform_run",
    "ai_review_ticket",
    "ai_platform_usage",
    "ai_platform_usage_sync",
    "ai_platform_usage_source",
    "mobile_app_release",
}


def verify():
    project = "ai-install-test-" + uuid4().hex[:12]
    env = {
        **os.environ,
        "MYSQL_DATABASE": "audit_shared",
        "MYSQL_ROOT_PASSWORD": secrets.token_hex(24),
        "MYSQL_USER": "trial",
        "MYSQL_PASSWORD": secrets.token_hex(24),
        "REDIS_PASSWORD": secrets.token_hex(24),
    }
    command = [
        "docker",
        "compose",
        "--env-file",
        str(HERE / ".env.example"),
        "-p",
        project,
        "-f",
        str(HERE / "docker-compose.yml"),
    ]

    def compose(*args, **options):
        return subprocess.run(
            [*command, *args], env=env, text=True, check=True, **options
        )

    def sql(database, query):
        return compose(
            "exec",
            "-T",
            "mysql",
            "sh",
            "-ec",
            'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql -uroot -NB --protocol=tcp --default-character-set=utf8mb4 "$1"',
            "sql",
            database,
            input=query,
            stdout=subprocess.PIPE,
        ).stdout

    def menus(database):
        return sql(
            database,
            """SELECT id,parent_id,name,type,sort,path,IFNULL(component,''),IFNULL(permission,''),status,visible
            FROM system_menu WHERE deleted=0 AND (permission LIKE 'ai-platform:%' OR permission LIKE 'mobile-app:%'
            OR path IN ('/ai-workshop','/ai-studio','/mobile-ops')) ORDER BY id""",
        )

    def grants(database):
        return (
            sql(
                database,
                "SELECT role_id,menu_id,tenant_id FROM system_role_menu WHERE deleted=0 ORDER BY 1,2,3",
            ),
            sql(
                database,
                "SELECT id,menu_ids FROM system_tenant_package WHERE deleted=0 ORDER BY id",
            ),
        )

    def apply(database, scope):
        query = subprocess.check_output(
            ["sh", str(SQL / "ai-platform-install.sh"), scope], text=True
        )
        sql(database, query)

    try:
        compose("up", "-d", "--wait", "--wait-timeout", "150", "mysql")
        shared, system, ai = "audit_shared", "audit_system", "audit_ai"
        assert TABLES <= set(sql(shared, "SHOW TABLES").splitlines())
        installed = menus(shared)
        sql(
            shared,
            "CREATE DATABASE audit_system CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci; "
            "CREATE DATABASE audit_ai CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci",
        )
        sql(system, (SQL / "ruoyi-vue-pro.sql").read_text(encoding="utf-8"))
        original_grants = grants(system)
        for _ in range(2):
            apply(system, "system")
            apply(ai, "ai")
            apply(shared, "all")
            assert menus(shared) == installed == menus(system)
            assert grants(shared) == original_grants == grants(system)
            assert TABLES == set(sql(ai, "SHOW TABLES").splitlines())
            assert TABLES.isdisjoint(sql(system, "SHOW TABLES").splitlines())
        for permission in (
            "ai-platform:usage:query",
            "ai-platform:studio:resources:manage",
            "ai-platform:studio:instance:manage",
            "ai-platform:assistant:use",
            "ai-platform:review:confirm",
        ):
            assert (
                sql(
                    shared,
                    f"SELECT COUNT(*) FROM system_menu WHERE deleted=0 AND permission='{permission}'",
                ).strip()
                == "1"
            )
        assert (
            sql(
                shared,
                "SELECT status FROM system_menu WHERE parent_id=0 AND path='/ai1' AND deleted=0",
            ).strip()
            == "1"
        )
        print(
            f"MySQL {sql(shared, 'SELECT VERSION()').strip()} verified {len(installed.splitlines())} menu rows and {len(TABLES)} tables"
        )
    finally:
        compose("down", "--volumes")


if __name__ == "__main__":
    verify()
