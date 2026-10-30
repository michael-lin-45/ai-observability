"""R37-C03 binary compatibility and real Redis wire fault windows. Owned endpoints only."""
import argparse
import base64
import hashlib
import json
import os
from pathlib import Path
import socket
import socketserver
import subprocess
import threading
import uuid
import xml.etree.ElementTree as ET
import zipfile

from jiuwen_shadow_first_create import (require, Rejected, sha, strict_json, dependency_snapshot,
    normalize_classpath, argfile, run_process, task_identity, LEGACY_REVISION)
from jiuwen_redis_task_lifecycle import OwnedRdbRedis, canonical
from jiuwen_confirmation_joint_recovery import free_port

PKG='com/openjiuwen/service/app/controller/a2a/'
ROOT='service/agent-service-app/src/main/java/'
MAIN='com.openjiuwen.service.app.orchestrator.ConditionalStoreCompatibilityProcess'
API=PKG+'ConditionalTaskStore'
STORE=PKG+'RedisTaskStore'
WRAPPER=PKG+'WriteThrottlingTaskStore'
COORDINATOR='com/openjiuwen/service/app/orchestrator/RemoteInvocationBatchCoordinator'


class ClientBoundaryReset(ConnectionError):
    pass


def frame(stream, client_boundary=False):
    try:kind=stream.read(1)
    except ConnectionResetError as failure:
        if client_boundary:raise ClientBoundaryReset() from failure
        raise
    if not kind:return None,b''
    line=stream.readline();require(line.endswith(b'\r\n'),'PROXY_TRUNCATED_FRAME')
    wire=kind+line;value=line[:-2]
    if kind in (b'+',b'-'):return value,wire
    if kind==b':':return int(value),wire
    if kind==b'$':
        size=int(value);require(-1<=size<=16*1024*1024,'PROXY_SIZE')
        if size==-1:return None,wire
        payload=stream.read(size+2);require(len(payload)==size+2 and payload.endswith(b'\r\n'),'PROXY_SHORT_BULK')
        return payload[:-2],wire+payload
    if kind==b'*':
        count=int(value);require(0<=count<=10000,'PROXY_ARRAY_SIZE');items=[]
        for _ in range(count):
            item,raw=frame(stream);require(bool(raw),'PROXY_SHORT_ARRAY');items.append(item);wire+=raw
        return items,wire
    raise Rejected('PROXY_FRAME_KIND')


class FaultProxy:
    def __init__(self, truth_port, mode, evidence):
        require(mode in ('index-before','index-after','eval-before','eval-after','healthy'),'PROXY_MODE')
        self.mode=mode;self.events=[];self.errors=[];self.disconnects=[];self.closed=False
        self.lock=threading.Lock();self.evidence=evidence
        owner=self
        class Handler(socketserver.BaseRequestHandler):
            def handle(self):
                try:
                    self.request.settimeout(10)
                    with socket.create_connection(('127.0.0.1',truth_port),timeout=10) as backend:
                        with self.request.makefile('rb') as client,backend.makefile('rb') as source:
                            while True:
                                try:words,wire=frame(client,client_boundary=True)
                                except ClientBoundaryReset:
                                    with owner.lock:owner.disconnects.append('client-reset-between-commands')
                                    return
                                if not wire:return
                                require(type(words) is list and words and type(words[0]) is bytes,'PROXY_COMMAND')
                                command=words[0].upper().decode('ascii')
                                index=command=='SETEX' and words[1].startswith(b'a2a:task-context:v1:')
                                evaluate=command=='EVAL' and len(words)>=6 and words[3].startswith(b'a2a:task:')
                                target=(index if mode.startswith('index-') else evaluate) and mode!='healthy'
                                event={'command':command,'commandSha256':hashlib.sha256(wire).hexdigest(),
                                       'target':target,'forwarded':False,'backendReply':None,'clientReply':False,'dropped':False}
                                if evaluate:event.update(taskKey=words[3].decode(),payloadSha256=hashlib.sha256(words[4]).hexdigest())
                                if target and mode.endswith('before'):
                                    event['dropped']=True
                                    with owner.lock:owner.events.append(event)
                                    return
                                backend.sendall(wire);event['forwarded']=True
                                reply,raw=frame(source);require(bool(raw),'PROXY_NO_BACKEND_REPLY')
                                event['backendReply']=raw.decode('utf-8') if len(raw)<200 else 'sha256:'+hashlib.sha256(raw).hexdigest()
                                if target and mode.endswith('after'):
                                    event['dropped']=True
                                    with owner.lock:owner.events.append(event)
                                    return
                                self.request.sendall(raw);event['clientReply']=True
                                with owner.lock:owner.events.append(event)
                except BaseException as failure:
                    with owner.lock:owner.errors.append(type(failure).__name__)
        class Server(socketserver.ThreadingTCPServer):
            allow_reuse_address=False
            daemon_threads=False
        self.server=Server(('127.0.0.1',0),Handler);self.port=self.server.server_address[1]
        self.thread=threading.Thread(target=self.server.serve_forever,name='owned-c03-proxy')
        self.thread.start()

    def close(self,primary=None):
        if self.closed:return
        try:
            self.server.shutdown();self.server.server_close();self.thread.join(timeout=15)
            value={'mode':self.mode,'events':self.events,'errors':self.errors,'disconnects':self.disconnects,'threadStopped':not self.thread.is_alive()}
            with self.evidence.open('x',encoding='utf-8') as output:json.dump(value,output,indent=2)
            self.closed=True
            require(value['threadStopped'] and not self.errors,'PROXY_EXIT_NOT_CLEAN')
        except BaseException as failure:
            if primary is None:raise
            primary.add_note('PROXY_CLEANUP_FAILED: '+type(failure).__name__)


