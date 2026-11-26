import subprocess
import sys
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]


class LegacyStaticAuditRegressionTest(unittest.TestCase):
    def run_script(self, name):
        return subprocess.run(
            [sys.executable, str(ROOT / "scripts" / name)],
            cwd=ROOT,
            text=True,
            capture_output=True,
            check=False,
        )

    def test_scheduler_health_accepts_background_work_name_constants(self):
        result = self.run_script("airi_scheduler_health.py")
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)

    def test_static_chat_audit_accepts_current_runtime_contract_signatures(self):
        result = self.run_script("static_chat_runtime_audit.py")
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)


if __name__ == "__main__":
    unittest.main()
