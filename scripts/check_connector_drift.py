#!/usr/bin/env python3
"""P4 #26: fail the build when the connector catalog, rollout registry, adapters and docs drift.

Checks (all derived from source, nothing hand-maintained except KNOWN_DRIFT):
  1. every catalog id has connectors/<id>/CONNECTOR.md whose `status:` matches the catalog
     (soon -> COMING_SOON, partial/tokenReadOnly -> PARTIAL);
  2. every connectors/<dir> is in the catalog;
  3. every id named in ConnectorRolloutRegistry's sets is in the catalog;
  4. every ProviderTokenConnector config id is in the catalog and not COMING_SOON;
  5. every liveCatalogIds entry is in the catalog and not COMING_SOON.
KNOWN_DRIFT lists accepted, explained exceptions. An exception that stops being drift fails too,
so the list cannot rot.
"""
import glob, os, re, sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
CONN = os.path.join(ROOT, "app/src/main/java/com/airi/assistant/connector")

# bitbucket: listed in ConnectorRolloutRegistry and documented under connectors/, but not in the
# catalog and never audited against official docs (plan section 3 note). Needs an audit or removal.
KNOWN_DRIFT = {
    ("rollout_not_in_catalog", "bitbucket"),
    ("doc_dir_not_in_catalog", "bitbucket"),
}

def read(path):
    with open(path, encoding="utf-8") as f:
        return f.read()

def catalog():
    s = read(os.path.join(CONN, "ConnectorDefinition.kt"))
    body = s[s.index("val all: List<ConnectorDefinition>"):]
    out = {}
    for m in re.finditer(r'\b(soon|partial|tokenReadOnly)\(\s*"([a-z_0-9]+)"', body):
        out[m.group(2)] = "COMING_SOON" if m.group(1) == "soon" else "PARTIAL"
    return out

def kotlin_set(src, name):
    m = re.search(r'val %s\s*=\s*setOf\((.*?)\)' % re.escape(name), src, re.S)
    return set(re.findall(r'"([a-z_0-9]+)"', m.group(1))) if m else set()

def main():
    cat = catalog()
    problems = set()
    docs = {os.path.basename(os.path.dirname(p)): p for p in glob.glob(os.path.join(ROOT, "connectors/*/CONNECTOR.md"))}
    for cid, status in cat.items():
        if cid not in docs:
            problems.add(("doc_missing", cid)); continue
        m = re.search(r"^status:\s*(\w+)", read(docs[cid]), re.M)
        if not m or m.group(1) != status:
            problems.add(("doc_status_mismatch", "%s: doc=%s catalog=%s" % (cid, m and m.group(1), status)))
    for d in docs:
        if d not in cat:
            problems.add(("doc_dir_not_in_catalog", d))
    rollout = read(os.path.join(CONN, "ConnectorRolloutRegistry.kt"))
    named = set()
    for n in ("microsoft", "communication", "files", "productivity", "development", "automation", "designAndMeetings"):
        named |= kotlin_set(rollout, n)
    for cid in named:
        if cid not in cat:
            problems.add(("rollout_not_in_catalog", cid))
    live = kotlin_set(rollout, "liveCatalogIds")
    for cid in live:
        if cid not in cat:
            problems.add(("live_not_in_catalog", cid))
        elif cat[cid] == "COMING_SOON":
            problems.add(("live_but_coming_soon", cid))
    ptc = read(os.path.join(CONN, "app/ProviderTokenConnector.kt"))
    cfg = ptc[ptc.index("fun configs()"):]
    for cid in re.findall(r'^\s*Config\("([a-z_0-9]+)"', cfg, re.M):
        if cid not in cat:
            problems.add(("adapter_not_in_catalog", cid))
        elif cat[cid] == "COMING_SOON":
            problems.add(("adapter_but_coming_soon", cid))
    unexpected = sorted(problems - KNOWN_DRIFT)
    stale = sorted(KNOWN_DRIFT - problems)
    for kind, what in unexpected:
        print("DRIFT %s: %s" % (kind, what))
    for kind, what in stale:
        print("STALE KNOWN_DRIFT entry (no longer drifting, remove it): %s %s" % (kind, what))
    print("catalog=%d docs=%d live=%d known_drift=%d" % (len(cat), len(docs), len(live), len(KNOWN_DRIFT & problems)))
    return 1 if unexpected or stale else 0

if __name__ == "__main__":
    sys.exit(main())
