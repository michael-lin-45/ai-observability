"""R37-C04 five-stage isolated fresh build; artifact gate only, no native activation.

prepare supports independent source worktrees or create-only real source snapshots/cache and a Git-exact A1 export.
build refuses re-entry, archives every XML immediately, then freezes/verifies a new release.
"""
import argparse
import hashlib
import importlib.util
import io
import json
import os
from pathlib import Path
import shutil
import stat
import subprocess
import time
import datetime
import xml.etree.ElementTree as ET
import zipfile
import psutil

from jiuwen_shadow_first_create import require, Rejected

W = Path(__file__).resolve().parents[2]
A1 = 'demo/mobile-bank-jiuwen-java/adapter/business-result'
ROLES = ('intent','balance','transfer','wealth-advisor','wealth-purchase','general-assistant')
OUTPUT_DIRS = {'target','.git','logs','node_modules','dist','coverage','.cache','.vite','test-results','playwright-report'}


def write(path,value):
    with path.open('x',encoding='utf-8') as output:json.dump(value,output,ensure_ascii=False,indent=2)


def filesystem_path(root):
    # Win32's ordinary path spelling can report an existing >260-character input as missing.
    # Keep every input/relative identity; use the extended spelling only for filesystem IO.
    if os.name == 'nt':
        value = os.path.abspath(root)
        if not value.startswith('\\\\?\\'):
            value = ('\\\\?\\UNC\\' + value[2:]) if value.startswith('\\\\') else ('\\\\?\\' + value)
        root = Path(value)
    return root


def sha(path):
    return hashlib.sha256(filesystem_path(Path(path)).read_bytes()).hexdigest()


def source_manifest(root):
    root = filesystem_path(root)
    require(root.exists() and root.is_dir(),'SOURCE_ROOT_MISSING')
    def linked(path):return path.is_symlink() or (hasattr(path,'is_junction') and path.is_junction())
    require(not linked(root),'LINKED_SOURCE_ROOT')
    def unreadable(error):raise Rejected('SOURCE_SCAN_FAILED') from error
    result={}
    for base,dirs,files in os.walk(root,onerror=unreadable):
        rel=Path(base).relative_to(root)
        if 'src' not in rel.parts:dirs[:]=[d for d in dirs if d not in OUTPUT_DIRS]
        for name in dirs:require(not linked(Path(base)/name),'LINKED_SOURCE_DIRECTORY')
        for name in files:
            if name=='.git' or ('src' not in rel.parts and name=='.flattened-pom.xml'):continue
            path=Path(base)/name
            require(not path.is_symlink(),'LINKED_SOURCE_INPUT')
            result[path.relative_to(root).as_posix()]=sha(path)
    require(bool(result),'SOURCE_INPUTS_EMPTY');return result


def cache_manifest(root):
    root = filesystem_path(root)
    return {p.relative_to(root).as_posix():sha(p) for p in root.rglob('*') if p.is_file()}


def complete_tree_manifest(root):
    root = filesystem_path(root); require(root.is_dir(), 'TREE_INPUT_MISSING')
    require(not root.is_symlink() and not (hasattr(root, 'is_junction') and root.is_junction()), 'TREE_LINKED_ROOT')
    result = {}
    def unreadable(error): raise Rejected('TREE_SCAN_FAILED') from error
    for base, dirs, files in os.walk(root, onerror=unreadable):
        for name in [*dirs, *files]:
            path = Path(base) / name
            require(not path.is_symlink() and not (hasattr(path, 'is_junction') and path.is_junction()), 'TREE_LINKED_INPUT')
        for name in files:
            path = Path(base) / name; require(path.is_file(), 'TREE_INPUT_NOT_REGULAR')
            result[path.relative_to(root).as_posix()] = sha(path)
    require(bool(result), 'TREE_INPUT_EMPTY'); return result


def freeze_tree(source, target):
    require(not target.exists(), 'FROZEN_TREE_ALREADY_EXISTS')
    before = complete_tree_manifest(source); target.mkdir(parents=True)
    for relative, expected in before.items():
        src = filesystem_path(source / relative); dst = filesystem_path(target / relative)
        dst.parent.mkdir(parents=True, exist_ok=True)
        with src.open('rb') as stream, dst.open('xb') as output: shutil.copyfileobj(stream, output)
        require(not dst.samefile(src) and sha(dst) == expected, 'FROZEN_TREE_COPY_MISMATCH')
        dst.chmod(stat.S_IREAD)
    require(before == complete_tree_manifest(source) == complete_tree_manifest(target), 'FROZEN_TREE_INPUT_DRIFT')
    return {'root': str(target), 'files': before, 'independent_copy': True}


def git(root,*args):
    return subprocess.check_output(['git','-C',str(root),*args]).decode('utf-8').strip()


def pin(root,revision=None):
    require(not git(root,'status','--porcelain'),'SOURCE_DIRTY')
    current=git(root,'rev-parse','HEAD')
    if revision:require(current==revision,'SOURCE_REVISION_DRIFT')
    return current


def export_source_snapshot(origin, destination):
    """Copy clean tracked working bytes; preserve native POM paths without creating a Git worktree."""
    revision = pin(origin)
    require(not destination.exists(), 'SOURCE_SNAPSHOT_ALREADY_EXISTS')
    names = subprocess.check_output(['git', '-C', str(origin), 'ls-files', '-z']).decode('utf-8').split('\0')
    names = sorted(filter(None, names)); require(bool(names), 'SOURCE_SNAPSHOT_EMPTY')
    before = {}
    for name in names:
        relative = Path(name)
        require(not relative.is_absolute() and '..' not in relative.parts and ':' not in name and '\\' not in name,
                'SOURCE_SNAPSHOT_UNSAFE_PATH')
        path = filesystem_path(origin / relative)
        require(path.is_file() and not path.is_symlink(), 'SOURCE_SNAPSHOT_NOT_REGULAR')
        for parent in path.parents:
            if parent == filesystem_path(origin): break
            require(not parent.is_symlink() and not (hasattr(parent, 'is_junction') and parent.is_junction()),
                    'SOURCE_SNAPSHOT_LINKED_DIRECTORY')
        before[name] = sha(path)
    destination.mkdir()
    for name in names:
        target = filesystem_path(destination / name); target.parent.mkdir(parents=True, exist_ok=True)
        with filesystem_path(origin / name).open('rb') as source, target.open('xb') as output:
            shutil.copyfileobj(source, output)
        require(sha(target) == before[name] and not target.samefile(filesystem_path(origin / name)),
                'SOURCE_SNAPSHOT_COPY_MISMATCH')
    pin(origin, revision)
    require({name: sha(origin / name) for name in names} == before, 'SOURCE_SNAPSHOT_ORIGIN_DRIFT')
    return {'commit': revision, 'files': before, 'scan': source_manifest(destination)}


def worktree_rule_inputs(document_prefixes=()):
    allowed = {'AGENTS.md', '.cursor/rules/pwsh-coreutils.mdc'}
    prefixes=[]
    for value in document_prefixes:
        relative=Path(value)
        require(not relative.is_absolute() and '..' not in relative.parts and relative.parts
                and relative.parts[0]=='docs' and str(relative) not in ('docs','.'),'NON_INPUT_DOCUMENT_PREFIX_INVALID')
        prefixes.append(relative.as_posix().rstrip('/')+'/')
    changed = set(filter(None, subprocess.check_output(['git', '-C', str(W), 'diff', '--name-only', 'HEAD', '-z'])
                         .decode('utf-8').split('\0')))
    changed.update(filter(None, subprocess.check_output(['git', '-C', str(W), 'ls-files', '--others', '--exclude-standard', '-z'])
                          .decode('utf-8').split('\0')))
    documents={name for name in changed if name.endswith('.md') and any(name.startswith(prefix) for prefix in prefixes)}
    changed-=documents
    require(changed.issubset(allowed), 'WORKTREE_NON_RULE_INPUT_DIRTY')
    return {name: sha(W / name) for name in sorted(changed)}


def pin_build_worktree(config=None):
    if config is not None and config.get('sourceMode') == 'snapshot':
        require(worktree_rule_inputs(config.get('preservedDocumentPrefixes',())) == config['preservedUserRules'], 'PRESERVED_USER_RULE_DRIFT')
        current=git(W,'rev-parse','HEAD')
        if current!=config['revisions']['worktree']:
            changes=git(W,'diff','--name-only',config['revisions']['worktree'],current).splitlines()
            require(changes and all(path.startswith('docs/') and path.endswith('.md') for path in changes), 'SOURCE_REVISION_DRIFT')
    else:
        pin(W, None if config is None else config['revisions']['worktree'])


def pin_certification_worktree(config, allowed):
    if config.get('sourceMode') != 'snapshot': return pin(W)
    require(worktree_rule_inputs(config.get('preservedDocumentPrefixes', ())) == config['preservedUserRules'],
            'PRESERVED_USER_RULE_DRIFT')
    current = git(W, 'rev-parse', 'HEAD')
    changes = git(W, 'diff', '--name-only', config['revisions']['worktree'], current).splitlines()
    require(all(path in allowed or (path.startswith('docs/') and path.endswith('.md')) for path in changes),
            'CERTIFICATION_NON_VERIFIER_SOURCE_CHANGED')
    return current


def pin_build_sources(root, config):
    for name in ('runtime', 'solution', 'core'):
        if config.get('sourceMode') != 'snapshot':
            pin(root / name, config['revisions'][name]); continue
        record = config['sourceSnapshots'][name]
        origin = Path(config[name + 'Origin'])
        pin(origin, config['revisions'][name])
        require({path: sha(origin / path) for path in record['files']} == record['files'], 'SOURCE_ORIGIN_BYTES_DRIFT')
        require({path: sha(root / name / path) for path in record['files']} == record['files'], 'SOURCE_SNAPSHOT_BYTES_DRIFT')
        require(source_manifest(root / name) == record['scan'], 'SOURCE_SNAPSHOT_INPUT_SET_DRIFT')


