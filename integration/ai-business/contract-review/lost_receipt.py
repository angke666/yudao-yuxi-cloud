"""Discard a real confirmation response, restart an isolated adapter, then retry through the portal."""
import argparse
import http.client
import json
from pathlib import Path
import subprocess
import time
from urllib.parse import urlsplit
from uuid import uuid4
from accept import login, api, begin, ready

def main():
    ap=argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--replica",required=True)
    ap.add_argument("--restart-test-replica",required=True,type=Path)
    ap.add_argument("--out",required=True,type=Path)
    args=ap.parse_args()
    addr=urlsplit(args.replica)
    if addr.hostname not in {"127.0.0.1","localhost"}: raise ValueError("Use a dedicated loopback replica")
    user=login("a-staff");key=str(uuid4());run=ready(user,begin(user,key));path="/"+run["id"]
    assert run["state"]=="waiting"
    # Send a normal authenticated request. Deliberately never read its HTTP response.
    conn=http.client.HTTPConnection(addr.hostname,addr.port,timeout=10)
    conn.request("POST","/admin-api/ai-platform/reviews"+path+"/confirm",body=b"",headers={
        "Authorization":user.headers["Authorization"],"tenant-id":user.headers["tenant-id"]})
    deadline=time.monotonic()+20
    while time.monotonic()<deadline:
        persisted=api(user,"GET",path)
        if persisted["state"]=="done":break
        time.sleep(.15)
    assert persisted["state"]=="done" and persisted["receipt"]
    subprocess.run([str(args.restart_test_replica)],check=True)
    conn.close()
    replay=api(user,"POST",path+"/confirm")
    assert replay==persisted["receipt"] and begin(user,key)["id"]==run["id"]
    args.out.write_text(json.dumps({"run":run["id"],"confirmed_before_replica_exit":True,
        "client_read_original_response":False,"same_receipt_on_retry":True,"same_run_on_replay":True},indent=2)+"\n")
    print("lost response, replica process loss, identical durable receipt",flush=True)
if __name__=="__main__":main()
