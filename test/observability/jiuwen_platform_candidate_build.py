"""Current backend/UI inputs for the existing Jiuwen candidate pipeline; never activates services."""
import os
from pathlib import Path
import shutil
import subprocess
import zipfile
import jiuwen_candidate_build as gate


def export_tracked_file(origin, revision, relative, destination):
    gate.require(not destination.exists(), 'PLATFORM_FIXTURE_ALREADY_EXISTS')
    gate.require(gate.git(origin, 'rev-parse', 'HEAD') == revision, 'PLATFORM_ORIGIN_HEAD_DRIFT')
    gate.require(gate.git(origin, 'ls-files', '--', relative) == relative, 'PLATFORM_FIXTURE_NOT_TRACKED')
    gate.require(not gate.git(origin, 'diff', '--name-only', 'HEAD', '--', relative), 'PLATFORM_SOURCE_DIRTY')
    source = origin / relative
    gate.require(source.is_file() and not source.is_symlink(), 'PLATFORM_SOURCE_NOT_REGULAR')
    before = gate.sha(source); destination.parent.mkdir(parents=True, exist_ok=True)
    with source.open('rb') as stream, destination.open('xb') as output: shutil.copyfileobj(stream, output)
    gate.require(gate.sha(destination) == gate.sha(source) == before and not destination.samefile(source),
                 'PLATFORM_FIXTURE_COPY')
    return {'commit': revision, 'origin': str(origin), 'subtree': str(Path(relative).parent).replace('\\', '/'),
            'snapshot': str(destination.parent), 'files': {destination.name: before},
            'gitBlob': gate.git(origin, 'rev-parse', revision + ':' + relative)}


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


def dependency_payload(files, build_output):
    if build_output is None: return files
    gate.require(build_output == '.cache/tsc-node', 'PLATFORM_UNSUPPORTED_DEPENDENCY_BUILD_OUTPUT')
    return {name: value for name, value in files.items() if not name.startswith(build_output + '/')}


def compiler_output(source):
    path = source / 'tsconfig.node.json'
    if not path.exists(): return None
    config = __import__('json').loads(path.read_text(encoding='utf-8'))
    options = config.get('compilerOptions', {})
    gate.require(options.get('composite') is True and options.get('outDir') == 'node_modules/.cache/tsc-node'
                 and options.get('tsBuildInfoFile') == 'node_modules/.cache/tsc-node/tsconfig.node.tsbuildinfo'
                 and config.get('include') == ['vite.config.ts'], 'PLATFORM_COMPILER_OUTPUT_CONTRACT_CHANGED')
    return '.cache/tsc-node'


def copy_dependencies(source, target, build_output=None):
    before = gate.complete_tree_manifest(source)
    inputs = dependency_payload(before, build_output)
    gate.require(not target.exists(), 'PLATFORM_DEPENDENCIES_ALREADY_EXIST')
    target.mkdir(parents=True)
    for relative, expected in inputs.items():
        src = gate.filesystem_path(source / relative); dst = gate.filesystem_path(target / relative)
        dst.parent.mkdir(parents=True, exist_ok=True)
        with src.open('rb') as stream, dst.open('xb') as output: shutil.copyfileobj(stream, output)
        gate.require(gate.sha(dst) == expected and not dst.samefile(src), 'PLATFORM_DEPENDENCY_COPY')
    gate.require(before == gate.complete_tree_manifest(source)
                 and inputs == gate.complete_tree_manifest(target), 'PLATFORM_DEPENDENCY_COPY')
    return {'origin': str(source), 'snapshot': str(target), 'files': inputs,
            'originFiles': before, 'buildOutput': build_output}


def verify_dependency(record):
    gate.require(gate.complete_tree_manifest(Path(record['origin'])) == record.get('originFiles', record['files']),
                 'PLATFORM_DEPENDENCY_ORIGIN_DRIFT')
    current = gate.complete_tree_manifest(Path(record['snapshot']))
    gate.require(dependency_payload(current, record.get('buildOutput')) == record['files'],
                 'PLATFORM_DEPENDENCY_SNAPSHOT_DRIFT')


