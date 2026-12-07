"""Exercise the official React editor and Go loop engine through the two-tenant Yudao trial."""
import argparse
import json
from pathlib import Path
from urllib.parse import urlsplit
from uuid import uuid4

from playwright.sync_api import sync_playwright
from verify import Portal


def sign_in(browser, url, account):
    context = browser.new_context(viewport={"width": 1440, "height": 960}, locale="zh-CN")
    page = context.new_page()
    page.set_default_timeout(24000)
    page.goto(url, wait_until="domcontentloaded")
    page.locator("input[placeholder=请输入租户名称]:visible").first.fill(account["tenant"])
    page.locator("input[autocomplete=username]:visible").first.fill(account["username"])
    page.locator("input[autocomplete=current-password]:visible").first.fill(account["password"])
    page.get_by_role("button", name="登录", exact=True).click()
    page.wait_for_url(lambda address: "/login" not in urlsplit(address).path)
    page.goto(url, wait_until="networkidle")
    return context, page


def loop_count(view):
    return view["dsl"]["components"]["Loop:Twice"]["obj"]["params"]["maximum_loop_count"]


def main():
    args = argparse.ArgumentParser(description=__doc__)
    args.add_argument("--accounts", required=True, type=Path)
    args.add_argument("--portal", default="http://127.0.0.1:18890")
    args.add_argument("--api", default="http://127.0.0.1:18891/admin-api")
    args.add_argument("--chromium")
    args.add_argument("--output", type=Path)
    options = args.parse_args()
    accounts = json.loads(options.accounts.read_text())
    publisher, editor, staff, other = [
        Portal(options.api, accounts[k]) for k in ("a-studio", "a-operator", "a-staff", "b-studio")
    ]
    code = "verify-loop-" + uuid4().hex[:10]
    collection = "/ragflow/studio/workflows"
    route = f"{collection}/{code}"
    doc = publisher.call("POST", collection, json={"code": code, "name": "循环回执验收",
                         "template": "reply", "description": "合成试用流程"})
    fixture = json.loads((Path(__file__).parent / "fixtures/official-loop.json").read_text())
    body = {"revision": doc["workflow"]["revision"], "dsl": fixture}
    saved = publisher.call("PUT", route + "/canvas", json=body)
    version = saved["workflow"]["revision"]
    assert loop_count(saved) == 2
    publisher.call("PUT", route + "/canvas", 409, json=body)
    other.call("GET", route + "/canvas", 404)
    staff.call("GET", route + "/canvas", 403)
    editor.call("POST", route + "/publish", 403, json={"revision": version})
    assert code not in [w["code"] for w in staff.call("GET", "/ragflow/workflows")]
    screen = options.portal.rstrip("/") + "/ai1/console/workflow?workflow=" + code
    with sync_playwright() as pw:
        browser = pw.chromium.launch(executable_path=options.chromium, headless=True)
        context, page = sign_in(browser, screen, accounts["a-studio"])
        engine_requests, js_errors = [], []
        page.on("request", lambda r: engine_requests.append(True)
                if urlsplit(r.url).path.startswith(("/api/v1/", "/v1/")) else None)
        page.on("pageerror", lambda error: js_errors.append(str(error).splitlines()[0]))

        def open_loop():
            page.get_by_role("button", name="官方编排器", exact=True).click()
            page.locator('.official-surface .react-flow__node[data-id="Loop:Twice"]').get_by_text("两次核验").click()
            field = page.locator(".official-surface input[type=number]:not([name])").last
            field.wait_for()
            return field

        field = open_loop()
        assert field.input_value() == "2"
        field.fill("3")
        field.press("Tab")
        toolbar = page.locator(".official-workspace")
        with page.expect_response(lambda r: r.request.method == "PUT" and r.url.endswith(route + "/canvas")) as receipt:
            toolbar.get_by_role("button", name="保存草稿", exact=True).click()
        assert receipt.value.json()["code"] == 0
        page.reload(wait_until="networkidle")
        assert open_loop().input_value() == "3"
        latest = publisher.call("GET", route + "/canvas")
        assert loop_count(latest) == 3 and latest["workflow"]["publishedRevision"] == 0
        toolbar.get_by_role("button", name="试运行", exact=True).click()
        dialog = page.get_by_role("dialog", name="工作流试运行")
        dialog.get_by_role("textbox", name="测试问题").fill("本轮试跑")
        dialog.get_by_role("button", name="执行草稿").click()
        dialog.locator(".result").get_by_text("完成受理：本轮试跑", exact=True).wait_for(timeout=120000)
        assert dialog.locator(".result").inner_text().count("Message · Message:Round") == 3
        dialog.locator(".el-dialog__headerbtn").click()
        dialog.wait_for(state="hidden")
        with page.expect_response(lambda r: r.url.endswith(route + "/publish")) as publication:
            toolbar.get_by_role("button", name="发布", exact=True).click()
        assert publication.value.json()["code"] == 0
        assert page.locator("iframe").count() == 0 and not engine_requests and not js_errors
        context.close()
        browser.close()
    run = staff.call("POST", "/ragflow/workflows/" + code + "/run", json={"question": "员工验收"})
    assert "员工验收" in run["answer"] and sum(x["node"] == "Message:Round" for x in run["steps"]) == 3
    result = {"browser_edited_and_reloaded": True, "employee_loop_count": 3,
              "foreign_draft_denied": True, "editor_publish_denied": True,
              "iframes": 0, "browser_engine_requests": 0, "browser_errors": js_errors}
    if options.output:
        options.output.write_text(json.dumps(result, ensure_ascii=False, indent=2) + "\n")
    print(json.dumps(result, ensure_ascii=False))


if __name__ == "__main__":
    main()
