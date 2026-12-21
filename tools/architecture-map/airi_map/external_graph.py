"""Optional import of a Graphify-style graph.json (never executes Graphify, never uses LLM/API).

The schema of Graphify's output was NOT validated against an installed copy (the tool is absent
here), so imported items are labelled INFERRED with method 'graphify-import' and an explicit
note. The loader accepts networkx node_link style ({nodes, links|edges})."""
from __future__ import annotations

import json
from pathlib import Path

from . import schema as S


def load(path: Path, g, tool_version: str) -> dict:
    stats = {"path": str(path), "nodes": 0, "edges": 0, "skipped": 0, "ok": False, "error": ""}
    try:
        data = json.loads(path.read_text(encoding="utf-8"))
    except (OSError, ValueError) as e:
        stats["error"] = f"cannot read graph: {e}"
        return stats
    nodes = data.get("nodes")
    edges = data.get("links") if "links" in data else data.get("edges")
    if not isinstance(nodes, list) or not isinstance(edges, list):
        stats["error"] = "unrecognised schema (expected keys: nodes + links|edges)"
        return stats
    ids = {}
    for n in nodes:
        if not isinstance(n, dict) or "id" not in n:
            stats["skipped"] += 1
            continue
        nid = f"graphify:{n['id']}"
        label = str(n.get("label") or n.get("name") or n["id"])
        g.add_node(S.Node(id=nid, kind="external", name=label, qualified_name=str(n["id"]),
                          file=str(n.get("source_file") or n.get("file") or ""),
                          start_line=int(n.get("line") or n.get("start_line") or 0),
                          attrs={"imported_from": "graphify", "raw_type": str(n.get("type") or n.get("kind") or "")},
                          method="graphify-import", tool="graphify", tool_version=tool_version,
                          classification=S.INFERRED))
        ids[n["id"]] = nid
        stats["nodes"] += 1
    for e in edges:
        s, t = e.get("source"), e.get("target")
        if s not in ids or t not in ids:
            stats["skipped"] += 1
            continue
        g.add_edge("REFERENCES", ids[s], ids[t], file=str(e.get("source_file") or ""), line=int(e.get("line") or 0),
                   cls=S.INFERRED, conf=0.5, method="graphify-import", tool="graphify", tool_version=tool_version,
                   note=f"imported edge '{e.get('relation') or e.get('type') or ''}'; Graphify schema not validated by airi-map")
        stats["edges"] += 1
    stats["ok"] = True
    return stats
