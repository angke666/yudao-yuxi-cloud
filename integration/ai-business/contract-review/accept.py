"""Live workflow acceptance for the two synthetic tenant fixtures. Requires httpx."""
import json
import os
import sys
import time
from concurrent.futures import ThreadPoolExecutor
from decimal import Decimal
from pathlib import Path
from uuid import uuid4
sys.path.insert(0,str(Path(__file__).resolve().parents[1]/"creation/acceptance"))
from verify import Staff

BASE = os.environ.get("PORTAL_URL","http://127.0.0.1:18940")
ACCOUNTS = json.loads(Path(os.environ["TEST_ACCOUNTS"]).read_text())
def state_path():
    return Path(os.environ["TEST_RUN_STATE"])

def login(who):
    return Staff(BASE,ACCOUNTS[who]).http
def api(client,method,suffix="",code=0,**kwargs):
    r=client.request(method,"/ai-platform/reviews"+suffix,**kwargs)
    obj=r.json()
    assert obj.get("code")==code,(r.status_code,obj.get("code"),obj.get("msg"))
    return obj.get("data")
def begin(user,key):
    return api(user,"POST",json={"subject":"HT-204"},headers={"Idempotency-Key":key})
def ready(user,work):
    deadline=time.monotonic()+240
    while work["state"]=="running" and time.monotonic()<deadline:
        time.sleep(1)
        work=api(user,"POST","/"+work["id"]+"/refresh")
    assert work["state"] in ("waiting","done"),work["state"]
    return work
def first():
    state={}
    for side in ("a","b"):
        user=login(side+"-staff");key=str(uuid4());work=begin(user,key)
        state[side]={"key":key,"run":work["id"],"session":work["session"],"version":work["release"]["version"],"agent":work["release"]["agent"]}
        state_path().write_text(json.dumps(state))
        print(side,work["state"],work["release"]["version"],flush=True)
def check_usage(usage, test_pricing):
    assert usage and len({(row["engineRunId"], row["operationId"]) for row in usage}) == len(usage)
    priced = 0
    for row in usage:
        if not test_pricing:
            assert row["testAmount"] is None and row["priceVersion"] is None
            continue
        assert row["priceVersion"] == "test-cny-v1" and row["currency"] == "CNY"
        if any(row[field] is None for field in ("inputTokens", "outputTokens", "totalTokens")):
            assert row["testAmount"] is None
        else:
            assert row["testAmount"] is not None
            assert Decimal(row["testAmount"]) == Decimal("0.00001000") * row["totalTokens"]
            priced += 1
    if test_pricing:
        assert priced, "试算验收需要至少一条带完整实耗的模型回执"


def verify():
    state=json.loads(state_path().read_text())
    for side,expected,other in (("a",("松柏组","FJ-642"),"b"),("b",("云杉组","HX-318"),"a")):
        user=login(side+"-staff");saved=state[side];path="/"+saved["run"]
        replay=begin(user,saved["key"])
        assert replay["id"]==saved["run"] and replay["session"]==saved["session"] and replay["release"]["version"]==saved["version"]
        work=ready(user,replay);assert all(v in work["evidence"] for v in expected)
        usage = api(user, "GET", path + "/usage")
        check_usage(usage, work["release"]["testPricing"])
        api(login(other + "-staff"), "GET", path + "/usage", 404)
        api(login(other+"-staff"),"GET",path,404)
        api(login(side+"-studio"),"GET",path,404)
        api(login(side+"-studio"),"POST",path+"/confirm",403)
        api(user,"POST",code=409,json={"subject":"HT-999"},headers={"Idempotency-Key":saved["key"]})
        with ThreadPoolExecutor(max_workers=6) as pool:
            receipts=list(pool.map(lambda _:api(user,"POST",path+"/confirm"),range(12)))
        assert len(set(receipts))==1 and api(user,"GET",path)["state"]=="done"
        assert api(user, "GET", path + "/usage") == usage
        print(side,"source and registry matched, owner isolation, approval replay 12/1",flush=True)
    user=login("a-staff");new=begin(user,str(uuid4()))
    assert new["release"]["version"]!=state["a"]["version"] and new["release"]["agent"]!=state["a"].get("agent","")
    work=ready(user,new);assert "松柏组" in work["evidence"];print("new release verified",work["release"]["version"],flush=True)
if __name__=="__main__":
    {"start":first,"verify":verify}[sys.argv[1]]()
