"""Use the real employee portal, create three synthetic works and verify their downloaded content."""
import argparse
import base64
import json
import re
import struct
from pathlib import Path
from urllib.parse import urlsplit
from uuid import uuid4

from playwright.sync_api import expect, sync_playwright


def check_portal(portal, account, out, executable):
    route = "/ai-workshop/works"
    examples = [
        ("写作", "到货通知", "货品编号 QH-731，交接时间 16:25。", "请用一句话通知，保留编号和时间。", ["QH-731", "16:25"]),
        ("翻译", "英文会议通知", "会议将于周五 14:20 开始。编号 RK-509。", "保留 24 小时制与编号。", ["Friday", "14:20", "RK-509"]),
        ("思维导图", "新员工培训", "入职准备包含工牌、资料领取。安全培训包含演练、签到。", "以入职准备、安全培训为分支。", ["入职", "安全"]),
    ]
    out.mkdir(parents=True, exist_ok=True)
    with sync_playwright() as engine:
        browser = engine.chromium.launch(executable_path=executable, headless=True)
        ctx = browser.new_context(locale="zh-CN", viewport={"width": 1536, "height": 960}, accept_downloads=True)
        page = ctx.new_page()
        page.set_default_timeout(40000)
        requests = []
        page.on("request", lambda r: requests.append((r.method, r.url)))
        page.goto(portal + route, wait_until="domcontentloaded")
        page.locator('input[placeholder="请输入租户名称"]:visible').first.fill(account["tenant"])
        page.locator('input[autocomplete=username]:visible').first.fill(account["username"])
        page.locator('input[autocomplete=current-password]:visible').first.fill(account["password"])
        page.get_by_role("button", name="登录", exact=True).click()
        page.wait_for_url(lambda url: "/login" not in url)
        if route not in page.url:
            page.goto(portal + route, wait_until="domcontentloaded")
        expect(page.get_by_role("heading", name="创作坊", exact=True)).to_be_visible()
        result = page.get_by_role("region", name="创作结果")
        records = {}
        for name, title, source, instructions, markers in examples:
            page.locator("label.el-radio-button").filter(has_text=name).click()
            work_title = title + " " + uuid4().hex[:5]
            page.get_by_placeholder("给这份作品起个名字").fill(work_title)
            page.get_by_placeholder("输入需要翻译的原文" if name == "翻译" else "可输入需保留的事实、段落或要点").fill(source)
            page.get_by_placeholder("例如受众、语气或必须保留的术语").fill(instructions)
            page.evaluate("""() => {
              window.workObserver?.disconnect();
              window.seenWhileRunning = new Set();
              const panel = document.querySelector('.result-panel');
              window.workObserver = new MutationObserver(() => {
                const text = panel.querySelector('.result-text')?.textContent;
                if (text && !panel.querySelector('.el-tag')?.textContent.includes('已完成'))
                  window.seenWhileRunning.add(text.length);
              });
              window.workObserver.observe(panel, {subtree:true,childList:true,characterData:true});
            }""")
            page.get_by_role("button", name="生成作品", exact=True).click()
            expect(result.get_by_role("heading", name=work_title)).to_be_visible()
            expect(result.get_by_text("已完成", exact=True)).to_be_visible(timeout=140000)
            stream_changes = page.evaluate("window.seenWhileRunning.size")
            with page.expect_download() as pending:
                result.get_by_role("button", name="下载 Markdown").click()
            saved = Path(pending.value.path()).read_text()
            assert pending.value.suggested_filename.endswith(".md") and all(v.lower() in saved.lower() for v in markers)
            assert "?work=" in page.url and stream_changes > 0, (name, stream_changes, page.url)
            page.reload(wait_until="domcontentloaded")
            expect(result.get_by_role("heading", name=work_title)).to_be_visible()
            expect(result.get_by_text("已完成", exact=True)).to_be_visible()
            with page.expect_download() as pending:
                result.get_by_role("button", name="下载 Markdown").click()
            assert Path(pending.value.path()).read_text() == saved
            record = {"streamed_dom_lengths": stream_changes, "history_after_reload_matches": True, "downloaded_markdown_chars": len(saved)}
            if name == "思维导图":
                labels = [label.strip().strip("*") for label in re.findall(r"^(?:#{2,6}\s+|\s*[-*]\s+)(.+)$", saved, re.M)]
                assert labels and all(label in source for label in labels), labels
                assert all(item in saved for item in ("工牌", "资料领取", "演练", "签到"))
                record["non_root_labels_verbatim_from_source"] = len(labels)
                nodes = result.locator("svg g.markmap-node")
                expect(nodes.nth(2)).to_be_visible()
                with page.expect_download() as pending:
                    result.get_by_role("button", name="下载 PNG").click()
                data = Path(pending.value.path()).read_bytes()
                assert data.startswith(b"\x89PNG\r\n\x1a\n")
                width, height = struct.unpack(">II", data[16:24])
                assert width > 100 and height > 100
                ink = page.evaluate("""async (encoded) => {
                  const bytes = Uint8Array.from(atob(encoded), c => c.charCodeAt(0));
                  const image = await createImageBitmap(new Blob([bytes], {type:'image/png'}));
                  const canvas = new OffscreenCanvas(image.width, image.height);
                  const ctx = canvas.getContext('2d');
                  ctx.drawImage(image, 0, 0);
                  const pixels = ctx.getImageData(0, 0, image.width, image.height).data;
                  let text = 0, colored = 0;
                  for (let i = 0; i < pixels.length; i += 4) {
                    const low = Math.min(pixels[i], pixels[i+1], pixels[i+2]);
                    const high = Math.max(pixels[i], pixels[i+1], pixels[i+2]);
                    if (high < 130 && high-low < 18) text++;
                    if (high-low > 60) colored++;
                  }
                  image.close();
                  return {dark_pixels:text, colored_pixels:colored};
                }""", base64.b64encode(data).decode())
                assert ink["dark_pixels"] > 1000 and ink["colored_pixels"] > 300, ink
                (out / "导图作品.png").write_bytes(data)
                record.update({"rendered_nodes": nodes.count(), "png_size": [width, height], "png_ink": ink})
            page.screenshot(path=str(out / (name + ".png")), animations="disabled")
            records[name] = record
            print(name, record, flush=True)
        ai_requests = [(method, urlsplit(url)) for method, url in requests if "/ai-platform/creation/" in url]
        origin = urlsplit(portal).netloc
        assert ai_requests and all(r.netloc == origin for _, r in ai_requests)
        assert sum(m == "POST" and r.path.endswith("/works") for m, r in ai_requests) == len(examples)
        assert any(r.path.endswith("/events") for _, r in ai_requests)
        assert not any("/admin-api/ai1/" in url or "/admin-api/ragflow/" in url or "/api/v1/agents/" in url for _, url in requests)
        browser.close()
        return {"signed_in_via_yudao": True, "same_origin_creation_api": True, "legacy_ai_calls": 0, "creations": records}


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--portal", required=True)
    parser.add_argument("--accounts", required=True, type=Path)
    parser.add_argument("--out", required=True, type=Path)
    parser.add_argument("--chromium", help="An installed Chromium executable; defaults to Playwright's Chromium")
    args = parser.parse_args()
    account = json.loads(args.accounts.read_text())["a-staff"]
    report = check_portal(args.portal.rstrip("/"), account, args.out, args.chromium)
    (args.out / "浏览器验收.json").write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n")
