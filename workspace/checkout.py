"""Restore missing pinned checkouts. Existing local changes and branches are preserved."""
import json
import subprocess
from pathlib import Path
from tempfile import TemporaryDirectory

ROOT = Path(__file__).resolve().parents[1]


def git(path, *args):
    return subprocess.check_output(["git", "-C", str(path), *args], text=True).strip()


def install(dest, repo):
    # An interrupted fetch leaves the requested destination available for a retry.
    with TemporaryDirectory(dir=dest.parent) as tmp:
        work = Path(tmp) / "checkout"
        work.mkdir()
        git(work, "init")
        git(work, "remote", "add", "origin", repo["upstream"])
        git(work, "fetch", "--depth=1", "origin", repo["base"])
        if "bundle" in repo:
            git(work, "bundle", "verify", str(ROOT / repo["bundle"]))
            git(work, "fetch", str(ROOT / repo["bundle"]), "refs/heads/" + repo["branch"])
            git(work, "switch", "-c", repo["branch"], repo["revision"])
        else:
            git(work, "checkout", "--detach", repo["revision"])
        work.rename(dest)


def main():
    for repo in json.loads((ROOT / "workspace/repositories.json").read_text()):
        dest = (ROOT / repo["path"]).resolve()
        if not dest.exists():
            install(dest, repo)
        if git(dest, "rev-parse", "HEAD") != repo["revision"]:
            raise SystemExit(f"{dest}: existing checkout differs from the release lock")
        print(dest.name, repo["revision"][:12])


if __name__ == "__main__":
    main()
