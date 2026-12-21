"""Graph queries: symbol resolution, change impact, and path tracing.

Evidence handling: every hop reports the edge's classification and source location. A path's
strength is its WEAKEST hop. Unresolved edges are never traversed unless asked for."""
from __future__ import annotations

import heapq
import json
from collections import defaultdict, deque
from pathlib import Path

from . import schema as S
from .graph import Graph, MAX_SITES

TYPE_KINDS = ("class", "interface", "object", "enum", "annotation", "typealias")
MEMBER_KINDS = ("function", "property", "flow")
STRENGTH = {S.STATIC_EXACT: 0, S.BUILD_RESOLVED: 0, S.RUNTIME_OBSERVED: 0,
            S.BUILD_DECLARED: 1, S.INFERRED: 1, S.UNRESOLVED: 2}

# dependency direction: `src depends on dst` for these edge types (impact walks them backwards)
DEPENDS = {"CALLS", "CONSTRUCTS", "REFERENCES", "HAS_DEPENDENCY", "EXTENDS", "IMPLEMENTS", "SUPERTYPE", "OVERRIDES",
           "JNI_BINDS", "NATIVE_CALLBACK", "CONSUMES_EVENT", "PRODUCES_EVENT", "IMPORTS", "DECLARES_COMPONENT",
           "DISPATCHES", "REGISTERS", "PROVIDES", "MODULE_DEPENDS_ON", "LINKS", "COMPILES", "LOADS_LIBRARY",
           "INCLUDES", "TESTS", "USES_LIBRARY", "INITIALIZES", "NAVIGATES_TO"}
# execution-direction edges for `trace`
FLOW_FWD = {"CALLS", "CONSTRUCTS", "REFERENCES", "HAS_DEPENDENCY", "INITIALIZES", "DISPATCHES", "REGISTERS",
            "NAVIGATES_TO", "JNI_BINDS", "NATIVE_CALLBACK", "PROVIDES", "LOADS_LIBRARY"}


class Ambiguous(Exception):
    def __init__(self, query, candidates):
        super().__init__(f"'{query}' is ambiguous")
        self.query, self.candidates = query, candidates


def load(graph_json: Path) -> Graph:
    data = json.loads(graph_json.read_text(encoding="utf-8"))
    g = Graph()
    for n in data["nodes"]:
        g.nodes[n["id"]] = S.Node(**n)
    for e in data["edges"]:
        attrs = e.pop("attrs", {})
        edge = S.Edge(**e)
        edge.__dict__["_sites"] = attrs.get("lines", [])
        edge.__dict__["_count"] = attrs.get("count", 1)
        g.edges[(edge.type, edge.src, edge.dst, edge.classification)] = edge
    g.diag.update(data.get("diagnostics", {}))
    g.notes = data.get("notes", [])
    return g


# ------------------------------------------------------------------ resolution
def _members_of(g: Graph, nid: str) -> list[str]:
    out, stack, seen = [], [nid], {nid}
    while stack:
        cur = stack.pop()
        for e in g.out_edges(cur):
            if e.type == "CONTAINS" and e.dst not in seen and e.dst in g.nodes and g.nodes[e.dst].kind in TYPE_KINDS + MEMBER_KINDS + ("native_function",):
                seen.add(e.dst)
                out.append(e.dst)
                stack.append(e.dst)
    return out


def resolve(g: Graph, q: str, *, allow_ambiguous: bool = False) -> list[str]:
    """Resolve a user string to symbol node ids. Order: exact id, file path, qualified name, simple name."""
    if q in g.nodes:
        base = [q]
    else:
        base = []
        qn = q.replace("\\", "/")
        fid = f"file:{qn}"
        if fid in g.nodes:
            base = [fid]
        else:
            suffix = [n.id for n in g.nodes.values() if n.kind == "file" and n.qualified_name.endswith("/" + qn)]
            if len(suffix) == 1:
                base = suffix
            elif len(suffix) > 1 and not allow_ambiguous:
                raise Ambiguous(q, suffix)
            elif suffix:
                base = suffix
        if not base:
            exact = [n.id for n in g.nodes.values() if n.qualified_name == q and n.kind != "file"]
            if exact:
                base = sorted(exact)
        if not base:
            cands = [n for n in g.by_name(q) if n.kind != "file"]
            if "." in q and not cands:
                cands = [n for n in g.nodes.values() if n.qualified_name.endswith("." + q) and n.kind != "file"]
            types = [n for n in cands if n.kind in TYPE_KINDS and n.name != "Companion"]
            pick = types if types else cands
            # a Kotlin `object`/class + same-named function (e.g. composable) -> keep types only
            if len(pick) > 1 and not allow_ambiguous:
                raise Ambiguous(q, [n.id for n in pick])
            base = [n.id for n in pick]
    if not base:
        return []
    out = []
    for b in base:
        n = g.nodes[b]
        out.append(b)
        if n.kind == "file":
            out += [e.dst for e in g.out_edges(b) if e.type == "CONTAINS"]
            for e in list(out):
                pass
            # nested expansion
            for d in list(out[1:]):
                if d in g.nodes and g.nodes[d].kind in TYPE_KINDS:
                    out += _members_of(g, d)
        elif n.kind in TYPE_KINDS:
            out += _members_of(g, b)
    return sorted(set(out))


