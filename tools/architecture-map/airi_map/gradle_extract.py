"""Declared-build reader for Gradle Kotlin/Groovy DSL + version catalog.

Fallback for the `gradle` binary (not installed; ./gradlew is never executed
because it may download a distribution). Result = what build files DECLARE:
project(":x") dependencies, library coordinates, plugins, externalNativeBuild.
It is not a resolved dependency graph (no transitive closure, no variants)."""
from __future__ import annotations

import re
import tomllib
from pathlib import Path

METHOD = "gradle-kts-lexical"
CONFIGS = (
    "implementation|api|compileOnly|runtimeOnly|ksp|kapt|annotationProcessor|testImplementation|"
    "androidTestImplementation|debugImplementation|releaseImplementation|testRuntimeOnly|coreLibraryDesugaring|"
    "baselineProfile|lintChecks|testFixturesImplementation|kspTest|kspAndroidTest|androidTestUtil|"
    "androidTestCompileOnly|testCompileOnly|desktopMainImplementation|jvmMainImplementation|commonMainImplementation|"
    "androidMainImplementation|desktopTestImplementation|jvmTestImplementation|commonTestImplementation"
)


def _strip_comments(text: str) -> str:
    text = re.sub(r"/\*.*?\*/", lambda m: re.sub(r"[^\n]", " ", m.group(0)), text, flags=re.S)
    out = []
    for line in text.split("\n"):
        in_q, cut = False, None
        for i, c in enumerate(line):
            if c == '"' and (i == 0 or line[i - 1] != "\\"):
                in_q = not in_q
            elif c == "/" and not in_q and line[i:i + 2] == "//":
                cut = i
                break
        out.append(line[:cut] if cut is not None else line)
    return "\n".join(out)


def load_catalog(root: Path) -> dict:
    p = root / "gradle" / "libs.versions.toml"
    cat = {"libraries": {}, "plugins": {}, "versions": {}, "file": "gradle/libs.versions.toml", "present": p.exists()}
    if not p.exists():
        return cat
    try:
        data = tomllib.loads(p.read_text(encoding="utf-8"))
    except Exception as e:   # malformed TOML must not crash the scan
        cat["error"] = str(e)
        return cat
    cat["versions"] = {k: str(v) for k, v in data.get("versions", {}).items()}

    def ver(v):
        if isinstance(v, dict):
            if "ref" in v:
                return cat["versions"].get(v["ref"], f"ref:{v['ref']}")
            return str(v.get("strictly") or v.get("require") or v.get("prefer") or "")
        return str(v) if v is not None else ""
    for alias, spec in data.get("libraries", {}).items():
        key = re.sub(r"[-_]", ".", alias)
        if isinstance(spec, str):
            coord, v = spec.rsplit(":", 1)[0], spec.rsplit(":", 1)[-1]
        else:
            module = spec.get("module") or f"{spec.get('group', '')}:{spec.get('name', '')}"
            coord, v = module, ver(spec.get("version"))
        cat["libraries"][key] = {"coord": coord, "version": v, "alias": alias}
    for alias, spec in data.get("plugins", {}).items():
        key = re.sub(r"[-_]", ".", alias)
        if isinstance(spec, dict):
            cat["plugins"][key] = {"id": spec.get("id", ""), "version": ver(spec.get("version")), "alias": alias}
    return cat


