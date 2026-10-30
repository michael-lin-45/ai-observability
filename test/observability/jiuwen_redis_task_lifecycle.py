"""R37-C02: actual RedisTaskStore, independent pools, full raw/index/TTL/RDB lifecycle.

Owned random Redis and three fresh JVMs only; no install, native service or pending input.
"""
import argparse
import base64
import json
import os
from pathlib import Path
import subprocess
import sys
import time
import uuid
import xml.etree.ElementTree as ET
import zipfile

from jiuwen_money_http import redis
from jiuwen_confirmation_joint_recovery import free_port
from jiuwen_shadow_first_create import (require, Rejected, strict_json, sha,
    dependency_snapshot, normalize_classpath, argfile, run_process)

MAIN = 'com.openjiuwen.service.app.controller.a2a.RedisTaskLifecycleProcess'
STORE = 'com/openjiuwen/service/app/controller/a2a/RedisTaskStore'
SOURCE = 'service/agent-service-app/src/main/java/' + STORE + '.java'
TTL = 300000
TOLERANCE = 1000


def canonical(raw):
    try: return json.dumps(strict_json(raw), ensure_ascii=False, sort_keys=True, allow_nan=False)
    except (ValueError, TypeError) as failure: raise Rejected('NONFINITE_OR_INVALID_JSON') from failure


def check_ttl(snapshot, ceiling):
    check_ttl_range(snapshot, ceiling)
    values = snapshot.get('pttl')
    elapsed = snapshot.get('elapsedMs')
    require(type(elapsed) is int and elapsed >= 0, 'ELAPSED_INVALID')
    floor = max(1, ceiling-elapsed-TOLERANCE)
    require(all(type(v) is int and floor <= v <= ceiling for v in values.values()), 'TTL_OUTSIDE_CONFIGURED_WINDOW')


def check_ttl_range(snapshot, ceiling=TTL):
    values=snapshot.get('pttl')
    require(type(values) is dict and set(values) == {'task','index','ready'}, 'TTL_KEY_SET')
    require(all(type(v) is int and 0 < v <= ceiling for v in values.values()), 'TTL_BASIC_RANGE')
    require(abs(values['task']-values['index']) <= TOLERANCE, 'TASK_INDEX_EXPIRATION_SKEW')


def check_decay(first, later, ready_only=False):
    if ready_only:
        for snapshot in (first,later):
            require(type(snapshot['pttl'].get('ready')) is int and 0 < snapshot['pttl']['ready'] <= TTL,'READY_TTL_RANGE')
    else:
        check_ttl_range(first);check_ttl_range(later)
    require(all(type(snapshot.get(key)) is int and snapshot[key] > 0
                for snapshot in (first,later) for key in ('serverStartMs','serverEndMs')),'TIME_TYPE')
    require(all(snapshot['serverStartMs'] <= snapshot['serverEndMs'] for snapshot in (first,later)),'TIME_SAMPLE_ORDER')
    minimum = later['serverStartMs'] - first['serverEndMs'] - TOLERANCE
    maximum = later['serverEndMs'] - first['serverStartMs'] + TOLERANCE
    require(minimum >= -TOLERANCE and maximum >= minimum, 'CLOCK_BACKWARDS')
    for key in (('ready',) if ready_only else ('task', 'index', 'ready')):
        old, new = first['pttl'][key], later['pttl'][key]
        require(type(old) is int and type(new) is int and old > 0 and new > 0, 'TTL_MISSING_OR_PERSISTENT')
        require(new <= old and minimum <= old-new <= maximum, 'EXPIRATION_RENEWED_OR_DRIFT')


