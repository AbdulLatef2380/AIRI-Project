"""Built-in lexical Kotlin extractor.

WHY THIS EXISTS
    The task prefers Graphify (AST extraction). It is not installed here and
    must not be installed automatically, so this module is the documented
    FALLBACK. It is a comment/string-aware lexical scanner with brace matching.
    It is NOT a compiler front-end: no type inference, no overload resolution,
    no extension-function or implicit-receiver resolution. Everything derived
    from it is labelled accordingly (method="kotlin-lexical") and name-based
    call resolution is never presented as STATIC_EXACT unless the declaration
    site is unambiguous (see normalize.py).

Output is a plain JSON-serialisable dict per file so it can be cached.
"""
from __future__ import annotations

import re
import zlib
from bisect import bisect_right

METHOD = "kotlin-lexical"

TYPE_KW = ("class", "interface", "object")
MODS = (
    "public|private|protected|internal|abstract|open|final|sealed|data|enum|annotation|inner|"
    "value|inline|fun|companion|expect|actual|const|lateinit|override|suspend|tailrec|operator|"
    "infix|external|vararg|noinline|crossinline|reified"
)
_MODS_RE = rf"(?:(?:{MODS})[ \t]+)*"
TYPE_DECL_RE = re.compile(
    rf"(?m)(?:^|(?<=[{{;]))[ \t]*(?P<mods>{_MODS_RE})(?P<kw>class|interface|object)[ \t]+(?P<name>[A-Za-z_]\w*)")
COMPANION_RE = re.compile(rf"(?m)(?:^|(?<=[{{;]))[ \t]*(?P<mods>{_MODS_RE})companion[ \t]+object(?:[ \t]+(?P<name>[A-Za-z_]\w*))?")
FUN_RE = re.compile(rf"(?m)(?:^|(?<=[{{;]))[ \t]*(?P<mods>{_MODS_RE})fun(?![ \t]+interface\b)[ \t]+")
PROP_RE = re.compile(
    rf"(?m)(?:^|(?<=[{{;]))[ \t]*(?P<mods>{_MODS_RE})(?P<kw>val|var)[ \t]+(?:<[^>\n]*>[ \t]*)?(?P<name>[A-Za-z_]\w*)")
TYPEALIAS_RE = re.compile(rf"(?m)(?:^|(?<=[{{;]))[ \t]*(?P<mods>{_MODS_RE})typealias[ \t]+(?P<name>[A-Za-z_]\w*)")
PKG_RE = re.compile(r"(?m)^[ \t]*package[ \t]+([\w.]+)")
IMPORT_RE = re.compile(r"(?m)^[ \t]*import[ \t]+([\w.]*\w(?:\.\*)?)(?:[ \t]+as[ \t]+(\w+))?")
ANNOT_RE = re.compile(r"@(?:[A-Za-z_]\w*:)?([A-Za-z_][\w.]*)")
CALL_NAME_RE = re.compile(r"(?<![\w$])([A-Za-z_]\w*)[ \t]*(?:<[^<>()\n]*(?:<[^<>()\n]*>[^<>()\n]*)*>)?[ \t]*\(")
TRAILING_LAMBDA_OP_RE = re.compile(
    r"(?<![\w$])([A-Za-z_]\w*(?:[ \t]*(?:\?|!!)?\.[ \t]*[A-Za-z_]\w*)*)[ \t]*(?:\?|!!)?\.[ \t]*"
    r"(update|collect|collectLatest|onEach|updateAndGet|getAndUpdate)[ \t]*\{")
VALUE_ASSIGN_RE = re.compile(
    r"(?<![\w$])([A-Za-z_]\w*(?:[ \t]*(?:\?|!!)?\.[ \t]*[A-Za-z_]\w*)*)[ \t]*\.[ \t]*value[ \t]*=(?!=)")
CALLABLE_REF_RE = re.compile(r"(?<![\w$])([A-Z]\w*|this)::([A-Za-z_]\w*)")
UPPER_TOKEN_RE = re.compile(r"(?<![\w$.])([A-Z]\w*)")
TYPE_TOKEN_RE = re.compile(r"(?<![\w$])([A-Z]\w*)")
QUAL_UPPER_RE = re.compile(r"(?<![\w$.])([A-Z]\w*)[ \t]*\.[ \t]*([A-Za-z_]\w*)")
CHAIN_BACK_RE = re.compile(
    r"((?:[A-Za-z_]\w*[ \t]*(?:\?|!!)?[ \t]*\.[ \t]*)*[A-Za-z_]\w*)[ \t]*(?:\?|!!)?[ \t]*\.[ \t]*$")
DECL_PREFIX_RE = re.compile(
    r"\b(?:fun|class|object|interface|constructor|typealias)[ \t]*(?:<[^>\n]*>[ \t]*)?(?:[\w.<>?, *]+\.)?$")
LOCAL_VAR_RE = re.compile(
    r"\b(?:val|var)[ \t]+(?P<n>[a-z_]\w*)[ \t]*(?::[ \t]*(?P<t>[A-Za-z_][\w.]*)(?:<[^=\n]*?>)?\??)?"
    r"[ \t]*(?:=[ \t]*(?:(?P<c>[A-Z]\w*)(?:<[^()\n]*>)?[ \t]*\())?")
