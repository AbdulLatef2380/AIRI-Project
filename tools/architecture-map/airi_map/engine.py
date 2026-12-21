"""Pipeline orchestration: discovery -> (cached) extraction -> normalisation -> adapter ->
validation -> analysis -> reports. `scan` and `update` share one implementation; the
difference is only whether a prior index is reused (update) or discarded (scan --force)."""
from __future__ import annotations

import hashlib
import json
import os
import time
from collections import Counter, defaultdict
from concurrent.futures import ProcessPoolExecutor
from datetime import datetime, timezone
from pathlib import Path

from . import (EXTRACTOR_VERSION, TOOL_NAME, TOOL_VERSION, analysis, cmake_extract, cpp_extract, discovery,
               external_graph, git_history, gradle_extract, index, kotlin_extract, normalize, reports, schema,
               tooling, validate)
from .util import dump_json, read_text

EXTRACTABLE = {"kotlin", "cpp", "c", "cpp-header"}


def _extract_one(args):
    root, path, lang, vendored = args
    try:
        text = read_text(Path(root) / path)
        if lang == "kotlin":
            return path, kotlin_extract.extract(path, text), None
        return path, cpp_extract.extract(path, text, vendored), None
    except Exception as e:      # an extractor bug must never abort the whole scan
        return path, None, f"{type(e).__name__}: {e}"


def _load_adapter(name: str, root: Path):
    if name in ("none", ""):
        return None
    from . import airi_adapter
    if name == "airi" or (name == "auto" and airi_adapter.detect(root)):
        return airi_adapter
    return None


def inputs_digest(recs) -> str:
    h = hashlib.sha256()
    for r in sorted(recs, key=lambda r: r.path):
        if r.analyzed and r.sha256:
            h.update(f"{r.path}\0{r.sha256}\n".encode())
    return h.hexdigest()


