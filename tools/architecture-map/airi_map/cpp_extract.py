"""Lexical C/C++ extractor focused on JNI.

Fallback for clang/ctags (not installed). It deliberately extracts only what a
comment/string-aware scan can establish reliably:
  * #include directives,
  * JNI exports (`Java_*` definitions), JNI_OnLoad, RegisterNatives tables,
  * top-level function *definitions* (heuristic) and name-based call sites,
  * JNI reflection-style callbacks (FindClass / GetMethodID / GetFieldID).
Vendored third-party trees are not parsed (reported as skipped)."""
from __future__ import annotations

import re
from bisect import bisect_right

METHOD = "cpp-lexical"
_TOKEN = re.compile(r'//[^\n]*|/\*.*?\*/|"(?:\\.|[^"\\\n])*"|\'(?:\\.|[^\'\\\n])+\'', re.S)
_INCLUDE = re.compile(r'(?m)^[ \t]*#[ \t]*include[ \t]*([<"])([^>"\n]+)[>"]')
_KEYWORDS = {"if", "for", "while", "switch", "catch", "return", "sizeof", "defined", "static_cast",
             "reinterpret_cast", "const_cast", "dynamic_cast", "decltype", "alignof", "throw", "new",
             "delete", "else", "do", "case", "typeof", "noexcept", "static_assert", "assert", "alignas"}


def mask_c(text: str) -> tuple[str, list[tuple[int, str]]]:
    out, strs, last = [], [], 0
    for m in _TOKEN.finditer(text):
        tok = m.group(0)
        out.append(text[last:m.start()])
        out.append(re.sub(r"[^\n]", " ", tok))
        if tok.startswith('"'):
            strs.append((m.start(), tok[1:-1]))
        last = m.end()
    out.append(text[last:])
    return "".join(out), strs


def decode_jni(symbol: str) -> tuple[str, str] | None:
    """Java_com_x_Cls_method[__sig] -> ('com.x.Cls', 'method')."""
    if not symbol.startswith("Java_"):
        return None
    body = symbol[5:]
    if "__" in body:
        body = body.split("__", 1)[0]
    body = body.replace("_1", "\x00")
    body = re.sub(r"_0([0-9a-fA-F]{4})", lambda m: chr(int(m.group(1), 16)), body)
    body = body.replace("_2", ";").replace("_3", "[")
    body = body.replace("_", ".").replace("\x00", "_")
    if "." not in body:
        return None
    cls, meth = body.rsplit(".", 1)
    return cls.replace("$", "$"), meth


def jni_mangle(class_fqn: str, method: str) -> str:
    def esc(s: str) -> str:
        return (s.replace("_", "_1").replace(";", "_2").replace("[", "_3")
                 .replace("$", "_00024").replace(".", "_"))
    return "Java_" + esc(class_fqn) + "_" + esc(method)


