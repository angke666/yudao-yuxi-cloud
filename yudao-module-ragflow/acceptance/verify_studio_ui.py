"""Creates a synthetic workflow in the local fixture; runs it in a separate employee browser session."""

from pathlib import Path
from urllib.parse import urlsplit
from uuid import uuid4
import json
from playwright.sync_api import sync_playwright
import argparse

parser = argparse.ArgumentParser(
    description="Fresh-browser acceptance of native workflow authoring and publication in the two-tenant local fixture."
)
parser.add_argument("--accounts", type=Path, required=True)
parser.add_argument("--portal", default="http://127.0.0.1:18890")
parser.add_argument("--output", type=Path, required=True)
parser.add_argument(
    "--chromium", help="Optional path to an installed Chromium browser."
)
opts = parser.parse_args()
URL = opts.portal.rstrip("/")
evidence = opts.output
evidence.mkdir(parents=True, exist_ok=True)
accounts = json.loads(opts.accounts.read_text())
code = "ui-" + uuid4().hex[:8]
title = "客服回访分流 " + code[-4:]
result = {"workflow_code": code}


def signin(browser, key, route):
    c = browser.new_context(viewport={"width": 1490, "height": 960}, locale="zh-CN")
    p = c.new_page()
    p.set_default_timeout(23000)
    requests = []
    c.on(
        "request",
        lambda req: requests.append(
            (urlsplit(req.url).hostname, urlsplit(req.url).port, urlsplit(req.url).path)
        ),
    )
    p.goto(URL + route, wait_until="domcontentloaded")
    x = accounts[key]
    p.locator("input[placeholder=请输入租户名称]:visible").first.fill(x["tenant"])
    p.locator("input[autocomplete=username]:visible").first.fill(x["username"])
    p.locator("input[autocomplete=current-password]:visible").first.fill(x["password"])
    p.get_by_role("button", name="登录", exact=True).click()
    p.wait_for_url(lambda u: "/login" not in u, timeout=60000)
    if route not in p.url:
        p.goto(URL + route, wait_until="domcontentloaded")
    return c, p, requests


def label_field(p, label):
    return p.locator(".inspector .el-form-item").filter(
        has=p.get_by_text(label, exact=True)
    )


def select_target(p, label, target):
    field = label_field(p, label)
    box = field.get_by_role("combobox")
    field.locator(".el-select__wrapper").click()
    popup = box.get_attribute("aria-controls")
    try:
        p.locator('[id="' + popup + '"]').get_by_role(
            "option", name=target, exact=True
        ).click()
    except Exception:
        print(
            "connection picker",
            label,
            target,
            popup,
            field.inner_text(),
            p.locator(".el-select-dropdown:visible").all_inner_texts(),
            flush=True,
        )
        p.screenshot(path=str(evidence / "native-picker-debug.png"))
        raise
    p.wait_for_timeout(240)


def assert_native(p, network):
    assert p.locator("iframe").count() == 0
    assert not [(h, port, path) for h, port, path in network if port in (18880, 18881)]
    assert sum(path == "/admin-api/system/auth/login" for _, _, path in network) == 1


def node(p, id):
    return p.locator('.vue-flow__node [data-studio-node="' + id + '"]')


