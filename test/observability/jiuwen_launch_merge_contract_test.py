"""Merge regression: deprecated token paths must never select shared credentials."""
import os
from pathlib import Path
import subprocess
import unittest
ROOT = Path(__file__).resolve().parents[2]
LAUNCHER = Path(os.environ.get('INTEGRATION_LAUNCHER_UNDER_TEST', str(ROOT / 'scripts/observability/run-jiuwen-java-carrier-bank.ps1')))
class LaunchMergeContractTest(unittest.TestCase):
    def reject(self, args, code):
        env = dict(os.environ)
        for key in ['SPRING_DATASOURCE_URL', 'OBS_TASK6_FRESH_DATABASE']:
            env.pop(key, None)
        result = subprocess.run(['pwsh', '-NoProfile', '-File', str(LAUNCHER), *args],
                                cwd=ROOT, env=env, capture_output=True, text=True,
                                encoding='utf-8', errors='replace', timeout=20)
        self.assertNotEqual(0, result.returncode)
        self.assertIn(code, result.stdout + result.stderr)
    def test_legacy_token_file_rejected_before_any_context_or_process_io(self):
        self.reject(['-SessionEventTokenFile', 'nonexistent-legacy-secret.txt'],
                    'INGEST_LEGACY_TOKEN_PARAMETER')
    def test_owned_platform_cannot_fall_back_to_shared_credential_mode(self):
        self.reject(['-OwnedPlatformRunRoot', str(ROOT / 'tmp/test/never-launched')],
                    'INGEST_OWNED_MODE_REQUIRED')
    def test_owned_platform_and_credential_roots_must_match(self):
        self.reject(['-CredentialMode', 'Owned', '-OwnedPlatformRunRoot',
                     str(ROOT / 'tmp/test/owner-a'), '-OwnedRunRoot',
                     str(ROOT / 'tmp/test/owner-b')], 'INGEST_OWNED_ROOT_MISMATCH')
if __name__ == '__main__':
    unittest.main()
