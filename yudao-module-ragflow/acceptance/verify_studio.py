"""Native studio acceptance using the synthetic accounts provisioned for verify.py."""
import argparse
import json
from pathlib import Path
from uuid import uuid4

from verify import Portal


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--url", default="http://127.0.0.1:18891/admin-api")
    parser.add_argument("--accounts", required=True, type=Path)
    parser.add_argument("--result", type=Path)
    options = parser.parse_args()
    accounts = json.loads(options.accounts.read_text())
    publisher, editor, employee, other = (Portal(options.url, accounts[role]) for role in
                                          ("a-studio", "a-operator", "a-staff", "b-studio"))
    root = "/ragflow/studio/workflows"
    code = "qa-" + uuid4().hex[:10]
    path = root + "/" + code
    title = "原生工作流发布验收"
    draft = publisher.call("POST", root, json={"code": code, "name": title,
                           "description": "本地合成验收", "template": "reply"})
    graph = draft["graph"]
    reply = next(node for node in graph["nodes"] if node["kind"] == "Message")
    reply["fields"]["text"] = "已受理：{sys.query}"

    def save(revision, expected=0):
        return publisher.call("PUT", path, expected, json={"name": title, "description": "本地合成验收",
                              "revision": revision, "graph": graph})

    def preview(revision, question):
        return publisher.call("POST", path + "/test", json={"revision": revision, "question": question})

    def publish(revision):
        return publisher.call("POST", path + "/publish", json={"revision": revision})

    def run(question):
        return employee.call("POST", "/ragflow/workflows/" + code + "/run", json={"question": question})["answer"]

    v1 = save(draft["workflow"]["revision"])["workflow"]["revision"]
    save(draft["workflow"]["revision"], 409)
    other.call("GET", path, 404)
    employee.call("GET", path, 403)
    editor.call("POST", path + "/publish", 403, json={"revision": v1})
    assert code not in [row["code"] for row in employee.call("GET", "/ragflow/workflows")]
    assert "已受理：凭条" in preview(v1, "凭条")["answer"]
    publish(v1)
    assert "已受理：凭条" in run("凭条")

    reply["fields"]["text"] = "退款回访：{sys.query}"
    graph["nodes"].extend([
        {"id": "Switch:Route", "kind": "Switch", "name": "意图分流", "x": 280, "y": 130,
         "fields": {"contains": "退款"}},
        {"id": "Message:Help", "kind": "Message", "name": "普通咨询", "x": 560, "y": 260,
         "fields": {"text": "普通咨询：{sys.query}"}},
    ])
    graph["edges"] = [{"source": "begin", "target": "Switch:Route", "port": "next"},
                      {"source": "Switch:Route", "target": reply["id"], "port": "yes"},
                      {"source": "Switch:Route", "target": "Message:Help", "port": "no"}]
    v2 = save(v1)["workflow"]["revision"]
    assert "退款回访：申请退款" in preview(v2, "申请退款")["answer"]
    assert "普通咨询：查进度" in preview(v2, "查进度")["answer"]
    assert "已受理：申请退款" in run("申请退款")
    publish(v2)
    publish(v2)  # repeat the acknowledgement without another release
    assert "退款回访：申请退款" in run("申请退款")
    assert "普通咨询：查进度" in run("查进度")
    assert code not in [row["code"] for row in other.call("GET", "/ragflow/workflows")]
    result = {"code": code, "current_revision": v2, "both_engine_branches": True,
              "draft_did_not_change_published_version": True, "stale_edit_rejected": True,
              "cross_tenant_draft_hidden": True, "edit_does_not_grant_publish": True}
    if options.result:
        options.result.write_text(json.dumps(result, ensure_ascii=False, indent=2) + "\n")
    print(json.dumps(result, ensure_ascii=False))


if __name__ == "__main__":
    main()
