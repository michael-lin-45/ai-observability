"""Actual owned PREPARE before-send and after-authority-reply-loss SDK windows."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import sys
import uuid
import xml.etree.ElementTree as ET
from jiuwen_money_write_http import run_case as run_healthy_case
from jiuwen_confirmation_joint_recovery import Node,free_port,request,task_state
from jiuwen_money_http import OwnedRedis,redis,send,task_updates,await_events,http_failure,assert_descriptor
from jiuwen_money_write_fault import MoneyConsumeFaultProxy,read_store_script,validate_prepare_transcript
from jiuwen_restricted_recovery import require,frozen_event_payloads,body_observation,terminal_task_probe
from jiuwen_shadow_first_create import normalize_classpath,dependency_snapshot,argfile,run_process


def run_prepare_case(args,name,java_args,script):
    mode,leg=name.rsplit('-',1);folder=args.evidence/name;folder.mkdir();stream=leg=='stream'
    node=None;server=None;proxy=None;primary=None;summary={'case':name,'complete':False,'cleanup_errors':[]}
    key=None;binding=None
    try:
        server=OwnedRedis(folder,args.redis);proxy=MoneyConsumeFaultProxy(server.port,mode,script,folder/'proxy.json')
        require(redis(proxy.port,'PING')=='PONG','PREPARE_PROXY_NOT_HEALTHY')
        require(redis(server.port,'KEYS','bank:money-execution:v1:*')==[],'PREPARE_AUTHORITY_NOT_EMPTY')
        port=free_port();node=Node(folder,'leaf',1,port,port,server.port,java_args,args.module,args.java,money_enabled=True,money_http=True,money_write_port=proxy.port)
        ready=node.await_ready();summary['ready']=ready
        require(ready.get('moneyWritePort')==proxy.port and ready.get('moneyStoreBeanCount')==1 and proxy.port!=server.port,'PREPARE_REAL_ROUTE')
        from urllib.parse import urlparse
        from urllib.request import url2pathname
        origins=ready.get('moneyWriteClasses');required={'com.bankdemo.jiuwen.result.'+x for x in ['BankMoneyExecutionStore','BankMoneyExecutionPolicy','ObservedConfirmationRail']}
        require(type(origins) is dict and set(origins)==required,'PREPARE_REAL_CLASSES')
        for cls,stamp in origins.items():
            directory=args.module/'target/classes';actual=directory/Path(cls.replace('.','/')+'.class')
            require(Path(url2pathname(urlparse(stamp['source']).path)).resolve()==directory.resolve() and stamp['sha256']==hashlib.sha256(actual.read_bytes()).hexdigest(),'PREPARE_CLASS_ORIGIN')
        sid='prepare-'+mode+'-'+leg+'-'+uuid.uuid4().hex[:10];summary['sid']=sid;proxy.arm_prepare(sid)
        raw,frames=send(port,sid,'向张三转账100元',stream);(folder/'initial-wire.txt').write_text(raw,encoding='utf-8')
        tasks=task_updates(frames);require(bool(tasks),'PREPARE_NO_TASK');task=tasks[-1];task_id=task['id'];summary['task']=task_id
        require(task_state(task)=='failed','PREPARE_FALSE_WAIT_OR_SUCCESS')
        summary['httpDescriptor']=http_failure(frames,task_id,'BANK_MONEY_STORE_UNAVAILABLE')
        state=request(f'http://127.0.0.1:{port}/owned/state?task={task_id}');summary['state']=state
        summary['ownedDescriptor']=assert_descriptor(state['task'],summary['httpDescriptor'])
        key,binding=proxy.prepare_target();require(isinstance(key,str) and isinstance(binding,str),'PREPARE_FAULT_NOT_HIT')
        bound=json.loads(binding);require(bound[:4]==['mobile-bank-jiuwen-java','transfer-agent',sid,task_id],'PREPARE_TASK_BINDING')
        summary.update(observedKey=key,observedBinding=bound,scriptSha256=hashlib.sha256(script).hexdigest())
        keys=redis(server.port,'KEYS','bank:money-execution:v1:*');permit=redis(server.port,'GET',key)
        if mode=='before':require(keys==[] and permit is None,'PREPARE_BEFORE_CREATED_PERMISSION')
        else:
            require(keys==[key.encode()] and permit is not None and redis(server.port,'TTL',key)==-1,'PREPARE_AFTER_PERSISTENCE')
            value=json.loads(permit);require(value['state']=='PREPARED' and value['binding']==binding,'PREPARE_AFTER_NOT_ORIGINAL')
            targets=[e for e in proxy.snapshot()['events'] if e.get('action')=='PREPARE'];require(len(targets)==1 and hashlib.sha256(value['owner'].encode()).hexdigest()==targets[0]['ownerSha256'],'PREPARE_OWNER_CHANGED')
        summary['permitRaw']=None if permit is None else permit.decode()
        events=await_events(folder/'leaf/outbox.db',sid,1);require(events[0]['event_type']=='TURN_FAILED','PREPARE_NOT_SINGLE_FAILED_SETTLEMENT')
        require(not (events[0].get('safe_projection',{}).get('business_result') or {}).get('operations'),'PREPARE_FORGED_BUSINESS_RESULT')
        body=[json.loads(x) for x in (folder/'body.jsonl').read_text(encoding='utf-8').splitlines()]
        summary.update(events=events,body=body,counts=body_observation(body,[ready['pid']],0))
        frozen=frozen_event_payloads(folder/'leaf/outbox.db',sid);summary['settledEventBytes']=frozen
        proxy.recover();observations=[]
        for stream_probe in [False,True]:
            raw_probe,probe=terminal_task_probe(port,sid,task_id,stream_probe)
            (folder/('terminal-'+('stream' if stream_probe else 'query')+'.txt')).write_text(raw_probe,encoding='utf-8')
            require(request(f'http://127.0.0.1:{port}/owned/state?task={task_id}')==state,'PREPARE_TERMINAL_TASK_CHANGED')
            require(frozen_event_payloads(folder/'leaf/outbox.db',sid)==frozen and redis(server.port,'GET',key)==permit and redis(server.port,'KEYS','bank:money-execution:v1:*')==keys,'PREPARE_TERMINAL_PERSISTENCE_CHANGED')
            require([json.loads(x) for x in (folder/'body.jsonl').read_text(encoding='utf-8').splitlines()]==body,'PREPARE_TERMINAL_BODY_REENTERED')
            observations.append({'stream':stream_probe,'frames':probe})
        summary['terminalTaskProbes']=observations;summary['complete']=True
    except BaseException as error:
        primary=error;summary.update(failureType=type(error).__name__,failureCode=str(error))
    finally:
        if node is not None:
            try:node.stop()
            except BaseException as error:summary['cleanup_errors'].append(type(error).__name__)
        if proxy is not None:
            try:
                proxy.close();summary['proxy']=proxy.snapshot()
                if summary['complete']:validate_prepare_transcript(summary['proxy'],mode,script,key,binding.encode())
            except BaseException as error:summary['cleanup_errors'].append(type(error).__name__)
        if server is not None:
            try:server.close(folder)
            except BaseException as error:summary['cleanup_errors'].append(type(error).__name__)
        if summary['cleanup_errors']:summary['complete']=False
        summary['actualExits']={p.name:json.loads(p.read_text(encoding='utf-8')) for p in folder.glob('*.exit.json')}
        (folder/'summary.json').write_text(json.dumps(summary,ensure_ascii=False,indent=2),encoding='utf-8')
    if primary is not None:raise primary
    require(summary['complete'],'PREPARE_CLEANUP_FAILED')
    return summary


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    for name in ['module','evidence','java','redis']:parser.add_argument('--'+name,type=Path,required=True)
    parser.add_argument('--case',choices=['all','before-query','before-stream','after-query','after-stream','healthy-query'],default='all')
    args=parser.parse_args();args.module=args.module.resolve();args.evidence=args.evidence.resolve();args.evidence.mkdir(parents=True,exist_ok=False)
    suite=ET.parse(args.module/'target/surefire-reports/TEST-com.bankdemo.jiuwen.result.BankConfirmationRecoveryProcessTest.xml').getroot()
    props={p.get('name'):p.get('value') for p in suite.find('properties')}
    cp=normalize_classpath(props.get('surefire.test.class.path') or props.get('java.class.path') or '',args.module)
    inputs=[*cp,args.module/'src',args.module/'pom.xml',Path(__file__),*[p for p in Path(__file__).parent.glob('*.py')]]
    before=dependency_snapshot(inputs);script=read_store_script(args.module/'src/main/java/com/bankdemo/jiuwen/result/BankMoneyExecutionStore.java')
    compiled=args.evidence/'fixture-classes';compiled.mkdir();file=args.evidence/'compile.args'
    argfile(file,['-parameters','-encoding','UTF-8','-cp',os.pathsep.join(map(str,cp)),'-d',str(compiled),str(args.module/'src/test/java/bankjoint/testsupport/BankJointRecoveryProcess.java')])
    actual=run_process([str(args.java.with_name('javac.exe')),'@'+str(file)],args.evidence/'compile.log')
    (args.evidence/'compile-exit.json').write_text(json.dumps(actual,indent=2),encoding='utf-8');require(actual['actual_exit']==0,'MONEY_WRITE_FRESH_COMPILE')
    java_args=args.evidence/'java.args';argfile(java_args,['-cp',os.pathsep.join(map(str,[compiled,*cp]))])
    baseline=dependency_snapshot([*inputs,compiled,file,java_args]);report={'complete':False,'cases':{},'scope':'145 owned leaf PREPARE transport only; no Root/native/funds signoff'}
    code=1
    try:
        for case in (['before-query','before-stream','after-query','after-stream','healthy-query'] if args.case=='all' else [args.case]):
            report['cases'][case]=(run_healthy_case if case=='healthy-query' else run_prepare_case)(args,case,java_args,script)
        require(dependency_snapshot(inputs)==before and dependency_snapshot([*inputs,compiled,file,java_args])==baseline,'MONEY_WRITE_INPUT_DRIFT')
        report.update(complete=True,sourceStable=True);code=0
    finally:
        report.update(actualExit=code,inputSha256=baseline)
        (args.evidence/'summary.json').write_text(json.dumps(report,ensure_ascii=False,indent=2),encoding='utf-8')
    return code

if __name__=='__main__':raise SystemExit(main())
