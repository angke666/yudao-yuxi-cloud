"""Regression checks for versioned backend selection in the business publisher."""
import io
import json
import unittest
from unittest.mock import patch
from urllib.error import HTTPError

from publish import publish, publish_definition


class DefinitionPublishingTest(unittest.TestCase):
    service = ("http://example.test", "owner-token", "team-v1", "test-model")
    manifest = {"code": "review", "name": "Review", "system_prompt": "Review the request."}

    def setUp(self):
        self.saved = {}
        self.creates = 0
        opener = patch("install.build_opener")
        self.addCleanup(opener.stop)
        opener.start().return_value.open.side_effect = self.handle_request

    def handle_request(self, request, timeout):
        path = request.selector
        if path == "/api/auth/me":
            response = {"uid": "owner"}
        elif request.method == "POST" and path == "/api/agent":
            body = json.loads(request.data)
            self.assertNotIn(body["slug"], self.saved)
            self.saved[body["slug"]] = body
            self.creates += 1
            response = {"agent": body}
        elif request.method == "GET" and path.startswith("/api/agent/"):
            saved = self.saved.get(path.removeprefix("/api/agent/"))
            if saved is None:
                raise HTTPError(request.full_url, 404, "Not Found", {}, None)
            response = {"agent": saved}
        else:
            self.fail(f"Unexpected {request.method} {path}")
        return io.BytesIO(json.dumps(response).encode())

    def test_custom_backend_replays_and_rejects_conflicting_default(self):
        manifest = {**self.manifest, "backend_id": "ReviewGraph"}
        for _ in range(2):
            self.assertEqual(publish_definition(*self.service, manifest), {"review": "team-v1-review"})
        self.assertEqual(self.creates, 1)
        with self.assertRaisesRegex(RuntimeError, "expected backend 'ChatbotAgent', found 'ReviewGraph'"):
            publish_definition(*self.service, self.manifest)
        self.assertEqual(self.saved["team-v1-review"]["backend_id"], "ReviewGraph")

    def test_legacy_manifest_and_faq_use_chatbot(self):
        publish_definition(*self.service, self.manifest)
        publish(*self.service, "Approved FAQ", "Approved internal FAQ")
        self.assertEqual(self.creates, 3)
        self.assertTrue(all(row["backend_id"] == "ChatbotAgent" for row in self.saved.values()))

    def test_malformed_backend_id_is_rejected_before_publication(self):
        for value in (None, 2, "", " ", " ReviewGraph", "x" * 65):
            with self.subTest(value=value), self.assertRaisesRegex(ValueError, "backend_id"):
                publish_definition(*self.service, {**self.manifest, "backend_id": value})
        self.assertEqual(self.creates, 0)


if __name__ == "__main__":
    unittest.main()
