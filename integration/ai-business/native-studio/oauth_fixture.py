"""Verify native OAuth browser binding on an isolated tenant with a loopback-only synthetic provider."""

import argparse
import base64
import hashlib
import json
import secrets
import sys
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import parse_qs, urlencode, urlsplit
from uuid import uuid4
import httpx

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "creation/acceptance"))
from verify import Staff


def verify(portal, account):
    external = "http://host.docker.internal:18947"
    callback = portal.rstrip("/") + "/admin-api/ai-platform/studio/oauth/callback"
    codes = {}
    steps = []

    class Provider(BaseHTTPRequestHandler):
        def log_message(self, *args):
            pass

        def reply(self, data, status=200, **headers):
            body = json.dumps(data).encode()
            self.send_response(status)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(body)))
            for k, v in headers.items():
                self.send_header(k, v)
            self.end_headers()
            self.wfile.write(body)

        def do_GET(self):
            path = urlsplit(self.path)
            steps.append(path.path)
            if path.path == "/mcp":
                return self.reply(
                    {},
                    401,
                    **{
                        "WWW-Authenticate": 'Bearer resource_metadata="'
                        + external
                        + '/.well-known/oauth-protected-resource/mcp"'
                    },
                )
            if path.path == "/.well-known/oauth-protected-resource/mcp":
                return self.reply({"resource": external + "/mcp", "authorization_servers": [external + "/issuer"]})
            if path.path == "/.well-known/oauth-authorization-server/issuer":
                return self.reply(
                    {
                        "issuer": external + "/issuer",
                        "authorization_endpoint": external + "/authorize",
                        "token_endpoint": external + "/token",
                        "registration_endpoint": external + "/register",
                        "code_challenge_methods_supported": ["S256"],
                        "token_endpoint_auth_methods_supported": ["none"],
                        "scopes_supported": ["read"],
                    }
                )
            if path.path == "/authorize":
                q = parse_qs(path.query)
                assert q["redirect_uri"] == [callback] and q["code_challenge_method"] == ["S256"]
                code = secrets.token_urlsafe(24)
                codes[code] = q["code_challenge"][0]
                return self.reply({}, 302, Location=callback + "?" + urlencode({"state": q["state"][0], "code": code}))
            self.reply({}, 404)

        def do_POST(self):
            steps.append(self.path)
            raw = self.rfile.read(int(self.headers.get("Content-Length", 0)))
            if self.path == "/register":
                assert json.loads(raw)["redirect_uris"] == [callback]
                return self.reply({"client_id": "local-studio-fixture"}, 201)
            if self.path == "/token":
                form = parse_qs(raw.decode())
                digest = (
                    base64.urlsafe_b64encode(hashlib.sha256(form["code_verifier"][0].encode()).digest())
                    .decode()
                    .rstrip("=")
                )
                assert codes.pop(form["code"][0]) == digest
                return self.reply(
                    {
                        "access_token": secrets.token_urlsafe(24),
                        "refresh_token": secrets.token_urlsafe(24),
                        "token_type": "Bearer",
                        "expires_in": 300,
                        "scope": "read",
                    }
                )
            self.reply({}, 404)

    server = ThreadingHTTPServer(("127.0.0.1", 18947), Provider)
    thread = threading.Thread(target=server.serve_forever, daemon=True)
    thread.start()
    user = Staff(portal, account).http
    prefix = "/ai-platform/studio/api/system/mcp-servers"
    slug = "native-auth-" + uuid4().hex[:8]
    try:
        r = user.post(
            prefix,
            json={
                "slug": slug,
                "name": "隔离 OAuth 验收",
                "transport": "streamable_http",
                "url": external + "/mcp",
                "auth_mode": "oauth",
                "oauth_config": {"issuer_url": external + "/issuer", "registration": "dynamic", "scopes": "default"},
            },
        )
        assert r.is_success, (r.status_code, r.text[:160])
        user.put(prefix + "/" + slug + "/status", json={"enabled": True}).raise_for_status()
        r = user.post(prefix + "/" + slug + "/connection")
        assert r.status_code == 200, (r.status_code, r.text[:160])
        address = urlsplit(r.json()["authorization_url"])
        # Translate the test Docker hostname to the same loopback provider for the host-side user agent.
        first = httpx.get(
            "http://127.0.0.1:18947" + address.path + "?" + address.query, follow_redirects=False, trust_env=False
        )
        assert first.status_code == 302
        with httpx.Client(trust_env=False, follow_redirects=False, cookies=user.cookies) as browser:
            back = browser.get(first.headers["Location"])
        landed = urlsplit(back.headers.get("Location", ""))
        query = parse_qs(landed.query)
        assert back.status_code == 302 and landed.path == "/ai-studio/mcp" and "mcp_oauth_result" in query, (
            back.status_code,
            landed.path,
            list(query),
            steps,
            [(c.name, c.path, c.secure) for c in user.cookies.jar],
        )
        completed = user.post(prefix + "/oauth/complete", json={"result": query["mcp_oauth_result"][0]})
        completed.raise_for_status()
        assert completed.json().get("success")
        listing = user.get(prefix).json()["data"]
        row = next(v for v in listing if v["slug"] == slug)
        assert row["connection_status"] == "connected", row.get("connection_status")
        return {
            "registered_callback": True,
            "pkce_verified": True,
            "browser_round_trip": True,
            "employee_connection": "connected",
        }
    finally:
        user.delete(prefix + "/" + slug)
        server.shutdown()
        server.server_close()


if __name__ == "__main__":
    p = argparse.ArgumentParser()
    p.add_argument("--portal", required=True)
    p.add_argument("--accounts", type=Path, required=True)
    p.add_argument("--out", type=Path, required=True)
    a = p.parse_args()
    result = verify(a.portal, json.loads(a.accounts.read_text())["a-operator"])
    a.out.write_text(json.dumps(result, indent=2) + "\n")
    print(result)
