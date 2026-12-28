"""Exercise startup selection without starting a JVM or reading developer credentials."""
from pathlib import Path
import os
import shutil
import subprocess
import sys
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[2]


class StartupModes(unittest.TestCase):
    @unittest.skipUnless(shutil.which("pwsh"), "requires PowerShell 7")
    def test_rag_selection(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            dev = root / "scripts/dev"
            dev.mkdir(parents=True)
            script = dev / "start-all.ps1"
            shutil.copyfile(ROOT / "scripts/dev/start-all.ps1", script)
            for name in ["scripts/dev/workflow-bank.ps1", "demo/mobile-bank-spring-ai/pom.xml",
                         "demo/mobile-bank-spring-ai/config/bank-routing-registry.yml"]:
                path = root / name
                path.parent.mkdir(parents=True, exist_ok=True)
                path.touch()
            # A stubbed port check isolates the real dry-run path from local services.
            cmd = "function Get-NetTCPConnection {} ; & './scripts/dev/start-all.ps1' -DryRun"
            for mode, only, expected in [
                ("", "", "spring-ai,jiuwen"), ("shared", "", "spring-ai,shared-rag,jiuwen"),
                ("local", "jiuwen", "目标：jiuwen"), ("shared", "shared-rag,jiuwen", "目标：shared-rag,jiuwen"),
                ("invalid", "", None),
            ]:
                with self.subTest(mode=mode, only=only):
                    env = dict(os.environ, OBS_INGEST_TOKEN="dry-run", JIUWEN_RAG_MODE=mode,
                               SHARED_RAG_TOKEN="", OBS_JVM_OPTS="-Xmx99g")
                    r = subprocess.run(["pwsh", "-NoProfile", "-Command",
                                        cmd + (" -Only '" + only + "'" if only else "")],
                                       env=env, cwd=root, capture_output=True, encoding="utf-8", timeout=90)
                    if expected is None:
                        self.assertNotEqual(r.returncode, 0)
                        self.assertIn("JIUWEN_RAG_MODE", r.stderr)
                    else:
                        self.assertEqual(r.returncode, 0, r.stderr)
                        self.assertIn(expected, r.stdout.replace(", ", ","))
                        self.assertNotIn("99g", r.stdout)

    @unittest.skipUnless(sys.platform.startswith("linux"), "Linux deployment launcher")
    def test_external_jvm_options(self):
        launcher = (ROOT / "observability/deploy/bin/run-obs-backend.sh").read_text(encoding="utf-8")
        subprocess.run(["bash", "-n"], input=launcher, text=True, check=True)
        # Run the exact final argument handling with a fake java. No release or server needed.
        cmd = "set -euo pipefail\njava() { printf '%s\\n' \"$@\"; }\njar=probe.jar\n"
        cmd += launcher[launcher.index('opts="${OBS_JVM_OPTS:'):].replace("exec java ", "java ")
        for flags, expected in [("", ["-Xms256m", "-Xmx768m"]),
                                ("-Xms1g -Xmx2g -XX:+UseG1GC", ["-Xms1g", "-Xmx2g", "-XX:+UseG1GC"]),
                                ("-Xmx2g -jar external.jar", None), ("-Xms1g", None),
                                ("-Xmx1g -Xmx2g", None), ("-Xmx1g\n-Xmx2g", None)]:
            with self.subTest(flags=flags):
                r = subprocess.run(["bash", "-c", cmd], env=dict(os.environ, OBS_JVM_OPTS=flags),
                                   text=True, capture_output=True)
                if expected is None:
                    self.assertEqual(r.returncode, 2)
                else:
                    self.assertEqual(r.returncode, 0, r.stderr)
                    self.assertEqual(r.stdout.splitlines(), expected + ["-Dfile.encoding=UTF-8", "-jar", "probe.jar"])


if __name__ == "__main__":
    unittest.main()
