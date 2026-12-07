import json
import os
from pathlib import Path
import subprocess
import sys
from tempfile import TemporaryDirectory
import unittest


SCRIPT = Path(__file__).with_name("checkout.py")


class CheckoutTest(unittest.TestCase):
    def setUp(self):
        self.temp = TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.parent = self.root / "projects"
        self.integration = self.parent / "yudao-yuxi-cloud" / "integration"
        workspace = self.integration / "workspace"
        workspace.mkdir(parents=True)
        self.script = workspace / "checkout.py"
        self.script.write_text(SCRIPT.read_text())
        self.source = self.root / "source"
        self.source.mkdir()
        self.env = {
            **os.environ,
            "GIT_AUTHOR_NAME": "Checkout Test",
            "GIT_AUTHOR_EMAIL": "checkout@example.test",
            "GIT_COMMITTER_NAME": "Checkout Test",
            "GIT_COMMITTER_EMAIL": "checkout@example.test",
        }
        self.git(self.source, "init", "-b", "main")
        (self.source / "sample.txt").write_text("fixture\n")
        self.git(self.source, "add", "sample.txt")
        self.git(self.source, "commit", "-m", "Create checkout test fixture")
        self.revision = self.git(self.source, "rev-parse", "HEAD")
        self.lock = workspace / "repositories.json"
        self.repo = {
            "path": "component",
            "upstream": self.source.as_uri(),
            "base": self.revision,
            "revision": self.revision,
            "branch": "main",
        }
        self.lock.write_text(json.dumps([self.repo]))

    def git(self, path, *args):
        return subprocess.check_output(
            ["git", "-C", str(path), *args],
            text=True,
            stderr=subprocess.STDOUT,
            env=self.env,
        ).strip()

    def run_checkout(self, *args):
        return subprocess.check_output(
            [sys.executable, str(self.script), *args],
            cwd=self.root,
            text=True,
            stderr=subprocess.STDOUT,
            env=self.env,
        )

    def test_default_creates_sibling_and_tracks_remote(self):
        self.run_checkout()
        dest = self.parent / "component"
        self.assertEqual((dest / "sample.txt").read_text(), "fixture\n")
        self.assertEqual(self.git(dest, "rev-parse", "HEAD"), self.revision)
        self.assertEqual(self.git(dest, "rev-parse", "--abbrev-ref", "@{upstream}"), "origin/main")
        self.assertFalse((self.integration / "component").exists())
        self.assertFalse((self.parent / ".git").exists())

    def test_lock_is_used_when_remote_main_has_advanced(self):
        (self.source / "sample.txt").write_text("new upstream content\n")
        self.git(self.source, "add", "sample.txt")
        self.git(self.source, "commit", "-m", "Advance checkout test source")
        latest = self.git(self.source, "rev-parse", "HEAD")
        self.assertNotEqual(latest, self.revision)
        self.run_checkout()
        dest = self.parent / "component"
        self.assertEqual(self.git(dest, "rev-parse", "HEAD"), self.revision)
        self.assertEqual(self.git(dest, "rev-parse", "origin/main"), latest)
        self.assertEqual((dest / "sample.txt").read_text(), "fixture\n")

    def test_explicit_destination_is_respected(self):
        target = self.root / "custom"
        self.run_checkout("--destination", str(target))
        self.assertEqual(self.git(target / "component", "rev-parse", "HEAD"), self.revision)
        self.assertFalse((self.parent / "component").exists())

    def test_repeated_run_preserves_branch_and_local_changes(self):
        self.run_checkout()
        dest = self.parent / "component"
        self.git(dest, "switch", "-c", "local-work")
        (dest / "sample.txt").write_text("local edit\n")
        (dest / "untracked.txt").write_text("keep me\n")
        before = self.git(dest, "status", "--porcelain")
        self.run_checkout()
        self.assertEqual(self.git(dest, "branch", "--show-current"), "local-work")
        self.assertEqual(self.git(dest, "status", "--porcelain"), before)
        self.assertEqual((dest / "sample.txt").read_text(), "local edit\n")
        self.assertEqual((dest / "untracked.txt").read_text(), "keep me\n")

    def test_version_mismatch_refuses_without_overwriting(self):
        self.run_checkout()
        dest = self.parent / "component"
        (dest / "sample.txt").write_text("local edit\n")
        self.lock.write_text(json.dumps([{**self.repo, "revision": "0" * 40}]))
        with self.assertRaises(subprocess.CalledProcessError) as failure:
            self.run_checkout()
        self.assertIn("existing checkout differs from the release lock", failure.exception.output)
        self.assertEqual(self.git(dest, "rev-parse", "HEAD"), self.revision)
        self.assertEqual((dest / "sample.txt").read_text(), "local edit\n")


if __name__ == "__main__":
    unittest.main()