WHEN_RE = re.compile(r"\bwhen\b")
KEYWORDS_NOT_CALLS = {
    "if", "for", "while", "when", "catch", "return", "switch", "throw", "try", "else", "do", "fun",
    "class", "object", "interface", "constructor", "init", "super", "this", "typeof", "in", "is",
    "as", "get", "set", "by", "where", "with", "import", "package", "val", "var",
}
FLOW_INIT_RE = re.compile(
    r"\b(MutableStateFlow|MutableSharedFlow|MutableLiveData|BroadcastChannel|Channel|callbackFlow|"
    r"channelFlow|ConflatedBroadcastChannel|stateIn|shareIn)\b")
FLOW_TYPE_RE = re.compile(r"\b(StateFlow|SharedFlow|Flow|LiveData|MutableStateFlow|MutableSharedFlow|"
                          r"MutableLiveData|Channel|ReceiveChannel|SendChannel)\b")
STR_VALUE_OK = re.compile(r"^[\w./:#@$%\-{}* ]{2,120}$")

DEC_KEYWORDS = {
    "if", "else", "for", "while", "do", "when", "try", "catch", "finally", "return", "throw", "break",
    "continue", "val", "var", "fun", "class", "object", "interface", "null", "true", "false", "in", "is",
    "as", "this", "super", "override", "private", "public", "protected", "internal", "suspend", "inline",
    "data", "sealed", "enum", "companion", "by", "where", "import", "package", "typealias", "const",
    "lateinit", "open", "abstract", "final", "operator", "infix", "it",
}

_TOKEN_RE = re.compile(r"[A-Za-z_]\w*|\d[\w.]*|->|\?:|&&|\|\||[^\s\w]")


# ----------------------------------------------------------------------------
# masking: blank comments and string contents, keep offsets and newlines
# ----------------------------------------------------------------------------
_MASK_START = re.compile(r'//[^\n]*|/\*|"""|"|\'')


def _blank(s: str) -> str:
    return re.sub(r"[^\n]", " ", s)


def _skip_string(text: str, i: int, n: int) -> int:
    """text[i] == '"' (opening, not triple). Return index after the closing quote."""
    j = i + 1
    while j < n:
        c = text[j]
        if c == "\\":
            j += 2
            continue
        if c == '"':
            return j + 1
        if c == "\n":
            return j  # unterminated: stop at newline, never run away
        if c == "$" and j + 1 < n and text[j + 1] == "{":
            depth = 1
            j += 2
            while j < n and depth:
                d = text[j]
                if d == "{":
                    depth += 1
                elif d == "}":
                    depth -= 1
                elif d == '"':
                    j = _skip_string(text, j, n)
                    continue
                j += 1
            continue
        j += 1
    return n


def mask(text: str) -> tuple[str, list[tuple[int, str]]]:
    """Return (masked_text, string_literals[(offset, value)]). Same length as input."""
    out: list[str] = []
    strings: list[tuple[int, str]] = []
    n = len(text)
    last = 0
    pos = 0
    while True:
        m = _MASK_START.search(text, pos)
        if not m:
            break
        s = m.start()
        tok = m.group(0)
        if tok.startswith("//"):
            e = m.end()
        elif tok == "/*":
            depth, j = 1, m.end()
            while j < n and depth:
                a = text.find("/*", j)
                b = text.find("*/", j)
                if b == -1:
                    j = n
                    break
                if a != -1 and a < b:
                    depth += 1
                    j = a + 2
                else:
                    depth -= 1
                    j = b + 2
            e = j
        elif tok == '"""':
            end = text.find('"""', m.end())
            e = n if end == -1 else end + 3
            while e < n and text[e] == '"':
                e += 1
            strings.append((s, text[s + 3:max(s + 3, e - 3)]))
        elif tok == '"':
            e = _skip_string(text, s, n)
            strings.append((s, text[s + 1:max(s + 1, e - 1)]))
        else:  # char literal
            cm = re.compile(r"'(?:\\.[^'\n]{0,8}|[^'\\\n])'").match(text, s)
            if not cm:
                pos = s + 1
                continue
            e = cm.end()
        out.append(text[last:s])
        out.append(_blank(text[s:e]))
        last = e
        pos = e
    out.append(text[last:])
    return "".join(out), strings


