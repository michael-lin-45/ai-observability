"""Reuse successful complete gates, retaining original execution windows and failed producer receipts."""
import hashlib
import json
import os
from pathlib import Path
import shutil
import stat
import xml.etree.ElementTree as ET
import zipfile
import psutil
import jiuwen_candidate_build as gate


def read_json(path): return json.loads(path.read_text(encoding='utf-8'))


def successful_actual(actual, maven, ending):
    gate.require(type(actual.get('actual_exit')) is int and actual['actual_exit'] == 0 and actual.get('primaryError') is None
                 and actual.get('cleanupErrors') == [] and actual.get('ownedStillRunning') == [], 'QUALIFIED_ORIGINAL_EXECUTION_FAILED')
    command = actual['command']
    gate.require(command[0] == maven and command[-2:] == ['clean', ending]
                 and not any(arg.startswith(('-Dtest', '-DskipTests', '-Dmaven.test.skip', '-Dsurefire')) for arg in command),
                 'QUALIFIED_NOT_WHOLE_FRESH_GATE')
    for identity in actual['ownedIdentities']:
        try:
            process = psutil.Process(identity['pid'])
            gate.require(abs(process.create_time() - identity['created']) > .001 or not process.is_running(),
                         'QUALIFIED_ORIGINAL_PROCESS_ALIVE')
        except psutil.NoSuchProcess: pass


def xml_rows(phase, modules):
    rows = []
    for module in modules:
        rows.extend(gate.inspect_report(module, p) for p in gate.filesystem_path(phase / 'xml' / module).glob('TEST-*.xml'))
    return sorted(rows, key=lambda row: (row['module'], row['suite']))


def read_successful_stage(phase, expected, maven):
    row = read_json(phase / 'result.json'); actual = read_json(phase / 'actual-exit.json')
    gate.require(row == expected and all(row.get(k) == v for k, v in actual.items()), 'QUALIFIED_STAGE_RECEIPT_CHANGED')
    successful_actual(actual, maven, 'package' if phase.name == 'six-suts' else 'install'); gate.validate_stage(row)
    gate.require(gate.sha(phase / 'maven.log') == row['logSha256'], 'QUALIFIED_STAGE_LOG_CHANGED')
    gate.require(xml_rows(phase, row['requiredModules']) == sorted(row['suites'], key=lambda r: (r['module'], r['suite'])),
                 'QUALIFIED_STAGE_XML_CHANGED')
    return row


def verify_backend_artifact(row):
    artifact = gate.filesystem_path(Path(row['artifact']))
    gate.require(not artifact.is_symlink() and gate.sha(artifact) == row['sha256'], 'QUALIFIED_BACKEND_JAR_CHANGED')
    with zipfile.ZipFile(artifact) as jar:
        gate.require(jar.testzip() is None, 'QUALIFIED_BACKEND_JAR_CRC')
        classes = {name[len('BOOT-INF/classes/'):]: hashlib.sha256(jar.read(name)).hexdigest()
                   for name in jar.namelist() if name.startswith('BOOT-INF/classes/') and not name.endswith('/')}
        embedded = {name: hashlib.sha256(jar.read(name)).hexdigest() for name in jar.namelist()
                    if name.startswith('BOOT-INF/lib/') and name.endswith('.jar')}
        gate.require(classes == row['classesResources'] and embedded == row['embeddedDependencies'],
                     'QUALIFIED_BACKEND_CLASS_OR_DEPENDENCY_CHANGED')


def dependency_jars(phase, origin, root):
    dependencies = {}
    for path in gate.filesystem_path(phase / 'xml').rglob('TEST-*.xml'):
        for prop in ET.parse(path).getroot().findall('properties/property'):
            if prop.get('name') != 'surefire.test.class.path': continue
            for value in prop.get('value', '').split(os.pathsep):
                jar = Path(value).resolve()
                if jar.suffix.lower() != '.jar': continue
                gate.require(jar.is_relative_to(origin), 'QUALIFIED_EXTERNAL_DEPENDENCY')
                key = jar.relative_to(origin).as_posix()
                if key in dependencies: continue
                digest = gate.sha(jar)
                if key.startswith('repository/'):
                    gate.require(gate.sha(root / key) == digest, 'QUALIFIED_DEPENDENCY_JAR_CHANGED')
                dependencies[key] = digest
    return dependencies