def _unit(g: Graph, nid: str) -> str:
    """Roll a node up to its containing top-level type (or its file / itself)."""
    n = g.nodes[nid]
    if n.kind in TYPE_KINDS + MEMBER_KINDS:
        cur = nid
        while True:
            par = [e.src for e in g.in_edges(cur) if e.type == "CONTAINS" and e.src in g.nodes
                   and g.nodes[e.src].kind in TYPE_KINDS]
            if not par:
                return cur
            cur = par[0]
    return nid


def _weak(a: str, b: str) -> str:
    return a if STRENGTH[a] >= STRENGTH[b] else b


# ------------------------------------------------------------------ impact
def impact(g: Graph, targets: list[str], depth: int = 3, min_conf: float = 0.0, include_inferred: bool = True,
           cap: int = 800) -> dict:
    tset = set(targets)
    seen: dict[str, dict] = {}
    frontier = deque([(t, 0, S.STATIC_EXACT, None) for t in sorted(tset)])
    visited = set(tset)
    while frontier:
        cur, d, strength, _ = frontier.popleft()
        if d >= depth:
            continue
        for e in g.in_edges(cur):
            if e.type not in DEPENDS or e.src in tset:
                continue
            if e.classification == S.UNRESOLVED or e.confidence < min_conf:
                continue
            if not include_inferred and e.classification not in S.VERIFIED_CLASSES:
                continue
            st = _weak(strength, e.classification)
            # reverse-dispatch: overriders of an impacted function and implementers are also affected
            if e.src in visited:
                if e.src in seen and STRENGTH[st] < STRENGTH[seen[e.src]["strength"]] and seen[e.src]["depth"] == d + 1:
                    seen[e.src]["strength"] = st
                continue
            visited.add(e.src)
            if len(seen) >= cap:
                continue
            seen[e.src] = {"depth": d + 1, "strength": st, "via": e, "from": cur}
            frontier.append((e.src, d + 1, st, e))
    units: dict[str, dict] = {}
    for nid, info in seen.items():
        u = _unit(g, nid)
        un = g.nodes[u]
        cur = units.get(u)
        if cur is None or info["depth"] < cur["depth"] or (info["depth"] == cur["depth"] and STRENGTH[info["strength"]] < STRENGTH[cur["strength"]]):
            e = info["via"]
            units[u] = {"unit": u, "name": un.qualified_name or un.name, "kind": un.kind, "file": un.file,
                        "line": un.start_line, "depth": info["depth"], "strength": info["strength"],
                        "via_type": e.type, "via_file": e.file, "via_line": e.start_line,
                        "via_symbol": g.nodes[info["from"]].qualified_name or info["from"],
                        "test": bool(g.nodes.get(f"file:{un.file}") and g.nodes[f"file:{un.file}"].attrs.get("is_test")),
                        "members_hit": 1}
        else:
            cur["members_hit"] += 1
    ordered = sorted(units.values(), key=lambda r: (r["depth"], STRENGTH[r["strength"]], r["name"]))
    modules = sorted({g.nodes[f"file:{u['file']}"].module for u in ordered if u["file"] and f"file:{u['file']}" in g.nodes})
    comps = [u for u in ordered if g.nodes[u["unit"]].attrs.get("manifest_component")]
    # unresolved outgoing relations of the target set (risk of hidden coupling)
    risks = []
    for t in sorted(tset):
        for e in g.out_edges(t):
            if e.classification == S.UNRESOLVED:
                risks.append({"from": g.nodes[t].qualified_name, "type": e.type, "file": e.file, "line": e.start_line,
                              "why": e.note})
    names = {g.nodes[t].name for t in tset if g.nodes[t].kind in TYPE_KINDS + MEMBER_KINDS}
    mention = []
    for e in g.edges.values():
        if e.classification == S.UNRESOLVED and e.dst.startswith("unresolved:") and any(
                f".{n}" in e.dst or e.dst.endswith(n) for n in names):
            mention.append({"type": e.type, "file": e.file, "line": e.start_line, "dst": e.dst, "why": e.note})
    return {"targets": [g.nodes[t].qualified_name or t for t in sorted(tset)][:50], "target_count": len(tset),
            "impacted": ordered, "modules": modules, "components": [c["name"] for c in comps],
            "tests": [u for u in ordered if u["test"]], "unresolved_outgoing": risks[:30],
            "unresolved_mentions": mention[:30], "depth": depth, "min_confidence": min_conf,
            "truncated": len(seen) >= cap}


