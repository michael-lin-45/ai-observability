"""Exercise prepare-only installer paths without network or environment changes."""
import hashlib
from pathlib import Path
import subprocess
import unittest


ROOT = Path(__file__).resolve().parents[2]
SCRIPT = ROOT / "scripts/observability/install-studio-track-a-runtime.ps1"


class StudioRuntimeInstallerTest(unittest.TestCase):
    def test_pip_prepare_uses_separate_target_and_preserves_uv_lock(self):
        uv_lock = ROOT / "tmp/test/studio-manual-20261005/backend/uv.lock"
        before = uv_lock.read_bytes()
        result = subprocess.run(
            ["pwsh", "-NoProfile", "-File", str(SCRIPT), "-PrepareOnly",
             "-Installer", "Pip"],
            capture_output=True, text=True, timeout=30,
        )
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        pip_target = ROOT / "tmp/test/studio-pip-20261005/backend"
        self.assertIn(str(pip_target).replace("\\", "/"),
                      result.stdout.replace("\\", "/"))
        self.assertEqual(uv_lock.read_bytes(), before)
        self.assertEqual(hashlib.sha256((pip_target / "uv.lock").read_bytes()).hexdigest(),
                         "31201d69779c7fc137214e61816672ff4baf3967dd933f3fa31a5b779dac0ddf")

    def test_unknown_installer_is_rejected_before_installation(self):
        result = subprocess.run(
            ["pwsh", "-NoProfile", "-File", str(SCRIPT), "-PrepareOnly",
             "-Installer", "NotAnInstaller"],
            capture_output=True, text=True, timeout=30,
        )
        self.assertNotEqual(result.returncode, 0, result.stdout)


if __name__ == "__main__":
    unittest.main()
