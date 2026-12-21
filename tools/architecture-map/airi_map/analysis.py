"""Architecture and quality analysis over the normalised graph.

Everything reported here is a *candidate* for human review. Nothing is modified.
Duplicate detection is token-based (winnowing over normalised token streams), not
AST-based, because no AST duplication tool (e.g. jscpd/PMD CPD) is installed."""
from __future__ import annotations

import re
from collections import defaultdict
from pathlib import Path

from . import schema as S

TYPE_KINDS = ("class", "interface", "object", "enum", "annotation")
DEP_EDGES = ("REFERENCES", "HAS_DEPENDENCY", "CONSTRUCTS", "CALLS", "EXTENDS", "IMPLEMENTS")
CYCLE_EDGES = ("REFERENCES", "HAS_DEPENDENCY", "CONSTRUCTS", "EXTENDS", "IMPLEMENTS")
INBOUND_USE = DEP_EDGES + ("IMPORTS", "DECLARES_COMPONENT", "NATIVE_CALLBACK", "JNI_BINDS", "DISPATCHES",
                           "REGISTERS", "NAVIGATES_TO", "PROVIDES", "OVERRIDES", "PRODUCES_EVENT", "CONSUMES_EVENT",
                           "INITIALIZES")
ENTRY_ANNOTATIONS = {
    "Composable", "Preview", "Test", "Dao", "Entity", "Database", "Provides", "Module", "Binds", "Serializable",
    "Parcelize", "HiltViewModel", "AndroidEntryPoint", "HiltAndroidApp", "JvmStatic", "JvmName", "Keep", "SerializedName",
    "TypeConverter", "TypeConverters", "Before", "After", "BeforeClass", "AfterClass", "RunWith", "Rule", "ClassRule",
    "Suppress", "VisibleForTesting", "ExperimentalApi", "Inject", "Singleton", "JavascriptInterface", "Json",
    "OptIn", "RequiresApi", "Composable", "PreviewLightDark", "PreviewScreenSizes",
}
ROLE_SUFFIXES = ("Manager", "Registry", "Router", "Dispatcher", "Orchestrator", "Repository", "Store", "Provider",
                 "Backend", "Engine", "Service", "Controller", "Handler", "Bridge", "Coordinator", "Gateway", "Loop",
                 "Executor", "Runner", "Planner", "Agent", "Factory", "Resolver", "Monitor", "Tracker", "Scheduler")
THRESH = {"file_lines": 800, "cpp_file_lines": 1500, "complexity": 15, "fn_loc": 120, "depth": 6, "class_loc": 800,
          "class_members": 40, "fan_out": 30, "fan_in": 40}


def _owner_type(g, nid: str) -> str | None:
    n = g.nodes.get(nid)
    if not n:
        return None
    if n.kind in TYPE_KINDS:
        return nid
    if n.kind in ("function", "property", "flow"):
        cont = n.qualified_name.rsplit(".", 1)[0]
        for k in TYPE_KINDS:
            if f"{k}:{cont}" in g.nodes:
                return f"{k}:{cont}"
        return None
    return None


def _top_type(g, nid: str) -> str:
    """Outermost enclosing type (nested types roll up) for coupling statistics."""
    n = g.nodes[nid]
    q = n.qualified_name
    # roll up nested types by stripping trailing segments while a parent type exists
    cur = nid
    while True:
        cq = g.nodes[cur].qualified_name
        if "." not in cq:
            return cur
        parent = cq.rsplit(".", 1)[0]
        for k in TYPE_KINDS:
            if f"{k}:{parent}" in g.nodes:
                cur = f"{k}:{parent}"
                break
        else:
            return cur


