"""Shared real-engine checks for authenticated saved-answer exports."""

import time
from concurrent.futures import ThreadPoolExecutor
from hashlib import sha256
from io import BytesIO
from xml.etree import ElementTree
from zipfile import ZipFile

import requests
from verify import checked


def verify_exports(owner, same_tenant_peer, foreign_peer, session, turn, expected_text):
    source = f"/ragflow/sessions/{session}/messages/{turn}/exports"

    def submit(fmt):
        # Separate HTTP clients simulate two browser tabs using the same legitimate account.
        return checked(
            requests.post(
                owner.base + source,
                headers=dict(owner.http.headers),
                json={"format": fmt},
                timeout=150,
            )
        )

    def ready(artifact):
        until = time.monotonic() + 45
        while artifact["status"] == "rendering" and time.monotonic() < until:
            time.sleep(0.2)
            artifact = owner.call("GET", "/ragflow/exports/" + artifact["id"])
        assert artifact["status"] == "ready"
        return artifact

    with ThreadPoolExecutor(max_workers=2) as pool:
        pair = list(pool.map(submit, ["docx", "docx"]))
    assert pair[0]["id"] == pair[1]["id"], (
        "Duplicate renders returned different artifacts"
    )
    completed = {}
    for fmt in ("docx", "pdf", "markdown", "txt", "html"):
        item = ready(pair[0] if fmt == "docx" else submit(fmt))
        url = "/ragflow/exports/" + item["id"]
        info = owner.call("GET", url)
        assert info["sha256"] == item["sha256"] and info["format"] == fmt
        blob = owner.http.get(owner.base + url + "/content", timeout=25)
        blob.raise_for_status()
        data = blob.content
        assert sha256(data).hexdigest() == item["sha256"] and len(data) == item["size"]
        assert "attachment" in blob.headers["Content-Disposition"]
        assert (
            "no-store" in blob.headers["Cache-Control"]
            and blob.headers["X-Content-Type-Options"] == "nosniff"
        )
        if fmt == "docx":
            with ZipFile(BytesIO(data)) as doc:
                assert "[Content_Types].xml" in doc.namelist()
                xml = ElementTree.fromstring(doc.read("word/document.xml"))
                text = "".join(
                    node.text or "" for node in xml.iter() if node.tag.endswith("}t")
                )
            assert all(token in text for token in expected_text)
        elif fmt == "pdf":
            assert data.startswith(b"%PDF-") and b"%%EOF" in data[-100:]
        else:
            assert all(token in data.decode("utf-8") for token in expected_text)
        replay = ready(submit(fmt))
        assert (replay["id"], replay["sha256"]) == (item["id"], item["sha256"])
        completed[fmt] = {
            "bytes": len(data),
            "mime": blob.headers["Content-Type"].split(";")[0],
            "digest_matches": True,
            "reused_after_retry": True,
        }
        for peer in (same_tenant_peer, foreign_peer):
            peer.call("GET", url, 404)
            peer.call("GET", url + "/content", 404)
    owner.call("POST", source, 400, json={"format": "unavailable"})
    for peer in (same_tenant_peer, foreign_peer):
        peer.call("POST", source, 404, json={"format": "docx"})
    return {
        "formats": completed,
        "simultaneous_docx_same_artifact": True,
        "same_tenant_colleague_read_denied": True,
        "foreign_tenant_read_denied": True,
        "foreign_source_export_denied": True,
        "invalid_format_rejected": True,
    }
