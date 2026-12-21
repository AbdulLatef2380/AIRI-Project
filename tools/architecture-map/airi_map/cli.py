"""airi-map command line interface."""
from __future__ import annotations

import argparse
import csv
import json
import os
import sys
from pathlib import Path

from . import TOOL_NAME, TOOL_VERSION, EXTRACTOR_VERSION, discovery, engine, hooks, index, query, schema, tooling
from .util import dump_json

LAUNCHER = Path(__file__).resolve().parent.parent / "airi-map"


def _paths(a) -> tuple[Path, Path]:
    root = Path(a.root).resolve()
    out = Path(a.out).resolve() if a.out else root / ".airi-map"
    return root, out


def _say(a):
    return (lambda *x, **k: None) if getattr(a, "quiet", False) else print


# ---------------------------------------------------------------- doctor
def cmd_doctor(a) -> int:
    root, out = _paths(a)
    if not root.is_dir():
        print(f"error: project root not found: {root}", file=sys.stderr)
        return 2
    tools = tooling.detect_all(root)
    print(f"{TOOL_NAME} {TOOL_VERSION} (extractor {EXTRACTOR_VERSION}, schema {schema.SCHEMA_VERSION})")
    print(f"project root : {root}\noutput dir   : {out}")
    print("\nTools:")
    for t in tools.values():
        print(f"  [{'ok' if t.available else '--'}] {t.name:9s} {t.version or '-':32s} {t.role}")
        for n in t.notes:
            print(f"         note: {n}")
        if not t.available and t.install:
            print(f"         install: {t.install}")
    print("\nFlag verification (against each tool's own help output):")
    checks = [(["git", "ls-files", "-h"], ["--others", "--exclude-standard", "-z"], "git ls-files"),
              (["git", "status", "-h"], ["--porcelain"], "git status"),
              (["git", "diff", "-h"], ["--name-status", "-M", "--name-only"], "git diff / log options")]
    for cmd, flags, label in checks:
        if tools["git"].available:
            ok, miss = tooling.help_supports(cmd, flags)
            print(f"  {label:26s}: {'all present' if ok else 'MISSING ' + ', '.join(miss)}")
    if tools["graphify"].available:
        from .util import run as _run
        rc = _run(["graphify", "--help"])
        print("  graphify --help (first lines):")
        for ln in (rc[1] or rc[2]).splitlines()[:12]:
            print("     " + ln)
    else:
        print("  graphify / gitnexus / gradle / cmake not installed -> no flags to verify")
    mods = discovery.detect_modules(root)
    print(f"\nGradle modules found in settings: {', '.join(mods.values()) or 'none'}")
    print(f"git work tree: {'yes' if (root / '.git').exists() else 'NO (history, churn, hooks unavailable)'}")
    ok = os.access(out if out.exists() else root, os.W_OK)
    print(f"output location writable: {'yes' if ok else 'NO'}")
    man = out / "manifest.json"
    print("existing map: " + (f"yes ({man})" if man.exists() else "none (run `airi-map scan`)"))
    limited = [n for n in ("graphify", "gitnexus", "gradle", "cmake") if not tools[n].available]
    print("\nVerdict: " + ("FULL tooling available." if not limited else
          f"LIMITED — built-in fallback analysers will be used; missing: {', '.join(limited)}. Coverage will be reported as incomplete."))
    return 0


# ---------------------------------------------------------------- scan / update
def _lock(out: Path):
    out.mkdir(parents=True, exist_ok=True)
    lock = out / ".update.lock"
    if lock.exists():
        try:
            pid = int(lock.read_text().strip())
            os.kill(pid, 0)
            return None            # another update is running
        except (ValueError, ProcessLookupError, PermissionError, OSError):
            pass
    lock.write_text(str(os.getpid()))
    return lock


def cmd_scan(a, mode="scan") -> int:
    root, out = _paths(a)
    if not root.is_dir():
        print(f"error: project root not found: {root}", file=sys.stderr)
        return 2
    lock = _lock(out) if getattr(a, "lock", False) else None
    if getattr(a, "lock", False) and lock is None:
        _say(a)("another airi-map update is already running; skipping")
        return 0
    try:
        force = bool(getattr(a, "force", False)) or (mode == "scan" and not getattr(a, "incremental", False))
        res = engine.run(root, out, force=force, adapter=a.adapter, workers=a.workers,
                         name_heuristics=not a.no_name_heuristics, graphify_graph=a.graphify_graph, log=_say(a))
    except Exception as e:      # never leave the user with a half-written, apparently complete map
        print(f"error: {type(e).__name__}: {e}", file=sys.stderr)
        if os.environ.get("AIRI_MAP_DEBUG"):
            raise
        return 1
    finally:
        if lock:
            lock.unlink(missing_ok=True)
    m = res["manifest"]
    if not getattr(a, "quiet", False):
        c = m["counts"]
        print(f"\nnodes={c['nodes']} edges={c['edges']} classes={c['edges_by_class']}")
        print(f"coverage complete: {m['complete']}" + ("" if m["complete"] else "  (reasons in manifest.json / ANALYSIS_LIMITATIONS.md)"))
    return 0