def run(root: Path, out: Path, *, force: bool = False, adapter: str = "auto", workers: int | None = None,
        name_heuristics: bool = True, graphify_graph: Path | None = None, log=print) -> dict:
    t0 = time.time()
    root, out = root.resolve(), out.resolve()
    out.mkdir(parents=True, exist_ok=True)
    (out / ".gitignore").write_text("*\n", encoding="utf-8")   # keep artifacts out of VCS without touching the project's .gitignore
    tools = tooling.detect_all(root)
    tv = tooling.tool_versions(tools)
    ad = _load_adapter(adapter, root)
    rules = ad.rules(root) if ad else {}
    vendored = tuple(rules.get("vendored_prefixes", ()))
    exclude = set()
    try:
        exclude.add(out.relative_to(root).as_posix())
    except ValueError:
        pass
    recs, dinfo = discovery.discover(root, vendored, exclude)
    files = {r.path: r for r in recs}
    log(f"[discover] {len(recs)} files via {dinfo['listing_method']}; adapter={'airi' if ad else 'none'}")

    cache = index.Cache(out / "cache" / "index.sqlite")
    tool_fp = {"extractor": EXTRACTOR_VERSION, **tv}
    changes = index.detect_changes(cache, recs, tool_fp, force)
    if changes.full_rebuild_reason:
        log(f"[index] full re-extraction: {changes.full_rebuild_reason}")
    log(f"[index] added={len(changes.added)} modified={len(changes.modified)} deleted={len(changes.deleted)} "
        f"renamed={len(changes.renamed)} unchanged={changes.unchanged}")
    cache.delete(changes.deleted + [o for o, _ in changes.renamed])

    todo_all = sorted(set(changes.added) | set(changes.modified) | {n for _, n in changes.renamed})
    # analysed-but-not-extracted files (xml, cmake, toml) are still indexed so add/modify/delete/rename is detected
    for p in todo_all:
        f = files[p]
        if f.analyzed and f.sha256 and f.language not in EXTRACTABLE:
            cache.put(p, f.sha256, f.size, f.mtime_ns, f.language, index.extractor_key(f.language, f.vendored), None)
    todo = [p for p in todo_all if files[p].language in EXTRACTABLE and files[p].sha256]
    failures: list[dict] = []
    ex: dict[str, dict] = {}
    if todo:
        jobs = [(str(root), p, files[p].language, files[p].vendored) for p in todo]
        nw = workers if workers is not None else min(8, os.cpu_count() or 1)
        results = []
        if nw > 1 and len(jobs) > 40:
            try:
                with ProcessPoolExecutor(max_workers=nw) as pool:
                    results = list(pool.map(_extract_one, jobs, chunksize=16))
            except Exception as e:      # pool failure (sandbox, pickling): degrade, do not lose coverage
                log(f"[extract] parallel pool failed ({e}); falling back to sequential")
                results = [_extract_one(j) for j in jobs]
        else:
            results = [_extract_one(j) for j in jobs]
        for path, res, err in results:
            f = files[path]
            if err:
                failures.append({"file": path, "error": err})
                continue
            ex[path] = res
            cache.put(path, f.sha256, f.size, f.mtime_ns, f.language, index.extractor_key(f.language, f.vendored), res)
        log(f"[extract] {len(ex)} files extracted, {len(failures)} failed")
    for p, f in files.items():
        if p in ex or not (f.language in EXTRACTABLE and f.sha256):
            continue
        r = cache.get_result(p)
        if r is not None:
            ex[p] = r
    cache.set_meta("tool_fingerprint", tool_fp)
    cache.set_meta("schema_version", schema.SCHEMA_VERSION)
    cache.commit()

    builds = _build_inputs(root, recs, log)
    opts = {"name_heuristics": name_heuristics}
    builder = normalize.Builder(root, recs, ex, builds, opts)
    # normalise (adapter hook runs inside build via callback to keep one pass)
    g = builder.build()
    g.meta["extract_failures"] = failures
    adapter_findings = None
    validate.attach_snippets(root, g)          # adapter reports quote evidence lines
    if ad:
        adapter_findings = ad.apply(builder, g, ex, files)
        g.meta["adapter"] = adapter_findings
    ext_stats = None
    if graphify_graph:
        ext_stats = external_graph.load(Path(graphify_graph), g, tools["graphify"].version or "unknown")
        log(f"[graphify-import] {ext_stats}")
    snip = validate.attach_snippets(root, g)
    val = validate.validate(root, g)
    # Builder._finish runs before optional adapters/imports; refresh final graph counts here.
    g.diag["nodes"] = len(g.nodes)
    g.diag["edges"] = len(g.edges)
    log(f"[validate] edges ok={val['edges_ok']}/{val['edges_checked']} downgraded={val['downgraded']} "
        f"nodes ok={val['nodes_ok']}/{val['nodes_checked']}")
    ana = analysis.analyze(g, ex, files, root, rules)
    prev_manifest = _read_json(out / "manifest.json")
    gi = git_history.info(root, (prev_manifest or {}).get("git", {}).get("head"))
    cov = coverage(recs, ex, failures, g, tools, builds, ad is not None, ext_stats)

    ctx = {"root": root, "out": out, "graph": g, "analysis": ana, "files": files, "ex": ex, "coverage": cov,
           "tools": tools, "validation": val, "changes": changes, "git": gi, "adapter": adapter_findings,
           "dinfo": dinfo, "builds": builds, "rules": rules, "failures": failures, "snippets": snip}
    written = reports.write_all(ctx)
    gjson = out / "graph.json"
    manifest = {
        "schema_version": schema.SCHEMA_VERSION, "tool": TOOL_NAME, "tool_version": TOOL_VERSION,
        "extractor_version": EXTRACTOR_VERSION,
        "generated_at": datetime.now(timezone.utc).isoformat(timespec="seconds"),
        "project_root": str(root), "output_dir": str(out),
        "inputs_digest": inputs_digest(recs), "file_count": len(recs), "analyzed_file_count": sum(1 for r in recs if r.analyzed),
        "listing_method": dinfo["listing_method"], "git": {"available": gi["available"], "head": gi.get("head", ""),
                                                          "branch": gi.get("branch", ""), "dirty_files": len(gi.get("dirty", []))},
        "tools": {k: t.to_json() for k, t in sorted(tools.items())}, "tool_fingerprint": tool_fp,
        "changes": changes.to_json(),
        "counts": {"nodes": len(g.nodes), "edges": len(g.edges), "nodes_by_kind": g.node_kind_counts(),
                   "edges_by_type": g.edge_type_counts(), "edges_by_class": g.edge_class_counts()},
        "coverage": cov, "validation": {k: v for k, v in val.items() if k != "failures"},
        "complete": cov["complete"], "incomplete_reasons": cov["incomplete_reasons"],
        "outputs": {n: hashlib.sha256((out / n).read_bytes()).hexdigest() for n in sorted(written) if (out / n).is_file()},
        "graph_sha256": hashlib.sha256(gjson.read_bytes()).hexdigest() if gjson.exists() else "",
        "elapsed_seconds": round(time.time() - t0, 1),
    }
    dump_json(manifest, out / "manifest.json", indent=2)
    cache.close()
    log(f"[done] {len(g.nodes)} nodes, {len(g.edges)} edges in {manifest['elapsed_seconds']}s -> {out}")
    return {"manifest": manifest, "graph": g, "ctx": ctx}


