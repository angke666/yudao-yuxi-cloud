"""Exercise the native employee portal and the standalone mobile route in a touch viewport."""
import argparse
import json
import re
from pathlib import Path
from playwright.sync_api import sync_playwright, expect


def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("--portal",required=True)
    p.add_argument("--accounts",required=True,type=Path)
    p.add_argument("--chromium")
    p.add_argument("--screenshot", type=Path, help="Save a fixture-only mobile preview after the second answer")
    args=p.parse_args()
    account=json.loads(args.accounts.read_text())["a-staff"]
    base=args.portal.rstrip("/")
    with sync_playwright() as pw:
        browser=pw.chromium.launch(executable_path=args.chromium,headless=True)
        ctx=browser.new_context(viewport={"width":390,"height":844},has_touch=True,is_mobile=True,locale="zh-CN")
        page=ctx.new_page()
        page.goto(base+"/m/agent")
        page.locator('input[placeholder="请输入租户名称"]:visible').first.fill(account["tenant"])
        page.locator('input[autocomplete=username]:visible').first.fill(account["username"])
        page.locator('input[autocomplete=current-password]:visible').first.fill(account["password"])
        page.get_by_role("button",name="登录",exact=True).click()
        page.wait_for_url(lambda u:"/login" not in u,timeout=45000)
        page.goto(base+"/m/agent")
        expect(page.get_by_role("heading",name="企业助手")).to_be_visible()
        question=page.get_by_placeholder("输入问题")
        question.fill("我的标记是 PX-618。请告诉我企业售后服务编号。")
        page.get_by_role("button",name="发送",exact=True).click()
        expect(page.locator("article.assistant").last).to_contain_text("AC-731",timeout=150000)
        question.fill("我前一条消息的标记是什么？只回复标记。")
        page.get_by_role("button",name="发送",exact=True).click()
        expect(page.locator("article.assistant").nth(1)).to_contain_text("PX-618",timeout=150000)
        sid=page.locator("label").filter(has_text="最近对话").locator("select").input_value()
        assert sid and page.evaluate("document.documentElement.scrollWidth<=window.innerWidth")
        if args.screenshot:
            page.locator("main.assistant-page").screenshot(path=str(args.screenshot), animations="disabled")
        page.goto(base+"/ai-workshop/assistants")
        page.locator("label").filter(has_text="最近对话").locator("select").select_option(sid)
        expect(page.locator("article.assistant").nth(1)).to_contain_text("PX-618",timeout=10000)
        print("390x844 touch viewport: login, two real answers, no horizontal overflow, admin route reads the same session")
        browser.close()


if __name__=="__main__":main()
