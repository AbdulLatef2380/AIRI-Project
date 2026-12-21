"""Edges for build files, manifest components, CMake targets, C++ and JNI.

Called by normalize.Builder.build(). Kept separate so the Kotlin resolution
code does not need to know about native or build systems."""
from __future__ import annotations

import os
import re

from . import schema as S
from . import cpp_extract, manifest_extract, cmake_extract


def link_all(b) -> None:
    _gradle(b)
    _cmake(b)
    _manifests(b)
    _cpp_and_jni(b)
    _load_library(b)


# ------------------------------------------------------------------ gradle
def _gradle(b) -> None:
    g = b.g
    gr = b.builds.get("gradle", {})
    cat = gr.get("catalog", {})
    modules = {n.name: n.id for n in g.nodes.values() if n.kind == "module"}
    for rel, r in sorted(gr.get("files", {}).items()):
        src = f"module:{r['module']}"
        if src not in g.nodes:
            continue
        for d in r["project_deps"]:
            tgt = d["project"]
            if tgt in modules:
                b.edge("MODULE_DEPENDS_ON", src, modules[tgt], file=rel, line=d["line"], cls=S.BUILD_DECLARED,
                       method=r["method"], note=f"declared `{d['conf']}(project(\"{tgt}\"))` (configuration, not a resolved graph)")
            else:
                b.edge("MODULE_DEPENDS_ON", src, f"unresolved:module:{tgt}", file=rel, line=d["line"],
                       cls=S.UNRESOLVED, conf=0.0, method=r["method"],
                       note="project dependency whose target is not an included module (or uses typesafe accessor)")
        for d in r["lib_deps"]:
            lid = f"library:{d['coord']}"
            b.node(lid, "library", d["coord"].split(":")[-1], qualified_name=d["coord"],
                   attrs={"version": d["version"], "source": d["source"]}, method=r["method"],
                   classification=S.BUILD_DECLARED if d["source"] in ("inline", "version-catalog") else S.UNRESOLVED)
            cls = S.BUILD_DECLARED if d["source"] in ("inline", "version-catalog") else S.UNRESOLVED
            b.edge("USES_LIBRARY", src, lid, file=rel, line=d["line"], cls=cls, conf=1.0 if cls == S.BUILD_DECLARED else 0.0,
                   method=r["method"], note=f"`{d['conf']}` ({d['source']}) version={d['version'] or 'n/a'}")
        for nb in r["native_build"]:
            cm = os.path.normpath(os.path.join(os.path.dirname(rel), nb["cmake_path"])).replace(os.sep, "/")
            if f"file:{cm}" in g.nodes:
                b.edge("LINKS", src, f"file:{cm}", file=rel, line=nb["line"], cls=S.BUILD_DECLARED, method=r["method"],
                       note="externalNativeBuild.cmake.path")
            else:
                b.edge("LINKS", src, f"unresolved:file:{cm}", file=rel, line=nb["line"], cls=S.UNRESOLVED, conf=0.0,
                       method=r["method"], note="externalNativeBuild path does not exist in project")
        for p in r["plugins"]:
            g.nodes[src].attrs.setdefault("plugins", []).append(p["id"])


