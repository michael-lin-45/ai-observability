"""No services or database may start when native reconciliation lacks credentials."""
import os
import subprocess
import unittest
import tempfile
from pathlib import Path


class NativeRunnerPreconditionTest(unittest.TestCase):
    def test_restart_mode_cannot_bypass_missing_credentials(self):
        root = Path(__file__).resolve().parents[2]
        env = os.environ.copy()
        env.pop('OBS_E2E_ADMIN_USERNAME', None)
        env.pop('OBS_E2E_ADMIN_PASSWORD', None)
        result = subprocess.run(['pwsh', '-NoProfile', '-File',
            str(root / 'scripts/observability/run-b1-task6.ps1'), '-NativeReconciliation', '-NativeScenario', 'restart'],
            env=env, capture_output=True, text=True, timeout=15)
        self.assertEqual(result.returncode, 2, result.stdout + result.stderr)
        self.assertIn('Set OBS_E2E_ADMIN_USERNAME', result.stderr)

    def test_sample_rate_out_of_range_refuses_before_touching_an_owned_database(self):
        root = Path(__file__).resolve().parents[2]
        log = root / 'tmp/test/jiuwen-task6/invalid-sample-never-created'
        self.assertFalse(log.exists())
        result = subprocess.run(['pwsh', '-NoProfile', '-File',
            str(root / 'scripts/observability/run-native-jiuwen-reconciliation.ps1'),
            '-LogDir', str(log), '-SampleRate', '-1'], capture_output=True,
            encoding='utf-8', errors='replace', timeout=15)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn('range', result.stderr.lower())
        self.assertFalse(log.exists())

    def test_reusable_native_runner_is_not_ignored(self):
        root = Path(__file__).resolve().parents[2]
        result = subprocess.run(['git', 'check-ignore', '--no-index', '-q',
                                 'scripts/observability/run-native-jiuwen-reconciliation.ps1'],
                                cwd=root, capture_output=True)
        self.assertEqual(result.returncode, 1, 'reusable runner must be eligible for version control')

    def test_native_overlay_must_be_owned_test_artifact_before_database_registration(self):
        root = Path(__file__).resolve().parents[2]
        with tempfile.TemporaryDirectory(prefix='overlay-precondition-', dir=root / 'tmp/test/jiuwen-task6') as temporary:
            log = Path(temporary)
            env = os.environ.copy()
            env.update(OBS_TASK6_FRESH_DATABASE='fixture-only', OBS_E2E_INGEST_TOKEN='dummy-not-used',
                       OBS_E2E_ADMIN_PASSWORD='dummy-not-used',
                       JIUWEN_NATIVE_CORE_OVERLAY='D:/GitHub/openjiuwen-agent-core',
                       SPRING_DATASOURCE_URL='jdbc:h2:file:' + log.as_posix() + '/db/observability;MODE=MySQL;DATABASE_TO_LOWER=TRUE;AUTO_SERVER=TRUE')
            result = subprocess.run(['pwsh', '-NoProfile', '-File', str(root / 'scripts/observability/run-native-jiuwen-reconciliation.ps1'), '-LogDir', str(log)],
                env=env, capture_output=True, encoding='utf-8', errors='replace', timeout=60)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn('Core overlay must be an owned test artifact', result.stderr)
            self.assertFalse((log / 'db').exists(), 'must refuse overlay before touching the DB')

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
