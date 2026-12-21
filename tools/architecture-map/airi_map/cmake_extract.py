"""Lexical CMake reader (fallback: `cmake` binary not installed).

Evaluates only what can be evaluated safely: set()/list(APPEND)/file(GLOB),
${VAR} expansion for known variables, add_library/add_executable,
target_link_libraries/target_sources/target_include_directories and
add_subdirectory. Conditionals are NOT evaluated: anything inside if()/else()
is flagged `conditional`. Unresolved variables are reported, never guessed."""
from __future__ import annotations

import fnmatch
import os
import re
from pathlib import Path

METHOD = "cmake-lexical"
_CMD = re.compile(r"(?m)(?<![\w$])([A-Za-z_]\w*)[ \t]*\(")


def _strip_comments(text: str) -> str:
    out = []
    for line in text.splitlines(keepends=True):
        in_q, cut = False, None
        for i, c in enumerate(line):
            if c == '"' and (i == 0 or line[i - 1] != "\\"):
                in_q = not in_q
            elif c == "#" and not in_q:
                cut = i
                break
        out.append((line[:cut] + ("\n" if line.endswith("\n") else "")) if cut is not None else line)
    return "".join(out)


def _split_args(s: str) -> list[str]:
    args, cur, q, depth = [], [], False, 0
    for c in s:
        if c == '"':
            q = not q
            continue
        if not q:
            if c == "(":
                depth += 1
            elif c == ")":
                depth -= 1
            elif c.isspace() and depth == 0:
                if cur:
                    args.append("".join(cur))
                    cur = []
                continue
        cur.append(c)
    if cur:
        args.append("".join(cur))
    return args


def parse_commands(text: str) -> list[tuple[str, list[str], int]]:
    t = _strip_comments(text)
    cmds = []
    pos = 0
    while True:
        m = _CMD.search(t, pos)
        if not m:
            break
        depth, j, q = 1, m.end(), False
        while j < len(t) and depth:
            c = t[j]
            if c == '"' and t[j - 1] != "\\":
                q = not q
            elif not q:
                if c == "(":
                    depth += 1
                elif c == ")":
                    depth -= 1
            j += 1
        args = _split_args(t[m.end():j - 1])
        cmds.append((m.group(1).lower(), args, t.count("\n", 0, m.start()) + 1))
        pos = j
    return cmds


def analyze(root: Path, cmake_rel: str, _seen: set | None = None) -> dict:
    """Parse the CMakeLists at `cmake_rel` (project-relative, posix) and any add_subdirectory targets."""
    _seen = _seen if _seen is not None else set()
    res = {"file": cmake_rel, "method": METHOD, "targets": [], "unresolved_vars": [], "warnings": [],
           "subdirectories": [], "files": [cmake_rel]}
    top_dir = os.path.dirname(cmake_rel)
    variables: dict[str, list[str]] = {
        "CMAKE_SOURCE_DIR": [top_dir], "PROJECT_SOURCE_DIR": [top_dir],
    }
    _run(root, cmake_rel, variables, res, _seen, top_dir, depth=0)
    return res


def _expand(s: str, variables: dict, cur_dir: str, res: dict, line: int, file: str) -> list[str]:
    def rep(m):
        name = m.group(1)
        if name == "CMAKE_CURRENT_SOURCE_DIR" or name == "CMAKE_CURRENT_LIST_DIR":
            return cur_dir
        if name in variables:
            return ";".join(variables[name])
        res["unresolved_vars"].append({"var": name, "file": file, "line": line})
        return "${" + name + "}"
    prev = None
    n = 0
    while prev != s and n < 5:
        prev, n = s, n + 1
        s = re.sub(r"\$\{(\w+)\}", rep, s)
    return [p for p in s.split(";") if p != ""]