def format_impact(r: dict, limit: int = 60) -> str:
    L = [f"Targets ({r['target_count']} symbols): " + ", ".join(r["targets"][:8]) + (" ..." if r["target_count"] > 8 else "")]
    prod = [u for u in r["impacted"] if not u["test"]]
    L.append(f"Impacted production units: {len(prod)} | tests: {len(r['tests'])} | modules: {', '.join(r['modules']) or '-'}")
    if r["truncated"]:
        L.append("WARNING: result truncated (cap reached); narrow the target or lower --depth")
    for lvl in range(1, r["depth"] + 1):
        rows = [u for u in prod if u["depth"] == lvl]
        if not rows:
            continue
        L.append(f"\n-- depth {lvl}: {len(rows)} unit(s)")
        for u in rows[:limit]:
            L.append(f"  [{u['strength']}] {u['name']}  ({u['kind']}, {u['file']}:{u['line']})  "
                     f"<- {u['via_type']} at {u['via_file']}:{u['via_line']} (hits {u['members_hit']})")
        if len(rows) > limit:
            L.append(f"  ... {len(rows) - limit} more")
    if r["tests"]:
        L.append(f"\n-- tests referencing the target ({len(r['tests'])}):")
        for u in r["tests"][:15]:
            L.append(f"  [{u['strength']}] {u['name']}  {u['file']}:{u['line']}")
    if r["components"]:
        L.append("\n-- manifest components impacted: " + ", ".join(r["components"]))
    if r["unresolved_outgoing"] or r["unresolved_mentions"]:
        L.append("\n-- UNRESOLVED relations touching the target (NOT counted above; verify manually):")
        for x in r["unresolved_outgoing"][:10]:
            L.append(f"  {x['type']} {x['file']}:{x['line']}  {x['why'][:140]}")
        for x in r["unresolved_mentions"][:10]:
            L.append(f"  {x['type']} {x['file']}:{x['line']}  {x['dst']}")
    L.append("\nNote: impact follows resolved edges only. Reflection, DI-by-string, registries and runtime "
             "dispatch may add dependents that are not shown.")
    return "\n".join(L)


# ------------------------------------------------------------------ trace
# behavioural edges are cheaper than structural ones: a type *mentioning* another type is weaker evidence
# of an execution path than an actual call.
TYPE_COST = {"CALLS": 1.0, "CONSTRUCTS": 1.0, "NATIVE_CALLBACK": 1.0, "JNI_BINDS": 1.0, "DISPATCHES": 1.2, "INITIALIZES": 1.0,
             "NAVIGATES_TO": 1.0, "LOADS_LIBRARY": 1.0, "REGISTERS": 1.2, "PROVIDES": 1.5, "HAS_DEPENDENCY": 1.6, "REFERENCES": 2.0}
HUB_FANIN = 40
HUB_PENALTY = 6.0


def hubs(g: Graph) -> set[str]:
    """Nodes that nearly everything depends on (service locators, buses): paths through them say little."""
    srcs: dict[str, set] = defaultdict(set)
    for e in g.edges.values():
        if e.type in ("CALLS", "REFERENCES", "CONSTRUCTS") and e.dst in g.nodes:
            u = _unit(g, e.dst)
            srcs[u].add(_unit(g, e.src) if e.src in g.nodes else e.src)
    return {u for u, s in srcs.items() if len(s) >= HUB_FANIN and g.nodes[u].kind in TYPE_KINDS}


def _fwd_adj(g: Graph, include_unresolved: bool, min_conf: float) -> dict[str, list]:
    adj: dict[str, list] = defaultdict(list)
    producers: dict[str, list] = defaultdict(list)
    consumers: dict[str, list] = defaultdict(list)
    for e in g.sorted_edges():
        if e.classification == S.UNRESOLVED and not include_unresolved:
            continue
        if e.confidence < min_conf and e.classification != S.UNRESOLVED:
            continue
        if e.type in FLOW_FWD and e.dst in g.nodes:
            adj[e.src].append((e.dst, e, "fwd"))
        elif e.type == "PRODUCES_EVENT":
            producers[e.dst].append(e)
        elif e.type == "CONSUMES_EVENT":
            consumers[e.dst].append(e)
        elif e.type == "OVERRIDES" and e.dst in g.nodes:
            adj[e.dst].append((e.src, e, "dispatch"))      # interface fn -> implementation
    for flow, ps in producers.items():
        for p in ps:
            for c in consumers.get(flow, []):
                if p.src != c.src:
                    adj[p.src].append((c.src, c, "event"))   # producer -> (flow) -> consumer
    return adj


