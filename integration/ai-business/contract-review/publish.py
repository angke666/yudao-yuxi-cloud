"""Publish a new immutable contract-assistant slug using Yuxi's bundled knowledge skill."""
import argparse
import io
import json
import re
from pathlib import Path
from zipfile import ZipFile

import httpx

PROMPT = ("你是合同审核助手。回答前先调用 lookup_contract 读取实时合同状态和流转号，再用 list_kbs 取得当前"
          "授权库并用 query_kb 检索合同审核规则，最后用中文直接回答状态、流转号和复核组并标注来源。"
          "只复述工具读到的值。任一来源不可用就说明对应内容不可用，可以回答已查到的部分。")

def publish(args):
    if not re.fullmatch(r"[a-z][a-z0-9-]{0,48}",args.slug):
        raise ValueError("Invalid release slug")
    skill_path=args.yuxi/"backend/yuxi/modules/extensions/skills/builtin/knowledge-base/SKILL.md"
    skill=skill_path.read_text()
    for field in ("name","slug"):
        skill=skill.replace(f"{field}: knowledge-base", f"{field}: {args.slug}-knowledge",1)
    archive=io.BytesIO()
    with ZipFile(archive,"w") as z:
        z.writestr("SKILL.md",skill)
    context={"model":args.model,"system_prompt":PROMPT,"tools":[],"mcps":[args.mcp],"knowledges":[args.knowledge],"skills":[],"preload_skills":[]}
    share=json.loads(args.share.read_text())
    spec={"name":args.name,"slug":args.slug,"backend_id":"ChatbotAgent","visibility":"shared","share_config":share,"config_json":{"context":context}}
    with httpx.Client(base_url=args.url,headers={"Authorization":"Bearer "+args.token_file.read_text().strip()},timeout=45,follow_redirects=False) as http:
        path="/api/agent/"+args.slug
        result=http.get(path)
        if result.status_code==404:
            http.post("/api/agent/with-skill",data={"agent":json.dumps(spec,ensure_ascii=False)},
                      files={"file":("knowledge.zip",archive.getvalue(),"application/zip")}).raise_for_status()
        else:
            result.raise_for_status()
        response=http.get(path);response.raise_for_status();agent=response.json()["agent"]
        actual=agent["config_json"]["context"]
        if (agent["share_config"]!=share or agent["backend_id"]!="ChatbotAgent" or
                any(actual.get(k)!=context[k] for k in ("model","system_prompt","mcps","knowledges"))):
            raise ValueError("Release slug already contains another configuration")
        print("verified",args.slug)
if __name__=="__main__":
    p=argparse.ArgumentParser(description=__doc__)
    for arg in ("url","name","slug","knowledge","mcp","model"):
        p.add_argument("--"+arg,required=True)
    for arg in ("yuxi","token-file","share"):
        p.add_argument("--"+arg,type=Path,required=True)
    publish(p.parse_args())
