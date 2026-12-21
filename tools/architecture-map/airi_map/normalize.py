"""Relationship normalisation: per-file extraction records -> unified graph.

Evidence policy (documented in ANALYSIS_LIMITATIONS.md):
  STATIC_EXACT   declarations, containment, explicit-import resolution, supertypes resolved by
                 import/same-package, constructor calls and `Object.member()` calls whose
                 qualifier resolves exactly AND whose member exists exactly once.
  INFERRED       declared-type receiver calls (`x.foo()` where x's declared type is known),
                 unqualified calls with several overloads, wildcard resolution with external
                 wildcards in scope, unique-name heuristics.
  UNRESOLVED     receiver unknown, dynamic dispatch, reflection, string dispatch, JNI lookups with
                 non-literal arguments."""
from __future__ import annotations

import re
from collections import defaultdict
from pathlib import Path

from . import schema as S
from . import TOOL_NAME, TOOL_VERSION
from .graph import Graph
from . import kotlin_extract as KX

TYPE_KINDS = ("class", "interface", "object", "enum", "annotation", "typealias")
FLOW_PRODUCE = {"emit", "tryEmit", "send", "trySend", "post", "value=", "update", "updateAndGet", "getAndUpdate",
                "setValue", "postValue", "offer"}
FLOW_CONSUME = {"collect", "collectLatest", "collectAsState", "collectAsStateWithLifecycle", "observe",
                "observeAsState", "onEach", "receive", "first", "subscribe", "asFlow"}
FLOW_EXPOSE = {"asStateFlow", "asSharedFlow", "receiveAsFlow", "asLiveData", "stateIn", "shareIn"}
COMMON_NAMES = {
    "get", "set", "map", "filter", "forEach", "copy", "toString", "equals", "hashCode", "launch", "collect",
    "let", "also", "apply", "run", "with", "use", "invoke", "close", "start", "stop", "create", "build",
    "update", "init", "load", "save", "delete", "clear", "add", "remove", "emit", "send", "post", "execute",
    "handle", "process", "reset", "value", "name", "size", "first", "last", "find", "contains", "put", "of",
}


class Ctx:
    """Per-file resolution context."""
    __slots__ = ("file", "pkg", "explicit", "wild", "ext_wild", "is_test", "module")

    def __init__(self, file, pkg, is_test, module):
        self.file, self.pkg, self.is_test, self.module = file, pkg, is_test, module
        self.explicit: dict[str, str] = {}
        self.wild: list[str] = []
        self.ext_wild = False


