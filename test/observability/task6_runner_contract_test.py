"""Task6 runner fail-safe checks against the real PowerShell entry point.

Runs only precondition failures: no backend/UI launch, no database creation,
and no termination of an occupied listener. Positive browser execution is
reported separately; these four checks do not replace it or add formal IDs.
"""
import os
import shutil
import socket
import subprocess
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
RUNNER = ROOT / 'scripts/observability/run-b1-task6.ps1'
PWSH = shutil.which('pwsh')


@unittest.skipUnless(os.name == 'nt' and PWSH, 'BLOCKED_ENV: Windows and PowerShell 7 required')
class Task6RunnerContractTest(unittest.TestCase):
    def run_failure(self, ports, *, credentials=True):
        evidence = ROOT / 'tmp/test/jiuwen-task6'
        before = set(evidence.iterdir()) if evidence.exists() else set()
        env = os.environ.copy()
        env.pop('OBS_E2E_ADMIN_USERNAME', None)
        env.pop('OBS_E2E_ADMIN_PASSWORD', None)
        if credentials:
            env['OBS_E2E_ADMIN_USERNAME'] = 'dummy-contract-user'
            env['OBS_E2E_ADMIN_PASSWORD'] = 'dummy-contract-password-not-used'
        result = subprocess.run(
            [PWSH, '-NoProfile', '-File', str(RUNNER), *ports],
            cwd=ROOT, env=env, capture_output=True, text=True,
            encoding='utf-8', errors='replace', timeout=30,
        )
        self.assertNotEqual(0, result.returncode, 'precondition failure must not be green')
        after = set(evidence.iterdir()) if evidence.exists() else set()
        self.assertEqual(before, after, 'precondition failure must not create a DB/evidence run')
        self.assertNotIn('dummy-contract-password-not-used', result.stdout + result.stderr)
        return result

    def test_missing_credentials_are_explicit_usage_exit_2(self):
        result = self.run_failure([], credentials=False)
        self.assertEqual(2, result.returncode)
        self.assertIn('Set OBS_E2E_ADMIN_USERNAME', result.stderr)

    def test_same_ports_fail_before_starting_services(self):
        result = self.run_failure(['-BackendPort', '19999', '-UiPort', '19999'])
        self.assertIn('ports must be different', result.stderr)

    def check_listener_preserved(self, occupied_argument):
        with socket.socket() as listener:
            listener.bind(('127.0.0.1', 0))
            listener.listen()
            port = listener.getsockname()[1]
            # Other port is never reached after detecting this listener.
            other = 19092 if port != 19092 else 19093
            args = ['-BackendPort', str(port if occupied_argument == 'backend' else other),
                    '-UiPort', str(port if occupied_argument == 'ui' else other)]
            result = self.run_failure(args)
            self.assertIn('already in use', result.stderr)
            self.assertIn(f'Port {port}', result.stderr)
            with socket.create_connection(('127.0.0.1', port), timeout=2):
                pass

    def test_occupied_backend_listener_is_not_terminated(self):
        self.check_listener_preserved('backend')

    def test_occupied_ui_listener_is_not_terminated(self):
        self.check_listener_preserved('ui')

    def test_java_and_python_native_modes_are_rejected_before_start(self):
        result = self.run_failure([
            '-BackendPort', '19999', '-UiPort', '19999',
            '-NativeReconciliation', '-JavaReliability',
        ])
        self.assertIn('Java reliability and Python native reconciliation are separate run modes', result.stderr)


if __name__ == '__main__':
    unittest.main(verbosity=2)
