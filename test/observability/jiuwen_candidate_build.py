"""R37-C04 five-stage isolated fresh build; artifact gate only, no native activation.

prepare creates independent source worktrees/cache and a Git-exact A1 export.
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
import tarfile
import time
import xml.etree.ElementTree as ET
import zipfile

from jiuwen_shadow_first_create import require, sha

W = Path(__file__).resolve().parents[2]
A1 = 'demo/mobile-bank-jiuwen-java/adapter/business-result'
ROLES = ('intent','balance','transfer','wealth-advisor','wealth-purchase','general-assistant')
OUTPUT_DIRS = {'target','.git','logs','node_modules','dist','coverage','.cache','.vite','test-results','playwright-report'}


def write(path,value):
    with path.open('x',encoding='utf-8') as output:json.dump(value,output,ensure_ascii=False,indent=2)


def source_manifest(root):
    result={}
    for base,dirs,files in os.walk(root):
        rel=Path(base).relative_to(root)
        if 'src' not in rel.parts:dirs[:]=[d for d in dirs if d not in OUTPUT_DIRS]
        for name in files:
            if name=='.git' or ('src' not in rel.parts and name=='.flattened-pom.xml'):continue
            path=Path(base)/name
            require(not path.is_symlink(),'LINKED_SOURCE_INPUT')
            result[path.relative_to(root).as_posix()]=sha(path)
    return result


def cache_manifest(root):
    return {p.relative_to(root).as_posix():sha(p) for p in root.rglob('*') if p.is_file()}


def git(root,*args):
    return subprocess.check_output(['git','-C',str(root),*args]).decode('utf-8').strip()


def pin(root,revision=None):
    require(not git(root,'status','--porcelain'),'SOURCE_DIRTY')
    current=git(root,'rev-parse','HEAD')
    if revision:require(current==revision,'SOURCE_REVISION_DRIFT')
    return current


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
        require(any(row['module']==module and row['tests']>0 for row in suites),'MODULE_REPORT_MISSING')
    for name in result['requiredSuites']:
        rows=[row for row in suites if row['suite']==name]
        require(len(rows)==1 and rows[0]['tests']>0 and rows[0]['skipped']==0,'REQUIRED_GATE_NOT_EXECUTED')


def read_reports(roots,archive):
    suites=[];archive.mkdir()
    for label,root in roots.items():
        dest=archive/label;dest.mkdir()
        for path in sorted(root.glob('TEST-*.xml')):
            document=ET.parse(path).getroot()
            row={'module':label,'suite':document.get('name'),
                 **{key:int(document.get(key)) for key in ('tests','failures','errors','skipped')},'skipCases':[]}
            for case in document.findall('testcase'):
                if case.find('skipped') is not None:row['skipCases'].append(case.get('name'))
            copied=dest/path.name;shutil.copy2(path,copied);require(sha(path)==sha(copied),'XML_COPY_DRIFT')
            row['xmlSha256']=sha(copied);suites.append(row)
    return suites


def run_stage(name,root,goals,config,required_modules,required_suites):
    directory=Path(config['root'])/'evidence'/name;directory.mkdir()
    before=source_manifest(root);write(directory/'source-before.json',before)
    env={k:v for k,v in os.environ.items() if k not in ('SERVER__PORT','SPRING_PROFILES_ACTIVE','JAVA_TOOL_OPTIONS','_JAVA_OPTIONS','JDK_JAVA_OPTIONS')}
    env['JAVA_HOME']=str(Path(config['java']).parent.parent);env['PATH']=str(Path(config['java']).parent)+os.pathsep+env['PATH']
    env['TEMP']=env['TMP']=str(Path(config['root'])/'temp')
    command=[config['maven'],'-o','-B','-ntp','-Dmaven.repo.local='+str(Path(config['root'])/'repository'),
             '-Djava.io.tmpdir='+env['TEMP'],*goals]
    process=None;primary=None;cleanup=[];started=time.monotonic()
    with (directory/'maven.log').open('xb') as output:
        try:
            process=subprocess.Popen(command,cwd=root,env=env,stdout=output,stderr=subprocess.STDOUT)
            process.wait()
        except BaseException as error:primary=error
        finally:
            if process is not None and process.poll() is None:
                try:process.terminate();process.wait(timeout=10)
                except BaseException as error:
                    cleanup.append(type(error).__name__)
                    try:process.kill();process.wait(timeout=10)
                    except BaseException as secondary:cleanup.append(type(secondary).__name__)
            actual={'pid':process.pid if process else None,'actual_exit':process.poll() if process else None,
                    'primaryError':type(primary).__name__ if primary else None,'cleanupErrors':cleanup,
                    'seconds':time.monotonic()-started,'command':command}
            write(directory/'actual-exit.json',actual)
    if primary is not None:raise primary
    require(not cleanup,'BUILD_CLEANUP_FAILED')
    after=source_manifest(root);write(directory/'source-after.json',after)
    reports={key:root/path/'target/surefire-reports' for key,path in required_modules.items()}
    suites=read_reports(reports,directory/'xml')
    result={**actual,'sourceStable':before==after,'suites':suites,'requiredModules':list(required_modules),
            'mustReport':['bank-demo-common','intent-agent-runtime'] if name=='six-suts' else list(required_modules),
            'requiredSuites':required_suites,'logSha256':sha(directory/'maven.log')}
    write(directory/'result.json',result);validate_stage(result)
    return result


def prepare(args):
    root=args.root.resolve();require(not root.exists(),'CLOSURE_ALREADY_EXISTS')
    revisions={name:pin(path) for name,path in [('runtime',args.runtime_source),('solution',args.solution_source),('core',args.core_source),('worktree',W)]}
    root.mkdir();(root/'evidence').mkdir();(root/'temp').mkdir()
    write(root/'evidence/shared-cache-before.json',cache_manifest(args.cache_source))
    for name,source in [('runtime',args.runtime_source),('solution',args.solution_source)]:
        subprocess.run(['git','-C',str(source),'worktree','add','--detach',str(root/name),revisions[name]],check=True,
                       stdout=subprocess.DEVNULL,stderr=subprocess.PIPE)
    (root/'core').symlink_to(args.core_source.resolve(),target_is_directory=True)
    shutil.copytree(args.cache_source,root/'repository')
    require(cache_manifest(root/'repository')==json.loads((root/'evidence/shared-cache-before.json').read_text()),'CACHE_COPY_MISMATCH')
    original=args.cache_source/'com/openjiuwen/agent-service-app/0.1.3/agent-service-app-0.1.3.jar'
    copied=root/'repository/com/openjiuwen/agent-service-app/0.1.3/agent-service-app-0.1.3.jar'
    require(not original.samefile(copied),'CACHE_HARDLINK_FORBIDDEN')
    source=subprocess.check_output(['git','-C',str(W),'archive',revisions['worktree']+':'+A1])
    export=root/'a1';export.mkdir()
    with tarfile.open(fileobj=io.BytesIO(source)) as archive:
        archive.extractall(export,filter='data')
    tree=subprocess.check_output(['git','-C',str(W),'ls-tree','-rz',revisions['worktree']+':'+A1])
    origin={}
    for entry in tree.split(b'\0'):
        if not entry:continue
        meta,name=entry.split(b'\t',1);mode,kind,oid=meta.split()
        require(kind==b'blob' and mode!=b'120000','A1_EXPORT_LINK_OR_SUBMODULE')
        file=export/name.decode();expected=subprocess.check_output(['git','-C',str(W),'cat-file','blob',oid.decode()])
        require(file.read_bytes()==expected,'A1_EXPORT_NOT_GIT_EXACT');origin[name.decode()]={'gitBlob':oid.decode(),'sha256':sha(file)}
    write(root/'evidence/a1-origin.json',origin)
    for name in revisions:
        pin({'runtime':args.runtime_source,'solution':args.solution_source,'core':args.core_source,'worktree':W}[name],revisions[name])
    config={'root':str(root),'revisions':revisions,'coreSource':str(args.core_source.resolve()),
            'runtimeOrigin':str(args.runtime_source.resolve()),'solutionOrigin':str(args.solution_source.resolve()),
            'sharedCache':str(args.cache_source.resolve()),'templateLock':str(args.template_lock.resolve()),
            'java':str(args.java.resolve()),'maven':str(args.maven.resolve()),'redis':str(args.redis.resolve()),
            'a1ExportSha256':sha(root/'evidence/a1-origin.json'),'coreSha256':sha(root/'repository/com/openjiuwen/agent-core-java/0.1.17-obs-bank-consumer-1/agent-core-java-0.1.17-obs-bank-consumer-1.jar')}
    write(root/'preflight.json',config)
    print('ISOLATED_SOURCE_CACHE_READY',flush=True)


def verify_release(root,manifest,freezer):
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
                if kind=='business_result' and role not in freezer.A1_ROLES:continue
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


def build(args):
    root=args.root.resolve();config=json.loads((root/'preflight.json').read_text())
    evidence=root/'evidence';require(not (evidence/'build-summary.json').exists(),'BUILD_REENTRY_FORBIDDEN')
    summary={'complete':False,'scope':'C04 artifact gate only; native NOT_RUN','stages':{}}
    def save():(evidence/'build-summary.json').write_text(json.dumps(summary,indent=2),encoding='utf-8')
    save()
    try:
        before={key:source_manifest(root/key) for key in ('runtime','solution','a1')};write(evidence/'all-source-before.json',before)
        for key in ('runtime','solution','core'):pin(root/key,config['revisions'][key])
        redis='-Dfeat037.redis.executable='+config['redis'];selected=['bank-demo-common',*[role+'-agent-runtime' for role in ROLES]]
        runtime_modules={'spec':'service/agent-service-spec','common':'service/agent-service-adapters/agent-service-adapters-common',
                         'agentcore':'service/agent-service-adapters/agent-service-adapters-agentcore','app':'service/agent-service-app'}
        demo=root/'solution/common/example/bank-intent-acceptance-demo'
        stages=[('runtime',root/'runtime',['-pl','service/agent-service-app,service/agent-service-adapters/agent-service-adapters-agentcore','-am',redis,'clean','install'],runtime_modules,
                 ['com.openjiuwen.service.app.controller.a2a.ConditionalTaskStoreCompatibilityTest','com.openjiuwen.service.app.controller.a2a.RedisTaskStoreFirstCreateRealRedisTest']),
                ('ext',root/'solution/common/agent-runtime-ext-java/agent-service-adapters/agent-service-adapters-agentcore-ext',[redis,'clean','install'],{'ext':'.'},[]),
                ('bank-common',demo/'bank-demo-common',['clean','install'],{'common':'.'},[]),
                ('a1',root/'a1',[redis,'-Dbank.business-result.vertical.enabled=true','clean','install'],{'a1':'.'},
                 ['com.bankdemo.jiuwen.result.BankModelFailureRailTest','com.bankdemo.jiuwen.result.BankConfirmationRecoveryProcessTest','com.openjiuwen.service.app.orchestrator.BankBusinessResultHttpVerticalTest']),
                ('six-suts',demo,['-pl',','.join(selected),'-am','clean','package'],{p:p for p in selected},[])]
        for name,path,goals,reports,required in stages:
            print('START '+name,flush=True)
            summary['stages'][name]=run_stage(name,path,goals,config,reports,required);save();print('END '+name,flush=True)
        after={key:source_manifest(root/key) for key in before};write(evidence/'all-source-after.json',after)
        require(before==after,'WHOLE_SOURCE_DRIFT')
        require(cache_manifest(Path(config['sharedCache']))==json.loads((evidence/'shared-cache-before.json').read_text()),'SHARED_REPOSITORY_CHANGED')
        spec=importlib.util.spec_from_file_location('owned_release_freezer',W/'scripts/observability/freeze-jiuwen-consumer-release.py')
        freezer=importlib.util.module_from_spec(spec);spec.loader.exec_module(freezer)
        libraries={kind:root/'repository'/('com/bankdemo/jiuwen' if kind=='business_result' else 'com/openjiuwen')/artifact/version/(artifact+'-'+version+'.jar')
                   for kind,(artifact,version) in freezer.LIBRARIES.items()}
        baseline={'sourceVersion':'0.1.16','coreSha256':config['coreSha256'],**{key+'Commit':value for key,value in config['revisions'].items()}}
        manifest=freezer.freeze(demo,root/'release',libraries,baseline)
        summary['readback']=verify_release(root,manifest,freezer)
        # Copy each support artifact to immutable new storage; never inherit an active profile.
        old=json.loads(Path(config['templateLock']).read_text());frozen={}
        for key,value in old['frozen_artifacts'].items():
            source=Path(value['source'])
            if key=='reranker/mock_reranker.py':source=demo/'mock_reranker.py'
            if key in ('backend','collector/otelcol-contrib.exe','redis/redis-server.exe'):require(sha(source)==value['sha256'],'FIXED_SUPPORT_ARTIFACT_DRIFT')
            target=root/'release/supporting-artifacts'/key;target.parent.mkdir(parents=True,exist_ok=True)
            with source.open('rb') as stream,target.open('xb') as dest:shutil.copyfileobj(stream,dest)
            require(sha(target)==sha(source) and not target.samefile(source),'SUPPORT_COPY_DRIFT');target.chmod(stat.S_IREAD)
            frozen[key]={'source':str(source),'path':str(target),'sha256':sha(target),'bytes':target.stat().st_size,'independent_copy':True}
        ui={name:{'root':value['root'],'files':source_manifest(Path(value['root']))} for name,value in old['ui'].items()}
        lock={'state':'artifact inputs verified; NOT runtime loading','backend':old['backend'],'ui':ui,
              'files':{entry['source']:{'sha256':entry['sha256']} for entry in frozen.values()},'frozen_artifacts':frozen,
              'candidateManifestSha256':sha(root/'release/sut-manifest-experiment.json'),
              'toolchain':{'java':{'path':config['java'],'sha256':sha(Path(config['java']))},'maven':{'path':config['maven'],'sha256':sha(Path(config['maven']))}},
              'moneyActivation':{'state':'NOT_RUN','profileCreated':False,'defaultEnabled':False}}
        write(root/'release/role-lock.json',lock);(root/'release/role-lock.json').chmod(stat.S_IREAD)
        actual=subprocess.run([__import__('sys').executable,frozen['launcher/start-jiuwen-consumer-native.py']['path'],
            '--manifest',str(root/'release/sut-manifest-experiment.json'),'--closure-root',str(root),
            '--data-dir',str(root/'native-not-created'),'--vault-root',str(W),'--verify-only'],capture_output=True)
        (evidence/'launcher-verify.log').write_bytes(actual.stdout+actual.stderr)
        write(evidence/'launcher-actual-exit.json',{'actual_exit':actual.returncode})
        require(actual.returncode==0 and not (root/'native-not-created').exists(),'ORIGINAL_LAUNCHER_VERIFY_FAILED')
        for name in ('runtime','solution','core'):pin(root/name,config['revisions'][name])
        summary['manifestSha256']=sha(root/'release/sut-manifest-experiment.json');summary['roleLockSha256']=sha(root/'release/role-lock.json')
        summary['complete']=True;print('ARTIFACT_GATE_COMPLETE_NATIVE_NOT_RUN',flush=True)
    finally:save()


if __name__=='__main__':
    parser=argparse.ArgumentParser(description=__doc__);parser.add_argument('phase',choices=['prepare','build']);parser.add_argument('--root',type=Path,required=True)
    for name in ('runtime-source','solution-source','core-source','cache-source','template-lock','java','maven','redis'):parser.add_argument('--'+name,type=Path)
    args=parser.parse_args()
    if args.phase=='prepare':
        require(all(getattr(args,k.replace('-','_')) for k in ('runtime-source','solution-source','core-source','cache-source','template-lock','java','maven','redis')),'PREPARE_INPUTS_MISSING');prepare(args)
    else:build(args)