def identity(report,spec,actual):
    require(type(report) is dict and type(report.get('schemaVersion')) is int and report['schemaVersion']==1,'REPORT_SCHEMA')
    require(type(report.get('pid')) is int and type(actual.get('pid')) is int
            and actual['pid']>0 and report['pid']==actual['pid'],'REPORT_PID')
    require(type(report.get('run')) is str and type(report.get('phase')) is str
            and report['run']==spec['run'] and report['phase']==spec['phase'],'REPORT_IDENTITY')
    require(report.get('remoteCalls')==0 and type(report.get('remoteCalls')) is int,'UNEXPECTED_REMOTE_CALL')
    require(set(report.get('sources',{}))==set(spec['sources']),'SOURCE_SET')
    for key,value in spec['sources'].items():
        require(Path(report['sources'][key]).resolve()==Path(value).resolve(),'SOURCE_'+key)


def typed_equal(value,expected):
    if type(value) is not type(expected):return False
    if type(expected) is dict:return set(value)==set(expected) and all(typed_equal(value[k],v) for k,v in expected.items())
    if type(expected) is list:return len(value)==len(expected) and all(typed_equal(a,b) for a,b in zip(value,expected))
    return value==expected


def binary_oracle(report,spec,actual,red=False):
    identity(report,spec,actual)
    require(type(actual['actual_exit']) is int and actual['actual_exit']==(3 if red else 0),'BINARY_EXIT')
    require(report.get('interfaceDefault') is (not red),'INTERFACE_DEFAULT')
    require(set(report.get('cases',{}))=={'direct','wrapper','coordinator'},'BINARY_CASE_SET')
    require(report.get('keys')==[] and report.get('raw')=={} and report.get('pttl')=={},'UNSUPPORTED_HAS_WRITES')
    for mode,item in report['cases'].items():
        expected={'kind':'UNCONTROLLED','type':'java.lang.AbstractMethodError','unsupported':False} if red else {
            'kind':'PERSISTENCE_FAILURE','type':'org.a2aproject.sdk.server.tasks.TaskPersistenceException','unsupported':True}
        require(typed_equal(item.get('outcome'),expected),'BINARY_UNSUPPORTED_OUTCOME')
        require(type(item.get('saves')) is int and item['saves']==0 and type(item.get('creates')) is int
                and item['creates']==(0 if mode=='direct' else 1),'NONATOMIC_FALLBACK')
        require(item.get('storedRaw') is None and item.get('anchorRaw') is None
                and item.get('cacheContainsBeforeRead') is False and item.get('cachedRaw')=='null','UNSUPPORTED_ADMITTED')


