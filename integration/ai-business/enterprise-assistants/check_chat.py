"""Verify reusable employee chat APIs against two synthetic companies on the real gateway."""
import json
import os
import sys
import time
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from uuid import uuid4

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "creation/acceptance"))
from verify import Staff

def check(base, accounts):
    employees = {name: Staff(base, accounts[name]).http for name in ("a-staff", "b-staff", "a-studio", "a-operator")}
    def call(user, method, path, expect=0, **kwargs):
        response = employees[user].request(method, "/ai-platform/assistants/" + path, **kwargs)
        body = response.json()
        assert body.get("code") == expect, (path, response.status_code, body.get("code"), body.get("msg"))
        return body.get("data")
    def reply(user, path, count):
        deadline = time.monotonic() + 180
        while time.monotonic() < deadline:
            messages = call(user, "GET", path)["messages"]
            answers = [m["text"] for m in messages if m["role"] == "assistant"]
            if len(answers) >= count:
                return answers[-1]
            time.sleep(1)
        raise AssertionError("timed out waiting for model answer")
    assert set(call("a-staff", "GET", "catalog")) == {"helpdesk", "support"}
    assert call("b-staff", "GET", "catalog") == ["support"]
    call("a-operator", "GET", "catalog", 403)
    def scenario(name, code, expected):
        path = code + "/sessions"
        question = "我的测试标记是 RP-296。请告诉我售后服务编号。" if code == "support" else "报修设备用什么服务编号？"
        headers = {"Idempotency-Key": str(uuid4())}
        available_models = call(name, "GET", code + "/models")
        payload = {"text": question}
        if available_models:
            payload["model"] = available_models[0]
        call(name, "POST", path, 403, json={"text": question, "model":"qa-unlisted-model"}, headers={"Idempotency-Key":str(uuid4())})
        session = call(name, "POST", path, json=payload, headers=headers)
        sid = session["id"]
        assert call(name, "POST", path, json=payload, headers=headers)["id"] == sid
        call(name, "POST", path, 409, json={"text": "换问题"}, headers=headers)
        thread = path + "/" + sid
        first = reply(name, thread, 1)
        assert expected in first and not any(x in first for x in {"AC-731","BX-509","IT-826"} - {expected}),first
        assert any(s["id"]==sid for s in call(name, "GET", path))
        call("b-staff" if name=="a-staff" else "a-staff", "GET", thread,403 if code=="helpdesk" and name=="a-staff" else 404)
        if name=="a-staff":
            call("a-studio","GET",thread,404)
            if code=="support":
                call(name,"GET","helpdesk/sessions/"+sid,404)
                follow = {"text":"上一条我提供的测试标记是什么？请只回复标记。"}
                if available_models:
                    follow["model"] = available_models[0]
                msg_headers={"Idempotency-Key":str(uuid4())}
                for _ in range(2):
                    call(name,"POST",thread+"/messages",json=follow,headers=msg_headers)
                assert "RP-296" in reply(name,thread,2)
                history=call(name,"GET",thread)["messages"]
                assert sum(m["role"]=="user" for m in history)==2
        return {"tenant":name[0],"assistant":code,"expected_faq":expected}
    with ThreadPoolExecutor(max_workers=3) as pool:
        results=list(pool.map(lambda args:scenario(*args),[("a-staff","support","AC-731"),("b-staff","support","BX-509"),("a-staff","helpdesk","IT-826")]))
    return {"real_model":True,"scenarios":results,"multi_turn_recall":True,"replayed_followup_once":True,
            "wrong_tenant_blocked":True,"wrong_employee_blocked":True,"wrong_assistant_blocked":True,"ungranted_role":403}

if __name__ == "__main__":
    report=check(os.environ["PORTAL_URL"],json.loads(Path(os.environ["TEST_ACCOUNTS"]).read_text()))
    print(json.dumps(report,ensure_ascii=False,indent=2))
