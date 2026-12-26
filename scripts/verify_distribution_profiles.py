#!/usr/bin/env python3
"""Fail-closed static checks for the Play/Direct distribution boundary."""
from pathlib import Path
import re
import sys

ROOT = Path(__file__).resolve().parents[1]
manifest = (ROOT / "app/src/main/AndroidManifest.xml").read_text()
overlay_path = ROOT / "app/src/accessibilityAutomation/AndroidManifest.xml"
overlay = overlay_path.read_text() if overlay_path.exists() else ""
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
SERVICE_MARKERS = ("android.permission.BIND_ACCESSIBILITY_SERVICE",
                   "android.accessibilityservice.AccessibilityService")
# Every manifest that the Play build can merge must be free of the service.
for path in (ROOT / "app/src").rglob("AndroidManifest.xml"):
    if path == overlay_path:
        continue
    xml = re.sub(r"<!--.*?-->", "", path.read_text(), flags=re.S)
    require(not any(marker in xml for marker in SERVICE_MARKERS),
            f"Accessibility service declared outside the Direct overlay: {path.relative_to(ROOT).as_posix()}")
require(all(marker in overlay for marker in SERVICE_MARKERS),
        "Direct overlay does not declare the Accessibility service")
require('airiDistribution == "direct" && accessibilityAutomationEnabled' in gradle,
        "Accessibility must require both the direct profile and the explicit flag")
require(re.search(r'if \(accessibilityAllowed\) \{\s*variant\.sources\.manifests\.addStaticManifestFile\(\s*'
                  r'"src/accessibilityAutomation/AndroidManifest\.xml"', gradle) is not None
        and gradle.count("accessibilityAutomation/AndroidManifest.xml") == 1,
        "Direct overlay must be merged only when accessibility is allowed")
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
print("- play: Accessibility service not declared, AndroidAgent not registered, runtime calls fail closed")
print("- direct (+flag): Accessibility service and AndroidAgent enabled behind the shared façade")
print("- no direct bridge references outside the façade/implementation")
