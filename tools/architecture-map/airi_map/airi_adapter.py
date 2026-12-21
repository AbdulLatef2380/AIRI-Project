"""AIRI-specific analysis adapter.

Everything here is an INVESTIGATION of the current repository, never an assumed structure:
each target is looked up in the graph and reported as FOUND / NOT FOUND (with the places
where the name is merely mentioned). The core engine does not import this module; the engine
calls `rules()` (vendored paths, layer assumptions) and `apply()` (extra edges + findings)."""
from __future__ import annotations

import re
from collections import Counter, defaultdict
from pathlib import Path

from . import schema as S

TYPE_KINDS = ("class", "interface", "object", "enum", "annotation")

# (label, [simple names to look up])
TARGETS = [
    ("Application startup", ["AIRIApplication"]),
    ("UnifiedCognitiveLoop", ["UnifiedCognitiveLoop"]),
    ("ServiceLocator", ["ServiceLocator"]),
    ("IntentRouter", ["IntentRouter"]),
    ("ChatViewModel", ["ChatViewModel"]),
    ("ChatScreen", ["ChatScreen"]),
    ("AgentLoop", ["AgentLoop"]),
    ("ToolDispatcher", ["ToolDispatcher"]),
    ("AccessibilityCommandBridge", ["AccessibilityCommandBridge"]),
    ("Device automation", ["AccessibilityExecutionEngine", "AiriAccessibilityService", "DeviceActionRuntime"]),
    ("LlamaManager", ["LlamaManager"]),
    ("LlamaNative (Kotlin JNI facade)", ["LlamaNative"]),
    ("LlamaBridge.cpp", ["file:LlamaBridge.cpp"]),
    ("CloudBackend", ["CloudBackend"]),
    ("SecureApiKeyStore", ["SecureApiKeyStore"]),
    ("Task lifecycle / durability", ["DurableTaskManager", "TaskOrchestrator", "ProductionAgentOrchestrator"]),
    ("Execution tracing / history", ["ExecutionHistoryStore", "AgentObservabilityHub", "AgentEventStream"]),
    ("Model/provider discovery", ["ModelRegistry", "ModelCenterRepository", "OpenRouterModelRegistry", "RemoteModelRegistry"]),
    ("Connectors / runtime capabilities", ["ConnectorRegistry", "ConnectorBootstrap", "AgentRouter", "ConnectorToolBridge"]),
]
GENERIC_TOKENS = {"Manager", "Service", "Handler", "Impl", "Helper", "Utils", "Util", "Base", "Default", "Abstract"}


def detect(root: Path) -> bool:
    try:
        return 'rootProject.name = "AIRI"' in (root / "settings.gradle.kts").read_text(encoding="utf-8")
    except OSError:
        return False


def rules(root: Path) -> dict:
    # vendored llama.cpp tree is third-party code: indexed, not symbol-parsed.
    # `layers` is an explicit ASSUMPTION used only to flag candidate violations (lower -> upper);
    # package names are the only evidence for it.
    return {"vendored_prefixes": ("app/src/main/cpp/llama/",), "subsystem_depth": 1,
            "layers": ["domain", "data", "core", "agent", "ui"]}


def _camel(name: str) -> list[str]:
    return re.findall(r"[A-Z][a-z0-9]+|[A-Z]+(?![a-z])", name)


class _Ix:
    def __init__(self, b, g, ex, files):
        self.b, self.g, self.ex, self.files = b, g, ex, files
        self._fn_index: dict[str, list] = {}

    def types_named(self, name):
        return [n for n in self.g.by_name(name) if n.kind in TYPE_KINDS and n.name != "Companion" and n.start_line]

    def fn_at(self, file, line):
        if file not in self._fn_index:
            self._fn_index[file] = sorted(
                [n for n in self.g.nodes.values() if n.file == file and n.kind in ("function", "property", "flow")],
                key=lambda n: (n.end_line - n.start_line))
        for n in self._fn_index[file]:
            if n.start_line <= line <= n.end_line:
                return n
        return None

    def is_test(self, file):
        f = self.files.get(file)
        return bool(f and f.is_test)

    def members(self, tid, kinds=("function", "property", "flow")):
        return [e.dst for e in self.g.out_edges(tid)
                if e.type == "CONTAINS" and e.dst in self.g.nodes and self.g.nodes[e.dst].kind in kinds]

    def unit_of(self, nid):
        n = self.g.nodes[nid]
        if n.kind in TYPE_KINDS + ("function", "property", "flow"):
            cur = nid
            while True:
                par = [e.src for e in self.g.in_edges(cur)
                       if e.type == "CONTAINS" and e.src in self.g.nodes and self.g.nodes[e.src].kind in TYPE_KINDS]
                if not par:
                    return cur
                cur = par[0]
        return nid


