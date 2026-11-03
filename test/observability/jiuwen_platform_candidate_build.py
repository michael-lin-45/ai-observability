"""Current backend/UI inputs for the existing Jiuwen candidate pipeline; never activates services."""
import os
from pathlib import Path
import shutil
import subprocess
import zipfile
import jiuwen_candidate_build as gate


def export_tracked_subtree(origin, revision, subtree, destination):
    gate.require(not destination.exists(), 'PLATFORM_SOURCE_ALREADY_EXISTS')
    gate.require(gate.git(origin, 'rev-parse', 'HEAD') == revision, 'PLATFORM_ORIGIN_HEAD_DRIFT')
    gate.require(not gate.git(origin, 'diff', '--name-only', 'HEAD', '--', subtree), 'PLATFORM_SOURCE_DIRTY')
    gate.require(not gate.git(origin, 'ls-files', '--others', '--exclude-standard', '--', subtree), 'PLATFORM_SOURCE_UNTRACKED')
    names = subprocess.check_output(['git', '-C', str(origin), 'ls-files', '-z', '--', subtree]).decode().split('\0')
    prefix = subtree.rstrip('/') + '/'
    names = [name for name in names if name]
    gate.require(bool(names), 'PLATFORM_SOURCE_EMPTY')
    before = {}
    destination.mkdir(parents=True)
    for name in names:
        gate.require(name.startswith(prefix), 'PLATFORM_SOURCE_PATH')
        relative = name[len(prefix):]
        gate.require('..' not in Path(relative).parts and not Path(relative).is_absolute(), 'PLATFORM_SOURCE_PATH')
        source = gate.filesystem_path(origin / name); target = gate.filesystem_path(destination / relative)
        gate.require(source.is_file() and not source.is_symlink(), 'PLATFORM_SOURCE_NOT_REGULAR')
        for parent in source.parents:
            if parent == gate.filesystem_path(origin): break
            gate.require(not parent.is_symlink() and not (hasattr(parent, 'is_junction') and parent.is_junction()),
                         'PLATFORM_SOURCE_LINKED_DIRECTORY')
        target.parent.mkdir(parents=True, exist_ok=True)
        before[relative] = gate.sha(source)
        with source.open('rb') as stream, target.open('xb') as output: shutil.copyfileobj(stream, output)
        gate.require(gate.sha(target) == before[relative] and not target.samefile(source), 'PLATFORM_SOURCE_COPY')
    gate.require({name[len(prefix):]: gate.sha(origin / name) for name in names} == before, 'PLATFORM_ORIGIN_DRIFT')
    return {'commit': revision, 'subtree': subtree, 'tree': gate.git(origin, 'rev-parse', revision + ':' + subtree),
            'origin': str(origin), 'snapshot': str(destination), 'files': before}


def copy_dependencies(source, target):
    before = gate.complete_tree_manifest(source)
    gate.require(not target.exists(), 'PLATFORM_DEPENDENCIES_ALREADY_EXIST')
    shutil.copytree(gate.filesystem_path(source), gate.filesystem_path(target))
    gate.require(before == gate.complete_tree_manifest(source) == gate.complete_tree_manifest(target), 'PLATFORM_DEPENDENCY_COPY')
    return {'origin': str(source), 'snapshot': str(target), 'files': before}


