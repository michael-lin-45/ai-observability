"""146 actual Root SDK terminal save before-write / lost-ACK windows and sealed recovery."""
import argparse,concurrent.futures,hashlib,http.client,json,os,subprocess,sys,time,uuid
from pathlib import Path
import xml.etree.ElementTree as ET
from jiuwen_bank_sdk_durable_push import DurableNode,Relay,require_archive_ready
from jiuwen_bank_sdk_callback_cancel import journal,raw_task,wait,save
from jiuwen_confirmation_joint_recovery import free_port,request,task_state
from jiuwen_money_http import OwnedRedis,redis,send,task_updates,await_pending,await_events
from jiuwen_restricted_recovery import require,frozen_event_payloads,body_observation
from jiuwen_shadow_first_create import normalize_classpath,dependency_snapshot,argfile,run_process,strict_json
from jiuwen_sdk_terminal_store_fault import validate_snapshot,validate_stream_diagnostic


def loaded(args,ready):
    from urllib.parse import urlparse,unquote
    import zipfile
    result=[]
    for cls,entry in ready['loadedClasses'].items():
        origin=unquote(urlparse(entry['source']).path)
        if os.name=='nt' and origin.startswith('/') and origin[2:3]==':':origin=origin[1:]
        path=Path(origin).resolve();resource=cls.replace('.','/')+'.class'
        if path.suffix=='.jar':
            require(path.is_relative_to(args.repository.resolve()),'SDK_STORE_FOREIGN_JAR')
            with zipfile.ZipFile(path) as z:digest=hashlib.sha256(z.read(resource)).hexdigest()
        else:
            require(path in [(args.evidence/'fixture-classes').resolve(),(args.module/'target/classes').resolve()],'SDK_STORE_FOREIGN_CLASSES')
            digest=hashlib.sha256((path/resource).read_bytes()).hexdigest()
            if path==(args.module/'target/classes').resolve():require(args.qualification['mainClassSha256'].get(resource)==digest,'SDK_STORE_UNQUALIFIED_MAIN_CLASS')
        require(digest==entry['sha256'],'SDK_STORE_LOADED_HASH')
        result.append(dict(className=cls,origin=str(path),classSha256=digest))
    return result


class FaultNode(DurableNode):
    def __init__(self,folder,role,port,lp,rp,relay_port,redis_port,java_args,module,java,mode,sid):
        self.root,self.role,self.stage,self.port=folder,role,1,port;self.ready=folder/f'{role}-1-ready.json'
        workspace=folder/role;workspace.mkdir();config=folder/f'{role}-1-config.json'
        settings=dict(durablePush=True,strictDelivery=True,streamArchiveVersion='BUSINESS_ARTIFACTS_V2',role=role,port=port,leafPort=lp,rootPort=rp,relayPort=relay_port,redisPort=redis_port,enableEpoch='owned-bank-133',restored=False,moneyEnabled=role=='leaf',workspace=str(workspace),checkpoint=str(workspace/'core.db'),outbox=str(workspace/'outbox.db'),ready=str(self.ready),identities=str(folder/'identities.json'),counter=str(folder/'body.jsonl'))
        if role=='root':settings.update(sdkWriteFault=mode,sdkWriteFaultSid=sid)
        save(config,settings);self.log=(folder/f'{role}-1.log').open('xb');self.started=time.monotonic()
        self.process=subprocess.Popen([str(java),'@'+str(java_args),'bankjoint.testsupport.BankJointRecoveryProcess',str(config)],cwd=module,stdout=self.log,stderr=subprocess.STDOUT)


def current_journal(port,task):
    matches=[]
    for raw in redis(port,'KEYS','a2a:terminal-delivery:v1:*'):
        key=raw.decode()
        if not key.endswith('}'):continue
        raw_binding=redis(port,'HGET',key,'root')
        if not raw_binding:continue
        binding=strict_json(raw_binding)
        if binding[1:3]==['intent-bank-router',task]:matches.append(key)
    require(len(matches)==1,'SDK_STORE_JOURNAL_COUNT');key=matches[0];head=redis(port,'HGET',key,'head').decode()
    return dict(key=key,head=head,entry=strict_json(redis(port,'HGET',key,'entry:'+head)))


def wire_call(port,sid,task,stream,folder):
    rid=uuid.uuid4().hex;payload=dict(jsonrpc='2.0',id=rid,method='SendStreamingMessage' if stream else 'SendMessage',params=dict(message=dict(role='ROLE_USER',contextId=sid,taskId=task,messageId=uuid.uuid4().hex,parts=[dict(kind='text',text='确认')]),configuration=dict(returnImmediately=False)))
    save(folder/'fault-request.json',payload)
    conn=http.client.HTTPConnection('127.0.0.1',port,timeout=8);chunks=[];result={'requestId':rid,'diagnostic':None}
    try:
        conn.request('POST','/a2a/',json.dumps(payload,ensure_ascii=False).encode(),{'Content-Type':'application/json'});reply=conn.getresponse();result['status']=reply.status
        while True:
            part=reply.read1(65536)
            if not part:break
            chunks.append(part)
    except (TimeoutError,ConnectionError,OSError,http.client.HTTPException) as error:result['diagnostic']=type(error).__name__
    finally:conn.close()
    (folder/'fault-wire.txt').write_bytes(b''.join(chunks));save(folder/'fault-wire-diagnostic.json',result);return result