# ----------------------------------------------------------------------------
# helpers on masked text
# ----------------------------------------------------------------------------
class _Ctx:
    def __init__(self, text: str):
        self.text = text
        self.masked, self.str_lits = mask(text)
        self.n = len(self.masked)
        self.line_starts = [0]
        for m in re.finditer("\n", self.masked):
            self.line_starts.append(m.end())
        self.pmatch: dict[int, int] = {}
        self.bmatch: dict[int, int] = {}
        self._match_brackets()
        # annotations are blanked in `code` so they are never mistaken for calls/decls
        self.annotations: list[dict] = []
        self.code = self._strip_annotations()
        self.depth_at_line = self._depths()
        self._bpos: list[int] = []
        self._bdep: list[int] = []
        d = 0
        for m in re.finditer(r"[{}]", self.code):
            d = max(0, d + (1 if m.group(0) == "{" else -1))
            self._bpos.append(m.start())
            self._bdep.append(d)

    def line_of(self, pos: int) -> int:
        return bisect_right(self.line_starts, pos)

    def _match_brackets(self) -> None:
        ps: list[int] = []
        bs: list[int] = []
        ss: list[int] = []
        for m in re.finditer(r"[(){}\[\]]", self.masked):
            c = m.group(0)
            i = m.start()
            if c == "(":
                ps.append(i)
            elif c == ")":
                if ps:
                    o = ps.pop()
                    self.pmatch[o] = i
                    self.pmatch[i] = o
            elif c == "{":
                bs.append(i)
            elif c == "}":
                if bs:
                    o = bs.pop()
                    self.bmatch[o] = i
                    self.bmatch[i] = o

    def _strip_annotations(self) -> str:
        m_ = self.masked
        out = list(m_)
        for m in re.finditer(r"(?<![\w@])@(?:[A-Za-z_]\w*:)?[A-Za-z_][\w.]*", m_):
            end = m.end()
            k = end
            while k < self.n and m_[k] in " \t":
                k += 1
            args_raw = ""
            if k < self.n and m_[k] == "(" and k in self.pmatch:
                close = self.pmatch[k]
                args_raw = self.text[k + 1:close]
                end = close + 1
            name = ANNOT_RE.match(m_, m.start()).group(1)
            self.annotations.append({"name": name, "start": m.start(), "end": end, "args": args_raw[:600],
                                     "line": self.line_of(m.start())})
            for i in range(m.start(), end):
                if out[i] != "\n":
                    out[i] = " "
        return "".join(out)

    def _depths(self) -> list[int]:
        depths = []
        d = 0
        code = self.code
        for i, ls in enumerate(self.line_starts):
            depths.append(d)
            le = self.line_starts[i + 1] if i + 1 < len(self.line_starts) else self.n
            seg = code[ls:le]
            d += seg.count("{") - seg.count("}")
            if d < 0:
                d = 0
        return depths

    def depth_at_pos(self, pos: int) -> int:
        """Brace depth in effect just before `pos` (supports several declarations on one line)."""
        from bisect import bisect_left
        k = bisect_left(self._bpos, pos) - 1
        return self._bdep[k] if k >= 0 else 0

    def depth_of_line(self, line: int) -> int:
        return self.depth_at_line[line - 1] if 0 < line <= len(self.depth_at_line) else 0


def _skip_angle(code: str, i: int) -> int:
    """code[i] == '<' -> index after matching '>' (handles '->')."""
    depth = 0
    n = len(code)
    j = i
    while j < n:
        c = code[j]
        if c == "-" and j + 1 < n and code[j + 1] == ">":
            j += 2
            continue
        if c == "<":
            depth += 1
        elif c == ">":
            depth -= 1
            if depth == 0:
                return j + 1
        elif c == "\n" and depth <= 0:
            return i
        j += 1
    return i


def _split_top(s: str) -> list[str]:
    parts, depth, cur = [], 0, []
    i, n = 0, len(s)
    while i < n:
        c = s[i]
        if c == "-" and i + 1 < n and s[i + 1] == ">":
            cur.append("->")
            i += 2
            continue
        if c in "(<[{":
            depth += 1
        elif c in ")>]}":
            depth -= 1
        if c == "," and depth == 0:
            parts.append("".join(cur))
            cur = []
        else:
            cur.append(c)
        i += 1
    if "".join(cur).strip():
        parts.append("".join(cur))
    return parts


_PARAM_RE = re.compile(
    r"^\s*(?:(?:vararg|noinline|crossinline|private|public|protected|internal|override|open|final)\s+)*"
    r"(?:(?P<vv>val|var)\s+)?(?P<n>[A-Za-z_]\w*)\s*:\s*(?P<t>.+?)\s*(?:=.*)?$", re.S)


def _simple_type(t: str) -> str:
    """'com.x.Foo<Bar>?' -> 'com.x.Foo'; function types and others -> ''."""
    t = t.strip()
    if t.startswith("("):
        return ""
    t = re.sub(r"<.*", "", t, flags=re.S).strip().rstrip("?").strip()
    return t if re.fullmatch(r"[A-Za-z_][\w.]*", t) else ""


def parse_params(s: str) -> list[dict]:
    out = []
    for seg in _split_top(s):
        m = _PARAM_RE.match(seg.strip().replace("\n", " "))
        if m:
            out.append({"name": m.group("n"), "type": _simple_type(m.group("t")),
                        "prop": bool(m.group("vv"))})
    return out


def _expr_end(ctx: _Ctx, j: int) -> int:
    """From j (start of an initializer/expression body) find the end offset of the statement."""
    code, n = ctx.code, ctx.n
    depth = 0
    while j < n:
        c = code[j]
        if c in "({[":
            if c in "({" and j in (ctx.pmatch if c == "(" else ctx.bmatch):
                j = (ctx.pmatch if c == "(" else ctx.bmatch)[j] + 1
                continue
            depth += 1
        elif c in ")}]":
            if depth == 0:
                return j
            depth -= 1
        elif c == "\n" and depth == 0:
            k = j + 1
            while k < n and code[k] in " \t\n":
                k += 1
            nxt = code[k:k + 12]
            prev = code[max(0, j - 3):j].rstrip()
            if (nxt.startswith((".", "?.", "?:", "&&", "||", "->", "+ ", "* ", "/ ", "% ", "= ", "== ", "!= ",
                                "get(", "set(", "get ", "set ", "private set", "by ", "else", "as ", "as?", ")",
                                "]", "}"))
                    or prev.endswith((",", "(", "[", "{", "=", "+", "-", "*", "/", "&&", "||", "?:", ".", "->"))):
                j = k
                continue
            return j
        j += 1
    return n


