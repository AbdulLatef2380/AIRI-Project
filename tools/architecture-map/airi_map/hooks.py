"""Opt-in git hook integration (post-commit, post-merge, post-checkout, post-rewrite).

Hook files are read without following symlinks and updated atomically. Existing
bytes outside the managed block are preserved; non-shell, symlinked, malformed,
and non-executable hooks are refused. Nothing is installed implicitly.
"""
from __future__ import annotations

import os
import re
import stat
import sys
import tempfile
from pathlib import Path

from .util import run

HOOKS = ("post-commit", "post-merge", "post-checkout", "post-rewrite")
BEGIN = "# >>> airi-map hook (managed block; remove with `airi-map hooks uninstall`) >>>"
END = "# <<< airi-map hook <<<"
CREATED = "# airi-map-created-this-file"
_BBEGIN, _BEND, _BCREATED = BEGIN.encode(), END.encode(), CREATED.encode()
SHELL_SHEBANG = re.compile(rb"^#!\s*(?:/usr/bin/env\s+)?(?:/\S*/)?(?:sh|bash|dash|zsh|ksh)\b")


def hooks_dir(root: Path) -> Path | None:
    if not (root / ".git").exists():
        return None
    rc, out, _ = run(["git", "rev-parse", "--git-path", "hooks"], cwd=root)
    if rc != 0 or not out.strip():
        return None
    p = Path(out.strip())
    return p if p.is_absolute() else (root / p)


def _block(root: Path, out: Path, launcher: Path, created: bool) -> bytes:
    q = lambda s: "'" + str(s).replace("'", "'\\''") + "'"
    lines = [BEGIN] + ([CREATED] if created else []) + [
        "# Background incremental refresh. Output goes to the log; failures are ignored; git is never blocked.",
        'if [ -z "$AIRI_MAP_SKIP" ]; then',
        f"  ( AIRI_MAP_HOOK=1 {q(sys.executable)} {q(launcher)} update --root {q(root)} --out {q(out)} --quiet --lock "
        f">> {q(out / 'hook.log')} 2>&1 || true ) >/dev/null 2>&1 &",
        "fi", END, ""]
    return "\n".join(lines).encode("utf-8")


def _read_regular(path: Path) -> tuple[bytes | None, int | None, str | None]:
    """Read a regular hook without following symlinks; return bytes, mode, or a refusal reason."""
    try:
        st = os.lstat(path)
    except FileNotFoundError:
        return None, None, None
    except OSError as e:
        return None, None, f"cannot inspect hook: {e}"
    if stat.S_ISLNK(st.st_mode):
        return None, None, "symlinked hook refused (not followed)"
    if not stat.S_ISREG(st.st_mode):
        return None, None, "hook is not a regular file"
    flags = os.O_RDONLY | getattr(os, "O_NOFOLLOW", 0)
    try:
        fd = os.open(path, flags)
        with os.fdopen(fd, "rb") as f:
            actual = os.fstat(f.fileno())
            if not stat.S_ISREG(actual.st_mode):
                return None, None, "hook changed and is no longer a regular file"
            return f.read(), stat.S_IMODE(actual.st_mode), None
    except OSError as e:
        return None, None, f"cannot read hook safely: {e}"


def _atomic_write(path: Path, data: bytes, mode: int) -> None:
    fd, tmp = tempfile.mkstemp(prefix=".airi-map-hook-", dir=path.parent)
    try:
        with os.fdopen(fd, "wb") as f:
            f.write(data)
            f.flush()
            os.fsync(f.fileno())
        os.chmod(tmp, mode)
        os.replace(tmp, path)
    finally:
        try:
            os.unlink(tmp)
        except FileNotFoundError:
            pass


def _marker_state(data: bytes) -> tuple[int, int, bool]:
    begins, ends = data.count(_BBEGIN), data.count(_BEND)
    created = False
    if begins == 1 and ends == 1 and data.index(_BBEGIN) < data.index(_BEND):
        created = _BCREATED in data[data.index(_BBEGIN):data.index(_BEND)]
    return begins, ends, created


def _write_backup_once(path: Path, data: bytes) -> None:
    """Create a backup without following or replacing any pre-existing path."""
    try:
        fd = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL | getattr(os, "O_NOFOLLOW", 0), 0o600)
    except FileExistsError:
        return
    with os.fdopen(fd, "wb") as f:
        f.write(data)
        f.flush()
        os.fsync(f.fileno())


def _strip(data: bytes) -> bytes:
    begins, ends, _ = _marker_state(data)
    if begins != 1 or ends != 1 or data.index(_BBEGIN) > data.index(_BEND):
        raise ValueError("managed hook markers are missing, duplicated, or out of order")
    pattern = re.compile(re.escape(_BBEGIN) + rb"(?s:.*?)" + re.escape(_BEND) + rb"\n?")
    return pattern.sub(b"", data, count=1)


