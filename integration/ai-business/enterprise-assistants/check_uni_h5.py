"""Exercise the built uni-app H5, including its native pickers and a persisted follow-up."""

import argparse
import json
from pathlib import Path

from playwright.sync_api import expect, sync_playwright


def scroll_row(page, touch, picker, row, direction):
    box = picker.bounding_box()
    distance = row.bounding_box()["height"] * 1.2 * direction
    x = box["x"] + box["width"] / 2
    y = box["y"] + box["height"] / 2
    touch.send(
        "Input.dispatchTouchEvent",
        {"type": "touchStart", "touchPoints": [{"x": x, "y": y}]},
    )
    for step in range(1, 9):
        point = {"x": x, "y": y - distance * step / 8}
        touch.send(
            "Input.dispatchTouchEvent", {"type": "touchMove", "touchPoints": [point]}
        )
        page.wait_for_timeout(45)
    page.wait_for_timeout(40)
    touch.send("Input.dispatchTouchEvent", {"type": "touchEnd", "touchPoints": []})
    page.wait_for_timeout(390)


def verify(base, account, chromium):
    with sync_playwright() as playwright:
        browser = playwright.chromium.launch(executable_path=chromium)
        context = browser.new_context(
            viewport={"width": 390, "height": 844},
            has_touch=True,
            is_mobile=True,
            locale="zh-CN",
        )
        page = context.new_page()
        touch = context.new_cdp_session(page)
        page.goto(base.rstrip("/") + "/#/pages-core/auth/login")
        page.locator(".input-item").first.locator("uni-text").last.click()
        options = page.locator(".wd-picker-view__column-item")
        expect(options.filter(has_text=account["tenant"]).first).to_be_attached()
        labels = options.all_text_contents()
        target = labels.index(account["tenant"])
        active = page.locator(".wd-picker-view__column-item--active")
        for _ in labels:
            index = labels.index(active.inner_text())
            if index == target:
                break
            scroll_row(
                page,
                touch,
                page.locator("uni-picker-view").first,
                options.nth(index),
                1 if target > index else -1,
            )
        expect(active).to_have_text(account["tenant"])
        page.get_by_text("完成", exact=True).click()
        fields = page.locator("input:visible")
        fields.nth(0).fill(account["username"])
        fields.nth(1).fill(account["password"])
        page.get_by_text("登录", exact=True).last.click()
        expect(page.get_by_text("企业客服 ▾", exact=True)).to_be_visible(timeout=30000)
        page.get_by_text("模型 · 沿用会话或助手模型 ▾", exact=True).click()
        standard = page.locator(':text-is("standard"):visible').last
        expect(standard).to_be_visible()
        confirm = page.locator(".uni-picker-action-confirm:visible").last
        confirm.click(trial=True)
        picker = page.locator(".uni-picker-container uni-picker-view:visible").last
        if picker.count():
            scroll_row(page, touch, picker, standard, 1)
        else:
            standard.click()
        confirm.click()
        expect(page.get_by_text("模型 · standard ▾")).to_be_visible()

        field = page.locator("textarea:visible")
        send = page.locator("uni-button").filter(has_text="发送")
        field.fill("请告诉我企业售后服务编号。")
        send.click()
        replies = page.locator(".message.assistant")
        expect(replies.first).to_contain_text("AC-731", timeout=120000)
        # A streamed answer can be readable while the turn is still executing.
        expect(page.get_by_text("重新读取", exact=True)).to_be_visible(timeout=90000)
        field.fill("再说一次刚才的服务编号。")
        with page.expect_response(
            lambda r: (
                r.request.method == "POST" and r.url.split("?")[0].endswith("/messages")
            )
        ) as follow:
            send.click()
        assert follow.value.json()["code"] == 0
        assert follow.value.request.post_data_json["model"] == "standard"
        expect(replies.nth(1)).to_contain_text("AC-731", timeout=120000)
        history_url = follow.value.url.rsplit("/messages", 1)[0]
        credentials = follow.value.request.all_headers()
        headers = {key: credentials[key] for key in ("authorization", "tenant-id")}
        for _ in range(60):
            history = context.request.get(history_url, headers=headers).json()
            assert history["code"] == 0
            messages = history["data"]["messages"]
            if history["data"]["status"] == "completed":
                break
            page.wait_for_timeout(500)
        assert history["data"]["status"] == "completed"
        assert [m["text"] for m in messages if m["role"] == "user"] == [
            "请告诉我企业售后服务编号。",
            "再说一次刚才的服务编号。",
        ]
        answers = [m["text"] for m in messages if m["role"] == "assistant"]
        assert len(answers) == 2 and all("AC-731" in answer for answer in answers)
        browser.close()


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--h5", required=True, help="Root URL serving dist/build/h5")
    parser.add_argument(
        "--accounts",
        type=Path,
        required=True,
        help="Private synthetic employee fixture",
    )
    parser.add_argument("--chromium")
    args = parser.parse_args()
    verify(args.h5, json.loads(args.accounts.read_text())["a-staff"], args.chromium)
    print(
        "Independent H5 tenant login, model selection and two-turn conversation passed."
    )
