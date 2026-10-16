"""Fail-closed contracts for the Java reliability stage that runs inside Task6."""
import os
import shutil
import subprocess
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
RUNNER = ROOT / 'scripts/observability/run-jiuwen-java-reliability-task6.ps1'
RUN_ROOT = ROOT / 'tmp/test/jiuwen-task6'
PWSH = shutil.which('pwsh')


@unittest.skipUnless(os.name == 'nt' and PWSH, 'BLOCKED_ENV: Windows and PowerShell 7 required')
class JavaReliabilityIsolationRunnerTest(unittest.TestCase):
    def test_hosted_only_requires_its_artifact_before_stack_start(self):
        outer = ROOT / 'scripts/observability/run-jiuwen-java-reliability-isolated.ps1'
        result = subprocess.run(
            [PWSH, '-NoProfile', '-File', str(outer), '-JavaRoot', str(ROOT / 'tmp/test/missing-java-root'),
             '-HostedOnly'], cwd=ROOT, capture_output=True, text=True,
            encoding='utf-8', errors='replace', timeout=30,
        )
        self.assertNotEqual(0, result.returncode)
        self.assertIn('HostedOnly requires HostedJar', result.stderr)
        self.assertNotIn('Starting isolated Task6', result.stdout)

    def test_unknown_switch_is_rejected_instead_of_silently_starting_default_run(self):
        outer = ROOT / 'scripts/observability/run-jiuwen-java-reliability-isolated.ps1'
        result = subprocess.run(
            [PWSH, '-NoProfile', '-File', str(outer), '-JavaRoot', str(ROOT / 'tmp/test/missing-java-root'),
             '-UnknownTestSwitch'], cwd=ROOT, capture_output=True, text=True,
            encoding='utf-8', errors='replace', timeout=30,
        )
        self.assertNotEqual(0, result.returncode)
        self.assertIn('UnknownTestSwitch', result.stderr)
        self.assertNotIn('Starting isolated Task6', result.stdout)

    def test_optional_hosted_artifact_is_checked_before_stack_start(self):
        outer = ROOT / 'scripts/observability/run-jiuwen-java-reliability-isolated.ps1'
        result = subprocess.run(
            [PWSH, '-NoProfile', '-File', str(outer), '-JavaRoot', str(ROOT / 'tmp/test/missing-java-root'), '-HostedJar',
             str(ROOT / 'tmp/test/hosted-artifact-does-not-exist.jar')],
            cwd=ROOT, capture_output=True, text=True, encoding='utf-8', errors='replace', timeout=30,
        )
        self.assertNotEqual(0, result.returncode)
        self.assertIn('Hosted artifact must be an existing .jar file', result.stderr)
        self.assertNotIn('Starting isolated Task6', result.stdout)

    def invoke_with_shared_target(self, *, shared_db=False):
        RUN_ROOT.mkdir(parents=True, exist_ok=True)
        with tempfile.TemporaryDirectory(prefix='java-reliability-contract-', dir=RUN_ROOT) as temp:
            run_dir = Path(temp)
            (run_dir / 'db').mkdir()
            before = sorted(path.name for path in run_dir.iterdir())
            env = os.environ.copy()
            env.update({
                'OBS_TASK6_FRESH_DATABASE': run_dir.name,
                'OBS_API_PROXY_TARGET': 'http://127.0.0.1:9090',
                'OBS_UI_BASE_URL': 'http://127.0.0.1:18765',
                'OBS_E2E_ADMIN_USERNAME': 'contract-user',
                'OBS_E2E_ADMIN_PASSWORD': 'contract-password-not-for-output',
                'OBS_E2E_INGEST_TOKEN': 'contract-token-not-for-output',
            })
            owned_path = (run_dir / 'db/observability').as_posix()
            env['SPRING_DATASOURCE_URL'] = (
                'jdbc:h2:file:' + owned_path + ';MODE=MySQL;DATABASE_TO_LOWER=TRUE;AUTO_SERVER=TRUE'
            )
            if shared_db:
                env['SPRING_DATASOURCE_URL'] = (
                    'jdbc:h2:file:' + (ROOT / 'observability/backend/data/observability').as_posix()
                    + ';MODE=MySQL;DATABASE_TO_LOWER=TRUE;AUTO_SERVER=TRUE'
                )
            result = subprocess.run(
                [PWSH, '-NoProfile', '-File', str(RUNNER), '-LogDir', str(run_dir),
                 '-JavaRoot', 'D:/GitHub/agent-runtime-java'],
                cwd=ROOT, env=env, capture_output=True, text=True,
                encoding='utf-8', errors='replace', timeout=30,
            )
            self.assertNotEqual(0, result.returncode, 'shared target must never start a Java run')
            self.assertEqual(before, sorted(path.name for path in run_dir.iterdir()),
                             'preflight rejection must not create run artifacts')
            self.assertNotIn('contract-password-not-for-output', result.stdout + result.stderr)
            self.assertNotIn('contract-token-not-for-output', result.stdout + result.stderr)
            return result

    def test_shared_backend_url_is_refused_before_starting_any_service(self):
        result = self.invoke_with_shared_target()
        self.assertIn('Shared observability backend URL is forbidden', result.stderr)

    def test_shared_h2_url_is_refused_before_starting_any_service(self):
        result = self.invoke_with_shared_target(shared_db=True)
        self.assertIn('JDBC must point to this Task6 run-owned H2 database', result.stderr)


if __name__ == '__main__':
    unittest.main(verbosity=2)
