"""Failure controls for the retained-evidence runner itself (no shared services)."""
import importlib.util
import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

SCRIPT = Path(__file__).with_name("jiuwen_confirmation_permit_recovery.py")
SPEC = importlib.util.spec_from_file_location("permit_runner", SCRIPT)
RUNNER = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(RUNNER)


class EvidenceRunnerTest(unittest.TestCase):
    def test_optimized_false_oracle_is_still_rejected(self):
        result = subprocess.run([sys.executable, "-O", "-c",
            "import runpy,sys; runpy.run_path(sys.argv[1],run_name='probe')['check'](False,'controlled-invalid-state')",
            str(SCRIPT)], capture_output=True)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn(b"controlled-invalid-state", result.stderr)

    def test_timeout_keeps_the_actual_child_exit(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            with self.assertRaises(TimeoutError):
                RUNNER.run_child([sys.executable, "-c", "import time; time.sleep(30)"],
                                 root, root / "child.log", root / "exit.json", .05)
            self.assertTrue((root / "exit.json").exists())
            evidence = json.loads((root / "exit.json").read_text(encoding="utf-8"))
            self.assertTrue(evidence["timed_out"])
            self.assertIsInstance(evidence["exit"], int)

    def test_a_normal_nonzero_exit_is_preserved(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            code = RUNNER.run_child([sys.executable, "-c", "raise SystemExit(7)"],
                                    root, root / "child.log", root / "exit.json", 5)
            self.assertEqual(code, 7)
            evidence = json.loads((root / "exit.json").read_text(encoding="utf-8"))
            self.assertEqual(evidence["exit"], 7)
            self.assertFalse(evidence["timed_out"])


if __name__ == "__main__":
    unittest.main()
