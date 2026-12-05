"""Measure completions and HTTP latency on the real tenant endpoints. Use synthetic fixtures only."""
from concurrent.futures import ThreadPoolExecutor
import json,math,os,sys,time
from pathlib import Path
from uuid import uuid4
from accept import login,api,begin,ready

def metrics(points):
    data=sorted(points)
    def percentile(q):return round(data[math.ceil(len(data)*q)-1],3)
    return {"n":len(data),"p50_s":percentile(.5),"p95_s":percentile(.95),"max_s":round(max(data),3)}
def run():
    samples={}
    users=[login("a-staff"),login("b-staff")]
    def job(i):
        start=time.monotonic();user=users[i%2];w=begin(user,str(uuid4()));accepted=time.monotonic()-start
        w=ready(user,w);valid=("FJ-642","HX-318")[i%2] in (w["evidence"] or "")
        return accepted,time.monotonic()-start,valid
    def ordinary(i):
        start=time.monotonic();r=users[i%2].get("/system/auth/get-permission-info");assert r.json()["code"]==0
        return time.monotonic()-start
    def history(i):
        start=time.monotonic();api(users[i%2],"GET");return time.monotonic()-start
    for n in (1,4):
        start=time.monotonic()
        with ThreadPoolExecutor(max_workers=n) as ai, ThreadPoolExecutor(max_workers=8) as io:
            futures=[ai.submit(job,i) for i in range(n)]
            permission=list(io.map(ordinary,range(64)))
            history_reads=list(io.map(history,range(64)))
            rows=[f.result() for f in futures]
        samples[str(n)]={"admission":metrics([r[0] for r in rows]),"end_to_end":metrics([r[1] for r in rows]),
            "permission_info":metrics(permission),"workflow_history":metrics(history_reads),"two_source_success":sum(r[2] for r in rows),
            "elapsed_s":round(time.monotonic()-start,2)}
        print(n,samples[str(n)],flush=True)
        Path(sys.argv[1]).write_text(json.dumps(samples,ensure_ascii=False,indent=2)+"\n")
if __name__=="__main__":run()
