"""Execute real readonly status against isolated recorded process fixtures.

No application launch/stop, credential access or shared pointer modification.
Seven temporary Python children only prove identity checking, not service health.
"""
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[2]
PWSH = shutil.which('pwsh')
SCRIPT = ROOT / 'scripts/observability/restart-jiuwen-manual-stack.ps1'


@unittest.skipUnless(os.name == 'nt' and PWSH, 'Windows PowerShell fixture required')
class ManualStackStatusTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        owned = ROOT / 'tmp/test/jiuwen-task6'
        owned.mkdir(parents=True, exist_ok=True)
        cls.directory = tempfile.TemporaryDirectory(prefix='status-contract-', dir=owned)
        cls.children = []
        try:
            for _ in range(7):
                child = subprocess.Popen([sys.executable, '-u', '-'], stdin=subprocess.PIPE,
                                         stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
                child.stdin.write(b'import time\ntime.sleep(120)\n')
                child.stdin.close()
                cls.children.append(child)
            ids = ','.join(str(child.pid) for child in cls.children)
            script = ('Get-Process -Id ' + ids +
                      ' | Select-Object @{n="pid";e={$_.Id}},@{n="path";e={$_.Path}},'
                      '@{n="startUtc";e={$_.StartTime.ToUniversalTime().ToString("o")}} | ConvertTo-Json')
            result = subprocess.run([PWSH, '-NoProfile', '-Command', '-'], input=script,
                                    capture_output=True, text=True, encoding='utf-8', timeout=20, check=True)
            cls.identities = json.loads(result.stdout)
        except Exception:
            cls.tearDownClass()
            raise

    @classmethod
    def tearDownClass(cls):
        for child in cls.children:
            if child.poll() is None:
                child.terminate()
                child.wait(timeout=10)
        cls.directory.cleanup()

    def run_status(self, phase='READY', identities=None):
        pointer = Path(self.directory.name) / 'fixture.json'
        pointer.write_text(json.dumps({'phase': phase,
            'processes': identities if identities is not None else self.identities,
            'logDir': self.directory.name, 'observabilityUi': 'fixture-only', 'swarmUi': 'fixture-only'}),
            encoding='utf-8')
        before = pointer.read_bytes()
        result = subprocess.run([PWSH, '-NoProfile', '-File', str(SCRIPT), '-Action', 'status',
                                 '-StatePath', str(pointer)], capture_output=True, text=True,
                                encoding='utf-8', errors='replace', timeout=20)
        self.assertEqual(before, pointer.read_bytes(), 'readonly status must preserve the record')
        self.assertTrue(all(child.poll() is None for child in self.children), 'status must not stop processes')
        return result

    def test_ready_with_all_recorded_identities_alive_returns_zero(self):
        result = self.run_status()
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertIn('alive=7/7', result.stdout)

    def test_ready_with_missing_recorded_process_is_not_green(self):
        rows = [dict(row) for row in self.identities]
        rows[-1]['pid'] = 2147483647
        result = self.run_status(identities=rows)
        self.assertEqual(2, result.returncode, result.stderr)
        self.assertIn('alive=6/7', result.stdout)

    def test_starting_phase_is_not_ready_even_when_all_alive(self):
        self.assertEqual(2, self.run_status(phase='STARTING').returncode)

    def test_reused_pid_identity_is_rejected_and_record_preserved(self):
        rows = [dict(row) for row in self.identities]
        rows[0]['startUtc'] = '2000-01-01T00:00:00.0000000Z'
        result = self.run_status(identities=rows)
        self.assertNotEqual(0, result.returncode)
        self.assertIn('identity mismatch', result.stderr)


if __name__ == '__main__':
    unittest.main(verbosity=2)