def prepare(args, root, revisions):
    w = gate.W; platform = root / 'platform'; platform.mkdir()
    ui_revision = gate.pin(args.ui_source)
    sources = {}
    for name, origin, revision, subtree, target in (
            ('backend', w, revisions['worktree'], 'observability/backend', platform / 'w/observability/backend'),
            ('observability', w, revisions['worktree'], 'observability/frontend', platform / 'w/observability/frontend'),
            ('root-resources', w, revisions['worktree'], 'src/main/resources', platform / 'w/src/main/resources'),
            ('collector', w, revisions['worktree'], 'observability/otel-collector', platform / 'w/observability/otel-collector'),
            ('prometheus', w, revisions['worktree'], 'observability/prometheus', platform / 'w/observability/prometheus'),
            ('fixtures', w, revisions['worktree'], 'test/observability/fixtures', platform / 'w/test/observability/fixtures')):
        sources[name] = export_tracked_subtree(origin, revision, subtree, target)
    workbook = 'docs/specs/AI_Agent可观测指标体系_整合_0830V10_整改版_0910全链路口径同步_公式修复.xlsx'
    sources['dictionary'] = export_tracked_file(w, revisions['worktree'], workbook, platform / 'w' / workbook)
    inventory = args.upstream_inventory.resolve()
    inventory_origin = inventory.parents[1]; inventory_revision = gate.git(inventory_origin, 'rev-parse', 'HEAD')
    relative = inventory.relative_to(inventory_origin).as_posix()
    gate.require(gate.git(inventory_origin, 'ls-files', '--', relative) == relative
                 and not gate.git(inventory_origin, 'diff', '--name-only', 'HEAD', '--', relative),
                 'PLATFORM_UPSTREAM_INVENTORY_NOT_CLEAN_TRACKED')
    inventory_input = {'path': str(inventory), 'sha256': gate.sha(inventory), 'origin': str(inventory_origin),
                       'commit': inventory_revision, 'relative': relative,
                       'gitBlob': gate.git(inventory_origin, 'rev-parse', inventory_revision + ':' + relative)}
    schema = platform / 'pinned-inputs/spring-only-92afed9.sql'; schema.parent.mkdir()
    schema_ref = '92afed9:observability/backend/src/main/resources/schema.sql'
    raw = subprocess.check_output(['git', '-C', str(w), 'cat-file', 'blob', schema_ref])
    with schema.open('xb') as output: output.write(raw)
    gate.require(gate.sha(schema) == '71710d729c4d6e1798606e7afb2bf645796e41e53993d40fe8f8e161ea55e4aa',
                 'PLATFORM_HISTORICAL_SCHEMA_SHA_MISMATCH')
    schema_input = {'path': str(schema), 'sha256': gate.sha(schema), 'origin': str(w), 'object': schema_ref,
                    'gitBlob': gate.git(w, 'rev-parse', schema_ref)}
    # A clean UI Git root is copied by tracked working bytes, independent of its developer outputs.
    sources['mobile'] = gate.export_source_snapshot(args.ui_source, platform / 'mobile')
    sources['mobile'].update(origin=str(args.ui_source), snapshot=str(platform / 'mobile'))
    dependencies = {}
    for name, source, target in (
            ('observability', w / 'observability/frontend/node_modules', platform / 'w/observability/frontend/node_modules'),
            ('mobile', args.ui_source / 'node_modules', platform / 'mobile/node_modules')):
        project = platform / 'mobile' if name == 'mobile' else platform / 'w/observability/frontend'
        dependencies[name] = copy_dependencies(source, target, compiler_output(project))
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
            'inventory': inventory_input, 'historicalSchema': schema_input,
            'dependencies': dependencies, 'cacheOrigin': str(args.platform_cache_source),
            'node': shutil.which('node'), 'npm': shutil.which('npm.cmd')}


def verify_inputs(config):
    p = config['platform']
    gate.pin(Path(p['uiOrigin']), p['uiCommit'])
    inventory = p['inventory']; origin = Path(inventory['origin'])
    gate.require(gate.git(origin, 'rev-parse', 'HEAD') == inventory['commit']
                 and not gate.git(origin, 'diff', '--name-only', 'HEAD', '--', inventory['relative'])
                 and gate.sha(Path(inventory['path'])) == inventory['sha256'], 'PLATFORM_INVENTORY_DRIFT')
    schema = p['historicalSchema']
    gate.require(gate.sha(Path(schema['path'])) == schema['sha256']
                 and gate.git(Path(schema['origin']), 'rev-parse', schema['object']) == schema['gitBlob'],
                 'PLATFORM_HISTORICAL_SCHEMA_DRIFT')
    for name, record in p['sources'].items():
        source = Path(record['snapshot'])
        gate.require({relative: gate.sha(source / relative) for relative in record['files']} == record['files'],
                     'PLATFORM_SNAPSHOT_DRIFT')
        origin = Path(record['origin'])
        prefix = '' if name == 'mobile' else record['subtree'] + '/'
        gate.require({relative: gate.sha(origin / (prefix + relative)) for relative in record['files']} == record['files'],
                     'PLATFORM_ORIGIN_BYTES_DRIFT')
    for record in p['dependencies'].values():
        verify_dependency(record)
    before = __import__('json').loads((Path(config['root']) / 'evidence/platform-cache-origin-before.json').read_text(encoding='utf-8'))
    gate.require(before == gate.cache_manifest(Path(p['cacheOrigin'])), 'PLATFORM_SHARED_CACHE_CHANGED')