def apply(b, g, ex, files) -> dict:
    ix = _Ix(b, g, ex, files)
    out: dict = {"targets": [], "startup": None, "flows": [], "tools": None, "dynamic": "", "native_summary": "",
                 "service_locator": None, "trace_requests": [], "profiles": []}
    for step in (_targets, _service_locator, _startup, _tools, _events, _persistence, _navigation, _native, _trace_requests):
        try:
            step(ix, out)
        except Exception as e:      # an adapter bug must be visible, not silent
            out.setdefault("errors", []).append(f"{step.__name__}: {type(e).__name__}: {e}")
            g.notes.append({"level": "error", "where": "airi_adapter." + step.__name__, "msg": f"{type(e).__name__}: {e}"})
    return out


# ------------------------------------------------------------------ targets
def _mentions(ix, token: str) -> list[tuple[str, int, str]]:
    hits = []
    for p in sorted(ix.files):
        f = ix.files[p]
        if f.language not in ("kotlin", "markdown", "cpp", "cmake", "kotlin-script", "xml") or f.size > 3_000_000:
            continue
        try:
            t = (ix.b.root / p).read_text(encoding="utf-8", errors="replace")
        except OSError:
            continue
        if token in t:
            for i, line in enumerate(t.split("\n"), 1):
                if token in line:
                    hits.append((p, i, line.strip()[:110]))
                    break
    return hits


def _profile(ix, tid) -> dict:
    g = ix.g
    n = g.nodes[tid]
    outs, ins = Counter(), Counter()
    ev_out, ev_in = {}, {}
    mem = set(ix.members(tid)) | {tid}
    for m in list(mem):
        for e in g.out_edges(m):
            if e.type in ("CALLS", "CONSTRUCTS", "REFERENCES", "HAS_DEPENDENCY", "JNI_BINDS", "NATIVE_CALLBACK") \
                    and e.dst in g.nodes and e.classification in S.VERIFIED_CLASSES:
                u = ix.unit_of(e.dst)
                if u != tid:
                    outs[u] += 1
                    ev_out.setdefault(u, f"{e.file}:{e.start_line}")
        for e in g.in_edges(m):
            if e.type in ("CALLS", "CONSTRUCTS", "REFERENCES", "HAS_DEPENDENCY", "EXTENDS", "IMPLEMENTS") \
                    and e.src in g.nodes and e.classification in S.VERIFIED_CLASSES:
                u = ix.unit_of(e.src)
                if u != tid:
                    ins[u] += 1
                    ev_in.setdefault(u, f"{e.file}:{e.start_line}")
    tests = [e.src for e in g.in_edges(tid) if e.type == "TESTS"]
    return {"id": tid, "name": n.qualified_name, "kind": n.kind, "file": n.file, "line": n.start_line, "module": n.module,
            "loc": n.attrs.get("loc", n.end_line - n.start_line + 1), "fan_out": len(outs), "fan_in": len(ins),
            "top_out": [(g.nodes[u].qualified_name.rsplit(".", 1)[-1], c, ev_out[u]) for u, c in outs.most_common(8)],
            "top_in": [(g.nodes[u].qualified_name.rsplit(".", 1)[-1], c, ev_in[u]) for u, c in ins.most_common(8)],
            "tests": len(tests)}


