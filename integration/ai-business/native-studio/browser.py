"""Verify original Yuxi panels mounted in Yudao and independent SaaS menu grants."""

import argparse, json
from urllib.parse import quote, urlsplit
from pathlib import Path
from uuid import uuid4
from playwright.sync_api import sync_playwright, expect


def check(base, accounts, out, executable, report=None):
    base = base.rstrip("/")
    out.mkdir(parents=True, exist_ok=True)
    if report is None:
        report = {}
    with sync_playwright() as pw:
        browser = pw.chromium.launch(headless=True, executable_path=executable)
        for who in ("a-studio", "a-operator"):
            ctx = browser.new_context(viewport={"width": 1510, "height": 930}, locale="zh-CN")
            page = ctx.new_page()
            a = accounts[who]
            errors = []
            page.on("pageerror", lambda e: errors.append(str(e)[:175]))
            page.goto(base + "/ai-studio/agents")
            page.locator('input[placeholder="请输入租户名称"]:visible').first.fill(a["tenant"])
            page.locator("input[autocomplete=username]:visible").first.fill(a["username"])
            page.locator("input[autocomplete=current-password]:visible").first.fill(a["password"])
            page.get_by_role("button", name="登录", exact=True).click()
            page.wait_for_url(lambda u: "/login" not in u, timeout=40000)
            page.goto(base + "/ai-studio/agents")
            panel = page.locator(".native-studio")
            expect(panel.get_by_text("工作台助手", exact=True).first).to_be_visible(timeout=30000)
            assert not panel.locator(
                ".sidebar-brand,.sidebar-sessions,.nav-item,.agent-manage-view .page-header-tabs"
            ).count()
            for tab in ("提示词管理", "模型供应商", "定时任务", "API 集成", "数据总览"):
                assert not panel.get_by_text(tab, exact=True).count(), (who, tab)
            assert not page.locator("iframe:visible").count()
            if who == "a-studio":
                assert not panel.get_by_text("新增智能体", exact=True).count()
                assert not page.get_by_text("模型供应商", exact=True).count()
                page.screenshot(path=str(out / "智能体只读.png"), animations="disabled")
                report[who] = {"single_menu": True, "no_create_button": True, "no_inner_navigation": True}
            else:
                expect(panel.get_by_text("新增智能体", exact=True)).to_be_visible()
                page.screenshot(path=str(out / "智能体管理.png"), animations="disabled")
                results = {}
                report[who] = {"navigation": results, "pageErrors": errors}
                for area, label, marker in (
                    ("prompts", "提示词管理", "选择智能体"),
                    ("models", "模型供应商", "本地验收模型"),
                    ("schedules", "定时任务", "定时"),
                    ("integration", "API 集成概览", "接入 APP"),
                    ("knowledge", "知识库与文档", "知识库"),
                    ("skills", "技能管理", "技能"),
                    ("tools", "工具管理", "工具"),
                    ("mcp", "MCP 连接", "新增服务"),
                    ("usage", "模型与 Token 用量", "Token"),
                    ("sessions", "会话管理", ""),
                    ("feedback", "智能体反馈", "反馈"),
                    ("jobs", "后台作业", "查看后台作业"),
                    ("evaluation", "知识评测", ""),
                    ("sandbox", "个人沙箱", "环境变量"),
                    ("space", "个人工作区", "个人空间"),
                    ("analytics", "运行概览", "累计会话"),
                    ("settings", "引擎配置", ""),
                    ("chat", "AI 对话", "我的会话"),
                ):
                    page.get_by_text(label, exact=True).first.click()
                    page.wait_for_url(lambda u: urlsplit(u).path == "/ai-studio/" + area, timeout=10000)
                    try:
                        expect(panel).not_to_contain_text("正在加载 AI 工作台", timeout=20000)
                        if marker:
                            expect(panel).to_contain_text(marker, timeout=9000)
                        else:
                            expect(panel.locator(".hosted-panel,.dashboard-view").first).to_be_visible(timeout=9000)
                        if area == "prompts":
                            panel.locator("select").select_option("native-workspace-example")
                            field = panel.locator("textarea")
                            expect(field).to_be_editable(timeout=8000)
                            prior = field.input_value()
                            updated = prior + " 工作台表单验收。"
                            try:
                                field.fill(updated)
                                panel.get_by_role("button", name="保存提示词").click()
                                expect(panel.get_by_text("提示词已保存", exact=True)).to_be_visible()
                                panel.get_by_role("button", name="重新读取").click()
                                expect(field).to_have_value(updated)
                            finally:
                                field.fill(prior)
                                with page.expect_response(
                                    lambda r: r.request.method == "PATCH" and r.url.endswith("/prompt")
                                ) as receipt:
                                    panel.get_by_role("button", name="保存提示词").click()
                                assert receipt.value.status == 200
                            results["prompt_form_save_restore"] = "passed"
                        results[area] = "rendered"
                    except AssertionError:
                        results[area] = "not verified: " + panel.inner_text()[:150]
                agent = "native-workspace-example"
                entry = "/agent?agent_id=" + agent
                marker = "WEB-" + uuid4().hex[:8]
                held = []
                requests = []
                detail = "**/studio/api/agent/" + agent
                def capture(request):
                    if request.method == "POST" and urlsplit(request.url).path.endswith("/v1/agents/sessions"):
                        requests.append((request.post_data_json or {}).get("agent_id"))
                page.on("request", capture)
                page.route(detail, lambda route: held.append(route))
                try:
                    page.goto(base + "/ai-studio/chat?native=" + quote(entry, safe=""))
                    composer = panel.locator('[role="textbox"][contenteditable="true"]').first
                    composer.fill("请原样回复 " + marker + "。", timeout=20000)
                    for _ in range(40):
                        if held:
                            break
                        page.wait_for_timeout(100)
                    assert held, "The selected agent detail was never requested"
                    send = panel.get_by_role("button", name="发送消息", exact=True)
                    expect(send).to_be_disabled()
                    composer.press("Enter")
                    page.wait_for_timeout(250)
                    assert not requests, "A session was created before selection"
                finally:
                    for route in held:
                        route.continue_()
                    page.unroute(detail)
                expect(send).to_be_enabled(timeout=20000)
                with page.expect_response(lambda r: r.request.method=="POST" and urlsplit(r.url).path.endswith("/v1/agents/sessions")) as created:
                    send.click()
                session = created.value.json()
                assert created.value.status == 201 and session["agent"]["id"] == agent
                assert requests == [agent], requests
                results["delayed_selection_correct_agent"] = "passed"
                shown = "mark => document.querySelector('.native-studio')?.innerText.split(mark).length >= 3"
                page.wait_for_function(shown, arg=marker, timeout=90000)
                from urllib.parse import parse_qs
                page.wait_for_url(lambda u:parse_qs(urlsplit(u).query).get("native",[""])[0].startswith("/agent/"),timeout=15000)
                thread_path = parse_qs(urlsplit(page.url).query)["native"][0]
                assert urlsplit(thread_path).path == "/agent/" + session["id"]
                page.reload()
                page.wait_for_function(shown, arg=marker, timeout=30000)
                phone = ctx.new_page()
                phone.set_viewport_size({"width":390,"height":844})
                phone.goto(base + "/m/workbench?native=" + quote(thread_path,safe=""))
                phone.wait_for_function(shown, arg=marker, timeout=30000)
                results["chat_reload_and_mobile_same_thread"]="passed"
                report[who] = {"navigation": results, "pageErrors": errors}

            ctx.close()
        browser.close()
    return report


if __name__ == "__main__":
    p = argparse.ArgumentParser()
    p.add_argument("--portal", required=True)
    p.add_argument("--accounts", type=Path, required=True)
    p.add_argument("--out", type=Path, required=True)
    p.add_argument("--chromium")
    a = p.parse_args()
    report = {}
    try:
        check(a.portal, json.loads(a.accounts.read_text()), a.out, a.chromium, report)
        ops = report["a-operator"]
        assert not ops["pageErrors"] and all(v in {"rendered", "passed"} for v in ops["navigation"].values()), "Unverified panel or page error"
    except Exception as exc:
        report["failure"] = type(exc).__name__
        raise
    finally:
        (a.out / "browser.json").write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n")
    print(report)