def build_backend(config, evidence):
    root = Path(config['root']); p = config['platform']
    backend = Path(p['sources']['backend']['snapshot'])
    env = gate.build_environment(os.environ, Path(config['java']), root / 'temp')
    redis = '-Dfeat037.redis.executable=' + config['redis']
    command = [config['maven'], '-o', '-B', '-ntp', '-Dmaven.repo.local=' + str(root / 'repository'),
               '-Djava.io.tmpdir=' + env['TEMP'], redis, '-Dbank.business-result.vertical.enabled=true',
               '-Dbank.business-result.adapter.project=' + str(root / 'a1'),
               '-Dbank.business-result.repository=' + str(root / 'repository'), 'clean', 'package']
    command[4:4] = ['-Dlocal46.upstream.inventory=' + p['inventory']['path'],
                    '-Dlocal46.upstream.inventorySha256=' + p['inventory']['sha256'],
                    '-Dlocal46.pinned.schema=' + p['historicalSchema']['path']]
    backend_evidence = evidence / 'backend'; backend_evidence.mkdir()
    gate.write(backend_evidence / 'source-before.json', gate.source_manifest(backend))
    actual = gate.owned_command(command, backend, env, backend_evidence / 'maven.log')
    gate.write(backend_evidence / 'source-after.json', gate.source_manifest(backend))
    outputs = sorted((backend.parents[1] / 'tmp/test/maven-targets/observability-backend').glob('target-*'))
    gate.require(len(outputs) == 1, 'PLATFORM_BACKEND_FRESH_OUTPUT_AMBIGUOUS')
    target = outputs[0]
    suites = gate.read_reports({'backend': target / 'surefire-reports'}, backend_evidence / 'xml')
    gate.write(backend_evidence / 'test-result.json', {'actual': actual, 'suites': suites,
               'sourceStable': gate.source_manifest(backend) == __import__('json').loads(
                   (backend_evidence / 'source-before.json').read_text(encoding='utf-8'))})
    gate.require(actual['actual_exit'] == 0, 'PLATFORM_BACKEND_BUILD_FAILED')
    gate.require(gate.source_manifest(backend) == __import__('json').loads(
        (backend_evidence / 'source-before.json').read_text(encoding='utf-8')), 'PLATFORM_BACKEND_SOURCE_DRIFT')
    gate.require(bool(suites) and sum(s['tests'] for s in suites) > 0
                 and all(s['failures'] == 0 and s['errors'] == 0 for s in suites), 'PLATFORM_BACKEND_XML_FAILED')
    jars = [f for f in target.glob('*.jar') if not f.name.endswith('.original')]
    gate.require(len(jars) == 1, 'PLATFORM_BACKEND_JAR_AMBIGUOUS'); artifact = jars[0]
    classes = {}; embedded = {}
    with zipfile.ZipFile(artifact) as jar:
        gate.require(jar.testzip() is None, 'PLATFORM_BACKEND_JAR_CRC')
        for name in jar.namelist():
            if name.startswith('BOOT-INF/lib/') and name.endswith('.jar'):
                embedded[name] = __import__('hashlib').sha256(jar.read(name)).hexdigest()
        for f in (target / 'classes').rglob('*'):
            if f.is_file():
                relative = f.relative_to(target / 'classes').as_posix()
                gate.require(jar.read('BOOT-INF/classes/' + relative) == f.read_bytes(), 'PLATFORM_BACKEND_CLASS_RESOURCE_MISMATCH')
                classes[relative] = gate.sha(f)
    gate.require(any(name.endswith('.class') for name in classes), 'PLATFORM_BACKEND_CLASSES_EMPTY')
    result = {'artifact': str(artifact), 'sha256': gate.sha(artifact), 'source_commit': config['revisions']['worktree'],
              'tests': [sum(s[key] for s in suites) for key in ('tests', 'failures', 'errors', 'skipped')],
              'actualExit': actual['actual_exit'], 'suites': suites, 'classesResources': classes,
              'embeddedDependencies': embedded}
    gate.write(backend_evidence / 'result.json', result)
    return result


def build(config):
    gate.pin_executables(config); verify_inputs(config)
    root = Path(config['root']); p = config['platform']; evidence = root / 'evidence/platform'; evidence.mkdir()
    env = gate.build_environment(os.environ, Path(config['java']), root / 'temp')
    if config.get('qualifiedBuildReuse'):
        import jiuwen_qualified_build_reuse as reuse
        result = reuse.backend(root, config, evidence)
    else:
        result = build_backend(config, evidence)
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
        dependencies = p['dependencies'][name]; output_prefix = dependencies.get('buildOutput')
        generated = {key: digest for key, digest in gate.complete_tree_manifest(Path(dependencies['snapshot'])).items()
                     if output_prefix and key.startswith(output_prefix + '/')}
        gate.write(output / 'result.json', {'actualExit': actual_ui['actual_exit'], **ui[name],
                   'compilerOutputDirectory': output_prefix, 'compilerOutputs': generated})
    verify_inputs(config)
    gate.pin_executables(config)
    return {'backend': result, 'ui': ui,
            'uiRuntimeSource': p['dependencies']['observability']['snapshot'], 'node': p['node']}