def qualify(root, config, origin):
    """No original attestation is invented. This returns a new, timestamped reuse qualification."""
    import jiuwen_platform_candidate_build as platform
    root = root.resolve(); origin = origin.resolve(); gate.require(root != origin, 'QUALIFIED_SAME_ROOT')
    old = read_json(origin / 'preflight.json'); summary = read_json(origin / 'evidence/build-summary.json')
    gate.require(old['sourceMode'] == config['sourceMode'] == 'snapshot' and summary['complete'] is False
                 and summary['scope'] == 'C04 artifact gate only; native NOT_RUN'
                 and set(summary['stages']) == set(gate.CERT_STAGES), 'QUALIFIED_STAGE_SET_INCOMPLETE')
    gate.require(all(old['revisions'][k] == config['revisions'][k] for k in ('runtime', 'solution', 'core'))
                 and old['coreSha256'] == config['coreSha256'], 'QUALIFIED_JAVA_SOURCE_CHANGED')
    gate.require(old['executableInputs'] == config['executableInputs'] and old['unsupportedRedis'] == config['unsupportedRedis'],
                 'QUALIFIED_EXECUTABLE_INPUT_CHANGED')
    gate.pin_executables(config); gate.pin_build_sources(origin, old); gate.pin_build_sources(root, config)
    for subtree in (gate.A1, 'observability/backend', 'src/main/resources', 'test/observability/fixtures',
                    'observability/otel-collector', 'observability/prometheus', 'observability/frontend'):
        gate.require(gate.git(gate.W, 'rev-parse', old['revisions']['worktree'] + ':' + subtree)
                     == gate.git(gate.W, 'rev-parse', config['revisions']['worktree'] + ':' + subtree), 'QUALIFIED_W_BUILD_SOURCE_CHANGED')
    before = read_json(origin / 'evidence/all-source-before.json')
    gate.require(set(before) == {'runtime', 'solution', 'a1', 'test'}
                 and before == {name: gate.source_manifest(origin / name) for name in before}
                 == {name: gate.source_manifest(root / name) for name in before}, 'QUALIFIED_SOURCE_BYTES_CHANGED')
    cache = gate.complete_tree_manifest(origin / 'repository')
    gate.require(cache == gate.complete_tree_manifest(root / 'repository'), 'QUALIFIED_DEPENDENCY_CLOSURE_CHANGED')
    gate.require(read_json(origin / 'evidence/shared-cache-before.json') == gate.cache_manifest(Path(old['sharedCache'])),
                 'QUALIFIED_ORIGINAL_CACHE_CHANGED')
    old_platform = old['platform']; new_platform = config['platform']
    gate.require(old_platform['uiCommit'] == new_platform['uiCommit'] and old_platform['inventory'] == new_platform['inventory'],
                 'QUALIFIED_PLATFORM_INPUT_CHANGED')
    old_schema = old_platform['historicalSchema']; new_schema = new_platform['historicalSchema']
    gate.require(old_schema['sha256'] == new_schema['sha256'] == gate.sha(Path(old_schema['path']))
                 and old_schema['gitBlob'] == new_schema['gitBlob'], 'QUALIFIED_HISTORICAL_SCHEMA_CHANGED')
    for name, record in old_platform['sources'].items():
        gate.require(record['files'] == new_platform['sources'][name]['files']
                     == {p: gate.sha(Path(record['snapshot']) / p) for p in record['files']}, 'QUALIFIED_PLATFORM_SOURCE_CHANGED')
    for name, record in old_platform['dependencies'].items():
        output = platform.compiler_output(Path(old_platform['sources'][name]['snapshot']))
        gate.require(new_platform['dependencies'][name]['files'] == platform.dependency_payload(record['files'], output)
                     == platform.dependency_payload(gate.complete_tree_manifest(Path(record['snapshot'])), output)
                     and platform.dependency_payload(new_platform['dependencies'][name]['originFiles'], output)
                     == platform.dependency_payload(record['files'], output), 'QUALIFIED_NODE_LIBRARY_CHANGED')
    gate.require(read_json(origin / 'evidence/platform-cache-origin-before.json')
                 == read_json(root / 'evidence/platform-cache-origin-before.json'), 'QUALIFIED_PLATFORM_CACHE_CHANGED')
    stage_roots = {'ext': gate.OUTPUT_MODULES[4], 'bank-common': gate.OUTPUT_MODULES[5], 'a1': 'a1',
                   'six-suts': 'solution/common/example/bank-intent-acceptance-demo'}
    records = {}; dependencies = {}
    for name, relative in stage_roots.items():
        phase = origin / 'evidence' / name; row = read_successful_stage(phase, summary['stages'][name], config['maven'])
        gate.require(read_json(phase / 'source-before.json') == read_json(phase / 'source-after.json')
                     == gate.source_manifest(origin / relative) == gate.source_manifest(root / relative), 'QUALIFIED_STAGE_SOURCE_CHANGED')
        records[name] = {'resultSha256': gate.sha(phase / 'result.json'), 'exitSha256': gate.sha(phase / 'actual-exit.json'),
                         'xml': row['suites'], 'logSha256': row['logSha256']}
        dependencies.update(dependency_jars(phase, origin, root))
    outputs = {}
    for module in gate.OUTPUT_MODULES[4:]:
        target = origin / module / 'target'; classes = gate.complete_tree_manifest(target / 'classes')
        gate.require(any(p.endswith('.class') for p in classes), 'QUALIFIED_CLASSES_MISSING')
        outputs.update({module + '/target/classes/' + p: digest for p, digest in classes.items()})
        jars = list(gate.filesystem_path(target).glob('*.jar')); gate.require(bool(jars), 'QUALIFIED_JAR_MISSING')
        outputs.update({module + '/target/' + p.name: gate.sha(p) for p in jars})
    phase = origin / 'evidence/platform/backend'; backend = read_json(phase / 'result.json')
    dependencies.update(dependency_jars(phase, origin, root))
    gate.require(all(key.startswith('repository/') or outputs.get(key) == value for key, value in dependencies.items()),
                 'QUALIFIED_REACTOR_DEPENDENCY_CHANGED')
    actual = read_json(phase / 'actual-exit.json'); successful_actual(actual, config['maven'], 'package')
    test_result = read_json(phase / 'test-result.json')
    gate.require(test_result['actual'] == actual and test_result['sourceStable'] is True
                 and backend['actualExit'] == 0 and backend['tests'][0] > 0 and backend['tests'][1:3] == [0, 0],
                 'QUALIFIED_BACKEND_FULL_FAILED')
    gate.require([sum(row[key] for row in backend['suites']) for key in ('tests', 'failures', 'errors', 'skipped')]
                 == backend['tests'] and '-Dbank.business-result.vertical.enabled=true' in actual['command'],
                 'QUALIFIED_BACKEND_COUNTER_OR_VERTICAL_CONTRACT_CHANGED')
    gate.require(xml_rows(phase, ['backend']) == sorted(backend['suites'], key=lambda r: (r['module'], r['suite']))
                 == sorted(test_result['suites'], key=lambda r: (r['module'], r['suite'])), 'QUALIFIED_BACKEND_XML_CHANGED')
    gate.require(read_json(phase / 'source-before.json') == read_json(phase / 'source-after.json')
                 == gate.source_manifest(Path(old_platform['sources']['backend']['snapshot'])), 'QUALIFIED_BACKEND_SOURCE_CHANGED')
    verify_backend_artifact(backend)
    return {'originRoot': str(origin), 'originalPipelineComplete': False,
            'scope': 'successful complete gates reused, original execution windows retained; not new test executions',
            'originalPreflightSha256': gate.sha(origin / 'preflight.json'),
            'originalSummarySha256': gate.sha(origin / 'evidence/build-summary.json'),
            'stages': records, 'outputs': outputs, 'dependencyJars': dependencies,
            'backend': {'resultSha256': gate.sha(phase / 'result.json'), 'exitSha256': gate.sha(phase / 'actual-exit.json'),
                        'testResultSha256': gate.sha(phase / 'test-result.json'), 'logSha256': gate.sha(phase / 'maven.log'),
                        'artifactSha256': backend['sha256']}}


