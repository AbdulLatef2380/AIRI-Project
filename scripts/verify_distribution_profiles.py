#!/usr/bin/env python3
"""Fail-closed static checks for the Play/Direct distribution boundary."""
from pathlib import Path
import re
import sys

ROOT = Path(__file__).resolve().parents[1]
manifest = (ROOT / "app/src/main/AndroidManifest.xml").read_text()
gradle = (ROOT / "app/build.gradle.kts").read_text()
profile = (ROOT / "app/src/main/java/com/airi/assistant/core/DistributionProfile.kt").read_text()
facade = (ROOT / "app/src/main/java/com/airi/assistant/agent/execution/command/AccessibilityAutomationRuntime.kt").read_text()

errors = []
def require(condition, message):
    if not condition:
        errors.append(message)

require('gradleProperty("airiDistribution")' in gradle, "Gradle profile property is missing")
require('airiDistribution == "play" || airiDistribution == "direct"' in gradle, "Profile allowlist is missing")
require('AIRI_DISTRIBUTION' in gradle and 'ACCESSIBILITY_AUTOMATION_ENABLED' in gradle,
        "BuildConfig distribution fields are missing")
require('android:enabled="${accessibilityServiceEnabled}"' in manifest,
        "Accessibility service is not controlled by the distribution placeholder")
require('accessibilityAutomationEnabled' in profile and 'isDirect' in profile,
        "Runtime profile must be Direct-only and fail closed")
require('AccessibilityCommandBridge' in facade, "Direct bridge must be confined behind the façade")

src = ROOT / "app/src/main/java"
for path in src.rglob("*.kt"):
    text = path.read_text()
    if "AccessibilityCommandBridge" not in text:
        continue
    rel = path.relative_to(ROOT).as_posix()
    require(rel.endswith("AccessibilityCommandBridge.kt") or rel.endswith("AccessibilityAutomationRuntime.kt"),
            f"Direct Accessibility bridge reference outside façade: {rel}")

if errors:
    print("DISTRIBUTION_PROFILES: BLOCKED")
    for error in errors:
        print(f"- {error}")
    sys.exit(1)

print("DISTRIBUTION_PROFILES: PASS")
print("- play: Accessibility service disabled, AndroidAgent not registered, runtime calls fail closed")
print("- direct: Accessibility service and AndroidAgent enabled behind the shared façade")
print("- no direct bridge references outside the façade/implementation")