def support_tool(workspace, name):
    # The split moved bank-specific utilities to the explicitly supplied app checkout.
    if name in {'freeze-jiuwen-consumer-release.py', 'serve-jiuwen-frozen-ui.mjs', 'jiuwen-durable-deployment.py'}:
        if os.environ.get('SPL_APP'):
            app = Path(os.environ['SPL_APP']).resolve(strict=True)
            require(app != workspace.resolve() and (app/'demo').is_dir()
                    and not (app/'observability').exists(), 'INVALID_APP_CHECKOUT')
            workspace = app
    require(Path(name).name == name, 'INVALID_SUPPORT_NAME')
    path = workspace / 'scripts/observability' / name
    require(path.resolve().is_relative_to(workspace.resolve()) and path.is_file(), 'MISSING_SUPPORT_INPUT_' + name)
    return path


def tools_manifest():
    paths=[Path(__file__),Path(__file__).with_name('jiuwen_candidate_build_test.py'),
           *[Path(__file__).with_name(name+'.py') for name in ('jiuwen_shadow_first_create','jiuwen_money_http',
              'jiuwen_confirmation_joint_recovery','jiuwen_confirmation_permit_recovery')],
           *[Path(__file__).with_name(name) for name in ('jiuwen_platform_candidate_build.py',
                'jiuwen_platform_candidate_build_test.py', 'jiuwen_qualified_build_reuse.py',
                'jiuwen_qualified_build_reuse_test.py', 'jiuwen_frozen_ui_test.mjs', 'jiuwen_native_window_test.py')],
           *[support_tool(W, name) for name in ('freeze-jiuwen-consumer-release.py',
               'start-jiuwen-consumer-native.py', 'private_local_file.py', 'run-jiuwen-native-window.py', 'serve-jiuwen-frozen-ui.mjs',
               'run-jiuwen-recovery-window.py', 'run-jiuwen-trace-recovery-window.py')]]
    return {str(path.resolve()):sha(path) for path in paths}


def export_git_blobs(source,revision,subtree,destination):
    require(not destination.exists(),'EXPORT_ALREADY_EXISTS');destination.mkdir()
    rows=subprocess.check_output(['git','-C',str(source),'ls-tree','-rz',revision+':'+subtree]);origin={}
    for entry in rows.split(b'\0'):
        if not entry:continue
        meta,raw_name=entry.split(b'\t',1);mode,kind,oid=meta.split();name=raw_name.decode('utf-8');relative=Path(name)
        require(kind==b'blob' and mode in (b'100644',b'100755'),'A1_EXPORT_LINK_OR_SUBMODULE')
        require(not relative.is_absolute() and '..' not in relative.parts and ':' not in name and '\\' not in name,'UNSAFE_EXPORT_PATH')
        target=destination/relative;target.parent.mkdir(parents=True,exist_ok=True)
        blob=subprocess.check_output(['git','-C',str(source),'cat-file','blob',oid.decode()])
        with target.open('xb') as output:output.write(blob)
        require(target.read_bytes()==blob,'A1_EXPORT_NOT_GIT_EXACT')
        origin[name]={'gitBlob':oid.decode(),'sha256':sha(target)}
    require(bool(origin),'A1_EXPORT_EMPTY');return origin


BUILD_FIXTURES = ('test/observability/fixtures/BankRootStreamClosureCarrier.java',)


def export_build_fixtures(source, revision, root):
    origin = {}
    for relative in BUILD_FIXTURES:
        target = filesystem_path(root / relative)
        target.parent.mkdir(parents=True, exist_ok=True)
        blob = git(source, 'rev-parse', revision + ':' + relative)
        raw = subprocess.check_output(['git', '-C', str(source), 'cat-file', 'blob', blob])
        with target.open('xb') as output: output.write(raw)
        origin[relative] = {'gitBlob': blob, 'sha256': sha(target)}
        require(target.read_bytes() == raw, 'BUILD_FIXTURE_NOT_GIT_EXACT')
    verify_build_fixtures(root, origin)
    return origin


def verify_build_fixtures(root, origin):
    require(type(origin) is dict and set(origin) == set(BUILD_FIXTURES), 'BUILD_FIXTURE_DECLARATION_INVALID')
    boundary = filesystem_path(root)
    for relative, expected in origin.items():
        require(type(expected) is dict and set(expected) == {'gitBlob', 'sha256'}
                and type(expected['sha256']) is str and len(expected['sha256']) == 64
                and type(expected['gitBlob']) is str and len(expected['gitBlob']) == 40,
                'BUILD_FIXTURE_IDENTITY_INVALID')
        target = filesystem_path(root / relative)
        for item in (target, *target.parents):
            if item == boundary: break
            require(not item.is_symlink() and not (hasattr(item, 'is_junction') and item.is_junction()),
                    'BUILD_FIXTURE_LINKED_INPUT')
        require(target.is_file() and sha(target) == expected['sha256'], 'BUILD_FIXTURE_MISSING_OR_CHANGED')
        raw = target.read_bytes()
        blob = hashlib.sha1(b'blob ' + str(len(raw)).encode('ascii') + b'\0' + raw).hexdigest()
        require(blob == expected['gitBlob'], 'BUILD_FIXTURE_GIT_BLOB_MISMATCH')


def validate_stage(result):
    require(type(result.get('actual_exit')) is int and result['actual_exit']==0
            and result.get('sourceStable') is True,'BUILD_STAGE_FAILED')
    suites=result.get('suites');require(type(suites) is list and bool(suites),'BUILD_REPORTS_MISSING')
    known=result['requiredModules'];seen=set()
    for row in suites:
        require(type(row) is dict and row.get('module') in known and type(row.get('suite')) is str
                and bool(row['suite']) and (row['module'],row['suite']) not in seen,'BUILD_SUITE_IDENTITY')
        seen.add((row['module'],row['suite']))
        require(all(type(row.get(k)) is int and row[k]>=0 for k in ('tests','failures','errors','skipped')),'BUILD_COUNTER_TYPE')
        require(row['failures']==row['errors']==0 and row['skipped']<=row['tests'],'BUILD_TEST_FAILURE')
        require(type(row.get('skipCases')) is list and len(row['skipCases'])==row['skipped'],'BUILD_SKIP_ACCOUNTING')
    for module in result['mustReport']:
        require(any(row['module']==module and row['tests']>row['skipped'] for row in suites),'MODULE_EXECUTION_MISSING')
    for name in result['requiredSuites']:
        rows=[row for row in suites if row['suite']==name]
        require(len(rows)==1 and rows[0]['tests']>0 and rows[0]['skipped']==0,'REQUIRED_GATE_NOT_EXECUTED')


def inspect_report(label, path):
    document=ET.parse(filesystem_path(path)).getroot();cases=document.findall('testcase')
    counts={'tests':len(cases),'failures':sum(c.find('failure') is not None for c in cases),
            'errors':sum(c.find('error') is not None for c in cases),'skipped':sum(c.find('skipped') is not None for c in cases)}
    require(document.tag=='testsuite' and all(document.get(key)==str(value) for key,value in counts.items()),'XML_CASE_COUNTER_MISMATCH')
    # A successful retry cannot silently stand in for a clean first execution.
    require(document.get('flakes', '0') == '0' and not any(
        node.tag in {'flakyFailure', 'flakyError', 'rerunFailure', 'rerunError'} for node in document.iter()
    ), 'XML_RETRY_EVIDENCE')
    require(document.get('name', '').strip() and all(c.get('name', '').strip() for c in cases),
            'XML_CASE_IDENTITY')
    return {'module':label,'suite':document.get('name'),**counts,
            'skipCases':[c.get('name') for c in cases if c.find('skipped') is not None], 'xmlSha256':sha(path)}


def read_reports(roots,archive):
    suites=[];archive=filesystem_path(archive);archive.mkdir()
    for label,root in roots.items():
        root=filesystem_path(root)
        dest=archive/label;dest.mkdir()
        for path in sorted(root.glob('TEST-*.xml')):
            row=inspect_report(label,path)
            copied=dest/path.name;shutil.copy2(path,copied);require(sha(path)==sha(copied),'XML_COPY_DRIFT')
            row['xmlSha256']=sha(copied);suites.append(row)
    return suites


def build_environment(source,java,temp):
    blocked={'serverport','javatooloptions','javaoptions','jdkjavaoptions','mavenargs','mavenopts'}
    prefixes=('spring','openjiuwen','bankdemo','bankmoneyexecution','obs')
    def allowed(key):
        normalized=''.join(c.lower() for c in key if c.isalnum())
        return normalized not in blocked and not normalized.startswith(prefixes)
    env={key:value for key,value in source.items() if allowed(key)}
    env['JAVA_HOME']=str(java.parent.parent);env['PATH']=str(java.parent)+os.pathsep+env['PATH']
    env['TEMP']=env['TMP']=str(temp)
    env['MAVEN_OPTS']='-Dfile.encoding=UTF-8'
    return env


def owned_process_tree(owner):
    """Verify each live parent edge; stale Windows PPIDs are not ancestry proof."""
    found=[];rejected=[];seen=set()
    def same(pid,birth):
        try:
            current=psutil.Process(pid)
            return current.is_running() and current.create_time()==birth
        except psutil.NoSuchProcess:return False
    def visit(parent):
        try:
            parent_key=(parent.pid,parent.create_time())
            if parent_key in seen or not same(*parent_key):return
            seen.add(parent_key)
            children=parent.children(recursive=False)
            if not same(*parent_key):return
            for child in children:
                try:
                    key=(child.pid,child.create_time())
                    if child.ppid()!=parent.pid or key[1]<parent_key[1]:
                        rejected.append({'pid':key[0],'created':key[1],'reportedParent':parent.pid,
                                         'parentCreated':parent_key[1],'reason':'STALE_PARENT_EDGE'})
                        continue
                    if not same(*key) or not same(*parent_key):continue
                    found.append((child,{'pid':key[0],'created':key[1],'parent':parent.pid,
                                        'parentCreated':parent_key[1],'name':child.name(),'exe':child.exe()}))
                    visit(child)
                except psutil.NoSuchProcess:continue
        except psutil.NoSuchProcess:return
    visit(owner)
    return found,rejected