def _read_json(p: Path):
    try:
        return json.loads(p.read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return None


def _build_inputs(root: Path, recs, log) -> dict:
    cat = gradle_extract.load_catalog(root)
    gfiles = {}
    for r in recs:
        base = r.path.rsplit("/", 1)[-1]
        if base in ("build.gradle.kts", "build.gradle"):
            try:
                gfiles[r.path] = gradle_extract.analyze_build_file(root, r.path, r.module, cat)
            except Exception as e:
                gfiles[r.path] = {"file": r.path, "module": r.module, "method": gradle_extract.METHOD, "plugins": [],
                                  "project_deps": [], "lib_deps": [], "native_build": [], "attrs": {},
                                  "warnings": [f"{type(e).__name__}: {e}"]}
    # CMake roots: those referenced by externalNativeBuild, else top-level CMakeLists
    roots = []
    for rel, r in gfiles.items():
        for nb in r["native_build"]:
            p = os.path.normpath(os.path.join(os.path.dirname(rel), nb["cmake_path"])).replace(os.sep, "/")
            if (root / p).is_file() and p not in roots:
                roots.append(p)
    if not roots:
        cms = sorted(r.path for r in recs if r.path.endswith("CMakeLists.txt"))
        for c in cms:
            if not any(c != o and c.startswith(os.path.dirname(o) + "/") for o in cms):
                roots.append(c)
    cm = []
    for rel in roots:
        try:
            cm.append(cmake_extract.analyze(root, rel))
        except Exception as e:
            cm.append({"file": rel, "method": cmake_extract.METHOD, "targets": [], "unresolved_vars": [],
                       "warnings": [f"{type(e).__name__}: {e}"], "subdirectories": [], "files": [rel]})
    return {"gradle": {"catalog": cat, "files": gfiles}, "cmake": cm}


def coverage(recs, ex, failures, g, tools, builds, adapter_on, ext_stats) -> dict:
    by_lang: dict[str, dict] = {}
    for r in recs:
        d = by_lang.setdefault(r.language, {"files": 0, "analyzed": 0, "vendored_skipped": 0, "lines": 0,
                                            "bytes": 0})
        d["files"] += 1
        d["bytes"] += r.size
        if r.analyzed:
            d["analyzed"] += 1
        if r.vendored:
            d["vendored_skipped"] += 1
    for p, x in ex.items():
        by_lang[x.get("language", "?")]["lines"] += x.get("line_count", 0) if x.get("language") in by_lang else 0
    fail_by_file = {f["file"] for f in failures}
    method_note = {
        "kotlin": "kotlin-lexical (built-in fallback; Graphify AST unavailable)",
        "kotlin-script": "gradle-kts-lexical (declared dependencies only)",
        "cpp": "cpp-lexical (JNI exports/callbacks, includes, heuristic function defs); vendored trees not parsed",
        "c": "cpp-lexical", "cpp-header": "cpp-lexical (includes only for vendored)",
        "cmake": "cmake-lexical (no conditionals evaluated)", "xml": "manifest-xml (AndroidManifest only; other XML not analysed)",
        "toml": "gradle version catalog",
    }
    for lang, d in by_lang.items():
        d["method"] = method_note.get(lang, "not analysed (out of scope or no analyser)")
    calls = g.diag.get("calls_total", 0)
    reasons = []
    if not tools["graphify"].available:
        reasons.append("Graphify not installed: Kotlin/C++ symbol extraction uses the built-in lexical fallback (no AST, no type inference)")
    if not tools["gitnexus"].available:
        reasons.append("GitNexus not installed: no independent symbol-context/impact cross-check")
    if not tools["gradle"].available:
        reasons.append("gradle not available: only declared dependencies parsed; no resolved/transitive dependency graph")
    if not tools["cmake"].available:
        reasons.append("cmake not available: CMake files parsed lexically; conditionals/generator expressions not evaluated")
    if failures:
        reasons.append(f"{len(failures)} file(s) failed extraction (see ANALYSIS_LIMITATIONS.md)")
    if not (recs and any(r.language == "kotlin" for r in recs)):
        reasons.append("no Kotlin sources found")
    return {
        "by_language": dict(sorted(by_lang.items())),
        "extraction_failures": len(failures), "failed_files": sorted(fail_by_file)[:50],
        "calls": {"total_call_sites": calls,
                  "resolved_exact": g.diag.get("calls_exact", 0), "resolved_inferred": g.diag.get("calls_inferred", 0),
                  "name_heuristic": g.diag.get("calls_name_heuristic", 0),
                  "unknown_receiver": g.diag.get("calls_unknown_receiver", 0),
                  "external_or_unknown": g.diag.get("calls_external_or_unknown", 0),
                  "member_not_found": g.diag.get("calls_member_not_found", 0),
                  "flow_edges": g.diag.get("flow_edges", 0)},
        "adapter_applied": adapter_on, "graphify_import": ext_stats,
        "complete": not reasons, "incomplete_reasons": reasons,
    }