def _targets(ix, out):
    g = ix.g
    all_types = [n for n in g.nodes.values() if n.kind in TYPE_KINDS and n.start_line]
    rows, profiles = [], []
    for label, names in TARGETS:
        for nm in names:
            if nm.startswith("file:"):
                base = nm[5:]
                hits = [n for n in g.nodes.values() if n.kind == "file" and n.name == base]
                if hits:
                    h = hits[0]
                    nat = [x for x in g.nodes.values() if x.kind == "native_function" and x.file == h.qualified_name]
                    rows.append({"name": base, "label": label, "status": "FOUND (file)", "declaration": h.qualified_name,
                                 "notes": f"{h.attrs.get('lines', 0)} lines; {len(nat)} functions parsed; "
                                          f"{sum(1 for x in nat if x.attrs.get('jni_export'))} JNI exports"})
                else:
                    rows.append({"name": base, "label": label, "status": "NOT FOUND", "declaration": "", "notes": ""})
                continue
            ts = ix.types_named(nm)
            fns = [n for n in g.by_name(nm) if n.kind == "function" and n.start_line]
            if ts:
                note = f"{len(ts)} declarations" if len(ts) > 1 else ""
                for t in ts:
                    p = _profile(ix, t.id)
                    profiles.append((label, p))
                    rows.append({"name": nm, "label": label, "status": f"FOUND ({t.kind})",
                                 "declaration": f"{t.file}:{t.start_line}",
                                 "notes": (note + "; " if note else "") +
                                          f"fan-out {p['fan_out']}, fan-in {p['fan_in']}, tests {p['tests']}"})
            elif fns:
                rows.append({"name": nm, "label": label, "status": "FOUND (function)",
                             "declaration": f"{fns[0].file}:{fns[0].start_line}",
                             "notes": "composable function" if fns[0].attrs.get("composable") else "top-level function"})
            else:
                ments = _mentions(ix, nm)
                toks = [t for t in _camel(nm) if t not in GENERIC_TOKENS]
                near = sorted({n.qualified_name for n in all_types
                               if n.name != nm and not ix.is_test(n.file) and set(_camel(n.name)) & set(toks)
                               and (set(_camel(n.name)) & {"Router", "Loop", "Cognitive", "Intent"})})[:8]
                note = (f"not declared as class/interface/object/function; mentioned in {len(ments)} file(s): "
                        + "; ".join(f"{p}:{i}" for p, i, _ in ments[:4])) if ments else \
                    "not declared and not mentioned in any analysed file"
                if near:
                    note += " | nearest declared names (name-token heuristic): " + ", ".join(x.rsplit(".", 1)[-1] for x in near)
                rows.append({"name": nm, "label": label, "status": "NOT FOUND AS DECLARATION", "declaration": "", "notes": note})
    out["targets"] = rows
    out["profiles"] = profiles


# ------------------------------------------------------------------ ServiceLocator
def _service_locator(ix, out):
    g, b = ix.g, ix.b
    sl = ix.types_named("ServiceLocator")
    if not sl:
        return
    t = sl[0]
    ctx = b.ctxs[t.file]
    members = ix.members(t.id, ("property", "flow"))
    rows, consumers_all, provided = [], set(), 0
    for mid in members:
        mn = g.nodes[mid]
        ptype = mn.attrs.get("ptype") or mn.attrs.get("ctor")
        tf, cls, how = b.resolve_type(ptype, ctx, "ServiceLocator") if ptype else (None, S.UNRESOLVED, "")
        if tf:
            provided += 1
            exact = cls == S.STATIC_EXACT
            b.edge("PROVIDES", t.id, b.type_node[tf], file=mn.file, line=mn.start_line, cls=cls if exact else S.INFERRED,
                   conf=1.0 if exact else 0.8, method="airi-adapter:service-locator",
                   note=f"ServiceLocator.{mn.name}: {ptype} ("
                        f"{'declared type' if mn.attrs.get('ptype') else 'constructed in initializer'})")
        cons, ev = set(), ""
        for e in g.in_edges(mid):
            if e.type in ("REFERENCES", "CALLS", "CONSUMES_EVENT", "PRODUCES_EVENT") and e.classification in S.VERIFIED_CLASSES \
                    and e.src in g.nodes:
                u = ix.unit_of(e.src)
                if u != t.id and not ix.is_test(g.nodes[e.src].file):
                    cons.add(u)
                    ev = ev or f"{e.file}:{e.start_line}"
        consumers_all |= cons
        rows.append({"name": mn.name, "type": (tf and tf.rsplit(".", 1)[-1]) or ptype or "?", "consumers": len(cons),
                     "evidence": ev or f"{mn.file}:{mn.start_line}"})
    rows.sort(key=lambda r: (-r["consumers"], r["name"]))
    out["service_locator"] = {"members": len(members), "provided_types_resolved": provided, "consumer_types": len(consumers_all),
                              "top": rows, "declared_at": f"{t.file}:{t.start_line}", "loc": t.attrs.get("loc"),
                              "unreferenced_members": [r["name"] for r in rows if r["consumers"] == 0]}