def check_views(views, raw):
    require(type(views) is dict and set(views) == {'getA','getB','ownerA','ownerB','foreign'}, 'VIEW_SET')
    for key in ('getA','getB'):
        require(views[key] is None if raw is None else type(views[key]) is str and canonical(views[key]) == canonical(raw), 'FULL_GET_' + key)
    for key in ('ownerA','ownerB'):
        values=views[key]
        require(type(values) is list and len(values) == (0 if raw is None else 1), 'OWNER_COUNT')
        if raw is not None: require(canonical(values[0]) == canonical(raw), 'FULL_LIST_PAYLOAD')
    require(views['foreign'] == [], 'FOREIGN_CONTEXT_LEAK')


def check_snapshot(snapshot, keys, raw):
    require(type(snapshot) is dict and snapshot.get('raw') == {'task':raw,'index':'1' if raw is not None else None,'ready':'1'}, 'RAW_KEY_CONTENT')
    expected = list(keys.values()) if raw is not None else [keys['ready']]
    require(snapshot.get('keys') == sorted(expected), 'KEY_SET_OR_ORPHAN')


def check_identity(raw, spec, writer):
    value=strict_json(raw)
    require(type(value) is dict and set(value)=={'task'},'TASK_ENVELOPE')
    task=value['task']; run=spec['run']
    require(type(task) is dict and type(task.get('status')) is dict,'TASK_STRUCTURE')
    require(task.get('id')=='c02-task-'+run and task.get('contextId')==spec['context'],'TASK_IDENTITY')
    require(task.get('status',{}).get('state')=='TASK_STATE_WORKING','TASK_STATE')
    require(task['status'].get('timestamp')=='2026-10-30T00:00:00Z','INITIAL_TIMESTAMP')
    expected={'batchId':'batch-'+writer+'-'+run,'writer':writer,
              'payload':{'label':'原文-'+writer,'tags':[writer,'原生'],'enabled':True},
              'inputBoundary':{'turn':'turn-'+writer+'-'+run,'session':spec['context']}}
    require(canonical(json.dumps(task.get('metadata'))) == canonical(json.dumps(expected)),'CANDIDATE_PAYLOAD')


def phase_oracle(report, spec, actual, app, phase):
    require(type(report) is dict and type(spec) is dict and type(actual) is dict,'REPORT_SHAPE')
    require(type(actual.get('actual_exit')) is int and actual['actual_exit']==0
            and type(actual.get('pid')) is int and actual['pid']>0
            and type(report.get('pid')) is int and report['pid']==actual['pid'],'JVM_EXIT_OR_PID')
    require(actual.get('exitConfirmed') is True and actual.get('timedOut') is False
            and actual.get('primaryError') is None and actual.get('cleanupErrors')==[],'JVM_PROCESS_NOT_CLEAN')
    require(type(report.get('schemaVersion')) is int and report['schemaVersion']==1,'REPORT_SCHEMA')
    require(report.get('phase')==phase and report.get('run')==spec['run'],'RUN_PHASE_IDENTITY')
    require(Path(report.get('storeSource','')).resolve()==app.resolve(),'ACTUAL_STORE_SOURCE')
    require(report.get('independentPools') is True,'INDEPENDENT_POOLS')


def writer_oracle(report,spec,keys,candidates):
    require(type(report.get('wonA')) is bool and type(report.get('wonB')) is bool and report['wonA']!=report['wonB'] and report.get('arrived')==2,'SINGLE_WINNER')
    require(set(candidates)=={'A','B'},'CANDIDATE_SET')
    for writer,raw in candidates.items():check_identity(raw,spec,writer)
    winner='A' if report['wonA'] else 'B';raw=candidates[winner]
    require(report.get('initialOwner')==[] and report.get('readyBeforeCreate')=='1','INDEX_NOT_INITIALIZED_THROUGH_PRODUCTION')
    for name in ('beforeViews','afterViews'):check_snapshot(report[name],keys,raw);check_ttl(report[name],TTL)
    check_views(report['views'],raw);check_decay(report['beforeViews'],report['afterViews'])
    return winner,raw


