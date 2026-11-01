"""The retired operational entrypoint must refuse before filesystem or Java operations."""
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest


class StrictRequeueEntrypointTest(unittest.TestCase):
    def test_retired_wrapper_refuses_before_opening_paths(self):
        script = Path(__file__).resolve().parents[2] / "scripts/observability/requeue-jiuwen-input-event.ps1"
        powershell = shutil.which("pwsh")
        self.assertIsNotNone(powershell)
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            command = [powershell, "-NoProfile", "-File", str(script),
                       "-OutboxPath", str(root / "must-not-exist.db"),
                       "-OwnerProcessId", "2147483647", "-EventId", "a" * 64,
                       "-ExpectedReason", "UNSUPPORTED_SCHEMA", "-ExpectedPayloadSha256", "b" * 64,
                       "-ClasspathManifest", str(root / "missing-manifest.json"),
                       "-BackupDirectory", str(root / "must-not-exist-backup")]
            result = subprocess.run(command, capture_output=True, text=True, encoding="utf-8", timeout=20)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("STRICT_REQUEUE_ENTRYPOINT_DISABLED", result.stderr)
            self.assertEqual(list(root.iterdir()), [])


if __name__ == "__main__":
    unittest.main()
