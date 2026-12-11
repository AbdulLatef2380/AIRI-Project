#!/usr/bin/env python3
"""Create and validate the Phase 7.7 performance evidence contract.

The default output is an explicit NOT_VERIFIED template. A row may become
MEASURED only when it carries device/build/commit metadata and measured samples.
This tool never invents targets or converts source inventory into device claims.
"""
from __future__ import annotations

import argparse
import json
import re
from datetime import datetime, timezone
from pathlib import Path
from typing import Any

METRICS = (
    "open_agent_trace_200_runs",
    "load_long_trace_10000_events",
    "dense_tool_event_stream",
    "writer_first_token_impact",
    "live_local_memory",
    "agent_run_projection",
    "startup_recovery",
    "genui_validate_and_render",
    "large_artifact_hash_verification",
    "retention_cleanup",
)
REQUIRED_METADATA = ("device_model", "api_level", "abi", "build_variant", "commit")
VALID_STATUS = {"NOT_VERIFIED", "MEASURED"}


def template(commit: str) -> dict[str, Any]:
    return {
        "schema": "airi.phase7.performance-baseline.v1",
        "status": "NOT_VERIFIED",
        "measurement_scope": "android_device_or_emulator_only",
        "collected_at_utc": datetime.now(timezone.utc).isoformat(),
        "metadata": {
            "device_model": None,
            "api_level": None,
            "abi": None,
            "build_variant": None,
            "commit": commit,
        },
        "metrics": [
            {"name": name, "status": "NOT_VERIFIED", "samples": None, "p50_ms": None, "p95_ms": None}
            for name in METRICS
        ],
        "targets": None,
        "notes": [
            "Populate only from a measured Android device or emulator run.",
            "Keep targets null until a baseline has been collected for each target device class.",
            "Attach the instrumentation or macrobenchmark report and preserve this JSON beside it.",
        ],
    }


def fail(message: str) -> None:
    raise ValueError(message)


def validate(data: dict[str, Any]) -> None:
    if data.get("schema") != "airi.phase7.performance-baseline.v1":
        fail("unsupported schema")
    if data.get("status") not in VALID_STATUS:
        fail("status must be NOT_VERIFIED or MEASURED")
    metadata = data.get("metadata")
    if not isinstance(metadata, dict):
        fail("metadata must be an object")
    metrics = data.get("metrics")
    if not isinstance(metrics, list) or {row.get("name") for row in metrics if isinstance(row, dict)} != set(METRICS):
        fail("metrics must contain exactly the Phase 7.7 metric set")
    if data.get("targets") is not None and data.get("status") != "MEASURED":
        fail("targets require measured evidence")

    measured = [row for row in metrics if row.get("status") == "MEASURED"]
    if data.get("status") == "MEASURED" and len(measured) != len(METRICS):
        fail("a MEASURED baseline must cover every metric")
    if measured:
        for key in REQUIRED_METADATA:
            value = metadata.get(key)
            if value in (None, ""):
                fail(f"measured evidence requires metadata.{key}")
        if not re.fullmatch(r"[0-9a-fA-F]{7,40}", str(metadata.get("commit"))):
            fail("metadata.commit must be a git SHA")
        for row in measured:
            samples = row.get("samples")
            p50 = row.get("p50_ms")
            p95 = row.get("p95_ms")
            if not isinstance(samples, int) or samples < 1:
                fail(f"{row.get('name')}: samples must be a positive integer")
            if not isinstance(p50, (int, float)) or not isinstance(p95, (int, float)):
                fail(f"{row.get('name')}: p50_ms and p95_ms are required")
            if p50 < 0 or p95 < p50:
                fail(f"{row.get('name')}: invalid percentile ordering")
    for row in metrics:
        if row.get("status") not in VALID_STATUS:
            fail(f"{row.get('name')}: invalid status")


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--output", type=Path, help="write a NOT_VERIFIED template")
    parser.add_argument("--validate", type=Path, help="validate an evidence JSON")
    parser.add_argument("--commit", default="UNKNOWN", help="commit for a new template")
    args = parser.parse_args()
    if bool(args.output) == bool(args.validate):
        parser.error("choose exactly one of --output or --validate")
    if args.output:
        payload = template(args.commit)
        args.output.parent.mkdir(parents=True, exist_ok=True)
        args.output.write_text(json.dumps(payload, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        print(json.dumps({"status": payload["status"], "metrics": len(METRICS), "output": str(args.output)}))
        return 0
    payload = json.loads(args.validate.read_text(encoding="utf-8"))
    validate(payload)
    print(json.dumps({"status": payload["status"], "metrics": len(payload["metrics"]), "validated": True}))
    return 0


if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except (OSError, ValueError, json.JSONDecodeError) as error:
        print(f"ERROR: {error}")
        raise SystemExit(1)
