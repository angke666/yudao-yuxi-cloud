"""Selection probe: a Python LangGraph controls a query; RAGFlow is only the knowledge service.

Use synthetic fixtures and local inference. Dependencies: langgraph, langgraph-checkpoint-sqlite,
requests. No Python execution service is installed in the workspace by this check.
"""

import argparse
import html
import json
import os
import re
import subprocess
import sys
from pathlib import Path
from tempfile import TemporaryDirectory
from typing import TypedDict
from uuid import uuid4

import requests
from langgraph.checkpoint.sqlite import SqliteSaver
from langgraph.graph import END, START, StateGraph
from langgraph.types import Command, interrupt
from verify import Portal


class Query(TypedDict, total=False):
    question: str
    approved: bool
    answer: str
    sources: list[dict]


def worker(args, accounts):
    actor = Portal(args.api, accounts[args.account])
    user = actor.call("GET", "/system/auth/get-permission-info")["user"]
    thread = f"{accounts[args.account]['tenantId']}:admin:{user['id']}:{args.thread}"
    config = {"configurable": {"thread_id": thread}}

    def review(state):
        return {
            "approved": interrupt(
                {"action": "review_question", "question": state["question"]}
            )
            is True
        }

    def answer(state):
        # Revalidate access at retrieval time, after resume. Credentials and raw snippets
        # are not written to the graph checkpoint.
        hits = actor.call(
            "POST", "/ragflow/knowledge/retrieval", json={"question": state["question"]}
        )
        snippets = []
        for hit in hits:
            excerpt = html.unescape(re.sub(r"<[^>]+>", " ", hit["excerpt"]))
            snippets.append(
                {"document": hit["name"], "page": hit.get("page"), "text": excerpt}
            )
        reply = requests.post(
            args.model_url.rstrip("/") + "/chat/completions",
            headers={
                "Authorization": "Bearer " + args.model_key_file.read_text().strip()
            },
            json={
                "model": args.model,
                "temperature": 0,
                "max_tokens": 160,
                "messages": [
                    {
                        "role": "system",
                        "content": "你是资料助手。只根据随附的本机构资料用一句中文回答。保留组名、代码和时间，资料不足就说明。",
                    },
                    {
                        "role": "user",
                        "content": json.dumps(
                            {"问题": state["question"], "资料": snippets},
                            ensure_ascii=False,
                        ),
                    },
                ],
            },
            timeout=120,
        )
        reply.raise_for_status()
        return {
            "answer": reply.json()["choices"][0]["message"]["content"],
            "sources": [{"name": h["name"], "page": h.get("page")} for h in hits],
        }

    graph = StateGraph(Query)
    graph.add_node("review", review)
    graph.add_node("answer", answer)
    graph.add_edge(START, "review")
    graph.add_conditional_edges(
        "review", lambda state: "answer" if state["approved"] else END, ["answer", END]
    )
    graph.add_edge("answer", END)
    with SqliteSaver.from_conn_string(str(args.db)) as store:
        app = graph.compile(checkpointer=store)
        if args.phase == "pause":
            out = app.invoke(
                {
                    "question": "本机构周日傍晚异常证件复核由哪个组接？窗口代码和截止时间是什么？"
                },
                config,
            )
            assert (
                out.get("__interrupt__")
                and not out.get("answer")
                and not out.get("sources")
            )
            return {"paused": True, "pid": os.getpid()}
        out = app.invoke(Command(resume=True), config)
        assert out["approved"] and out["sources"] and out["answer"]
        return {"answer": out["answer"], "sources": out["sources"], "pid": os.getpid()}


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("--accounts", type=Path, required=True)
    cli.add_argument("--model-key-file", type=Path, required=True)
    cli.add_argument("--model", default="qwen3-4b-pilot")
    cli.add_argument("--api", default="http://127.0.0.1:18891/admin-api")
    cli.add_argument("--model-url", default="http://127.0.0.1:18751/v1")
    cli.add_argument("--result", type=Path)
    cli.add_argument("--phase", choices=("pause", "resume"))
    cli.add_argument("--account")
    cli.add_argument("--thread")
    cli.add_argument("--db", type=Path)
    args = cli.parse_args()
    accounts = json.loads(args.accounts.read_text())
    if args.phase:
        print(json.dumps(worker(args, accounts), ensure_ascii=False))
        return
    facts = {
        "a-operator": ("紫藤组", "C-37", "18:47"),
        "b-operator": ("海棠组", "D-52", "17:26"),
    }
    report = {
        "scope": "本地合成账号，确认动作由测试脚本提交。用于验证 Python 编排与知识服务的分工。",
        "orchestration": "Python LangGraph with SQLite checkpoints",
        "knowledge": "芋道认证的 /ragflow/knowledge/retrieval",
        "model": args.model,
        "cases": {},
    }
    with TemporaryDirectory(prefix="python-knowledge-probe-") as temp:
        for account, expected in facts.items():
            params = [
                sys.executable,
                __file__,
                *sys.argv[1:],
                "--account",
                account,
                "--thread",
                str(uuid4()),
                "--db",
                str(Path(temp) / "state.sqlite"),
            ]
            paused = json.loads(
                subprocess.check_output([*params, "--phase", "pause"], text=True)
            )
            finished = json.loads(
                subprocess.check_output([*params, "--phase", "resume"], text=True)
            )
            other = next(v for k, v in facts.items() if k != account)
            assert paused["pid"] != finished["pid"]
            assert all(v in finished["answer"] for v in expected) and not any(
                v in finished["answer"] for v in other
            ), finished["answer"]
            page_two = any(
                s["name"] == "周日交接明细.pdf" and s.get("page") == 2
                for s in finished["sources"]
            )
            assert page_two
            report["cases"][account] = {
                "resumed_in_new_process": True,
                "expected_facts_in_answer": True,
                "other_fixture_facts_in_answer": False,
                "page_two_source_returned": page_two,
                "answer": finished["answer"],
            }
    text = json.dumps(report, ensure_ascii=False, indent=2)
    if args.result:
        args.result.write_text(text + "\n")
    print(text)


if __name__ == "__main__":
    main()