def cmd_update(a) -> int:
    return cmd_scan(a, "update")


# ---------------------------------------------------------------- status
def staleness(root: Path, out: Path) -> dict:
    man = out / "manifest.json"
    if not man.exists():
        return {"exists": False}
    m = json.loads(man.read_text())
    ad_vendored = ()
    from . import airi_adapter
    if airi_adapter.detect(root):
        ad_vendored = tuple(airi_adapter.rules(root).get("vendored_prefixes", ()))
    exclude = set()
    try:
        exclude.add(out.relative_to(root).as_posix())
    except ValueError:
        pass
    recs, _ = discovery.discover(root, ad_vendored, exclude)
    cache = index.Cache(out / "cache" / "index.sqlite")
    tools = tooling.detect_all(root)
    fp = {"extractor": EXTRACTOR_VERSION, **tooling.tool_versions(tools)}
    ch = index.detect_changes(cache, recs, fp)
    cache.close()
    from . import git_history
    gi = git_history.info(root) if (root / ".git").exists() else {"available": False, "head": ""}
    head_moved = bool(m["git"].get("head")) and gi.get("head") and gi["head"] != m["git"]["head"]
    stale = ch.total() > 0 or bool(ch.full_rebuild_reason) or head_moved
    return {"exists": True, "manifest": m, "changes": ch, "git_head_moved": head_moved, "stale": stale,
            "dirty": len(gi.get("dirty", [])) if gi.get("available") else None}


def cmd_status(a) -> int:
    root, out = _paths(a)
    s = staleness(root, out)
    if not s["exists"]:
        print("no map found at " + str(out) + "\nrun: airi-map scan")
        return 1
    m, ch = s["manifest"], s["changes"]
    print(f"map generated : {m['generated_at']} by {m['tool']} {m['tool_version']} (schema {m['schema_version']})")
    print(f"graph         : {m['counts']['nodes']} nodes, {m['counts']['edges']} edges  {m['counts']['edges_by_class']}")
    print(f"coverage      : {'complete' if m['complete'] else 'INCOMPLETE'}")
    for r in m["incomplete_reasons"]:
        print(f"                - {r}")
    print(f"validation    : {m['validation']['edges_ok']}/{m['validation']['edges_checked']} source-located edges passed; "
          f"{m['validation'].get('edges_without_source_location', 0)} without source location were not checked")
    print(f"changes since : added={len(ch.added)} modified={len(ch.modified)} deleted={len(ch.deleted)} renamed={len(ch.renamed)}")
    if ch.full_rebuild_reason:
        print(f"               full rebuild required: {ch.full_rebuild_reason}")
    if s["git_head_moved"]:
        print("               git HEAD moved since the last scan")
    for lbl, lst in (("added", ch.added), ("modified", ch.modified), ("deleted", ch.deleted)):
        for p in lst[:5]:
            print(f"                 {lbl}: {p}")
    print("STATE: " + ("STALE — run `airi-map update`" if s["stale"] else "FRESH"))
    return 3 if s["stale"] else 0


# ---------------------------------------------------------------- queries
def _load_graph(a):
    root, out = _paths(a)
    gj = out / "graph.json"
    if not gj.exists():
        print(f"error: no graph at {gj}; run `airi-map scan` first", file=sys.stderr)
        return None
    try:
        s = staleness(root, out)
        if s.get("stale"):
            ch = s["changes"]
            print(f"WARNING: graph is stale ({ch.total()} file change(s) since last scan"
                  f"{', HEAD moved' if s['git_head_moved'] else ''}); results may not match the working tree. Run `airi-map update`.",
                  file=sys.stderr)
    except Exception:
        pass
    return query.load(gj)