def analyze_build_file(root: Path, rel: str, module: str, catalog: dict) -> dict:
    raw = (root / rel).read_text(encoding="utf-8", errors="replace")
    text = _strip_comments(raw)
    res = {"file": rel, "module": module, "method": METHOD, "plugins": [], "project_deps": [], "lib_deps": [],
           "native_build": [], "attrs": {}, "warnings": []}
    lines_idx = [0] + [m.end() for m in re.finditer("\n", text)]

    def line_of(p):
        import bisect
        return bisect.bisect_right(lines_idx, p)

    for m in re.finditer(r'\bid\s*\(\s*"([^"]+)"\s*\)|\bkotlin\s*\(\s*"([^"]+)"\s*\)|alias\s*\(\s*libs\.plugins\.([\w.]+)\s*\)|`([\w-]+)`', text):
        if m.group(1):
            pid = m.group(1)
        elif m.group(2):
            pid = "org.jetbrains.kotlin." + m.group(2)
        elif m.group(3):
            key = m.group(3)
            pid = catalog.get("plugins", {}).get(key, {}).get("id") or f"libs.plugins.{key}"
        else:
            pid = m.group(4)
        res["plugins"].append({"id": pid, "line": line_of(m.start())})
    cfg = CONFIGS
    for m in re.finditer(rf'\b({cfg})\s*\(\s*(?:platform\s*\(\s*)?([^\n]*)', text):
        conf, rest = m.group(1), m.group(2)
        ln = line_of(m.start())
        pm = re.search(r'project\s*\(\s*(?:path\s*=\s*)?"([^"]+)"\s*\)', rest)
        if pm:
            res["project_deps"].append({"conf": conf, "project": pm.group(1), "line": ln})
            continue
        sm = re.match(r'"([^"$]+:[^"$]+)(?::([^"]+))?"', rest)
        if sm:
            res["lib_deps"].append({"conf": conf, "coord": f"{sm.group(1)}", "version": sm.group(2) or "", "line": ln,
                                    "source": "inline"})
            continue
        lm = re.match(r'libs\.([\w.]+)', rest)
        if lm:
            key = lm.group(1)
            ent = catalog.get("libraries", {}).get(key)
            if not ent:   # bundles / accessors with trailing .get()
                k2 = re.sub(r"\.(get|asProvider)$", "", key)
                ent = catalog.get("libraries", {}).get(k2)
            if ent:
                res["lib_deps"].append({"conf": conf, "coord": ent["coord"], "version": ent["version"], "line": ln,
                                        "source": "version-catalog"})
            else:
                res["lib_deps"].append({"conf": conf, "coord": f"libs.{key}", "version": "", "line": ln,
                                        "source": "catalog-unresolved"})
            continue
        km = re.match(r'kotlin\s*\(\s*"([\w-]+)"', rest)
        if km:
            res["lib_deps"].append({"conf": conf, "coord": f"org.jetbrains.kotlin:kotlin-{km.group(1)}", "version": "",
                                    "line": ln, "source": "inline"})
            continue
        cm = re.match(r'compose\.([\w.]+)', rest)
        if cm:
            res["lib_deps"].append({"conf": conf, "coord": "compose." + cm.group(1), "version": "", "line": ln,
                                    "source": "inline"})
            continue
        pj = re.match(r'projects\.([\w.]+)', rest)
        if pj:
            res["project_deps"].append({"conf": conf, "project": "projects." + pj.group(1), "line": ln,
                                        "unresolved_accessor": True})
            continue
        res["lib_deps"].append({"conf": conf, "coord": rest.strip()[:80], "version": "", "line": ln,
                                "source": "unparsed"})
    for m in re.finditer(r'externalNativeBuild\s*\{[^{}]*(?:\{[^{}]*(?:\{[^{}]*\}[^{}]*)*\}[^{}]*)*\}', text):
        blk = m.group(0)
        pm = re.search(r'path\s*(?:=|\()\s*(?:file\s*\(\s*)?"([^"]+)"', blk)
        if pm:
            res["native_build"].append({"cmake_path": pm.group(1), "line": line_of(m.start())})
    for key, pat in (("namespace", r'\bnamespace\s*=\s*"([^"]+)"'), ("applicationId", r'\bapplicationId\s*=\s*"([^"]+)"'),
                     ("compileSdk", r'\bcompileSdk\s*=\s*(\d+)'), ("minSdk", r'\bminSdk\s*=\s*(\d+)'),
                     ("targetSdk", r'\btargetSdk\s*=\s*(\d+)')):
        m = re.search(pat, text)
        if m:
            res["attrs"][key] = m.group(1)
    return res
