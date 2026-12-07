"""Restore missing pinned checkouts. Existing local changes and branches are preserved."""

import argparse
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
            git(
                work,
                "fetch",
                str(ROOT / repo["bundle"]),
                "refs/heads/" + repo["branch"],
            )
            git(work, "switch", "-c", repo["branch"], repo["revision"])
        else:
            branch = repo.get("branch")
            if branch:
                git(
                    work,
                    "fetch",
                    "--depth=1",
                    "origin",
                    f"refs/heads/{branch}:refs/remotes/origin/{branch}",
                )
                git(work, "checkout", "-B", branch, repo["revision"])
                git(work, "branch", "--set-upstream-to=origin/" + branch, branch)
            else:
                git(work, "checkout", "--detach", repo["revision"])
        work.rename(dest)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--destination",
        type=Path,
        default=ROOT.parent.parent,
        help="Parent directory of the component checkouts (defaults to the backend repository's parent)",
    )
    args = parser.parse_args()
    args.destination.mkdir(parents=True, exist_ok=True)
    for repo in json.loads((ROOT / "workspace/repositories.json").read_text()):
        dest = (args.destination / repo["path"]).resolve()
        if not dest.exists():
            install(dest, repo)
        if git(dest, "rev-parse", "HEAD") != repo["revision"]:
            raise SystemExit(f"{dest}: existing checkout differs from the release lock")
        print(dest.name, repo["revision"][:12])


if __name__ == "__main__":
    main()
