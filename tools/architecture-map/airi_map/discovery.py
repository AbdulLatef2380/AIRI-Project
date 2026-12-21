"""Project discovery: file listing, language/module/source-set classification."""
from __future__ import annotations

import os
import re
from dataclasses import dataclass
from pathlib import Path

from . import tooling
from .util import run, sha256_file

IGNORE_DIRS = {
    ".git", ".gradle", "build", ".cxx", ".idea", "node_modules", "__pycache__",
    ".airi-map", ".externalNativeBuild", ".venv", ".kotlin",
}
# The tool never analyses itself as part of the application graph.
SELF_DIR = "tools/architecture-map"

EXT_LANG = {
    ".kt": "kotlin", ".kts": "kotlin-script", ".java": "java",
    ".cpp": "cpp", ".cc": "cpp", ".cxx": "cpp", ".c": "c",
    ".h": "cpp-header", ".hpp": "cpp-header", ".hh": "cpp-header",
    ".cmake": "cmake", ".xml": "xml", ".aidl": "aidl", ".toml": "toml",
    ".py": "python", ".js": "javascript", ".jsx": "javascript",
    ".md": "markdown", ".json": "json", ".yml": "yaml", ".yaml": "yaml",
    ".sh": "shell", ".properties": "properties",
}
# Languages whose files are hashed/indexed and fed to an analyser.
ANALYZED_LANGS = {"kotlin", "kotlin-script", "cpp", "c", "cpp-header", "cmake", "xml", "toml"}
MAX_PARSE_BYTES = 6 * 1024 * 1024


@dataclass
class FileRecord:
    path: str                # posix, relative to project root
    size: int
    mtime_ns: int
    language: str
    module: str
    source_set: str
    is_test: bool
    vendored: bool
    sha256: str | None = None

    @property
    def analyzed(self) -> bool:
        return self.language in ANALYZED_LANGS


def classify_language(rel: str) -> str:
    base = rel.rsplit("/", 1)[-1]
    if base == "CMakeLists.txt":
        return "cmake"
    ext = os.path.splitext(base)[1].lower()
    return EXT_LANG.get(ext, "other")


_INCLUDE_RE = re.compile(r"""include\s*\(?\s*((?:["'][^"']+["']\s*,?\s*)+)\)?""")
_STR_RE = re.compile(r"""["']([^"']+)["']""")


def detect_modules(root: Path) -> dict[str, str]:
    """Return {directory (posix, relative): gradle path} from settings files.

    Falls back to top-level directories that own a build.gradle(.kts)."""
    mods: dict[str, str] = {}
    for name in ("settings.gradle.kts", "settings.gradle"):
        p = root / name
        if p.exists():
            text = p.read_text(encoding="utf-8", errors="replace")
            text = re.sub(r"//[^\n]*", "", text)
            for m in re.finditer(r"(?m)^\s*include\s*\(?\s*([^\n)]*)\)?", text):
                for s in _STR_RE.findall(m.group(1)):
                    gp = s if s.startswith(":") else ":" + s
                    mods[gp.lstrip(":").replace(":", "/")] = gp
            break
    if not mods:
        for child in sorted(root.iterdir()):
            if child.is_dir() and ((child / "build.gradle.kts").exists() or (child / "build.gradle").exists()):
                mods[child.name] = ":" + child.name
    return mods


def module_of(rel: str, modules: dict[str, str]) -> str:
    best = ""
    for d in modules:
        if (rel == d or rel.startswith(d + "/")) and len(d) > len(best):
            best = d
    return modules[best] if best else ":(root)"


_SRCSET_RE = re.compile(r"(?:^|/)src/([^/]+)/")
_TEST_SETS = ("test", "androidtest", "commontest", "jvmtest", "desktoptest", "unittest")


def source_set_of(rel: str) -> str:
    m = _SRCSET_RE.search(rel)
    return m.group(1) if m else ""


def is_test_path(rel: str, source_set: str) -> bool:
    ss = source_set.lower()
    if ss in _TEST_SETS or ss.endswith("test"):
        return True
    return "/test/" in rel or "/androidTest/" in rel


def _git_listing(root: Path) -> list[str] | None:
    if not (root / ".git").exists():
        return None
    ok, _ = tooling.help_supports(["git", "ls-files", "-h"], ["--others", "--exclude-standard", "-z"])
    if not ok:
        return None
    rc, out, _ = run(["git", "ls-files", "-z"], cwd=root, timeout=120)
    if rc != 0:
        return None
    files = [f for f in out.split("\0") if f]
    rc, out, _ = run(["git", "ls-files", "-z", "--others", "--exclude-standard"], cwd=root, timeout=120)
    if rc == 0:
        files += [f for f in out.split("\0") if f]
    return files


def list_files(root: Path, exclude_dirs: set[str] | None = None) -> tuple[list[str], str]:
    """Return (sorted relative posix paths, listing method)."""
    skip_prefixes = {SELF_DIR} | set(exclude_dirs or ())
    files = _git_listing(root)
    method = "git ls-files"
    if files is None:
        method = "directory walk (no git repository or git unavailable)"
        files = []
        for dp, dns, fns in os.walk(root):
            dns[:] = sorted(d for d in dns if d not in IGNORE_DIRS)
            for fn in fns:
                files.append(os.path.relpath(os.path.join(dp, fn), root).replace(os.sep, "/"))
    out = []
    for f in files:
        parts = f.split("/")
        if any(p in IGNORE_DIRS for p in parts[:-1]):
            continue
        if any(f == s or f.startswith(s + "/") for s in skip_prefixes):
            continue
        if not os.path.isfile(root / f):
            continue
        out.append(f)
    return sorted(set(out)), method


def discover(root: Path, vendored_prefixes: tuple[str, ...] = (), exclude_dirs: set[str] | None = None,
             hash_files: bool = True) -> tuple[list[FileRecord], dict]:
    modules = detect_modules(root)
    rels, method = list_files(root, exclude_dirs)
    recs: list[FileRecord] = []
    for rel in rels:
        st = os.stat(root / rel)
        lang = classify_language(rel)
        ss = source_set_of(rel)
        rec = FileRecord(
            path=rel, size=st.st_size, mtime_ns=st.st_mtime_ns, language=lang,
            module=module_of(rel, modules), source_set=ss, is_test=is_test_path(rel, ss),
            vendored=any(rel.startswith(v) for v in vendored_prefixes),
        )
        if hash_files and rec.analyzed and st.st_size <= MAX_PARSE_BYTES:
            rec.sha256 = sha256_file(root / rel)
        recs.append(rec)
    info = {"listing_method": method, "modules": {v: k for k, v in modules.items()},
            "file_count": len(recs)}
    return recs, info
