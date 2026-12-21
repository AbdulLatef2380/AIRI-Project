"""Evidence validation: every edge/node must point at real source text.

Checks (against the files on disk, not the cache):
  * file exists and line range is inside the file,
  * the evidence line (or a small window) mentions the symbol the relation is about.
STATIC_EXACT / genuinely BUILD_RESOLVED edges that fail the symbol check are downgraded
to INFERRED. Structural relationships without a source line are counted separately."""
from __future__ import annotations

import re
from collections import defaultdict
from pathlib import Path

from . import schema as S
from .graph import Graph, reclassify
from .util import read_text

WINDOW = {"HAS_DEPENDENCY": 300, "EXTENDS": 6, "IMPLEMENTS": 6, "SUPERTYPE": 6, "OVERRIDES": 3,
          "DECLARES_COMPONENT": 6, "JNI_BINDS": 4, "NATIVE_CALLBACK": 3, "LOADS_LIBRARY": 3, "CALLS": 3,
          "CONSTRUCTS": 3, "REFERENCES": 3, "IMPORTS": 0, "PRODUCES_EVENT": 3, "CONSUMES_EVENT": 3}
SKIP_SYMBOL_CHECK = {"CONTAINS", "TESTS", "COMPILES", "MODULE_DEPENDS_ON", "USES_LIBRARY", "LINKS", "INCLUDES",
                     "INITIALIZES", "REGISTERS", "DISPATCHES", "NAVIGATES_TO", "PROVIDES"}


def attach_snippets(root: Path, g: Graph) -> dict:
    by_file: dict[str, list] = defaultdict(list)
    for e in g.edges.values():
        if e.file:
            by_file[e.file].append(e)
    cache: dict[str, list[str]] = {}
    missing = 0
    for f, es in by_file.items():
        p = root / f
        if not p.is_file():
            missing += len(es)
            continue
        lines = read_text(p).split("\n")
        cache[f] = lines
        for e in es:
            if 1 <= e.start_line <= len(lines):
                e.snippet = lines[e.start_line - 1].strip()[:200]
    return {"files": len(cache), "edges_missing_file": missing}


def _name_for(g: Graph, e) -> str:
    if e.type in ("OVERRIDES", "JNI_BINDS"):
        n = g.nodes.get(e.src)
    elif e.type == "DECLARES_COMPONENT":
        n = g.nodes.get(e.dst)
    elif e.type in ("PRODUCES_EVENT", "CONSUMES_EVENT"):
        n = g.nodes.get(e.dst)
    else:
        n = g.nodes.get(e.dst)
    return n.name if n else ""


def validate(root: Path, g: Graph, cache_lines: dict | None = None, downgrade: bool = True) -> dict:
    lines_cache: dict[str, list[str]] = {}

    def lines_of(f: str):
        if f not in lines_cache:
            p = root / f
            lines_cache[f] = read_text(p).split("\n") if p.is_file() else None
        return lines_cache[f]

    alias_cache: dict[str, dict] = {}

    def aliases(f: str) -> dict:
        """import-alias map {original simple name: alias} for a file (`import a.B as C`)."""
        if f not in alias_cache:
            ls = lines_of(f) or []
            d = {}
            for ln in ls:
                m = re.match(r"\s*import\s+[\w.]*?(\w+)\s+as\s+(\w+)", ln)
                if m:
                    d.setdefault(m.group(1), set()).add(m.group(2))
            alias_cache[f] = d
        return alias_cache[f]

    stats = {"edges_total": len(g.edges), "edges_checked": 0, "edges_ok": 0, "edges_failed": 0,
             "edges_without_source_location": 0, "edges_not_checked": 0, "downgraded": 0,
             "nodes_checked": 0, "nodes_ok": 0, "nodes_failed": 0, "failures": []}
    for e in list(g.sorted_edges()):
        if not e.file or e.start_line == 0:
            stats["edges_without_source_location"] += 1
            continue            # structural relationship: not source-validated, not a validation failure
        stats["edges_checked"] += 1
        ls = lines_of(e.file)
        ok, why = True, ""
        if ls is None:
            ok, why = False, "file missing"
        elif not (1 <= e.start_line <= len(ls)) or e.end_line < e.start_line or e.end_line > len(ls):
            ok, why = False, f"line range {e.start_line}-{e.end_line} outside file ({len(ls)} lines)"
        elif e.type not in SKIP_SYMBOL_CHECK and e.classification in S.VERIFIED_CLASSES:
            nm = _name_for(g, e)
            if nm:
                w = WINDOW.get(e.type, 0)
                lo, hi = max(1, e.start_line - w), min(len(ls), e.start_line + w)
                text = "\n".join(ls[lo - 1:hi])
                alt = nm.lstrip("_")
                if not re.search(r"(?<![\w])" + re.escape(nm) + r"(?![\w])", text) and not (
                        alt != nm and re.search(re.escape(alt), text)):
                    al = aliases(e.file).get(nm, ())
                    hit_alias = any(re.search(r"(?<![\w])" + re.escape(a) + r"(?![\w])", text) for a in al)
                    # import aliases (`import a.B as C`) legitimately rename the symbol at the use site
                    if not hit_alias and not (e.type == "IMPORTS" and nm in text):
                        ok, why = False, f"symbol `{nm}` not found near {e.file}:{e.start_line}"
        if ok:
            stats["edges_ok"] += 1
        else:
            stats["edges_failed"] += 1
            if len(stats["failures"]) < 100:
                stats["failures"].append({"edge": e.id, "type": e.type, "file": e.file, "line": e.start_line, "why": why})
            if downgrade and e.classification in S.VERIFIED_CLASSES:
                reclassify(g, e, S.INFERRED, f"evidence validation failed: {why}")
                stats["downgraded"] += 1
    for n in g.sorted_nodes():
        if not n.file or n.kind in ("file", "package", "module", "library", "external", "cmake_target") or not n.start_line:
            continue
        stats["nodes_checked"] += 1
        ls = lines_of(n.file)
        ok = ls is not None and 1 <= n.start_line <= n.end_line <= len(ls)
        if ok and n.kind in ("class", "interface", "object", "enum", "annotation", "function", "property", "flow",
                             "native_function", "typealias") and n.name != "Companion" and not n.attrs.get("ctor_param"):
            window = "\n".join(ls[n.start_line - 1:min(len(ls), n.start_line + 4)])
            ok = n.name in window
        if ok:
            stats["nodes_ok"] += 1
        else:
            stats["nodes_failed"] += 1
            if len(stats["failures"]) < 100:
                stats["failures"].append({"node": n.id, "file": n.file, "line": n.start_line, "why": "declaration text not found at recorded lines"})
    stats["edges_not_checked"] = stats["edges_total"] - stats["edges_checked"]
    return stats