def _scc(nodes: list, adj: dict) -> list[list]:
    """Iterative Tarjan."""
    index, low, on, stack, out, counter = {}, {}, set(), [], [], [0]
    for root in nodes:
        if root in index:
            continue
        work = [(root, iter(sorted(adj.get(root, ()))))]
        index[root] = low[root] = counter[0]
        counter[0] += 1
        stack.append(root)
        on.add(root)
        while work:
            v, it = work[-1]
            adv = False
            for w in it:
                if w not in index:
                    index[w] = low[w] = counter[0]
                    counter[0] += 1
                    stack.append(w)
                    on.add(w)
                    work.append((w, iter(sorted(adj.get(w, ())))))
                    adv = True
                    break
                elif w in on:
                    low[v] = min(low[v], index[w])
            if adv:
                continue
            work.pop()
            if work:
                low[work[-1][0]] = min(low[work[-1][0]], low[v])
            if low[v] == index[v]:
                comp = []
                while True:
                    w = stack.pop()
                    on.discard(w)
                    comp.append(w)
                    if w == v:
                        break
                out.append(sorted(comp))
    return out


def _cycle_example(comp: list, adj: dict) -> list:
    """Shortest cycle through the lexicographically smallest member (BFS inside the component)."""
    cs = set(comp)
    start = comp[0]
    prev = {start: None}
    q = [start]
    for v in q:
        for w in sorted(adj.get(v, ())):
            if w not in cs:
                continue
            if w == start:
                path = [v]
                while prev[path[-1]] is not None:
                    path.append(prev[path[-1]])
                return list(reversed(path)) + [start]
            if w not in prev:
                prev[w] = v
                q.append(w)
    return [start]