def reader_oracle(report,writer,keys,raw):
    for name in ('beforeViews','afterViews'):check_snapshot(report[name],keys,raw)
    check_views(report['views'],raw)
    check_decay(writer['afterViews'],report['beforeViews'])
    check_decay(report['beforeViews'],report['afterViews'])
    require(report.get('recreate') is False and report.get('rawAfterRecreate')==raw,'DUPLICATE_CREATE_CHANGED')
    require(report.get('cas') is True and report.get('staleCas') is False and report.get('staleDelete') is False and report.get('delete') is True,'CAS_DELETE_RESULTS')
    replacement=report['replacementRaw']
    expected=strict_json(raw);expected['task']['metadata']['readerCAS']='committed'
    expected['task']['status']['state']='TASK_STATE_COMPLETED'
    expected['task']['status']['timestamp']='2026-10-30T00:00:01Z'
    require(canonical(replacement)==canonical(json.dumps(expected)),'CAS_REPLACEMENT_FULL_PAYLOAD')
    require(all(report.get(name)==replacement for name in ('rawAfterCas','rawAfterStaleCas','rawAfterStaleDelete')),'STALE_WRITE_CHANGED_WINNER')
    check_snapshot(report['afterDelete'],keys,None);check_views(report['deletedViews'],None)
    require(report['afterDelete']['pttl']['task']==report['afterDelete']['pttl']['index']==-2,'DELETE_LEFT_KEYS')


def deleted_oracle(report,reader,keys):
    for name in ('beforeViews','afterViews'):check_snapshot(report[name],keys,None)
    check_views(report['views'],None)
    for name in ('beforeViews','afterViews'):
        require(report[name]['pttl']['task']==report[name]['pttl']['index']==-2,'DELETED_KEYS_REAPPEARED')
    check_decay(reader['afterDelete'],report['beforeViews'],ready_only=True)
    check_decay(report['beforeViews'],report['afterViews'],ready_only=True)


def check_rdb_input(path, expected):
    require(path.is_file() and path.stat().st_size > 0 and sha(path)==expected,'RDB_RESTART_INPUT_DRIFT')