# ------------------------------------------------------------------ cmake
def _cmake(b) -> None:
    g = b.g
    for res in b.builds.get("cmake", []):
        for t in res["targets"]:
            tid = f"cmake_target:{t['name']}"
            b.node(tid, "cmake_target", t["name"], qualified_name=t["name"], file=t["file"], start_line=t["line"],
                   end_line=t["line"], language="cmake",
                   attrs={"kind": t["kind"], "type": t["type"], "conditional": t["conditional"],
                          "sources": len(t["resolved_sources"]), "unresolved_sources": t["unresolved_sources"],
                          "include_dirs": t["include_dirs"], "definitions": t["definitions"]},
                   method=res["method"], classification=S.BUILD_DECLARED)
            cm_file = f"file:{t['file']}"
            if cm_file in g.nodes:
                b.edge("CONTAINS", cm_file, tid, file=t["file"], line=t["line"], cls=S.BUILD_DECLARED, method=res["method"])
            for s in t["resolved_sources"]:
                if f"file:{s}" in g.nodes:
                    b.edge("COMPILES", tid, f"file:{s}", file=t["file"], line=t["line"], cls=S.BUILD_DECLARED,
                           conf=0.6 if t["conditional"] else 0.95, method=res["method"],
                           note="source list evaluated lexically (set/file(GLOB)); conditionals not evaluated")
            for s in t["unresolved_sources"]:
                b.edge("COMPILES", tid, f"unresolved:file:{s}", file=t["file"], line=t["line"], cls=S.UNRESOLVED,
                       conf=0.0, method=res["method"], note="source expression could not be resolved")
            for lk in t["links"]:
                lib = lk["lib"]
                dst = f"cmake_target:{lib}"
                if dst not in g.nodes and not any(x["name"] == lib for r2 in b.builds.get("cmake", []) for x in r2["targets"]):
                    dst = f"library:native:{lib}"
                    b.node(dst, "library", lib, qualified_name=f"native:{lib}", attrs={"native": True},
                           method=res["method"], classification=S.BUILD_DECLARED)
                b.edge("LINKS", tid, dst, file=t["file"], line=lk["line"], cls=S.BUILD_DECLARED,
                       conf=0.6 if lk["conditional"] else 1.0, method=res["method"], note="target_link_libraries")
        for u in res["unresolved_vars"]:
            g.diag["cmake_unresolved_vars"] += 1
    # module -> targets through the linked CMakeLists
    for e in list(g.edges.values()):
        if e.type == "LINKS" and e.src.startswith("module:") and e.dst.startswith("file:"):
            for t in g.out_edges(e.dst):
                pass
    for e in list(g.edges.values()):
        if e.type == "CONTAINS" and e.src.startswith("file:") and e.dst.startswith("cmake_target:"):
            for le in [x for x in g.in_edges(e.src) if x.type == "LINKS" and x.src.startswith("module:")]:
                b.edge("LINKS", le.src, e.dst, file=le.file, line=le.start_line, cls=S.BUILD_DECLARED,
                       method="gradle+cmake", note="module's externalNativeBuild CMakeLists defines this target")


# ------------------------------------------------------------------ manifest
def _manifests(b) -> None:
    g = b.g
    gr = b.builds.get("gradle", {}).get("files", {})
    ns_by_module = {r["module"]: r["attrs"].get("namespace", "") for r in gr.values()}
    for path in sorted(b.files):
        if not path.endswith("AndroidManifest.xml"):
            continue
        f = b.files[path]
        text = (b.root / path).read_text(encoding="utf-8", errors="replace")
        r = manifest_extract.extract(path, text, ns_by_module.get(f.module, ""))
        g.diag["manifests"] += 1
        fid = f"file:{path}"
        for w in r["warnings"]:
            g.notes.append({"level": "warning", "where": path, "msg": w})
        for c in r["components"]:
            if not c["name"]:
                continue
            cid = f"manifest_component:{path}#{c['tag']}:{c['name']}"
            b.node(cid, "manifest_component", c["name"].rsplit(".", 1)[-1], qualified_name=c["name"], file=path,
                   start_line=c["line"], end_line=c["end_line"], module=f.module, language="xml",
                   attrs={"tag": c["tag"], "exported": c["exported"], "permission": c["permission"],
                          "actions": c["actions"], "categories": c["categories"],
                          "foreground_service_type": c["foreground_service_type"], "source_set": f.source_set},
                   method=r["method"])
            b.edge("CONTAINS", fid, cid, file=path, line=c["line"], end_line=c["end_line"], method=r["method"])
            tn = b.type_node.get(c["name"])
            if tn:
                b.edge("DECLARES_COMPONENT", cid, tn, file=path, line=c["line"], cls=S.STATIC_EXACT, method=r["method"],
                       note=f"<{c['tag']} android:name=\"{c['raw_name']}\"> resolved with namespace/package")
                g.nodes[tn].attrs["manifest_component"] = c["tag"]
            else:
                b.edge("DECLARES_COMPONENT", cid, b.ext_node(c["name"]), file=path, line=c["line"], cls=S.STATIC_EXACT,
                       method=r["method"], note="component class is not part of the project sources (library/framework)")


