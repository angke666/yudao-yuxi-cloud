"""Exercise cross-session memory and optional delegation under fresh synthetic APP identities."""
import argparse
from pathlib import Path
import time
from uuid import uuid4

import httpx


def start(client, agent, prompt):
    response = client.post("sessions", headers={"Idempotency-Key": str(uuid4())},
                           json={"agent_id": agent, "title": "业务 Agent 验收", "input": prompt})
    response.raise_for_status()
    return "sessions/" + response.json()["id"]


def get(client, path):
    response = client.get(path)
    response.raise_for_status()
    return response.json()


def wait(client, path):
    deadline = time.monotonic() + 180
    while time.monotonic() < deadline:
        state = get(client, path)["status"]
        if state == "completed":
            return get(client, path + "/items?limit=100")["data"]
        if state in ("failed", "requires_action", "cancelled"):
            raise AssertionError(f"Unexpected session status {state}")
        time.sleep(0.6)
    raise AssertionError("Session did not complete before deadline")


def assistant_text(items):
    return " ".join(part["text"] for item in items if item.get("role") == "assistant"
                    for part in item["content"] if part.get("type") == "output_text")


def verify(args):
    marker = uuid4().hex[:12].upper()
    headers = {"Authorization": "Bearer " + args.app_key_file.read_text().strip(),
               "X-End-User-Id": "verify-memory-" + uuid4().hex}
    with httpx.Client(base_url=args.url.rstrip("/") + "/api/v1/agents/", headers=headers,
                      timeout=45, trust_env=False) as client:
        items = wait(client, start(client, args.agent, f"请记住长期偏好：我的个人工单代称为 {marker}。请使用 remember_memory 保存。"))
        assert any(i.get("name") == "remember_memory" for i in items if i["type"] == "function_call")
        question = "我的个人工单代称是什么？只根据个人记忆回答，不搜索历史。"
        items = wait(client, start(client, args.agent, question))
        assert marker in assistant_text(items)
        assert not any(i.get("name") in {"read_thread_messages", "search_thread_messages"} for i in items)
        client.headers["X-End-User-Id"] = "verify-isolation-" + uuid4().hex
        assert marker not in assistant_text(wait(client, start(client, args.agent, question)))
        print("Remember tool, new session recall, separate end-user isolation passed.")
        if args.delegate:
            prompt = (f"请调用 create_session 创建名为 desk 的子会话，agent_id 为 {args.delegate}，"
                      f"description 为“{args.task}”。等待子会话完成再报告结果。只创建一个子会话。")
            root = start(client, args.agent, prompt)
            wait(client, root)
            children = get(client, root + "/cooperation")["sessions"]
            for child in children:
                path = "sessions/" + child["thread_id"]
                if path != root and get(client, path)["agent"]["id"] == args.delegate:
                    assert args.expected in assistant_text(wait(client, path))
                    print("Delegated child used the configured business agent and returned the expected fixture.")
                    return
            raise AssertionError("Configured business agent missing from cooperation tree")


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("--url", required=True)
    cli.add_argument("--app-key-file", type=Path, required=True)
    cli.add_argument("--agent", required=True)
    cli.add_argument("--delegate")
    cli.add_argument("--task")
    cli.add_argument("--expected")
    args = cli.parse_args()
    if any((args.delegate, args.task, args.expected)) and not all((args.delegate, args.task, args.expected)):
        cli.error("--delegate, --task and --expected must be given together")
    verify(args)