def analyze(g, ex: dict, files: dict, root: Path, adapter_rules: dict | None = None) -> dict:
    res: dict = {"thresholds": THRESH}
    nodes = g.nodes
    # ------------------------------------------------------------ size / complexity
    fl = []
    for p, x in ex.items():
        f = files.get(p)
        if not f or f.vendored or f.is_test and False:
            continue
        lim = THRESH["cpp_file_lines"] if x.get("language") == "cpp" else THRESH["file_lines"]
        if x.get("line_count", 0) >= lim:
            fl.append({"file": p, "lines": x["line_count"], "test": f.is_test, "module": f.module})
    res["oversized_files"] = sorted(fl, key=lambda r: -r["lines"])

    fns = []
    for n in nodes.values():
        if n.kind in ("function", "native_function") and not nodes[f"file:{n.file}"].attrs.get("vendored"):
            c = n.attrs.get("complexity") or 0
            loc = n.attrs.get("loc") or 0
            d = n.attrs.get("max_depth") or 0
            if c >= THRESH["complexity"] or loc >= THRESH["fn_loc"] or d >= THRESH["depth"]:
                fns.append({"id": n.id, "name": n.qualified_name, "file": n.file, "line": n.start_line,
                            "complexity": c, "loc": loc, "depth": d,
                            "test": bool(nodes[f"file:{n.file}"].attrs.get("is_test"))})
    res["complex_functions"] = sorted(fns, key=lambda r: (-r["complexity"], -r["loc"], r["id"]))

    members = defaultdict(int)
    for e in g.edges.values():
        if e.type == "CONTAINS" and e.src in nodes and nodes[e.src].kind in TYPE_KINDS and \
                nodes[e.dst].kind in ("function", "property", "flow"):
            members[e.src] += 1
    big = []
    for n in nodes.values():
        if n.kind in TYPE_KINDS and n.start_line:
            loc = n.attrs.get("loc", 0)
            m = members.get(n.id, 0)
            if loc >= THRESH["class_loc"] or m >= THRESH["class_members"]:
                big.append({"id": n.id, "name": n.qualified_name, "file": n.file, "line": n.start_line, "loc": loc,
                            "members": m, "test": bool(nodes[f"file:{n.file}"].attrs.get("is_test"))})
    res["large_types"] = sorted(big, key=lambda r: (-r["loc"], r["id"]))

    # ------------------------------------------------------------ coupling (type level)
    out_all, in_all = defaultdict(set), defaultdict(set)
    out_ex, in_ex = defaultdict(set), defaultdict(set)
    dep_edges_exact: dict[tuple, list] = defaultdict(list)
    cycle_edges_exact: dict[tuple, list] = defaultdict(list)
    cycle_adj: dict[str, set] = defaultdict(set)
    for e in g.edges.values():
        if e.type not in DEP_EDGES:
            continue
        a, b = _owner_type(g, e.src), _owner_type(g, e.dst)
        if not a or not b:
            continue
        a, b = _top_type(g, a), _top_type(g, b)
        if a == b:
            continue
        if nodes[a].attrs.get("is_test") or nodes[f"file:{nodes[a].file}"].attrs.get("is_test"):
            continue
        out_all[a].add(b)
        in_all[b].add(a)
        if e.classification in S.VERIFIED_CLASSES:
            out_ex[a].add(b)
            in_ex[b].add(a)
            dep_edges_exact[(a, b)].append(e)
            if e.type in CYCLE_EDGES:
                cycle_adj[a].add(b)
                cycle_edges_exact[(a, b)].append(e)
    rows = []
    for t in sorted(set(out_all) | set(in_all)):
        rows.append({"id": t, "name": nodes[t].qualified_name, "file": nodes[t].file, "fan_out_all": len(out_all[t]),
                     "fan_out_verified": len(out_ex[t]), "fan_in_all": len(in_all[t]), "fan_in_verified": len(in_ex[t]),
                     "kind": nodes[t].kind})
    res["coupling"] = {
        "top_fan_out": sorted(rows, key=lambda r: (-r["fan_out_verified"], r["id"]))[:40],
        "top_fan_in": sorted(rows, key=lambda r: (-r["fan_in_verified"], r["id"]))[:40],
        "hot": [r for r in rows if r["fan_out_verified"] >= THRESH["fan_out"] or r["fan_in_verified"] >= THRESH["fan_in"]],
        "types_measured": len(rows),
    }

    # ------------------------------------------------------------ structural type/package cycles
    # CALLS are counted separately below; event, registry and runtime relations are not dependency cycles.
    adj_t = {k: set(v) for k, v in cycle_adj.items()}
    comps = [c for c in _scc(sorted(adj_t), adj_t) if len(c) > 1]
    cyc = []
    for c in sorted(comps, key=lambda c: (-len(c), c[0]))[:30]:
        path = _cycle_example(c, adj_t)
        ev = []
        for a, b in zip(path, path[1:]):
            es = cycle_edges_exact.get((a, b), [])
            if es:
                e = sorted(es, key=lambda e: (e.file, e.start_line))[0]
                ev.append({"from": nodes[a].qualified_name, "to": nodes[b].qualified_name, "type": e.type,
                           "file": e.file, "line": e.start_line, "class": e.classification})
        cyc.append({"size": len(c), "members_sample": [nodes[x].qualified_name for x in c[:12]], "example_cycle": ev})
    res["cycles_types"] = {"components": len(comps), "largest": max((len(c) for c in comps), default=0),
                           "types_in_cycles": sum(len(c) for c in comps), "top": cyc}
    # package level
    def pkg_of(tid):
        q = nodes[tid].qualified_name
        return q.rsplit(".", 1)[0] if "." in q else ""
    padj: dict[str, set] = defaultdict(set)
    pedge_ev: dict[tuple, tuple] = {}
    for (a, b), es in cycle_edges_exact.items():
        pa, pb = pkg_of(a), pkg_of(b)
        if pa != pb and pa and pb:
            padj[pa].add(pb)
            e = sorted(es, key=lambda e: (e.file, e.start_line))[0]
            pedge_ev.setdefault((pa, pb), (e.file, e.start_line, e.type))
    pcomps = [c for c in _scc(sorted(set(padj) | {x for v in padj.values() for x in v}), padj) if len(c) > 1]
    pc = []
    for c in sorted(pcomps, key=lambda c: (-len(c), c[0]))[:20]:
        path = _cycle_example(c, padj)
        pc.append({"size": len(c), "packages_sample": c[:15],
                   "example_cycle": [{"from": a, "to": b, "evidence": "%s:%s (%s)" % pedge_ev.get((a, b), ("?", 0, "?"))}
                                     for a, b in zip(path, path[1:])]})
    res["cycles_packages"] = {"components": len(pcomps), "largest": max((len(c) for c in pcomps), default=0),
                              "packages_total": len(set(padj) | {x for v in padj.values() for x in v}), "top": pc}
    # Direct, statically resolved function calls only. Inferred/unresolved calls are excluded.
    call_adj: dict[str, set] = defaultdict(set)
    call_ev: dict[tuple, list] = defaultdict(list)
    for e in g.edges.values():
        if e.type != "CALLS" or e.classification != S.STATIC_EXACT or e.src not in nodes or e.dst not in nodes:
            continue
        if nodes[e.src].kind not in ("function", "native_function") or nodes[e.dst].kind not in ("function", "native_function"):
            continue
        call_adj[e.src].add(e.dst)
        call_ev[(e.src, e.dst)].append(e)
    call_nodes = sorted(set(call_adj) | {v for vs in call_adj.values() for v in vs})
    call_comps = [c for c in _scc(call_nodes, call_adj)
                  if len(c) > 1 or (len(c) == 1 and c[0] in call_adj.get(c[0], set()))]
    call_rows = []
    for c in sorted(call_comps, key=lambda c: (-len(c), c[0]))[:30]:
        path = _cycle_example(c, call_adj)
        ev = []
        for a, b in zip(path, path[1:]):
            es = call_ev.get((a, b), [])
            if es:
                e = sorted(es, key=lambda e: (e.file, e.start_line))[0]
                ev.append({"from": nodes[a].qualified_name, "to": nodes[b].qualified_name,
                           "file": e.file, "line": e.start_line, "class": e.classification})
        call_rows.append({"size": len(c), "members_sample": [nodes[x].qualified_name for x in c[:12]],
                          "example_cycle": ev})
    res["cycles_calls"] = {"components": len(call_comps), "largest": max((len(c) for c in call_comps), default=0),
                            "functions_in_cycles": sum(len(c) for c in call_comps), "top": call_rows,
                            "basis": "STATIC_EXACT CALLS between indexed function nodes; inferred calls and runtime/event edges excluded"}
    # Gradle project declarations only; these are not a resolved compile graph.
    madj: dict[str, set] = defaultdict(set)
    for e in g.edges.values():
        if e.type == "MODULE_DEPENDS_ON" and e.classification == S.BUILD_DECLARED and e.dst in nodes:
            madj[e.src].add(e.dst)
    mcomps = [c for c in _scc(sorted(nodes_k for nodes_k in nodes if nodes_k.startswith("module:")), madj) if len(c) > 1]
    res["cycles_modules"] = {"components": len(mcomps), "members": [c for c in mcomps],
                              "basis": "lexical Gradle project dependency declarations; not resolved or compiled"}

    # ------------------------------------------------------------ duplication
    res["duplication"] = _duplication(g, ex, files)

    # ------------------------------------------------------------ unused candidates
    res["unused_candidates"] = _unused(g, ex, files, root)

    # ------------------------------------------------------------ responsibilities / boundaries
    res["similar_responsibilities"] = _responsibilities(g, files)
    res["boundaries"] = _boundaries(g, dep_edges_exact, adapter_rules or {})
    return res


