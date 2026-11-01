"""Two actual money READ resets, real Core hold and durable FAILED receipt, then a fresh explicit input."""
import concurrent.futures
import http.client
from jiuwen_root_recovery_oracle import validate_case_on_disk
import argparse
import hashlib
import json
import os
from pathlib import Path
import time
import uuid
import xml.etree.ElementTree as ET

from jiuwen_confirmation_joint_recovery import Node,free_port,request,task_state,checkpoint_rows
from jiuwen_money_http import OwnedRedis,redis,send,task_updates,await_events,await_pending
from jiuwen_root_store_outage_http import sdk,task_raw,port_closed
from jiuwen_root_store_outage import classify
from jiuwen_money_read_fault import MoneyReadFaultProxy,validate_transcript
from jiuwen_leaf_network_gate import LeafNetworkGate
from jiuwen_restricted_recovery import (require,legacy_send,frozen_event_payloads,retained_event_payloads,
    body_observation,original_operation,runtime_overlay,verify_runtime_classes,terminal_task_probe)
from jiuwen_shadow_first_create import normalize_classpath,dependency_snapshot,argfile,run_process,strict_json

def old_callback(port,original,folder,label,expected):
    nid='late-'+uuid.uuid4().hex
    body={'jsonrpc':'2.0','id':str(uuid.uuid4()),'notificationId':nid,'result':{'task':original}}
    encoded=json.dumps(body,ensure_ascii=False,separators=(',',':')).encode()
    connection=http.client.HTTPConnection('127.0.0.1',port,timeout=15)
    try:
        connection.request('POST','/a2a/push-notifications/callback',encoded,{'Content-Type':'application/json'})
        response=connection.getresponse();status=response.status;raw=response.read().decode('utf-8');result=strict_json(raw)
    finally:connection.close()
    (folder/(label+'-callback-request.json')).write_bytes(encoded)
    (folder/(label+'-callback-response.txt')).write_text(raw,encoding='utf-8')
    require(status==expected and result.get('notificationId')==nid
            and result.get('status' if expected==200 else 'error')==('accepted' if expected==200 else 'callback binding not found'),'LATE_REAL_CALLBACK_STATUS_'+label)
    return dict(status=status,notificationId=nid,requestSha256=hashlib.sha256(encoded).hexdigest(),taskSha256=hashlib.sha256(json.dumps(original,sort_keys=True,separators=(',',':')).encode()).hexdigest(),result=result)


def durable_view(folder,port,task,key,sid):
    return dict(shadowRaw=task_raw(port,'shadow:intent-bank-router:'+task),permit=redis(port,'GET',key).decode(),
        events=frozen_event_payloads(folder/'root/outbox.db',sid),
        checkpoints={role:checkpoint_rows(folder/role/'core.db') for role in ['root','leaf']},
        body=[strict_json(x) for x in (folder/'body.jsonl').read_text(encoding='utf-8').splitlines()])


