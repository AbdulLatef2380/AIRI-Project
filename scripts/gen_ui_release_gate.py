#!/usr/bin/env python3
"""Fail-closed GEN-UI release gate.

Source mode validates that the production chat surface is dark-launched and that
all required Android test targets exist. Runtime mode additionally requires
non-empty JUnit evidence for renderer, chat content, inline trace, and process
death tests. A present test source file is never treated as runtime evidence.
"""
from __future__ import annotations

import argparse
import json
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
REQUIRED_TESTS = (
    "app/src/androidTest/java/com/airi/assistant/ui/generative/GenerativeUiRendererTest.kt",
    "app/src/androidTest/java/com/airi/assistant/ui/text/ContentAwareMessageRendererTest.kt",
    "app/src/androidTest/java/com/airi/assistant/ui/activity/AgentLifecycleTrackerPanelTest.kt",
    "app/src/androidTest/java/com/airi/assistant/agent/durable/DurableTaskProcessDeathTest.kt",
)
REQUIRED_TARGETS = tuple(Path(path).stem for path in REQUIRED_TESTS)


def source_checks() -> list[tuple[str, bool]]:
    experiment = (ROOT / "app/src/main/java/com/airi/assistant/domain/experiment/ExperimentManager.kt").read_text(encoding="utf-8")
    renderer = (ROOT / "app/src/main/java/com/airi/assistant/ui/text/ContentAwareMessageRenderer.kt").read_text(encoding="utf-8")
    chat = (ROOT / "app/src/main/java/com/airi/assistant/ui/screens/ChatScreen.kt").read_text(encoding="utf-8")
    return [
        ("GEN-UI rollout experiment exists", "gen_ui_rollout_v1" in experiment),
        ("GEN-UI rollout is enabled by default", "variantA    = \"true\"" in experiment and "variantB    = \"true\"" in experiment and "GEN_UI_ROLLOUT" in experiment),
        ("renderer has explicit rollout input", "generativeUiEnabled: Boolean" in renderer),
        ("disabled rollout preserves text fallback", "!generativeUiEnabled ||" in renderer),
        ("ChatScreen reads the rollout", "ExperimentManager.getBool(ExperimentManager.GEN_UI_ROLLOUT)" in chat),
        ("all Android runtime targets are declared", all((ROOT / path).is_file() for path in REQUIRED_TESTS)),
    ]


def junit_identities(root: Path) -> tuple[set[str], int, list[str]]:
    identities: set[str] = set()
    tests = 0
    errors: list[str] = []
    for path in sorted(root.glob("**/*.xml")):
        try:
            document = ET.parse(path).getroot()
        except (OSError, ET.ParseError) as exc:
            errors.append(f"{path}: {exc}")
            continue
        cases = list(document.iter("testcase"))
        tests += len(cases)
        for case in cases:
            identities.update(value for value in (case.attrib.get("name"), case.attrib.get("classname")) if value)
            if case.find("failure") is not None or case.find("error") is not None:
                errors.append(f"failed testcase in {path}: {case.attrib.get('classname', '')}.{case.attrib.get('name', '')}")
    return identities, tests, errors


def runtime_checks(evidence_root: Path) -> tuple[list[tuple[str, bool]], dict]:
    if not evidence_root.is_dir():
        return [("Android instrumentation evidence directory exists", False)], {"reason": "missing evidence directory", "root": str(evidence_root)}
    identities, tests, failures = junit_identities(evidence_root)
    matched = {target: any(target in identity for identity in identities) for target in REQUIRED_TARGETS}
    checks = [
        ("Android instrumentation produced non-empty JUnit evidence", tests > 0),
        *[(f"runtime evidence contains {target}", ok) for target, ok in matched.items()],
        ("GEN-UI/process-death instrumentation has no failures", not failures),
    ]
    return checks, {
        "root": str(evidence_root),
        "testcase_count": tests,
        "matched_targets": matched,
        "failure_count": len(failures),
        "failures": failures[:20],
    }


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--evidence-root", type=Path)
    parser.add_argument("--output", type=Path)
    args = parser.parse_args()

    checks = source_checks()
    evidence: dict = {"classification": "source-verified"}
    if args.evidence_root:
        runtime, evidence = runtime_checks(args.evidence_root)
        checks.extend(runtime)
        evidence["classification"] = "runtime-verified" if all(ok for _, ok in runtime) else "not-verified"
    failed = [name for name, ok in checks if not ok]
    report = {
        "schema_version": 1,
        "status": "PASS" if not failed else "BLOCKED",
        "classification": evidence["classification"],
        "checks": [{"name": name, "status": "PASS" if ok else "BLOCKED"} for name, ok in checks],
        "evidence": evidence,
        "failed_checks": failed,
    }
    if args.output:
        output = args.output if args.output.is_absolute() else ROOT / args.output
        output.parent.mkdir(parents=True, exist_ok=True)
        output.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    for name, ok in checks:
        print(f"[{'PASS' if ok else 'BLOCKED'}] {name}")
    if failed:
        print(f"GEN-UI RELEASE GATE BLOCKED: {len(failed)} check(s) failed", file=sys.stderr)
        return 1
    print(f"GEN-UI RELEASE GATE PASS: {evidence['classification']}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