# ---------------------------------------------------------------------------
def _duplication(g, ex, files) -> dict:
    nodes = g.nodes
    key = {(n.file, n.start_line): n.id for n in nodes.values() if n.kind == "function"}
    fps: dict[str, set] = {}
    toks: dict[str, int] = {}
    whole: dict[int, list] = defaultdict(list)
    for p, x in ex.items():
        if x.get("language") != "kotlin" or files[p].vendored:
            continue
        for d in x["decls"]:
            if d["kind"] != "function" or not d.get("fps") or d.get("tokens", 0) < 60:
                continue
            nid = key.get((p, d["start_line"]))
            if not nid:
                continue
            fps[nid] = set(d["fps"])
            toks[nid] = d["tokens"]
            whole[d["fp_whole"]].append(nid)
    index: dict[int, list] = defaultdict(list)
    for nid, s in fps.items():
        for f in s:
            index[f].append(nid)
    pair_hits: dict[tuple, int] = defaultdict(int)
    for f, lst in index.items():
        if 1 < len(lst) <= 25:
            for i in range(len(lst)):
                for j in range(i + 1, len(lst)):
                    pair_hits[(lst[i], lst[j])] += 1
    sims = []
    for (a, b), hits in pair_hits.items():
        if hits < 4:
            continue
        fa, fb = fps[a], fps[b]
        jac = len(fa & fb) / len(fa | fb)
        if jac >= 0.8:
            sims.append((a, b, jac))
    parent = {}

    def find(x):
        parent.setdefault(x, x)
        while parent[x] != x:
            parent[x] = parent[parent[x]]
            x = parent[x]
        return x
    minsim: dict[str, float] = {}
    for a, b, j in sims:
        ra, rb = find(a), find(b)
        if ra != rb:
            parent[rb] = ra
    groups: dict[str, list] = defaultdict(list)
    for x in parent:
        groups[find(x)].append(x)
    clusters = []
    for r, mem in groups.items():
        mem = sorted(mem)
        pair = [j for a, b, j in sims if find(a) == r]
        clusters.append({
            "size": len(mem), "min_similarity": round(min(pair), 3), "tokens": max(toks[m] for m in mem),
            "exact_body_match": len({ex_whole for ex_whole in [next((w for w, l in whole.items() if m in l), None) for m in mem]}) == 1,
            "members": [{"id": m, "file": nodes[m].file, "line": nodes[m].start_line, "name": nodes[m].qualified_name,
                         "test": bool(nodes[f"file:{nodes[m].file}"].attrs.get("is_test"))} for m in mem]})
    clusters.sort(key=lambda c: (-c["tokens"] * c["size"], c["members"][0]["id"]))
    # exact duplicate files
    byhash: dict[str, list] = defaultdict(list)
    for p, f in files.items():
        if f.sha256 and f.language in ("kotlin", "cpp", "cpp-header") and f.size > 400 and not f.vendored:
            byhash[f.sha256].append(p)
    dup_files = sorted([sorted(v) for v in byhash.values() if len(v) > 1])
    return {"method": "token winnowing (k=10,w=6), Jaccard>=0.8, >=60 tokens; identifiers/numbers/strings normalised",
            "functions_fingerprinted": len(fps), "clusters": clusters, "exact_duplicate_files": dup_files}