def prepare(args, root, revisions):
    w = gate.W; platform = root / 'platform'; platform.mkdir()
    ui_revision = gate.pin(args.ui_source)
    sources = {}
    for name, origin, revision, subtree, target in (
            ('backend', w, revisions['worktree'], 'observability/backend', platform / 'w/observability/backend'),
            ('observability', w, revisions['worktree'], 'observability/frontend', platform / 'w/observability/frontend'),
            ('root-resources', w, revisions['worktree'], 'src/main/resources', platform / 'w/src/main/resources'),
            ('fixtures', w, revisions['worktree'], 'test/observability/fixtures', platform / 'w/test/observability/fixtures')):
        sources[name] = export_tracked_subtree(origin, revision, subtree, target)
    # A clean UI Git root is copied by tracked working bytes, independent of its developer outputs.
    sources['mobile'] = gate.export_source_snapshot(args.ui_source, platform / 'mobile')
    sources['mobile'].update(origin=str(args.ui_source), snapshot=str(platform / 'mobile'))
    dependencies = {}
    for name, source, target in (
            ('observability', w / 'observability/frontend/node_modules', platform / 'w/observability/frontend/node_modules'),
            ('mobile', args.ui_source / 'node_modules', platform / 'mobile/node_modules')):
        dependencies[name] = copy_dependencies(source, target)
    # Only absent cache files are copied. Existing qualified Jiuwen dependencies always win.
    cache_before = gate.cache_manifest(args.platform_cache_source)
    added = {}
    for relative, expected in cache_before.items():
        target = gate.filesystem_path(root / 'repository' / relative)
        if target.exists(): continue
        source = gate.filesystem_path(args.platform_cache_source / relative)
        gate.require(not source.is_symlink(), 'PLATFORM_CACHE_LINKED')
        target.parent.mkdir(parents=True, exist_ok=True)
        with source.open('rb') as stream, target.open('xb') as output: shutil.copyfileobj(stream, output)
        gate.require(gate.sha(target) == expected and not target.samefile(source), 'PLATFORM_CACHE_COPY')
        added[relative] = expected
    gate.require(cache_before == gate.cache_manifest(args.platform_cache_source), 'PLATFORM_CACHE_ORIGIN_DRIFT')
    gate.write(root / 'evidence/platform-cache-origin-before.json', cache_before)
    gate.write(root / 'evidence/platform-cache-added.json', added)
    gate.pin(args.ui_source, ui_revision)
    return {'uiOrigin': str(args.ui_source), 'uiCommit': ui_revision, 'sources': sources,
            'dependencies': dependencies, 'cacheOrigin': str(args.platform_cache_source),
            'node': shutil.which('node'), 'npm': shutil.which('npm.cmd')}


def verify_inputs(config):
    p = config['platform']
    gate.pin(Path(p['uiOrigin']), p['uiCommit'])
    for name, record in p['sources'].items():
        source = Path(record['snapshot'])
        gate.require({relative: gate.sha(source / relative) for relative in record['files']} == record['files'],
                     'PLATFORM_SNAPSHOT_DRIFT')
        origin = Path(record['origin'])
        prefix = '' if name == 'mobile' else record['subtree'] + '/'
        gate.require({relative: gate.sha(origin / (prefix + relative)) for relative in record['files']} == record['files'],
                     'PLATFORM_ORIGIN_BYTES_DRIFT')
    for record in p['dependencies'].values():
        gate.require(gate.complete_tree_manifest(Path(record['origin'])) == record['files'], 'PLATFORM_DEPENDENCY_ORIGIN_DRIFT')
        gate.require({relative: gate.sha(Path(record['snapshot']) / relative) for relative in record['files']} == record['files'],
                     'PLATFORM_DEPENDENCY_SNAPSHOT_DRIFT')
    before = __import__('json').loads((Path(config['root']) / 'evidence/platform-cache-origin-before.json').read_text(encoding='utf-8'))
    gate.require(before == gate.cache_manifest(Path(p['cacheOrigin'])), 'PLATFORM_SHARED_CACHE_CHANGED')


