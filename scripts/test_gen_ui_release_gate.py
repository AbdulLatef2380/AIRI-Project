import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
GATE = ROOT / "scripts/gen_ui_release_gate.py"


class GenUiReleaseGateTest(unittest.TestCase):
    def run_gate(self, *args):
        return subprocess.run(
            [sys.executable, str(GATE), *args],
            cwd=ROOT,
            text=True,
            capture_output=True,
            check=False,
        )

    def test_source_gate_is_pass_without_claiming_runtime(self):
        result = self.run_gate()
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assertIn("source-verified", result.stdout)

    def test_runtime_gate_requires_every_declared_target(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            (root / "one.xml").write_text(
                '<testsuite><testcase classname="GenerativeUiRendererTest" name="ok"/></testsuite>',
                encoding="utf-8",
            )
            result = self.run_gate("--evidence-root", str(root))
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("runtime evidence contains ContentAwareMessageRendererTest", result.stdout)

    def test_runtime_gate_accepts_clean_evidence_for_all_targets(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            cases = "".join(
                f'<testcase classname="{name}" name="runtime"/>'
                for name in (
                    "GenerativeUiRendererTest",
                    "ContentAwareMessageRendererTest",
                    "AgentLifecycleTrackerPanelTest",
                    "DurableTaskProcessDeathTest",
                )
            )
            (root / "all.xml").write_text(f"<testsuite>{cases}</testsuite>", encoding="utf-8")
            output = root / "gate.json"
            result = self.run_gate("--evidence-root", str(root), "--output", str(output))
            self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
            report = json.loads(output.read_text(encoding="utf-8"))
            self.assertEqual("runtime-verified", report["classification"])
            self.assertEqual("PASS", report["status"])


if __name__ == "__main__":
    unittest.main()