def extract(path: str, text: str, vendored: bool = False) -> dict:
    res = {"file": path, "language": "cpp", "method": METHOD, "line_count": text.count("\n") + 1,
           "includes": [], "functions": [], "jni_exports": [], "jni_onload": None,
           "register_natives": [], "native_tables": [], "jni_callbacks": [], "load_library": [],
           "skipped": vendored, "warnings": []}
    masked, strs = mask_c(text)
    line_starts = [0] + [m.end() for m in re.finditer("\n", masked)]

    def line_of(p: int) -> int:
        return bisect_right(line_starts, p)

    # the directive is located on the masked text (so commented-out includes are ignored); the path is read
    # from the original text because masking blanks quoted strings
    for m in re.finditer(r"(?m)^[ \t]*#[ \t]*include\b", masked):
        orig = re.compile(r'[ \t]*([<"])([^>"\n]+)[>"]').match(text, m.end())
        if orig:
            res["includes"].append({"target": orig.group(2).strip(), "system": orig.group(1) == "<",
                                    "line": line_of(m.start())})
    if vendored:
        return res

    # bracket matching
    pm: dict[int, int] = {}
    bm: dict[int, int] = {}
    ps, bs = [], []
    eff_depth: list[tuple[int, int]] = []   # (position, depth after char) for {,}
    depth = 0
    ns_stack: list[bool] = []
    for m in re.finditer(r"[(){}]", masked):
        c, i = m.group(0), m.start()
        if c == "(":
            ps.append(i)
        elif c == ")":
            if ps:
                o = ps.pop()
                pm[o] = i
                pm[i] = o
        elif c == "{":
            bs.append(i)
            neutral = bool(re.search(r"(?:\bnamespace[ \t]*[\w:]*|\bextern[ \t]*)[ \t\n]*$", masked[max(0, i - 60):i]))
            ns_stack.append(neutral)
            if not neutral:
                depth += 1
            eff_depth.append((i, depth))
        else:
            if bs:
                o = bs.pop()
                bm[o] = i
                bm[i] = o
            neutral = ns_stack.pop() if ns_stack else False
            if not neutral:
                depth -= 1
            eff_depth.append((i, depth))
    positions = [p for p, _ in eff_depth]

    def depth_at(pos: int) -> int:
        k = bisect_right(positions, pos) - 1
        return eff_depth[k][1] if k >= 0 else 0

    # function definitions at effective depth 0
    fn_re = re.compile(r"(?<![\w:~])((?:[A-Za-z_]\w*::)*~?[A-Za-z_]\w*)[ \t\n]*\(")
    taken_until = 0
    for m in fn_re.finditer(masked):
        s = m.start(1)
        if s < taken_until:
            continue
        name = m.group(1)
        if name.split("::")[-1] in _KEYWORDS or depth_at(s) != 0:
            continue
        op = m.end() - 1
        while masked[op] != "(":
            op -= 1
        if op not in pm:
            continue
        j = pm[op] + 1
        # skip qualifiers / trailing return / initialiser list up to '{' or ';'
        k = j
        n = len(masked)
        while k < n and masked[k] not in "{;":
            if masked[k] == "(" and k in pm:
                k = pm[k] + 1
                continue
            if masked[k] == "=" and masked[k + 1:k + 2] != "=":
                # `= default;` / `= delete;` / `= 0;`
                k = n
                break
            k += 1
        if k >= n or masked[k] != "{" or k not in bm:
            continue
        # statement must start a declaration: previous significant char should not be an operator or '('
        pre = masked[max(0, s - 120):s].rstrip()
        if pre.endswith(("=", "(", ",", ".", "->", "return", "&&", "||", "+", "-")):
            continue
        end = bm[k]
        taken_until = end
        fn = {"name": name, "start_line": line_of(s), "end_line": line_of(end), "body": [k, end]}
        res["functions"].append(fn)

    # per-function content
    for fn in res["functions"]:
        b0, b1 = fn.pop("body")
        seg = masked[b0:b1]
        calls = {}
        for m in re.finditer(r"(?<![\w:.>])((?:[A-Za-z_]\w*::)*[A-Za-z_]\w*)[ \t]*\(", seg):
            nm = m.group(1)
            if nm.split("::")[-1] in _KEYWORDS:
                continue
            calls.setdefault(nm, line_of(b0 + m.start(1)))
        fn["calls"] = [{"name": k, "line": v} for k, v in sorted(calls.items(), key=lambda t: (t[1], t[0]))]
        fn["loc"] = sum(1 for ln in range(fn["start_line"], fn["end_line"] + 1)
                        if masked[line_starts[ln - 1]:(line_starts[ln] if ln < len(line_starts) else len(masked))].strip())
        fn["complexity"] = 1 + len(re.findall(r"\b(?:if|for|while|case|catch)\b", seg)) + seg.count("&&") + seg.count("||") + seg.count("?")
        fn["_range"] = (b0, b1)

    # JNI exports
    for fn in res["functions"]:
        short = fn["name"].split("::")[-1]
        if short.startswith("Java_"):
            dec = decode_jni(short)
            res["jni_exports"].append({"symbol": short, "class": dec[0] if dec else "", "method": dec[1] if dec else "",
                                       "start_line": fn["start_line"], "end_line": fn["end_line"]})
        if short == "JNI_OnLoad":
            res["jni_onload"] = {"start_line": fn["start_line"], "end_line": fn["end_line"]}

    # RegisterNatives + JNINativeMethod tables
    for m in re.finditer(r"\bRegisterNatives\b", masked):
        res["register_natives"].append({"line": line_of(m.start())})
    for m in re.finditer(r'\{\s*"([A-Za-z_]\w*)"\s*,\s*"(\([^"]*\)[^"]*)"\s*,\s*\(?\s*(?:void\s*\*\s*\)?\s*)?&?\s*([A-Za-z_][\w:]*)\s*\}', text):
        res["native_tables"].append({"name": m.group(1), "sig": m.group(2), "impl": m.group(3),
                                     "line": text.count("\n", 0, m.start()) + 1})

    # callbacks (reflection-style JNI lookups). Work on original text for string values.
    cls_vars: dict[str, list[str]] = {}
    for m in re.finditer(r'(\w+)\s*=\s*(?:\(\s*jclass\s*\)\s*)?(?:\w+\s*->\s*|\w+\.)?FindClass\s*\(\s*"([^"]+)"\s*\)', text):
        cls_vars.setdefault(m.group(1), []).append(m.group(2))
    for m in re.finditer(r'(\w+)\s*=\s*(?:\w+\s*->\s*)?NewGlobalRef\s*\(\s*(\w+)\s*\)', text):
        if m.group(2) in cls_vars:
            cls_vars.setdefault(m.group(1), []).extend(cls_vars[m.group(2)])
    for m in re.finditer(r'FindClass\s*\(\s*"([^"]+)"\s*\)', text):
        res["jni_callbacks"].append({"kind": "FindClass", "class": m.group(1), "line": text.count("\n", 0, m.start()) + 1})
    pat = re.compile(r'(Get(?:Static)?(?:Method|Field)ID)\s*\(\s*([^,]+?)\s*,\s*("([^"]*)"|[^,]+?)\s*,\s*("([^"]*)"|[^)]+?)\s*\)')
    for m in pat.finditer(text):
        recv = m.group(2).strip()
        name_lit = m.group(4)
        sig_lit = m.group(6)
        line = text.count("\n", 0, m.start()) + 1
        classes = sorted(set(cls_vars.get(recv, [])))
        res["jni_callbacks"].append({"kind": m.group(1), "recv": recv, "name": name_lit, "sig": sig_lit,
                                     "name_literal": name_lit is not None, "classes": classes, "line": line})
    for fn in res["functions"]:
        fn.pop("_range", None)
    return res