def materialize(root, config):
    expected = config['qualifiedBuildReuse']; origin = Path(expected['originRoot'])
    gate.require(qualify(root, config, origin) == expected, 'QUALIFIED_REUSE_DRIFT')
    for relative, digest in expected['outputs'].items():
        source = gate.filesystem_path(origin / relative); target = gate.filesystem_path(root / relative)
        gate.require(not target.exists(), 'QUALIFIED_OUTPUT_ALREADY_EXISTS'); target.parent.mkdir(parents=True, exist_ok=True)
        with source.open('rb') as stream, target.open('xb') as output: shutil.copyfileobj(stream, output)
        gate.require(gate.sha(target) == digest and not target.samefile(source), 'QUALIFIED_OUTPUT_COPY')
        target.chmod(stat.S_IREAD)
    for name in expected['stages']:
        source = origin / 'evidence' / name; target = root / 'evidence' / name
        gate.require(not target.exists(), 'QUALIFIED_RECEIPT_ALREADY_EXISTS')
        shutil.copytree(gate.filesystem_path(source), gate.filesystem_path(target))
        gate.require(gate.complete_tree_manifest(source) == gate.complete_tree_manifest(target), 'QUALIFIED_RECEIPT_COPY')
    gate.require(qualify(root, config, origin) == expected, 'QUALIFIED_POST_COPY_DRIFT')
    gate.write(root / 'evidence/qualified-build-reuse.json', {
        'capturedAtUtc': gate.datetime.datetime.now(gate.datetime.timezone.utc).isoformat(), **expected})


def backend(root, config, evidence):
    expected = config['qualifiedBuildReuse']; origin = Path(expected['originRoot'])
    gate.require(qualify(root, config, origin) == expected, 'QUALIFIED_BACKEND_REUSE_DRIFT')
    source = origin / 'evidence/platform/backend'; target = evidence / 'backend'
    gate.require(not target.exists(), 'QUALIFIED_BACKEND_RECEIPT_ALREADY_EXISTS')
    shutil.copytree(gate.filesystem_path(source), gate.filesystem_path(target))
    gate.require(gate.complete_tree_manifest(source) == gate.complete_tree_manifest(target), 'QUALIFIED_BACKEND_RECEIPT_COPY')
    row = read_json(source / 'result.json'); verify_backend_artifact(row)
    gate.write(target / 'reuse.json', {'scope': expected['scope'], 'originRoot': str(origin),
                                     'originalCompileWorktreeCommit': row['source_commit'], **expected['backend']})
    return row
