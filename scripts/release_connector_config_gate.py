#!/usr/bin/env python3
"""P5-29 release configuration report: which connectors a release build will actually offer.

Reads the public identifiers from the environment (same names app/build.gradle.kts reads).
These are PUBLIC identifiers only; a *_SECRET variable present here is an error.
--strict additionally requires the App Link host, a real assetlinks.json and the HTTPS Broker URL."""
import json, os, re, sys, pathlib

ROOT = pathlib.Path(__file__).resolve().parent.parent
PUBLIC_IDS = {
    "GITHUB_APP_CLIENT_ID": "github", "SLACK_CLIENT_ID": "slack",
    "GITLAB_CLIENT_ID": "gitlab", "AIRTABLE_CLIENT_ID": "airtable", "ZOOM_CLIENT_ID": "zoom", "DISCORD_CLIENT_ID": "discord",
    "DROPBOX_CLIENT_ID": "dropbox", "MICROSOFT_CLIENT_ID": "microsoft (6 surfaces)",
    "BOX_CLIENT_ID": "box (needs Broker)", "ASANA_CLIENT_ID": "asana (needs Broker)",
    "TODOIST_CLIENT_ID": "todoist (needs Broker)",
    "NOTION_MCP_CLIENT_ID": "notion MCP (pre-registered)", "LINEAR_MCP_CLIENT_ID": "linear MCP (pre-registered)",
}
gradle = (ROOT / "app/build.gradle.kts").read_text()
missing_in_gradle = [k for k in PUBLIC_IDS if k not in gradle]
errors = []
if missing_in_gradle:
    errors.append(f"build.gradle.kts does not read: {missing_in_gradle}")
secret_env = [k for k in os.environ if re.search(r"(CLIENT_SECRET|_SECRET)$", k) and k.split("_")[0] in {v.split()[0].upper() for v in PUBLIC_IDS.values()} | {"GITHUB","SLACK","LINEAR","GITLAB","AIRTABLE","ZOOM","DISCORD","DROPBOX","MICROSOFT","BOX","ASANA","TODOIST"}]
if secret_env:
    errors.append(f"provider secrets present in the Android build environment (must live in Secret Manager on the Broker only): {secret_env}")

configured = [f"{k}: {v}" for k, v in PUBLIC_IDS.items() if os.environ.get(k)]
absent = [f"{k}: {v}" for k, v in PUBLIC_IDS.items() if not os.environ.get(k)]
host = os.environ.get("OAUTH_APP_LINK_HOST", "")
broker = os.environ.get("BROKER_BASE_URL", "")
print("Configured (connector will be offered):", *configured or ["(none)"], sep="\n  ")
print("Not configured (connector stays 'unavailable' - honest, not an error):", *absent, sep="\n  ")
print(f"OAUTH_APP_LINK_HOST: {host or '(empty)'}   BROKER_BASE_URL: {broker or '(empty)'}")

if "--strict" in sys.argv:
    if not host: errors.append("OAUTH_APP_LINK_HOST empty: https-redirect providers (Airtable, Linear) cannot work")
    if broker and not broker.startswith("https://"): errors.append("BROKER_BASE_URL must be https")
    al = ROOT / "public/.well-known/assetlinks.json"
    if not al.exists(): errors.append("public/.well-known/assetlinks.json not generated (scripts/generate-assetlinks.sh)")
    else:
        t = al.read_text()
        if "__" in t: errors.append("assetlinks.json still has template placeholders")
        else:
            try: json.loads(t)
            except Exception as e: errors.append(f"assetlinks.json invalid: {e}")
    if not configured: errors.append("no connector configured")
for e in errors: print("ERROR:", e)
sys.exit(1 if errors else 0)
