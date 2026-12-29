#!/usr/bin/env python3
"""Download brand icons from Simple Icons and turn them into Android vector drawables.

The SVG files are CC0; the logos remain trademarks, so check each owner's brand rules.
Run from the project root: python3 scripts/fetch_connector_icons.py
"""
import json, pathlib, re, sys, urllib.request

BASE = "https://cdn.jsdelivr.net/npm/simple-icons@13.21.0/"
# connector id -> Simple Icons slug. github, telegram and google already ship.
ICONS = {i: i for i in "airtable asana box dropbox gitlab linear n8n slack todoist zoom notion discord trello".split()}
ICONS.update({"whatsapp_business": "whatsapp", "notion_mcp": "notion"})
ROOT = pathlib.Path("app/src/main")

def get(path):
    with urllib.request.urlopen(BASE + path, timeout=30) as r:
        return r.read().decode("utf-8")

data = json.loads(get("_data/simple-icons.json"))
colors = {i["title"]: i["hex"] for i in (data["icons"] if isinstance(data, dict) else data)}
done, missing = [], []
for connector, slug in ICONS.items():
    try:
        svg = get(f"icons/{slug}.svg")
        title = re.search(r"<title>(.*?)</title>", svg).group(1).replace("&amp;", "&")
        path = re.search(r'<path d="([^"]+)"', svg).group(1)
    except Exception as error:
        missing.append(f"{connector} ({error})")
        continue
    # A white disc keeps dark logos visible in the dark theme.
    (ROOT / f"res/drawable/ic_integration_{connector}.xml").write_text(f'''<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="40dp" android:height="40dp" android:viewportWidth="40" android:viewportHeight="40">
    <path android:fillColor="#FFFFFF" android:pathData="M20,0a20,20 0,1 0,0.01 0z" />
    <group android:translateX="8" android:translateY="8">
        <path android:fillColor="#{colors.get(title, '000000')}" android:pathData="{path}" />
    </group>
</vector>
''', encoding="utf-8")
    done.append(connector)

cases = "".join(f'    "{c}" -> com.airi.assistant.R.drawable.ic_integration_{c}\n' for c in done)
(ROOT / "java/com/airi/assistant/ui/components/BrandIconGenerated.kt").write_text(
    "package com.airi.assistant.ui.components\n\n"
    "/** Rewritten by scripts/fetch_connector_icons.py. */\n"
    "internal fun generatedBrandIconRes(connectorId: String): Int? = when (connectorId) {\n"
    f"{cases}    else -> null\n}}\n", encoding="utf-8")
print("added:", ", ".join(done) or "none")
if missing:
    print("missing:", "; ".join(missing))
    sys.exit(1)
