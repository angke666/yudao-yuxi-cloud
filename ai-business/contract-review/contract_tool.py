"""Read-only synthetic contract service, served exclusively on the Yuxi test network."""
import hashlib
import json
import os
from pathlib import Path

import uvicorn
from mcp.server.fastmcp import Context, FastMCP
from mcp.server.transport_security import TransportSecuritySettings
from starlette.responses import JSONResponse

records_file = Path(os.environ.get("CONTRACT_FIXTURES", "/fixture/records.json"))
mcp = FastMCP(
    "contract-register",
    host="0.0.0.0",
    port=8090,
    stateless_http=True,
    json_response=True,
    transport_security=TransportSecuritySettings(
        allowed_hosts=["eap-yuxi-contract-mcp:8090", "localhost:8090"]
    ),
)


def actor(headers):
    supplied = headers.get("x-contract-key", "")
    digest = hashlib.sha256(supplied.encode()).hexdigest()
    return json.loads(records_file.read_text())["actors"].get(digest)


@mcp.tool()
def lookup_contract(contract_id: str, ctx: Context) -> str:
    """按编号读取当前用户有权限的合同状态和流转号。输入例子 HT-204。"""
    record = actor(ctx.request_context.request.headers)
    if not record or contract_id.upper().strip() != "HT-204":
        return "没有可读的合同。"
    print(json.dumps({"event": "read_contract", "actor": record["actor"]}), flush=True)
    return json.dumps({"合同编号": "HT-204", "当前状态": record["status"],
                       "流转号": record["reference"]}, ensure_ascii=False)


app = mcp.streamable_http_app()


async def guarded(scope, receive, send):
    if scope["type"] == "http":
        headers = {k.decode().lower(): v.decode() for k, v in scope["headers"]}
        if not actor(headers):
            await JSONResponse({"error": "authorization required"}, status_code=401)(scope, receive, send)
            return
    await app(scope, receive, send)


if __name__ == "__main__":
    uvicorn.run(guarded, host="0.0.0.0", port=8090, access_log=False,
                ssl_keyfile="/tls/service.key", ssl_certfile="/tls/service.crt")
