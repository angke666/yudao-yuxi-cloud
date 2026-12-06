"""Compare Yudao's assigned AI menus with local provisioning and actual entry responses."""
from contextlib import closing
from urllib.parse import parse_qs

import argparse
import json
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "creation/acceptance"))
from verify import Staff


def pages(menus, in_ai=False):
    for menu in menus:
        component = (menu.get("component") or "").split("?", 1)[0]
        if component == "ai-platform/studio/index":
            section = parse_qs(menu["component"].partition("?")[2]).get("section", [menu["path"]])[-1]
            yield menu["name"], "studio", "/studio/entry/" + section
        elif component in ENTRIES:
            key, path = ENTRIES[component]
            yield menu["name"], key, path
        elif component and (in_ai or component.startswith("ai-platform/")):
            yield menu["name"], "unknown", component
        nested = in_ai or menu.get("path", "").strip("/") in {"ai-workshop", "ai-studio", "mobile-ops"}
        yield from pages(menu.get("children") or [], nested)


ENTRIES = {"ai-platform/creation/index": ("creation", "/creation/kinds"),
           "ai-platform/assistant/index": ("assistants", "/assistants/catalog/entries"),
           "ai-platform/review/index": ("reviews", "/reviews"),
           "ai-platform/usage/index": ("usage", "/usage/mine"),
           "mobile-app/settings/index": ("mobile", "/mobile-app/settings")}


def check(portal, account):
    with closing(Staff(portal, account).http) as http:
        def read(path):
            response = http.get(path)
            body = response.json()
            if response.is_error or body.get("code", 0) != 0:
                raise RuntimeError(f"{response.status_code}: {body.get('detail') or body.get('msg')}")
            return body.get("data", body)

        menus = read("/system/auth/get-permission-info")["menus"]
        access = read("/ai-platform/menu-access")
        rows = []
        for name, feature, path in pages(menus):
            if feature == "unknown":
                rows.append((name, f"入口异常 未登记的组件 {path}"))
                continue
            if not access.get(feature, feature in {"mobile", "usage"}):
                rows.append((name, "未配置，门户隐藏"))
                continue
            try:
                data = read("/ai-platform" + path)
                if feature == "studio":
                    me = read("/ai-platform/studio/api/auth/me")
                    if not me.get("uid"):
                        raise ValueError("工作台身份缺少 uid")
                rows.append((name, "可进入，目录为空" if feature == "assistants" and not data else "可进入"))
            except (RuntimeError, ValueError) as error:
                rows.append((name, "入口异常 " + str(error)))
        return rows


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--portal", required=True)
    parser.add_argument("--accounts", type=Path, required=True, help="Private synthetic account fixture file")
    parser.add_argument("--account", required=True, help="Key of the authorized account in this fixture")
    parser.add_argument("--expect-entry", action="append", help="Expected accessible page name; repeat for the complete fixture set")
    args = parser.parse_args()
    result = check(args.portal, json.loads(args.accounts.read_text())[args.account])
    print(json.dumps(result, ensure_ascii=False, indent=2))
    if args.expect_entry is not None:
        actual = sorted(name for name, status in result if status.startswith("可进入"))
        if actual != sorted(args.expect_entry):
            raise SystemExit(f"入口不匹配：期望 {sorted(args.expect_entry)}，实际 {actual}")
    sys.exit(any(status.startswith("入口异常") for _, status in result))