def owned_command(command,root,environment,log):
    """Observe descendants of this actual created handle; never kill by image or port."""
    process=None;primary=None;cleanup=[];registered={};identities={};rejected_edges={};cleanup_targets=[];forced=False;started=time.monotonic()
    started_utc = datetime.datetime.now(datetime.timezone.utc).isoformat()
    def observe():
        if process is None or process.poll() is not None:return
        try:
            owner=psutil.Process(process.pid)
            root_key=(owner.pid,owner.create_time())
            if process.poll() is not None or registered and root_key not in registered:return
            registered[root_key]=owner
            identities[root_key]={'pid':owner.pid,'created':root_key[1],'name':owner.name(),'exe':owner.exe(),'parent':None}
            descendants,rejected=owned_process_tree(owner)
            for item,witness in descendants:
                key=(item.pid,witness['created']);registered[key]=item;identities[key]=witness
            for row in rejected:rejected_edges[(row['pid'],row['created'],row['reportedParent'],row['parentCreated'])]=row
        except psutil.NoSuchProcess:pass
        except psutil.AccessDenied:
            if 'OWNERSHIP_ACCESS_DENIED' not in cleanup:cleanup.append('OWNERSHIP_ACCESS_DENIED')
    def alive(item,key):
        try:return item.is_running() and item.create_time()==key[1]
        except psutil.NoSuchProcess:return False
    with log.open('xb') as output:
        try:
            process=subprocess.Popen(command,cwd=root,env=environment,stdout=output,stderr=subprocess.STDOUT)
            observe()
            while True:
                try:process.wait(timeout=.25);break
                except subprocess.TimeoutExpired:observe()
            deadline=time.monotonic()+3
            while any(alive(item,key) for key,item in registered.items() if key[0]!=process.pid) and time.monotonic()<deadline:
                time.sleep(.05)
        except BaseException as error:primary=error
        finally:
            observe()
            active=[(key,item) for key,item in registered.items() if alive(item,key)]
            if active and primary is None and process is not None and process.poll()==0:
                forced=True;cleanup.append('DESCENDANTS_LEFT_AFTER_SUCCESS')
            # children() is parent-first; reverse insertion order removes leaves before owner.
            for key,item in reversed(list(registered.items())):
                if not alive(item,key):continue
                cleanup_targets.append(identities[key])
                try:item.terminate();item.wait(timeout=3)
                except psutil.NoSuchProcess:pass
                except BaseException as error:
                    cleanup.append(type(error).__name__)
                    try:
                        if alive(item,key):item.kill()
                        item.wait(timeout=3)
                    except psutil.NoSuchProcess:pass
                    except BaseException as secondary:cleanup.append(type(secondary).__name__)
            if process is not None:
                try:
                    if process.poll() is None:process.terminate()
                    process.wait(timeout=5)
                except BaseException as error:cleanup.append(type(error).__name__)
            live=[{'pid':key[0],'created':key[1]} for key,item in registered.items() if alive(item,key)]
            actual={'pid':process.pid if process else None,'actual_exit':process.poll() if process else None,
                    'primaryError':type(primary).__name__ if primary else None,'cleanupErrors':cleanup,
                    'ownedIdentities':[{'pid':key[0],'created':key[1]} for key in registered],
                    'ownershipWitnesses':list(identities.values()),'rejectedParentEdges':list(rejected_edges.values()),
                    'cleanupTargets':cleanup_targets,
                    'ownedStillRunning':live,'seconds':time.monotonic()-started,'command':command,
                    'startedAtUtc': started_utc, 'endedAtUtc': datetime.datetime.now(datetime.timezone.utc).isoformat()}
            try:write(log.parent/'actual-exit.json',actual)
            except BaseException as error:
                if primary is None:raise
                primary.add_note('BUILD_EXIT_RECORD_FAILED: '+type(error).__name__)
    if primary is not None:
        if live or cleanup:primary.add_note('BUILD_CLEANUP_STATUS: '+json.dumps({'live':live,'errors':cleanup}))
        raise primary
    require(not live and not cleanup and not forced,'BUILD_CLEANUP_FAILED')
    return actual


def run_stage(name,root,goals,config,required_modules,required_suites):
    pin_executables(config)
    directory=Path(config['root'])/'evidence'/name;directory.mkdir()
    before=source_manifest(root);write(directory/'source-before.json',before)
    env=build_environment(os.environ,Path(config['java']),Path(config['root'])/'temp')
    command=[config['maven'],'-o','-B','-ntp','-Dmaven.repo.local='+str(Path(config['root'])/'repository'),
             '-Djava.io.tmpdir='+env['TEMP'],*goals]
    if name=='ext' and config.get('sourceMode')=='snapshot':
        command.insert(4,'-Djiuwen.protocol.evidence='+str(directory/'class-origins.json'))
    actual=owned_command(command,root,env,directory/'maven.log')
    pin_executables(config)
    after=source_manifest(root);write(directory/'source-after.json',after)
    reports={key:root/path/'target/surefire-reports' for key,path in required_modules.items()}
    suites=read_reports(reports,directory/'xml')
    result={**actual,'sourceStable':before==after,'suites':suites,'requiredModules':list(required_modules),
            'mustReport':['bank-demo-common','intent-agent-runtime'] if name=='six-suts' else list(required_modules),
            'requiredSuites':required_suites,'logSha256':sha(directory/'maven.log')}
    write(directory/'result.json',result);validate_stage(result)
    return result


def validated_observation_roles(demo):
    expected = [role for role in ROLES if role != 'general-assistant']
    ns = {'m': 'http://maven.apache.org/POM/4.0.0'}
    for role in ROLES:
        document = ET.parse(filesystem_path(demo / (role + '-agent-runtime/pom.xml')))
        matches = [row for row in document.findall('./m:dependencies/m:dependency', ns)
                   if row.findtext('m:groupId', namespaces=ns) == 'com.bankdemo.jiuwen'
                   and row.findtext('m:artifactId', namespaces=ns) == 'business-result']
        require(len(matches) == (1 if role in expected else 0), 'SOURCE_BUSINESS_RESULT_ROLE_MATRIX_MISMATCH')
        for row in matches:
            require(row.findtext('m:version', namespaces=ns) == '0.1.2'
                    and row.findtext('m:scope', default='compile', namespaces=ns) in ('compile', 'runtime'),
                    'SOURCE_BUSINESS_RESULT_COORDINATE_MISMATCH')
    return expected


def six_sut_stage(demo, selected, redis):
    required = ['com.openjiuwen.example.bankintent.intent.runtime.' + name for name in (
        'BankRestrictedRecoveryCompositionTest', 'BankRestrictedRecoveryRedisCompositionTest',
        'IntentAgentCompositionRootProfileTest')]
    return ('six-suts', demo, ['-pl', ','.join(selected), '-am', redis, 'clean', 'package'],
            {p:p for p in selected}, required)