def cmd_impact(a) -> int:
    g = _load_graph(a)
    if g is None:
        return 1
    try:
        tg = query.resolve(g, a.target, allow_ambiguous=a.all)
    except query.Ambiguous as e:
        print(f"'{e.query}' is ambiguous; use one of these ids (or --all):", file=sys.stderr)
        for c in e.candidates[:25]:
            n = g.nodes[c]
            print(f"  {c}   {n.file}:{n.start_line}", file=sys.stderr)
        return 2
    if not tg:
        print(f"error: nothing in the graph matches '{a.target}'", file=sys.stderr)
        return 2
    r = query.impact(g, tg, depth=a.depth, min_conf=a.min_confidence, include_inferred=not a.verified_only)
    if a.json:
        print(json.dumps({k: v for k, v in r.items() if k != "impacted"} | {"impacted": [dict(u) for u in r["impacted"]]}, indent=1, default=str))
    else:
        print(query.format_impact(r, a.limit))
    return 0


def cmd_trace(a) -> int:
    g = _load_graph(a)
    if g is None:
        return 1
    try:
        r = query.trace(g, a.source, a.destination, min_conf=a.min_confidence, include_unresolved=a.include_unresolved, max_hops=a.max_hops)
    except query.Ambiguous as e:
        print(f"'{e.query}' is ambiguous; candidates:", file=sys.stderr)
        for c in e.candidates[:25]:
            n = g.nodes[c]
            print(f"  {c}   {n.file}:{n.start_line}", file=sys.stderr)
        return 2
    print(json.dumps(r, indent=1, default=str) if a.json else query.format_trace(r))
    return 0 if "error" not in r else 2


# ---------------------------------------------------------------- export
def cmd_export(a) -> int:
    root, out = _paths(a)
    gj = out / "graph.json"
    if not gj.exists():
        print("error: no graph; run `airi-map scan` first", file=sys.stderr)
        return 1
    dest = Path(a.dest).resolve() if a.dest else out / "export"
    dest.mkdir(parents=True, exist_ok=True)
    g = query.load(gj)
    fmt = a.format
    if fmt == "csv":
        with open(dest / "nodes.csv", "w", newline="", encoding="utf-8") as f:
            w = csv.writer(f)
            w.writerow(["id", "kind", "name", "qualified_name", "file", "start_line", "end_line", "module", "classification"])
            for n in g.sorted_nodes():
                w.writerow([n.id, n.kind, n.name, n.qualified_name, n.file, n.start_line, n.end_line, n.module, n.classification])
        with open(dest / "edges.csv", "w", newline="", encoding="utf-8") as f:
            w = csv.writer(f)
            w.writerow(["id", "type", "src", "dst", "file", "start_line", "end_line", "classification", "confidence", "method", "tool", "tool_version", "note"])
            for e in g.sorted_edges():
                w.writerow([e.id, e.type, e.src, e.dst, e.file, e.start_line, e.end_line, e.classification, e.confidence, e.method, e.tool, e.tool_version, e.note])
        files = ["nodes.csv", "edges.csv"]
    elif fmt == "dot":
        types = set(a.edge_types.split(",")) if a.edge_types else {"CALLS", "CONSTRUCTS", "REFERENCES", "HAS_DEPENDENCY", "EXTENDS", "IMPLEMENTS", "JNI_BINDS"}
        keep = {n.id for n in g.nodes.values() if n.kind in ("class", "interface", "object", "enum", "native_function", "function", "cmake_target", "manifest_component")}
        if a.level == "type":
            keep = {n.id for n in g.nodes.values() if n.kind in ("class", "interface", "object", "enum")}
        lines = ["digraph airi {", "  rankdir=LR; node [shape=box,fontsize=9];"]
        used = set()
        body = []
        for e in g.sorted_edges():
            if e.type in types and e.src in keep and e.dst in keep and (not a.verified_only or e.classification in schema.VERIFIED_CLASSES):
                style = "solid" if e.classification in schema.VERIFIED_CLASSES else "dashed"
                body.append(f'  "{e.src}" -> "{e.dst}" [style={style},label="{e.type}"];')
                used |= {e.src, e.dst}
        lines += [f'  "{i}" [label="{g.nodes[i].name}"];' for i in sorted(used)] + body + ["}"]
        (dest / "graph.dot").write_text("\n".join(lines), encoding="utf-8")
        files = ["graph.dot"]
    else:
        dump_json(json.loads(gj.read_text()), dest / "graph.json", indent=1)
        files = ["graph.json"]
    print(f"exported {', '.join(files)} -> {dest}")
    return 0