# ------------------------------------------------------------------ startup
def _startup(ix, out):
    g, b = ix.g, ix.b
    app, cands = None, []
    for e in g.sorted_edges():
        if e.type == "DECLARES_COMPONENT" and g.nodes[e.src].attrs.get("tag") == "application" and e.dst in g.nodes \
                and g.nodes[e.dst].kind in TYPE_KINDS:
            cands.append((g.nodes[e.src].attrs.get("source_set") != "main", e.file, g.nodes[e.dst]))
    if cands:
        app = sorted(cands, key=lambda c: (c[0], c[1]))[0][2]      # main source set first; debug/test manifests last
    if app is None:
        ts = ix.types_named("AIRIApplication")
        app = ts[0] if ts else None
    if app is None or app.kind not in TYPE_KINDS:
        return
    entries = [m for m in ix.members(app.id, ("function",)) if g.nodes[m].name in ("onCreate", "attachBaseContext", "onTerminate")]
    steps = []
    for ent in sorted(entries, key=lambda m: g.nodes[m].start_line):
        outs = sorted([e for e in g.out_edges(ent) if e.type in ("CALLS", "CONSTRUCTS", "REFERENCES") and e.dst in g.nodes],
                      key=lambda e: (e.start_line, e.dst))
        for e in outs:
            d = g.nodes[e.dst]
            u = ix.unit_of(e.dst)
            steps.append({"entry": g.nodes[ent].name, "line": e.start_line, "call": e.snippet[:80] if e.snippet else d.name,
                          "target": d.qualified_name, "class": e.classification})
            if e.classification in S.VERIFIED_CLASSES and u != app.id and g.nodes[u].kind in TYPE_KINDS \
                    and g.nodes[ent].name == "onCreate":
                b.edge("INITIALIZES", app.id, u, file=e.file, line=e.start_line, cls=e.classification, conf=e.confidence,
                       method="airi-adapter:startup", note=f"{g.nodes[ent].name}() uses {d.name}")
    out["startup"] = {"class": app.qualified_name, "entry": "onCreate", "declared_at": f"{app.file}:{app.start_line}",
                      "calls": [s for s in steps if s["entry"] == "onCreate"] + [s for s in steps if s["entry"] != "onCreate"]}