with sync_playwright() as pw:
    b = pw.chromium.launch(
        executable_path=opts.chromium,
        headless=True,
        args=["--disable-background-networking", "--disable-sync", "--no-first-run"],
    )
    c, p, network = signin(b, "a-studio", "/ai1/console/workflow")
    errors = []
    p.on("pageerror", lambda e: errors.append(str(e)[:160]))
    p.get_by_role("button", name="新建", exact=True).click()
    dlg = p.get_by_role("dialog", name="新建工作流")
    dlg.get_by_role("textbox", name="新流程名称").fill(title)
    dlg.get_by_role("textbox", name="新流程标识").fill(code)
    dlg.get_by_text("基础回复", exact=True).click()
    dlg.get_by_role("button", name="创建草稿").click()
    p.get_by_role("heading", name=title, exact=True).wait_for()
    node(p, "Message:Reply").click()
    label_field(p, "节点名称").locator("input").fill("退款答复")
    label_field(p, "回复内容").locator("textarea").fill("退款已受理：{sys.query}")
    p.locator(".palette").get_by_role("button", name="条件分支").click()
    label_field(p, "节点名称").locator("input").fill("意图分流")
    label_field(p, "用户问题包含").locator("input").fill("退款")
    cond = p.locator('[data-studio-node^="Switch:"]').get_attribute("data-studio-node")
    p.locator(".palette").get_by_role("button", name="回复").click()
    label_field(p, "节点名称").locator("input").fill("其他咨询")
    label_field(p, "回复内容").locator("textarea").fill("咨询已受理：{sys.query}")
    node(p, "begin").click()
    select_target(p, "下一节点", "意图分流")
    node(p, cond).click()
    select_target(p, "匹配时执行", "退款答复")
    select_target(p, "不匹配时执行", "其他咨询")
    layout = p.get_by_role("button", name="自动排列", exact=True)
    if layout.count():
        layout.click()
    p.get_by_role("button", name="保存草稿", exact=True).click()
    p.get_by_text("草稿已保存", exact=True).wait_for()
    p.reload(wait_until="domcontentloaded")
    p.locator(".shelf-list button").filter(has_text=code).click()
    p.get_by_role("heading", name=title, exact=True).wait_for()
    assert p.locator(".vue-flow__node").count() == 4
    p.get_by_role("button", name="试运行", exact=True).click()
    drawer = p.get_by_role("dialog", name="工作流试运行")
    drawer.get_by_role("textbox", name="测试输入").fill("需要退款")
    drawer.get_by_role("button", name="执行草稿").click()
    drawer.get_by_text("退款已受理：需要退款", exact=True).wait_for(timeout=60000)
    assert drawer.locator(".step").count() == 3
    result["trial_text"] = drawer.locator(".trial-output").inner_text()
    result["trace_nodes"] = drawer.locator(".step").all_inner_texts()
    p.screenshot(path=str(evidence / "native-studio-trial.png"))
    p.keyboard.press("Escape")
    drawer.wait_for(state="hidden")
    p.get_by_role("button", name="发布", exact=True).click()
    p.get_by_role("button", name="确认发布", exact=True).click()
    p.get_by_text("已发布到员工工作流").wait_for(timeout=30000)
    p.locator(".heading").get_by_text("已发布", exact=False).wait_for()
    node(p, cond).click()
    p.screenshot(path=str(evidence / "native-studio-published.png"))
    assert_native(p, network)
    result["editor"] = {
        "one_yudao_login": True,
        "iframes": 0,
        "browser_requests_to_engine": 0,
        "stored_edit_survived_reload": True,
        "canvas_nodes": 4,
        "page_errors": errors,
    }
    assert not errors, errors
    c.close()
    c, p, network = signin(b, "a-staff", "/ai1/workflow")
    row = p.get_by_role("row").filter(has_text=code)
    row.get_by_role("button", name="运行", exact=True).click()
    dialog = p.locator(".el-dialog:visible").filter(has_text="运行工作流")
    dialog.locator("textarea").fill("咨询进度")
    dialog.get_by_role("button", name="运行", exact=True).click()
    dialog.get_by_text("咨询已受理：咨询进度", exact=True).wait_for(timeout=60000)
    result["employee_output"] = "咨询已受理：咨询进度"
    assert_native(p, network)
    p.screenshot(path=str(evidence / "native-employee-run.png"))
    c.close()
    b.close()
    (evidence / "native-ui.json").write_text(
        json.dumps(result, ensure_ascii=False, indent=2)
    )
    print(result, flush=True)
