from pathlib import Path
import sys


SCRIPT_DIR = Path(__file__).resolve().parents[2] / "scripts" / "observability"
sys.path.insert(0, str(SCRIPT_DIR))

from openjiuwen_compatibility_bom import history_relation_status, resolve_declared_version


def test_reads_python_project_version(tmp_path: Path) -> None:
    (tmp_path / "pyproject.toml").write_text(
        '[project]\nname = "agent-core"\nversion = "0.1.16"\n', encoding="utf-8"
    )

    assert resolve_declared_version(tmp_path) == ("0.1.16", "pyproject.toml")


def test_resolves_ci_friendly_maven_version(tmp_path: Path) -> None:
    (tmp_path / "pom.xml").write_text(
        """<project xmlns="http://maven.apache.org/POM/4.0.0">
  <version>${revision}</version>
  <properties><revision>0.1.3</revision></properties>
</project>""",
        encoding="utf-8",
    )

    assert resolve_declared_version(tmp_path) == ("0.1.3", "pom.xml")


def test_reads_package_json_version(tmp_path: Path) -> None:
    (tmp_path / "package.json").write_text(
        '{"name":"agent-studio","version":"2.4.0"}', encoding="utf-8"
    )

    assert resolve_declared_version(tmp_path) == ("2.4.0", "package.json")


def test_missing_declared_version_is_not_guessed(tmp_path: Path) -> None:
    assert resolve_declared_version(tmp_path) == ("UNDECLARED", "none")


def test_shallow_history_is_explicitly_insufficient() -> None:
    assert history_relation_status(True) == "EVIDENCE_INSUFFICIENT"
    assert history_relation_status(False) == "CHECKABLE"
