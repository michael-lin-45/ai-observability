from pathlib import Path
import sys


SCRIPT_DIR = Path(__file__).resolve().parents[2] / "scripts" / "observability"
sys.path.insert(0, str(SCRIPT_DIR))

from openjiuwen_compatibility_bom import history_relation_status, resolve_declared_version


def test_bom05_real_commit_change_same_schema_records_new_provenance_not_unchanged(tmp_path):
    import hashlib
    import json
    import os
    import subprocess
    from openjiuwen_compatibility_bom import collect_repo_entry, compare_schema_provenance
    root = tmp_path / 'actual-git'
    root.mkdir()
    def git(*args):
        return subprocess.run(['git', '-C', str(root), *args], check=True, capture_output=True, text=True, timeout=20).stdout.strip()
    git('init', '-b', 'main')
    (root / 'pyproject.toml').write_text('[project]\nname="schema-fixture"\nversion="1.0.0"\n', encoding='utf-8')
    schema = root/'wire-schema.json'
    schema.write_text('{"schema_version":"1.0","fields":["producer","session_id"]}', encoding='utf-8')
    git('add', '.')
    git('-c', 'user.name=BOM fixture', '-c', 'user.email=bom@example.invalid', 'commit', '-m', 'schema baseline')
    before = collect_repo_entry('schema-fixture', root)
    before_hash = hashlib.sha256(schema.read_bytes()).hexdigest()
    (root/'implementation-note.txt').write_text('non-schema implementation note\n', encoding='utf-8')
    git('add', '.')
    git('-c', 'user.name=BOM fixture', '-c', 'user.email=bom@example.invalid', 'commit', '-m', 'commit-only change')
    after = collect_repo_entry('schema-fixture', root)
    after_hash = hashlib.sha256(schema.read_bytes()).hexdigest()
    result = compare_schema_provenance(before, after, before_hash, after_hash)
    assert before['commit'] != after['commit']
    assert result['schema_compatible'] is True
    assert result['provenance_changed'] is True
    assert result['status'] == 'SCHEMA_COMPATIBLE_PROVENANCE_CHANGED'
    assert result['previous_provenance']['commit'] == before['commit']
    assert result['current_provenance']['commit'] == after['commit']
    assert compare_schema_provenance(before, after, before_hash, '0'*64)['schema_compatible'] is False
    assert compare_schema_provenance(before, after, '', after_hash)['status'] == 'SCHEMA_EVIDENCE_MISSING'
    previous_entry, current_entry = tmp_path/'previous.json', tmp_path/'current.json'
    previous_entry.write_text(json.dumps(before), encoding='utf-8')
    current_entry.write_text(json.dumps(after), encoding='utf-8')
    retained_schema = tmp_path/'retained-schema.json'
    retained_schema.write_bytes(schema.read_bytes())
    comparison = tmp_path/'comparison.json'
    command = [sys.executable, str(SCRIPT_DIR/'openjiuwen_compatibility_bom.py'),
               '--previous-entry', str(previous_entry), '--current-entry', str(current_entry),
               '--previous-schema', str(retained_schema), '--current-schema', str(schema),
               '--comparison-output', str(comparison)]
    actual = subprocess.run(command, capture_output=True, text=True, timeout=20)
    assert actual.returncode == 0, actual.stderr
    assert json.loads(comparison.read_text()) == result
    schema.write_text('{"schema_version":"2.0"}', encoding='utf-8')
    rejected = subprocess.run(command, capture_output=True, text=True, timeout=20)
    assert rejected.returncode == 1
    assert json.loads(comparison.read_text())['status'] == 'SCHEMA_REVALIDATION_REQUIRED'
    evidence = os.environ.get('OBS_ACCEPTANCE_EVIDENCE_DIR')
    if evidence:
        output=Path(evidence); output.mkdir(parents=True, exist_ok=True)
        (output/'OJ-BOM-05.json').write_text(json.dumps(result, indent=2)+'\n', encoding='utf-8')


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


def test_real_depth_one_repository_cannot_claim_disjoint_history(tmp_path: Path) -> None:
    """OJ-BOM-02: real Git history, not a mocked shallow boolean."""
    import json
    import os
    import subprocess
    from openjiuwen_compatibility_bom import collect_repo_entry

    source = tmp_path / 'source'
    source.mkdir()

    def git(root: Path, *args: str, check: bool = True):
        return subprocess.run(['git', '-C', str(root), *args], check=check,
                              capture_output=True, text=True, encoding='utf-8', timeout=30)

    git(source, 'init', '-b', 'main')
    (source / 'pyproject.toml').write_text('[project]\nname="bom-fixture"\nversion="1.0.0"\n', encoding='utf-8')
    git(source, 'add', 'pyproject.toml')
    git(source, '-c', 'user.name=BOM fixture', '-c', 'user.email=bom@example.invalid',
        'commit', '-m', 'root fixture')
    ancestor = git(source, 'rev-parse', 'HEAD').stdout.strip()
    (source / 'note.txt').write_text('second commit\n', encoding='utf-8')
    git(source, 'add', 'note.txt')
    git(source, '-c', 'user.name=BOM fixture', '-c', 'user.email=bom@example.invalid',
        'commit', '-m', 'descendant fixture')
    tip = git(source, 'rev-parse', 'HEAD').stdout.strip()
    # file:// is required: Git ignores --depth for a plain local path clone.
    clone = tmp_path / 'depth-one'
    git(tmp_path, 'clone', '--depth=1', source.as_uri(), str(clone))
    assert git(clone, 'rev-parse', '--is-shallow-repository').stdout.strip() == 'true'
    missing = git(clone, 'merge-base', tip, ancestor, check=False)
    assert missing.returncode != 0
    assert missing.stdout.strip() == ''
    entry = collect_repo_entry('bom-fixture', clone)
    assert entry['commit'] == tip
    assert entry['is_shallow'] is True
    assert entry['fetch_depth'] == 'shallow; visible_commits=1'
    assert entry['history_relation_status'] == 'EVIDENCE_INSUFFICIENT'
    # The full source proves these are ancestor/descendant, not disjoint.
    assert git(source, 'merge-base', tip, ancestor).stdout.strip() == ancestor
    evidence_dir = os.environ.get('OBS_ACCEPTANCE_EVIDENCE_DIR')
    if evidence_dir:
        target = Path(evidence_dir)
        target.mkdir(parents=True, exist_ok=True)
        (target / 'OJ-BOM-02.json').write_text(json.dumps({
            'caseId': 'OJ-BOM-02', 'entry': entry, 'ancestor': ancestor,
            'fullMergeBase': ancestor, 'shallowMergeBaseExit': missing.returncode,
            'shallowMergeBaseStdout': missing.stdout.strip(), 'localFixtureOnly': True,
        }, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
