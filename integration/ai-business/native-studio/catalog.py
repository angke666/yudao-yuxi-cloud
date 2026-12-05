"""Freeze registered FastAPI operations and generate Yudao menus and exact method permissions."""

import argparse
import json
from pathlib import Path
import re
from urllib.request import urlopen

ROOT = Path(__file__).resolve().parents[2]
if (ROOT.parent / "pom.xml").is_file() and ROOT.name == "integration":
    ROOT = ROOT.parent.parent
CAT = (
    ROOT
    / "yudao-yuxi-cloud/yudao-module-ai-platform/yudao-module-ai-platform-server/src/main/resources/studio-policy.json"
)
SQL = ROOT / "yudao-yuxi-cloud/sql/mysql/ai-platform-native-studio.sql"
PAGES = [
    ("chat", "AI 对话"),
    ("space", "个人工作区"),
    ("agents", "智能体管理"),
    ("prompts", "提示词管理"),
    ("models", "模型供应商"),
    ("schedules", "定时任务"),
    ("integration", "API 集成概览"),
    ("knowledge", "知识库与文档"),
    ("evaluation", "知识评测"),
    ("skills", "技能管理"),
    ("tools", "工具管理"),
    ("mcp", "MCP 连接"),
    ("analytics", "运行概览"),
    ("sessions", "会话管理"),
    ("usage", "模型与 Token 用量"),
    ("feedback", "智能体反馈"),
    ("jobs", "后台作业"),
    ("settings", "引擎配置"),
    ("sandbox", "个人沙箱"),
]


def permissions(path, verb):
    base = path.removeprefix("/api/").strip("/")
    op = "view" if verb == "GET" else "delete" if verb == "DELETE" else "write"

    def grant(*areas, action=None):
        return [area + ":" + (action or op) for area in areas]

    if base == "auth/me" and verb == "GET":
        return grant(*(k for k, _ in PAGES))
    if base in ("system/info", "system/discovery", "system/health", "system/ready") and verb == "GET":
        return grant(*(k for k, _ in PAGES))
    if base == "user/apikey/apps" and verb == "GET":
        return grant("integration")
    if base.startswith("auth/users") or base.startswith("departments"):
        if verb == "GET" and base in ("auth/users/access-options", "departments"):
            return grant("agents", "knowledge", "skills", "integration")
        return []
    if base.startswith(("auth/", "user/apikey")):
        return []
    if base.startswith("dashboard/"):
        if base.startswith("dashboard/sessions") or base in (
            "dashboard/stats/threads",
            "dashboard/stats/agents/sessions",
        ):
            return grant("sessions")
        if base == "dashboard/stats/calls/timeseries":
            return grant("usage")
        return grant("analytics")
    if base.startswith("system/model-providers"):
        if base in ("system/model-providers/models/v2", "system/model-providers/models/status") and verb == "GET":
            return grant("models", "agents", "chat", "knowledge", "evaluation", "schedules")
        return grant("models")
    if base.startswith("system/agent-feedback"):
        return grant("feedback")
    if base.startswith("system/mcp-servers"):
        return grant("mcp")
    if base == "system/skills/delete-batch":
        return grant("skills", action="delete")
    if base.startswith("system/skills") or base.startswith("skills"):
        if base in ("skills/accessible", "skills") and verb == "GET":
            return grant("skills", "agents", "chat")
        return grant("skills")
    if base.startswith("system/tools"):
        if verb == "GET":
            return grant("tools", "agents", "chat")
        return grant("tools")
    if base.startswith("system/resources/"):
        return grant("agents", "knowledge", "skills", action="transfer")
    if base.startswith("system/"):
        return grant("settings")
    if base.startswith("user/sandbox") or base.startswith("user/agent-env"):
        return grant("sandbox")
    if base == "user/message-activity":
        return grant("chat")
    if base == "user/config":
        return grant("chat", "space") if verb == "GET" else grant("space")
    if base.startswith("user/"):
        return []
    if base.startswith("scheduled-tasks"):
        return grant("schedules")
    if base.startswith("background-jobs"):
        return grant("jobs")
    if base.startswith("evaluation/"):
        return grant("evaluation")
    if base == "knowledge/knowledge-bases/accessible" and verb == "GET":
        return grant("knowledge", "evaluation", "agents", "chat")
    if base == "knowledge/knowledge-bases" and verb == "GET":
        return grant("knowledge", "evaluation")
    if base.startswith("knowledge/knowledge-bases/") and verb == "GET" and base.count("/") == 2:
        return grant("knowledge", "evaluation")
    if base.endswith(("/query", "/query-test")) and base.startswith("knowledge/"):
        return grant("knowledge", action="view")
    if base.startswith("knowledge/") or base.startswith("graph/"):
        return grant("knowledge")
    if base.startswith("v1/knowledge/"):
        return grant("knowledge", action="view")
    if base == "agent/{agent_id}/prompt":
        return grant("prompts")
    if base in ("agent", "agent/default", "agent/backends", "v1/agents") and verb == "GET":
        return grant("agents", "chat", "schedules", "prompts")
    if base in ("agent/{agent_id}", "agent/backends/{backend_id}", "v1/agents/{agent_id}") and verb == "GET":
        return grant("agents", "chat", "schedules", "prompts")
    if base.startswith("agent/threads/"):
        return grant("chat")
    if base.startswith("agent/files/") or base.startswith("v1/agents/") or base.startswith("mention"):
        return grant("chat")
    if base == "agent" or base.startswith("agent/"):
        return grant("agents")
    if base.startswith("workspace/knowledge"):
        return grant("knowledge", "space", action="view")
    if base.startswith("workspace") or base.startswith("viewer/"):
        return grant("space")
    if base.startswith("projects"):
        return grant("chat")
    raise ValueError((verb, path))