# ------------------------------------------------------------------ C++ / JNI
def _cpp_and_jni(b) -> None:
    g = b.g
    cpp = {p: x for p, x in b.ex.items() if x.get("language") == "cpp"}
    if not cpp:
        return
    fn_by_name: dict[str, list[str]] = {}
    jni_by_class_method: dict[tuple, list[str]] = {}
    file_fns: dict[str, list[tuple[str, dict]]] = {}
    basename_index: dict[str, list[str]] = {}
    for p in b.files:
        basename_index.setdefault(p.rsplit("/", 1)[-1], []).append(p)

    used: dict[str, int] = {}
    for path in sorted(cpp):
        x = cpp[path]
        f = b.files[path]
        if x.get("skipped"):
            g.diag["cpp_files_vendored_skipped"] += 1
        else:
            g.diag["cpp_files_parsed"] += 1
        fid = f"file:{path}"
        for inc in x["includes"]:
            if inc["system"]:
                continue
            cands = []
            local = os.path.normpath(os.path.join(os.path.dirname(path), inc["target"])).replace(os.sep, "/")
            if local in b.files:
                cands = [local]
            else:
                bn = inc["target"].rsplit("/", 1)[-1]
                cands = [c for c in basename_index.get(bn, []) if c.endswith(inc["target"])]
            if len(cands) == 1:
                b.edge("INCLUDES", fid, f"file:{cands[0]}", file=path, line=inc["line"], cls=S.STATIC_EXACT,
                       method=x["method"], note=f"#include \"{inc['target']}\"")
            elif len(cands) > 1:
                b.edge("INCLUDES", fid, f"file:{cands[0]}", file=path, line=inc["line"], cls=S.INFERRED, conf=0.5,
                       method=x["method"], ambiguity=[f"file:{c}" for c in cands[1:]],
                       note=f"#include \"{inc['target']}\" matches several files (include paths not evaluated)")
        if x.get("skipped"):
            continue
        for fn in x["functions"]:
            short = fn["name"].split("::")[-1]
            nid = f"native_function:{path}#{fn['name']}"
            used[nid] = used.get(nid, 0) + 1
            if used[nid] > 1:
                nid += f"~{used[nid]}"
            is_jni = short.startswith("Java_")
            b.node(nid, "native_function", short, qualified_name=f"{path}::{fn['name']}", file=path,
                   start_line=fn["start_line"], end_line=fn["end_line"], module=f.module, language="cpp",
                   attrs={"loc": fn["loc"], "complexity": fn["complexity"], "jni_export": is_jni,
                          "jni_onload": short == "JNI_OnLoad"}, method=x["method"])
            b.edge("CONTAINS", fid, nid, file=path, line=fn["start_line"], end_line=fn["end_line"], method=x["method"])
            fn["_id"] = nid
            fn_by_name.setdefault(short, []).append(nid)
            file_fns.setdefault(path, []).append((nid, fn))
        for e in x["jni_exports"]:
            nid = next((fn["_id"] for fn in x["functions"] if fn["name"].split("::")[-1] == e["symbol"]), None)
            if nid:
                jni_by_class_method.setdefault((e["class"], e["method"]), []).append(nid)

    # name-based native calls
    for path, lst in file_fns.items():
        for nid, fn in lst:
            for c in fn["calls"]:
                short = c["name"].split("::")[-1]
                tg = [t for t in fn_by_name.get(short, []) if t != nid]
                if not tg:
                    continue
                same = [t for t in tg if g.nodes[t].file == path]
                pick = same or tg
                b.edge("CALLS", nid, pick[0], file=path, line=c["line"], cls=S.INFERRED,
                       conf=0.85 if len(pick) == 1 else 0.5, method=cpp_extract.METHOD, ambiguity=pick[1:],
                       note="name-based match; C++ overload/namespace resolution not performed")

    # Kotlin external fun <-> Java_* export
    bound_native: set[str] = set()
    reg_files = [p for p, x in cpp.items() if x.get("register_natives") or x.get("native_tables")]
    for nid, d in sorted(b.decl_of.items()):
        if d["kind"] != "function" or "external" not in d.get("mods", []):
            continue
        n = g.nodes[nid]
        cont = n.qualified_name.rsplit(".", 1)[0]
        tn = b.type_node.get(cont)
        jc = g.nodes[tn].attrs.get("jni_class") if tn else None
        cands = [jc] if jc else []
        if jc and jc.endswith("$Companion"):
            cands.append(jc[: -len("$Companion")])
        hit = []
        for c in cands:
            hit += jni_by_class_method.get((c, d["name"]), [])
        if hit:
            for h in hit:
                bound_native.add(h)
            b.edge("JNI_BINDS", nid, hit[0], file=n.file, line=n.start_line, cls=S.STATIC_EXACT, method="jni-name-mangling",
                   ambiguity=hit[1:], note=f"Kotlin `external fun {d['name']}` ↔ exported `{g.nodes[hit[0]].name}` (exact JNI symbol)")
            g.diag["jni_bound"] += 1
        else:
            b.edge("JNI_BINDS", nid, f"unresolved:jni:{cont}.{d['name']}", file=n.file, line=n.start_line,
                   cls=S.UNRESOLVED, conf=0.0, method="jni-name-mangling",
                   note="no `Java_*` export with this class+method" + (
                       f"; RegisterNatives/tables exist in {reg_files} (not matched)" if reg_files else ""))
            g.diag["jni_unbound_kotlin"] += 1
    for (cls, meth), ids in sorted(jni_by_class_method.items()):
        for i in ids:
            if i not in bound_native:
                g.diag["jni_orphan_exports"] += 1
                g.nodes[i].attrs["jni_orphan"] = True

    # native -> Kotlin callbacks
    for path, lst in file_fns.items():
        x = cpp[path]
        for cb in x["jni_callbacks"]:
            owner = next((nid for nid, fn in lst if fn["start_line"] <= cb["line"] <= fn["end_line"]), f"file:{path}")
            if cb["kind"] == "FindClass":
                fq = cb["class"].replace("/", ".")
                tf = fq if fq in b.type_node else fq.replace("$", ".")
                if tf in b.type_node:
                    b.edge("NATIVE_CALLBACK", owner, b.type_node[tf], file=path, line=cb["line"], cls=S.STATIC_EXACT,
                           method="jni-reflection-literal", note=f"FindClass(\"{cb['class']}\")")
                continue
            if not cb["name_literal"]:
                b.edge("NATIVE_CALLBACK", owner, f"unresolved:jni-callback:{path}:{cb['line']}", file=path,
                       line=cb["line"], cls=S.UNRESOLVED, conf=0.0, method="jni-reflection-dynamic",
                       note=f"{cb['kind']} with non-literal member name")
                continue
            classes = [c.replace("/", ".") for c in cb["classes"]]
            tfs = [c for c in classes if c in b.type_node]
            if len(tfs) == 1:
                found = b.find_members(tfs[0], cb["name"], ("fn", "prop"))
                if found:
                    b.edge("NATIVE_CALLBACK", owner, found[0], file=path, line=cb["line"], cls=S.STATIC_EXACT,
                           method="jni-reflection-literal", ambiguity=found[1:],
                           note=f"{cb['kind']}({cb['recv']}, \"{cb['name']}\", \"{cb['sig']}\") → Kotlin member")
                    continue
            b.edge("NATIVE_CALLBACK", owner, f"unresolved:jni-callback:{cb['name']}", file=path, line=cb["line"],
                   cls=S.UNRESOLVED, conf=0.0, method="jni-reflection-dynamic",
                   note=f"{cb['kind']} `{cb['name']}` {cb['sig']}: receiver class '{cb['recv']}' not statically known "
                        f"(candidates: {classes or 'none'}) — typically a Kotlin lambda/object passed at runtime")
            g.diag["jni_callbacks_unresolved"] += 1


