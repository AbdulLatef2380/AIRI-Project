#!/usr/bin/env python3
"""P5-29: keep the privacy documents in step with the code.
1. Every OAuth scope constant / default scope in the code appears in docs/p5/PRIVACY_SCOPE_MATRIX.md.
2. public/privacy.html contains the Google Limited Use statement and no analytics/ad SDK scripts.
3. --strict (release): no __PLACEHOLDER__ left in public/privacy.html.
Exit 1 on any failure."""
import re, sys, pathlib
ROOT = pathlib.Path(__file__).resolve().parent.parent
A = ROOT / "app/src/main/java/com/airi/assistant"
matrix = (ROOT / "docs/p5/PRIVACY_SCOPE_MATRIX.md").read_text()
scopes = set(re.findall(r'const val \w+ = "([^"]+)"', (A / "connector/ConnectorProviderScopes.kt").read_text()))
scopes -= {"zap"}  # Zapier is blocked (externalAutomationIntegrationsEnabled=false)
scopes |= {"offline_access"}
for f in ("connector/oauth/engine/PkceProviderSpec.kt", "connector/oauth/broker/BrokerProviderSpec.kt"):
    for grp in re.findall(r'defaultReadScopes = setOf\(([^)]*)\)', (A / f).read_text()):
        scopes |= set(re.findall(r'"([^"]+)"', grp))
scopes -= {"openid", "profile", "email"}  # identity-only OIDC, covered by the sign-in text
errors = [f"scope not in privacy matrix: {s}" for s in sorted(scopes) if f"`{s}`" not in matrix]
html = (ROOT / "public/privacy.html").read_text()
if "Limited Use" not in html or "api-services-user-data-policy" not in html:
    errors.append("privacy.html lacks the Google Limited Use statement")
if re.search(r"<script", html, re.I):
    errors.append("privacy.html must not load scripts")
if "--strict" in sys.argv:
    errors += [f"placeholder left: {p}" for p in sorted(set(re.findall(r"__[A-Z_]+__", html)))]
print("\n".join(errors) or f"OK ({len(scopes)} scopes covered)")
sys.exit(1 if errors else 0)