def run_case(args,name,java_args):
    mode,leg=name.rsplit('-',1);folder=args.evidence/name;folder.mkdir();nodes=[];server=relay=None;primary=None
    d=dict(case=name,complete=False,cleanupErrors=[],startedAtUtc=__import__('datetime').datetime.now(__import__('datetime').timezone.utc).isoformat())
    started=time.monotonic()
    try:
        server=OwnedRedis(folder,args.redis);rp,lp=free_port(),free_port();relay=Relay(rp,folder,server.port);sid='sdk-store-'+uuid.uuid4().hex[:12];d['sid']=sid
        def node(role,port):
            n=FaultNode(folder,role,port,lp,rp,relay.port,server.port,java_args,args.module,args.java,mode,sid);nodes.append(n);ready=n.await_ready();require_archive_ready('BUSINESS_ARTIFACTS_V2',ready);d[role+'Ready']=ready;d[role+'Loaded']=loaded(args,ready);return n
        leaf=node('leaf',lp);root=node('root',rp)
        raw,frames=send(rp,sid,'向张三转账100元',False);(folder/'initial-wire.txt').write_text(raw,encoding='utf-8');task=task_updates(frames)[-1]
        require(task_state(task)=='input-required','SDK_STORE_INITIAL_WAIT');rt=task['id'];d['rootTask']=rt;d['initialJournal']=journal(server.port,'intent-bank-router',rt,1)
        state=request(f'http://127.0.0.1:{rp}/owned/state?task={rt}');lt=state['shadow']['metadata']['_remote_batch']['members'][0]['remoteTaskId'];d['leafTask']=lt;d['leafBefore']=await_pending(lp,lt);save(folder/'identities.json',dict(rootTask=rt,leafTask=lt))
        keys=redis(server.port,'KEYS','bank:money-execution:v1:*');require(len(keys)==1,'SDK_STORE_MONEY_COUNT');key=keys[0].decode();permit=redis(server.port,'GET',key);require(strict_json(permit)['state']=='PREPARED','SDK_STORE_NOT_PREPARED');d.update(moneyKey=key,permitBefore=permit.decode(),waitingBytes=frozen_event_payloads(folder/'root/outbox.db',sid))
        await_events(folder/'root/outbox.db',sid,1)
        require(request(f'http://127.0.0.1:{rp}/owned/sdk-write-fault/arm',{'sid':sid,'task':rt})=={'armed':True},'SDK_STORE_NOT_ARMED')
        leaf.stop();nodes.remove(leaf)
        with concurrent.futures.ThreadPoolExecutor(max_workers=1) as pool:
            call=pool.submit(wire_call,rp,sid,rt,leg=='stream',folder)
            path=folder/'root/sdk-write-fault.jsonl'
            def observed():
                if not path.exists():return None
                rows=[strict_json(x) for x in path.read_text().splitlines()]
                wanted='RETURN' if mode=='healthy' else 'DROP_BEFORE' if mode=='before' else 'DROP_ACK'
                return rows if any(x['phase']==wanted for x in rows) else None
            writes=wait(observed,'SDK_STORE_FAULT_NOT_HIT',45)
            snapshot=dict(journal=current_journal(server.port,rt),task=raw_task(server.port,rt),writes=writes)
            validate_snapshot(mode,sid,rt,snapshot,d["rootReady"]["pid"]);d['atFault']=snapshot;save(folder/'at-fault.json',snapshot)
            d['wire']=call.result(timeout=20)
            if args.require_stream_diagnostic and leg=='stream' and mode!='healthy':
                raw=(folder/'fault-wire.txt').read_text(encoding='utf-8')
                frames=[strict_json(x[5:].strip()) for x in raw.splitlines() if x.startswith('data:') and x[5:].strip()!='[DONE]']
                d['clientDiagnostic']=validate_stream_diagnostic(frames,d['wire']['requestId'])

        release=request(f'http://127.0.0.1:{rp}/owned/sdk-write-fault/release',{'sid':sid});require(release=={'released':True},'SDK_STORE_RELEASE_FAILED')
        final=wait(lambda:current_journal(server.port,rt) if current_journal(server.port,rt)['entry']['state']=='ACKNOWLEDGED' else None,'SDK_STORE_RECOVERY_NOT_ACKNOWLEDGED',90)
        actual=raw_task(server.port,rt);require(task_state(actual)=='failed','SDK_STORE_RECOVERY_NOT_FAILED')
        require(actual['status']['message']['metadata'].get('openjiuwen.error')=={'schemaVersion':'1','code':'REMOTE_UNAVAILABLE','retryable':False},'SDK_STORE_ERROR_DESCRIPTOR')
        require(all(final['entry'][k]==snapshot['journal']['entry'][k] for k in ['source','generation','fingerprint','event','binding']),'SDK_STORE_RECOVERY_CHANGED_SEALED_INPUT')
        require(final['head']==snapshot['journal']['head'],'SDK_STORE_RECOVERY_NEW_INPUT')
        body=[strict_json(x) for x in (folder/'body.jsonl').read_text().splitlines()];d['body']=body;d['counts']=body_observation(body,[d['leafReady']['pid']],0)
        require(redis(server.port,'GET',key)==permit and redis(server.port,'TTL',key)==-1 and redis(server.port,'KEYS','bank:money-execution:v1:*')==keys,'SDK_STORE_PERMISSION_CHANGED')
        prefix=frozen_event_payloads(folder/'root/outbox.db',sid);require(all(prefix.get(k)==v for k,v in d['waitingBytes'].items()),'SDK_STORE_OLD_FACT_CHANGED')
        d.update(finalJournal=final,finalTask=actual,permitAfter=redis(server.port,'GET',key).decode(),finalEventBytes=prefix,complete=True)
    except BaseException as error:primary=error;d.update(failureType=type(error).__name__,failureCode=str(error))
    finally:
        for n in reversed(nodes):
            try:n.stop()
            except BaseException as error:d['cleanupErrors'].append(type(error).__name__)
        if relay:
            try:relay.close();d['relay']=relay.snapshot()
            except BaseException as error:d['cleanupErrors'].append(type(error).__name__)
        if server:
            try:server.close(folder)
            except BaseException as error:d['cleanupErrors'].append(type(error).__name__)
        if d['cleanupErrors']:d['complete']=False
        d['seconds']=round(time.monotonic()-started,3);d['endedAtUtc']=__import__('datetime').datetime.now(__import__('datetime').timezone.utc).isoformat();save(folder/'summary.json',d)
    if primary:raise primary
    require(d['complete'],'SDK_STORE_CLEANUP');return d