# ------------------------------------------------------------------ tools / registries / dispatch
def _tools(ix, out):
    g, b, ex = ix.g, ix.b, ix.ex
    secs = []
    reg_like = [n for n in g.nodes.values() if n.kind in TYPE_KINDS and n.start_line and not ix.is_test(n.file)
                and re.search(r"(Registry|Dispatcher|Router)$", n.name)]
    rows = []
    for n in sorted(reg_like, key=lambda n: n.qualified_name):
        mem = ix.members(n.id, ("function",))
        reg_fns = [m for m in mem if re.match(r"(register|add|install|put|bind|set)\w*", g.nodes[m].name)]
        callers = {ix.unit_of(e.src) for m in reg_fns for e in g.in_edges(m) if e.type == "CALLS" and e.src in g.nodes}
        built = {e.dst for m in mem for e in g.out_edges(m) if e.type == "CONSTRUCTS"}
        rows.append([n.qualified_name, n.kind, f"{n.file}:{n.start_line}", len(mem),
                     ", ".join(g.nodes[m].name for m in reg_fns[:4]) or "-", len(callers), len(built)])
    secs.append({"title": "Registry / dispatcher / router types",
                 "intro": "Types named *Registry, *Dispatcher or *Router (name-based). `registration callers` = distinct units calling a "
                          "register/add/install-style member (resolved edges only); `constructed` = distinct types instantiated inside the type's own functions.",
                 "headers": ["type", "kind", "declared at", "functions", "registration functions", "registration callers", "constructed types"],
                 "rows": rows, "limit": 80})
    dup = defaultdict(list)
    for n in reg_like:
        dup[n.name].append(n)
    dups = [[k, "; ".join(f"{v.kind} {v.qualified_name} ({v.file}:{v.start_line})" for v in vs)]
            for k, vs in sorted(dup.items()) if len(vs) > 1]
    if dups:
        secs.append({"title": "Registries with the same simple name (possible duplicated responsibility)",
                     "intro": "Different declarations, possibly unrelated; verify ownership before consolidating.",
                     "headers": ["name", "declarations"], "rows": dups})
    tool_if = [n for n in ix.types_named("Tool") if n.kind == "interface"]
    if tool_if:
        ti = tool_if[0]
        impls = sorted({e.src for e in g.in_edges(ti.id) if e.type in ("IMPLEMENTS", "EXTENDS")})
        constructed_by = defaultdict(list)
        for e in g.edges.values():
            if e.type == "CONSTRUCTS" and e.dst in impls:
                constructed_by[e.dst].append(e)
        impl_rows = []
        for i in impls:
            n = g.nodes[i]
            nm_prop = [m for m in ix.members(i, ("property",)) if g.nodes[m].name == "name"]
            literal = ""
            if nm_prop:
                pn = g.nodes[nm_prop[0]]
                idx = next((k for k, v in b.idx2id.get(pn.file, {}).items() if v == nm_prop[0]), None)
                for s in ex.get(pn.file, {}).get("strings", []):
                    if s["owner"] == idx and s["line"] == pn.start_line:
                        literal = s["v"]
                        break
            cb = sorted({g.nodes[e.src].qualified_name for e in constructed_by.get(i, []) if e.src in g.nodes})
            impl_rows.append([literal or "(non-literal)", n.qualified_name, f"{n.file}:{n.start_line}",
                              ", ".join(c.rsplit(".", 2)[-2] + "." + c.rsplit(".", 1)[-1] for c in cb[:3]) or "— none resolved"])
            if literal:
                tid = f"tool:{literal}"
                b.node(tid, "tool", literal, qualified_name=literal, file=n.file, start_line=n.start_line, end_line=n.start_line,
                       module=n.module, attrs={"implemented_by": n.qualified_name}, method="airi-adapter:tool-name-literal")
                b.edge("REGISTERS", tid, i, file=n.file, line=nm_prop and g.nodes[nm_prop[0]].start_line or n.start_line,
                       cls=S.STATIC_EXACT, method="airi-adapter:tool-name-literal",
                       note=f"`override val name = \"{literal}\"` in {n.name}")
        secs.append({"title": f"Tool implementations (implementers of `{ti.qualified_name}`): {len(impl_rows)}",
                     "intro": "Tool name = string literal of `override val name`. 'constructed by' lists where code builds the instance (verified CONSTRUCTS edges); "
                              "tools never constructed at a resolved site may be created by factories/reflection or be unused.",
                     "headers": ["tool name", "class", "declared at", "constructed by"], "rows": sorted(impl_rows), "limit": 150})
    disp = [n for n in ix.types_named("ToolDispatcher") if not ix.is_test(n.file)]
    dyn_lines = []
    if disp:
        d = disp[0]
        path = d.file
        lines = (b.root / path).read_text(encoding="utf-8", errors="replace").split("\n")
        label_re = re.compile(r'^\s*((?:"[\w.*:-]+"\s*,\s*)*"[\w.*:-]+")\s*->')
        branches = []
        for i, ln in enumerate(lines, 1):
            if d.start_line <= i <= d.end_line:
                m = label_re.match(ln)
                if m and "when" in "\n".join(lines[max(0, i - 40):i]):
                    branches.append((i, re.findall(r'"([^"]+)"', m.group(1))))
        branch_rows = []
        for k, (ln, labels) in enumerate(branches):
            nxt = branches[k + 1][0] if k + 1 < len(branches) else ln + 40
            fn = ix.fn_at(path, ln)
            if fn is None:
                continue
            nxt = min(nxt, fn.end_line + 1)
            targets = [e for e in sorted(g.out_edges(fn.id), key=lambda e: e.start_line)
                       if ln <= e.start_line < nxt and e.type in ("CALLS", "CONSTRUCTS") and e.dst in g.nodes]
            for lab in labels:
                tid = f"tool:{lab}"
                b.node(tid, "tool", lab, qualified_name=lab, file=path, start_line=ln, end_line=ln, module=d.module,
                       attrs={"dispatch": fn.qualified_name}, method="airi-adapter:when-label")
                b.edge("DISPATCHES", fn.id, tid, file=path, line=ln, cls=S.INFERRED, conf=0.8, method="airi-adapter:when-label",
                       note=f"string `when` branch label \"{lab}\" in {fn.name}; subject not type-checked")
                for e in targets[:6]:
                    b.edge("DISPATCHES", tid, e.dst, file=path, line=e.start_line, cls=S.INFERRED, conf=0.75,
                           method="airi-adapter:when-branch", note=f"call inside branch \"{lab}\" ({e.classification} {e.type})")
            names = sorted({(g.nodes[e.dst].qualified_name.rsplit(".", 2)[-2] + "." + g.nodes[e.dst].name)
                            if g.nodes[e.dst].kind == "function" else g.nodes[e.dst].name for e in targets})
            branch_rows.append([", ".join(labels), fn.name, f"{path}:{ln}", ", ".join(names)[:110] or "(inline logic)"])
        secs.append({"title": f"String-based dispatch inside `{d.name}` ({len(branch_rows)} `when` branches)",
                     "intro": "Branch labels are string literals; label → callee is INFERRED (calls located inside the branch's line range). "
                              "Tool names may also arrive from registries/skills/connectors at runtime.",
                     "headers": ["label(s)", "in function", "at", "callees in branch"], "rows": branch_rows, "limit": 120})
        for i, ln in enumerate(lines, 1):
            if d.start_line <= i <= d.end_line and re.search(r'startsWith\("(\w+_)"\)|removePrefix\("(\w+_)"\)', ln):
                dyn_lines.append(f"- `{path}:{i}` prefix-based dispatch: `{ln.strip()[:100]}` — handler chosen at runtime by name prefix (UNRESOLVED statically).")
    out["tools"] = {"intro": "Registries, tool implementations and string-based dispatch discovered in the current sources. "
                    "Reflection/registry/string dispatch is recorded as INFERRED or UNRESOLVED, never as a confirmed call.",
                    "sections": secs}
    out["dynamic"] = ("\n".join(dyn_lines) + "\n") if dyn_lines else ""


