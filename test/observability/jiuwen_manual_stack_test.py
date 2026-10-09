"""Manual stack launcher preconditions and process identity protections."""
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

import psutil

ROOT = Path(__file__).resolve().parents[2]
SCRIPT = ROOT / "scripts/observability/restart-jiuwen-manual-stack.ps1"


class JiuwenManualStackTest(unittest.TestCase):
    def test_local_h2_auto_server_is_bound_to_loopback(self):
        source = SCRIPT.read_text(encoding="utf-8")
        backend_start = source[source.index("$corsOrigin ="):source.index("$deadline =", source.index("$corsOrigin ="))]
        self.assertIn("-Dh2.bindAddress=127.0.0.1", backend_start,
                      "the local durable DB must not depend on a mutable VPN/network interface")

    def run_entry(self, *arguments, env=None):
        # Never let an old launcher silently ignore StatePath and act on the user's pointer.
        self.assertTrue("[string]$StatePath" in SCRIPT.read_text(encoding="utf-8"),
                        "isolated StatePath contract must exist before invoking the launcher")
        return subprocess.run(["pwsh", "-NoProfile", "-File", str(SCRIPT), *arguments],
                              env=env, capture_output=True, encoding="utf-8", errors="replace", timeout=20)

    def test_status_without_state_does_not_start_any_service(self):
        with tempfile.TemporaryDirectory(dir=ROOT / "tmp/test/jiuwen-task6") as directory:
            result = self.run_entry("-Action", "status", "-StatePath", str(Path(directory) / "state.json"))
            self.assertEqual(result.returncode, 0, result.stderr)
            self.assertIn("STOPPED", result.stdout)

    def test_protected_backend_port_rejected_before_launch(self):
        result = self.run_entry("-Action", "start", "-BackendPort", "8080")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("8080", result.stderr)

    def test_state_path_outside_owned_test_directory_is_rejected(self):
        result = self.run_entry("-Action", "status", "-StatePath", str(ROOT / "tmp/debug/forbidden-state.json"))
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("owned Task6", result.stderr)

    def test_identity_mismatch_refuses_to_stop_an_existing_process(self):
        sleeper = subprocess.Popen([sys.executable, "-c", "import time; time.sleep(30)"],
                                   creationflags=subprocess.CREATE_NO_WINDOW if os.name == "nt" else 0)
        try:
            with tempfile.TemporaryDirectory(dir=ROOT / "tmp/test/jiuwen-task6") as directory:
                state = Path(directory) / "state.json"
                state.write_text(json.dumps({"logDir": directory, "processes": [{
                        "pid": sleeper.pid, "startUtc": "2000-01-01T00:00:00.0000000Z",
                        "path": psutil.Process(sleeper.pid).exe(), "name": "fixture"}]}), encoding="utf-8")
                result = self.run_entry("-Action", "stop", "-StatePath", str(state))
                self.assertNotEqual(result.returncode, 0)
                self.assertIn("identity", result.stderr.lower())
                self.assertIsNone(sleeper.poll(), "identity mismatch must not kill the process")
                self.assertTrue(state.exists(), "refused stop must preserve the ownership record")
        finally:
            sleeper.terminate()
            sleeper.wait(timeout=10)

    def test_stopping_record_of_already_exited_process_preserves_log_directory(self):
        sleeper = subprocess.Popen([sys.executable, "-c", "pass"])
        sleeper.wait(timeout=10)
        with tempfile.TemporaryDirectory(dir=ROOT / "tmp/test/jiuwen-task6") as directory:
            state = Path(directory) / "state.json"
            state.write_text(json.dumps({"logDir": directory, "processes": [{
                "pid": sleeper.pid, "path": sys.executable, "startUtc": "2000-01-01T00:00:00Z",
                "name": "exited-fixture"}]}), encoding="utf-8")
            result = self.run_entry("-Action", "stop", "-StatePath", str(state))
            self.assertEqual(result.returncode, 0, result.stderr)
            self.assertFalse(state.exists())
            self.assertEqual(len(list(Path(directory).glob("state.json.stopped-*"))), 1)

    def test_alternate_pointer_cannot_start_another_stack(self):
        with tempfile.TemporaryDirectory(dir=ROOT / "tmp/test/jiuwen-task6") as directory:
            result = self.run_entry("-Action", "start", "-StatePath", str(Path(directory) / "state.json"))
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("status/stop", result.stderr)

    def process_record(self, process):
        script = (f"$p = Get-Process -Id {process.pid}\n"
                  "[pscustomobject]@{pid=$p.Id;path=$p.Path;startUtc=$p.StartTime.ToUniversalTime().ToString('o');"
                  "name='owned-test-fixture'} | ConvertTo-Json\n")
        result = subprocess.run(["pwsh", "-NoProfile", "-Command", "-"], input=script,
                                capture_output=True, encoding="utf-8", timeout=10)
        self.assertEqual(result.returncode, 0, result.stderr)
        return json.loads(result.stdout)

    def test_all_identities_checked_before_any_process_is_stopped(self):
        first = subprocess.Popen([sys.executable, "-c", "import time; time.sleep(60)"])
        second = subprocess.Popen([sys.executable, "-c", "import time; time.sleep(60)"])
        try:
            with tempfile.TemporaryDirectory(dir=ROOT / "tmp/test/jiuwen-task6") as directory:
                good = self.process_record(first)
                wrong = self.process_record(second)
                wrong["startUtc"] = "2000-01-01T00:00:00Z"
                state = Path(directory) / "state.json"
                state.write_text(json.dumps({"logDir": directory, "processes": [good, wrong]}), encoding="utf-8")
                result = self.run_entry("-Action", "stop", "-StatePath", str(state))
                self.assertNotEqual(result.returncode, 0)
                self.assertIsNone(first.poll(), "later mismatch must prevent partial stop of earlier valid entry")
                self.assertIsNone(second.poll())
                self.assertTrue(state.exists())
        finally:
            for process in (first, second):
                if process.poll() is None:
                    process.terminate()
                process.wait(timeout=10)

    def test_matching_owned_process_can_be_stopped_and_state_retired(self):
        process = subprocess.Popen([sys.executable, "-c", "import time; time.sleep(60)"])
        try:
            with tempfile.TemporaryDirectory(dir=ROOT / "tmp/test/jiuwen-task6") as directory:
                state = Path(directory) / "state.json"
                state.write_text(json.dumps({"logDir": directory, "processes": [self.process_record(process)]}), encoding="utf-8")
                result = self.run_entry("-Action", "stop", "-StatePath", str(state))
                self.assertEqual(result.returncode, 0, result.stderr)
                process.wait(timeout=10)
                self.assertFalse(state.exists())
                self.assertEqual(len(list(Path(directory).glob("state.json.stopped-*"))), 1)
        finally:
            if process.poll() is None:
                process.terminate()
            process.wait(timeout=10)

    def test_start_registration_requeries_path_when_start_process_object_is_empty(self):
        fixture = subprocess.Popen([sys.executable, "-c", "import time; time.sleep(60)"])
        try:
            source = SCRIPT.read_text(encoding="utf-8")
            function = source[source.index("function Start-OwnedProcess("):source.index("function Wait-OwnedPort(")]
            with tempfile.TemporaryDirectory(dir=ROOT / "tmp/test/jiuwen-task6") as directory:
                # Reproduce the observed empty Path on the returned wrapper object;
                # the OS process is real and remains owned by this test.
                script = ("function Save-CurrentState {}\n"
                          f"function Start-Process {{ [pscustomobject]@{{Id={fixture.pid};Path='';"
                          f"StartTime=(Get-Process -Id {fixture.pid}).StartTime}} }}\n"
                          + function + "\n$bag=[System.Collections.Generic.List[object]]::new()\n"
                          f"Start-OwnedProcess $bag 'fixture' @() '{directory}' 'fixture' '{directory}' | Out-Null\n"
                          "$bag.ToArray() | ConvertTo-Json -AsArray\n")
                result = subprocess.run(["pwsh", "-NoProfile", "-Command", "-"], input=script,
                                        capture_output=True, encoding="utf-8", timeout=15)
                self.assertEqual(result.returncode, 0, result.stderr)
                record = json.loads(result.stdout)[0]
                self.assertEqual(record["path"].lower(), psutil.Process(fixture.pid).exe().lower())
                self.assertTrue(record["startUtc"].endswith("Z"))
        finally:
            fixture.terminate()
            fixture.wait(timeout=10)


if __name__ == "__main__":
    unittest.main()
