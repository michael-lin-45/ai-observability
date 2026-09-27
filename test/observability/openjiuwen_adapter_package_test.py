"""Build-time contract for the installable OpenJiuwen Python extension."""

from __future__ import annotations

import subprocess
import shutil
import tempfile
import unittest
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
ADAPTER = ROOT / "adapters" / "openjiuwen-python"


class OpenJiuwenAdapterPackageTest(unittest.TestCase):
    def test_wheel_contains_the_import_extension_rail_and_session_sink(self) -> None:
        with tempfile.TemporaryDirectory(prefix="openjiuwen-adapter-wheel-") as temporary:
            temporary_root = Path(temporary)
            project_copy = temporary_root / "project"
            output = temporary_root / "wheels"
            output.mkdir()
            shutil.copytree(
                ADAPTER,
                project_copy,
                ignore=shutil.ignore_patterns("*.egg-info", "build", "dist", "__pycache__"),
            )
            result = subprocess.run(
                ["uv", "build", "--project", str(project_copy), "--out-dir", str(output)],
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertEqual(result.returncode, 0, result.stderr or result.stdout)
            self.assertEqual(list(ADAPTER.glob("*.egg-info")), [], "wheel build must not write metadata into the source tree")
            wheels = list(output.glob("*.whl"))
            self.assertEqual(len(wheels), 1, result.stdout)
            with zipfile.ZipFile(wheels[0]) as archive:
                names = set(archive.namelist())
            self.assertIn("bank_obs/rail.py", names)
            self.assertIn("bank_obs/session_sink.py", names)
            self.assertIn("bank_obs/provider_ext.py", names)
            self.assertIn("bank_obs/extension.py", names)
            self.assertIn("bank_obs/extension.yaml", names)


if __name__ == "__main__":
    unittest.main()