def prepare(args):
    root=args.root.resolve();require(not root.exists(),'CLOSURE_ALREADY_EXISTS')
    mode = getattr(args, 'source_mode', 'worktree')
    require(mode in ('worktree', 'snapshot'), 'SOURCE_MODE_INVALID')
    document_prefixes=getattr(args,'preserve_document_dir',None) or []
    preserved = worktree_rule_inputs(document_prefixes) if mode == 'snapshot' else None
    revisions={name:pin(path) for name,path in [('runtime',args.runtime_source),('solution',args.solution_source),('core',args.core_source)]}
    revisions['worktree'] = git(W, 'rev-parse', 'HEAD') if mode == 'snapshot' else pin(W)
    tool_inputs=tools_manifest()
    require(args.template_lock.is_file(),'TEMPLATE_LOCK_MISSING')
    template_sha=sha(args.template_lock)
    root.mkdir();(root/'evidence').mkdir();(root/'temp').mkdir()
    write(root/'evidence/shared-cache-before.json',cache_manifest(args.cache_source))
    snapshots = {}
    if mode == 'snapshot':
        for name, source in [('runtime', args.runtime_source), ('solution', args.solution_source), ('core', args.core_source)]:
            snapshots[name] = export_source_snapshot(source, root / name)
    else:
        for name,source in [('runtime',args.runtime_source),('solution',args.solution_source)]:
            subprocess.run(['git','-C',str(source),'worktree','add','--detach',str(root/name),revisions[name]],check=True,
                           stdout=subprocess.DEVNULL,stderr=subprocess.PIPE)
        (root/'core').symlink_to(args.core_source.resolve(),target_is_directory=True)
    shutil.copytree(args.cache_source,root/'repository')
    require(cache_manifest(root/'repository')==json.loads((root/'evidence/shared-cache-before.json').read_text()),'CACHE_COPY_MISMATCH')
    original=args.cache_source/'com/openjiuwen/agent-service-app/0.1.3/agent-service-app-0.1.3.jar'
    copied=root/'repository/com/openjiuwen/agent-service-app/0.1.3/agent-service-app-0.1.3.jar'
    require(not original.samefile(copied),'CACHE_HARDLINK_FORBIDDEN')
    origin=export_git_blobs(W,revisions['worktree'],A1,root/'a1')
    write(root/'evidence/a1-origin.json',origin)
    fixtures = export_build_fixtures(W, revisions['worktree'], root)
    write(root/'evidence/fixture-origin.json', fixtures)
    for name in ('runtime', 'solution', 'core'):
        pin({'runtime':args.runtime_source,'solution':args.solution_source,'core':args.core_source,'worktree':W}[name],revisions[name])
    require(tools_manifest()==tool_inputs,'PREPARATION_TOOL_DRIFT')
    config={'root':str(root),'revisions':revisions,'toolInputs':tool_inputs,'coreSource':str(args.core_source.resolve()),
            'sourceMode': mode, 'sourceSnapshots': snapshots, 'preservedUserRules': preserved,
            'preservedDocumentPrefixes':document_prefixes,
            'coreOrigin': str(args.core_source.resolve()),
            'runtimeOrigin':str(args.runtime_source.resolve()),'solutionOrigin':str(args.solution_source.resolve()),
            'sharedCache':str(args.cache_source.resolve()),'templateLock':str(args.template_lock.resolve()),'templateLockSha256':template_sha,
            'java':str(args.java.resolve()),'maven':str(args.maven.resolve()),'redis':str(args.redis.resolve()),
            'a1ExportSha256':sha(root/'evidence/a1-origin.json'),'fixtureInputs':fixtures,'coreSha256':sha(root/'repository/com/openjiuwen/agent-core-java/0.1.17-obs-bank-consumer-1/agent-core-java-0.1.17-obs-bank-consumer-1.jar')}
    if getattr(args, 'release_root', None) is not None:
        release = args.release_root.resolve()
        require(release.is_relative_to((W / 'tmp/test/releases').resolve()) and not release.exists(),
                'RELEASE_LOCATION_INVALID_OR_EXISTS')
        config['releaseRoot'] = str(release)
    require(sha(args.template_lock)==template_sha,'PREPARATION_TEMPLATE_DRIFT')
    if mode == 'snapshot':
        require(getattr(args, 'ui_source', None) is not None and getattr(args, 'platform_cache_source', None) is not None,
                'CURRENT_PLATFORM_INPUTS_REQUIRED')
        require(getattr(args, 'unsupported_redis', None) is not None and args.unsupported_redis.is_file(),
                'UNSUPPORTED_REDIS_NEGATIVE_CONTROL_REQUIRED')
        config['unsupportedRedis'] = {'path': str(args.unsupported_redis.resolve()), 'sha256': sha(args.unsupported_redis)}
        import jiuwen_platform_candidate_build as platform
        config['platform'] = platform.prepare(args, root, revisions)
    config['executableInputs'] = {str(path.resolve()): sha(path) for path in (args.java, args.maven, args.redis)}
    if mode == 'snapshot':
        for path in (args.unsupported_redis, Path(config['platform']['node']), Path(config['platform']['npm'])):
            config['executableInputs'][str(path.resolve())] = sha(path)
    if getattr(args,'reuse_runtime',None) is not None:
        require(mode=='snapshot','RUNTIME_REUSE_REQUIRES_SNAPSHOT')
        config['runtimeReuse']=runtime_reuse_inputs(root,config,args.reuse_runtime)
    if getattr(args, 'reuse_qualified_build', None) is not None:
        require(mode == 'snapshot' and 'runtimeReuse' in config, 'QUALIFIED_REUSE_REQUIRES_PINNED_RUNTIME_SNAPSHOT')
        import jiuwen_qualified_build_reuse as reuse
        config['qualifiedBuildReuse'] = reuse.qualify(root, config, args.reuse_qualified_build)
    pin_build_worktree(config); pin_build_sources(root, config)
    write(root/'preflight.json',config)
    print('ISOLATED_SOURCE_CACHE_READY',flush=True)


def release_path(root, config):
    return Path(config.get('releaseRoot', root / 'release'))


def pin_executables(config):
    require(all(sha(Path(path)) == expected for path, expected in config.get('executableInputs', {}).items()),
            'BUILD_EXECUTABLE_DRIFT')


def runtime_reuse_inputs(root, config, origin):
    """Validate an independently successful whole Runtime phase; never reuse the failed Solution Full."""
    root=root.resolve();origin=origin.resolve();require(root!=origin,'RUNTIME_REUSE_SAME_ROOT')
    old=json.loads((origin/'preflight.json').read_text(encoding='utf-8'))
    require(Path(old['root']).resolve()==origin,'RUNTIME_REUSE_ORIGIN_ROOT')
    require(all(old['revisions'][name]==config['revisions'][name] for name in ('runtime','core'))
            and old['coreSha256']==config['coreSha256'],'RUNTIME_REUSE_SOURCE_OR_CORE_CHANGED')
    for key in ('java','maven','redis'):
        require(Path(old[key]).resolve()==Path(config[key]).resolve(),'RUNTIME_REUSE_TOOL_CHANGED')
        path=str(Path(config[key]).resolve())
        require(old['executableInputs'][path]==config['executableInputs'][path]==sha(Path(path)), 'RUNTIME_REUSE_TOOL_CHANGED')
    require(old['unsupportedRedis']==config['unsupportedRedis'],'RUNTIME_REUSE_NEGATIVE_CONTROL_CHANGED')
    phase=origin/'evidence/runtime';result=json.loads((phase/'result.json').read_text(encoding='utf-8'))
    summary=json.loads((origin/'evidence/build-summary.json').read_text(encoding='utf-8'))
    require(summary['stages'].get('runtime')==result,'RUNTIME_REUSE_ORIGINAL_STAGE_MISMATCH');validate_stage(result)
    require(set(result['requiredModules'])=={'spec','common','agentcore','app'},'RUNTIME_REUSE_MODULE_SET')
    actual=json.loads((phase/'actual-exit.json').read_text(encoding='utf-8'))
    require(actual.get('actual_exit')==0 and actual.get('primaryError') is None and actual.get('cleanupErrors')==[]
            and actual.get('ownedStillRunning')==[],'RUNTIME_REUSE_ORIGINAL_EXIT_FAILED')
    for identity in actual['ownedIdentities']:
        try:
            process=psutil.Process(identity['pid'])
            require(abs(process.create_time()-identity['created'])>.001 or not process.is_running(),'RUNTIME_REUSE_ORIGINAL_PROCESS_ALIVE')
        except psutil.NoSuchProcess:pass
    command=actual['command']
    require(command[0]==config['maven'] and command[-2:]==['clean','install'] and '-am' in command
            and not any(arg.startswith(('-Dtest','-DskipTests','-Dmaven.test.skip','-Dsurefire')) for arg in command),
            'RUNTIME_REUSE_NOT_WHOLE_FRESH_PHASE')
    require('-pl' in command and command[command.index('-pl')+1]
            =='service/agent-service-app,service/agent-service-adapters/agent-service-adapters-agentcore','RUNTIME_REUSE_REACTOR_CHANGED')
    before=json.loads((phase/'source-before.json').read_text(encoding='utf-8'))
    require(before==json.loads((phase/'source-after.json').read_text(encoding='utf-8'))
            ==source_manifest(origin/'runtime')==source_manifest(root/'runtime'),'RUNTIME_REUSE_SOURCE_BYTES_CHANGED')
    require(sha(phase/'maven.log')==result['logSha256'],'RUNTIME_REUSE_LOG_CHANGED')
    rows=[];dependencies={}
    for module in result['requiredModules']:
        for path in filesystem_path(phase/'xml'/module).glob('TEST-*.xml'):
            rows.append(inspect_report(module,path))
            document=ET.parse(path).getroot()
            for prop in document.findall('properties/property'):
                if prop.get('name')!='surefire.test.class.path':continue
                for name in prop.get('value','').split(os.pathsep):
                    p=Path(name)
                    if p.suffix.lower()!='.jar':continue
                    if p.is_relative_to(origin):
                        relative=p.relative_to(origin).as_posix()
                        if relative in dependencies:continue
                        require(p.is_file(),'RUNTIME_REUSE_DEPENDENCY_MISSING')
                        if not relative.startswith('runtime/'):
                            require((root/relative).is_file() and sha(p)==sha(root/relative),'RUNTIME_REUSE_DEPENDENCY_CHANGED')
                        elif (root/relative).exists():
                            require(sha(p)==sha(root/relative),'RUNTIME_REUSE_DEPENDENCY_CHANGED')
                        dependencies[relative]=sha(p)
                    else:
                        require(False,'RUNTIME_REUSE_EXTERNAL_DEPENDENCY')
    by=lambda x:(x['module'],x['suite'])
    require(sorted(rows,key=by)==sorted(result['suites'],key=by),'RUNTIME_REUSE_XML_CHANGED')
    outputs={}
    for module in OUTPUT_MODULES[:4]:
        target=origin/module/'target'
        classes=complete_tree_manifest(target/'classes');require(any(x.endswith('.class') for x in classes),'RUNTIME_REUSE_CLASSES_EMPTY')
        outputs.update({module+'/target/classes/'+name:value for name,value in classes.items()})
        jars=sorted(filesystem_path(target).glob('*.jar'));require(bool(jars),'RUNTIME_REUSE_JAR_MISSING')
        for jar in jars:
            require(not jar.is_symlink(),'RUNTIME_REUSE_LINKED_JAR');outputs[module+'/target/'+jar.name]=sha(jar)
    require(all(not p.startswith('runtime/') or outputs.get(p)==value for p,value in dependencies.items()),
            'RUNTIME_REUSE_REACTOR_ARTIFACT_MISSING')
    return {'originRoot':str(origin),'originalPipelineComplete':summary['complete'],
            'originalPreflightSha256':sha(origin/'preflight.json'),'originalResultSha256':sha(phase/'result.json'),
            'originalExitSha256':sha(phase/'actual-exit.json'),'originalLogSha256':sha(phase/'maven.log'),
            'originalSourceSha256':sha(phase/'source-before.json'),'outputs':outputs,'dependencyJars':dependencies}


