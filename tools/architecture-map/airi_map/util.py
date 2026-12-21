from __future__ import annotations

import hashlib
import json
import os
import subprocess
from pathlib import Path


def sha256_file(path: Path, bufsize: int = 1 << 20) -> str:
    h = hashlib.sha256()
    with open(path, "rb") as f:
        while True:
            b = f.read(bufsize)
            if not b:
                break
            h.update(b)
    return h.hexdigest()


def read_text(path: Path) -> str:
    with open(path, "rb") as f:
        data = f.read()
    return data.decode("utf-8", errors="replace")


def run(cmd: list[str], cwd: Path | None = None, timeout: int = 60) -> tuple[int, str, str]:
    """Run a command, never raising: returns (rc, stdout, stderr). rc=-1 on spawn failure."""
    try:
        p = subprocess.run(cmd, cwd=str(cwd) if cwd else None, capture_output=True,
                           text=True, timeout=timeout, errors="replace")
        return p.returncode, p.stdout, p.stderr
    except FileNotFoundError:
        return -1, "", f"not found: {cmd[0]}"
    except subprocess.TimeoutExpired:
        return -2, "", f"timeout after {timeout}s: {' '.join(cmd)}"
    except OSError as e:  # pragma: no cover
        return -1, "", str(e)


def dump_json(obj, path: Path, *, indent=None) -> None:
    """Deterministic JSON (sorted keys, stable separators). Uses the C encoder via dumps()."""
    tmp = path.with_suffix(path.suffix + ".tmp")
    text = json.dumps(obj, ensure_ascii=False, sort_keys=True, indent=indent,
                      separators=(",", ":") if indent is None else (",", ": "))
    with open(tmp, "w", encoding="utf-8") as f:
        f.write(text)
        f.write("\n")
    os.replace(tmp, path)


def write_text(path: Path, text: str) -> None:
    tmp = path.with_suffix(path.suffix + ".tmp")
    with open(tmp, "w", encoding="utf-8", newline="\n") as f:
        f.write(text)
    os.replace(tmp, path)


def md_table(headers: list[str], rows: list[list], limit: int | None = None) -> str:
    def esc(x):
        return str(x).replace("|", "\\|").replace("\n", " ")
    out = ["| " + " | ".join(esc(h) for h in headers) + " |",
           "|" + "|".join("---" for _ in headers) + "|"]
    shown = rows if limit is None else rows[:limit]
    for r in shown:
        out.append("| " + " | ".join(esc(c) for c in r) + " |")
    if limit is not None and len(rows) > limit:
        out.append(f"\n_{len(rows) - limit} more rows omitted (see graph.json)._")
    return "\n".join(out) + "\n"