# ------------------------------------------------------------------ events
def _events(ix, out):
    g = ix.g
    rows, extra = [], []
    for tname in ("EventBus", "AgentEventBus"):
        for t in ix.types_named(tname):
            fns = [m for m in ix.members(t.id, ("function",)) if re.match(r"(emit|post|publish|dispatch|send)", g.nodes[m].name)]
            flows = ix.members(t.id, ("flow",))
            prod_sites, ev_types = [], Counter()
            for f in fns:
                for e in g.in_edges(f):
                    if e.type != "CALLS" or e.src not in g.nodes:
                        continue
                    prod_sites.append(e)
                    for c in g.out_edges(e.src):
                        if c.type == "CONSTRUCTS" and abs(c.start_line - e.start_line) <= 2 and c.dst in g.nodes:
                            ev_types[g.nodes[c.dst].qualified_name] += 1
            cons = [e for fl in flows for e in g.in_edges(fl) if e.type == "CONSUMES_EVENT"]
            rows.append([t.qualified_name, f"{t.file}:{t.start_line}", ", ".join(g.nodes[f].name for f in fns), len(prod_sites),
                         len({ix.unit_of(e.src) for e in prod_sites}), len(cons), len(ev_types)])
            if ev_types:
                extra.append({"title": f"Events emitted through `{t.name}`",
                              "intro": "Event type = type constructed within 2 lines of a resolved emit call; events built elsewhere and passed as variables are not listed.",
                              "headers": ["event type", "emit sites"], "rows": [[k, v] for k, v in ev_types.most_common(40)]})
    if rows:
        out["flows"].append({"title": "Event buses",
                             "intro": "Singleton buses found by name; producers = resolved calls to emit-style functions, consumers = CONSUMES_EVENT edges on the bus flow.",
                             "headers": ["bus", "declared at", "emit functions", "emit sites", "producer units", "consumer sites", "event types seen"],
                             "rows": rows})
        out["flows"] += extra