def main():
    p=argparse.ArgumentParser(description=__doc__)
    for name in ['module','fixture-source','repository','evidence','java','redis']:p.add_argument('--'+name,type=Path,required=True)
    p.add_argument('--classpath-xml',type=Path);p.add_argument('--case',choices=['all','before-query','before-stream','after-query','after-stream','healthy-query'],default='all');p.add_argument('--require-stream-diagnostic',action='store_true');args=p.parse_args();args.evidence.mkdir(parents=True)
    qualification=Path(__file__).resolve().parents[2]/'docs/tests/observability/evidence/jiuwen-p03-body-144-1105/source-class-closure.json';args.qualification=strict_json(qualification.read_bytes())
    suite_path=(args.classpath_xml or args.module/'target/surefire-reports/TEST-com.bankdemo.jiuwen.result.BankConfirmationRecoveryProcessTest.xml').resolve();require(suite_path.parent==(args.module/'target/surefire-reports').resolve(),'SDK_STORE_FOREIGN_CLASSPATH_XML');suite=ET.parse(suite_path).getroot();props={x.get('name'):x.get('value') for x in suite.find('properties')};cp=normalize_classpath(props.get('surefire.test.class.path') or props['java.class.path'],args.module)
    compiled=args.evidence/'fixture-classes';compiled.mkdir();file=args.evidence/'compile.args';argfile(file,['-parameters','-encoding','UTF-8','-cp',os.pathsep.join(map(str,cp)),'-d',str(compiled),str(args.fixture_source)])
    actual=run_process([str(args.java.with_name('javac.exe')),'@'+str(file)],args.evidence/'compile.log');save(args.evidence/'compile-exit.json',actual);require(actual['actual_exit']==0,'SDK_STORE_COMPILE')
    java_args=args.evidence/'java.args';argfile(java_args,['-Downed.callback-loopback=true','-cp',os.pathsep.join(map(str,[compiled,*cp]))]);inputs=[*cp,suite_path,qualification,args.fixture_source,file,java_args,compiled,*Path(__file__).parent.glob('*.py')];before=dependency_snapshot(inputs)
    report=dict(complete=False,cases={},classpathXml=dict(path=str(suite_path),sha256=hashlib.sha256(suite_path.read_bytes()).hexdigest()),scope='146 owned actual SDK write fault/recovery only; no native/funds signoff');code=1
    try:
        for name in (['before-query','before-stream','after-query','after-stream','healthy-query'] if args.case=='all' else [args.case]):report['cases'][name]=run_case(args,name,java_args)
        require(dependency_snapshot(inputs)==before,'SDK_STORE_INPUT_DRIFT');report.update(complete=True,sourceStable=True);code=0
    finally:report['actualExit']=code;report['inputSha256']=before;save(args.evidence/'summary.json',report)
    return code


if __name__=='__main__':raise SystemExit(main())
