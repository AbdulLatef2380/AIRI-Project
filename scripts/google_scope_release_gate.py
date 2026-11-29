#!/usr/bin/env python3
"""P5-27 gate: every Google scope that a RELEASE build can request must have its sensitivity
confirmed against the Cloud Console (docs/p5/google-scope-classification.json).

Surfaces/scopes are read from GoogleDataAuthorization.kt, the restricted list from
GoogleScopeReleasePolicy.kt, so the gate cannot drift from the code.
Exit 0 = ok, 1 = a release-enabled scope is unverified (only with --strict), 2 = inconsistent files.
Without --strict it only reports (used by fast checks)."""
import json, re, sys, pathlib

ROOT = pathlib.Path(__file__).resolve().parent.parent
SRC = ROOT / "app/src/main/java/com/airi/assistant"
consts = dict(re.findall(r'const val (\w+) = "([^"]+)"', (SRC / "connector/ConnectorProviderScopes.kt").read_text()))
auth = (SRC / "integrations/google/GoogleDataAuthorization.kt").read_text()
surfaces = {}
for sid, body in re.findall(r'"(google_\w+)" to setOf\(([^)]*)\)', auth):
    surfaces[sid] = [consts[n] for n in re.findall(r'ConnectorProviderScopes\.(\w+)', body)]
policy = (SRC / "connector/GoogleScopeReleasePolicy.kt").read_text()
restricted = {consts[n] for n in re.findall(r'ConnectorProviderScopes\.(\w+) to Classification\.RESTRICTED', policy)}
data = json.loads((ROOT / "docs/p5/google-scope-classification.json").read_text())["scopes"]

problems, report = [], []
for sid, scopes in sorted(surfaces.items()):
    for sc in scopes:
        if sc in restricted:
            report.append(f"{sid}: {sc.rsplit('/',1)[-1]} RESTRICTED -> disabled in release (pending Google review)")
            if data.get(sc, {}).get("classification") not in (None, "restricted"):
                problems.append(f"{sc}: JSON says {data[sc]['classification']} but code treats it as restricted")
            continue
        e = data.get(sc)
        if e is None:
            print(f"ERROR: {sc} missing from classification json"); sys.exit(2)
        if e.get("classification") == "restricted":
            problems.append(f"{sid}: {sc} is restricted in the Console but still enabled in release; add it to GoogleScopeReleasePolicy")
        elif not e.get("console_verified"):
            problems.append(f"{sid}: {sc.rsplit('/',1)[-1]} sensitivity NOT verified in Cloud Console")
        else:
            report.append(f"{sid}: {sc.rsplit('/',1)[-1]} {e['classification']} (verified {e.get('verified_on')})")
print("\n".join(report))
for p in problems: print("PENDING:", p)
if problems and "--strict" in sys.argv:
    sys.exit(1)
print("OK" if not problems else "NOT VERIFIED (report mode)")