def run_case(args,name,java_args):
    folder=args.evidence/name;folder.mkdir();legacy=name.startswith('legacy');stream=name.endswith('stream')
    nodes=[];server=None;proxy=None;gate=None;primary=None;d={'case':name,'complete':False,'cleanupErrors':[]}
    try:
        server=OwnedRedis(folder,args.redis);proxy=MoneyReadFaultProxy(server.port,folder/'proxy.json',drop_limit=2)
        rp,lp=free_port(),free_port();gate=LeafNetworkGate(lp,folder/'leaf-gate.json');sid='late-waiting-'+name+'-'+uuid.uuid4().hex[:10];d['sid']=sid
        leaf=Node(folder,'leaf',1,lp,lp,server.port,java_args,args.module,args.java,money_enabled=True);nodes.append(leaf);d['leafReady']=leaf.await_ready()
        root=Node(folder,'root',1,rp,gate.port,server.port,java_args,args.module,args.java,origin_observation=True,recovery_inspection=True,root_money_read_port=proxy.port);nodes.append(root);d['rootReady']=root.await_ready()
        for ready in [d['rootReady'],d['leafReady']]:verify_runtime_classes(args.runtime_worktree,ready)
        require(d['rootReady']['rootMoneyReadPort']==proxy.port and proxy.port!=server.port
                and d['rootReady']['recoveryPolicyCount']==1 and d['leafReady']['moneyStoreBeanCount']==1,'REFUSAL_REAL_BOUNDARY')
        if legacy:
            status,raw,first=legacy_send(rp,sid,'向张三转账100元',False);task=sid
            require(status==200 and first.get('result',{}).get('_interrupt'),'REFUSAL_ORIGINAL_LEGACY_WAIT')
        else:
            raw,frames=send(rp,sid,'向张三转账100元',False);first=task_updates(frames)[-1];task=first['id'];require(task_state(first)=='input-required','REFUSAL_ORIGINAL_SDK_WAIT')
        (folder/'first-wire.txt').write_text(raw,encoding='utf-8');d['originalRootTask']=task
        before=request(f'http://127.0.0.1:{rp}/owned/state?task={task}');before.update(request(f'http://127.0.0.1:{rp}/owned/session?sid={sid}'));d['before']=before
        batch=before['shadow']['metadata']['_remote_batch'];origin=batch['recoveryOrigin'];lt=batch['members'][0]['remoteTaskId'];d.update(origin=origin,originalLeafTask=lt)
        d['leafBefore']=await_pending(lp,lt);d['leafTaskBeforeRaw']=task_raw(server.port,lt)
        require(before['corePending'] and d['leafBefore']['corePending'],'REFUSAL_NO_ORIGINAL_PENDING')
        (folder/'identities.json').write_text(json.dumps({'rootTask':task,'leafTask':lt}),encoding='utf-8')
        keys=redis(server.port,'KEYS','bank:money-execution:v1:*');require(len(keys)==1,'REFUSAL_ONE_PERMIT');key=keys[0].decode();permit=redis(server.port,'GET',key);d.update(key=key,permitBefore=permit.decode())
        binding=[origin['leaf'][x] for x in ['systemKey','agentId','conversationId','parentTaskId','toolCallId','operationId','attempt','toolName']]
        require(strict_json(permit)['state']=='PREPARED' and strict_json(strict_json(permit)['binding'])==binding
                and redis(server.port,'TTL',key)==-1,'REFUSAL_ORIGINAL_PERMIT')
        initial=await_events(folder/'root/outbox.db',sid,1);require(initial[0]['event_type']=='TURN_WAITING_USER','REFUSAL_WAIT_FACT')
        baseline=frozen_event_payloads(folder/'root/outbox.db',sid);d['waitingBytes']=baseline
        d['coreBefore']={role:checkpoint_rows(folder/role/'core.db') for role in ['root','leaf']}
        body_before=[strict_json(x) for x in (folder/'body.jsonl').read_text(encoding='utf-8').splitlines()];body_observation(body_before,[d['leafReady']['pid']],0)
        original_callback=strict_json(d['leafTaskBeforeRaw'])['task']
        d['originalCallbackTask']=original_callback
        d['positiveCallback']=old_callback(rp,original_callback,folder,'waiting-positive',200)
        require(frozen_event_payloads(folder/'root/outbox.db',sid)==baseline and redis(server.port,'GET',key)==permit,'LATE_POSITIVE_CHANGED_FACT_OR_MONEY')
        proxy.arm(key)
        if legacy:status,raw,frames=legacy_send(rp,sid,'确认',stream);rid=None
        else:status,raw,frames,rid=sdk(rp,sid,stream,task)
        (folder/'failure-wire.txt').write_text(raw,encoding='utf-8');verdict=classify(status,frames,sid,legacy,stream,task,rid)
        require(verdict['kind']=='failed' and verdict['admitted'],'REFUSAL_NOT_APPLIED_FAILED')
        d['failure']={'status':status,'frames':frames,'requestId':rid,'verdict':verdict}
        failed=await_events(folder/'root/outbox.db',sid,2);require(failed[0]==initial[0] and failed[1]['event_type']=='TURN_FAILED','REFUSAL_FAILED_FACT')
        retained_event_payloads(baseline,frozen_event_payloads(folder/'root/outbox.db',sid),1);d.update(failedEvents=failed,failureBytes=frozen_event_payloads(folder/'root/outbox.db',sid))
        ops=(failed[-1].get('safe_projection',{}).get('business_result') or {}).get('operations')
        require(type(ops) is list and len(ops)==1 and ops[0]['tool_name']=='a2a_delegate'
                and ops[0]['outcome']=='FAILED' and ops[0]['result_code']=='REMOTE_RECOVERY_UNCERTAIN','REFUSAL_CURRENT_OPERATION_CODE')
        deadline=time.monotonic()+8
        while True:
            shadow=strict_json(redis(server.port,'GET','a2a:task:shadow:intent-bank-router:'+task))['task'];hold=shadow['metadata'].get('_restricted_recovery_hold')
            if hold and hold.get('phase')=='REARMED':break
            require(not hold or hold.get('phase')!='ADJUDICATION','REFUSAL_HELD_FOR_ADJUDICATION')
            require(time.monotonic()<deadline,'REFUSAL_REARM_RECEIPT_MISSING');time.sleep(.02)
        audit=shadow['metadata']['_restricted_recovery_audit'];receipt=shadow['metadata']['_root_input_settlement_receipt'];d.update(heldShadow=shadow,hold=hold,audit=audit,receipt=receipt)
        require(hold['preparedObserved'] is True and audit['hold']['phase']=='HELD' and audit['continuation']['state']=='COMPLETED'
                and audit['receipt']==receipt and receipt['event_id']==failed[1]['event_id'] and receipt['sequence']==2,'REFUSAL_DURABLE_AUDIT')
        held=request(f'http://127.0.0.1:{rp}/owned/session?sid={sid}');d['heldRoot']=held
        entry=held['corePendingData']['interruptedTools'][0];ctx=entry['request']['context']
        require(held['corePending'] and held['rootOriginalWait']==before['rootOriginalWait'] and entry['toolCall']==before['corePendingData']['interruptedTools'][0]['toolCall']
                and ctx['_interrupt_kind']=='remote_failure_hold' and ctx['executionId']==hold['executionId']==audit['hold']['executionId']==audit['continuation']['executionId'],'REFUSAL_ACTUAL_CORE_HOLD')
        d['coreHeld']={role:checkpoint_rows(folder/role/'core.db') for role in ['root','leaf']}
        require(d['coreHeld']['leaf']==d['coreBefore']['leaf'] and task_raw(server.port,lt)==d['leafTaskBeforeRaw'],'REFUSAL_CHANGED_LEAF_WAIT')
        require(redis(server.port,'GET',key)==permit and redis(server.port,'TTL',key)==-1 and redis(server.port,'KEYS','bank:money-execution:v1:*')==keys,'REFUSAL_CHANGED_MONEY')
        body_failed=[strict_json(x) for x in (folder/'body.jsonl').read_text(encoding='utf-8').splitlines()];require(body_failed==body_before,'REFUSAL_ENTERED_BANK_LEAF');d['bodyDuring']=body_failed
        p=proxy.snapshot();require(type(p.get('dropLimit')) is int and p['dropLimit']==2 and p['automaticRecovery'] is True and sum(e['dropped'] for e in p['events'])==2,'REFUSAL_SOURCE_NOT_HIT')
        d['sourceAfterFailure']=p
        rearmed_pre=task_raw(server.port,'shadow:intent-bank-router:'+task)
        d['rearmedCallbackBefore']=durable_view(folder,server.port,task,key,sid)
        d['rearmedCallback']=old_callback(rp,original_callback,folder,'rearmed-old',404)
        d['rearmedCallbackAfter']=durable_view(folder,server.port,task,key,sid)
        require(d['rearmedCallbackBefore']==d['rearmedCallbackAfter'],'LATE_REARMED_DURABLE_VIEW_MUTATION')
        require(task_raw(server.port,'shadow:intent-bank-router:'+task)==rearmed_pre and frozen_event_payloads(folder/'root/outbox.db',sid)==d['failureBytes']
                and redis(server.port,'GET',key)==permit and checkpoint_rows(folder/'root/core.db')==d['coreHeld']['root']
                and checkpoint_rows(folder/'leaf/core.db')==d['coreHeld']['leaf'],'LATE_REARMED_MUTATION')
        if not legacy:
            require(strict_json(task_raw(server.port,task))['task']['status']['state']=='TASK_STATE_FAILED','REFUSAL_SDK_NOT_FAILED')
            for probe_stream in [False,True]:
                wire,probe=terminal_task_probe(rp,sid,task,probe_stream);(folder/('old-task-'+('stream' if probe_stream else 'query')+'.txt')).write_text(wire,encoding='utf-8')
                require(frozen_event_payloads(folder/'root/outbox.db',sid)==d['failureBytes'] and redis(server.port,'GET',key)==permit,'REFUSAL_OLD_TASK_CHANGED_STATE')
        gate.arm()
        def explicit():
            if legacy:
                status,raw,frames=legacy_send(rp,sid,'确认',stream);return status,raw,frames,None
            return sdk(rp,sid,stream,None)
        with concurrent.futures.ThreadPoolExecutor() as pool:
            future=pool.submit(explicit)
            try:
                require(gate.arrived.wait(15),'LATE_NEW_RPC_NOT_AT_BARRIER')
                require(not future.done(),'LATE_RPC_ALREADY_FINISHED')
                raw_current=task_raw(server.port,'shadow:intent-bank-router:'+task)
                current=strict_json(raw_current)['task'];current_batch=current['metadata']['_remote_batch']
                require(current_batch['members'][0]['businessResultBinding']['delegationId']!=batch['members'][0]['businessResultBinding']['delegationId']
                        and '_restricted_recovery_hold' not in current['metadata'],'LATE_NOT_NEW_SIGNED_GENERATION')
                cp_current={role:checkpoint_rows(folder/role/'core.db') for role in ['root','leaf']}
                d.update(newGenerationBeforeCallback=current,coreAtNetworkBarrier=cp_current)
                d['newGenerationCallbackBefore']=durable_view(folder,server.port,task,key,sid)
                d['newGenerationCallback']=old_callback(rp,original_callback,folder,'new-generation-old',404)
                d['newGenerationCallbackAfter']=durable_view(folder,server.port,task,key,sid)
                require(d['newGenerationCallbackBefore']==d['newGenerationCallbackAfter'],'LATE_NEW_DURABLE_VIEW_MUTATION')
                require(task_raw(server.port,'shadow:intent-bank-router:'+task)==raw_current and redis(server.port,'GET',key)==permit
                        and frozen_event_payloads(folder/'root/outbox.db',sid)==d['failureBytes']
                        and cp_current=={role:checkpoint_rows(folder/role/'core.db') for role in ['root','leaf']}
                        and [strict_json(x) for x in (folder/'body.jsonl').read_text(encoding='utf-8').splitlines()]==body_before,'LATE_NEW_GENERATION_MUTATION')
                d['networkGateAtCallback']=gate.snapshot()
                gate.release();status,raw,frames,rid=future.result(timeout=90)
            except BaseException:
                gate.close();raise
        (folder/'retry-wire.txt').write_text(raw,encoding='utf-8');verdict=classify(status,frames,sid,legacy,stream,None,rid)
        require(verdict['kind']=='completed','REFUSAL_NEW_CONFIRM_NOT_COMPLETED');d['explicitRetry']={'status':status,'frames':frames,'requestId':rid,'verdict':verdict}
        if not legacy:
            require(verdict['task']!=task and strict_json(task_raw(server.port,verdict['task']))['task']['contextId']==sid
                    and strict_json(task_raw(server.port,task))['task']['status']['state']=='TASK_STATE_FAILED','REFUSAL_FAILED_TASK_REOPENED')
        events=await_events(folder/'root/outbox.db',sid,3);require(events[:2]==failed and events[-1]['event_type']=='TURN_COMPLETED','REFUSAL_RETRY_FACTS')
        retained_event_payloads(d['failureBytes'],frozen_event_payloads(folder/'root/outbox.db',sid),1);d.update(finalEvents=events,finalBytes=frozen_event_payloads(folder/'root/outbox.db',sid))
        original_operation(events[-1]['safe_projection'],origin['leaf'],'confirm')
        final=redis(server.port,'GET',key);require(strict_json(final)=={**strict_json(permit),'state':'CONSUMED'} and redis(server.port,'TTL',key)==-1,'REFUSAL_FINAL_PERMIT');d['finalPermit']=final.decode()
        body=[strict_json(x) for x in (folder/'body.jsonl').read_text(encoding='utf-8').splitlines()];d['bodyFinal']=body;d.update(body_observation(body,[d['leafReady']['pid']],1))
        d['finalRoot']=request(f'http://127.0.0.1:{rp}/owned/session?sid={sid}');d['finalLeaf']=request(f'http://127.0.0.1:{lp}/owned/state?task={lt}')
        require(not d['finalRoot']['corePending'] and not d['finalLeaf']['corePending'] and task_state(d['finalLeaf']['task'])=='completed','REFUSAL_NOT_SETTLED')
        deadline=time.monotonic()+8
        while redis(server.port,'GET','a2a:task:shadow:intent-bank-router:'+task) is not None:
            require(time.monotonic()<deadline,'REFUSAL_SHADOW_NOT_SETTLED');time.sleep(.02)
        d['completedCallbackBefore']=durable_view(folder,server.port,task,key,sid)
        d['completedCallback']=old_callback(rp,original_callback,folder,'completed-old',404)
        d['completedCallbackAfter']=durable_view(folder,server.port,task,key,sid)
        require(d['completedCallbackBefore']==d['completedCallbackAfter'],'LATE_FINAL_DURABLE_VIEW_MUTATION')
        require(frozen_event_payloads(folder/'root/outbox.db',sid)==d['finalBytes'] and redis(server.port,'GET',key)==final
                and [strict_json(x) for x in (folder/'body.jsonl').read_text(encoding='utf-8').splitlines()]==body,'LATE_COMPLETED_REOPENED')
        d['complete']=True
    except BaseException as error:primary=error;d.update(failureType=type(error).__name__,failureCode=str(error))
    finally:
        for node in reversed(nodes):
            try:node.stop()
            except BaseException as error:d['cleanupErrors'].append(type(error).__name__)
        if proxy is not None:
            try:
                proxy.close();d['proxy']=proxy.snapshot()
                if d['complete']:validate_transcript(d['proxy'])
            except BaseException as error:d['cleanupErrors'].append(type(error).__name__)
        if gate is not None:
            try:gate.close();d['networkGate']=gate.snapshot()
            except BaseException as error:d['cleanupErrors'].append(type(error).__name__)
        if server is not None:
            try:server.close(folder)
            except BaseException as error:d['cleanupErrors'].append(type(error).__name__)
        if d['cleanupErrors']:d['complete']=False
        (folder/'summary.json').write_text(json.dumps(d,ensure_ascii=False,indent=2),encoding='utf-8')
    if primary is not None:raise primary
    require(d['complete'],'REFUSAL_CLEANUP_FAILED');return d

