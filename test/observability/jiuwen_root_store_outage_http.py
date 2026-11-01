"""Owned whole Redis stop/restart through original Root query/stream and explicit user recovery."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import socket
import subprocess
import time
import urllib.request
import urllib.error
import uuid
import xml.etree.ElementTree as ET

from jiuwen_confirmation_joint_recovery import Node,free_port,request,task_state,outbox,checkpoint_rows
from jiuwen_money_http import OwnedRedis,redis,send,task_updates,await_events,await_pending
from jiuwen_restricted_recovery import (require,legacy_send,frozen_event_payloads,retained_event_payloads,
    body_observation,original_operation,runtime_overlay,verify_runtime_classes,terminal_task_probe)
from jiuwen_root_store_outage import classify
from jiuwen_shadow_first_create import normalize_classpath,dependency_snapshot,argfile,run_process,strict_json

def sdk(port,sid,stream,task):
    rid=str(uuid.uuid4());message={'role':'ROLE_USER','parts':[{'kind':'text','text':'确认'}],'messageId':str(uuid.uuid4()),'contextId':sid}
    if task is not None:message['taskId']=task
    payload={'jsonrpc':'2.0','id':rid,'method':'SendStreamingMessage' if stream else 'SendMessage','params':{'message':message,'configuration':{'returnImmediately':False}}}
    req=urllib.request.Request(f'http://127.0.0.1:{port}/a2a/',data=json.dumps(payload).encode(),headers={'Content-Type':'application/json'})
    try:
        with urllib.request.urlopen(req,timeout=100) as response:status=response.status;raw=response.read().decode('utf-8')
    except urllib.error.HTTPError as failure:status=failure.code;raw=failure.read().decode('utf-8')
    frames=[strict_json(raw)] if raw.lstrip().startswith('{') else [strict_json(x[5:].strip()) for x in raw.splitlines() if x.startswith('data:') and x[5:].strip()!='[DONE]']
    return status,raw,frames,rid

def port_closed(port):
    with socket.socket() as s:s.settimeout(.3);require(s.connect_ex(('127.0.0.1',port))!=0,'OUTAGE_LISTENER_NOT_CLOSED')

def task_raw(port,task):
    value=redis(port,'GET','a2a:task:'+task)
    return None if value is None else value.decode('utf-8')

def restart_redis(args,folder,port):
    log=(folder/'redis-restored.log').open('xb')
    process=subprocess.Popen([str(args.redis),'--bind','127.0.0.1','--port',str(port),'--dir',str(folder/'redis'),'--save','','--appendonly','yes','--appendfsync','always'],stdout=log,stderr=subprocess.STDOUT)
    try:
        deadline=time.monotonic()+15
        while True:
            require(process.poll() is None,'OUTAGE_REDIS_RESTART_EXITED')
            try:
                info=redis(port,'INFO','server')
                if b'process_id:'+str(process.pid).encode() in info.splitlines():
                    require(redis(port,'CONFIG','GET','appendfsync')==[b'appendfsync',b'always'],'OUTAGE_AOF_POLICY');return process,log
            except OSError:pass
            require(time.monotonic()<deadline,'OUTAGE_REDIS_RESTART_TIMEOUT');time.sleep(.02)
    except BaseException:
        if process.poll() is None:process.terminate()
        process.wait(timeout=10);log.close();raise

def run_case(args,name,java_args):
    folder=args.evidence/name;folder.mkdir();legacy=name.startswith('legacy');stream=name.endswith('stream')
    nodes=[];server=None;restored=None;restored_log=None;primary=None
    d={'case':name,'complete':False,'cleanupErrors':[],'attempts':[]}
    try:
        server=OwnedRedis(folder,args.redis);root_port,leaf_port=free_port(),free_port();sid='whole-store-'+name+'-'+uuid.uuid4().hex[:10];d['sid']=sid
        leaf=Node(folder,'leaf',1,leaf_port,leaf_port,server.port,java_args,args.module,args.java,money_enabled=True);nodes.append(leaf);d['leafReady']=leaf.await_ready()
        root=Node(folder,'root',1,root_port,leaf_port,server.port,java_args,args.module,args.java,origin_observation=True,recovery_inspection=True);nodes.append(root);d['rootReady']=root.await_ready()
        if args.runtime_worktree:
            for ready in [d['rootReady'],d['leafReady']]:verify_runtime_classes(args.runtime_worktree,ready)
        require(d['rootReady']['originalWaitProfileCount']==d['rootReady']['recoveryPolicyCount']==1
                and d['rootReady']['moneyStoreBeanCount']==0 and d['leafReady']['moneyStoreBeanCount']==1,'OUTAGE_REAL_PROFILES')
        if legacy:
            status,raw,first=legacy_send(root_port,sid,'向张三转账100元',False);task=sid
            require(status==200 and first.get('result',{}).get('_interrupt'),'OUTAGE_FIRST_LEGACY_WAIT')
        else:
            raw,frames=send(root_port,sid,'向张三转账100元',False);first=task_updates(frames)[-1];task=first['id'];require(task_state(first)=='input-required','OUTAGE_FIRST_SDK_WAIT')
        (folder/'first-wire.txt').write_text(raw,encoding='utf-8');d['originalRootTask']=task
        before=request(f'http://127.0.0.1:{root_port}/owned/state?task={task}');before.update(request(f'http://127.0.0.1:{root_port}/owned/session?sid={sid}'));d['before']=before
        batch=before['shadow']['metadata']['_remote_batch'];origin=batch['recoveryOrigin'];d['origin']=origin;leaf_task=batch['members'][0]['remoteTaskId'];d['originalLeafTask']=leaf_task
        d['leafBefore']=await_pending(leaf_port,leaf_task)
        require(before['corePending'] and d['leafBefore']['corePending'] and origin['leaf']['parentTaskId']==leaf_task,'OUTAGE_REAL_PENDING')
        (folder/'identities.json').write_text(json.dumps({'rootTask':task,'leafTask':leaf_task}),encoding='utf-8')
        keys=redis(server.port,'KEYS','bank:money-execution:v1:*');require(len(keys)==1,'OUTAGE_ONE_PERMIT');key=keys[0].decode();permit=redis(server.port,'GET',key);d.update(key=key,permitBefore=permit.decode())
        require(strict_json(permit)['state']=='PREPARED' and redis(server.port,'TTL',key)==-1,'OUTAGE_ORIGINAL_PERMIT')
        binding=[origin['leaf'][x] for x in ['systemKey','agentId','conversationId','parentTaskId','toolCallId','operationId','attempt','toolName']]
        require(strict_json(strict_json(permit)['binding'])==binding,'OUTAGE_ORIGINAL_BINDING')
        waiting=await_events(folder/'root/outbox.db',sid,1);require(waiting[0]['event_type']=='TURN_WAITING_USER','OUTAGE_ORIGINAL_FACT')
        frozen=frozen_event_payloads(folder/'root/outbox.db',sid);d['waitingBytes']=frozen
        d['coreBefore']={role:checkpoint_rows(folder/role/'core.db') for role in ['root','leaf']}
        sdk_before={t:task_raw(server.port,t) for t in [task,leaf_task]};d['sdkBefore']=sdk_before
        server.close(folder);port_closed(server.port);require(server.process.poll() is not None,'OUTAGE_REDIS_NOT_EXITED')
        d['redisStopped']=json.loads((folder/'redis.exit.json').read_text(encoding='utf-8'))
        if legacy:status,raw,frames=legacy_send(root_port,sid,'确认',stream);rid=None
        else:status,raw,frames,rid=sdk(root_port,sid,stream,task)
        (folder/'outage-wire.txt').write_text(raw,encoding='utf-8');verdict=classify(status,frames,sid,legacy,stream,task,rid)
        require(verdict['kind']==('failed' if legacy else 'protocol-rejected'),'OUTAGE_NOT_REJECTED')
        d['outage']={'status':status,'frames':frames,'requestId':rid,'verdict':verdict}
        events=await_events(folder/'root/outbox.db',sid,2 if legacy else 1);require(events[0]==waiting[0] and (not legacy or events[-1]['event_type']=='TURN_FAILED'),'OUTAGE_WRONG_FACTS')
        retained_event_payloads(frozen,frozen_event_payloads(folder/'root/outbox.db',sid),int(legacy));d['outageEvents']=events;d['outageBytes']=frozen_event_payloads(folder/'root/outbox.db',sid)
        d['coreDuring']={role:checkpoint_rows(folder/role/'core.db') for role in ['root','leaf']};require(d['coreDuring']==d['coreBefore'],'OUTAGE_CHANGED_ORIGINAL_CORE')
        rows=[strict_json(x) for x in (folder/'body.jsonl').read_text(encoding='utf-8').splitlines()];body_observation(rows,[d['leafReady']['pid']],0)
        d['bodyDuring']=rows
        restored,restored_log=restart_redis(args,folder,server.port)
        require(redis(server.port,'GET',key)==permit and redis(server.port,'TTL',key)==-1 and keys==redis(server.port,'KEYS','bank:money-execution:v1:*'),'OUTAGE_RESTART_CHANGED_PERMIT')
        require({t:task_raw(server.port,t) for t in sdk_before}==sdk_before,'OUTAGE_RESTART_CHANGED_TASKS')
        d['restoredBeforeExplicit']={'permit':redis(server.port,'GET',key).decode(),'sdk':{t:task_raw(server.port,t) for t in sdk_before},'redisPid':restored.pid}
        next_task=None if legacy else task;old_failed=[];completed=False
        for attempt in range(1,5):
            prefix=frozen_event_payloads(folder/'root/outbox.db',sid);count=len(events)
            if legacy:status,raw,frames=legacy_send(root_port,sid,'确认',stream);rid=None
            else:status,raw,frames,rid=sdk(root_port,sid,stream,next_task)
            (folder/f'explicit-{attempt}-wire.txt').write_text(raw,encoding='utf-8')
            verdict=classify(status,frames,sid,legacy,stream,next_task,rid,('REMOTE_RECOVERY_UNCERTAIN','REMOTE_UNAVAILABLE'))
            if not legacy and verdict['admitted']:
                actual_task=strict_json(task_raw(server.port,verdict['task']))['task']
                require(actual_task.get('id')==verdict['task'] and actual_task.get('contextId')==sid,'OUTAGE_ACTUAL_TASK_OWNER')
            expected=count+int(verdict['admitted']);events=await_events(folder/'root/outbox.db',sid,expected)
            retained_event_payloads(prefix,frozen_event_payloads(folder/'root/outbox.db',sid),int(verdict['admitted']))
            item={'attempt':attempt,'requestId':rid,'status':status,'frames':frames,'verdict':verdict,'events':events,'eventBytes':frozen_event_payloads(folder/'root/outbox.db',sid)}
            d['attempts'].append(item)
            if verdict['kind']=='completed':
                require(events[-1]['event_type']=='TURN_COMPLETED','OUTAGE_FALSE_COMPLETE_FACT');completed=True;break
            if verdict['admitted']:
                require(events[-1]['event_type']=='TURN_FAILED','OUTAGE_FALSE_FAILURE_FACT')
                if not legacy:old_failed.append(verdict['task']);next_task=None
                deadline=time.monotonic()+8
                while True:
                    shadow=strict_json(redis(server.port,'GET','a2a:task:shadow:intent-bank-router:'+task))['task'];hold=shadow['metadata'].get('_restricted_recovery_hold')
                    if hold and hold.get('phase')=='REARMED':break
                    require(not hold or hold.get('phase')!='ADJUDICATION','OUTAGE_REQUIRES_ADJUDICATION')
                    require(time.monotonic()<deadline,'OUTAGE_FAILED_WITHOUT_REARM_WITNESS');time.sleep(.02)
                item['hold']=hold;item['audit']=shadow['metadata']['_restricted_recovery_audit'];item['receipt']=shadow['metadata']['_root_input_settlement_receipt']
                original=request(f'http://127.0.0.1:{root_port}/owned/session?sid={sid}')
                require(original['corePending'] and original['corePendingData']['interruptedTools'][0]['toolCall']==before['corePendingData']['interruptedTools'][0]['toolCall']
                        and original['rootOriginalWait']==before['rootOriginalWait'],'OUTAGE_FAILED_LOST_ORIGINAL_WAIT')
            require(redis(server.port,'GET',key)==permit and task_raw(server.port,leaf_task)==sdk_before[leaf_task],'OUTAGE_REJECT_CHANGED_LEAF_OR_PERMIT')
            rows=[strict_json(x) for x in (folder/'body.jsonl').read_text(encoding='utf-8').splitlines()];body_observation(rows,[d['leafReady']['pid']],0)
        require(completed,'OUTAGE_EXPLICIT_RECOVERY_DID_NOT_COMPLETE')
        d['finalEvents']=events;d['finalBytes']=frozen_event_payloads(folder/'root/outbox.db',sid);original_operation(events[-1]['safe_projection'],origin['leaf'],'confirm')
        final=redis(server.port,'GET',key);require(strict_json(final)=={**strict_json(permit),'state':'CONSUMED'} and redis(server.port,'TTL',key)==-1 and keys==redis(server.port,'KEYS','bank:money-execution:v1:*'),'OUTAGE_FINAL_PERMIT')
        d['finalPermit']=final.decode();body=[strict_json(x) for x in (folder/'body.jsonl').read_text(encoding='utf-8').splitlines()];d['bodyFinal']=body;d.update(body_observation(body,[d['leafReady']['pid']],1))
        d['finalRoot']=request(f'http://127.0.0.1:{root_port}/owned/session?sid={sid}');d['finalLeaf']=request(f'http://127.0.0.1:{leaf_port}/owned/state?task={leaf_task}')
        require(not d['finalRoot']['corePending'] and not d['finalLeaf']['corePending'] and task_state(d['finalLeaf']['task'])=='completed','OUTAGE_NOT_SETTLED')
        deadline=time.monotonic()+8
        while redis(server.port,'GET','a2a:task:shadow:intent-bank-router:'+task) is not None:
            require(time.monotonic()<deadline,'OUTAGE_FINAL_SHADOW_NOT_SETTLED');time.sleep(.02)
        for old in old_failed:require(strict_json(task_raw(server.port,old))['task']['status']['state']=='TASK_STATE_FAILED','OUTAGE_REOPENED_FAILED_TASK')
        d['oldFailedTasks']=old_failed
        if not legacy:
            for probe_stream in [False,True]:
                wire,probe=terminal_task_probe(root_port,sid,task,probe_stream);(folder/('old-task-'+('stream' if probe_stream else 'query')+'.txt')).write_text(wire,encoding='utf-8')
                require(frozen_event_payloads(folder/'root/outbox.db',sid)==d['finalBytes'] and redis(server.port,'GET',key)==final,'OUTAGE_OLD_TASK_REEXECUTED')
                require([strict_json(x) for x in (folder/'body.jsonl').read_text(encoding='utf-8').splitlines()]==body,'OUTAGE_OLD_TASK_REENTERED_BODY')
        d['complete']=True
    except BaseException as error:primary=error;d.update(failureType=type(error).__name__,failureCode=str(error))
    finally:
        for node in reversed(nodes):
            try:node.stop()
            except BaseException as error:d['cleanupErrors'].append(type(error).__name__)
        if restored is not None:
            try:
                if restored.poll() is None:restored.terminate()
                restored.wait(timeout=10);restored_log.close()
                (folder/'redis-restored.exit.json').write_text(json.dumps({'pid':restored.pid,'actualExit':restored.returncode}),encoding='utf-8')
            except BaseException as error:d['cleanupErrors'].append(type(error).__name__)
        elif server is not None and server.process.poll() is None:
            try:server.close(folder)
            except BaseException as error:d['cleanupErrors'].append(type(error).__name__)
        if d['cleanupErrors']:d['complete']=False
        (folder/'summary.json').write_text(json.dumps(d,ensure_ascii=False,indent=2),encoding='utf-8')
    if primary is not None:raise primary
    require(d['complete'],'OUTAGE_CLEANUP_FAILED');return d

def main():
    p=argparse.ArgumentParser(description=__doc__)
    for name in ['module','evidence','java','redis']:p.add_argument('--'+name,type=Path,required=True)
    p.add_argument('--runtime-worktree',type=Path);p.add_argument('--runtime-build-summary',type=Path)
    p.add_argument('--case',choices=['all','query','stream','legacy-query','legacy-stream'],default='all');args=p.parse_args()
    args.module=args.module.resolve();args.evidence=args.evidence.resolve();args.evidence.mkdir(parents=True,exist_ok=False)
    require(bool(args.runtime_worktree)==bool(args.runtime_build_summary),'OUTAGE_RUNTIME_PAIR')
    suite=ET.parse(args.module/'target/surefire-reports/TEST-com.bankdemo.jiuwen.result.BankConfirmationRecoveryProcessTest.xml').getroot();props={x.get('name'):x.get('value') for x in suite.find('properties')}
    cp=normalize_classpath(props.get('surefire.test.class.path') or props.get('java.class.path') or '',args.module)
    overlay=runtime_overlay(args.runtime_worktree,args.runtime_build_summary) if args.runtime_worktree else [];cp=[*overlay,*[x for x in cp if x not in overlay]]
    inputs=[*cp,args.module/'src',args.module/'pom.xml',*[p for p in Path(__file__).parent.glob('*.py')]]
    before=dependency_snapshot(inputs);compiled=args.evidence/'fixture-classes';compiled.mkdir();file=args.evidence/'compile.args'
    argfile(file,['-parameters','-encoding','UTF-8','-cp',os.pathsep.join(map(str,cp)),'-d',str(compiled),str(args.module/'src/test/java/bankjoint/testsupport/BankJointRecoveryProcess.java')])
    actual=run_process([str(args.java.with_name('javac.exe')),'@'+str(file)],args.evidence/'compile.log');require(actual['actual_exit']==0,'OUTAGE_COMPILE')
    java_args=args.evidence/'java.args';argfile(java_args,['-cp',os.pathsep.join(map(str,[compiled,*cp]))]);baseline=dependency_snapshot([*inputs,compiled,file,java_args])
    report={'complete':False,'cases':{},'scope':'Owned original Root input-before-whole-Redis-outage and explicit recovery only; not C04/native'};code=1
    try:
        for name in ['query','stream','legacy-query','legacy-stream'] if args.case=='all' else [args.case]:report['cases'][name]=run_case(args,name,java_args)
        require(dependency_snapshot(inputs)==before and dependency_snapshot([*inputs,compiled,file,java_args])==baseline,'OUTAGE_INPUT_DRIFT');report.update(complete=True,sourceStable=True);code=0
    finally:
        report.update(actualExit=code,inputSha256=baseline);(args.evidence/'summary.json').write_text(json.dumps(report,ensure_ascii=False,indent=2),encoding='utf-8')
    return code

if __name__=='__main__':raise SystemExit(main())