def materialize_runtime_reuse(root,config):
    expected=config['runtimeReuse'];origin=Path(expected['originRoot'])
    require(runtime_reuse_inputs(root,config,origin)==expected,'RUNTIME_REUSE_INPUT_DRIFT')
    for relative,digest in expected['outputs'].items():
        source=filesystem_path(origin/relative);target=filesystem_path(root/relative)
        require(not target.exists(),'RUNTIME_REUSE_OUTPUT_ALREADY_EXISTS');target.parent.mkdir(parents=True,exist_ok=True)
        with source.open('rb') as stream,target.open('xb') as output:shutil.copyfileobj(stream,output)
        require(sha(target)==digest and not target.samefile(source),'RUNTIME_REUSE_OUTPUT_COPY');target.chmod(stat.S_IREAD)
    source=origin/'evidence/runtime';target=root/'evidence/runtime';require(not target.exists(),'RUNTIME_REUSE_RECEIPTS_EXIST')
    shutil.copytree(filesystem_path(source),filesystem_path(target))
    require(complete_tree_manifest(source)==complete_tree_manifest(target),'RUNTIME_REUSE_RECEIPT_COPY')
    require(runtime_reuse_inputs(root,config,origin)==expected,'RUNTIME_REUSE_POST_COPY_DRIFT')
    write(root/'evidence/runtime-reuse.json',{'capturedAtUtc':datetime.datetime.now(datetime.timezone.utc).isoformat(),
          'state':'same successful whole Runtime phase and identical artifacts reused; not a new Runtime execution',**expected})
    return json.loads((target/'result.json').read_text(encoding='utf-8'))


def current_support_inputs(old, platform, config, demo):
    """Use the old lock only for the pinned collector binary; old releases are never rewritten."""
    frozen = {}
    for key, value in old['frozen_artifacts'].items():
        if key == 'backend': source = Path(platform['backend']['artifact'])
        elif key.startswith('launcher/'): source = support_tool(W, Path(key).name)
        elif key == 'gateway/gateway.py': source = W / 'demo/mobile-bank-jiuwen-java/adapter/chat-gateway/gateway.py'
        elif key == 'collector/config-demo.yaml': source = W / 'observability/otel-collector/config-demo.yaml'
        elif key == 'collector/otelcol-contrib.exe':
            source = Path(value['source']); require(sha(source) == value['sha256'], 'PINNED_COLLECTOR_BINARY_DRIFT')
        elif key == 'redis/redis-server.exe': source = Path(config['redis'])
        elif key == 'reranker/mock_reranker.py': source = demo / 'mock_reranker.py'
        else: raise Rejected('UNKNOWN_LEGACY_SUPPORT_ROLE')
        frozen[key] = {'source': str(source), 'sha256': sha(source)}
    for name in ('private_local_file.py', 'run-jiuwen-recovery-window.py', 'run-jiuwen-trace-recovery-window.py', 'serve-jiuwen-frozen-ui.mjs'):
        source = support_tool(W, name)
        frozen['launcher/' + name] = {'source': str(source), 'sha256': sha(source)}
    frozen['ui-runtime/node.exe'] = {'source': platform['node'], 'sha256': sha(Path(platform['node']))}
    return {**old, **platform, 'frozen_artifacts': frozen}


def load_pinned_template(config):
    expected=config.get('templateLockSha256');name=config.get('templateLock')
    require(type(expected) is str and len(expected)==64 and all(c in '0123456789abcdef' for c in expected),
            'BUILD_TEMPLATE_DIGEST_MISSING_OR_INVALID')
    require(type(name) is str and bool(name),'BUILD_TEMPLATE_PATH_MISSING')
    path=Path(name)
    require(path.is_file() and sha(path)==expected,'BUILD_TEMPLATE_LOCK_DRIFT')
    value=json.loads(path.read_text())
    require(type(value) is dict,'BUILD_TEMPLATE_SHAPE')
    return value


def verify_release(root,manifest,freezer):
    root=filesystem_path(root)
    a1_roles=freezer.business_result_roles(manifest['baseline'])
    source_roots={'app':root/'runtime/service/agent-service-app','agentcore':root/'runtime/service/agent-service-adapters/agent-service-adapters-agentcore',
                  'ext':root/'solution/common/agent-runtime-ext-java/agent-service-adapters/agent-service-adapters-agentcore-ext','business_result':root/'a1'}
    records={};demo=root/'solution/common/example/bank-intent-acceptance-demo'
    for role in ROLES:
        item=manifest['modules']['bank-'+role+'-agent-runtime'];file=Path(item['path'])
        require(sha(file)==item['sha256'] and not file.samefile(demo/(role+'-agent-runtime/target')/file.name),'RELEASE_COPY')
        require(file.stat().st_file_attributes & stat.FILE_ATTRIBUTE_READONLY,'RELEASE_NOT_READONLY')
        with zipfile.ZipFile(file) as outer:
            require(outer.testzip() is None,'SUT_CRC');counts={}
            for kind,(artifact,version) in freezer.LIBRARIES.items():
                if kind=='business_result' and role not in a1_roles:continue
                data=outer.read('BOOT-INF/lib/'+artifact+'-'+version+'.jar')
                require(hashlib.sha256(data).hexdigest()==item['embedded'][kind],'EMBEDDED_CHANGED')
                if kind=='core':continue
                with zipfile.ZipFile(io.BytesIO(data)) as inner:
                    require(inner.testzip() is None,'LIBRARY_CRC');count=0
                    for compiled in (source_roots[kind]/'target/classes').rglob('*.class'):
                        name=compiled.relative_to(source_roots[kind]/'target/classes').as_posix()
                        require(inner.read(name)==compiled.read_bytes(),'FRESH_CLASS_MISMATCH');count+=1
                    require(count>0,'NO_FRESH_CLASSES');counts[kind]=count
                    for required in ({'app':['com/openjiuwen/service/app/controller/a2a/ConditionalTaskStore.class'],
                                      'business_result':['com/bankdemo/jiuwen/result/BankModelFailureRail.class','com/bankdemo/jiuwen/result/BankModelFailures.class']}.get(kind,[])):
                        require(required in inner.namelist(),'REQUIRED_FIX_CLASS_MISSING')
            common=outer.read('BOOT-INF/lib/bank-acceptance-demo-common-0.1.2.jar')
            require(hashlib.sha256(common).hexdigest()==sha(demo/'bank-demo-common/target/bank-acceptance-demo-common-0.1.2.jar'),'COMMON_STALE')
            target=demo/(role+'-agent-runtime/target/classes')
            for source in target.rglob('*'):
                if source.is_file():require(outer.read('BOOT-INF/classes/'+source.relative_to(target).as_posix())==source.read_bytes(),'SUT_CLASSES_RESOURCE_STALE')
        records[role]={'sha256':item['sha256'],'freshClassCounts':counts}
    return records


OUTPUT_MODULES = (
    'runtime/service/agent-service-spec',
    'runtime/service/agent-service-adapters/agent-service-adapters-common',
    'runtime/service/agent-service-adapters/agent-service-adapters-agentcore',
    'runtime/service/agent-service-app',
    'solution/common/agent-runtime-ext-java/agent-service-adapters/agent-service-adapters-agentcore-ext',
    'solution/common/example/bank-intent-acceptance-demo/bank-demo-common',
    'a1',
    *('solution/common/example/bank-intent-acceptance-demo/'+role+'-agent-runtime' for role in ROLES))
OUTPUT_CAPTURE_POINT = 'after-five-successful-fresh-stages-before-freeze'


def output_attestation_digest(summary):
    value=summary.get('outputAttestationSha256')
    require(type(value) is str and len(value)==64 and all(c in '0123456789abcdef' for c in value),
            'CERTIFICATION_PRODUCER_OUTPUT_ATTESTATION_REQUIRED')
    return value


def produced_output_manifest(root):
    boundary=filesystem_path(root); result={}
    def unlinked(path):
        require(not path.is_symlink() and not (hasattr(path,'is_junction') and path.is_junction()),
                'PRODUCED_OUTPUT_LINKED_INPUT')
    def tree(path):
        unlinked(path);require(path.is_dir(),'PRODUCED_OUTPUT_TREE_MISSING');files=[]
        def unreadable(error):raise Rejected('PRODUCED_OUTPUT_SCAN_FAILED') from error
        for base,dirs,names in os.walk(path,onerror=unreadable):
            for name in dirs:unlinked(Path(base)/name)
            for name in names:
                item=Path(base)/name;unlinked(item);require(item.is_file(),'PRODUCED_OUTPUT_NOT_REGULAR')
                result[item.relative_to(boundary).as_posix()]=sha(item);files.append(item)
        require(bool(files),'PRODUCED_OUTPUT_TREE_EMPTY');return files
    tree(boundary/'repository')
    for module in OUTPUT_MODULES:
        target=boundary/module/'target';unlinked(target)
        files=tree(target/'classes');require(any(p.suffix=='.class' for p in files),'PRODUCED_OUTPUT_CLASSES_MISSING')
        jars=sorted(target.glob('*.jar'));require(bool(jars),'PRODUCED_OUTPUT_JAR_MISSING')
        for jar in jars:
            unlinked(jar);require(jar.is_file(),'PRODUCED_OUTPUT_NOT_REGULAR')
            result[jar.relative_to(boundary).as_posix()]=sha(jar)
    return result


def capture_output_attestation(root,config):
    record={'schema':1,'capturePoint':OUTPUT_CAPTURE_POINT,'compileWorktreeCommit':config['revisions']['worktree'],
            'sourceAfterSha256':sha(root/'evidence/all-source-after.json'),
            'stageResultSha256':{name:sha(root/'evidence'/name/'result.json') for name in CERT_STAGES},
            'files':produced_output_manifest(root)}
    path=root/'evidence/output-attestation.json';write(path,record);return sha(path)