def generate(spec):
    routes = []
    import ast

    operations = {p: dict(v) for p, v in spec["paths"].items()}
    # First-party web routes intentionally excluded from the public OpenAPI.
    folder = ROOT / "yudao-yuxi-agent-python/backend/yuxi/api/routers/agents"
    for name in ("session_links", "feedback", "references"):
        module = ast.parse((folder / (name + ".py")).read_text())
        for function in module.body:
            for dec in getattr(function, "decorator_list", []):
                if (
                    isinstance(dec, ast.Call)
                    and isinstance(dec.func, ast.Attribute)
                    and dec.func.attr in ("get", "post", "put", "delete", "patch")
                ):
                    operations.setdefault("/api/agent/threads" + ast.literal_eval(dec.args[0]), {})[dec.func.attr] = {}
    for path, resource in operations.items():
        methods = {}
        for verb in resource:
            if verb in ("get", "post", "put", "patch", "delete", "head"):
                methods[verb.upper()] = permissions(path, verb.upper())
        routes.append({"path": path, "methods": methods})
    # Static route segments take precedence over variable segments, as in FastAPI.
    routes.sort(key=lambda r: ([s.startswith("{") for s in r["path"].split("/")], r["path"]))
    data = {"menus": dict(PAGES), "routes": routes}
    CAT.write_text(json.dumps(data, ensure_ascii=False, indent=2) + "\n")
    sql = [
        "-- Apply after the System menu schema. Assign page, action and package grants in Yudao.",
        "START TRANSACTION;",
        """INSERT INTO system_menu(name,permission,type,sort,parent_id,path,icon,component,component_name,keep_alive)
SELECT 'AI 工作台','',1,74,0,'/ai-studio','ep:monitor',NULL,NULL,0 WHERE NOT EXISTS
(SELECT 1 FROM system_menu WHERE parent_id=0 AND path='/ai-studio' AND deleted=0);
SET @studio_root=(SELECT id FROM system_menu WHERE parent_id=0 AND path='/ai-studio' AND deleted=0);""",
    ]
    for i, (key, title) in enumerate(PAGES, 1):
        perm = "ai-platform:studio:" + key
        sql.extend(
            [
                f"""INSERT INTO system_menu(name,permission,type,sort,parent_id,path,icon,component,component_name,keep_alive)
SELECT '{title}','{perm}:view',2,{i},@studio_root,'{key}','ep:grid','ai-platform/studio/index?section={key}','Studio{key.title()}',0
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE parent_id=@studio_root AND path='{key}' AND deleted=0);""",
                f"""UPDATE system_menu SET name='{title}', permission='{perm}:view', sort={i}, component='ai-platform/studio/index?section={key}' WHERE parent_id=@studio_root AND path='{key}' AND (component='ai-platform/studio/index' OR component='ai-platform/studio/index?section={key}') AND deleted=0;
SET @studio_page=(SELECT id FROM system_menu WHERE parent_id=@studio_root AND path='{key}' AND deleted=0);""",
            ]
        )
        for action, label in [("write", "操作"), ("delete", "删除"), ("transfer", "移交所有权")]:
            if not any(any(key + ":" + action in vals for vals in r["methods"].values()) for r in routes):
                continue
            sql.append(f"""INSERT INTO system_menu(name,permission,type,sort,parent_id,path,keep_alive)
SELECT '{title} · {label}','{perm}:{action}',3,1,@studio_page,'',0 WHERE NOT EXISTS
(SELECT 1 FROM system_menu WHERE parent_id=@studio_page AND permission='{perm}:{action}' AND deleted=0);""")
    SQL.write_text("\n".join(sql + ["COMMIT;", ""]))
    print(len(PAGES), "menus", len(routes), "native paths", sum(len(i["methods"]) for i in routes), "operations")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--spec", required=True, help="OpenAPI JSON file or loopback HTTP URL")
    args = parser.parse_args()
    if re.match(r"^http://127\.0\.0\.1:\d+/", args.spec):
        spec = json.load(urlopen(args.spec, timeout=10))
    else:
        spec = json.loads(Path(args.spec).read_text())
    generate(spec)
