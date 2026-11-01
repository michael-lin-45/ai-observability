"""Actual owned transfer SDK HTTP CONSUME write-fault windows, plus healthy countercase."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import sys
import uuid
import xml.etree.ElementTree as ET

from jiuwen_confirmation_joint_recovery import Node,free_port,request,task_state,business_operation
from jiuwen_money_http import OwnedRedis,redis,send,task_updates,await_pending,await_events,http_failure,assert_descriptor
from jiuwen_money_write_fault import MoneyConsumeFaultProxy,read_store_script,validate_write_transcript
from jiuwen_restricted_recovery import (require,frozen_event_payloads,retained_event_payloads,body_observation,terminal_task_probe)
from jiuwen_shadow_first_create import normalize_classpath,dependency_snapshot,argfile,run_process

def run_case(args,name,java_args,script):
    mode,leg=name.rsplit('-',1);stream=leg=='stream';folder=args.evidence/name;folder.mkdir()
    node=None;server=None;proxy=None;summary={'case':name,'complete':False,'cleanup_errors':[]};primary=None
    try:
        server=OwnedRedis(folder,args.redis);proxy=MoneyConsumeFaultProxy(server.port,mode,script,folder/'proxy.json');port=free_port()
        node=Node(folder,'leaf',1,port,port,server.port,java_args,args.module,args.java,money_enabled=True,money_http=True,money_write_port=proxy.port)
        ready=node.await_ready();summary['ready']=ready
        require(ready.get('moneyWritePort')==proxy.port and ready.get('moneyStoreBeanCount')==1 and proxy.port!=server.port,'MONEY_WRITE_ROUTE_NOT_BOUND')
        origins=ready.get('moneyWriteClasses');required={'com.bankdemo.jiuwen.result.'+x for x in ['BankMoneyExecutionStore','BankMoneyExecutionPolicy','ObservedConfirmationRail']}
        require(type(origins) is dict and set(origins)==required,'MONEY_WRITE_REAL_CLASSES')
        from urllib.parse import urlparse
        from urllib.request import url2pathname
        for name_,stamp in origins.items():
            directory=args.module/'target/classes';actual=directory/Path(name_.replace('.','/')+'.class')
            require(Path(url2pathname(urlparse(stamp['source']).path)).resolve()==directory.resolve()
                    and stamp['sha256']==hashlib.sha256(actual.read_bytes()).hexdigest(),'MONEY_WRITE_CLASS_ORIGIN')
        sid='money-write-'+mode+'-'+leg+'-'+uuid.uuid4().hex[:10];summary['sid']=sid
        raw,frames=send(port,sid,'向张三转账100元',stream);(folder/'waiting-wire.txt').write_text(raw,encoding='utf-8')
        candidates=task_updates(frames);require(bool(candidates),'MONEY_WRITE_FIRST_TASK');task=candidates[-1]
        require(task_state(task)=='input-required','MONEY_WRITE_NOT_WAITING');task_id=task['id'];summary['task']=task_id
        # The existing original-body observer reads this owned identity file.
        # A standalone leaf has no Root task; bind both lookups to this exact
        # original SDK task, as the original money HTTP fixture does.
        (folder/'identities.json').write_text(json.dumps({'rootTask':task_id,'leafTask':task_id}),encoding='utf-8')
        before=await_pending(port,task_id);summary['before']=before
        op=before['pendingCapture']['capture']['registry']['operations'][0];summary['originalOperation']=op
        keys=redis(server.port,'KEYS','bank:money-execution:v1:*');require(len(keys)==1,'MONEY_WRITE_ONE_PERMIT')
        key=keys[0].decode();permit_raw=redis(server.port,'GET',key);permit=json.loads(permit_raw)
        require(permit['state']=='PREPARED' and redis(server.port,'TTL',key)==-1,'MONEY_WRITE_REAL_PREPARED')
        binding=permit['binding'].encode();bound=json.loads(binding)
        require(bound==['mobile-bank-jiuwen-java','transfer-agent',sid,task_id,op['toolCallId'],op['operationId'],op['attempt'],'execute_transfer'],'MONEY_WRITE_EIGHT_FIELD_BINDING')
        summary.update(key=key,permitBeforeRaw=permit_raw.decode(),scriptSha256=hashlib.sha256(script).hexdigest())
        initial=await_events(folder/'leaf/outbox.db',sid,1);require(initial[0]['event_type']=='TURN_WAITING_USER','MONEY_WRITE_WAITING_FACT')
        frozen=frozen_event_payloads(folder/'leaf/outbox.db',sid);summary['waitingEventBytes']=frozen
        if mode!='healthy':proxy.arm(key,binding)
        raw,frames=send(port,sid,'确认',stream,task_id);(folder/'confirm-wire.txt').write_text(raw,encoding='utf-8')
        after=request(f'http://127.0.0.1:{port}/owned/state?task={task_id}');summary['after']=after
        require(task_state(after['task'])==('completed' if mode=='healthy' else 'failed'),'MONEY_WRITE_WRONG_TERMINAL')
        if mode!='healthy':
            summary['httpDescriptor']=http_failure(frames,task_id,'BANK_MONEY_STORE_UNAVAILABLE')
            summary['ownedDescriptor']=assert_descriptor(after['task'],summary['httpDescriptor'])
        events=await_events(folder/'leaf/outbox.db',sid,2)
        require(events[0]==initial[0] and events[1]['event_type']==('TURN_COMPLETED' if mode=='healthy' else 'TURN_FAILED'),'MONEY_WRITE_FACTS')
        retained_event_payloads(frozen,frozen_event_payloads(folder/'leaf/outbox.db',sid),1)
        body=[json.loads(x) for x in (folder/'body.jsonl').read_text(encoding='utf-8').splitlines()]
        counts=body_observation(body,[ready['pid']],1 if mode=='healthy' else 0);summary.update(events=events,body=body,counts=counts)
        final_raw=redis(server.port,'GET',key);final=json.loads(final_raw);expected='PREPARED' if mode=='before' else 'CONSUMED'
        require(final['state']==expected and redis(server.port,'TTL',key)==-1 and redis(server.port,'KEYS','bank:money-execution:v1:*')==keys,'MONEY_WRITE_FINAL_PERMIT')
        require(final=={**permit,'state':expected} and (mode!='before' or final_raw==permit_raw),'MONEY_WRITE_PERMISSION_REBOUND')
        summary['permitAfterRaw']=final_raw.decode()
        if mode=='healthy':
            result=business_operation(events[1]['safe_projection'],'confirm')
            require(result['operation_id']==op['operationId'] and result['tool_call_id']==op['toolCallId'] and result['attempt']==op['attempt'],'MONEY_WRITE_HEALTHY_ORIGINAL_OPERATION')
        else:
            require(not (events[1].get('safe_projection',{}).get('business_result') or {}).get('operations'),'MONEY_WRITE_FORGED_RESULT')
            proxy.recover()
        settled_bytes=frozen_event_payloads(folder/'leaf/outbox.db',sid);summary['settledEventBytes']=settled_bytes
        observations=[]
        for stream_probe in [False,True]:
            raw_probe,probe=terminal_task_probe(port,sid,task_id,stream_probe)
            (folder/('terminal-'+('stream' if stream_probe else 'query')+'.txt')).write_text(raw_probe,encoding='utf-8')
            require(request(f'http://127.0.0.1:{port}/owned/state?task={task_id}')==after,'MONEY_WRITE_TERMINAL_PROBE_CHANGED_TASK')
            require(frozen_event_payloads(folder/'leaf/outbox.db',sid)==settled_bytes and redis(server.port,'GET',key)==final_raw,'MONEY_WRITE_TERMINAL_PROBE_CHANGED_PERSISTENCE')
            require([json.loads(x) for x in (folder/'body.jsonl').read_text(encoding='utf-8').splitlines()]==body,'MONEY_WRITE_TERMINAL_PROBE_REENTERED_BODY')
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
                if summary['complete']:validate_write_transcript(summary['proxy'],mode,script,key,binding)
            except BaseException as error:summary['cleanup_errors'].append(type(error).__name__)
        if server is not None:
            try:server.close(folder)
            except BaseException as error:summary['cleanup_errors'].append(type(error).__name__)
        if summary['cleanup_errors']:summary['complete']=False
        summary['actualExits']={p.name:json.loads(p.read_text(encoding='utf-8')) for p in folder.glob('*.exit.json')}
        (folder/'summary.json').write_text(json.dumps(summary,ensure_ascii=False,indent=2),encoding='utf-8')
    if primary is not None:raise primary
    require(summary['complete'],'MONEY_WRITE_CLEANUP_FAILED')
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
    baseline=dependency_snapshot([*inputs,compiled,file,java_args]);report={'complete':False,'cases':{},'scope':'Owned transfer leaf HTTP money CONSUME network; no Root/native/funds exactly-once signoff'}
    code=1
    try:
        for case in (['before-query','before-stream','after-query','after-stream','healthy-query'] if args.case=='all' else [args.case]):
            report['cases'][case]=run_case(args,case,java_args,script)
        require(dependency_snapshot(inputs)==before and dependency_snapshot([*inputs,compiled,file,java_args])==baseline,'MONEY_WRITE_INPUT_DRIFT')
        report.update(complete=True,sourceStable=True);code=0
    finally:
        report.update(actualExit=code,inputSha256=baseline)
        (args.evidence/'summary.json').write_text(json.dumps(report,ensure_ascii=False,indent=2),encoding='utf-8')
    return code

if __name__=='__main__':raise SystemExit(main())
