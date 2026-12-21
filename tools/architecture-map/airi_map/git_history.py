"""Git history/diff facts. All calls are read-only (`git status/log/diff/rev-parse`).

Flags are verified against `git <cmd> -h` before use; if a flag is missing the
corresponding fact is reported as unavailable instead of being guessed."""
from __future__ import annotations

from collections import Counter
from pathlib import Path

from . import tooling
from .util import run


def info(root: Path, since_head: str | None = None, churn_commits: int = 300) -> dict:
    res = {"available": False, "reason": "", "head": "", "branch": "", "dirty": [], "churn_top": [],
           "changed_since_last_scan": None, "renames_since_last_scan": []}
    if not (root / ".git").exists():
        res["reason"] = "project root is not a git work tree (no .git): history, churn, blame and hooks unavailable"
        return res
    rc, out, err = run(["git", "rev-parse", "HEAD"], cwd=root)
    if rc != 0:
        res["reason"] = "git rev-parse failed: " + (err.strip() or "no commits yet")
        return res
    res["available"], res["head"] = True, out.strip()
    rc, out, _ = run(["git", "rev-parse", "--abbrev-ref", "HEAD"], cwd=root)
    res["branch"] = out.strip() if rc == 0 else ""
    ok, _ = tooling.help_supports(["git", "status", "-h"], ["--porcelain"])
    if ok:
        rc, out, _ = run(["git", "status", "--porcelain", "-z"], cwd=root)
        if rc == 0:
            res["dirty"] = sorted(e[3:] for e in out.split("\0") if len(e) > 3)
    # `git log` accepts the diff-option family; `git log -h` does not list it, so verify via `git diff -h`.
    ok_log, _ = tooling.help_supports(["git", "diff", "-h"], ["--name-only", "--name-status"])
    rc, out, _ = run(["git", "log", f"-n{churn_commits}", "--name-only", "--pretty=format:"], cwd=root,
                     timeout=120) if ok_log else (-1, "", "flag verification failed")
    if rc == 0:
        c = Counter(l for l in out.splitlines() if l.strip())
        res["churn_top"] = [{"file": f, "commits": n} for f, n in sorted(c.items(), key=lambda t: (-t[1], t[0]))[:30]]
        res["churn_window"] = churn_commits
    if since_head and since_head != res["head"]:
        ok_diff, _ = tooling.help_supports(["git", "diff", "-h"], ["--name-status", "-M"])
        rc, out, _ = (-1, "", "") if not ok_diff else run(["git", "diff", "--name-status", "-M", f"{since_head}..HEAD"], cwd=root, timeout=120)
        if rc == 0:
            ch, ren = [], []
            for line in out.splitlines():
                parts = line.split("\t")
                if parts[0].startswith("R") and len(parts) == 3:
                    ren.append({"from": parts[1], "to": parts[2], "similarity": parts[0][1:]})
                elif len(parts) >= 2:
                    ch.append({"status": parts[0], "file": parts[-1]})
            res["changed_since_last_scan"] = ch
            res["renames_since_last_scan"] = ren
        else:
            res["changed_since_last_scan"] = None
    return res