def _managed_replace(data: bytes, block: bytes) -> bytes:
    begins, ends, _ = _marker_state(data)
    if begins != 1 or ends != 1 or data.index(_BBEGIN) > data.index(_BEND):
        raise ValueError("managed hook markers are missing, duplicated, or out of order")
    pattern = re.compile(re.escape(_BBEGIN) + rb"(?s:.*?)" + re.escape(_BEND) + rb"\n?")
    return pattern.sub(lambda _: block, data, count=1)


def status(root: Path, out: Path) -> dict:
    hd = hooks_dir(root)
    res = {"git_repo": hd is not None, "hooks_dir": str(hd) if hd else "", "hooks": {}, "log_tail": ""}
    if hd is None:
        return res
    for h in HOOKS:
        p = hd / h
        data, mode, refusal = _read_regular(p)
        if data is None:
            state = "absent" if refusal is None else "unsafe (" + refusal + ")"
            res["hooks"][h] = {"state": state}
            continue
        begins, ends, created = _marker_state(data)
        if begins == 0 and ends == 0:
            state = "foreign (not managed by airi-map)"
        elif begins == 1 and ends == 1 and data.index(_BBEGIN) < data.index(_BEND):
            state = "installed"
        else:
            state = "unsafe (malformed managed markers)"
        res["hooks"][h] = {"state": state, "executable": bool(mode and mode & 0o111),
                           "created_by_airi_map": created}
    lg = out / "hook.log"
    if lg.is_file():
        res["log_tail"] = "\n".join(lg.read_text(errors="replace").splitlines()[-5:])
    return res


def install(root: Path, out: Path, launcher: Path) -> dict:
    hd = hooks_dir(root)
    if hd is None:
        return {"ok": False, "error": "project root is not a git work tree; no hooks installed", "actions": []}
    hd.mkdir(parents=True, exist_ok=True)
    out.mkdir(parents=True, exist_ok=True)
    actions, refused = [], []
    for h in HOOKS:
        p = hd / h
        data, mode, reason = _read_regular(p)
        if reason:
            refused.append(f"{h}: {reason}; left untouched")
            continue
        if data is None:
            initial = b"#!/bin/sh\n" + _block(root, out, launcher, True) + b"exit 0\n"
            try:
                fd = os.open(p, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o755)
                with os.fdopen(fd, "wb") as f:
                    f.write(initial)
                actions.append(f"{h}: created")
            except FileExistsError:
                refused.append(f"{h}: appeared during installation; retry after inspection")
            continue
        begins, ends, created = _marker_state(data)
        if begins or ends:
            if begins != 1 or ends != 1 or data.index(_BBEGIN) > data.index(_BEND):
                refused.append(f"{h}: malformed or duplicate airi-map markers; left untouched")
                continue
            new = _managed_replace(data, _block(root, out, launcher, created))
            if new != data:
                _atomic_write(p, new, mode)
                actions.append(f"{h}: block refreshed (remaining bytes and mode preserved)")
            else:
                actions.append(f"{h}: already installed")
            continue
        if not mode or not mode & 0o111:
            refused.append(f"{h}: existing hook is not executable; left untouched")
            continue
        first = data.split(b"\n", 1)[0]
        if not SHELL_SHEBANG.match(first):
            refused.append(f"{h}: existing hook is not a POSIX shell script (first line: {first[:40]!r}); left untouched. "
                           f"Add manually: run `{sys.executable} {launcher} update --root {root} --out {out} --quiet --lock &`")
            continue
        backup = out / "hooks-backup" / h
        backup.parent.mkdir(parents=True, exist_ok=True)
        _write_backup_once(backup, data)
        first, sep, rest = data.partition(b"\n")
        new = first + (sep or b"\n") + _block(root, out, launcher, False) + rest
        _atomic_write(p, new, mode)
        actions.append(f"{h}: block inserted after shebang (original bytes/mode preserved; backup in {backup})")
    return {"ok": not refused or bool(actions), "actions": actions, "refused": refused}


def uninstall(root: Path, out: Path) -> dict:
    hd = hooks_dir(root)
    if hd is None:
        return {"ok": False, "error": "not a git work tree", "actions": []}
    actions, refused = [], []
    for h in HOOKS:
        p = hd / h
        data, mode, reason = _read_regular(p)
        if reason:
            refused.append(f"{h}: {reason}; left untouched")
            continue
        if data is None:
            continue
        begins, ends, created = _marker_state(data)
        if begins == 0 and ends == 0:
            continue
        if begins != 1 or ends != 1 or data.index(_BBEGIN) > data.index(_BEND):
            refused.append(f"{h}: malformed or duplicate airi-map markers; left untouched")
            continue
        new = _strip(data)
        if created and new == b"#!/bin/sh\nexit 0\n":
            p.unlink()
            actions.append(f"{h}: removed (tool-created stub unchanged outside its managed block)")
        else:
            _atomic_write(p, new, mode or 0o644)
            actions.append(f"{h}: managed block removed; all other bytes and mode kept")
    return {"ok": not refused or bool(actions), "actions": actions or ["nothing to remove"], "refused": refused}
