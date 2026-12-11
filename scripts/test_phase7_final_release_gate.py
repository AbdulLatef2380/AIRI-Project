import importlib.util
import unittest
from pathlib import Path


MODULE_PATH = Path(__file__).with_name("phase7_final_release_gate.py")
SPEC = importlib.util.spec_from_file_location("phase7_final_release_gate", MODULE_PATH)
MODULE = importlib.util.module_from_spec(SPEC)
assert SPEC.loader is not None
SPEC.loader.exec_module(MODULE)


class Phase7FinalReleaseGateTest(unittest.TestCase):
    def test_template_is_blocked_and_contains_every_required_gate(self):
        payload = MODULE.template()
        self.assertEqual("NOT_VERIFIED", payload["status"])
        self.assertFalse(payload["activation_allowed"])
        self.assertEqual(set(MODULE.REQUIRED_GATES), {row["id"] for row in payload["gates"]})
        self.assertTrue(MODULE.validate(payload))

    def test_runtime_gate_cannot_pass_from_source_only_evidence(self):
        payload = MODULE.template()
        for row in payload["gates"]:
            row["status"] = "PASS"
            row["evidence"] = "report.xml"
            row["classification"] = "SOURCE_VERIFIED"
        payload["status"] = "PASS"
        payload["activation_allowed"] = True
        errors = MODULE.validate(payload, expected_commit=payload["commit"])
        self.assertTrue(any("RUNTIME_VERIFIED" in error for error in errors))

    def test_all_runtime_verified_gates_can_open_only_with_matching_commit(self):
        payload = MODULE.template()
        for row in payload["gates"]:
            row["status"] = "PASS"
            row["evidence"] = "ci://phase7/evidence"
            row["classification"] = "RUNTIME_VERIFIED"
        payload["status"] = "PASS"
        payload["activation_allowed"] = True
        self.assertEqual([], MODULE.validate(payload, expected_commit=payload["commit"]))
        self.assertTrue(MODULE.validate(payload, expected_commit="different-commit"))


if __name__ == "__main__":
    unittest.main()
