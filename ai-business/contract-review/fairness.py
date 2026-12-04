"""Local noisy-neighbour test using live Agent, RAG and contract MCP work."""
from concurrent.futures import ThreadPoolExecutor
import json,sys,time,threading
from pathlib import Path
from uuid import uuid4
from accept import login,api,begin,ready
from load import metrics

users=[login("a-staff"),login("b-staff")]
stop=threading.Event();samples=[];errors=[]
def monitor():
    while not stop.is_set():
        start=time.monotonic()
        try:
            response=users[1].get("/system/auth/get-permission-info");assert response.json()["code"]==0
            samples.append(time.monotonic()-start)
        except Exception as exc:errors.append(type(exc).__name__)
        stop.wait(.5)
def run(side):
    start=time.monotonic()
    try:
        w=begin(users[side],str(uuid4()));admit=time.monotonic()-start
        w=ready(users[side],w)
        assert ("FJ-642","HX-318")[side] in w["evidence"]
        return {"tenant":"AB"[side],"admission_s":round(admit,3),"total_s":round(time.monotonic()-start,3),"valid":True}
    except Exception as exc:return {"tenant":"AB"[side],"total_s":round(time.monotonic()-start,3),"valid":False,"error":type(exc).__name__}
thread=threading.Thread(target=monitor);thread.start()
try:
    with ThreadPoolExecutor(max_workers=8) as pool:
        jobs=[pool.submit(run,0) for _ in range(6)]
        time.sleep(2)
        jobs.extend(pool.submit(run,1) for _ in range(2))
        rows=[work.result() for work in jobs]
finally:
    stop.set();thread.join()
result={"setup":"6 tenant A jobs, then 2 tenant B jobs after 2s; single local inference slot","jobs":rows,
        "system_permission":metrics(samples) if samples else None,"system_errors":len(errors)}
Path(sys.argv[1]).write_text(json.dumps(result,indent=2)+"\n");print(result,flush=True)