def _run(root: Path, rel: str, variables: dict, res: dict, seen: set, top_dir: str, depth: int) -> None:
    if rel in seen or depth > 6:
        return
    seen.add(rel)
    path = root / rel
    if not path.exists():
        res["warnings"].append(f"missing CMake file: {rel}")
        return
    cur_dir = os.path.dirname(rel)
    text = path.read_text(encoding="utf-8", errors="replace")
    cond = 0
    targets = {t["name"]: t for t in res["targets"]}
    for cmd, raw_args, line in parse_commands(text):
        if cmd == "if":
            cond += 1
            continue
        if cmd == "endif":
            cond = max(0, cond - 1)
            continue
        args: list[str] = []
        for a in raw_args:
            args.extend(_expand(a, variables, cur_dir, res, line, rel))
        if cmd == "set" and args:
            variables[args[0]] = [a for a in args[1:] if a not in ("CACHE", "STRING", "BOOL", "INTERNAL", "FORCE", "PARENT_SCOPE")]
        elif cmd == "list" and len(args) >= 2 and args[0].upper() == "APPEND":
            variables.setdefault(args[1], []).extend(args[2:])
        elif cmd == "file" and len(args) >= 3 and args[0].upper() in ("GLOB", "GLOB_RECURSE"):
            var, pats = args[1], [a for a in args[2:] if a.upper() not in ("CONFIGURE_DEPENDS", "RELATIVE")]
            found: list[str] = []
            for pat in pats:
                base = pat if pat.startswith(top_dir) or not top_dir else pat
                full = pat
                d = os.path.dirname(full) or "."
                recursive = args[0].upper() == "GLOB_RECURSE"
                dd = root / d
                if dd.is_dir():
                    it = (os.path.relpath(os.path.join(dp, f), root).replace(os.sep, "/")
                          for dp, _, fs in (os.walk(dd) if recursive else [(str(dd), [], os.listdir(dd))]) for f in fs)
                    found += [f for f in it if fnmatch.fnmatch(os.path.basename(f), os.path.basename(full))]
            variables[var] = sorted(set(found))
        elif cmd in ("add_library", "add_executable") and args:
            name = args[0]
            kind = "executable" if cmd == "add_executable" else "library"
            lib_type = ""
            srcs = []
            for a in args[1:]:
                if a in ("SHARED", "STATIC", "MODULE", "OBJECT", "INTERFACE"):
                    lib_type = a
                elif a in ("IMPORTED", "GLOBAL", "ALIAS", "EXCLUDE_FROM_ALL"):
                    lib_type += (" " + a) if lib_type else a
                else:
                    srcs.append(a)
            t = {"name": name, "kind": kind, "type": lib_type, "sources": srcs, "links": [], "include_dirs": [],
                 "file": rel, "line": line, "conditional": cond > 0, "definitions": []}
            res["targets"].append(t)
            targets[name] = t
        elif cmd == "target_sources" and args and args[0] in targets:
            targets[args[0]]["sources"] += [a for a in args[1:] if a not in ("PRIVATE", "PUBLIC", "INTERFACE")]
        elif cmd == "target_link_libraries" and args:
            t = targets.get(args[0])
            if t is not None:
                for a in args[1:]:
                    if a in ("PRIVATE", "PUBLIC", "INTERFACE", "debug", "optimized", "general"):
                        continue
                    t["links"].append({"lib": a, "line": line, "conditional": cond > 0})
        elif cmd == "target_include_directories" and args and args[0] in targets:
            targets[args[0]]["include_dirs"] += [a for a in args[1:] if a not in ("PRIVATE", "PUBLIC", "INTERFACE", "SYSTEM", "BEFORE")]
        elif cmd == "target_compile_definitions" and args and args[0] in targets:
            targets[args[0]]["definitions"] += [a for a in args[1:] if a not in ("PRIVATE", "PUBLIC", "INTERFACE")]
        elif cmd == "find_library" and len(args) >= 2:
            variables[args[0]] = [args[1]]
        elif cmd == "add_subdirectory" and args:
            sub = (cur_dir + "/" + args[0]).lstrip("/") if not args[0].startswith("/") else args[0]
            sub_cm = sub.rstrip("/") + "/CMakeLists.txt"
            res["subdirectories"].append(sub)
            if (root / sub_cm).exists():
                res["files"].append(sub_cm)
                _run(root, sub_cm, variables, res, seen, top_dir, depth + 1)
        elif cmd == "include" and args:
            inc = (cur_dir + "/" + args[0]).lstrip("/")
            if inc.endswith(".cmake") and (root / inc).exists():
                res["files"].append(inc)
                _run(root, inc, variables, res, seen, top_dir, depth + 1)

    # normalise sources to project-relative paths where they exist
    for t in res["targets"]:
        resolved, missing = [], []
        for s in t["sources"]:
            cands = [s, (cur_dir + "/" + s).lstrip("/")]
            hit = next((c for c in cands if (root / c).is_file()), None)
            if hit:
                resolved.append(hit.replace("//", "/"))
            else:
                missing.append(s)
        if "resolved_sources" not in t:
            t["resolved_sources"] = resolved
            t["unresolved_sources"] = missing
        else:
            t["resolved_sources"] = sorted(set(t["resolved_sources"]) | set(resolved))
            t["unresolved_sources"] = sorted(set(t["unresolved_sources"]) | set(missing))