def _find_body(ctx: _Ctx, i: int, is_fun: bool) -> tuple[str, int]:
    """Scan a declaration header from i; return ('brace'|'expr'|'none', index)."""
    code, n = ctx.code, ctx.n
    j = i
    while j < n:
        c = code[j]
        if c == "{":
            return "brace", j
        if c == "(":
            if j in ctx.pmatch:
                j = ctx.pmatch[j] + 1
                continue
        if c == "<":
            k = _skip_angle(code, j)
            if k > j:
                j = k
                continue
        if c == "=" and is_fun and not code.startswith("==", j):
            return "expr", j + 1
        if c == "\n":
            k = j + 1
            while k < n and code[k] in " \t\n":
                k += 1
            nxt = code[k:k + 8]
            prev = code[max(0, j - 2):j].rstrip()
            if prev.endswith((":", ",", "(", "=")) or nxt.startswith((":", ",", "where", "{", "=", "by ")):
                j = k
                continue
            return "none", j
        j += 1
    return "none", n


def _supertypes(ctx: _Ctx, params_end: int, body_start: int) -> list[dict]:
    header = ctx.code[params_end:body_start]
    # drop leading 'constructor(...)' if present
    h = header.lstrip()
    if h.startswith("constructor"):
        k = header.find("(")
        if k != -1 and (params_end + k) in ctx.pmatch:
            header = ctx.code[ctx.pmatch[params_end + k] + 1:body_start]
    m = re.match(r"\s*:", header)
    if not m:
        return []
    out = []
    base = params_end + (len(ctx.code[params_end:body_start]) - len(header))
    body = header[m.end():]
    body = re.sub(r"\bwhere\b.*", "", body, flags=re.S)
    for seg in _split_top(body):
        s = seg.strip().replace("\n", " ")
        mm = re.match(r"([A-Za-z_][\w.]*)", s)
        if not mm:
            continue
        name = mm.group(1)
        rest = s[mm.end():].lstrip()
        if rest.startswith("<"):
            k = _skip_angle(rest, 0)
            rest = rest[k:].lstrip() if k else rest
        out.append({"name": name, "call": rest.startswith("("), "line": ctx.line_of(base)})
    return out


def _annotations_for(ctx: _Ctx, decl_start: int) -> list[dict]:
    """Annotations immediately preceding decl_start (only whitespace in between)."""
    res = []
    ann = ctx.annotations
    # binary-ish search: annotations are in textual order
    idx = bisect_right([a["start"] for a in ann], decl_start) - 1
    cur = decl_start
    while idx >= 0:
        a = ann[idx]
        if a["end"] <= cur and ctx.code[a["end"]:cur].strip() == "":
            res.append(a)
            cur = a["start"]
            idx -= 1
        else:
            break
    return list(reversed(res))


def _count_when_branches(ctx: _Ctx, s: int, e: int) -> int:
    total = 0
    code = ctx.code
    for m in WHEN_RE.finditer(code, s, e):
        k = m.end()
        while k < e and code[k] in " \t\n":
            k += 1
        if k < e and code[k] == "(" and k in ctx.pmatch:
            k = ctx.pmatch[k] + 1
            while k < e and code[k] in " \t\n":
                k += 1
        if k < e and code[k] == "{" and k in ctx.bmatch:
            end = ctx.bmatch[k]
            depth = 0
            paren = 0
            i = k
            while i < end:
                c = code[i]
                if c == "{":
                    depth += 1
                elif c == "}":
                    depth -= 1
                elif c == "(":
                    paren += 1
                elif c == ")":
                    paren -= 1
                elif c == "-" and code[i + 1:i + 2] == ">" and depth == 1 and paren == 0:
                    total += 1
                    i += 1
                i += 1
    return total


def _complexity(ctx: _Ctx, s: int, e: int) -> int:
    seg = ctx.code[s:e]
    c = 1
    c += len(re.findall(r"\b(?:if|for|while|catch)\b", seg))
    c += seg.count("&&") + seg.count("||") + seg.count("?:")
    c += _count_when_branches(ctx, s, e)
    return c


def _loc(ctx: _Ctx, start_line: int, end_line: int) -> int:
    n = 0
    for ln in range(start_line, end_line + 1):
        s = ctx.line_starts[ln - 1]
        e = ctx.line_starts[ln] if ln < len(ctx.line_starts) else ctx.n
        if ctx.code[s:e].strip():
            n += 1
    return n


