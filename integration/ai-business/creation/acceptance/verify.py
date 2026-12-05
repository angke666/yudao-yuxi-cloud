"""Check a live single-engine gateway using four synthetic employee accounts. No credentials enter the result."""
import argparse
import json
import re
import time
from pathlib import Path
from uuid import uuid4
from zipfile import ZipFile

import httpx


class Staff:
    def __init__(self, base, account):
        self.http = httpx.Client(base_url=base.rstrip("/")+"/admin-api", timeout=150, trust_env=False)
        tenant = self.http.get("/system/tenant/get-id-by-name", params={"name":account["tenant"]}).json()["data"]
        assert tenant == account["tenantId"]
        self.http.headers["tenant-id"] = str(tenant)
        auth = self.http.post("/system/auth/login",json={k:account[k] for k in ("username","password")}).json()
        assert auth["code"] == 0
        self.http.headers["Authorization"] = "Bearer "+auth["data"]["accessToken"]
        info=self.http.get("/system/auth/get-permission-info").json()["data"]
        self.tenant=tenant
        self.uid=info["user"]["id"]
        self.granted="ai-platform:creation:use" in info["permissions"]

    def call(self,method,path,expect=0,**kwargs):
        r=self.http.request(method,"/ai-platform/creation"+path,**kwargs)
        obj=r.json()
        assert obj.get("code")==expect,(method,path,r.status_code,obj.get("code"),obj.get("msg"))
        return obj.get("data")

    def submit(self,body,key):
        return self.call("POST","/works",json=body,headers={"Idempotency-Key":key})

    def observe(self,sid):
        events=[]
        result=None
        with self.http.stream("GET","/ai-platform/creation/works/"+sid+"/events",headers={"Accept":"text/event-stream"}) as r:
            assert r.status_code==200 and r.headers["content-type"].startswith("text/event-stream")
            typ=""
            for line in r.iter_lines():
                if line.startswith("event:"): typ=line[6:].strip()
                if line.startswith("data:"):
                    events.append(typ)
                    payload=json.loads(line[5:])
                    if typ=="fault":raise AssertionError(payload)
                    if typ=="result": result=payload
        assert result and result["status"]=="completed",(events[-4:],result and result["status"])
        return events,result


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--gateway",required=True)
    parser.add_argument("--accounts",required=True,type=Path)
    parser.add_argument("--bindings",required=True,type=Path)
    parser.add_argument("--yuxi",required=True)
    parser.add_argument("--jar",required=True,type=Path)
    parser.add_argument("--out",required=True,type=Path)
    a=parser.parse_args()
    accounts=json.loads(a.accounts.read_text())
    bindings=json.loads(a.bindings.read_text())
    users={k:Staff(a.gateway,accounts[k]) for k in ("a-staff","b-staff","a-studio","a-operator")}
    writer=users["a-staff"]; translator=users["b-staff"]
    assert writer.granted and translator.granted and users["a-studio"].granted and not users["a-operator"].granted
    users["a-operator"].call("GET","/kinds",403)
    documented = writer.http.get("/ai-platform/v3/api-docs").json()["paths"]
    prefix = "/admin-api/ai-platform/creation"
    operations = sorted(f"{method.upper()} {path[len(prefix):]}" for path, methods in documented.items()
                        if path.startswith(prefix + "/") for method in methods if method in {"get","post","delete"})
    expected_operations = {"GET /kinds", "POST /works", "GET /works", "GET /works/{id}",
                           "GET /works/{id}/events", "POST /works/{id}/cancel", "DELETE /works/{id}"}
    assert set(operations) == expected_operations
    old={}
    for path in ("/ai1/write/page","/ai1/mind-map/page","/ragflow/assistants"):
        resp=writer.http.get(path)
        assert resp.status_code==404 or resp.json()["code"]==404
        old[path]="not routed"
    with ZipFile(a.jar) as z:
        libs=[n.split("/")[-1] for n in z.namelist() if n.startswith("BOOT-INF/lib/")]
        assert not any("spring-ai-" in n or n.startswith(("yudao-module-ai-server-","yudao-module-ragflow-")) for n in libs)
    report={"engine":"Yuxi v0.8.0 public Agent sessions and worker","old_ai_routes":old,
            "adapter_has_legacy_engine_libraries":False,"permission_denied_code":403,"documented_operations":operations,"works":{}}
    cases=[
        ("writing",writer,{"title":"到货通知","source":"合成验收材料：货品编号 QH-731，交接时间 16:25。","style":"商务回复","instructions":"写一段简短中文回复，保留编号和时间。"},["QH-731","16:25"]),
        ("translation",translator,{"title":"会议通知","source":"会议将于周五 14:20 开始。编号 RK-509。","language":"英文","instructions":"保留 24 小时制、编号与数字。"},["Friday","14:20","RK-509"]),
        ("mindmap",writer,{"title":"新员工培训","source":"入职准备包含工牌、资料领取。安全培训包含演练、签到。","instructions":"以入职准备、安全培训为分支。"},["入职","安全"])
    ]
    for kind,user,fields,expected in cases:
        body={"kind":kind,**fields};key=str(uuid4())
        work=user.submit(body,key);sid=work["id"]
        ev,finished=user.observe(sid)
        saved=user.call("GET","/works/"+sid)
        assert saved["content"]==finished["content"] and saved["content"]
        assert all(val.lower() in saved["content"].lower() for val in expected),(kind,saved["content"][:420])
        if kind=="mindmap":
            assert len(re.findall(r"^##\s+",saved["content"],re.M))>=2 and re.search(r"^[-*]\s+",saved["content"],re.M),saved["content"][:420]
            labels = [label.strip().strip("*") for label in re.findall(r"^(?:#{2,6}\s+|\s*[-*]\s+)(.+)$",saved["content"],re.M)]
            assert all(label and label in fields["source"] for label in labels), labels
            assert all(item in saved["content"] for item in ("工牌","资料领取","演练","签到"))
        assert sid in {v["id"] for v in user.call("GET","/works",params={"kind":kind})["items"]}
        assert user.submit(body,key)["id"]==sid
        user.call("POST","/works",409,json={**body,"title":body["title"]+"变更"},headers={"Idempotency-Key":key})
        foreign=translator if user==writer else writer
        foreign.call("GET","/works/"+sid,404)
        if user==writer: users["a-studio"].call("GET","/works/"+sid,404)
        bound=bindings[str(user.tenant)]
        headers={"Authorization":"Bearer "+bound["app-key"],"X-End-User-Id":f"tenant-{user.tenant}-employee-{user.uid}"}
        with httpx.Client(base_url=a.yuxi.rstrip("/")+"/api/v1/agents",headers=headers,trust_env=False) as engine:
            original=engine.get("/sessions/"+sid);original.raise_for_status()
            assert original.json()["agent"]["id"]==bound["agents"][kind]
            turns=engine.get("/sessions/"+sid+"/turns").json()["data"]; assert len(turns)==1
            tr=engine.get("/sessions/"+sid+"/turns/"+turns[0]["id"]).json()
            texts=[p["text"] for x in tr["yuxi"]["output"] if x.get("role")=="assistant" for p in x["content"] if p.get("type")=="output_text"]
            assert saved["content"]=="".join(texts)
        report["works"][kind]={"delta_frames":ev.count("delta"),"matches_fixture":True,"model":original.json()["agent"]["model"],
                               "yuxi_turns_after_replay":1,"idempotency_conflict":409,"foreign_history":404,
                               "correct_reader_history":True,"content_chars":len(saved["content"]),
                               "input_tokens":saved["inputTokens"],"output_tokens":saved["outputTokens"]}
        if kind == "mindmap":
            report["works"][kind]["non_root_labels_verbatim_from_source"] = len(labels)
        print(kind,'passed',report["works"][kind],flush=True)
    writer.call("POST","/works",400,json={"kind":"translation","title":"缺原文","language":"英文"},headers={"Idempotency-Key":str(uuid4())})
    transient = writer.submit({"kind":"writing","title":"归档流程演练","source":"验收专用",
        "instructions":"分六十段详细讲解图书馆如何整理分类，每段至少五十字。","style":"文章"},str(uuid4()))["id"]
    deadline = time.monotonic() + 35
    while writer.call("GET","/works/"+transient)["status"] != "in_progress":
        assert time.monotonic() < deadline, "The synthetic work never entered the running state"
        time.sleep(0.12)
    writer.call("DELETE","/works/"+transient,409)
    writer.call("POST","/works/"+transient+"/cancel",headers={"Idempotency-Key":str(uuid4())})
    deadline = time.monotonic() + 45
    while writer.call("GET","/works/"+transient)["status"] != "cancelled":
        assert time.monotonic() < deadline, "The worker did not confirm cancellation"
        time.sleep(0.25)
    writer.call("DELETE","/works/"+transient)
    writer.call("GET","/works/"+transient,404)
    assert transient not in {item["id"] for item in writer.call("GET","/works",params={"kind":"writing"})["items"]}
    report["lifecycle"]={"archive_running_code":409,"worker_after_cancel":"cancelled","archived_detail_code":404,
                         "archived_work_absent_from_list":True}
    a.out.parent.mkdir(parents=True,exist_ok=True)
    a.out.write_text(json.dumps(report,ensure_ascii=False,indent=2)+"\n")


if __name__=="__main__":
    main()