def _unused(g, ex, files, root: Path) -> dict:
    nodes = g.nodes
    used_types, called_names, strings = set(), set(), set()
    file_types_used: dict[str, set] = {}
    for p, x in ex.items():
        if x.get("language") != "kotlin":
            continue
        s = set()
        for t in x["types_used"]:
            s.add(t["name"])
        file_types_used[p] = s
        for c in x["calls"]:
            called_names.add(c["name"])
        for r in x["refs"]:
            called_names.add(r["member"])
        for st in x["strings"]:
            strings.add(st["v"])
    string_tokens: set[str] = set()
    for sv in strings:
        if len(sv) <= 200:
            string_tokens.update(re.findall(r"[A-Za-z_]\w*", sv))
    # identifiers mentioned in non-Kotlin analysable files (xml/cmake/gradle/json etc.)
    other_tokens: set[str] = set()
    for p, f in files.items():
        if f.language in ("xml", "cmake", "toml", "kotlin-script", "json", "yaml", "properties") and f.size < 2_000_000:
            try:
                other_tokens.update(re.findall(r"[A-Za-z_][\w]*", (root / p).read_text(encoding="utf-8", errors="replace")))
            except OSError:
                pass
    token_total: dict[str, int] = defaultdict(int)
    for p, s in file_types_used.items():
        for t in s:
            token_total[t] += 1
    inbound = defaultdict(list)
    for e in g.edges.values():
        if e.type in INBOUND_USE:
            inbound[e.dst].append(e)
    out_types, out_fns = [], []
    manifest_decl = {e.dst for e in g.edges.values() if e.type == "DECLARES_COMPONENT"}
    for n in sorted(nodes.values(), key=lambda n: n.id):
        fnode = nodes.get(f"file:{n.file}") if n.file else None
        if not fnode or n.kind not in TYPE_KINDS + ("function",):
            continue
        is_test = bool(fnode.attrs.get("is_test"))
        if is_test or fnode.attrs.get("vendored"):
            continue
        anns = set(n.attrs.get("annotations", []))
        reasons = []
        if anns & ENTRY_ANNOTATIONS:
            reasons.append("entry-point/framework annotation: " + ",".join(sorted(anns & ENTRY_ANNOTATIONS)))
        if n.id in manifest_decl:
            reasons.append("declared in AndroidManifest")
        if n.attrs.get("override") or n.attrs.get("external"):
            reasons.append("override/external (called via supertype or JNI)")
        if n.name in other_tokens:
            reasons.append("name appears in non-Kotlin file (xml/cmake/gradle/json/yaml)")
        if n.name in string_tokens:
            reasons.append("name appears inside a string literal (possible reflection/string dispatch)")
        ins = [e for e in inbound.get(n.id, []) if (e.file != n.file or e.src != n.id)]
        # a type is also used if one of its members is referenced
        if n.kind in TYPE_KINDS:
            for e in g.out_edges(n.id):
                if e.type == "CONTAINS":
                    ins += [x for x in inbound.get(e.dst, []) if x.file != n.file]
            others = token_total.get(n.name, 0) - (1 if n.name in file_types_used.get(n.file, set()) else 0)
            if ins or others > 0:
                continue
            if n.name == "Companion" or n.attrs.get("companion"):
                continue
            nested = "." in n.qualified_name and any(f"{k}:{n.qualified_name.rsplit('.', 1)[0]}" in nodes for k in TYPE_KINDS)
            out_types.append({"id": n.id, "name": n.qualified_name, "file": n.file, "line": n.start_line,
                              "nested": nested, "exclusions": reasons, "kind": n.kind})
        else:
            if n.attrs.get("private") and False:
                continue
            if n.name in called_names or ins:
                continue
            if n.attrs.get("composable") and False:
                continue
            if n.name in ("main", "onCreate", "toString", "equals", "hashCode", "invoke", "getValue", "setValue",
                          "provideDelegate", "compareTo", "iterator", "contains", "get", "set"):
                continue
            out_fns.append({"id": n.id, "name": n.qualified_name, "file": n.file, "line": n.start_line,
                            "loc": n.attrs.get("loc", 0), "exclusions": reasons})
    return {
        "method": "no inbound graph edge AND simple name never used elsewhere (type tokens / any call name)",
        "caveat": "Reflection, DI, manifests, JNI, generated code and external entry points can hide real uses; "
                  "entries with a non-empty `exclusions` list are explicitly doubtful.",
        "types": out_types, "functions": out_fns}