def copy_output_attestation(root, config=None):
    source=root/'evidence/output-attestation.json';target=release_path(root, config or {})/'output-attestation.json'
    with source.open('rb') as stream,target.open('xb') as dest:shutil.copyfileobj(stream,dest)
    require(sha(source)==sha(target) and not source.samefile(target),'OUTPUT_ATTESTATION_COPY_DRIFT')
    target.chmod(stat.S_IREAD)


def source_lock_baseline(root, config):
    if config.get('sourceMode') != 'snapshot': return {}
    return {'sourceMode': 'snapshot', 'sourceLockSha256': sha(root / 'preflight.json')}


def copy_source_lock(root, config):
    if config.get('sourceMode') != 'snapshot': return
    source = root / 'preflight.json'; target = release_path(root, config) / 'source-lock.json'
    with source.open('rb') as stream, target.open('xb') as dest: shutil.copyfileobj(stream, dest)
    require(sha(source) == sha(target) and not source.samefile(target), 'SOURCE_LOCK_COPY_DRIFT')
    target.chmod(stat.S_IREAD)


def verify_output_attestation(root,summary,config):
    digest=output_attestation_digest(summary);path=root/'evidence/output-attestation.json'
    require(path.is_file() and not path.is_symlink() and sha(path)==digest,'PRODUCER_OUTPUT_ATTESTATION_MISSING_OR_CHANGED')
    record=json.loads(path.read_text(encoding='utf-8'))
    require(type(record) is dict and set(record)=={'schema','capturePoint','compileWorktreeCommit','sourceAfterSha256','stageResultSha256','files'}
            and type(record['schema']) is int and record['schema']==1 and record['capturePoint']==OUTPUT_CAPTURE_POINT
            and record['compileWorktreeCommit']==config['revisions']['worktree'], 'PRODUCER_OUTPUT_ATTESTATION_SHAPE_INVALID')
    require(record['sourceAfterSha256']==sha(root/'evidence/all-source-after.json')
            and record['stageResultSha256']=={name:sha(root/'evidence'/name/'result.json') for name in CERT_STAGES},
            'PRODUCER_OUTPUT_ATTESTATION_BINDING_CHANGED')
    require(type(record['files']) is dict and bool(record['files'])
            and all(type(k) is str and type(v) is str and len(v)==64 for k,v in record['files'].items()),
            'PRODUCER_OUTPUT_FILE_MANIFEST_INVALID')
    require(produced_output_manifest(root)==record['files'],'PRODUCED_OUTPUT_CHANGED_SINCE_TESTS')
    return digest


CERT_STAGES = ('runtime','ext','bank-common','a1','six-suts')


def certification_stages(summary, source_mode=None):
    require(source_mode in (None, 'worktree', 'snapshot'), 'CERTIFICATION_SOURCE_MODE_INVALID')
    require(type(summary) is dict and summary.get('complete') is False
            and summary.get('scope') == 'C04 artifact gate only; native NOT_RUN'
            and type(summary.get('stages')) is dict and set(summary['stages']) == set(CERT_STAGES),
            'CERTIFICATION_FRESH_STAGE_SET_INCOMPLETE')
    modules={'runtime':['spec','common','agentcore','app'],'ext':['ext'],'bank-common':['common'],'a1':['a1'],
             'six-suts':['bank-demo-common']+[role+'-agent-runtime' for role in ROLES]}
    required={
        'runtime':['com.openjiuwen.service.app.controller.a2a.ConditionalTaskStoreCompatibilityTest',
                   'com.openjiuwen.service.app.controller.a2a.RedisTaskStoreFirstCreateRealRedisTest'],
        'a1':['com.bankdemo.jiuwen.result.BankRootStreamClosureProcessTest','com.bankdemo.jiuwen.result.BankModelFailureRailTest',
              'com.bankdemo.jiuwen.result.BankConfirmationRecoveryProcessTest','com.openjiuwen.service.app.orchestrator.BankBusinessResultHttpVerticalTest'],
        'six-suts':six_sut_stage(Path('.'),[], 'owned')[4]}
    if source_mode == 'snapshot':
        required['runtime'].extend('com.openjiuwen.service.app.controller.a2a.push.' + name
                                  for name in ('DurablePushHttpDeliveryTest', 'DurablePushRuntimeTest'))
        required['runtime'].append('com.openjiuwen.service.app.hosting.HostedDurablePushTest')
        required['ext'] = ['com.openjiuwen.service.adapters.agentcore.ext.autoconfigure.DurablePushDeploymentAutoConfigurationTest']
    for name,row in summary['stages'].items():
        require(type(row) is dict and row.get('requiredModules') == modules[name]
                and row.get('mustReport') == (['bank-demo-common','intent-agent-runtime'] if name=='six-suts' else modules[name])
                and row.get('requiredSuites') == required.get(name,[]), 'CERTIFICATION_REQUIRED_GATE_CHANGED')
        validate_stage(row)
    output_attestation_digest(summary)
    return summary['stages']


def original_tool_materialization(raw, expected):
    require(type(raw) is bytes and type(expected) is str and len(expected)==64, 'ORIGINAL_TOOL_IDENTITY_INVALID')
    if hashlib.sha256(raw).hexdigest()==expected:return 'git-blob'
    if b'\r' not in raw and hashlib.sha256(raw.replace(b'\n',b'\r\n')).hexdigest()==expected:return 'git-blob-with-CRLF'
    raise Rejected('ORIGINAL_TOOL_NOT_BOUND_TO_BUILD_GIT')


