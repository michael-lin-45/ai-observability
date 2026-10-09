from pathlib import Path
import sys


SCRIPT_DIR = Path(__file__).resolve().parents[2] / "scripts" / "observability"
sys.path.insert(0, str(SCRIPT_DIR))

from openjiuwen_compatibility_bom import history_relation_status, resolve_declared_version


def studio_components(tmp_path: Path) -> None:
    for path, text in (
        ('backend/pyproject.toml', '[project]\nversion="0.1.5"\n'),
        ('frontend/package.json', '{"version":"0.1.7"}'),
        ('plugin_server/pyproject.toml', '[project]\nversion="0.1.0"\n'),
        ('sandbox_server/gateway/pyproject.toml', '[project]\nversion="0.1.0"\n'),
        ('sandbox_server/sandbox/pyproject.toml', '[project]\nversion="0.1.0"\n'),
    ):
        target = tmp_path / path
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(text, encoding='utf-8')


def test_component_manifest_keeps_versions_separate_and_reads_real_files(tmp_path: Path) -> None:
    from openjiuwen_compatibility_bom import collect_declared_components
    studio_components(tmp_path)
    example = tmp_path / 'examples/pyproject.toml'
    example.parent.mkdir()
    example.write_text('[project]\nversion="99.0.0"\n', encoding='utf-8')
    components = collect_declared_components('agent-studio', tmp_path)
    assert len(components) == 5
    assert [(c['path'], c['version']) for c in components][:2] == [
        ('backend/pyproject.toml', '0.1.5'), ('frontend/package.json', '0.1.7')]
    assert all(len(c['source_sha256']) == 64 and c['status'] == 'RECORDED' for c in components)
    before = components[0]['source_sha256']
    (tmp_path / 'backend/pyproject.toml').write_text('[project]\nversion="0.1.6"\n', encoding='utf-8')
    assert collect_declared_components('agent-studio', tmp_path)[0]['source_sha256'] != before
    assert resolve_declared_version(tmp_path) == ('UNDECLARED', 'none')


def test_complete_components_are_recorded_without_inventing_root_version(tmp_path: Path, monkeypatch) -> None:
    import openjiuwen_compatibility_bom as bom
    studio_components(tmp_path)
    # Git/network is external to version parsing; metadata remains real files.
    answers = {('rev-parse', 'HEAD'): 'a' * 40, ('branch', '--show-current'): 'develop',
               ('rev-parse', '--is-shallow-repository'): 'true', ('rev-list', '--count', 'HEAD'): '1'}
    monkeypatch.setattr(bom, 'run_git', lambda _, args, **kwargs: answers.get(tuple(args), ''))
    entry = bom.collect_repo_entry('agent-studio', tmp_path)
    assert entry['version'] == 'UNDECLARED'
    assert entry['version_scope'] == 'components'
    assert entry['manifest_status'] == 'RECORDED_COMPONENTS'
    assert entry['remote_status'] == 'REMOTE_UNAVAILABLE'
    (tmp_path / 'frontend/package.json').unlink()
    assert bom.collect_repo_entry('agent-studio', tmp_path)['manifest_status'] == 'INCOMPLETE_VERSION_UNDECLARED'


def test_component_source_outside_repository_is_refused(tmp_path: Path, monkeypatch) -> None:
    import openjiuwen_compatibility_bom as bom
    outside = tmp_path.parent / 'outside-bom-source'
    outside.mkdir(exist_ok=True)
    (outside / 'pyproject.toml').write_text('[project]\nversion="9.9.9"\n', encoding='utf-8')
    monkeypatch.setattr(bom, 'COMPONENT_MANIFESTS', {'test': ('../outside-bom-source/pyproject.toml',)})
    entry = bom.collect_declared_components('test', tmp_path)[0]
    assert entry['status'] == 'OUTSIDE_REPOSITORY'
    assert entry['source_sha256'] is None
    assert entry['version'] == 'UNDECLARED'


def test_component_missing_or_undeclared_is_not_guessed(tmp_path: Path) -> None:
    from openjiuwen_compatibility_bom import collect_declared_components
    target = tmp_path / 'foundation/pyproject.toml'
    target.parent.mkdir()
    target.write_text('[project]\nname="foundation"\n', encoding='utf-8')
    components = collect_declared_components('agent-runtime', tmp_path)
    assert len(components) == 9
    assert components[0]['status'] == 'UNDECLARED'
    assert components[1]['status'] == 'MISSING'
    assert components[1]['source_sha256'] is None
    assert collect_declared_components('unknown', tmp_path) == []


def test_remote_unavailable_never_claims_in_sync() -> None:
    from openjiuwen_compatibility_bom import summarize_remote_status
    assert summarize_remote_status(['IN_SYNC', 'REMOTE_UNAVAILABLE']) == 'REMOTE_UNAVAILABLE'
    assert summarize_remote_status(['DRIFTED', 'REMOTE_UNAVAILABLE']) == 'DRIFTED'
    assert summarize_remote_status(['IN_SYNC', 'IN_SYNC']) == 'IN_SYNC'
    assert summarize_remote_status([]) == 'REMOTE_UNAVAILABLE'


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