def fault_oracle(report,spec,actual,transcript,mode):
    identity(report,spec,actual)
    require(type(actual['actual_exit']) is int and actual['actual_exit']==0,'FAULT_JVM_EXIT')
    require(report.get('interfaceDefault') is True and set(report.get('cases',{}))=={'coordinator'},'FAULT_CASE_SET')
    item=report['cases']['coordinator'];healthy=mode=='healthy'
    expected={'kind':'RETURN','value':True} if healthy else {'kind':'PERSISTENCE_FAILURE',
        'type':'org.a2aproject.sdk.server.tasks.TaskPersistenceException','unsupported':False}
    require(typed_equal(item.get('outcome'),expected) and type(item.get('saves')) is int and item['saves']==0
            and type(item.get('creates')) is int and item['creates']==1,'FAULT_OUTCOME_OR_FALLBACK')
    attempted=item['attemptedRaw'];task_identity(attempted,spec,'A')
    require(item.get('anchorRaw')==(attempted if healthy else None),'FAULT_ADMISSION_ANCHOR')
    require(item.get('cacheContainsBeforeRead') is healthy,'FAILED_WRAPPER_CACHED_SUCCESS')
    committed=healthy or mode=='eval-after';indexed=mode!='index-before'
    raw=report['raw'];task='a2a:task:shadow:bank:parent-'+spec['run']
    indices=[key for key in raw if key.startswith('a2a:task-context:v1:')]
    encoded=base64.urlsafe_b64encode(('sid-'+spec['run']).encode()).decode().rstrip('=')
    expected_index='a2a:task-context:v1:'+encoded+':shadow:bank:parent-'+spec['run']
    require(indices==([expected_index] if indexed else []),'FAULT_INDEX_IDENTITY')
    require(report['keys']==sorted(([task] if committed else [])+indices),'FAULT_KEY_SET')
    require(raw.get(task)==(attempted if committed else None),'FAULT_COMMIT_STATE')
    require(all(raw[k]=='1' for k in indices),'FAULT_INDEX_VALUE')
    require(set(report['pttl'])==set(raw) and all(type(v) is int and 0<v<=300000 for v in report['pttl'].values()),'FAULT_TTL')
    require(item.get('storedRaw')==(attempted if committed else None),'FAULT_RAW_SNAPSHOT')
    require(item.get('cachedRaw')==(attempted if committed else 'null'),'FAULT_WRAPPER_READ')
    require(transcript.get('mode')==mode and transcript.get('threadStopped') is True and transcript.get('errors')==[],'PROXY_TRANSCRIPT')
    events=transcript.get('events',[]);require(type(events) is list and bool(events),'PROXY_EMPTY')
    targets=[event for event in events if event.get('target') is True]
    require(bool(targets) is (not healthy),'FAULT_NOT_INJECTED')
    for event in targets:
        require(event.get('command')==('SETEX' if mode.startswith('index-') else 'EVAL'),'WRONG_TARGET_COMMAND')
        require(event.get('dropped') is True and event.get('clientReply') is False,'ACK_NOT_DROPPED')
        require(event.get('forwarded') is mode.endswith('after'),'FAULT_WRONG_SIDE_OF_COMMIT')
        if mode.endswith('before'):require(event.get('backendReply') is None,'BEFORE_REACHED_BACKEND')
        elif mode.startswith('index-'):require(event.get('backendReply')=='+OK\r\n','INDEX_WITHOUT_SETEX_ACK')
        else:require(event.get('backendReply') in (':1\r\n',':0\r\n'),'EVAL_WITHOUT_INTEGER_ACK')
    evals=[e for e in events if e.get('command')=='EVAL']
    if mode.startswith('index-'):require(not evals,'INDEX_FAILURE_EXECUTED_LUA')
    if mode.startswith('eval-') or healthy:
        require(bool(evals),'LUA_NOT_CALLED')
        require(all(e.get('taskKey')==task and e.get('payloadSha256')==hashlib.sha256(attempted.encode()).hexdigest() for e in evals),'LUA_PAYLOAD_NOT_BOUND')
    if mode=='eval-after':require(any(e.get('backendReply')==':1\r\n' for e in targets),'MISSING_COMMIT_BEFORE_ACK_LOSS')
    if healthy:require(any(e.get('forwarded') is True and e.get('clientReply') is True and e.get('backendReply')==':1\r\n' for e in evals),'HEALTHY_LUA_NOT_ACKED')
    retry=report.get('healthyRetry',{})
    require(typed_equal(retry.get('first'),{'kind':'RETURN','value':not committed})
            and typed_equal(retry.get('second'),{'kind':'RETURN','value':False}) and retry.get('raw')==attempted,'HEALTHY_RETRY_REPLACED_WINNER')


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    for key in ('module','runtime-source','java','redis','evidence'):parser.add_argument('--'+key,type=Path,required=True)
    parser.add_argument('--fixed-source',type=Path);parser.add_argument('--probe-red',action='store_true')
    args=parser.parse_args()
    for key,value in vars(args).items():
        if isinstance(value,Path):setattr(args,key,value.resolve())
    out=args.evidence;out.mkdir(parents=True,exist_ok=False)
    summary={'complete':False,'scope':'R37-C03 binary/wire private persistence only; no native or C04'}
    def save():(out/'summary.json').write_text(json.dumps(summary,indent=2),encoding='utf-8')
    save();server=None;proxy=None
    try:
        xml=ET.parse(args.module/'target/surefire-reports/TEST-com.bankdemo.jiuwen.result.BankConfirmationRecoveryProcessTest.xml').getroot()
        props={p.get('name'):p.get('value') for p in xml.find('properties')}
        entries=normalize_classpath(props.get('surefire.test.class.path') or props.get('java.class.path'),args.module)
        cp=os.pathsep.join(map(str,entries));apps=[]
        for path in entries:
            if path.suffix=='.jar':
                with zipfile.ZipFile(path) as z:
                    if STORE+'.class' in z.namelist():apps.append(path)
        require(len(apps)==1,'APP_NOT_UNIQUE');app=apps[0]
        source=out/'legacy-source';source.mkdir();old=[]
        for name in ('ConditionalTaskStore','RedisTaskStore'):
            value=subprocess.check_output(['git','-C',str(args.runtime_source),'show',LEGACY_REVISION+':'+ROOT+PKG+name+'.java'])
            p=source/(name+'.java');p.write_bytes(value);old.append(p)
        require(b'compareAndSetNew' not in old[0].read_bytes() and b'compareAndSetNew' not in old[1].read_bytes(),'LEGACY_ALREADY_NEW_API')
        harness=args.module/('src/test/java/'+MAIN.replace('.','/')+'.java')
        tools=[Path(__file__).with_name(name+'.py') for name in ('jiuwen_conditional_store_contract','jiuwen_conditional_store_contract_test',
               'jiuwen_shadow_first_create','jiuwen_redis_task_lifecycle','jiuwen_money_http','jiuwen_confirmation_joint_recovery','jiuwen_confirmation_permit_recovery')]
        fixed=args.fixed_source/(ROOT+API+'.java') if args.fixed_source else None
        inputs=[*tools,*old,harness,args.redis,*[args.runtime_source/(ROOT+name+'.java') for name in (API,STORE,WRAPPER,COORDINATOR)]]
        if fixed:inputs.append(fixed)
        fingerprint=lambda:dependency_snapshot([*inputs,*entries])
        summary['before']=fingerprint();summary['app']={'path':str(app),'sha256':sha(app)};summary['legacyRevision']=LEGACY_REVISION;save()
        classes={};params={}
        compilations=[('harness',[harness]),('legacy',old),('current-proof',[args.runtime_source/(ROOT+name+'.java') for name in (API,STORE,WRAPPER,COORDINATOR)])]
        if fixed:compilations.append(('fixed-api',[fixed]))
        for label,files in compilations:
            dest=out/(label+'-classes');dest.mkdir();classes[label]=dest
            param=out/(label+'.javac.args');argfile(param,['-parameters','-g','-encoding','UTF-8','--release','17','-cp',cp,'-d',dest,*files]);params[str(param)]=sha(param)
            actual=run_process([str(args.java.with_name('javac.exe')),'@'+str(param)],out/(label+'.javac.log'))
            require(actual['actual_exit']==0,'COMPILE_'+label)
        proof={}
        with zipfile.ZipFile(app) as z:
            for p in classes['current-proof'].rglob('*.class'):
                key=p.relative_to(classes['current-proof']).as_posix();require(z.read(key)==p.read_bytes(),'CURRENT_SOURCE_JAR_MISMATCH');proof[key]=sha(p)
        require(proof,'EMPTY_SOURCE_PROOF');summary['currentSourceProof']=proof
        runtime_old=out/'legacy-runtime';runtime_old.mkdir()
        for p in classes['legacy'].rglob('*.class'):
            relative=p.relative_to(classes['legacy'])
            if relative.as_posix()==API+'.class':continue
            target=runtime_old/relative;target.parent.mkdir(parents=True,exist_ok=True);target.write_bytes(p.read_bytes())
        require(not (runtime_old/(API+'.class')).exists(),'OLD_INTERFACE_ON_RUNTIME_PATH')
        require((runtime_old/(STORE+'.class')).exists(),'LEGACY_BINARY_MISSING')
        fresh=dependency_snapshot([*classes.values(),runtime_old]);summary['freshOutputs']=fresh
        matrix=[('binary-red','binary',True,None)]
        if not args.probe_red:
            require(fixed is not None,'FIXED_SOURCE_REQUIRED')
            matrix.append(('binary-fixed','binary',False,None))
            matrix.extend((mode,'fault',False,mode) for mode in ('index-before','index-after','eval-before','eval-after','healthy'))
        summary['cases']={}
        for label,phase,red,mode in matrix:
            case=out/label;case.mkdir();data=case/'redis-data';data.mkdir();run=uuid.uuid4().hex
            try:
                server=OwnedRdbRedis(args.redis,data,free_port(),'redis')
                if mode:proxy=FaultProxy(server.port,mode,case/'proxy.json')
                binary=phase=='binary';overlay=[] if red else [str(classes['fixed-api'])]
                if binary:overlay.append(str(runtime_old))
                spec={'run':run,'phase':phase,'sources':{'interface':str(app if red else classes['fixed-api']),
                      'store':str(runtime_old if binary else app),'wrapper':str(app),'coordinator':str(app)}}
                file=case/'java.args';argfile(file,['-cp',os.pathsep.join([*overlay,str(classes['harness']),cp]),MAIN,phase,
                         str(proxy.port if proxy else server.port),str(server.port),run,case/'observed.json']);params[str(file)]=sha(file)
                actual=run_process([str(args.java),'@'+str(file)],case/'jvm.log',args.module)
                (case/'spec.json').write_text(json.dumps(spec,indent=2),encoding='utf-8');params[str(case/'spec.json')]=sha(case/'spec.json')
                report=strict_json((case/'observed.json').read_text(encoding='utf-8'))
                if proxy:proxy.close();proxy=None
                if binary:binary_oracle(report,spec,actual,red)
                else:fault_oracle(report,spec,actual,strict_json((case/'proxy.json').read_text()),mode)
                summary['cases'][label]={'actual':actual,'reportSha256':sha(case/'observed.json')};save();print(label+' PASS',flush=True)
            finally:
                primary=__import__('sys').exception()
                try:
                    if proxy is not None:proxy.close(primary);proxy=None
                finally:
                    if server is not None:server.close(primary);server=None
        summary['after']=fingerprint();require(summary['before']==summary['after'],'SOURCE_DEPENDENCY_DRIFT')
        require(fresh==dependency_snapshot([*classes.values(),runtime_old]),'COMPILED_BINARY_DRIFT')
        require(params=={p:sha(p) for p in params},'PARAMETER_DRIFT');summary['parameters']=params
        if args.probe_red:raise Rejected('BINARY_CONTRACT_RED_ABSTRACT_METHOD_ERROR')
        summary['complete']=True
    finally:save()


if __name__=='__main__':main()
