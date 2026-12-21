"""In-memory graph container with deterministic serialisation and lookup helpers."""
from __future__ import annotations

from collections import defaultdict
from . import schema as S

MAX_SITES = 40


class Graph:
    def __init__(self) -> None:
        self.nodes: dict[str, S.Node] = {}
        self.edges: dict[tuple, S.Edge] = {}
        self.diag: dict = defaultdict(int)            # counters
        self.notes: list[dict] = []                   # coverage / limitation notes
        self.meta: dict = {}
        self._out = None
        self._in = None
        self._by_name = None
        self._sorted_edges = None
        self._dirty_out: set = set()
        self._dirty_in: set = set()

    # ---- construction -------------------------------------------------
    def add_node(self, n: S.Node) -> S.Node:
        old = self.nodes.get(n.id)
        if old is not None:
            return old
        self.nodes[n.id] = n
        self._out = self._in = self._by_name = None
        return n

    def add_edge(self, type_: str, src: str, dst: str, *, file: str = "", line: int = 0, end_line: int = 0,
                 cls: str = S.STATIC_EXACT, conf: float = 1.0, method: str = "", note: str = "",
                 ambiguity: list | None = None, src_symbol: str = "", dst_symbol: str = "",
                 tool: str = "airi-map", tool_version: str = "") -> S.Edge:
        key = (type_, src, dst, cls)
        e = self.edges.get(key)
        if e is not None:
            sites = e.__dict__.setdefault("_sites", [e.start_line])
            if line and line not in sites and len(sites) < MAX_SITES:
                sites.append(line)
            e.__dict__["_count"] = e.__dict__.get("_count", 1) + 1
            return e
        e = S.Edge(id=S.edge_id(type_, src, dst, file, line), type=type_, src=src, dst=dst,
                   src_symbol=src_symbol or self._sym(src), dst_symbol=dst_symbol or self._sym(dst),
                   file=file, start_line=line, end_line=end_line or line, method=method, classification=cls,
                   confidence=round(conf, 3), ambiguity=sorted(ambiguity or []), note=note,
                   tool=tool, tool_version=tool_version)
        e.__dict__["_sites"] = [line] if line else []
        e.__dict__["_count"] = 1
        self.edges[key] = e
        self._sorted_edges = None
        if self._out is not None:
            self._out[src].append(e)
            self._in[dst].append(e)
            self._dirty_out.add(src)
            self._dirty_in.add(dst)
        return e

    def _sym(self, nid: str) -> str:
        n = self.nodes.get(nid)
        if n:
            return n.qualified_name or n.name
        return nid.split(":", 1)[-1]

    # ---- lookup ---------------------------------------------------------
    @staticmethod
    def _ekey(e):
        return (e.type, e.src, e.dst, e.classification, e.id)

    def out_edges(self, nid: str) -> list[S.Edge]:
        if self._out is None:
            self._build_adj()
        lst = self._out.get(nid)
        if lst is None:
            return []
        if nid in self._dirty_out:
            lst.sort(key=self._ekey)
            self._dirty_out.discard(nid)
        return lst

    def in_edges(self, nid: str) -> list[S.Edge]:
        if self._in is None:
            self._build_adj()
        lst = self._in.get(nid)
        if lst is None:
            return []
        if nid in self._dirty_in:
            lst.sort(key=self._ekey)
            self._dirty_in.discard(nid)
        return lst

    def _build_adj(self) -> None:
        o, i = defaultdict(list), defaultdict(list)
        for e in self.edges.values():
            o[e.src].append(e)
            i[e.dst].append(e)
        self._out, self._in = o, i
        self._dirty_out, self._dirty_in = set(o), set(i)      # sorted lazily, on first access

    def by_name(self, name: str) -> list[S.Node]:
        if self._by_name is None:
            d = defaultdict(list)
            for n in self.nodes.values():
                d[n.name].append(n)
            self._by_name = d
        return self._by_name.get(name, [])

    def sorted_nodes(self) -> list[S.Node]:
        return [self.nodes[k] for k in sorted(self.nodes)]

    def sorted_edges(self) -> list[S.Edge]:
        if self._sorted_edges is None:
            self._sorted_edges = sorted(self.edges.values(), key=self._ekey)
        return self._sorted_edges

    # ---- stats ----------------------------------------------------------
    def edge_class_counts(self) -> dict:
        c = defaultdict(int)
        for e in self.edges.values():
            c[e.classification] += 1
        return dict(c)

    def edge_type_counts(self) -> dict:
        c = defaultdict(int)
        for e in self.edges.values():
            c[e.type] += 1
        return dict(sorted(c.items()))

    def node_kind_counts(self) -> dict:
        c = defaultdict(int)
        for n in self.nodes.values():
            c[n.kind] += 1
        return dict(sorted(c.items()))

    # ---- serialisation --------------------------------------------------
    def edge_json(self, e: S.Edge) -> dict:
        d = e.to_json()
        sites = e.__dict__.get("_sites") or []
        d["attrs"] = {"count": e.__dict__.get("_count", 1), "lines": sorted(set(sites))[:MAX_SITES]}
        return d

    def to_json(self) -> dict:
        diagnostics = dict(self.diag)
        # Adapters and imported graphs may add to the graph after Builder._finish().
        diagnostics["nodes"] = len(self.nodes)
        diagnostics["edges"] = len(self.edges)
        return {
            "schema_version": S.SCHEMA_VERSION,
            "nodes": [n.to_json() for n in self.sorted_nodes()],
            "edges": [self.edge_json(e) for e in self.sorted_edges()],
            "diagnostics": {k: diagnostics[k] for k in sorted(diagnostics)},
            "notes": self.notes,
        }


def reclassify(g: Graph, e, new_cls: str, note: str) -> None:
    """Change an edge's evidence class (re-keys it). Used by evidence validation to downgrade."""
    old = (e.type, e.src, e.dst, e.classification)
    if old in g.edges and g.edges[old] is e:
        del g.edges[old]
    e.classification = new_cls
    e.confidence = min(e.confidence, 0.5)
    e.note = (e.note + " | " if e.note else "") + note
    key = (e.type, e.src, e.dst, e.classification)
    if key in g.edges:      # merge into an existing equivalent edge
        return
    g.edges[key] = e
    g._out = g._in = g._sorted_edges = None