# ------------------------------------------------------------------ loadLibrary
def _load_library(b) -> None:
    g = b.g
    targets = {n.name: n.id for n in g.nodes.values() if n.kind == "cmake_target"}
    for path in sorted(b.ex):
        x = b.ex[path]
        if x.get("language") != "kotlin":
            continue
        loads = [c for c in x["calls"] if c["name"] in ("loadLibrary", "load") and c.get("q") in ("System", "Runtime")]
        for c in loads:
            lits = [s for s in x["strings"] if s["line"] == c["line"] or s["line"] == c.get("end_line")]
            own = b.idx2id[path].get(c["owner"]) if c["owner"] is not None else f"file:{path}"
            enc = None
            d = b.decl_of.get(own)
            # attribute to the enclosing type when called from init/static block
            if own and own in g.nodes and g.nodes[own].kind in ("property", "function", "flow"):
                enc = own
            src = enc or own
            lit = lits[0]["v"] if lits else None
            if lit and lit in targets:
                b.edge("LOADS_LIBRARY", src, targets[lit], file=path, line=c["line"], cls=S.BUILD_DECLARED, method="loadLibrary-literal",
                       note=f"System.loadLibrary(\"{lit}\") matches CMake target `{lit}`")
            else:
                b.edge("LOADS_LIBRARY", src, f"unresolved:library:{lit or '?'}", file=path, line=c["line"], cls=S.UNRESOLVED,
                       conf=0.0, method="loadLibrary-literal",
                       note="library name is not a literal or does not match any parsed CMake target")