def _responsibilities(g, files) -> dict:
    nodes = g.nodes
    by_suffix: dict[str, list] = defaultdict(list)
    by_simple: dict[str, list] = defaultdict(list)
    for n in nodes.values():
        if n.kind in TYPE_KINDS and n.start_line and not files[n.file].is_test and not files[n.file].vendored:
            by_simple[n.name].append(n)
            if n.name == "Companion" or n.attrs.get("companion"):
                continue
            for s in ROLE_SUFFIXES:
                if n.name.endswith(s) and len(n.name) > len(s):
                    by_suffix[s].append(n)
                    break
    suffix = {}
    for s, lst in sorted(by_suffix.items()):
        pk = {n.qualified_name.rsplit(".", 1)[0] for n in lst}
        suffix[s] = {"count": len(lst), "packages": len(pk),
                     "members": [{"name": n.qualified_name, "kind": n.kind, "file": n.file, "line": n.start_line}
                                 for n in sorted(lst, key=lambda n: n.qualified_name)[:60]]}
    same_name = [{"name": k, "declarations": [{"fqn": n.qualified_name, "kind": n.kind, "file": n.file, "line": n.start_line}
                                              for n in sorted(v, key=lambda n: n.qualified_name)]}
                 for k, v in sorted(by_simple.items()) if len(v) > 1 and k != "Companion" and
                 len({n.qualified_name for n in v}) > 1]
    # same stem with different role suffix (e.g. FooManager + FooController + FooHandler)
    stems: dict[str, list] = defaultdict(list)
    for s, lst in by_suffix.items():
        for n in lst:
            stems[n.name[: -len(s)]].append(n)
    multi = [{"stem": k, "types": [{"name": n.qualified_name, "file": n.file, "line": n.start_line} for n in v]}
             for k, v in sorted(stems.items()) if len({n.name for n in v}) > 1 and len(k) >= 4]
    return {"by_role_suffix": suffix, "same_simple_name": same_name, "same_stem_different_role": multi,
            "note": "Name-based grouping (heuristic). Similar names do not prove overlapping behaviour."}