def trace(g: Graph, src_q: str, dst_q: str, *, min_conf: float = 0.0, include_unresolved: bool = False,
          max_hops: int = 12) -> dict:
    sources = resolve(g, src_q)
    targets = resolve(g, dst_q)
    if not sources:
        return {"error": f"source '{src_q}' not found"}
    if not targets:
        return {"error": f"destination '{dst_q}' not found"}
    out = {"source": src_q, "destination": dst_q, "paths": []}
    hub_set = hubs(g)
    src_units = {_unit(g, x) for x in sources}
    for label, mc, inf in (("verified evidence only", max(min_conf, 0.99), False),
                           ("best including INFERRED", min_conf, True)):
        adj = _fwd_adj(g, include_unresolved, 0.0)
        tset = set(targets)
        best = None
        dist = {}
        pq = []
        tick = 0
        for s in sources:
            heapq.heappush(pq, (0.0, 0, tick, s, ()))
            tick += 1
        while pq:
            d, hops, _, cur, path = heapq.heappop(pq)
            if cur in dist and dist[cur] <= d:
                continue
            dist[cur] = d
            if cur in tset and path:
                best = (d, path)
                break
            if hops >= max_hops:
                continue
            for nxt, e, kind in adj.get(cur, ()):
                if not inf and (e.classification not in S.VERIFIED_CLASSES):
                    continue
                if e.classification == S.INFERRED and e.confidence < mc and inf:
                    continue
                base = TYPE_COST.get(e.type, 1.5)
                w = base if e.classification in S.VERIFIED_CLASSES else base + 1.0 + (1.0 - e.confidence) * 2
                if e.classification == S.UNRESOLVED:
                    w = 6.0
                if _unit(g, nxt) in hub_set and nxt not in tset:
                    w += HUB_PENALTY
                tick += 1
                heapq.heappush(pq, (d + w, hops + 1, tick, nxt, path + ((cur, nxt, e, kind),)))
        if best:
            strength = S.STATIC_EXACT
            hops_out = []
            for a, b, e, kind in best[1]:
                strength = _weak(strength, e.classification)
                hops_out.append({"from": g.nodes[a].qualified_name or a, "to": g.nodes[b].qualified_name or b,
                                 "type": e.type if kind == "fwd" else ("OVERRIDES(dispatch)" if kind == "dispatch" else f"{e.type}(via flow)"),
                                 "class": e.classification, "confidence": e.confidence, "file": e.file,
                                 "line": e.start_line, "snippet": e.snippet, "note": e.note,
                                 "via_hub": _unit(g, b) in hub_set and b not in tset})
            out["paths"].append({"mode": label, "strength": strength, "hops": hops_out,
                                 "structural_only_hops": sum(1 for h in hops_out if h["type"].split("(")[0] in ("REFERENCES", "HAS_DEPENDENCY")),
                                 "via_hubs": sorted({h["to"] for h in hops_out if h["via_hub"]})})
            if not inf:
                break        # a fully verified path is the best answer; skip the weaker search
    if not out["paths"]:
        out["note"] = ("No path found over resolved edges. This does NOT prove independence: dynamic dispatch, "
                       "reflection, string-based tool dispatch, DI registries and unknown-receiver calls are not followed. "
                       "Re-run with --include-unresolved to see candidate bridges.")
    return out


def format_trace(r: dict) -> str:
    if "error" in r:
        return "error: " + r["error"]
    L = [f"trace {r['source']} -> {r['destination']}"]
    if not r["paths"]:
        L.append(r["note"])
        return "\n".join(L)
    for p in r["paths"]:
        L.append(f"\nPath [{p['mode']}] — overall strength: {p['strength']}, {len(p['hops'])} hop(s)")
        for i, h in enumerate(p["hops"], 1):
            L.append(f" {i}. {h['from']}\n      --{h['type']}[{h['class']} {h['confidence']}]--> {h['to']}")
            L.append(f"      at {h['file']}:{h['line']}   {h['snippet'][:110]}" + ("   [passes through a hub]" if h["via_hub"] else ""))
    if p["via_hubs"]:
        L.append("\nNOTE: the path goes through hub type(s) " + ", ".join(p["via_hubs"]) + " that many components depend on; "
                 "such a path shows reachability, not a designed flow.")
    if p["structural_only_hops"]:
        L.append(f"NOTE: {p['structural_only_hops']} hop(s) are structural (type reference / constructor dependency), not calls.")
    if p["strength"] not in S.VERIFIED_CLASSES:
        L.append("\nWARNING: the path contains INFERRED/UNRESOLVED hops; do not treat it as confirmed.")
    return "\n".join(L)