def _max_depth(ctx: _Ctx, start_line: int, end_line: int) -> int:
    base = ctx.depth_of_line(start_line)
    mx = 0
    for ln in range(start_line, end_line + 1):
        s = ctx.line_starts[ln - 1]
        e = ctx.line_starts[ln] if ln < len(ctx.line_starts) else ctx.n
        seg = ctx.code[s:e]
        d = ctx.depth_of_line(ln) - base
        # include braces opened on this line
        mx = max(mx, d + max(0, seg.count("{") - seg.count("}")))
    return max(0, mx - 1)


def _fingerprints(ctx: _Ctx, s: int, e: int, k: int = 10, w: int = 6) -> tuple[int, list[int], int]:
    toks = []
    for m in _TOKEN_RE.finditer(ctx.code, s, e):
        t = m.group(0)
        if t[0].isalpha() or t[0] == "_":
            toks.append(t if t in DEC_KEYWORDS else "I")
        elif t[0].isdigit():
            toks.append("N")
        else:
            toks.append(t)
    n = len(toks)
    if n < k + w:
        return n, [], 0
    hashes = [zlib.crc32(" ".join(toks[i:i + k]).encode()) for i in range(n - k + 1)]
    fps = set()
    for i in range(len(hashes) - w + 1):
        win = hashes[i:i + w]
        fps.add(min(win))
    whole = zlib.crc32(" ".join(toks).encode())
    return n, sorted(fps), whole