# ---------------------------------------------------------------- hooks
def cmd_hooks(a) -> int:
    root, out = _paths(a)
    if a.hooks_cmd == "status":
        s = hooks.status(root, out)
        if not s["git_repo"]:
            print("not a git work tree; hooks unavailable")
            return 1
        print(f"hooks dir: {s['hooks_dir']}")
        for h, v in s["hooks"].items():
            print(f"  {h:14s} {v['state']}")
        if s["log_tail"]:
            print("last hook log lines:\n" + s["log_tail"])
        return 0
    r = hooks.install(root, out, LAUNCHER) if a.hooks_cmd == "install" else hooks.uninstall(root, out)
    if not r["ok"] and r.get("error"):
        print("error: " + r["error"], file=sys.stderr)
        return 1
    for x in r["actions"]:
        print("  " + x)
    for x in r.get("refused", []):
        print("  REFUSED " + x)
    return 0


# ---------------------------------------------------------------- argparse
def build_parser() -> argparse.ArgumentParser:
    p = argparse.ArgumentParser(prog="airi-map", description="Local-first architecture mapping for the AIRI project. "
                                "Read-only with respect to the analysed project; writes only to the output directory.")
    p.add_argument("--version", action="version", version=f"{TOOL_NAME} {TOOL_VERSION}")
    common = argparse.ArgumentParser(add_help=False)
    common.add_argument("--root", default=".", help="project root (default: current directory)")
    common.add_argument("--out", default=None, help="output directory (default: <root>/.airi-map)")
    common.add_argument("--quiet", action="store_true", help="suppress progress output")
    sub = p.add_subparsers(dest="cmd", required=True)
    sub.add_parser("doctor", parents=[common], help="detect tools, verify flags, report coverage limits").set_defaults(fn=cmd_doctor)
    for name, fn, hlp in (("scan", cmd_scan, "full scan (rebuilds the index)"), ("update", cmd_update, "incremental refresh using content hashes")):
        sp = sub.add_parser(name, parents=[common], help=hlp)
        sp.add_argument("--adapter", default="auto", choices=["auto", "airi", "none"])
        sp.add_argument("--workers", type=int, default=None)
        sp.add_argument("--force", action="store_true", help="discard cached extractions")
        sp.add_argument("--incremental", action="store_true", help="(scan) reuse the cache")
        sp.add_argument("--lock", action="store_true", help="skip if another update is running (used by hooks)")
        sp.add_argument("--no-name-heuristics", action="store_true", help="disable unique-name INFERRED call links")
        sp.add_argument("--graphify-graph", default=None, help="import a Graphify graph.json (edges stay INFERRED)")
        sp.set_defaults(fn=fn)
    sub.add_parser("status", parents=[common], help="show map age and staleness (exit 3 if stale)").set_defaults(fn=cmd_status)
    sp = sub.add_parser("impact", parents=[common], help="what depends on a symbol or file")
    sp.add_argument("target")
    sp.add_argument("--depth", type=int, default=3)
    sp.add_argument("--min-confidence", type=float, default=0.0)
    sp.add_argument("--verified-only", action="store_true", help="follow verified evidence only; excludes BUILD_DECLARED and INFERRED")
    sp.add_argument("--all", action="store_true", help="accept ambiguous names (merge all matches)")
    sp.add_argument("--limit", type=int, default=40)
    sp.add_argument("--json", action="store_true")
    sp.set_defaults(fn=cmd_impact)
    sp = sub.add_parser("trace", parents=[common], help="shortest evidence-weighted path between two symbols")
    sp.add_argument("source")
    sp.add_argument("destination")
    sp.add_argument("--min-confidence", type=float, default=0.0)
    sp.add_argument("--include-unresolved", action="store_true")
    sp.add_argument("--max-hops", type=int, default=12)
    sp.add_argument("--json", action="store_true")
    sp.set_defaults(fn=cmd_trace)
    sp = sub.add_parser("export", parents=[common], help="export graph as json, csv or dot")
    sp.add_argument("--format", choices=["json", "csv", "dot"], default="json")
    sp.add_argument("--dest", default=None)
    sp.add_argument("--level", choices=["type", "symbol"], default="type")
    sp.add_argument("--edge-types", default=None)
    sp.add_argument("--verified-only", action="store_true")
    sp.set_defaults(fn=cmd_export)
    hp = sub.add_parser("hooks", help="optional git hook integration")
    hsub = hp.add_subparsers(dest="hooks_cmd", required=True)
    for n, h in (("install", "install post-commit/merge/checkout/rewrite hooks (never overwrites)"),
                 ("status", "show hook state"), ("uninstall", "remove only airi-map's block")):
        hs = hsub.add_parser(n, parents=[common], help=h)
        hs.set_defaults(fn=cmd_hooks)
    return p


def main(argv=None) -> int:
    a = build_parser().parse_args(argv)
    return a.fn(a)


if __name__ == "__main__":
    sys.exit(main())
