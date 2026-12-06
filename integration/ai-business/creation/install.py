"""Install the creation definitions into a tenant-owned Yuxi account through its management API."""
import argparse
import json
import re
from pathlib import Path
from urllib.error import HTTPError
from urllib.parse import urlsplit
from urllib.request import HTTPRedirectHandler, Request, build_opener


class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


def install(url, token, prefix, model, profiles=None):
    endpoint = urlsplit(url)
    if endpoint.scheme not in {"http", "https"} or not endpoint.hostname or endpoint.username or endpoint.password or endpoint.query or endpoint.fragment:
        raise ValueError("Invalid Yuxi URL")
    if not re.fullmatch(r"[a-z][a-z0-9-]{0,39}", prefix):
        raise ValueError("Use a lowercase tenant-specific prefix of up to 40 characters")
    opener = build_opener(NoRedirect())
    def request(method, path, body=None, optional=False):
        data = json.dumps(body, ensure_ascii=False).encode() if body is not None else None
        req = Request(url.rstrip("/") + path, method=method, data=data,
                      headers={"Authorization": "Bearer " + token, "Content-Type": "application/json"})
        try:
            with opener.open(req, timeout=30) as response:
                return json.load(response)
        except HTTPError as error:
            if optional and error.code == 404:
                return None
            raise RuntimeError(f"{method} {path} returned HTTP {error.code}") from None
    uid = request("GET", "/api/auth/me")["uid"]
    audience = {"access_level": "user", "department_ids": [], "user_uids": [uid]}
    sharing = {"version": 2, "read_scope": audience, "manage_scope": audience}
    if profiles is None:
        profiles = json.loads(Path(__file__).with_name("agents.json").read_text())
    result = {}
    for kind, profile in profiles.items():
        slug = f"{prefix}-{kind}"
        backend_id = profile.get("backend_id", "ChatbotAgent")
        context = {"model": model, "system_prompt": profile["system_prompt"], "tools": [], "mcps": [],
                   "knowledges": [], "skills": [], "preload_skills": []}
        for field in ("tools", "mcps", "knowledges", "skills", "preload_skills"):
            if field in profile:
                context[field] = profile[field]
        existing = request("GET", "/api/agent/" + slug, optional=True)
        if existing is None:
            request("POST", "/api/agent", {"slug": slug, "name": profile["name"], "description": profile.get("description", "企业单引擎创作坊"),
                    "backend_id": backend_id, "visibility": "shared", "share_config": sharing,
                    "config_json": {"context": context}})
        saved = request("GET", "/api/agent/" + slug)["agent"]
        if saved.get("backend_id") != backend_id:
            raise RuntimeError(f"{slug}: expected backend {backend_id!r}, found {saved.get('backend_id')!r}")
        actual = saved.get("config_json", {}).get("context", {})
        if (saved.get("visibility") != "shared"
                or any(actual.get(k) != v for k, v in context.items())
                or saved.get("share_config") != sharing):
            raise RuntimeError(f"{slug}: existing definition or access scope does not match the requested installation")
        result[kind] = slug
    return result


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--url", required=True)
    parser.add_argument("--prefix", required=True)
    parser.add_argument("--model", required=True)
    parser.add_argument("--token-file", required=True, type=Path)
    args = parser.parse_args()
    print(json.dumps(install(args.url, args.token_file.read_text().strip(), args.prefix, args.model), ensure_ascii=False))
