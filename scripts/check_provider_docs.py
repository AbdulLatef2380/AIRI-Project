#!/usr/bin/env python3
"""Detect changes in declared provider documentation without enabling a provider.

Only URLs declared by the server Registry are monitored. A network failure is a
hard error, while a content change is reported as exit code 2 so scheduled CI can
review it before any adapter is enabled.
"""
from __future__ import annotations

import argparse
from concurrent.futures import ThreadPoolExecutor, as_completed
import html
import hashlib
import http.client
import json
import re
import sys
import time
import urllib.error
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
DEFAULT_BASELINE = ROOT / "config" / "provider_docs_baseline.json"
DEFAULT_OUTPUT = ROOT / "reports" / "provider-docs" / "latest.json"
DEFAULT_ISSUE_PAYLOAD = ROOT / "reports" / "provider-docs" / "issue-payload.json"
FETCH_ATTEMPTS = 3
RETRYABLE_HTTP_STATUSES = {408, 429, 500, 502, 503, 504}


def registry_docs() -> dict[str, list[str]]:
    import subprocess

    node = """
const { PROVIDERS } = require('./functions/broker/providers');
process.stdout.write(JSON.stringify(Object.fromEntries(Object.entries(PROVIDERS).map(([id, spec]) => [id, spec.officialDocs || []]))));
"""
    raw = subprocess.check_output(["node", "-e", node], cwd=ROOT, text=True)
    return json.loads(raw)


def normalize(body: bytes) -> bytes:
    text = body.decode("utf-8", errors="replace")
    # Provider documentation sites commonly embed build ids, hydration state,
    # analytics, and generated JSON in script/style blocks. Hashing the raw
    # HTML turns those implementation details into false contract drift. Keep
    # the rendered text and links, while excluding non-document payloads and
    # markup that can change without changing the documented contract.
    text = re.sub(r"<(script|style|noscript|template)\b[^>]*>.*?</\1>", " ", text, flags=re.IGNORECASE | re.DOTALL)
    text = re.sub(r"<!--.*?-->", " ", text, flags=re.DOTALL)
    text = re.sub(r"<[^>]+>", " ", text)
    text = html.unescape(text)
    text = re.sub(r"\s+", " ", text).strip()
    return text.encode("utf-8")


def fetch(url: str) -> tuple[str, int, str]:
    request = urllib.request.Request(url, headers={"User-Agent": "AIRI-provider-docs-monitor/1.0"})
    for attempt in range(FETCH_ATTEMPTS):
        try:
            with urllib.request.urlopen(request, timeout=15) as response:
                body = normalize(response.read())
                return hashlib.sha256(body).hexdigest(), int(response.status), response.headers.get_content_type()
        except urllib.error.HTTPError as exc:
            if exc.code not in RETRYABLE_HTTP_STATUSES or attempt == FETCH_ATTEMPTS - 1:
                raise
        except (urllib.error.URLError, http.client.IncompleteRead, TimeoutError, OSError):
            if attempt == FETCH_ATTEMPTS - 1:
                raise
        # Bounded backoff tolerates transient provider/CDN failures without
        # exhausting the monitor's five-minute job budget.
        time.sleep(min(2 ** attempt, 4))
    raise AssertionError("unreachable")


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--baseline", type=Path, default=DEFAULT_BASELINE)
    parser.add_argument("--output", type=Path, default=DEFAULT_OUTPUT)
    parser.add_argument("--issue-payload", type=Path, default=DEFAULT_ISSUE_PAYLOAD)
    parser.add_argument("--update", action="store_true", help="write current hashes as the new baseline")
    args = parser.parse_args()

    docs = registry_docs()
    previous = json.loads(args.baseline.read_text()) if args.baseline.exists() else {"urls": {}}
    current: dict[str, dict] = {}
    failures: list[dict] = []
    changes: list[dict] = []
    declared = 0

    tasks = [(provider, url) for provider, urls in sorted(docs.items()) for url in urls]
    declared = len(tasks)
    with ThreadPoolExecutor(max_workers=8) as pool:
        futures = {pool.submit(fetch, url): (provider, url) for provider, url in tasks}
        for future in as_completed(futures):
            provider, url = futures[future]
            try:
                digest, status, content_type = future.result()
                current[url] = {"provider": provider, "sha256": digest, "status": status, "contentType": content_type}
                old = previous.get("urls", {}).get(url, {}).get("sha256")
                if old and old != digest:
                    changes.append({"provider": provider, "url": url, "previous": old, "current": digest})
            except (urllib.error.URLError, http.client.IncompleteRead, TimeoutError, ValueError, OSError) as exc:
                failures.append({"provider": provider, "url": url, "error": type(exc).__name__})

    report = {
        "generatedAt": int(time.time()),
        "declaredUrlCount": declared,
        "providersWithDeclaredDocs": sorted({entry["provider"] for entry in current.values()}),
        "unmonitoredProviders": sorted(provider for provider, urls in docs.items() if not urls),
        "changes": changes,
        "failures": failures,
        "urls": current,
    }
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(report, indent=2, sort_keys=True) + "\n")
    issue = {"title": f"Provider documentation drift ({len(changes)} URL(s))", "labels": ["provider-contract-review"], "body": "Documentation hashes changed. Review contracts before enabling or promoting an adapter.\n\n" + "\n".join(f"- {item['provider']}: {item['url']} ({item['previous'][:12]} -> {item['current'][:12]})" for item in changes)}
    args.issue_payload.parent.mkdir(parents=True, exist_ok=True)
    args.issue_payload.write_text(json.dumps(issue, indent=2, sort_keys=True) + "\n")

    if report["unmonitoredProviders"]:
        print(f"provider-docs: provider(s) have no declared docs: {report['unmonitoredProviders']}", file=sys.stderr)
        return 1
    if failures:
        print(f"provider-docs: {len(failures)} fetch failure(s)", file=sys.stderr)
        return 1
    if args.update:
        args.baseline.parent.mkdir(parents=True, exist_ok=True)
        args.baseline.write_text(json.dumps({"urls": current}, indent=2, sort_keys=True) + "\n")
        print(f"provider-docs: baseline updated ({declared} URL(s))")
        return 0
    if changes:
        print(f"provider-docs: {len(changes)} changed URL(s); review adapter contracts", file=sys.stderr)
        return 2
    print(f"provider-docs: no changes ({declared} URL(s)); unmonitored providers={len(report['unmonitoredProviders'])}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
