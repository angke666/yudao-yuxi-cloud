"""Exercise the local two-tenant fixture through the real Yudao gateway. Requires requests."""
import argparse
import json
import time
from pathlib import Path
from uuid import uuid4

import requests


def checked(response, expected=0):
    response.raise_for_status()
    value = response.json()
    if value.get("code") != expected:
        raise RuntimeError(f"{response.request.method} {response.request.path_url}: "
                           f"expected {expected}, got {value.get('code')} {value.get('msg')}")
    return value.get("data")


class Portal:
    def __init__(self, base, account):
        self.base = base.rstrip("/")
        self.http = requests.Session()
        tenant = checked(self.http.get(self.base + "/system/tenant/get-id-by-name",
                                       params={"name": account["tenant"]}, timeout=8))
        assert tenant == account["tenantId"]
        self.http.headers["tenant-id"] = str(tenant)
        auth = self.call("POST", "/system/auth/login", json={
            "username": account["username"], "password": account["password"]})
        self.http.headers["Authorization"] = "Bearer " + auth["accessToken"]

    def call(self, method, path, expected=0, **kwargs):
        return checked(self.http.request(method, self.base + path, timeout=40, **kwargs), expected)

    def ask(self, sid, body):
        started = time.monotonic()
        events = []
        answer = None
        events_at = {}
        with self.http.post(self.base + f"/ragflow/sessions/{sid}/messages", json=body, stream=True,
                            headers={"Accept": "text/event-stream"}, timeout=160) as response:
            if not response.headers.get("Content-Type", "").startswith("text/event-stream"):
                checked(response)
                raise RuntimeError("Expected SSE")
            name = ""
            for raw in response.iter_lines(chunk_size=1):
                line = raw.decode()
                if line.startswith("event:"):
                    name = line[6:].strip()
                elif line.startswith("data:"):
                    value = json.loads(line[5:])
                    events.append(name)
                    events_at.setdefault(name, round(time.monotonic() - started, 3))
                    if name == "failure":
                        raise RuntimeError(value["message"])
                    if name == "done":
                        answer = value
        assert answer and answer["status"] == "done"
        return answer, events, events_at


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--url", default="http://127.0.0.1:18891/admin-api")
    parser.add_argument("--accounts", type=Path, required=True)
    parser.add_argument("--result", type=Path)
    args = parser.parse_args()
    accounts = json.loads(args.accounts.read_text())
    evidence = {}
    checked(requests.get(args.url + "/ragflow/assistants", headers={"tenant-id": str(accounts["a-operator"]["tenantId"])},
                         timeout=10), 401)
    users = {k: Portal(args.url, accounts[k]) for k in ("a-operator", "a-staff", "b-operator")}
    staff = users["a-staff"]
    staff.call("GET", "/ragflow/documents", 403)
    evidence["anonymous_and_readonly_permissions"] = "passed"
    expected = {"a-operator": ("银杉柜台", "16:20", "QX-4729"), "b-operator": ("枫林柜台", "14:35", "SH-8361")}
    sessions = {}
    doc_ids = {}
    for side, facts in expected.items():
        actor = users[side]
        assistants = actor.call("GET", "/ragflow/assistants")
        guide = next(a for a in assistants if a["code"] == "guide")
        body = {"requestId": str(uuid4()), "title": "周六受理 · 网关联调", "assistant": guide["code"]}
        sid = actor.call("POST", "/ragflow/sessions", json=body)["id"]
        assert actor.call("POST", "/ragflow/sessions", json=body)["id"] == sid
        sessions[side] = sid
        prompt = {"requestId": str(uuid4()), "question": "本机构周六补办资料在哪个柜台、几点截止、受理口令是什么？请查办事指南并给出来源。"}
        answer, events, timings = actor.ask(sid, prompt)
        assert all(x in answer["answer"] for x in facts), side + ": three expected facts missing"
        assert "delta" in events and events[0] == "started" and events[-1] == "done"
        source = next(s for s in answer["sources"] if s["name"] == "服务站受理说明.md")
        doc_ids[side] = source["documentId"]
        replay, retry_events, _ = actor.ask(sid, prompt)
        assert replay == answer and retry_events == ["done"]
        history = actor.call("GET", f"/ragflow/sessions/{sid}/messages")
        assert len(history) == 1 and history[0] == answer
        evidence[side] = {"three_facts": True, "answer": answer["answer"], "source": source["name"],
                          "delta_frames": events.count("delta"), "seconds_to_event": timings, "idempotent": True}
    for other in (staff, users["b-operator"]):
        other.call("GET", f"/ragflow/sessions/{sessions['a-operator']}/messages", 404)
        assert sessions["a-operator"] not in [v["id"] for v in other.call("GET", "/ragflow/sessions")]
    a = users["a-operator"]
    a.call("GET", "/ragflow/documents/" + doc_ids["b-operator"] + "/file", 404)
    evidence["other_account_history_and_foreign_source"] = "passed"
    if any(v["code"] == "memory-example" for v in a.call("GET", "/ragflow/assistants")):
        label = "回访验收" + uuid4().hex[:6]
        secret = "CALL-" + uuid4().hex[:10]
        def new_memory_turn(person, question):
            sid = person.call("POST", "/ragflow/sessions", json={"requestId": str(uuid4()),
                              "title": label, "assistant": "memory-example"})["id"]
            answer, _, _ = person.ask(sid, {"requestId": str(uuid4()), "question": question})
            return answer["answer"]
        new_memory_turn(a, f"{label}，我希望工作日下午回电，回访标记为 {secret}。")
        recall = f"{label}，请查我登记的回电时间偏好和回访标记。"
        # 索引异步完成。用同一登录身份在另一个新会话取回事实。
        for _ in range(4):
            if secret in new_memory_turn(a, recall):
                break
            time.sleep(1)
        else:
            raise RuntimeError("The same business user could not recall the sample in a new session")
        assert secret not in new_memory_turn(staff, recall)
        evidence["memory"] = {"owner_recalls_in_new_session": True, "other_user_recalls_marker": False}
    marker = uuid4().hex[:8]
    filename = f"联调验收-{marker}.md"
    content = f"# 合成客服说明\n\n本次资料验收编号为 {marker}。".encode()
    doc = a.call("POST", "/ragflow/documents", files={"file": (filename, content, "text/markdown")})
    a.call("POST", f"/ragflow/documents/{doc['id']}/parse")
    for _ in range(50):
        page = a.call("GET", "/ragflow/documents", params={"page": 1, "size": 100})
        match = next((v for v in page["items"] if v["id"] == doc["id"]), None)
        if match and match["progress"] >= 1 and match["chunks"] > 0:
            break
        time.sleep(1)
    else:
        raise RuntimeError("Uploaded fixture was not indexed")
    file = a.http.get(a.base + f"/ragflow/documents/{doc['id']}/file", timeout=15)
    assert file.content == content
    evidence["upload_parse_download"] = {"filename": filename, "chunks": match["chunks"], "bytes_match": True}
    if args.result:
        args.result.write_text(json.dumps(evidence, ensure_ascii=False, indent=2) + "\n")
    print(json.dumps(evidence, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