class Builder:
    def __init__(self, root: Path, files, ex: dict, builds: dict, options: dict | None = None):
        self.root = root
        self.files = {f.path: f for f in files}
        self.ex = ex
        self.builds = builds
        self.opt = options or {}
        self.g = Graph()
        self.tv = TOOL_VERSION
        # symbol tables
        self.type_node: dict[str, str] = {}              # fqn -> node id
        self.type_kind: dict[str, str] = {}
        self.type_file: dict[str, str] = {}
        self.pkg_types: dict[str, dict[str, str]] = defaultdict(dict)
        self.packages: set[str] = set()
        self.members: dict[str, dict] = defaultdict(lambda: {"fn": defaultdict(list), "prop": defaultdict(list),
                                                              "types": {}})
        self.companion: dict[str, str] = {}
        self.top_fn: dict[str, dict[str, list]] = defaultdict(lambda: defaultdict(list))
        self.top_prop: dict[str, dict[str, list]] = defaultdict(lambda: defaultdict(list))
        self.ext_fn: dict[str, list] = defaultdict(list)
        self.supers: dict[str, list[str]] = defaultdict(list)
        self.subs: dict[str, list[str]] = defaultdict(list)
        self.ctxs: dict[str, Ctx] = {}
        self.idx2id: dict[str, dict[int, str]] = {}
        self.decl_of: dict[str, dict] = {}               # node id -> decl record
        self.fn_name_count: dict[str, list] = defaultdict(list)
        self.unknown_recv: dict[str, int] = defaultdict(int)

    # ------------------------------------------------------------------ nodes
    def node(self, id_, kind, name, **kw):
        n = S.Node(id=id_, kind=kind, name=name, tool=TOOL_NAME, tool_version=self.tv, **kw)
        return self.g.add_node(n)

    def edge(self, type_, src, dst, **kw):
        kw.setdefault("tool_version", self.tv)
        return self.g.add_edge(type_, src, dst, **kw)

    def ext_node(self, fqn: str) -> str:
        nid = f"external:{fqn}"
        self.node(nid, "external", fqn.rsplit(".", 1)[-1], qualified_name=fqn, method="import-name",
                  classification=S.STATIC_EXACT)
        return nid

    # ------------------------------------------------------------------ build
    def build(self) -> Graph:
        self._structure_nodes()
        self._kotlin_symbols()
        self._kotlin_resolution_tables()
        self._kotlin_edges()
        from . import native_link
        native_link.link_all(self)
        self._test_edges()
        self._finish()
        return self.g

    # ---- A: modules / files / packages
    def _structure_nodes(self):
        mods = {}
        for f in self.files.values():
            mods.setdefault(f.module, 0)
            mods[f.module] += 1
        gradle_files = self.builds.get("gradle", {}).get("files", {})
        for m in sorted(mods):
            attrs = {}
            for rel, r in gradle_files.items():
                if r["module"] == m:
                    attrs.update(r.get("attrs", {}))
                    attrs["build_file"] = rel
            self.node(f"module:{m}", "module", m, qualified_name=m, attrs=attrs, method="settings.gradle",
                      classification=S.BUILD_DECLARED)
        for p in sorted(self.files):
            f = self.files[p]
            lc = self.ex.get(p, {}).get("line_count", 0)
            self.node(f"file:{p}", "file", p.rsplit("/", 1)[-1], qualified_name=p, file=p, module=f.module,
                      language=f.language,
                      attrs={"analyzed": f.analyzed, "is_test": f.is_test, "vendored": f.vendored,
                             "source_set": f.source_set, "size": f.size, "sha256": f.sha256 or "",
                             "lines": lc}, method="discovery")
            self.edge("CONTAINS", f"module:{f.module}", f"file:{p}", file=p, cls=S.STATIC_EXACT,
                      method="discovery", note="filesystem path assigned to detected module by directory prefix")

    # ---- B: kotlin symbols
    def _kotlin_symbols(self):
        used_ids: dict[str, int] = {}

        def uniq(nid: str) -> str:
            if nid not in used_ids:
                used_ids[nid] = 1
                return nid
            used_ids[nid] += 1
            return f"{nid}#{used_ids[nid]}"

        for path in sorted(p for p, x in self.ex.items() if x.get("language") == "kotlin"):
            x = self.ex[path]
            f = self.files[path]
            pkg = x["package"]
            ctx = Ctx(path, pkg, f.is_test, f.module)
            self.ctxs[path] = ctx
            if pkg:
                self.packages.add(pkg)
            idx2id: dict[int, str] = {}
            self.idx2id[path] = idx2id
            for d in sorted(x["decls"], key=lambda d: (d["start_line"], d["idx"])):
                nest = d.get("nest", [])
                kind = d["kind"]
                cont = ".".join(([pkg] if pkg else []) + nest)
                anns = [a["name"] for a in d.get("annotations", [])]
                mods = d.get("mods", [])
                attrs = {"modifiers": mods, "annotations": anns, "loc": d.get("loc", 0)}
                if kind in TYPE_KINDS:
                    fqn = ".".join(([pkg] if pkg else []) + nest + [d["name"]])
                    nid = uniq(f"{kind}:{fqn}")
                    attrs.update({"supertypes": [s["name"] for s in d.get("supertypes", [])],
                                  "ctor_params": [(p["name"], p["type"]) for p in d.get("params", [])],
                                  "jni_class": ".".join(([pkg] if pkg else [])[:1] + ["$".join(nest + [d["name"]])])
                                  if pkg else "$".join(nest + [d["name"]]),
                                  "companion": "companion" in mods})
                    self.node(nid, kind, d["name"], qualified_name=fqn, file=path, start_line=d["start_line"],
                              end_line=d["end_line"], module=f.module, language="kotlin", attrs=attrs,
                              method=KX.METHOD, classification=S.STATIC_EXACT)
                    if nid.split(":", 1)[1] == fqn:       # first definition wins the symbol table
                        self.type_node[fqn] = nid
                        self.type_kind[fqn] = kind
                        self.type_file[fqn] = path
                        if not nest:
                            self.pkg_types[pkg][d["name"]] = fqn
                        else:
                            parent_fqn = ".".join(([pkg] if pkg else []) + nest)
                            self.members[parent_fqn]["types"][d["name"]] = fqn
                            if "companion" in mods:
                                self.companion[parent_fqn] = fqn
                    idx2id[d["idx"]] = nid
                    self.decl_of[nid] = d
                elif kind == "function":
                    attrs.update({"params": [(p["name"], p["type"]) for p in d.get("params", [])], "ret": d.get("ret", ""),
                                  "recv": d.get("recv", ""), "complexity": d.get("complexity"),
                                  "max_depth": d.get("max_depth"), "tokens": d.get("tokens", 0),
                                  "fp_whole": d.get("fp_whole", 0), "has_body": d.get("has_body", True),
                                  "composable": "Composable" in anns, "external": "external" in mods,
                                  "override": "override" in mods, "abstract": "abstract" in mods or not d.get("has_body", True),
                                  "suspend": "suspend" in mods, "private": "private" in mods,
                                  "test": "Test" in anns})
                    nid = uniq(f"function:{cont}.{d['name']}/{len(d.get('params', []))}")
                    self.node(nid, "function", d["name"], qualified_name=f"{cont}.{d['name']}", file=path,
                              start_line=d["start_line"], end_line=d["end_line"], module=f.module,
                              language="kotlin", attrs=attrs, method=KX.METHOD)
                    idx2id[d["idx"]] = nid
                    self.decl_of[nid] = d
                    cont_fqn = ".".join(([pkg] if pkg else []) + nest)
                    if nest:
                        self.members[cont_fqn]["fn"][d["name"]].append(nid)
                    elif d.get("recv"):
                        self.ext_fn[d["name"]].append((nid, d["recv"].rsplit(".", 1)[-1], pkg, path))
                        self.top_fn[pkg][d["name"]].append(nid)
                    else:
                        self.top_fn[pkg][d["name"]].append(nid)
                    if d.get("has_body") or True:
                        self.fn_name_count[d["name"]].append(nid)
                elif kind == "property":
                    flow = d.get("flow", "")
                    attrs.update({"ptype": d.get("ptype", ""), "ctor": d.get("ctor", ""), "var": d.get("var", False),
                                  "flow": flow, "private": "private" in mods})
                    nid = uniq(f"{'flow' if flow else 'property'}:{cont}.{d['name']}")
                    self.node(nid, "flow" if flow else "property", d["name"], qualified_name=f"{cont}.{d['name']}",
                              file=path, start_line=d["start_line"], end_line=d["end_line"], module=f.module,
                              language="kotlin", attrs=attrs, method=KX.METHOD)
                    idx2id[d["idx"]] = nid
                    self.decl_of[nid] = d
                    if nest:
                        self.members[cont]["prop"][d["name"]].append(nid)
                    else:
                        self.top_prop[pkg][d["name"]].append(nid)
            # constructor `val` params are properties of the class
            for d in x["decls"]:
                if d["kind"] in TYPE_KINDS and d["idx"] in idx2id:
                    fqn = self.g.nodes[idx2id[d["idx"]]].qualified_name
                    for p in d.get("params", []):
                        if p["prop"]:
                            pid = f"property:{fqn}.{p['name']}"
                            self.node(pid, "property", p["name"], qualified_name=f"{fqn}.{p['name']}", file=path,
                                      start_line=d["start_line"], end_line=d["start_line"], module=f.module,
                                      language="kotlin", attrs={"ptype": p["type"], "ctor_param": True,
                                                                "ctor": "", "flow": "", "var": False, "modifiers": [],
                                                                "annotations": []}, method=KX.METHOD)
                            self.members[fqn]["prop"][p["name"]].append(pid)
                            self.edge("CONTAINS", idx2id[d["idx"]], pid, file=path, line=d["start_line"],
                                      method=KX.METHOD, note="primary-constructor property")
            # imports
            for imp in x["imports"]:
                if imp["wildcard"]:
                    ctx.wild.append(imp["fqn"])
                elif imp["alias"]:
                    ctx.explicit[imp["alias"]] = imp["fqn"]
                else:
                    ctx.explicit[imp["fqn"].rsplit(".", 1)[-1]] = imp["fqn"]
            self.g.diag["kotlin_files"] += 1

    # ---- C: finish tables (needs all packages known)
    def _kotlin_resolution_tables(self):
        for path, ctx in self.ctxs.items():
            ctx.ext_wild = any(w not in self.packages and w not in self.type_node for w in ctx.wild)
        # CONTAINS edges file -> declarations, package nodes
        for path, ids in self.idx2id.items():
            x = self.ex[path]
            by_idx = {d["idx"]: d for d in x["decls"]}
            for idx, nid in sorted(ids.items()):
                d = by_idx[idx]
                par = d.get("parent")
                src = ids.get(par) if par is not None and par in ids else f"file:{path}"
                self.edge("CONTAINS", src, nid, file=path, line=d["start_line"], end_line=d["end_line"],
                          method=KX.METHOD, note="lexical nesting")
            pkg = x["package"]
            if pkg:
                self.node(f"package:{pkg}", "package", pkg.rsplit(".", 1)[-1], qualified_name=pkg, method="kotlin-lexical")
                self.edge("CONTAINS", f"package:{pkg}", f"file:{path}", file=path, line=1, method=KX.METHOD,
                          note="package declaration")

    # ---------------------------------------------------------------- resolution
    def resolve_type(self, name: str, ctx: Ctx, enc: str = "") -> tuple[str | None, str, str]:
        """Return (fqn|None, classification, how). fqn None => external/unknown."""
        if not name:
            return None, S.UNRESOLVED, "empty"
        if "." in name:
            first = name.split(".")[0]
            if first[:1].islower():
                if name in self.type_node:
                    return name, S.STATIC_EXACT, "qualified"
                return None, S.STATIC_EXACT, "external-qualified"
            base, cls, how = self.resolve_type(first, ctx, enc)
            if base:
                cand = base + "." + name.split(".", 1)[1]
                if cand in self.type_node:
                    return cand, cls, how + "+nested"
            return None, S.STATIC_EXACT, "external"
        # nested in enclosing chain
        if enc:
            parts = enc.split(".")
            for i in range(len(parts), 0, -1):
                cont = ".".join(([ctx.pkg] if ctx.pkg else []) + parts[:i])
                cand = cont + "." + name
                if cand in self.type_node:
                    return cand, S.STATIC_EXACT, "nested"
                for sup in self._all_supers(cont):
                    c2 = sup + "." + name
                    if c2 in self.type_node:
                        return c2, S.STATIC_EXACT, "inherited-nested"
                if parts[i - 1] == name and cont in self.type_node:
                    return cont, S.STATIC_EXACT, "self"
        if name in ctx.explicit:
            fq = ctx.explicit[name]
            if fq in self.type_node:
                return fq, S.STATIC_EXACT, "import"
            return None, S.STATIC_EXACT, "external-import"
        fq = self.pkg_types.get(ctx.pkg, {}).get(name)
        if fq:
            return fq, S.STATIC_EXACT, "same-package"
        hits = []
        for w in ctx.wild:
            cand = f"{w}.{name}"
            if cand in self.type_node:
                hits.append(cand)
        if len(hits) == 1:
            return hits[0], (S.INFERRED if ctx.ext_wild else S.STATIC_EXACT), "wildcard"
        if len(hits) > 1:
            return hits[0], S.INFERRED, "wildcard-ambiguous:" + ",".join(sorted(hits))
        return None, S.STATIC_EXACT, "external"

    def _all_supers(self, tfqn: str, limit: int = 8) -> list[str]:
        out, seen, level = [], {tfqn}, [tfqn]
        while level and limit:
            nxt = []
            for t in level:
                for s in self.supers.get(t, []):
                    if s not in seen:
                        seen.add(s)
                        out.append(s)
                        nxt.append(s)
            level = nxt
            limit -= 1
        return out

    def find_members(self, tfqn: str, name: str, want=("fn",)) -> list[str]:
        seen, level, depth = set(), [tfqn], 0
        while level and depth < 8:
            found, nxt = [], []
            for t in level:
                if t in seen:
                    continue
                seen.add(t)
                m = self.members.get(t)
                if m is not None:
                    for w in want:
                        found += m[w].get(name, [])
                comp = self.companion.get(t)
                if comp and comp not in seen:
                    mm = self.members.get(comp)
                    if mm is not None:
                        for w in want:
                            found += mm[w].get(name, [])
                nxt += self.supers.get(t, [])
            if found:
                return found
            level, depth = nxt, depth + 1
        return []

    def _file_ctx_of_node(self, nid: str) -> tuple[Ctx | None, str]:
        n = self.g.nodes.get(nid)
        if not n:
            return None, ""
        ctx = self.ctxs.get(n.file)
        enc = ""
        if n.kind in ("property", "flow", "function"):
            enc = n.qualified_name.rsplit(".", 1)[0]
            if ctx and ctx.pkg and enc.startswith(ctx.pkg + "."):
                enc = enc[len(ctx.pkg) + 1:]
            elif ctx and enc == ctx.pkg:
                enc = ""
        return ctx, enc

    # ---- D: kotlin edges
    def _kotlin_edges(self):
        # supertypes first: later steps (member lookup) depend on them
        for path in sorted(self.ctxs):
            x, ctx = self.ex[path], self.ctxs[path]
            for d in x["decls"]:
                nid = self.idx2id[path].get(d["idx"])
                if not nid or d["kind"] not in TYPE_KINDS:
                    continue
                enc = ".".join(d.get("nest", []))
                src_fqn = self.g.nodes[nid].qualified_name
                for st in d.get("supertypes", []):
                    tf, cls, how = self.resolve_type(st["name"], ctx, enc)
                    if tf and tf != src_fqn:
                        tk = self.type_kind.get(tf)
                        etype = "IMPLEMENTS" if (tk == "interface" and d["kind"] != "interface") else "EXTENDS"
                        self.supers[src_fqn].append(tf)
                        self.subs[tf].append(src_fqn)
                        self.edge(etype, nid, self.type_node[tf], file=path, line=st["line"], cls=cls,
                                  conf=1.0 if cls == S.STATIC_EXACT else 0.8, method=KX.METHOD,
                                  note=f"supertype `{st['name']}` resolved via {how}")
                    elif not tf:
                        fq = ctx.explicit.get(st["name"].split(".")[0])
                        if fq:
                            full = fq if "." not in st["name"] else fq + "." + st["name"].split(".", 1)[1]
                            self.edge("EXTENDS" if st["call"] else "SUPERTYPE", nid, self.ext_node(full), file=path,
                                      line=st["line"], cls=S.STATIC_EXACT, method=KX.METHOD,
                                      note="external supertype (explicit import)")
        for t in list(self.supers):
            self.supers[t] = sorted(set(self.supers[t]))
        # OVERRIDES
        for nid, d in sorted(self.decl_of.items()):
            if d["kind"] != "function" or "override" not in d.get("mods", []):
                continue
            n = self.g.nodes[nid]
            cont = n.qualified_name.rsplit(".", 1)[0]
            cands = []
            for sup in self._all_supers(cont):
                cands += [c for c in self.members.get(sup, {"fn": {}})["fn"].get(d["name"], [])
                          if self.g.nodes[c].attrs.get("params") is not None]
            same_arity = [c for c in cands if len(self.g.nodes[c].attrs["params"]) == len(d.get("params", []))]
            pick = same_arity or cands
            if pick:
                exact = len(same_arity) == 1
                self.edge("OVERRIDES", nid, pick[0], file=n.file, line=n.start_line,
                          cls=S.STATIC_EXACT if exact else S.INFERRED, conf=1.0 if exact else 0.7,
                          method=KX.METHOD, ambiguity=pick[1:],
                          note="`override` modifier + supertype member of same name" + ("" if exact else " (overloads: arity ambiguous)"))

        for path in sorted(self.ctxs):
            self._file_edges(path)

    def _file_edges(self, path: str):
        x, ctx = self.ex[path], self.ctxs[path]
        fid = f"file:{path}"
        idx2id = self.idx2id[path]
        # imports
        for imp in x["imports"]:
            fq = imp["fqn"]
            if imp["wildcard"]:
                if fq in self.packages:
                    self.edge("IMPORTS", fid, f"package:{fq}", file=path, line=imp["line"], method=KX.METHOD,
                              note="wildcard import of project package")
                elif fq in self.type_node:
                    self.edge("IMPORTS", fid, self.type_node[fq], file=path, line=imp["line"], method=KX.METHOD,
                              note="wildcard import of nested members")
                continue
            if fq in self.type_node:
                self.edge("IMPORTS", fid, self.type_node[fq], file=path, line=imp["line"], method=KX.METHOD)
            else:
                pk, _, nm = fq.rpartition(".")
                tgts = self.top_fn.get(pk, {}).get(nm, []) + self.top_prop.get(pk, {}).get(nm, [])
                if tgts:
                    self.edge("IMPORTS", fid, tgts[0], file=path, line=imp["line"], method=KX.METHOD,
                              ambiguity=tgts[1:], note="top-level symbol import")
                else:
                    self.g.diag["imports_external"] += 1
                    self.g.diag.setdefault("_ext_import_roots", 0)
        # class level deps
        for d in x["decls"]:
            nid = idx2id.get(d["idx"])
            if not nid or d["kind"] not in TYPE_KINDS:
                continue
            enc = ".".join(d.get("nest", []))
            for p in d.get("params", []):
                if not p["type"]:
                    continue
                tf, cls, how = self.resolve_type(p["type"], ctx, enc)
                if tf and self.type_node.get(tf) != nid:
                    self.edge("HAS_DEPENDENCY", nid, self.type_node[tf], file=path, line=d["start_line"], cls=cls,
                              conf=1.0 if cls == S.STATIC_EXACT else 0.8, method=KX.METHOD,
                              note=f"constructor parameter `{p['name']}: {p['type']}` ({how})")
        # type usage
        for tu in x["types_used"]:
            owner = tu["owner_type"]
            src_fqn = ".".join(([ctx.pkg] if ctx.pkg else []) + owner.split(".")) if owner else ""
            src = self.type_node.get(src_fqn) or fid
            tf, cls, how = self.resolve_type(tu["name"], ctx, owner)
            if not tf:
                self.g.diag["type_refs_external"] += 1
                continue
            tn = self.type_node[tf]
            if tn == src or (src_fqn and tf.startswith(src_fqn + ".")):
                continue
            self.edge("REFERENCES", src, tn, file=path, line=tu["line"], cls=cls,
                      conf=1.0 if cls == S.STATIC_EXACT else 0.8, method=KX.METHOD,
                      note=f"type name `{tu['name']}` used ({tu['n']}x), resolved via {how}")
        # qualified refs Upper.member (non-call)
        for r in x["refs"]:
            own = idx2id.get(r["owner"]) if r["owner"] is not None else None
            src = own or fid
            tf, cls, how = self.resolve_type(r["root"], ctx, r["enc_type"])
            if not tf:
                continue
            found = self.find_members(tf, r["member"], ("prop", "fn"))
            if found:
                c = S.STATIC_EXACT if (cls == S.STATIC_EXACT and len(found) == 1) else S.INFERRED
                self.edge("REFERENCES", src, found[0], file=path, line=r["line"], cls=c,
                          conf=1.0 if c == S.STATIC_EXACT else 0.7, method=KX.METHOD, ambiguity=found[1:],
                          note=f"`{r['root']}.{r['member']}` member reference")
        # calls
        for c in x["calls"]:
            self._resolve_call(path, x, ctx, idx2id, c)

    # ---------------------------------------------------------------- calls
    def _prop_receiver(self, ctx: Ctx, c: dict) -> tuple[str | None, str, float, str]:
        """Resolve the receiver expression of call `c` to a *property node* (for flow analysis)."""
        q = c.get("q")
        if not q:
            return None, S.UNRESOLVED, 0.0, ""
        parts = q.split(".")
        enc = c.get("enc_type", "")
        enc_fqn = ".".join(([ctx.pkg] if ctx.pkg else []) + enc.split(".")) if enc else ""
        cls, conf, how = S.STATIC_EXACT, 1.0, ""
        cur_type = None
        idx = 0
        root = parts[0]
        if root == "this":
            cur_type, idx = enc_fqn, 1
        elif root[:1].isupper():
            tf, k, h = self.resolve_type(root, ctx, enc)
            if not tf:
                return None, S.UNRESOLVED, 0.0, ""
            cls = k
            cur_type, idx, how = tf, 1, h
        else:
            # member property of enclosing chain?
            chain_t = enc_fqn
            prop = None
            while chain_t:
                found = self.find_members(chain_t, root, ("prop",))
                if found:
                    prop = found[0]
                    break
                if chain_t.rsplit(".", 1)[0] in self.type_node and "." in chain_t:
                    chain_t = chain_t.rsplit(".", 1)[0]
                else:
                    break
            if prop is None and enc_fqn == "":
                tp = self.top_prop.get(ctx.pkg, {}).get(root)
                prop = tp[0] if tp else None
            if prop is not None:
                if len(parts) == 1:
                    return prop, S.STATIC_EXACT, 1.0, "member-property"
                ptype = self.g.nodes[prop].attrs.get("ptype") or self.g.nodes[prop].attrs.get("ctor")
                pctx, penc = self._file_ctx_of_node(prop)
                tf, k, h = self.resolve_type(ptype, pctx, penc) if (ptype and pctx) else (None, S.UNRESOLVED, "")
                if not tf:
                    return None, S.UNRESOLVED, 0.0, ""
                cur_type, idx, cls, conf = tf, 1, S.INFERRED, 0.8
            else:
                rt = c.get("root_type")
                if not rt:
                    return None, S.UNRESOLVED, 0.0, ""
                tf, k, h = self.resolve_type(rt, ctx, enc)
                if not tf:
                    return None, S.UNRESOLVED, 0.0, ""
                cur_type, idx, cls, conf = tf, 1, S.INFERRED, 0.85
        prop = None
        while idx < len(parts):
            found = self.find_members(cur_type, parts[idx], ("prop",))
            if not found:
                return None, S.UNRESOLVED, 0.0, ""
            prop = found[0]
            idx += 1
            if idx < len(parts):
                ptype = self.g.nodes[prop].attrs.get("ptype") or self.g.nodes[prop].attrs.get("ctor")
                pctx, penc = self._file_ctx_of_node(prop)
                tf, k, h = self.resolve_type(ptype, pctx, penc) if (ptype and pctx) else (None, S.UNRESOLVED, "")
                if not tf:
                    return None, S.UNRESOLVED, 0.0, ""
                cur_type, cls, conf = tf, S.INFERRED, min(conf, 0.8)
        if prop and cur_type is not None and parts[-1] != root and cls == S.STATIC_EXACT and not root[:1].isupper() and root != "this":
            cls = S.INFERRED
        if prop is not None and (root[:1].isupper() or root == "this") and cls == S.STATIC_EXACT:
            return prop, S.STATIC_EXACT, 1.0, "object/this member"
        return prop, cls, conf, how or "typed-chain"

    def _resolve_call(self, path, x, ctx, idx2id, c):
        g = self.g
        fid = f"file:{path}"
        own = idx2id.get(c["owner"]) if c["owner"] is not None else None
        src = own or fid
        name, q, line = c["name"], c.get("q"), c["line"]
        enc = c.get("enc_type", "")
        method = KX.METHOD
        g.diag["calls_total"] += 1

        # ---- flows / events ----
        if q and (name in FLOW_PRODUCE or name in FLOW_CONSUME or name in FLOW_EXPOSE):
            prop, cls, conf, how = self._prop_receiver(ctx, c)
            if prop:
                pn = g.nodes[prop]
                flowish = bool(pn.attrs.get("flow")) or bool(KX.FLOW_TYPE_RE.search(pn.attrs.get("ptype", "") or ""))
                if flowish:
                    if name in FLOW_EXPOSE:
                        if own and g.nodes[own].kind in ("flow", "property"):
                            self.edge("REFERENCES", own, prop, file=path, line=line, cls=cls, conf=conf, method=method,
                                      note=f"exposes `{pn.name}` via {name}()")
                        g.diag["flow_edges"] += 1
                        return
                    et = "PRODUCES_EVENT" if name in FLOW_PRODUCE else "CONSUMES_EVENT"
                    self.edge(et, src, prop, file=path, line=line, cls=cls, conf=conf, method=method,
                              note=f"`{q}.{name}` on flow property ({how})")
                    g.diag["flow_edges"] += 1
                    return
        if c.get("assign"):
            return   # `.value =` on a non-flow receiver: not a call

        # ---- constructor / unqualified ----
        if q is None and not c.get("expr_recv"):
            if name[:1].isupper():
                tf, cls, how = self.resolve_type(name, ctx, enc)
                if tf:
                    self.edge("CONSTRUCTS", src, self.type_node[tf], file=path, line=line, cls=cls,
                              conf=1.0 if cls == S.STATIC_EXACT else 0.8, method=method,
                              note=f"constructor call `{name}(`, resolved via {how}")
                    g.diag["calls_exact" if cls == S.STATIC_EXACT else "calls_inferred"] += 1
                    return
            # member of enclosing chain
            if enc:
                parts = enc.split(".")
                for i in range(len(parts), 0, -1):
                    cont = ".".join(([ctx.pkg] if ctx.pkg else []) + parts[:i])
                    found = self.find_members(cont, name, ("fn",))
                    if found:
                        self._emit_call(src, found, path, line, S.STATIC_EXACT, "enclosing-type member", name, None)
                        return
            # top-level: same file, explicit import, same package, wildcard
            cands = self._top_level_candidates(ctx, name, path)
            if cands:
                nodes, cls, how = cands
                self._emit_call(src, nodes, path, line, cls, how, name, None)
                return
            if name[:1].isupper() and not name.isupper():
                pass
            g.diag["calls_external_or_unknown"] += 1
            return

        # ---- expression receiver: unknown ----
        if c.get("expr_recv") or (q and not c.get("root_type") and not c.get("root_is_type")):
            g.diag["calls_unknown_receiver"] += 1
            self.unknown_recv[src if own else fid] += 1
            self._name_heuristic(src, name, path, line, ctx)
            return

        # ---- qualified ----
        rt = c.get("root_type", "")
        chain = c.get("chain") or []
        is_type_root = bool(c.get("root_is_type"))
        tf, cls, how = self.resolve_type(rt, ctx, enc)
        if not tf:
            g.diag["calls_external_or_unknown"] += 1
            return
        base_cls = cls if is_type_root else S.INFERRED
        conf = 1.0 if is_type_root and cls == S.STATIC_EXACT else 0.85
        cur = tf
        for p in chain:        # walk property chain (a.b.name())
            found = self.find_members(cur, p, ("prop",))
            if not found and p[:1].isupper():
                nt = self.members.get(cur, {"types": {}})["types"].get(p)
                if nt:
                    cur = nt
                    continue
            if not found:
                g.diag["calls_member_not_found"] += 1
                return
            pn = g.nodes[found[0]]
            ptype = pn.attrs.get("ptype") or pn.attrs.get("ctor")
            pctx, penc = self._file_ctx_of_node(found[0])
            nt, k, h = self.resolve_type(ptype, pctx, penc) if (ptype and pctx) else (None, S.UNRESOLVED, "")
            if not nt:
                g.diag["calls_external_or_unknown"] += 1
                return
            cur, base_cls, conf = nt, S.INFERRED, min(conf, 0.8)
        # nested type construction: Outer.Inner(
        nt = self.members.get(cur, {"types": {}})["types"].get(name)
        found = self.find_members(cur, name, ("fn",))
        if not found and nt and name[:1].isupper():
            self.edge("CONSTRUCTS", src, self.type_node[nt], file=path, line=line, cls=base_cls, conf=conf,
                      method=method, note=f"constructor of nested type via `{q}`")
            return
        if not found:
            pf = self.find_members(cur, name, ("prop",))
            if pf:
                self.edge("REFERENCES", src, pf[0], file=path, line=line, cls=base_cls, conf=conf, method=method,
                          note=f"`{q}.{name}(` invokes property/function-typed member")
                return
            ext = [e for e in self.ext_fn.get(name, []) if e[1] == cur.rsplit(".", 1)[-1]]
            if ext:
                self._emit_call(src, [e[0] for e in ext], path, line, S.INFERRED, "extension function by receiver type",
                                name, 0.7)
                return
            g.diag["calls_member_not_found"] += 1
            return
        how2 = ("object/type-qualified" if is_type_root and not chain else "declared-type receiver")
        self._emit_call(src, found, path, line, base_cls if len(found) == 1 else S.INFERRED, how2, name,
                        None if (base_cls == S.STATIC_EXACT and len(found) == 1) else conf)

    def _top_level_candidates(self, ctx: Ctx, name: str, path: str):
        same_file = [n for n in self.top_fn.get(ctx.pkg, {}).get(name, []) if self.g.nodes[n].file == path]
        if same_file:
            return same_file, S.STATIC_EXACT, "same-file top-level function"
        if name in ctx.explicit:
            fq = ctx.explicit[name]
            pk, _, nm = fq.rpartition(".")
            hit = self.top_fn.get(pk, {}).get(nm, [])
            if hit:
                return hit, S.STATIC_EXACT, "explicit import"
            return None
        hit = self.top_fn.get(ctx.pkg, {}).get(name, [])
        if hit:
            return hit, S.STATIC_EXACT, "same-package top-level function"
        wh = []
        for w in ctx.wild:
            wh += self.top_fn.get(w, {}).get(name, [])
        if wh:
            return wh, (S.INFERRED if ctx.ext_wild else S.STATIC_EXACT), "wildcard import"
        return None

    def _emit_call(self, src, targets, path, line, cls, how, name, conf):
        g = self.g
        tg = sorted(set(targets))
        exact = cls == S.STATIC_EXACT and len(tg) == 1
        final_cls = S.STATIC_EXACT if exact else S.INFERRED
        c = 1.0 if exact else (conf if conf else (0.7 if len(tg) > 1 else 0.85))
        note = f"`{name}(` via {how}" + (f"; {len(tg)} overloads/candidates" if len(tg) > 1 else "")
        # interface/abstract dispatch candidates
        tn = g.nodes[tg[0]]
        self.edge("CALLS", src, tg[0], file=path, line=line, cls=final_cls, conf=c, method=KX.METHOD,
                  ambiguity=tg[1:], note=note)
        g.diag["calls_exact" if final_cls == S.STATIC_EXACT else "calls_inferred"] += 1

    def _name_heuristic(self, src, name, path, line, ctx):
        if not self.opt.get("name_heuristics", True):
            return
        if name in COMMON_NAMES or len(name) < 5 or name[:1].isupper():
            return
        cands = [n for n in self.fn_name_count.get(name, []) if not self.g.nodes[n].attrs.get("test")
                 and not self.g.nodes[n].attrs.get("override") and not self.ctxs[self.g.nodes[n].file].is_test]
        if len(cands) == 1 and cands[0] != src:
            self.edge("CALLS", src, cands[0], file=path, line=line, cls=S.INFERRED, conf=0.4,
                      method="unique-name-heuristic",
                      note=f"receiver type unknown; `{name}` is declared exactly once in the project")
            self.g.diag["calls_name_heuristic"] += 1

    # ---- F: tests -> production
    def _test_edges(self):
        g = self.g
        file_is_test = {p: f.is_test for p, f in self.files.items()}
        agg: dict[tuple, dict] = {}

        def owner_type(nid: str) -> str | None:
            n = g.nodes.get(nid)
            if not n:
                return None
            if n.kind in TYPE_KINDS:
                return nid
            if n.kind in ("function", "property", "flow"):
                cont = n.qualified_name.rsplit(".", 1)[0]
                return self.type_node.get(cont)
            return None

        for e in list(g.edges.values()):
            if e.type not in ("CALLS", "CONSTRUCTS", "REFERENCES", "IMPORTS", "HAS_DEPENDENCY"):
                continue
            sn, dn = g.nodes.get(e.src), g.nodes.get(e.dst)
            if not sn or not dn or not file_is_test.get(sn.file) or file_is_test.get(dn.file, True):
                continue
            st = owner_type(e.src)
            dt = owner_type(e.dst) or (e.dst if dn.kind == "function" else None)
            if not st or not dt or st == dt:
                continue
            k = (st, dt)
            a = agg.setdefault(k, {"cls": e.classification, "line": e.start_line, "file": sn.file, "n": 0,
                                   "conf": e.confidence})
            a["n"] += 1
            if S.EVIDENCE_CLASSES.index(e.classification) < S.EVIDENCE_CLASSES.index(a["cls"]):
                a["cls"], a["conf"] = e.classification, e.confidence
        for (st, dt), a in sorted(agg.items()):
            self.edge("TESTS", st, dt, file=a["file"], line=a["line"], cls=a["cls"], conf=a["conf"], method="test-reference",
                      note=f"test code references production symbol ({a['n']} reference edges); reference-based, not execution coverage")
        # naming convention FooTest -> Foo
        for fqn, nid in sorted(self.type_node.items()):
            n = g.nodes[nid]
            if not file_is_test.get(n.file):
                continue
            m = re.match(r"(.+?)(?:InstrumentedTest|IntegrationTest|Test|Tests|Spec)$", n.name)
            if not m:
                continue
            cands = [t for t in self.pkg_types.get(self.ctxs[n.file].pkg, {}).values() if t.rsplit(".", 1)[-1] == m.group(1)]
            if not cands:
                cands = [f for f, i in self.type_node.items() if f.rsplit(".", 1)[-1] == m.group(1)
                         and not file_is_test.get(g.nodes[i].file)]
            if len(cands) == 1 and (nid, self.type_node[cands[0]]) not in agg:
                self.edge("TESTS", nid, self.type_node[cands[0]], file=n.file, line=n.start_line, cls=S.INFERRED, conf=0.6,
                          method="test-naming-convention", note=f"`{n.name}` ↔ `{m.group(1)}` by name only")

    def _finish(self):
        g = self.g
        g.diag["nodes"] = len(g.nodes)
        g.diag["edges"] = len(g.edges)
        g.meta["unknown_receiver_by_owner"] = dict(sorted(self.unknown_recv.items(), key=lambda t: -t[1])[:50])


def build_graph(root, files, ex, builds, options=None) -> Graph:
    return Builder(root, files, ex, builds, options).build()
