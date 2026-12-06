"""Publish tenant-owned Agent definitions from a business manifest or company FAQ."""
import argparse
import json
import re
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


def publish_definition(url, token, prefix, model, definition):
    """Publish one versioned business assistant with explicit resource choices."""
    fields = {"tools", "mcps", "knowledges", "skills", "preload_skills"}
    if not isinstance(definition, dict) or set(definition) - (fields | {"code", "name", "description", "system_prompt", "backend_id"}):
        raise ValueError("Unknown business assistant field")
    if "backend_id" in definition:
        backend_id = definition["backend_id"]
        if not isinstance(backend_id, str) or not 1 <= len(backend_id) <= 64 or backend_id != backend_id.strip():
            raise ValueError("backend_id must be a registered backend ID of 1–64 characters without surrounding whitespace")
    code = definition.get("code")
    if not isinstance(code, str) or not re.fullmatch(r"[a-z][a-z0-9-]{0,47}", code) or len(prefix + "-" + code) > 64:
        raise ValueError("Invalid assistant code or versioned slug length")
    for key in ("name", "system_prompt"):
        if not isinstance(definition.get(key), str) or not definition[key].strip():
            raise ValueError("Missing " + key)
    for key in fields:
        values = definition.get(key, [])
        if not isinstance(values, list) or not all(isinstance(v, str) and v.strip() for v in values):
            raise ValueError(key + " must be an explicit list of resource IDs")
    return install(url, token, prefix, model, {code: definition})


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    for arg in ("url", "prefix", "model"):
        cli.add_argument("--" + arg, required=True)
    cli.add_argument("--token-file", type=Path, required=True)
    source = cli.add_mutually_exclusive_group(required=True)
    source.add_argument("--faq", type=Path)
    source.add_argument("--definition", type=Path, help="JSON business assistant definition")
    cli.add_argument("--internal-faq", type=Path)
    args = cli.parse_args()
    token = args.token_file.read_text().strip()
    if args.definition:
        if args.internal_faq:
            cli.error("--internal-faq requires --faq")
        result = publish_definition(args.url, token, args.prefix, args.model, json.loads(args.definition.read_text()))
    else:
        result = publish(args.url, token, args.prefix, args.model, args.faq.read_text(),
                         args.internal_faq.read_text() if args.internal_faq else None)
    print(json.dumps(result))
