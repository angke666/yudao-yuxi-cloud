"""Round-trip a binary workspace file and install a personal Skill on a disposable test tenant."""

import argparse
import hashlib
import io
import json
import sys
import zipfile
from pathlib import Path
from uuid import uuid4

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "creation/acceptance"))
from verify import Staff


def check(base, accounts):
    client = Staff(base, accounts["a-operator"]).http
    prefix = "/ai-platform/studio/api"

    def req(verb, path, **kwargs):
        r = client.request(verb, prefix + path, **kwargs)
        if r.status_code >= 400:
            raise AssertionError((verb, path, r.status_code, r.text[:200]))
        return r

    slug = "studio-skill-" + uuid4().hex[:8]
    raw = io.BytesIO()
    with zipfile.ZipFile(raw, "w") as z:
        z.writestr(
            "SKILL.md",
            "---\nname: "
            + slug
            + "\nslug: "
            + slug
            + "\ndescription: 合成岗位说明\n---\n\n请根据已授权的资料回答问题。\n",
        )
    prepared = req(
        "POST", "/skills/import/prepare", files={"file": (slug + ".zip", raw.getvalue(), "application/zip")}
    ).json()
    draft = prepared["data"]
    confirmed = req("POST", "/skills/install-drafts/" + draft["draft_id"] + "/confirm", json={"slugs": [slug]}).json()
    assert slug in json.dumps(confirmed)
    skills = req("GET", "/skills/accessible").json()
    assert slug in json.dumps(skills)
    result = {"skill_import_and_reread": True}
    fname = "studio-" + uuid4().hex[:8] + ".txt"
    data = (b"Native workspace integrity 0123456789\n" * 600000)[: 17 * 1024 * 1024]
    uploaded = req(
        "POST", "/workspace/upload", data={"parent_path": "/"}, files={"files": (fname, data, "text/plain")}
    ).json()
    assert fname in json.dumps(uploaded), uploaded
    path = "/" + fname
    content = req("GET", "/workspace/download", params={"path": path}).content
    assert hashlib.sha256(data).digest() == hashlib.sha256(content).digest()
    req("DELETE", "/workspace/file", params={"path": path})
    result["workspace_download_matches_bytes"] = len(data)
    return result


if __name__ == "__main__":
    ap = argparse.ArgumentParser()
    ap.add_argument("--portal", required=True)
    ap.add_argument("--accounts", required=True, type=Path)
    ap.add_argument("--out", required=True, type=Path)
    a = ap.parse_args()
    out = check(a.portal, json.loads(a.accounts.read_text()))
    a.out.write_text(json.dumps(out, indent=2) + "\n")
    print(out)
