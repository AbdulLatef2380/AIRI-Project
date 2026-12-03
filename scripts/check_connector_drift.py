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
import datetime, glob, json, os, re, sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
CONN = os.path.join(ROOT, "app/src/main/java/com/airi/assistant/connector")
EXCEPTIONS_PATH = os.path.join(ROOT, "config/connector_drift_exceptions.json")

def load_exceptions():
    with open(EXCEPTIONS_PATH, encoding="utf-8") as f:
        data = json.load(f)
    entries = data.get("exceptions", [])
    known, errors, by_key = set(), [], {}
    today = datetime.date.today()
    for entry in entries:
        key = (entry.get("kind"), entry.get("id"))
        if not all(isinstance(entry.get(field), str) and entry[field].strip()
                   for field in ("kind", "id", "owner", "reason", "reviewedAt", "expiresAt")):
            errors.append("exception requires kind, id, owner, reason, reviewedAt, and expiresAt")
            continue
        try:
            reviewed = datetime.date.fromisoformat(entry["reviewedAt"])
            expiry = datetime.date.fromisoformat(entry["expiresAt"])
        except ValueError:
            errors.append("exception %s %s has invalid ISO date" % key)
            continue
        if expiry <= today:
            errors.append("expired drift exception %s %s (owner=%s, expires=%s)" % (key[0], key[1], entry["owner"], expiry))
        if reviewed > today or expiry <= reviewed:
            errors.append("invalid review/expiry ordering for %s %s" % key)
        if key in by_key:
            errors.append("duplicate drift exception %s %s" % key)
        by_key[key] = entry
        known.add(key)
    return known, by_key, errors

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
    known_drift, exception_details, exception_errors = load_exceptions()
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
    unexpected = sorted(problems - known_drift)
    stale = sorted(known_drift - problems)
    for error in exception_errors:
        print("INVALID DRIFT EXCEPTION: %s" % error)
    for kind, what in unexpected:
        print("DRIFT %s: %s" % (kind, what))
    for kind, what in stale:
        print("STALE KNOWN_DRIFT entry (no longer drifting, remove it): %s %s" % (kind, what))
    for kind, what in sorted(known_drift & problems):
        entry = exception_details[(kind, what)]
        print("ACCEPTED DRIFT %s: %s (owner=%s, expires=%s): %s" % (kind, what, entry["owner"], entry["expiresAt"], entry["reason"]))
    print("catalog=%d docs=%d live=%d owned_drift=%d" % (len(cat), len(docs), len(live), len(known_drift & problems)))
    return 1 if unexpected or stale or exception_errors else 0

if __name__ == "__main__":
    sys.exit(main())
