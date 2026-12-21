"""Incremental index: per-file extraction cache keyed by content hash.

The database lives ONLY inside the analysis output directory (never inside the analysed
application). A cached extraction is reused iff (sha256, extractor version, language,
vendored flag) are unchanged and the tool-version fingerprint recorded for the run still
matches. Cross-file normalisation always re-runs on the cached per-file results (cheap)
because one changed file can alter resolution elsewhere."""
from __future__ import annotations

import json
import sqlite3
from dataclasses import dataclass, field
from pathlib import Path

from . import EXTRACTOR_VERSION
from .schema import SCHEMA_VERSION

DDL = """
CREATE TABLE IF NOT EXISTS files(path TEXT PRIMARY KEY, sha256 TEXT NOT NULL, size INTEGER, mtime_ns INTEGER,
  language TEXT, extractor TEXT, result TEXT);
CREATE TABLE IF NOT EXISTS meta(key TEXT PRIMARY KEY, value TEXT);
"""


@dataclass
class Changes:
    added: list = field(default_factory=list)
    modified: list = field(default_factory=list)
    deleted: list = field(default_factory=list)
    renamed: list = field(default_factory=list)      # (old, new)
    unchanged: int = 0
    full_rebuild_reason: str = ""

    def total(self) -> int:
        return len(self.added) + len(self.modified) + len(self.deleted) + len(self.renamed)

    def to_json(self, cap: int = 200) -> dict:
        """Counts are exact; the path lists are capped so a first/forced scan does not bloat the manifest."""
        return {"added": sorted(self.added)[:cap], "modified": sorted(self.modified)[:cap],
                "deleted": sorted(self.deleted)[:cap], "renamed": [list(r) for r in sorted(self.renamed)][:cap],
                "counts": {"added": len(self.added), "modified": len(self.modified), "deleted": len(self.deleted),
                           "renamed": len(self.renamed)},
                "unchanged": self.unchanged, "full_rebuild_reason": self.full_rebuild_reason}


class Cache:
    def __init__(self, path: Path):
        path.parent.mkdir(parents=True, exist_ok=True)
        self.path = path
        self.db = sqlite3.connect(str(path))
        self.db.executescript(DDL)

    def close(self):
        self.db.commit()
        self.db.close()

    def meta(self, key, default=None):
        r = self.db.execute("SELECT value FROM meta WHERE key=?", (key,)).fetchone()
        return json.loads(r[0]) if r else default

    def set_meta(self, key, value):
        self.db.execute("INSERT OR REPLACE INTO meta(key,value) VALUES(?,?)", (key, json.dumps(value, sort_keys=True)))

    def rows(self) -> dict:
        return {r[0]: {"sha256": r[1], "extractor": r[2]} for r in
                self.db.execute("SELECT path, sha256, extractor FROM files")}

    def get_result(self, path):
        r = self.db.execute("SELECT result FROM files WHERE path=?", (path,)).fetchone()
        return json.loads(r[0]) if r else None

    def put(self, path, sha, size, mtime, lang, extractor, result):
        self.db.execute("INSERT OR REPLACE INTO files(path,sha256,size,mtime_ns,language,extractor,result) VALUES(?,?,?,?,?,?,?)",
                        (path, sha, size, mtime, lang, extractor, json.dumps(result, sort_keys=True, separators=(",", ":"))))

    def delete(self, paths):
        self.db.executemany("DELETE FROM files WHERE path=?", [(p,) for p in paths])

    def commit(self):
        self.db.commit()


def extractor_key(lang: str, vendored: bool) -> str:
    return f"{EXTRACTOR_VERSION}|{lang}|{'v' if vendored else 'n'}"


def detect_changes(cache: Cache, recs, tool_fp: dict, force: bool = False) -> Changes:
    ch = Changes()
    prev = cache.rows()
    prev_fp = cache.meta("tool_fingerprint")
    schema = cache.meta("schema_version")
    reason = ""
    if force:
        reason = "forced (--force)"
    elif prev and prev_fp != tool_fp:
        reason = f"tool versions changed ({prev_fp} -> {tool_fp})"
    elif prev and schema != SCHEMA_VERSION:
        reason = f"graph schema changed ({schema} -> {SCHEMA_VERSION})"
    ch.full_rebuild_reason = reason
    cur = {r.path: r for r in recs if r.analyzed and r.sha256}
    prev_paths, cur_paths = set(prev), set(cur)
    added = sorted(cur_paths - prev_paths)
    deleted = sorted(prev_paths - cur_paths)
    # renames: deleted + added with identical content hash
    del_by_hash: dict[str, list] = {}
    for d in deleted:
        del_by_hash.setdefault(prev[d]["sha256"], []).append(d)
    renamed, real_added = [], []
    for a in added:
        cands = del_by_hash.get(cur[a].sha256)
        if cands:
            renamed.append((cands.pop(0), a))
        else:
            real_added.append(a)
    renamed_old = {o for o, _ in renamed}
    ch.added = real_added
    ch.deleted = [d for d in deleted if d not in renamed_old]
    ch.renamed = renamed
    for p in sorted(cur_paths & prev_paths):
        r = cur[p]
        if prev[p]["sha256"] != r.sha256 or prev[p]["extractor"] != extractor_key(r.language, r.vendored) or reason:
            ch.modified.append(p)
        else:
            ch.unchanged += 1
    return ch
