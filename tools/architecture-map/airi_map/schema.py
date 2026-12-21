"""Versioned graph schema, evidence model and deterministic ids."""
from __future__ import annotations

import hashlib
from dataclasses import dataclass, field, asdict
from typing import Any

SCHEMA_VERSION = "1.1.0"

# ---- evidence classification (task section 4) -------------------------------
STATIC_EXACT = "STATIC_EXACT"
# A lexical build-file declaration; it does not imply successful resolution or an active build.
BUILD_DECLARED = "BUILD_DECLARED"
BUILD_RESOLVED = "BUILD_RESOLVED"
RUNTIME_OBSERVED = "RUNTIME_OBSERVED"
INFERRED = "INFERRED"
UNRESOLVED = "UNRESOLVED"
EVIDENCE_CLASSES = (STATIC_EXACT, BUILD_RESOLVED, BUILD_DECLARED, RUNTIME_OBSERVED, INFERRED, UNRESOLVED)
# Classes that may be presented as established facts.
VERIFIED_CLASSES = (STATIC_EXACT, BUILD_RESOLVED, RUNTIME_OBSERVED)

# ---- node kinds ---------------------------------------------------------------
NODE_KINDS = (
    "module", "package", "file", "class", "interface", "object", "enum",
    "annotation", "typealias", "function", "property", "flow",
    "manifest_component", "native_function", "cmake_target", "route", "tool",
    "library", "external",
)
TYPE_KINDS = ("class", "interface", "object", "enum", "annotation", "typealias")

# ---- edge types ---------------------------------------------------------------
EDGE_TYPES = (
    "CONTAINS", "IMPORTS", "EXTENDS", "IMPLEMENTS", "SUPERTYPE", "CALLS",
    "CONSTRUCTS", "REFERENCES", "HAS_DEPENDENCY", "PROVIDES", "PRODUCES_EVENT",
    "CONSUMES_EVENT", "DECLARES_COMPONENT", "JNI_BINDS", "NATIVE_CALLBACK",
    "LOADS_LIBRARY", "MODULE_DEPENDS_ON", "LINKS", "TESTS", "DISPATCHES",
    "REGISTERS", "INCLUDES", "NAVIGATES_TO", "INITIALIZES", "USES_LIBRARY", "COMPILES", "OVERRIDES",
)


def short_hash(*parts: Any, n: int = 12) -> str:
    h = hashlib.sha1("\x1f".join(str(p) for p in parts).encode("utf-8")).hexdigest()
    return h[:n]


def node_id(kind: str, key: str) -> str:
    """Deterministic, human-greppable id: '<kind>:<key>'."""
    return f"{kind}:{key}"


@dataclass
class Provenance:
    method: str            # e.g. "kotlin-lexical", "gradle-kts-lexical", "manifest-xml"
    tool: str              # analysing tool, e.g. "airi-map"
    tool_version: str
    classification: str    # one of EVIDENCE_CLASSES


@dataclass
class Node:
    id: str
    kind: str
    name: str
    qualified_name: str = ""
    file: str = ""
    start_line: int = 0
    end_line: int = 0
    module: str = ""
    language: str = ""
    attrs: dict = field(default_factory=dict)
    method: str = ""
    tool: str = ""
    tool_version: str = ""
    classification: str = STATIC_EXACT

    def to_json(self) -> dict:
        return asdict(self)


@dataclass
class Edge:
    id: str
    type: str
    src: str
    dst: str                       # node id, or "unresolved:<name>"
    src_symbol: str = ""
    dst_symbol: str = ""
    file: str = ""
    start_line: int = 0
    end_line: int = 0
    method: str = ""
    classification: str = STATIC_EXACT
    confidence: float = 1.0
    ambiguity: list = field(default_factory=list)   # alternative candidate ids
    note: str = ""                                  # why this classification
    snippet: str = ""                               # evidence line(s), truncated
    tool: str = ""
    tool_version: str = ""

    def to_json(self) -> dict:
        return asdict(self)


def edge_id(type_: str, src: str, dst: str, file: str, line: int) -> str:
    return "e_" + short_hash(type_, src, dst, file, line, n=14)
