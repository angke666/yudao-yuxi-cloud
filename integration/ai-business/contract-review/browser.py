"""Use the native Yudao employee page from sign-in through a durable review receipt."""
import argparse,json,re
from pathlib import Path
from playwright.sync_api import sync_playwright,expect
p=argparse.ArgumentParser()
p.add_argument("--portal",required=True);p.add_argument("--accounts",type=Path,required=True)
p.add_argument("--out",type=Path,required=True);p.add_argument("--chromium")
args=p.parse_args()
account=json.loads(args.accounts.read_text())["a-staff"]
with sync_playwright() as pw:
    browser=pw.chromium.launch(headless=True,executable_path=args.chromium)
    page=browser.new_page(locale="zh-CN",viewport={"width":1450,"height":930})
    page.goto(args.portal+"/ai-workshop/reviews")
    page.locator('input[placeholder="请输入租户名称"]:visible').first.fill(account["tenant"])
    page.locator('input[autocomplete=username]:visible').first.fill(account["username"])
    page.locator('input[autocomplete=current-password]:visible').first.fill(account["password"])
    page.get_by_role("button",name="登录",exact=True).click()
    page.wait_for_url(lambda url:"/login" not in url,timeout=40000)
    page.goto(args.portal+"/ai-workshop/reviews")
    page.get_by_placeholder("输入合同编号").fill("HT-204")
    page.get_by_role("button",name="查询合同与制度").click()
    button=page.get_by_role("button",name="确认并创建复核工单")
    expect(button).to_be_visible(timeout=180000)
    expect(page.locator("section").filter(has=button).last).to_contain_text("FJ-642")
    expect(page.locator(".policy")).to_contain_text("松柏组")
    button.click()
    receipt=page.get_by_text(re.compile(r"复核工单 [0-9a-f-]{36}"))
    expect(receipt).to_be_visible()
    value=receipt.inner_text()
    page.reload();expect(page.get_by_text(value,exact=True)).to_be_visible(timeout=25000)
    page.screenshot(path=str(args.out/"原生合同审核.png"))
    print("employee login, two sources, human approval, identical receipt after reload",flush=True)
    browser.close()
