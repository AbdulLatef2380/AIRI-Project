#!/usr/bin/env python3
"""Validate the evidence contract for the final Phase 7 release gate.

The gate is intentionally evidence-driven. Source files and JVM tests may prove
source contracts, but they cannot satisfy Android, fault-injection, migration,
process-recovery, or renderer-runtime gates without an attached report.
"""
from __future__ import annotations

import argparse
import json
import subprocess
from datetime import datetime, timezone
from pathlib import Path
from typing import Any

ROOT = Path(__file__).resolve().parents[1]
SCHEMA = "airi.phase7.final-release-gate.v1"
REQUIRED_GATES = (
    "jvm_tests",
    "android_tests",
    "compile_and_lint",
    "database_migrations",
    "fault_injection",
    "security_tests",
    "projection_stability",
    "journal_integrity",
    "unknown_operation_recovery",
    "genui_legacy_renderer",
    "local_cloud_routing",
    "feature_flags_rollback",
)
RUNTIME_GATES = set(REQUIRED_GATES) - {"jvm_tests", "compile_and_lint"}
ALLOWED = {"PASS", "NOT_VERIFIED", "BLOCKED", "FAIL"}


def current_commit() -> str:
    try:
        return subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=ROOT, text=True).strip()
    except (OSError, subprocess.CalledProcessError):
        return "UNKNOWN"


def template() -> dict[str, Any]:
    return {
        "schema": SCHEMA,
        "status": "NOT_VERIFIED",
        "commit": current_commit(),
        "generated_at_utc": datetime.now(timezone.utc).isoformat(),
        "activation_allowed": False,
        "gates": [
            {
                "id": gate,
                "status": "NOT_VERIFIED",
                "evidence": None,
                "note": "Attach a report from the exact commit before changing this to PASS.",
            }
            for gate in REQUIRED_GATES
        ],
    }


def validate(payload: dict[str, Any], expected_commit: str | None = None) -> list[str]:
    errors: list[str] = []
    if payload.get("schema") != SCHEMA:
        errors.append("unsupported schema")
    gates = payload.get("gates")
    if not isinstance(gates, list):
        return errors + ["gates must be a list"]
    by_id = {row.get("id"): row for row in gates if isinstance(row, dict)}
    missing = [gate for gate in REQUIRED_GATES if gate not in by_id]
    extra = [gate for gate in by_id if gate not in REQUIRED_GATES]
    errors.extend(f"missing gate: {gate}" for gate in missing)
    errors.extend(f"unknown gate: {gate}" for gate in extra)
    if len(by_id) != len(gates):
        errors.append("gate ids must be unique")
    if expected_commit and payload.get("commit") != expected_commit:
        errors.append("evidence commit does not match the candidate commit")
    for gate in REQUIRED_GATES:
        row = by_id.get(gate)
        if row is None:
            continue
        status = row.get("status")
        if status not in ALLOWED:
            errors.append(f"{gate}: invalid status {status!r}")
        if status == "PASS" and not row.get("evidence"):
            errors.append(f"{gate}: PASS requires a non-empty evidence reference")
        if gate in RUNTIME_GATES and status == "PASS" and row.get("classification") != "RUNTIME_VERIFIED":
            errors.append(f"{gate}: runtime gate PASS requires RUNTIME_VERIFIED classification")
    passing = all(by_id.get(gate, {}).get("status") == "PASS" for gate in REQUIRED_GATES)
    if payload.get("activation_allowed") is not passing:
        errors.append("activation_allowed must equal whether every required gate is PASS")
    if payload.get("status") != ("PASS" if passing else "BLOCKED"):
        errors.append("report status must be PASS only when every required gate is PASS")
    return errors


def main() -> int:
    parser = argparse.ArgumentParser()
    group = parser.add_mutually_exclusive_group(required=True)
    group.add_argument("--template", type=Path, help="write a NOT_VERIFIED release-gate template")
    group.add_argument("--validate", type=Path, help="validate a release-gate evidence report")
    parser.add_argument("--commit", default="", help="candidate SHA for a generated template")
    args = parser.parse_args()
    if args.template:
        payload = template()
        if args.commit:
            payload["commit"] = args.commit
        args.template.parent.mkdir(parents=True, exist_ok=True)
        args.template.write_text(json.dumps(payload, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        print(json.dumps({"status": payload["status"], "activation_allowed": False, "gates": len(REQUIRED_GATES)}))
        return 0
    payload = json.loads(args.validate.read_text(encoding="utf-8"))
    errors = validate(payload, expected_commit=current_commit())
    result = {"status": "PASS" if not errors else "BLOCKED", "activation_allowed": not errors, "errors": errors}
    print(json.dumps(result, ensure_ascii=False, sort_keys=True))
    return 0 if not errors else 1


if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except (OSError, ValueError, json.JSONDecodeError) as error:
        print(f"ERROR: {error}")
        raise SystemExit(1)