# ----------------------------------------------------------------------------
# main entry
# ----------------------------------------------------------------------------
def extract(path: str, text: str) -> dict:
    ctx = _Ctx(text)
    code = ctx.code
    lines_total = len(ctx.line_starts)
    res: dict = {"file": path, "language": "kotlin", "method": METHOD, "line_count": lines_total,
                 "package": "", "imports": [], "decls": [], "calls": [], "refs": [], "types_used": [],
                 "strings": [], "ext_imports": [], "warnings": []}

    m = PKG_RE.search(code)
    res["package"] = m.group(1) if m else ""
    for m in IMPORT_RE.finditer(code):
        fq = m.group(1)
        res["imports"].append({"fqn": fq[:-2] if fq.endswith(".*") else fq, "wildcard": fq.endswith(".*"),
                               "alias": m.group(2), "line": ctx.line_of(m.start())})

    decls: list[dict] = []

    def add_decl(d: dict) -> None:
        d["idx"] = len(decls)
        decls.append(d)

    # ---- type declarations ----
    for m in TYPE_DECL_RE.finditer(code):
        mods = m.group("mods").split()
        kw = m.group("kw")
        kind = {"class": "class", "interface": "interface", "object": "object"}[kw]
        if "enum" in mods and kw == "class":
            kind = "enum"
        if "annotation" in mods and kw == "class":
            kind = "annotation"
        name_end = m.end()
        start = m.start("mods") if m.group("mods") else m.start("kw")
        d = _type_decl(ctx, kind, m.group("name"), name_end, start, mods)
        add_decl(d)
    for m in COMPANION_RE.finditer(code):
        mods = m.group("mods").split()
        name = m.group("name") or "Companion"
        start = m.start("mods") if m.group("mods") else m.start()
        d = _type_decl(ctx, "object", name, m.end(), start, mods + ["companion"])
        add_decl(d)
    for m in TYPEALIAS_RE.finditer(code):
        ln = ctx.line_of(m.start())
        add_decl({"kind": "typealias", "name": m.group("name"), "start_pos": m.start(), "end_pos": m.end(),
                  "body_start": -1, "start": ln, "end": ln, "mods": m.group("mods").split(), "supertypes": [],
                  "params": [], "annotations": [], "loc": 1})

    # ---- functions ----
    for m in FUN_RE.finditer(code):
        j = m.end()
        if code.startswith("<", j):
            k = _skip_angle(code, j)
            j = k if k > j else j
            while j < ctx.n and code[j] in " \t":
                j += 1
        # head up to '(' at depth 0
        k = j
        angle = 0
        while k < ctx.n and code[k] != "(" and code[k] != "\n":
            if code[k] == "<":
                nk = _skip_angle(code, k)
                k = nk if nk > k else k + 1
                continue
            k += 1
        if k >= ctx.n or code[k] != "(":
            continue
        head = code[j:k].strip()
        head = re.sub(r"<.*?>\s*$", "", head)
        mm = re.search(r"(`[^`]+`|[A-Za-z_]\w*)\s*$", head)
        if not mm:
            continue
        name = mm.group(1).strip("`")
        recv = head[:mm.start()].rstrip(". \t")
        recv = _simple_type(recv) if recv else ""
        close = ctx.pmatch.get(k, -1)
        if close == -1:
            continue
        params = parse_params(code[k + 1:close])
        kind_b, bi = _find_body(ctx, close + 1, True)
        ret = ""
        rm = re.match(r"\s*:\s*([^={\n]+)", code[close + 1:close + 200])
        if rm:
            ret = _simple_type(rm.group(1))
        start = m.start("mods") if m.group("mods") else m.start()
        sl = ctx.line_of(start)
        if kind_b == "brace":
            body_start, end_pos = bi, ctx.bmatch.get(bi, ctx.n - 1)
        elif kind_b == "expr":
            body_start, end_pos = bi, _expr_end(ctx, bi)
        else:
            body_start, end_pos = -1, close
        mods = m.group("mods").split()
        el = ctx.line_of(max(start, end_pos))
        add_decl({"kind": "function", "name": name, "start_pos": start, "end_pos": end_pos,
                  "body_start": body_start, "start": sl, "end": el, "mods": mods, "supertypes": [],
                  "params": params, "ret": ret, "recv": recv, "has_body": kind_b != "none",
                  "annotations": [], "name_pos": k})

    # ---- properties (member / top-level only; filtered below by depth) ----
    for m in PROP_RE.finditer(code):
        name = m.group("name")
        j = m.end()
        # skip receiver property ext (val Foo.bar) -> name is the receiver; handle
        if code[j:j + 1] == ".":
            mm = re.match(r"\.\s*([A-Za-z_]\w*)", code[j:])
            if mm:
                name = mm.group(1)
                j += mm.end()
        rest_end = _expr_end(ctx, j)
        header_txt = code[j:min(rest_end, j + 400)]
        tm = re.match(r"\s*:\s*([^=\n]+?)\s*(?:=|by\b|$|\n)", code[j:j + 300])
        ptype = _simple_type(tm.group(1)) if tm else ""
        init = code[j:rest_end]
        ctor = ""
        cm = re.search(r"(?:=|\bby\b(?:\s+lazy\s*\{)?)\s*(?:\{\s*)?([A-Z]\w*)\s*(?:<[^()\n]*>)?\s*\(", init)
        if cm:
            ctor = cm.group(1)
        flow = FLOW_INIT_RE.search(init)
        ftype = FLOW_TYPE_RE.search(ptype or "") or FLOW_TYPE_RE.search(code[j:j + 200].split("=")[0])
        start = m.start("mods") if m.group("mods") else m.start()
        sl = ctx.line_of(start)
        add_decl({"kind": "property", "name": name, "start_pos": start, "end_pos": rest_end,
                  "body_start": -1, "start": sl, "end": ctx.line_of(max(start, rest_end - 1)),
                  "mods": m.group("mods").split(), "supertypes": [], "params": [], "ptype": ptype,
                  "ctor": ctor, "var": m.group("kw") == "var",
                  "flow": (flow.group(1) if flow else (ftype.group(1) if ftype else "")),
                  "annotations": []})

    decls.sort(key=lambda d: (d["start_pos"], d["kind"] != "class"))
    for i, d in enumerate(decls):
        d["idx"] = i
        d["depth"] = ctx.depth_at_pos(d["start_pos"])
        d["annotations"] = [{"name": a["name"], "args": a["args"], "line": a["line"]}
                            for a in _annotations_for(ctx, d["start_pos"])]

    # ---- parent / locality ----
    stack: list[dict] = []
    keep: list[dict] = []
    for d in decls:
        while stack and stack[-1]["end_pos"] < d["start_pos"]:
            stack.pop()
        parent = None
        for cand in reversed(stack):
            if cand["body_start"] != -1 and cand["body_start"] < d["start_pos"] <= cand["end_pos"]:
                parent = cand
                break
        d["parent"] = parent["idx"] if parent else None
        local = False
        if parent is not None:
            if parent["kind"] in ("function", "property"):
                local = True
            elif d["depth"] != parent["depth"] + 1:
                local = True            # inside init{}, lambda, nested block
            if parent["kind"] == "typealias":
                local = True
        elif d["depth"] != 0:
            local = True
        d["local"] = local
        stack.append(d)
    for d in decls:
        if d["kind"] == "property" and d["local"]:
            continue
        keep.append(d)
    # lambdas parameters and local declarations are excluded from nodes but remain code of the owner

    # container chains for naming
    by_idx = {d["idx"]: d for d in decls}
    for d in keep:
        chain = []
        p = d["parent"]
        while p is not None:
            pd = by_idx[p]
            if pd["kind"] in ("class", "interface", "object", "enum", "annotation"):
                chain.append(pd["name"])
            p = pd["parent"]
        d["nest"] = list(reversed(chain))
        # a function/property whose nearest type parent is a local type is dropped
    keep = [d for d in keep if not (d["local"] and d["kind"] != "property")]
    # properties inside functions already excluded above (local); local types excluded by `local`

    # ---- per-declaration measures ----
    for d in keep:
        d["loc"] = _loc(ctx, d["start"], d["end"])
        if d["kind"] == "function" and d.get("has_body"):
            d["complexity"] = _complexity(ctx, d["body_start"], d["end_pos"])
            d["max_depth"] = _max_depth(ctx, d["start"], d["end"])
            n_tok, fps, whole = _fingerprints(ctx, d["body_start"], d["end_pos"])
            d["tokens"] = n_tok
            if fps:
                d["fps"] = fps
                d["fp_whole"] = whole
        elif d["kind"] in ("class", "interface", "object", "enum"):
            d["complexity"] = None

    # ---- ownership structure for call attribution ----
    # owners are kept functions/properties/types; innermost containing range wins.
    owner_ranges = sorted(((d["start_pos"], d["end_pos"], d["idx"]) for d in keep
                           if d["kind"] in ("function", "property", "class", "interface", "object", "enum",
                                            "annotation")),
                          key=lambda t: (t[0], -t[1]))
    starts = [r[0] for r in owner_ranges]

    def owner_of(pos: int) -> int | None:
        # ranges nest properly, so the first containing range found scanning
        # backwards from the greatest start <= pos is the innermost owner.
        i = bisect_right(starts, pos) - 1
        while i >= 0:
            s, e, idx = owner_ranges[i]
            if s <= pos <= e:
                return idx
            i -= 1
        return None

    # typed-name environment per owner chain: member props + ctor params + fn params + locals
    type_members: dict[int, dict[str, str]] = {}
    for d in keep:
        if d["kind"] in ("class", "interface", "object", "enum"):
            env = {}
            for p in d.get("params", []):
                if p["type"]:
                    env[p["name"]] = p["type"]
            type_members[d["idx"]] = env
    for d in keep:
        if d["kind"] == "property" and d["parent"] in type_members:
            t = d.get("ptype") or d.get("ctor")
            if t:
                type_members[d["parent"]][d["name"]] = t
        elif d["kind"] == "property" and d["parent"] is None:
            pass
    top_env = {d["name"]: (d.get("ptype") or d.get("ctor")) for d in keep
               if d["kind"] == "property" and d["parent"] is None and (d.get("ptype") or d.get("ctor"))}

    def env_for(owner_idx: int | None, fn_locals: dict[str, str]) -> dict[str, str]:
        env = dict(top_env)
        chain = []
        i = owner_idx
        while i is not None:
            chain.append(i)
            i = by_idx[i]["parent"]
        for i in reversed(chain):
            d = by_idx[i]
            if d["kind"] in ("class", "interface", "object", "enum"):
                env.update(type_members.get(i, {}))
            if d["kind"] == "function":
                for p in d.get("params", []):
                    if p["type"]:
                        env[p["name"]] = p["type"]
        env.update(fn_locals)
        return env

    def enclosing_type(owner_idx: int | None) -> tuple[int | None, str]:
        i = owner_idx
        while i is not None:
            d = by_idx[i]
            if d["kind"] in ("class", "interface", "object", "enum"):
                return i, ".".join(d.get("nest", []) + [d["name"]])
            i = d["parent"]
        return None, ""

    locals_cache: dict[int, dict[str, str]] = {}

    def locals_of(owner_idx: int | None) -> dict[str, str]:
        if owner_idx is None:
            return {}
        if owner_idx in locals_cache:
            return locals_cache[owner_idx]
        d = by_idx[owner_idx]
        env: dict[str, str] = {}
        if d["kind"] in ("function", "property"):
            s, e = d["start_pos"], d["end_pos"]
            for m in LOCAL_VAR_RE.finditer(code, s, e):
                t = m.group("t") or m.group("c")
                if t:
                    t = _simple_type(t)
                    if t:
                        env[m.group("n")] = t
        locals_cache[owner_idx] = env
        return env

    # ---- calls ----
    calls: list[dict] = []
    seen_call_pos: set[int] = set()
    import_spans = [(m.start(), m.end()) for m in IMPORT_RE.finditer(code)] + \
                   [(m.start(), m.end()) for m in PKG_RE.finditer(code)]

    def in_import(pos: int) -> bool:
        return any(s <= pos < e for s, e in import_spans)

    for m in CALL_NAME_RE.finditer(code):
        name = m.group(1)
        s = m.start(1)
        if name in KEYWORDS_NOT_CALLS or in_import(s):
            continue
        window = code[max(0, s - 90):s]
        if DECL_PREFIX_RE.search(window.rstrip()) and not re.search(r"\.[ \t]*$", window):
            continue
        if re.search(r"\b(?:fun|class|object|interface)[ \t]+(?:<[^>\n]*>[ \t]*)?(?:[\w.<>?, *]+\.)?$", window):
            continue
        qual, expr_recv = None, False
        bm = re.search(r"[ \t\n]*(\?|!!)?[ \t\n]*\.[ \t\n]*$", window)
        if bm:
            pre = window[:bm.start()] if bm else window
            if pre.rstrip().endswith((")", "]", "}", '"', ">")) and not re.search(r"[\w]$", pre.rstrip()):
                expr_recv = True
            else:
                cm = CHAIN_BACK_RE.search(window)
                if cm:
                    qual = re.sub(r"\s+|\?|!!", "", cm.group(1))
                else:
                    expr_recv = True
        own = owner_of(s)
        calls.append({"name": name, "q": qual, "expr_recv": expr_recv, "line": ctx.line_of(s),
                      "owner": own, "pos": s, "end_line": ctx.line_of(m.end())})
        seen_call_pos.add(s)
    for m in TRAILING_LAMBDA_OP_RE.finditer(code):
        s = m.start(2)
        own = owner_of(s)
        calls.append({"name": m.group(2), "q": re.sub(r"\s+|\?|!!", "", m.group(1)), "expr_recv": False,
                      "line": ctx.line_of(s), "owner": own, "pos": s, "end_line": ctx.line_of(s),
                      "lambda_op": True})
    for m in VALUE_ASSIGN_RE.finditer(code):
        s = m.start(1)
        own = owner_of(s)
        calls.append({"name": "value=", "q": re.sub(r"\s+|\?|!!", "", m.group(1)), "expr_recv": False,
                      "line": ctx.line_of(s), "owner": own, "pos": s, "end_line": ctx.line_of(s),
                      "assign": True})
    for m in CALLABLE_REF_RE.finditer(code):
        s = m.start()
        own = owner_of(s)
        calls.append({"name": m.group(2), "q": m.group(1), "expr_recv": False, "line": ctx.line_of(s),
                      "owner": own, "pos": s, "end_line": ctx.line_of(s), "callable_ref": True})

    # attach receiver type hints
    for c in calls:
        own = c["owner"]
        et_idx, et_name = enclosing_type(own)
        c["enc_type"] = et_name
        q = c["q"]
        if q:
            root = q.split(".")[0]
            if root in ("this",):
                c["root_type"] = et_name
                c["chain"] = q.split(".")[1:]
            elif root[0:1].isupper():
                c["root_type"] = root
                c["chain"] = q.split(".")[1:]
                c["root_is_type"] = True
            else:
                env = env_for(own, locals_of(own))
                if root in env:
                    c["root_type"] = env[root]
                    c["chain"] = q.split(".")[1:]
                else:
                    c["root_type"] = ""
                    c["chain"] = q.split(".")
    calls.sort(key=lambda c: c["pos"])
    for c in calls:
        c.pop("pos")
    res["calls"] = calls

    # ---- qualified refs ( Upper.member ) outside call position ----
    refs: dict[tuple, dict] = {}
    for m in QUAL_UPPER_RE.finditer(code):
        s = m.start(1)
        if in_import(s):
            continue
        after = code[m.end():m.end() + 1]
        if after == "(" or re.match(r"[ \t]*\(", code[m.end():m.end() + 6]):
            continue   # is a call; handled above
        if ctx.text[m.start(1):m.start(1) + 1] == "@":
            continue
        own = owner_of(s)
        et_idx, et_name = enclosing_type(own)
        key = (own, m.group(1), m.group(2))
        if key not in refs:
            refs[key] = {"root": m.group(1), "member": m.group(2), "line": ctx.line_of(s), "owner": own,
                         "n": 0, "enc_type": et_name}
        refs[key]["n"] += 1
    res["refs"] = sorted(refs.values(), key=lambda r: (r["line"], r["root"], r["member"]))

    # ---- type usage per enclosing type (for class-level dependency edges) ----
    type_use: dict[tuple, dict] = {}
    declared_here = {d["name"] for d in keep}
    for m in TYPE_TOKEN_RE.finditer(code):
        s = m.start(1)
        name = m.group(1)
        if in_import(s) or name.isupper() and len(name) < 3:
            continue
        own = owner_of(s)
        et_idx, et_name = enclosing_type(own)
        key = (et_name, name)
        if key not in type_use:
            type_use[key] = {"owner_type": et_name, "name": name, "line": ctx.line_of(s), "n": 0}
        type_use[key]["n"] += 1
    res["types_used"] = sorted(type_use.values(), key=lambda t: (t["owner_type"], t["name"]))

    # ---- string literals for dispatch/route analysis ----
    for off, val in ctx.str_lits:
        if "\n" in val or not STR_VALUE_OK.match(val) or "${" in val:
            continue
        own = owner_of(off)
        res["strings"].append({"v": val, "line": ctx.line_of(off), "owner": own})

    # ---- finalise decl records ----
    out_decls = []
    for d in keep:
        rec = {k: v for k, v in d.items() if k not in ("start_pos", "end_pos", "body_start", "depth", "name_pos")}
        rec["start_line"] = rec.pop("start")
        rec["end_line"] = rec.pop("end")
        out_decls.append(rec)
    res["decls"] = out_decls
    # remap owner indexes in calls/refs/strings are by decl idx (stable within this file's list)
    res["calls_total"] = len(calls)
    return res


