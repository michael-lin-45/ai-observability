"""Repository ignore boundaries: source and maintained scripts versus runtime data."""

from pathlib import Path
import subprocess
import unittest


ROOT = Path(__file__).resolve().parents[2]


class GitignoreContractTest(unittest.TestCase):
    def ignored(self, path):
        result = subprocess.run(
            ["git", "check-ignore", "--no-index", "-q", "--", path],
            cwd=ROOT,
            capture_output=True,
        )
        self.assertIn(result.returncode, (0, 1), result.stderr.decode("utf-8"))
        return result.returncode == 0

    def test_source_data_packages_and_fixture_data_are_visible(self):
        for path in (
            "src/main/java/com/mobileagent/app/data/NewPayload.java",
            "observability/backend/src/main/java/com/observability/data/NewPayload.java",
            "another-module/src/main/java/example/data/NewPayload.java",
            "observability/backend/src/test/resources/data/sample.csv",
            "test/fixtures/data/sample.csv",
        ):
            with self.subTest(path=path):
                self.assertFalse(self.ignored(path), path)

    def test_maintained_script_directories_need_no_per_file_exception(self):
        for path in (
            "scripts/new-maintained-command.ps1",
            "scripts/observability/new-module/verify.ps1",
            "test/observability/new-contract.ps1",
            "tools/observability/new-validator.ps1",
            "observability/scripts/new-maintained-command.ps1",
        ):
            with self.subTest(path=path):
                self.assertFalse(self.ignored(path), path)

    def test_runtime_database_and_temporary_artifacts_remain_ignored(self):
        for path in (
            "data/mobile_bank.db",
            "observability/backend/data/observability.mv.db",
            "observability/backend/data/observability.trace.db",
            "scratch-observability.mv.db",
            "tmp/test/one-run/output.json",
            "target/classes/example.class",
            ".playwright-cli/page-one.yml",
        ):
            with self.subTest(path=path):
                self.assertTrue(self.ignored(path), path)

    def test_unreviewed_root_scripts_are_still_ignored(self):
        for path in ("local-credentials.ps1", "scratch/local-run.ps1"):
            with self.subTest(path=path):
                self.assertTrue(self.ignored(path), path)


if __name__ == "__main__":
    unittest.main()
