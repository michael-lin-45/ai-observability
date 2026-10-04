"""No services or database may start when native reconciliation lacks credentials."""
import os
import subprocess
import unittest
from pathlib import Path


class NativeRunnerPreconditionTest(unittest.TestCase):
    def test_native_mode_preserves_missing_credential_fail_safe(self):
        root = Path(__file__).resolve().parents[2]
        env = os.environ.copy()
        env.pop('OBS_E2E_ADMIN_USERNAME', None)
        env.pop('OBS_E2E_ADMIN_PASSWORD', None)
        result = subprocess.run(['pwsh', '-NoProfile', '-File', str(root / 'scripts/observability/run-b1-task6.ps1'), '-NativeReconciliation'], env=env, capture_output=True, text=True)
        self.assertEqual(result.returncode, 2, result.stdout + result.stderr)
        self.assertIn('Set OBS_E2E_ADMIN_USERNAME', result.stderr)

    def test_native_entry_refuses_jdbc_not_owned_by_its_run(self):
        root = Path(__file__).resolve().parents[2]
        env = os.environ.copy()
        env.update(OBS_TASK6_FRESH_DATABASE='fixture-only', OBS_E2E_INGEST_TOKEN='dummy-not-used',
                   OBS_E2E_ADMIN_PASSWORD='dummy-not-used', SPRING_DATASOURCE_URL='jdbc:h2:mem:forbidden-shared')
        log = root / 'tmp/test/jiuwen-task6/precondition-never-created'
        self.assertFalse(log.exists())
        result = subprocess.run(['pwsh', '-NoProfile', '-File', str(root / 'scripts/observability/run-native-jiuwen-reconciliation.ps1'), '-LogDir', str(log)],
                                env=env, capture_output=True, encoding='utf-8', errors='replace', timeout=60)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn('Fresh JDBC must point to this owned run', result.stderr)
        self.assertFalse(log.exists())


if __name__ == '__main__':
    unittest.main()