# ------------------------------------------------------------------ persistence (Room)
def _persistence(ix, out):
    g, b = ix.g, ix.b
    dbs = [n for n in g.nodes.values() if n.kind in TYPE_KINDS and "Database" in n.attrs.get("annotations", []) and not ix.is_test(n.file)]
    rows = []
    for db in sorted(dbs, key=lambda n: n.qualified_name):
        d = b.decl_of.get(db.id, {})
        args = next((a["args"] for a in d.get("annotations", []) if a["name"] == "Database"), "")
        seg = args.split("entities", 1)[-1].split("]")[0] if "entities" in args else ""
        ents = re.findall(r"([A-Z]\w*)::class", seg)
        ctx = b.ctxs[db.file]
        enc = db.qualified_name[len(ctx.pkg) + 1:] if ctx.pkg else db.qualified_name
        resolved = []
        for en in ents:
            tf, cls, how = b.resolve_type(en, ctx, enc)
            if tf:
                resolved.append(tf.rsplit(".", 1)[-1])
                b.edge("HAS_DEPENDENCY", db.id, b.type_node[tf], file=db.file, line=d.get("start_line", db.start_line), cls=cls,
                       method="airi-adapter:room", note=f"@Database(entities) lists {en}")
        daos = []
        for m in ix.members(db.id, ("function",)):
            r = g.nodes[m].attrs.get("ret")
            if r:
                tf, cls, how = b.resolve_type(r, ctx, enc)
                if tf and "Dao" in g.nodes[b.type_node[tf]].attrs.get("annotations", []):
                    daos.append(tf)
        users = set()
        for dao in daos:
            for e in g.in_edges(b.type_node[dao]):
                if e.type in ("HAS_DEPENDENCY", "REFERENCES", "CONSTRUCTS") and e.classification in S.VERIFIED_CLASSES and e.src in g.nodes:
                    u = ix.unit_of(e.src)
                    if u not in (db.id, b.type_node[dao]) and not ix.is_test(g.nodes[u].file):
                        users.add(g.nodes[u].name)
        rows.append([db.qualified_name, f"{db.file}:{db.start_line}", len(ents), ", ".join(resolved[:6]) + ("…" if len(resolved) > 6 else ""),
                     ", ".join(x.rsplit(".", 1)[-1] for x in daos), ", ".join(sorted(users)[:6])])
    all_dao = [n for n in g.nodes.values() if n.kind in TYPE_KINDS and "Dao" in n.attrs.get("annotations", []) and not ix.is_test(n.file)]
    all_ent = [n for n in g.nodes.values() if n.kind in TYPE_KINDS and "Entity" in n.attrs.get("annotations", []) and not ix.is_test(n.file)]
    repos = [n for n in g.nodes.values() if n.kind in TYPE_KINDS and n.name.endswith("Repository") and not ix.is_test(n.file)]
    out["flows"].append({"title": "Persistence (Room)",
                         "intro": f"{len(dbs)} @Database classes, {len(all_dao)} @Dao interfaces, {len(all_ent)} @Entity classes, {len(repos)} *Repository types (name-based). "
                                  "Entities come from the @Database annotation text; DAOs from database functions returning @Dao types.",
                         "headers": ["database", "declared at", "entities", "entity types", "DAOs", "units using the DAOs (verified)"], "rows": rows})
    rrows = []
    for r in sorted(repos, key=lambda n: n.qualified_name):
        deps = [g.nodes[e.dst].name for e in g.out_edges(r.id) if e.type == "HAS_DEPENDENCY" and e.dst in g.nodes
                and {"Dao", "Database"} & set(g.nodes[e.dst].attrs.get("annotations", []))]
        if deps:
            rrows.append([r.qualified_name, f"{r.file}:{r.start_line}", ", ".join(deps)])
    if rrows:
        out["flows"].append({"title": "Repositories constructed with DAO/Database dependencies",
                             "intro": "Constructor-parameter dependencies only (HAS_DEPENDENCY, verified).",
                             "headers": ["repository", "declared at", "depends on"], "rows": rrows})


