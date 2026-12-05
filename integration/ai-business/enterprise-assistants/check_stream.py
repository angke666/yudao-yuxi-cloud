"""Verify incremental employee replies, resume, and scope on an authenticated gateway."""
import argparse
import json
import sys
from pathlib import Path
from uuid import uuid4

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "creation/acceptance"))
from verify import Staff


def events(client, path, cursor=None):
    with client.stream("POST", path + "/events", json={"cursor": cursor}) as response:
        assert response.status_code == 200 and response.headers["content-type"].startswith("text/event-stream")
        event = position = ""
        for line in response.iter_lines():
            if line.startswith("id:"):
                position = line[3:].strip()
            elif line.startswith("event:"):
                event = line[6:].strip()
            elif line.startswith("data:"):
                yield event, position, json.loads(line[5:])
            elif not line:
                event = position = ""


def check(base, accounts):
    actors = {code: Staff(base, accounts[code]).http for code in ("a-staff", "a-studio", "a-operator", "b-staff")}
    employee = actors["a-staff"]
    root = "/ai-platform/assistants/support/sessions"
    result = employee.post(root, headers={"Idempotency-Key": str(uuid4())}, json={
        "text": "请用三句话回答企业售后服务编号，并说明没有依据时该怎么处理。", "model": "standard"
    }).json()
    assert result["code"] == 0
    path = root + "/" + result["data"]["id"]
    pieces = {}
    seen = set()
    first = events(employee, path)
    try:
        for event, position, data in first:
            if event == "delta" and data["text"]:
                pieces[data["id"]] = data["text"]
                seen.add(position)
                cursor = position
                break
        else:
            raise AssertionError("Missing first text increment")
    finally:
        first.close()

    stream = events(employee, path, cursor)
    try:
        for event, position, data in stream:
            if event == "delta":
                assert position not in seen
                seen.add(position)
                pieces[data["id"]] = pieces.get(data["id"], "") + data["text"]
            if event == "snapshot" and data["status"] == "completed":
                break
        else:
            raise AssertionError("Missing completed snapshot")
    finally:
        stream.close()
    history = employee.get(path).json()["data"]
    assert len(seen) > 1
    assert all(pieces[m["id"]] == m["text"] for m in history["messages"] if m["role"] == "assistant")
    assert any("AC-731" in m["text"] for m in history["messages"] if m["role"] == "assistant")
    assert employee.post(path + "/events", json={"cursor": "1"}).json()["code"] == 422
    for user, expected in (("a-studio", 404), ("b-staff", 404), ("a-operator", 403)):
        assert actors[user].post(path + "/events", json={}).json()["code"] == expected
        assert actors[user].post(path + "/approval", headers={"Idempotency-Key": str(uuid4())},
                                json={"turnId": "x", "waitpointId": "y", "decisions": []}).json()["code"] == expected
    assert employee.post(path.replace("/support/", "/helpdesk/") + "/events", json={}).json()["code"] == 404
    print(json.dumps({"incremental_frames": len(seen), "resume_matches_history": True, "isolation": "passed"}))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--portal", required=True)
    parser.add_argument("--accounts", type=Path, required=True)
    args = parser.parse_args()
    check(args.portal, json.loads(args.accounts.read_text()))