def main():
    p=argparse.ArgumentParser(description=__doc__)
    for name in ['module','evidence','java','redis','runtime-worktree','runtime-build-summary']:p.add_argument('--'+name,type=Path,required=True)
    p.add_argument('--case',choices=['all','query','stream','legacy-query','legacy-stream'],default='all');args=p.parse_args();args.module=args.module.resolve();args.evidence=args.evidence.resolve();args.evidence.mkdir(parents=True,exist_ok=False)
    os.environ['OPENJIUWEN_SERVICE_A2A_PUSH_NOTIFICATIONS']='true'
    suite=ET.parse(args.module/'target/surefire-reports/TEST-com.bankdemo.jiuwen.result.BankConfirmationRecoveryProcessTest.xml').getroot();props={x.get('name'):x.get('value') for x in suite.find('properties')}
    cp=normalize_classpath(props.get('surefire.test.class.path') or props.get('java.class.path') or '',args.module);overlay=runtime_overlay(args.runtime_worktree,args.runtime_build_summary);cp=[*overlay,*[x for x in cp if x not in overlay]]
    inputs=[*cp,args.module/'src',args.module/'pom.xml',*[x for x in Path(__file__).parent.glob('*.py')]];before=dependency_snapshot(inputs)
    compiled=args.evidence/'fixture-classes';compiled.mkdir();file=args.evidence/'compile.args'
    argfile(file,['-parameters','-encoding','UTF-8','-cp',os.pathsep.join(map(str,cp)),'-d',str(compiled),str(args.module/'src/test/java/bankjoint/testsupport/BankJointRecoveryProcess.java')])
    actual=run_process([str(args.java.with_name('javac.exe')),'@'+str(file)],args.evidence/'compile.log');require(actual['actual_exit']==0,'REFUSAL_COMPILE')
    java_args=args.evidence/'java.args';argfile(java_args,['-cp',os.pathsep.join(map(str,[compiled,*cp]))]);baseline=dependency_snapshot([*inputs,compiled,file,java_args])
    report={'complete':False,'cases':{},'scope':'Real public old signed waiting callback across REARMED/new delegation/completed; not stock sender or completed callback; no native/C04'};code=1
    try:
        for name in ['query','stream','legacy-query','legacy-stream'] if args.case=='all' else [args.case]:
            report['cases'][name]=run_case(args,name,java_args)
            report.setdefault('postRunOracle',{})[name]=validate_case_on_disk(args.evidence/name,'m20')
        require(dependency_snapshot(inputs)==before and dependency_snapshot([*inputs,compiled,file,java_args])==baseline,'REFUSAL_INPUT_DRIFT');report.update(complete=True,sourceStable=True);code=0
    finally:
        report.update(actualExit=code,inputSha256=baseline);(args.evidence/'summary.json').write_text(json.dumps(report,ensure_ascii=False,indent=2),encoding='utf-8')
    return code

if __name__=='__main__':raise SystemExit(main())