def certify(args):
    root=args.root.resolve();config=json.loads((root/'preflight.json').read_text(encoding='utf-8'))
    require(Path(config['root']).resolve()==root,'PREFLIGHT_ROOT_MISMATCH')
    original=root/'evidence/build-summary.json';original_digest=sha(original)
    original_summary=json.loads(original.read_text(encoding='utf-8'))
    stages=certification_stages(original_summary, config.get('sourceMode'))
    output_digest=verify_output_attestation(root,original_summary,config)
    require(not (release_path(root,config)).exists(),'CERTIFICATION_RELEASE_ALREADY_EXISTS')
    allowed={'test/observability/jiuwen_candidate_build.py','test/observability/jiuwen_candidate_build_test.py',
             'scripts/observability/freeze-jiuwen-consumer-release.py'}
    verification_commit=pin_certification_worktree(config, allowed)
    compile_commit=config['revisions']['worktree'];current_tools=tools_manifest()
    require(git(W,'rev-parse',compile_commit+':'+A1)==git(W,'rev-parse',verification_commit+':'+A1),
            'CERTIFICATION_A1_GIT_INPUT_CHANGED')
    require(set(current_tools)==set(config['toolInputs']),'CERTIFICATION_TOOL_SET_CHANGED')
    original_tools={}
    for filename,expected in config['toolInputs'].items():
        relative=Path(filename).relative_to(W).as_posix()
        raw=subprocess.check_output(['git','-C',str(W),'cat-file','blob',compile_commit+':'+relative])
        original_tools[relative]={'buildSha256':expected,'materialization':original_tool_materialization(raw,expected)}
        if relative not in allowed:require(sha(Path(filename))==expected,'CERTIFICATION_NON_VERIFIER_INPUT_CHANGED')
    require(sha(root/'evidence/a1-origin.json')==config['a1ExportSha256'],'A1_ORIGIN_MANIFEST_DRIFT')
    for relative,row in json.loads((root/'evidence/a1-origin.json').read_text(encoding='utf-8')).items():
        raw=subprocess.check_output(['git','-C',str(W),'cat-file','blob',compile_commit+':'+A1+'/'+relative])
        require(sha(root/'a1'/relative)==row['sha256']==hashlib.sha256(raw).hexdigest(),'CERTIFICATION_A1_INPUT_DRIFT')
        require(git(W,'rev-parse',compile_commit+':'+A1+'/'+relative)==row['gitBlob'],'CERTIFICATION_A1_GIT_BLOB_CHANGED')
    verify_build_fixtures(root,config.get('fixtureInputs'))
    for relative,row in config['fixtureInputs'].items():
        require(git(W,'rev-parse',compile_commit+':'+relative)==git(W,'rev-parse',verification_commit+':'+relative)==row['gitBlob'],
                'CERTIFICATION_FIXTURE_GIT_INPUT_CHANGED')
    before=json.loads((root/'evidence/all-source-before.json').read_text(encoding='utf-8'))
    after=json.loads((root/'evidence/all-source-after.json').read_text(encoding='utf-8'))
    require(set(before)=={'runtime','solution','a1','test'} and before==after,'CERTIFICATION_FRESH_SOURCE_SET_INVALID')
    require({key:source_manifest(root/key) for key in before}==before,'CERTIFICATION_SOURCE_DRIFT')
    pin_build_sources(root,config)
    pin(Path(config['runtimeOrigin']),config['revisions']['runtime']);pin(Path(config['solutionOrigin']),config['revisions']['solution'])
    shared=json.loads((root/'evidence/shared-cache-before.json').read_text(encoding='utf-8'))
    require(cache_manifest(Path(config['sharedCache']))==shared,'SHARED_REPOSITORY_CHANGED')
    old=load_pinned_template(config)
    output=args.certificate_dir.resolve();output.mkdir(exist_ok=False)
    result={'complete':False,'scope':'same fresh artifact certification only; native NOT_RUN',
            'compileWorktreeCommit':compile_commit,'verificationWorktreeCommit':verification_commit,
            'originalPipelineComplete':False,'originalSummarySha256':original_digest,'outputAttestationSha256':output_digest,'originalTools':original_tools,'stages':{}}
    def save():
        (output/'certification-summary.json').write_text(json.dumps(result,indent=2),encoding='utf-8')
    save()
    try:
        for name in CERT_STAGES:
            row=stages[name];phase=root/'evidence'/name
            actual=json.loads((phase/'actual-exit.json').read_text(encoding='utf-8'))
            require(type(actual.get('actual_exit')) is int and actual['actual_exit']==0
                    and actual.get('primaryError') is None and actual.get('cleanupErrors')==[]
                    and actual.get('ownedStillRunning')==[], 'CERTIFICATION_ACTUAL_STAGE_FAILED')
            require(sha(phase/'maven.log')==row['logSha256'],'CERTIFICATION_MAVEN_LOG_CHANGED')
            roots={label:phase/'xml'/label for label in row['requiredModules']}
            reread=read_reports(roots,output/(name+'-xml'))
            key=lambda value:(value['module'],value['suite'])
            require(sorted(reread,key=key)==sorted(row['suites'],key=key),'CERTIFICATION_XML_CHANGED')
            require(json.loads((phase/'source-before.json').read_text(encoding='utf-8'))
                    ==json.loads((phase/'source-after.json').read_text(encoding='utf-8')), 'CERTIFICATION_STAGE_SOURCE_DRIFT')
            result['stages'][name]={'actual_exit':0,'tests':sum(x['tests'] for x in reread),
                    'skipped':sum(x['skipped'] for x in reread),'suites':reread,'actualExitSha256':sha(phase/'actual-exit.json')}
            save()
        spec=importlib.util.spec_from_file_location('certified_release_freezer', support_tool(W, 'freeze-jiuwen-consumer-release.py'))
        freezer=importlib.util.module_from_spec(spec);spec.loader.exec_module(freezer)
        demo=root/'solution/common/example/bank-intent-acceptance-demo'
        if config.get('sourceMode') == 'snapshot':
            import jiuwen_platform_candidate_build as platform_builder
            platform_builder.verify_inputs(config)
            require('platform' in original_summary, 'CERTIFICATION_CURRENT_PLATFORM_REQUIRED')
            old = current_support_inputs(old, original_summary['platform'], config, demo)
            result['platform'] = original_summary['platform']
        baseline={'sourceVersion':'0.1.16','coreSha256':config['coreSha256'],
                  **source_lock_baseline(root, config),
                  'businessResultRoles':validated_observation_roles(demo),'verificationWorktreeCommit':verification_commit,
                  'outputAttestationSha256':output_digest,
                  **{key+'Commit':value for key,value in config['revisions'].items()}}
        libraries={kind:root/'repository'/('com/bankdemo/jiuwen' if kind=='business_result' else 'com/openjiuwen')/artifact/version/(artifact+'-'+version+'.jar')
                   for kind,(artifact,version) in freezer.LIBRARIES.items()}
        release_path(root,config).parent.mkdir(parents=True, exist_ok=True)
        manifest=freezer.freeze(demo,release_path(root,config),libraries,baseline)
        copy_output_attestation(root,config)
        copy_source_lock(root, config)
        result['readback']=verify_release(root,manifest,freezer)
        frozen={}
        for key,value in old['frozen_artifacts'].items():
            source=demo/'mock_reranker.py' if key=='reranker/mock_reranker.py' else Path(value['source'])
            if config.get('sourceMode') == 'snapshot' or key in ('backend','collector/otelcol-contrib.exe','redis/redis-server.exe'):
                require(sha(source)==value['sha256'],'FIXED_SUPPORT_ARTIFACT_DRIFT')
            target=release_path(root,config)/'supporting-artifacts'/key;target.parent.mkdir(parents=True,exist_ok=True)
            with source.open('rb') as stream,target.open('xb') as dest:shutil.copyfileobj(stream,dest)
            require(sha(target)==sha(source) and not target.samefile(source),'SUPPORT_COPY_DRIFT');target.chmod(stat.S_IREAD)
            frozen[key]={'source':str(source),'path':str(target),'sha256':sha(target),'bytes':target.stat().st_size,'independent_copy':True}
        if config.get('sourceMode') == 'snapshot':
            ui = {name: {**freeze_tree(Path(value['root']), release_path(root,config)/'ui'/name), 'mode': 'frozen-build'}
                  for name, value in old['ui'].items()}
            frozen_trees = {'ui-runtime': freeze_tree(Path(old['uiRuntimeSource']), release_path(root,config)/'ui-runtime/node_modules')}
        else:
            ui={name:{'root':value['root'],'files':source_manifest(Path(value['root']))} for name,value in old['ui'].items()}
            frozen_trees = {}
        lock={'state':'same fresh artifact inputs independently certified; NOT runtime loading','backend':old['backend'],'ui':ui,
              'files':{entry['source']:{'sha256':entry['sha256']} for entry in frozen.values()},'frozen_artifacts':frozen,
              'candidateManifestSha256':sha(release_path(root,config)/'sut-manifest-experiment.json'),'outputAttestationSha256':output_digest,
              'compileWorktreeCommit':compile_commit,'verificationWorktreeCommit':verification_commit,
              'toolchain':{'java':{'path':config['java'],'sha256':sha(Path(config['java']))},'maven':{'path':config['maven'],'sha256':sha(Path(config['maven']))}},
              'moneyActivation':{'state':'NOT_RUN','profileCreated':False,'defaultEnabled':False}}
        if frozen_trees: lock['frozen_trees'] = frozen_trees
        write(release_path(root,config)/'role-lock.json',lock);(release_path(root,config)/'role-lock.json').chmod(stat.S_IREAD)
        env=build_environment(os.environ,Path(config['java']),root/'temp')
        actual=owned_command([__import__('sys').executable,frozen['launcher/start-jiuwen-consumer-native.py']['path'],
            '--manifest',str(release_path(root,config)/'sut-manifest-experiment.json'),'--closure-root',str(root),
            '--data-dir',str(root/'native-not-created'),'--vault-root',str(W),'--verify-only'],W,env,output/'launcher-verify.log')
        write(output/'launcher-actual-exit.json',actual)
        require(actual['actual_exit']==0 and not (root/'native-not-created').exists(),'ORIGINAL_LAUNCHER_VERIFY_FAILED')
        require(sha(original)==original_digest and json.loads(original.read_text(encoding='utf-8'))['complete'] is False,
                'ORIGINAL_PIPELINE_WAS_REWRITTEN')
        require({key:source_manifest(root/key) for key in before}==before,'CERTIFICATION_FINAL_SOURCE_DRIFT')
        require(cache_manifest(Path(config['sharedCache']))==shared,'SHARED_REPOSITORY_CHANGED')
        pin_build_sources(root,config)
        require(pin_certification_worktree(config, allowed) == verification_commit, 'CERTIFICATION_VERIFICATION_HEAD_DRIFT')
        require(tools_manifest()==current_tools,'CERTIFICATION_TOOL_DRIFT');load_pinned_template(config)
        if config.get('sourceMode') == 'snapshot': platform_builder.verify_inputs(config)
        verify_output_attestation(root,original_summary,config)
        result.update(complete=True,manifestSha256=sha(release_path(root,config)/'sut-manifest-experiment.json'),
                      roleLockSha256=sha(release_path(root,config)/'role-lock.json'),verificationTools=current_tools)
        print('SAME_FRESH_ARTIFACTS_CERTIFIED_NATIVE_NOT_RUN',flush=True)
    finally:save()