class OwnedRdbRedis:
    """Only terminate a process this object created; all launches preserve actual exits."""
    def __init__(self, executable, directory, port, label):
        self.process=None; self.stream=None; self.directory=directory; self.label=label
        self.port=port; self.log=directory.parent/(label+'.log')
        self.command=[str(executable),'--bind','127.0.0.1','--port',str(port),
                      '--dir',str(directory),'--dbfilename','c02.rdb','--appendonly','no','--save','']
        self.stream=self.log.open('xb')
        try:
            self.process=subprocess.Popen(self.command,stdout=self.stream,stderr=subprocess.STDOUT)
            deadline=time.monotonic()+20
            while time.monotonic()<deadline:
                require(self.process.poll() is None,'OWNED_REDIS_EXITED_DURING_START')
                try:
                    self.verify(); break
                except (OSError, RuntimeError): time.sleep(.05)
            else: raise Rejected('OWNED_REDIS_START_TIMEOUT')
            self.identity={'pid':self.process.pid,'port':port,'command':self.command,'label':label}
            (directory.parent/(label+'.identity.json')).write_text(json.dumps(self.identity,indent=2),encoding='utf-8')
        except BaseException as primary:
            self.close(primary); raise

    def verify(self):
        require(self.process.poll() is None,'OWNED_REDIS_NOT_ALIVE')
        info=redis(self.port,'INFO','server').decode()
        require('process_id:'+str(self.process.pid)+'\r\n' in info,'REDIS_PID_NOT_OWNED')
        require(redis(self.port,'PING')=='PONG','REDIS_PING')
        expected={'dir':str(self.directory.resolve()),'dbfilename':'c02.rdb','appendonly':'no','save':''}
        for key,value in expected.items():
            reply=redis(self.port,'CONFIG','GET',key)
            require(type(reply) is list and len(reply)==2,'REDIS_CONFIG_SHAPE')
            got=reply[1].decode()
            require(Path(got).resolve()==Path(value).resolve() if key=='dir' else got==value,'REDIS_CONFIG_'+key)

    def save(self, number):
        self.verify()
        require(redis(self.port,'SAVE')=='OK','RDB_SAVE_FAILED')
        source=self.directory/'c02.rdb'
        require(source.is_file() and source.stat().st_size>0,'RDB_FILE_MISSING')
        target=self.directory.parent/('rdb-'+str(number)+'.snapshot')
        with target.open('xb') as output: output.write(source.read_bytes())
        return {'sha256':sha(source),'bytes':source.stat().st_size,'snapshot':str(target)}

    def close(self, primary=None):
        if self.stream is None:return
        failures=[]
        try:
            if self.process is not None:
                try:
                    if self.process.poll() is None:self.process.terminate()
                    self.process.wait(timeout=10)
                except BaseException as failure:
                    failures.append(type(failure).__name__)
                    try:
                        if self.process.poll() is None:self.process.kill()
                        self.process.wait(timeout=10)
                    except BaseException as secondary:failures.append(type(secondary).__name__)
        finally:
            try:self.stream.close()
            except BaseException as failure:failures.append(type(failure).__name__)
            self.stream=None
            value={'pid':self.process.pid if self.process else None,
                   'actual_exit':self.process.poll() if self.process else None,'cleanupErrors':failures,
                   'primaryError':type(primary).__name__ if primary is not None else None}
            value['exitConfirmed']=type(value['actual_exit']) is int
            try:self.log.with_suffix('.exit.json').write_text(json.dumps(value,indent=2),encoding='utf-8')
            except BaseException as failure:
                if primary is None:raise
                primary.add_note('REDIS_EXIT_EVIDENCE_WRITE_FAILED: '+type(failure).__name__)
        if primary is not None:
            if failures or (self.process is not None and not value['exitConfirmed']):
                primary.add_note('REDIS_CLEANUP_FAILED: '+json.dumps(value))
            return
        require(value['exitConfirmed'] and not failures,'REDIS_EXIT_UNCONFIRMED')


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    for name in ('module','runtime-source','java','redis','evidence'):parser.add_argument('--'+name,type=Path,required=True)
    args=parser.parse_args()
    for key in vars(args):setattr(args,key,getattr(args,key).resolve())
    out=args.evidence;out.mkdir(parents=True,exist_ok=False)
    summary={'complete':False,'scope':'R37-C02 only; C03/C04/native not signed'}
    def save(): (out/'summary.json').write_text(json.dumps(summary,indent=2,ensure_ascii=False),encoding='utf-8')
    save();server=None
    try:
        xml=ET.parse(args.module/'target/surefire-reports/TEST-com.bankdemo.jiuwen.result.BankConfirmationRecoveryProcessTest.xml').getroot()
        props={p.get('name'):p.get('value') for p in xml.find('properties')}
        cp=props.get('surefire.test.class.path') or props.get('java.class.path')
        require(bool(cp),'CLASSPATH_MISSING')
        entries=normalize_classpath(cp,args.module); cp=os.pathsep.join(map(str,entries))
        jars=[]
        for path in entries:
            if path.suffix=='.jar':
                with zipfile.ZipFile(path) as archive:
                    if STORE+'.class' in archive.namelist():jars.append(path)
        require(len(jars)==1,'STORE_ARTIFACT_NOT_UNIQUE');app=jars[0]
        harness=args.module/('src/test/java/'+MAIN.replace('.','/')+'.java')
        helpers=[Path(__file__),Path(__file__).with_name('jiuwen_redis_task_lifecycle_test.py'),
                 *[Path(__file__).with_name(name+'.py') for name in ['jiuwen_shadow_first_create','jiuwen_money_http',
                    'jiuwen_confirmation_joint_recovery','jiuwen_confirmation_permit_recovery']]]
        sources=[*helpers,harness,args.runtime_source/SOURCE,args.redis]
        fingerprint=lambda:dependency_snapshot([*sources,*entries])
        summary['before']=fingerprint();summary['classpath']=list(map(str,entries))
        summary['app']={'path':str(app),'sha256':sha(app)};save()
        params={};compiled={}
        for name,source in [('harness',harness),('store-proof',args.runtime_source/SOURCE)]:
            dest=out/(name+'-classes');dest.mkdir();compiled[name]=dest
            file=out/(name+'-javac.args')
            argfile(file,['-parameters','-g','-encoding','UTF-8','--release','17','-cp',cp,'-d',dest,source])
            params[str(file)]=sha(file)
            actual=run_process([str(args.java.with_name('javac.exe')),'@'+str(file)],out/(name+'-javac.log'))
            require(actual['actual_exit']==0,'FRESH_COMPILE_'+name)
        proof={}
        with zipfile.ZipFile(app) as archive:
            for path in compiled['store-proof'].rglob('*.class'):
                entry=path.relative_to(compiled['store-proof']).as_posix()
                require(archive.read(entry)==path.read_bytes(),'STORE_SOURCE_ARTIFACT_MISMATCH')
                proof[entry]=sha(path)
        require(bool(proof),'EMPTY_STORE_PROOF');summary['sourceArtifactProof']=proof
        fresh=dependency_snapshot(compiled.values());summary['freshOutputs']=fresh
        run=uuid.uuid4().hex
        spec={'run':run,'context':'c02-ctx-'+run+'-银行/+','ttlSeconds':300}
        specfile=out/'spec.json';specfile.write_text(json.dumps(spec,ensure_ascii=False),encoding='utf-8');params[str(specfile)]=sha(specfile)
        task='c02-task-'+run;context=base64.urlsafe_b64encode(spec['context'].encode()).decode().rstrip('=')
        keys={'task':'a2a:task:'+task,'index':'a2a:task-context:v1:'+context+':'+task,'ready':'a2a:task-context:v1:ready'}
        data=out/'redis-data';data.mkdir();port=free_port();reports={};summary['phases']={};summary['rdb']=[]
        for index,phase in enumerate(('writer','reader','deleted')):
            if index:check_rdb_input(data/'c02.rdb',summary['rdb'][-1]['sha256'])
            server=OwnedRdbRedis(args.redis,data,port,'redis-'+phase)
            file=out/(phase+'.args')
            argfile(file,['-cp',str(compiled['harness'])+os.pathsep+cp,MAIN,phase,str(port),specfile,out/(phase+'.json'),app])
            params[str(file)]=sha(file)
            actual=run_process([str(args.java),'@'+str(file)],out/(phase+'.log'),args.module)
            report=strict_json((out/(phase+'.json')).read_text(encoding='utf-8'))
            phase_oracle(report,spec,actual,app,phase);reports[phase]=report
            summary['phases'][phase]={'actual':actual,'reportSha256':sha(out/(phase+'.json')),'redis':server.identity}
            if phase=='writer':
                candidates=strict_json((out/'candidates.json').read_text(encoding='utf-8'))
                winner,raw=writer_oracle(report,spec,keys,candidates)
                summary['winner']=winner;summary['candidatesSha256']=sha(out/'candidates.json')
                params[str(out/'candidates.json')]=sha(out/'candidates.json')
            elif phase=='reader':reader_oracle(report,reports['writer'],keys,raw)
            else:deleted_oracle(report,reports['reader'],keys)
            if phase!='deleted':summary['rdb'].append(server.save(index+1))
            server.close();server=None;save();print(phase+' PASS',flush=True)
        summary['after']=fingerprint();require(summary['before']==summary['after'],'SOURCE_DEPENDENCY_DRIFT')
        require(fresh==dependency_snapshot(compiled.values()),'FRESH_OUTPUT_DRIFT')
        require(params=={p:sha(p) for p in params},'PARAMETER_DRIFT')
        summary['parameters']=params;summary['complete']=True
    finally:
        try:
            if server is not None:server.close(sys.exception())
        finally:save()


if __name__=='__main__':main()