def _type_decl(ctx: _Ctx, kind: str, name: str, name_end: int, start: int, mods: list[str]) -> dict:
    code = ctx.code
    j = name_end
    if code.startswith("<", j):
        k = _skip_angle(code, j)
        j = k if k > j else j
    params, params_end = [], j
    k = j
    while k < ctx.n and code[k] in " \t":
        k += 1
    if code.startswith("constructor", k):
        k += len("constructor")
        while k < ctx.n and code[k] in " \t":
            k += 1
    if k < ctx.n and code[k] == "(" and k in ctx.pmatch:
        close = ctx.pmatch[k]
        params = parse_params(code[k + 1:close])
        params_end = close + 1
    kind_b, bi = _find_body(ctx, params_end, False)
    if kind_b == "brace":
        body_start, end_pos = bi, ctx.bmatch.get(bi, ctx.n - 1)
        sups = _supertypes(ctx, params_end, body_start)
    else:
        # no body: header ends at the newline found by _find_body
        end_pos = bi if kind_b == "none" else params_end
        body_start = -1
        sups = _supertypes(ctx, params_end, end_pos)
    sl = ctx.line_of(start)
    el = ctx.line_of(max(start, end_pos))
    return {"kind": kind, "name": name, "start_pos": start, "end_pos": end_pos, "body_start": body_start,
            "start": sl, "end": el, "mods": mods, "supertypes": sups, "params": params, "annotations": []}
