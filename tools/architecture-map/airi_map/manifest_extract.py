"""AndroidManifest.xml reader (expat, exact line numbers)."""
from __future__ import annotations

import xml.parsers.expat

METHOD = "manifest-xml"
ANDROID = "http://schemas.android.com/apk/res/android"
COMPONENT_TAGS = ("activity", "activity-alias", "service", "receiver", "provider", "application")


def _attr(attrs: dict, name: str) -> str | None:
    return attrs.get(ANDROID + " " + name) or attrs.get("android:" + name)


def extract(path: str, text: str, namespace: str = "") -> dict:
    res = {"file": path, "method": METHOD, "package": "", "namespace_used": namespace, "components": [],
           "permissions": [], "warnings": []}
    stack: list[dict] = []
    p = xml.parsers.expat.ParserCreate(namespace_separator=" ")

    def resolve(name: str) -> str:
        pkg = res["package"] or namespace
        if name.startswith("."):
            return pkg + name
        if "." not in name:
            return (pkg + "." + name) if pkg else name
        return name

    def start(tag, attrs):
        line = p.CurrentLineNumber
        if tag == "manifest":
            res["package"] = attrs.get("package", "")
        if tag in ("uses-permission", "uses-permission-sdk-23"):
            n = _attr(attrs, "name")
            if n:
                res["permissions"].append({"name": n, "line": line})
        if tag in COMPONENT_TAGS:
            raw = _attr(attrs, "name") or ""
            comp = {"tag": tag, "raw_name": raw, "name": resolve(raw) if raw else "", "line": line, "end_line": line,
                    "exported": _attr(attrs, "exported"), "permission": _attr(attrs, "permission"),
                    "enabled": _attr(attrs, "enabled"), "actions": [], "categories": [], "meta": [],
                    "target_activity": _attr(attrs, "targetActivity"), "foreground_service_type": _attr(attrs, "foregroundServiceType")}
            res["components"].append(comp)
            stack.append(comp)
        elif stack:
            if tag == "action":
                n = _attr(attrs, "name")
                if n:
                    stack[-1]["actions"].append(n)
            elif tag == "category":
                n = _attr(attrs, "name")
                if n:
                    stack[-1]["categories"].append(n)
            elif tag == "meta-data":
                n = _attr(attrs, "name")
                if n:
                    stack[-1]["meta"].append({"name": n, "value": _attr(attrs, "value") or _attr(attrs, "resource")})

    def end(tag):
        if tag in COMPONENT_TAGS and stack:
            stack[-1]["end_line"] = p.CurrentLineNumber
            stack.pop()

    p.StartElementHandler = start
    p.EndElementHandler = end
    try:
        p.Parse(text, True)
    except xml.parsers.expat.ExpatError as e:
        res["warnings"].append(f"manifest parse error: {e}")
    return res
