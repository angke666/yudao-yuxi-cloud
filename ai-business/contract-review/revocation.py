"""Temporarily withdraw a synthetic employee's access to the v2 Agent and verify both releases."""
import argparse
import copy
from pathlib import Path

import httpx

from accept import api, login


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--url", required=True)
    parser.add_argument("--slug", required=True)
    parser.add_argument("--manager-token-file", required=True, type=Path)
    parser.add_argument("--v1-run", required=True)
    parser.add_argument("--v2-run", required=True)
    args = parser.parse_args()
    user = login("a-staff")
    v2 = "/" + args.v2_run
    work = api(user, "GET", v2)
    assert work["release"]["agent"] == args.slug and work["receipt"]
    with httpx.Client(base_url=args.url, headers={
        "Authorization": "Bearer " + args.manager_token_file.read_text().strip()
    }, timeout=20, follow_redirects=False) as manager:
        path = "/api/agent/" + args.slug
        me = manager.get("/api/auth/me")
        me.raise_for_status()
        original = manager.get(path)
        original.raise_for_status()
        share = original.json()["agent"]["share_config"]
        restricted = copy.deepcopy(share)
        owner = {"access_level": "user", "department_ids": [], "user_uids": [me.json()["uid"]]}
        restricted.update(read_scope=owner, manage_scope=owner)
        assert restricted != share
        try:
            manager.put(path, json={"share_config": restricted}).raise_for_status()
            api(user, "GET", v2, 403)
            api(user, "POST", v2 + "/confirm", 403)
            assert api(user, "GET", "/" + args.v1_run)["release"]["version"] == "v1"
        finally:
            current = manager.get(path)
            current.raise_for_status()
            actual = current.json()["agent"]["share_config"]
            if actual == restricted:
                manager.put(path, json={"share_config": share}).raise_for_status()
            elif actual != share:
                raise RuntimeError("Concurrent ACL change on test release")
        assert api(user, "GET", v2)["receipt"] == work["receipt"]
    print("v2 access withdrawn and restored; v1 kept its independent grant")


if __name__ == "__main__":
    main()