def build(args):
    root=args.root.resolve();config=json.loads((root/'preflight.json').read_text())
    require(Path(config['root']).resolve()==root,'PREFLIGHT_ROOT_MISMATCH')
    require(tools_manifest()==config['toolInputs'],'BUILD_TOOL_VERSION_MISMATCH')
    old=load_pinned_template(config)
    pin_build_worktree(config)
    verify_build_fixtures(root,config.get('fixtureInputs'))
    require(sha(root/'evidence/a1-origin.json')==config['a1ExportSha256'],'A1_ORIGIN_MANIFEST_DRIFT')
    for name,item in json.loads((root/'evidence/a1-origin.json').read_text()).items():
        require(sha(root/'a1'/name)==item['sha256'],'A1_ORIGIN_FILE_DRIFT')
    evidence=root/'evidence';require(not (evidence/'build-summary.json').exists(),'BUILD_REENTRY_FORBIDDEN')
    summary={'complete':False,'scope':'C04 artifact gate only; native NOT_RUN','stages':{}}
    def save():(evidence/'build-summary.json').write_text(json.dumps(summary,indent=2),encoding='utf-8')
    save()
    try:
        before={key:source_manifest(root/key) for key in ('runtime','solution','a1','test')};write(evidence/'all-source-before.json',before)
        pin_build_sources(root,config)
        redis='-Dfeat037.redis.executable='+config['redis'];selected=['bank-demo-common',*[role+'-agent-runtime' for role in ROLES]]
        runtime_modules={'spec':'service/agent-service-spec','common':'service/agent-service-adapters/agent-service-adapters-common',
                         'agentcore':'service/agent-service-adapters/agent-service-adapters-agentcore','app':'service/agent-service-app'}
        demo=root/'solution/common/example/bank-intent-acceptance-demo'
        stages=[('runtime',root/'runtime',['-pl','service/agent-service-app,service/agent-service-adapters/agent-service-adapters-agentcore','-am',redis,'clean','install'],runtime_modules,
                 ['com.openjiuwen.service.app.controller.a2a.ConditionalTaskStoreCompatibilityTest','com.openjiuwen.service.app.controller.a2a.RedisTaskStoreFirstCreateRealRedisTest']),
                ('ext',root/'solution/common/agent-runtime-ext-java/agent-service-adapters/agent-service-adapters-agentcore-ext',[redis,'clean','install'],{'ext':'.'},[]),
                ('bank-common',demo/'bank-demo-common',['clean','install'],{'common':'.'},[]),
                ('a1',root/'a1',[redis,'-Dbank.business-result.vertical.enabled=true','clean','install'],{'a1':'.'},
                 ['com.bankdemo.jiuwen.result.BankRootStreamClosureProcessTest','com.bankdemo.jiuwen.result.BankModelFailureRailTest','com.bankdemo.jiuwen.result.BankConfirmationRecoveryProcessTest','com.openjiuwen.service.app.orchestrator.BankBusinessResultHttpVerticalTest']),
                six_sut_stage(demo, selected, redis)]
        if config.get('sourceMode') == 'snapshot':
            stages[0][4].extend('com.openjiuwen.service.app.controller.a2a.push.' + name for name in
                                ('DurablePushHttpDeliveryTest', 'DurablePushRuntimeTest'))
            stages[0][4].append('com.openjiuwen.service.app.hosting.HostedDurablePushTest')
            stages[1][4].append('com.openjiuwen.service.adapters.agentcore.ext.autoconfigure.DurablePushDeploymentAutoConfigurationTest')
            negative = config['unsupportedRedis']
            require(sha(Path(negative['path'])) == negative['sha256'], 'NEGATIVE_CONTROL_BINARY_DRIFT')
            for _, _, goals, _, _ in stages: goals.insert(0, '-Djiuwen.config.unsupported.redis.executable=' + negative['path'])
        if config.get('qualifiedBuildReuse'):
            import jiuwen_qualified_build_reuse as reuse
            reuse.materialize(root, config)
            summary['qualifiedBuildReuseSha256'] = sha(root / 'evidence/qualified-build-reuse.json'); save()
        for name,path,goals,reports,required in stages:
            if name=='runtime' and config.get('runtimeReuse'):
                print('REUSE independently successful whole Runtime phase',flush=True)
                summary['stages'][name]=materialize_runtime_reuse(root,config)
                summary['runtimeReuseSha256']=sha(root/'evidence/runtime-reuse.json');save()
                continue
            if name in config.get('qualifiedBuildReuse', {}).get('stages', {}):
                print('REUSE successful complete ' + name + ' gate; original execution retained', flush=True)
                summary['stages'][name] = reuse.read_successful_stage(root / 'evidence' / name,
                    json.loads((root / 'evidence' / name / 'result.json').read_text(encoding='utf-8')), config['maven'])
                require(summary['stages'][name]['requiredModules'] == list(reports)
                        and summary['stages'][name]['requiredSuites'] == required, 'QUALIFIED_REQUIRED_GATE_CHANGED')
                save(); continue
            print('START '+name,flush=True)
            summary['stages'][name]=run_stage(name,path,goals,config,reports,required);save();print('END '+name,flush=True)
            require(tools_manifest()==config['toolInputs'],'BUILD_TOOL_DRIFT')
        if config.get('sourceMode') == 'snapshot':
            import jiuwen_platform_candidate_build as platform_builder
            print('START current-platform', flush=True)
            platform = platform_builder.build(config)
            pin_executables(config)
            old = current_support_inputs(old, platform, config, demo)
            summary['platform'] = platform
            save(); print('END current-platform', flush=True)
        after={key:source_manifest(root/key) for key in before};write(evidence/'all-source-after.json',after)
        require(before==after,'WHOLE_SOURCE_DRIFT')
        verify_build_fixtures(root,config.get('fixtureInputs'))
        require(cache_manifest(Path(config['sharedCache']))==json.loads((evidence/'shared-cache-before.json').read_text()),'SHARED_REPOSITORY_CHANGED')
        summary['outputAttestationSha256']=capture_output_attestation(root,config);save()
        print('C04_OUTPUT_ATTESTATION_SHA256='+summary['outputAttestationSha256'],flush=True)
        spec=importlib.util.spec_from_file_location('owned_release_freezer', support_tool(W, 'freeze-jiuwen-consumer-release.py'))
        freezer=importlib.util.module_from_spec(spec);spec.loader.exec_module(freezer)
        libraries={kind:root/'repository'/('com/bankdemo/jiuwen' if kind=='business_result' else 'com/openjiuwen')/artifact/version/(artifact+'-'+version+'.jar')
                   for kind,(artifact,version) in freezer.LIBRARIES.items()}
        baseline={'sourceVersion':'0.1.16','coreSha256':config['coreSha256'],**source_lock_baseline(root,config),'businessResultRoles':validated_observation_roles(demo),'outputAttestationSha256':summary['outputAttestationSha256'],**{key+'Commit':value for key,value in config['revisions'].items()}}
        release_path(root,config).parent.mkdir(parents=True, exist_ok=True)
        manifest=freezer.freeze(demo,release_path(root,config),libraries,baseline)
        copy_output_attestation(root,config)
        copy_source_lock(root, config)
        summary['readback']=verify_release(root,manifest,freezer)
        # Copy each support artifact to immutable new storage; never inherit an active profile.
        load_pinned_template(config)
        frozen={}
        for key,value in old['frozen_artifacts'].items():
            source=Path(value['source'])
            if key=='reranker/mock_reranker.py':source=demo/'mock_reranker.py'
            if config.get('sourceMode') == 'snapshot' or key in ('backend','collector/otelcol-contrib.exe','redis/redis-server.exe'):
                require(sha(source)==value['sha256'],'FIXED_SUPPORT_ARTIFACT_DRIFT')
            target=release_path(root,config)/'supporting-artifacts'/key;target.parent.mkdir(parents=True,exist_ok=True)
            with source.open('rb') as stream,target.open('xb') as dest:shutil.copyfileobj(stream,dest)
            require(sha(target)==sha(source) and not target.samefile(source),'SUPPORT_COPY_DRIFT');target.chmod(stat.S_IREAD)
            frozen[key]={'source':str(source),'path':str(target),'sha256':sha(target),'bytes':target.stat().st_size,'independent_copy':True}
        if config.get('sourceMode') == 'snapshot':
            ui = {name: {**freeze_tree(Path(value['root']), release_path(root,config)/'ui'/name), 'mode': 'frozen-build'}
                  for name, value in old['ui'].items()}
            frozen_trees = {'ui-runtime': freeze_tree(Path(old['uiRuntimeSource']), release_path(root,config)/'ui-runtime/node_modules')}
        else:
            ui={name:{'root':value['root'],'files':source_manifest(Path(value['root']))} for name,value in old['ui'].items()}
            frozen_trees = {}
        lock={'state':'artifact inputs verified; NOT runtime loading','backend':old['backend'],'ui':ui,
              'files':{entry['source']:{'sha256':entry['sha256']} for entry in frozen.values()},'frozen_artifacts':frozen,
              'candidateManifestSha256':sha(release_path(root,config)/'sut-manifest-experiment.json'),'outputAttestationSha256':summary['outputAttestationSha256'],
              'toolchain':{'java':{'path':config['java'],'sha256':sha(Path(config['java']))},'maven':{'path':config['maven'],'sha256':sha(Path(config['maven']))}},
              'moneyActivation':{'state':'NOT_RUN','profileCreated':False,'defaultEnabled':False}}
        if frozen_trees: lock['frozen_trees'] = frozen_trees
        write(release_path(root,config)/'role-lock.json',lock);(release_path(root,config)/'role-lock.json').chmod(stat.S_IREAD)
        actual=subprocess.run([__import__('sys').executable,frozen['launcher/start-jiuwen-consumer-native.py']['path'],
            '--manifest',str(release_path(root,config)/'sut-manifest-experiment.json'),'--closure-root',str(root),
            '--data-dir',str(root/'native-not-created'),'--vault-root',str(W),'--verify-only'],capture_output=True)
        (evidence/'launcher-verify.log').write_bytes(actual.stdout+actual.stderr)
        write(evidence/'launcher-actual-exit.json',{'actual_exit':actual.returncode})
        require(actual.returncode==0 and not (root/'native-not-created').exists(),'ORIGINAL_LAUNCHER_VERIFY_FAILED')
        pin_build_sources(root,config)
        summary['manifestSha256']=sha(release_path(root,config)/'sut-manifest-experiment.json');summary['roleLockSha256']=sha(release_path(root,config)/'role-lock.json')
        load_pinned_template(config)
        pin_build_worktree(config)
        require(tools_manifest()==config['toolInputs'],'FINAL_TOOL_DRIFT')
        verify_output_attestation(root,summary,config)
        summary['complete']=True;print('ARTIFACT_GATE_COMPLETE_NATIVE_NOT_RUN',flush=True)
    finally:save()


if __name__=='__main__':
    parser=argparse.ArgumentParser(description=__doc__);parser.add_argument('phase',choices=['prepare','build','certify']);parser.add_argument('--root',type=Path,required=True)
    parser.add_argument('--certificate-dir',type=Path)
    for name in ('runtime-source','solution-source','core-source','cache-source','template-lock','java','maven','redis'):parser.add_argument('--'+name,type=Path)
    parser.add_argument('--source-mode', choices=('worktree','snapshot'), default='worktree')
    parser.add_argument('--release-root', type=Path)
    parser.add_argument('--ui-source', type=Path)
    parser.add_argument('--platform-cache-source', type=Path)
    parser.add_argument('--upstream-inventory', type=Path, default=Path('D:/GitHub/jiuwenswarm/scripts/e2e_telemetry_trace.py'))
    parser.add_argument('--unsupported-redis', type=Path)
    parser.add_argument('--reuse-runtime', type=Path)
    parser.add_argument('--reuse-qualified-build', type=Path)
    parser.add_argument('--preserve-document-dir', action='append', default=[])
    args=parser.parse_args()
    if args.phase=='prepare':
        require(all(getattr(args,k.replace('-','_')) for k in ('runtime-source','solution-source','core-source','cache-source','template-lock','java','maven','redis')),'PREPARE_INPUTS_MISSING');prepare(args)
    elif args.phase=='build':build(args)
    else:
        require(args.certificate_dir is not None,'CERTIFICATE_DIRECTORY_REQUIRED');certify(args)
