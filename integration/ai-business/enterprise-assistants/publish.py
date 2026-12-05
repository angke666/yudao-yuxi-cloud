"""Install tenant-owned read-only support and helpdesk Agents using a supplied company FAQ."""
import argparse
from pathlib import Path
import sys

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "creation"))
from install import install


def publish(url, token, prefix, model, faq, internal=None):
    profiles = {}
    for code, label, material in (("support", "企业客服", faq), ("helpdesk", "内部服务台", internal)):
        if material is None:
            continue
        if not material.strip() or len(material) > 8000:
            raise ValueError("Provide 1–8000 characters of approved FAQ text per assistant")
        profiles[code] = {"name": label, "description": "员工入口的只读企业问答示例",
            "system_prompt": f"你是{label}。用中文简洁回答，可结合本会话此前消息。涉及公司事实时仅依据以下已批准的服务说明。"
            "没有依据时说明需要人工核实。不要宣称已创建工单、已经退款或已联系真人。"
            "保留服务编号、时间和联系渠道。\n企业服务说明：\n" + material}
    return install(url, token, prefix, model, profiles)


if __name__ == "__main__":
    import json
    cli = argparse.ArgumentParser(description=__doc__)
    for arg in ("url", "prefix", "model"):
        cli.add_argument("--" + arg, required=True)
    cli.add_argument("--token-file", type=Path, required=True)
    cli.add_argument("--faq", type=Path, required=True)
    cli.add_argument("--internal-faq", type=Path)
    args = cli.parse_args()
    print(json.dumps(publish(args.url, args.token_file.read_text().strip(), args.prefix, args.model,
                             args.faq.read_text(), args.internal_faq.read_text() if args.internal_faq else None)))
