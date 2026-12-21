"""Detection and capability probing of external analysis tools.

Nothing here installs software, touches the network or changes tool config.
Command flags are verified against the installed tool's own help output before
they are used (`help_supports`)."""
from __future__ import annotations

import shutil
import sys
from dataclasses import dataclass, field
from pathlib import Path

from .util import run

_HELP_CACHE: dict[tuple, tuple[bool, list[str]]] = {}


def help_supports(help_cmd: list[str], flags: list[str]) -> tuple[bool, list[str]]:
    """Run `help_cmd` and report whether every flag appears in its output.

    Returns (all_present, missing_flags). Help text may go to stdout or stderr
    and some tools exit non-zero for help, so rc is ignored."""
    key = (tuple(help_cmd), tuple(flags))
    if key in _HELP_CACHE:
        return _HELP_CACHE[key]
    rc, out, err = run(help_cmd, timeout=20)
    if rc in (-1, -2):
        res = (False, list(flags))
    else:
        # git prints negatable options as `--[no-]name`; accept the positive form
        text = (out + "\n" + err).replace("[no-]", "")
        missing = [f for f in flags if f not in text]
        res = (not missing, missing)
    _HELP_CACHE[key] = res
    return res


@dataclass
class ToolInfo:
    name: str
    role: str
    available: bool = False
    path: str = ""
    version: str = ""
    integrated: str = "no"          # how airi-map uses it
    notes: list[str] = field(default_factory=list)
    install: str = ""

    def to_json(self) -> dict:
        return self.__dict__.copy()


def _first_line(s: str) -> str:
    for ln in s.splitlines():
        if ln.strip():
            return ln.strip()
    return ""


def _probe(binary: str, version_args: list[str]) -> tuple[str, str]:
    p = shutil.which(binary)
    if not p:
        return "", ""
    rc, out, err = run([binary] + version_args, timeout=30)
    return p, _first_line(out) or _first_line(err)


def detect_all(root: Path) -> dict[str, ToolInfo]:
    tools: dict[str, ToolInfo] = {}

    # python (always present: we are running in it)
    tools["python"] = ToolInfo("python", "runtime of airi-map", True, sys.executable,
                               sys.version.split()[0], "runtime")

    # git
    p, v = _probe("git", ["--version"])
    t = ToolInfo("git", "file listing, history, diff, hooks", bool(p), p, v, "used when root is a git work tree",
                 install="https://git-scm.com/downloads")
    if p and not (root / ".git").exists():
        t.notes.append("git is installed but the project root is not a git work tree: history, "
                       "churn, diff and hooks are unavailable for this root")
    tools["git"] = t

    # gradle (system binary only; the wrapper would download a distribution)
    p, v = _probe("gradle", ["--version"])
    t = ToolInfo("gradle", "module discovery, dependency reports", bool(p), p, v.replace("Gradle", "").strip() if v else "",
                 "detected only (not invoked); declared build files are parsed lexically" if p else "no (declared build files parsed lexically)",
                 install="Install Gradle (e.g. SDKMAN: `sdk install gradle`, or your package manager).")
    wrapper = root / "gradlew"
    if wrapper.exists():
        t.notes.append("./gradlew exists but is NEVER executed by airi-map: it may download a Gradle "
                       "distribution (network access is not permitted).")
    if not p:
        t.notes.append("Resolved dependency graphs (transitive versions) are NOT available; only declared "
                       "dependencies from build.gradle(.kts) and libs.versions.toml are mapped.")
    tools["gradle"] = t

    # cmake
    p, v = _probe("cmake", ["--version"])
    tools["cmake"] = ToolInfo(
        "cmake", "native target/source discovery", bool(p), p, v.replace("cmake version", "").strip() if v else "",
        "no (CMakeLists parsed lexically; variables partially expanded)" if not p else "optional",
        notes=[] if p else ["Targets/sources come from a lexical CMake reader: generator expressions, "
                            "conditionals and macros are not evaluated."],
        install="Install CMake (e.g. `apt-get install cmake`, `brew install cmake`, or Android SDK cmake).")

    # graphify (package graphifyy)
    p, v = _probe("graphify", ["--version"])
    t = ToolInfo("graphify", "AST extraction + incremental graph (package: graphifyy)", bool(p), p, v,
                 "import of an exported graph.json via --graphify-graph" if p else "no",
                 install="pip install graphifyy   # then verify with: graphify --help  (code-only mode; avoid LLM/API flags)")
    if p:
        ok, miss = help_supports(["graphify", "--help"], ["--help"])
        t.notes.append("Detected. Flags are only used after being found in `graphify --help`; this build "
                       "has NOT been validated against its output schema, so imported edges are INFERRED.")
    else:
        t.notes.append("Not installed in this environment -> airi-map uses its built-in lexical Kotlin/C++ "
                       "extractor as a documented fallback (see ANALYSIS_LIMITATIONS.md).")
    tools["graphify"] = t

    # gitnexus
    p, v = _probe("gitnexus", ["--version"])
    tools["gitnexus"] = ToolInfo(
        "gitnexus", "symbol context / change impact cross-check", bool(p), p, v,
        "detected only (not integrated)" if p else "no",
        notes=[] if p else ["Not installed. Kotlin/C++ support must be verified before trusting its output."],
        install="Follow the project's README (Node-based). Verify the exact package name and supported "
                "languages before installing; airi-map will not install it for you.")

    # informational: tools that would improve fidelity
    for b, why in (("ctags", "symbol index (C++)"), ("clang", "C++ AST"), ("java", "JVM for Gradle")):
        p, v = _probe(b, ["--version"])
        tools[b] = ToolInfo(b, why, bool(p), p, v, "informational")
    return tools


def tool_versions(tools: dict[str, ToolInfo]) -> dict[str, str]:
    """Stable mapping used as part of the incremental-cache key."""
    return {k: (t.version if t.available else "absent") for k, t in sorted(tools.items())
            if k in ("git", "gradle", "cmake", "graphify", "gitnexus")}
