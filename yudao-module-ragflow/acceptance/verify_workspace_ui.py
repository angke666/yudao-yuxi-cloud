"""Check the standalone SaaS workspace, including authenticated downloads after reopening a chat."""

import argparse
import json
from hashlib import sha256
from pathlib import Path
from tempfile import TemporaryDirectory
from urllib.parse import urlsplit
from uuid import uuid4
from xml.etree import ElementTree
from zipfile import ZipFile

from playwright.sync_api import sync_playwright
from verify_official import sign_in


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("--accounts", required=True, type=Path)
    cli.add_argument("--portal", default="http://127.0.0.1:18890")
    cli.add_argument("--chromium")
    cli.add_argument("--result", type=Path)
    cli.add_argument("--screenshot", type=Path)
    args = cli.parse_args()
    accounts = json.loads(args.accounts.read_text())
    host = args.portal.rstrip("/")
    bypass, legacy, errors, exports = [], [], [], []

    def observe(page):
        def called(request):
            url = urlsplit(request.url)
            if url.path.startswith(("/api/v1/", "/v1/")) or url.port in (18880, 18881):
                bypass.append(True)
            if url.path.startswith("/admin-api/ai1/"):
                legacy.append(True)

        page.on("request", called)
        page.on("pageerror", lambda e: errors.append(str(e).splitlines()[0]))

    with sync_playwright() as pw, TemporaryDirectory() as work:
        browser = pw.chromium.launch(executable_path=args.chromium, headless=True)
        context, page = sign_in(browser, host + "/ragflow/agents", accounts["a-studio"])
        observe(page)
        page.get_by_role("row").filter(has_text="青桥办事助手").get_by_role(
            "button", name="使用助手"
        ).click()
        page.wait_for_url("**/ragflow/assistant?assistant=guide")
        page.get_by_role("button", name="新对话", exact=True).wait_for()
        page.goto(host + "/ragflow/knowledge", wait_until="networkidle")
        page.get_by_role("button", name="检索测试", exact=True).wait_for()
        page.goto(host + "/ragflow/workflows", wait_until="networkidle")
        page.get_by_placeholder("请输入流程名称").fill("循环回执助手")
        page.get_by_role("button", name="搜索", exact=True).click()
        page.get_by_role("row").filter(has_text="service-loop-native").get_by_role(
            "button", name="运行", exact=True
        ).click()
        run = page.locator(".el-dialog:visible").filter(has_text="运行工作流")
        run.get_by_placeholder("输入要交给工作流的问题").fill("工作台复核")
        run.get_by_role("button", name="运行", exact=True).click()
        run.get_by_text("完成受理：工作台复核", exact=True).wait_for(timeout=75000)
        page.goto(host + "/ragflow/models", wait_until="networkidle")
        page.get_by_role("row").filter(has_text="qwen3-4b-pilot").first.wait_for()
        page.goto(host + "/ragflow/agents", wait_until="networkidle")
        page.get_by_role("row").filter(has_text="循环回执助手").get_by_role(
            "button", name="配置工作流"
        ).click()
        page.wait_for_url("**/ragflow/studio?workflow=service-loop-native")
        page.get_by_role("button", name="官方编排器", exact=True).click()
        page.locator(".official-surface .react-flow__node").first.wait_for()
        nodes = page.locator(".official-surface .react-flow__node").count()
        assert nodes == 5 and page.locator("iframe").count() == 0
        context.close()

        context, page = sign_in(
            browser, host + "/ragflow/assistant?assistant=guide", accounts["a-staff"]
        )
        observe(page)

        def on_response(response):
            if response.request.method == "POST" and urlsplit(
                response.url
            ).path.endswith("/exports"):
                data = response.json()
                if data.get("code") == 0:
                    exports.append((data["data"]["id"], data["data"]["sha256"]))

        page.on("response", on_response)
        question = (
            "导出验收 "
            + uuid4().hex[:6]
            + "：周六补办资料在哪个柜台、几点截止？请只给柜台和时间。"
        )
        page.get_by_role("textbox", name="问题", exact=True).fill(question)
        page.get_by_role("button", name="发送", exact=True).click()
        article = page.locator(".thread article").last
        article.locator(".sources summary").wait_for(timeout=110000)

        def download(filename, take_shot):
            article.get_by_text("导出回答", exact=True).click()
            button = page.get_by_text("Word (.docx)", exact=True).last
            button.wait_for()
            if take_shot and args.screenshot:
                page.screenshot(path=str(args.screenshot), animations="disabled")
            with page.expect_download(timeout=135000) as result:
                button.click()
            result.value.save_as(str(filename))
            with ZipFile(filename) as word:
                paragraph = ElementTree.fromstring(word.read("word/document.xml"))
                text = "".join(
                    v.text or "" for v in paragraph.iter() if v.tag.endswith("}t")
                )
            assert "银杉柜台" in text and "16:20" in text
            return sha256(filename.read_bytes()).hexdigest()

        first = download(Path(work) / "first.docx", True)
        page.goto(host + "/ragflow/assistant", wait_until="networkidle")
        page.locator(".session-nav button").filter(has_text=question[:17]).first.click()
        article.locator(".sources summary").wait_for()
        second = download(Path(work) / "second.docx", False)
        assert (
            len(exports) == 2
            and exports[0] == exports[1]
            and first == second == exports[0][1]
        )
        assert not bypass and not legacy and not errors
        context.close()
        browser.close()
    result = {
        "standalone_routes": [
            "/ragflow/assistant",
            "/ragflow/agents",
            "/ragflow/knowledge",
            "/ragflow/workflows",
            "/ragflow/models",
            "/ragflow/studio",
        ],
        "published_workflow_completed": True,
        "official_react_nodes": nodes,
        "editor_iframes": 0,
        "browser_engine_calls": 0,
        "browser_legacy_ai_calls": 0,
        "staff_word_download": True,
        "reopened_same_owned_file_and_digest": True,
        "actual_word_content_verified": True,
        "page_errors": errors,
    }
    if args.result:
        args.result.write_text(json.dumps(result, ensure_ascii=False, indent=2) + "\n")
    print(json.dumps(result, ensure_ascii=False))


if __name__ == "__main__":
    main()