def _boundaries(g, dep_edges_exact, rules: dict) -> dict:
    nodes = g.nodes
    qs = [n.qualified_name for n in nodes.values() if n.kind in TYPE_KINDS and "." in n.qualified_name]
    base = ""
    if qs:
        parts = [q.split(".") for q in qs]
        pre = parts[0]
        for p in parts[1:]:
            i = 0
            while i < min(len(pre), len(p)) and pre[i] == p[i]:
                i += 1
            pre = pre[:i]
            if not pre:
                break
        base = ".".join(pre[:3]) if len(pre) >= 1 else ""
        base = ".".join(pre)
    depth = rules.get("subsystem_depth", 1)

    def sub(tid):
        q = nodes[tid].qualified_name
        rest = q[len(base) + 1:] if base and q.startswith(base + ".") else q
        segs = rest.split(".")[:-1]
        return ".".join(segs[:depth]) or "(root)"
    mat: dict[tuple, int] = defaultdict(int)
    ev: dict[tuple, tuple] = {}
    for (a, b), es in dep_edges_exact.items():
        sa, sb = sub(a), sub(b)
        if sa != sb:
            mat[(sa, sb)] += len(es)
            e = sorted(es, key=lambda e: (e.file, e.start_line))[0]
            ev.setdefault((sa, sb), (e.file, e.start_line))
    mutual = []
    for (a, b), n in sorted(mat.items()):
        if a < b and (b, a) in mat:
            mutual.append({"a": a, "b": b, "a_to_b": n, "b_to_a": mat[(b, a)], "evidence_a_to_b": "%s:%s" % ev[(a, b)],
                           "evidence_b_to_a": "%s:%s" % ev[(b, a)]})
    viol = []
    order = rules.get("layers", [])
    rank = {name: i for i, name in enumerate(order)}
    for (a, b), n in sorted(mat.items()):
        if a in rank and b in rank and rank[a] < rank[b]:
            viol.append({"lower": a, "upper": b, "edges": n, "evidence": "%s:%s" % ev[(a, b)]})
    # single-file multi-type
    per_file: dict[str, int] = defaultdict(int)
    for n in nodes.values():
        if n.kind in TYPE_KINDS and n.start_line and "." in n.qualified_name:
            parent = n.qualified_name.rsplit(".", 1)[0]
            if not any(f"{k}:{parent}" in nodes for k in TYPE_KINDS):
                per_file[n.file] += 1
    grab = [{"file": f, "top_level_types": c} for f, c in sorted(per_file.items(), key=lambda t: (-t[1], t[0])) if c >= 8][:30]
    # package vs directory mismatch
    mism = []
    for n in nodes.values():
        if n.kind == "package":
            continue
    return {"base_package": base, "subsystem_depth": depth,
            "matrix": [{"from": a, "to": b, "edges": c, "evidence": "%s:%s" % ev[(a, b)]}
                       for (a, b), c in sorted(mat.items(), key=lambda t: (-t[1], t[0]))],
            "mutual_dependencies": mutual, "layer_violations": viol, "layers_assumed": order,
            "files_with_many_top_level_types": grab}