# ------------------------------------------------------------------ navigation
def _navigation(ix, out):
    g, b = ix.g, ix.b
    host_files = [p for p, x in ix.ex.items() if x.get("language") == "kotlin" and any(c["name"] == "NavHost" for c in x["calls"])]
    rows = []
    for p in sorted(host_files):
        lines = (b.root / p).read_text(encoding="utf-8", errors="replace").split("\n")
        comp = []
        for i, l in enumerate(lines):
            if re.search(r"\bcomposable\(", l):
                m = re.search(r"composable\(\s*(?:route\s*=\s*)?([^,)\n]+)", l)
                if m:
                    comp.append((i + 1, m.group(1).strip()))
        for k, (ln, route) in enumerate(comp):
            nxt = comp[k + 1][0] if k + 1 < len(comp) else ln + 30
            fn = ix.fn_at(p, ln)
            if not fn:
                continue
            nxt = min(nxt, fn.end_line + 1)
            lit = route.strip('"')
            rid = f"route:{lit}"
            b.node(rid, "route", lit, qualified_name=lit, file=p, start_line=ln, end_line=ln, module=fn.module,
                   attrs={"expression": route, "literal": route.startswith('"')}, method="airi-adapter:compose-navigation")
            b.edge("REGISTERS", fn.id, rid, file=p, line=ln, cls=S.STATIC_EXACT, method="airi-adapter:compose-navigation",
                   note="composable(route) registration in NavHost builder")
            screens = []
            for e in sorted(g.out_edges(fn.id), key=lambda e: e.start_line):
                if ln <= e.start_line < nxt and e.type in ("CALLS", "CONSTRUCTS") and e.dst in g.nodes:
                    d = g.nodes[e.dst]
                    if (d.kind == "function" and d.attrs.get("composable")) or d.kind in TYPE_KINDS:
                        screens.append(d.name)
                        b.edge("NAVIGATES_TO", rid, e.dst, file=p, line=e.start_line, cls=e.classification, conf=e.confidence,
                               method="airi-adapter:compose-navigation", note=f"destination content of route {route}")
            rows.append([route, f"{p}:{ln}", ", ".join(dict.fromkeys(screens)) or "(no resolved composable call)"])
    if rows:
        out["flows"].append({"title": "Compose navigation routes",
                             "intro": "Routes registered with `composable(...)` inside a NavHost builder; destination = resolved composable/type call inside the lambda. "
                                      "Non-literal routes are shown as expressions.",
                             "headers": ["route", "registered at", "destination composables"], "rows": rows, "limit": 100})


# ------------------------------------------------------------------ native chain
def _native(ix, out):
    g = ix.g
    ln = ix.types_named("LlamaNative")
    bound = [e for e in g.edges.values() if e.type == "JNI_BINDS"]
    ok = [e for e in bound if e.classification != S.UNRESOLVED]
    cb = [e for e in g.edges.values() if e.type == "NATIVE_CALLBACK"]
    loads = [e for e in g.edges.values() if e.type == "LOADS_LIBRARY"]
    s = ""
    if ln:
        callers = sorted({g.nodes[ix.unit_of(e.src)].name for m in ix.members(ln[0].id) for e in g.in_edges(m)
                          if e.type in ("CALLS", "REFERENCES") and e.classification in S.VERIFIED_CLASSES
                          and e.src in g.nodes and ix.unit_of(e.src) != ln[0].id})
        s += f"- Kotlin callers of `{ln[0].name}` (verified edges): {', '.join(callers) or 'none resolved'}.\n"
    s += f"- {len(ok)}/{len(bound)} Kotlin `external fun` declarations are bound to `Java_*` exports by exact JNI name.\n"
    s += (f"- Native→Kotlin callbacks: {len(cb)} JNI reflection lookups; "
          f"{sum(1 for e in cb if e.classification == S.UNRESOLVED)} could not be tied to a Kotlin symbol "
          "(callback objects are Kotlin lambdas supplied at runtime).\n")
    s += "- Library load sites: " + (", ".join(f"{g.nodes[e.src].qualified_name} → {e.dst.split(':', 1)[-1]} ({e.classification})"
                                               for e in loads) or "none") + ".\n"
    out["native_summary"] = s


def _trace_requests(ix, out):
    def exists(n):
        return bool(ix.types_named(n))
    pairs = [("ChatViewModel", "AgentLoop"), ("ChatViewModel", "ToolDispatcher"), ("AgentLoop", "ToolDispatcher"),
             ("ToolDispatcher", "AccessibilityCommandBridge"), ("ChatViewModel", "LlamaManager"), ("LlamaManager", "LlamaNative"),
             ("ChatViewModel", "CloudBackend"), ("CloudBackend", "SecureApiKeyStore"), ("AIRIApplication", "ServiceLocator"),
             ("AgentLoop", "LlamaManager"), ("AgentLoop", "CloudBackend")]
    out["trace_requests"] = [(a, b) for a, b in pairs if exists(a) and exists(b)]