def build(config):
    gate.pin_executables(config)
    verify_inputs(config)
    root = Path(config['root']); p = config['platform']; evidence = root / 'evidence/platform'; evidence.mkdir()
    backend = Path(p['sources']['backend']['snapshot'])
    env = gate.build_environment(os.environ, Path(config['java']), root / 'temp')
    redis = '-Dfeat037.redis.executable=' + config['redis']
    command = [config['maven'], '-o', '-B', '-ntp', '-Dmaven.repo.local=' + str(root / 'repository'),
               '-Djava.io.tmpdir=' + env['TEMP'], redis, '-Dbank.business-result.vertical.enabled=true',
               '-Dbank.business-result.adapter.project=' + str(root / 'a1'),
               '-Dbank.business-result.repository=' + str(root / 'repository'), 'clean', 'package']
    backend_evidence = evidence / 'backend'; backend_evidence.mkdir()
    gate.write(backend_evidence / 'source-before.json', gate.source_manifest(backend))
    actual = gate.owned_command(command, backend, env, backend_evidence / 'maven.log')
    gate.require(actual['actual_exit'] == 0, 'PLATFORM_BACKEND_BUILD_FAILED')
    outputs = sorted((backend.parents[1] / 'tmp/test/maven-targets/observability-backend').glob('target-*'))
    gate.require(len(outputs) == 1, 'PLATFORM_BACKEND_FRESH_OUTPUT_AMBIGUOUS')
    target = outputs[0]
    suites = gate.read_reports({'backend': target / 'surefire-reports'}, backend_evidence / 'xml')
    gate.require(bool(suites) and sum(s['tests'] for s in suites) > 0
                 and all(s['failures'] == 0 and s['errors'] == 0 for s in suites), 'PLATFORM_BACKEND_XML_FAILED')
    jars = [f for f in target.glob('*.jar') if not f.name.endswith('.original')]
    gate.require(len(jars) == 1, 'PLATFORM_BACKEND_JAR_AMBIGUOUS'); artifact = jars[0]
    classes = {}
    with zipfile.ZipFile(artifact) as jar:
        gate.require(jar.testzip() is None, 'PLATFORM_BACKEND_JAR_CRC')
        for f in (target / 'classes').rglob('*'):
            if f.is_file():
                relative = f.relative_to(target / 'classes').as_posix()
                gate.require(jar.read('BOOT-INF/classes/' + relative) == f.read_bytes(), 'PLATFORM_BACKEND_CLASS_RESOURCE_MISMATCH')
                classes[relative] = gate.sha(f)
    gate.require(any(name.endswith('.class') for name in classes), 'PLATFORM_BACKEND_CLASSES_EMPTY')
    result = {'artifact': str(artifact), 'sha256': gate.sha(artifact), 'source_commit': config['revisions']['worktree'],
              'tests': [sum(s[key] for s in suites) for key in ('tests', 'failures', 'errors', 'skipped')],
              'actualExit': actual['actual_exit'], 'suites': suites, 'classesResources': classes}
    gate.write(backend_evidence / 'result.json', result)
    ui = {}
    for name in ('mobile', 'observability'):
        source = Path(p['sources'][name]['snapshot']); output = evidence / name; output.mkdir()
        child_env = dict(env)
        for key in list(child_env):
            if key.startswith('VITE_') or key.startswith('OBS_'): child_env.pop(key)
        child_env.update(VITE_API_PATH='/api/bank/chat', VITE_OBS_BASE='/obs-api', VITE_BASE='/')
        gate.require(not (source / 'dist').exists(), 'PLATFORM_UI_OUTPUT_ALREADY_EXISTS')
        actual_ui = gate.owned_command([p['npm'], 'run', 'build'], source, child_env, output / 'build.log')
        gate.require(actual_ui['actual_exit'] == 0 and (source / 'dist/index.html').is_file(), 'PLATFORM_UI_BUILD_FAILED')
        ui[name] = {'root': str(source / 'dist'), 'files': gate.complete_tree_manifest(source / 'dist'), 'mode': 'frozen-build'}
        gate.write(output / 'result.json', {'actualExit': actual_ui['actual_exit'], **ui[name]})
    verify_inputs(config)
    gate.write(backend_evidence / 'source-after.json', gate.source_manifest(backend))
    gate.pin_executables(config)
    return {'backend': result, 'ui': ui,
            'uiRuntimeSource': p['dependencies']['observability']['snapshot'], 'node': p['node']}
