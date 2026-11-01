"""Two actual money READ resets, real Core hold and durable FAILED receipt, then a fresh explicit input."""
from jiuwen_root_recovery_oracle import validate_case_on_disk,paused_identity
from jiuwen_root_late_waiting_callback_http import old_callback,durable_view
import argparse
import concurrent.futures
import http.client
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
from jiuwen_restricted_recovery import (require,legacy_send,frozen_event_payloads,retained_event_payloads,
    body_observation,original_operation,runtime_overlay,verify_runtime_classes,terminal_task_probe)
from jiuwen_shadow_first_create import normalize_classpath,dependency_snapshot,argfile,run_process,strict_json

def run_case(args,name,java_args):
    folder=args.evidence/name;folder.mkdir();phase,entry=name.split('-',1);point='before-append' if phase=='before' else 'after-append';legacy=entry.startswith('legacy');stream=entry.endswith('stream')
    nodes=[];server=None;proxy=None;primary=None;d={'case':name,'complete':False,'cleanupErrors':[],'settlementPoint':point}
    try:
        server=OwnedRedis(folder,args.redis);proxy=MoneyReadFaultProxy(server.port,folder/'proxy.json',drop_limit=2)
        rp,lp=free_port(),free_port();sid='held-pause-'+name+'-'+uuid.uuid4().hex[:10];d['sid']=sid
        leaf=Node(folder,'leaf',1,lp,lp,server.port,java_args,args.module,args.java,money_enabled=True);nodes.append(leaf);d['leafReady']=leaf.await_ready()
        root=Node(folder,'root',1,rp,lp,server.port,java_args,args.module,args.java,origin_observation=True,recovery_inspection=True,root_money_read_port=proxy.port,root_settlement_pause=point);nodes.append(root);d['rootReady']=root.await_ready()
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
        original_callback=strict_json(d['leafTaskBeforeRaw'])['task'];d['originalCallbackTask']=original_callback
        d['positiveCallback']=old_callback(rp,original_callback,folder,'waiting-positive',200)
        vf=folder/'verify-input.json';vf.write_text(json.dumps({'binding':batch['members'][0]['businessResultBinding'],'task':original_callback}),encoding='utf-8')
        verified=run_process([str(args.java),'@'+str(java_args),'bankjoint.testsupport.BankCallbackVerificationProcess',str(vf)],folder/'verify.log')
        require(verified['actual_exit']==0,'PAUSE_SIGNATURE_NOT_VERIFIED');d['callbackSignatureVerification']=strict_json((folder/'verify.log').read_text().strip())
        require(all(d['callbackSignatureVerification'].get(x) is True for x in ['verified','tamperedMacRejected','foreignTaskRejected','foreignBindingRejected']),'PAUSE_SIGNATURE_NEGATIVES')
        proxy.arm(key)
        def current_confirm():
            if legacy:
                status,raw,frames=legacy_send(rp,sid,'确认',stream);return status,raw,frames,None
            return sdk(rp,sid,stream,task)
        def release(payload,expected):
            conn=http.client.HTTPConnection('127.0.0.1',rp,timeout=10)
            try:
                conn.request('POST','/owned/settlement-release',json.dumps(payload).encode(),{'Content-Type':'application/json'})
                response=conn.getresponse();result=strict_json(response.read());require(response.status==expected and result.get('released') is (expected==200),'PAUSE_OPERATOR_RELEASE_GUARD')
                return {'status':response.status,'body':result,'input':payload}
            finally:conn.close()
        with concurrent.futures.ThreadPoolExecutor() as pool:
            future=pool.submit(current_confirm)
            deadline=time.monotonic()+15
            while True:
                paused=request(f'http://127.0.0.1:{rp}/owned/settlement-pause')
                if paused['arrived']:break
                require(time.monotonic()<deadline,'PAUSE_NOT_ARRIVED');time.sleep(.02)
            require(paused['point']==point and paused['released'] is False and paused['aborted'] is False,'PAUSE_WRONG_PHASE')
            marker=strict_json((folder/'root/settlement-paused.json').read_bytes())
            require(marker==paused['proof'] and marker['pid']==d['rootReady']['pid'] and marker['sid']==sid and marker['point']==point and marker['originalRootTask']==task,'PAUSE_ACTUAL_MARKER_OWNER')
            d.update(pauseMarker=marker,pauseSnapshot=paused,responseAlreadyReadyAtPause=future.done())
            d['pauseBeforeCallback']=durable_view(folder,server.port,task,key,sid)
            during=strict_json(d['pauseBeforeCallback']['shadowRaw'])['task'];metadata=during['metadata'];held=metadata['_restricted_recovery_hold']
            require(held['phase']=='HELD' and held['executionId']==marker['executionId'] and '_root_input_settlement_receipt' not in metadata
                    and metadata['_core_resume_continuation']['state']=='EXECUTED_SETTLEMENT_PENDING','PAUSE_NOT_PRE_COMMITTED_HELD')
            count=1 if point=='before-append' else 2
            require(len(d['pauseBeforeCallback']['events'])==count and d['pauseBeforeCallback']['permit']==permit.decode()
                    and d['pauseBeforeCallback']['body']==body_before and task_raw(server.port,lt)==d['leafTaskBeforeRaw'],'PAUSE_DURABLE_WINDOW_NOT_REAL')
            if point=='after-append':require(marker['durableReceipt']['eventId']==marker['frozenEventId'] and marker['durableReceipt']['sequence']==2,'PAUSE_REAL_APPEND_RECEIPT')
            else:require('durableReceipt' not in marker,'PAUSE_PREAPPEND_FAKE_RECEIPT')
            d['pausedRoot']=request(f'http://127.0.0.1:{rp}/owned/session?sid={sid}')
            ctx=d['pausedRoot']['corePendingData']['interruptedTools'][0]
            require(ctx['request']['context']['_interrupt_kind']=='remote_failure_hold' and ctx['request']['context']['executionId']==held['executionId']
                    and ctx['toolCall']==before['corePendingData']['interruptedTools'][0]['toolCall'],'PAUSE_NO_ACTUAL_CORE_HOLD')
            paused_identity(d)
            d['wrongRelease']=release({'point':point,'sid':sid,'executionId':'foreign-owner'},409)
            d['heldCallback']=old_callback(rp,original_callback,folder,'held-old',404)
            d['pauseAfterCallback']=durable_view(folder,server.port,task,key,sid)
            require(d['pauseBeforeCallback']==d['pauseAfterCallback'] and request(f'http://127.0.0.1:{rp}/owned/settlement-pause')==paused,'PAUSE_OLD_CALLBACK_MUTATION')
            d['release']=release({'point':point,'sid':sid,'executionId':held['executionId']},200)
            status,raw,frames,rid=future.result(timeout=90)
            d['repeatRelease']=release({'point':point,'sid':sid,'executionId':held['executionId']},409)
            d['releasedPause']=request(f'http://127.0.0.1:{rp}/owned/settlement-pause')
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
                and audit['receipt']==receipt and receipt['event_id']==failed[1]['event_id']==d['pauseMarker']['frozenEventId'] and receipt['snapshot_digest']==d['pauseMarker']['snapshotDigest'] and receipt['sequence']==2,'REFUSAL_DURABLE_AUDIT')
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
        if not legacy:
            require(strict_json(task_raw(server.port,task))['task']['status']['state']=='TASK_STATE_FAILED','REFUSAL_SDK_NOT_FAILED')
            for probe_stream in [False,True]:
                wire,probe=terminal_task_probe(rp,sid,task,probe_stream);(folder/('old-task-'+('stream' if probe_stream else 'query')+'.txt')).write_text(wire,encoding='utf-8')
                require(frozen_event_payloads(folder/'root/outbox.db',sid)==d['failureBytes'] and redis(server.port,'GET',key)==permit,'REFUSAL_OLD_TASK_CHANGED_STATE')
        if legacy:status,raw,frames=legacy_send(rp,sid,'确认',stream);rid=None
        else:status,raw,frames,rid=sdk(rp,sid,stream,None)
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
    p.add_argument('--case',choices=['all',*[p+'-'+entry for p in ['before','after'] for entry in ['query','stream','legacy-query','legacy-stream']]],default='all');args=p.parse_args();args.module=args.module.resolve();args.evidence=args.evidence.resolve();args.evidence.mkdir(parents=True,exist_ok=False)
    os.environ['OPENJIUWEN_SERVICE_A2A_PUSH_NOTIFICATIONS']='true'
    suite=ET.parse(args.module/'target/surefire-reports/TEST-com.bankdemo.jiuwen.result.BankConfirmationRecoveryProcessTest.xml').getroot();props={x.get('name'):x.get('value') for x in suite.find('properties')}
    cp=normalize_classpath(props.get('surefire.test.class.path') or props.get('java.class.path') or '',args.module);overlay=runtime_overlay(args.runtime_worktree,args.runtime_build_summary);cp=[*overlay,*[x for x in cp if x not in overlay]]
    signature_source=Path(__file__).parent/'fixtures/BankCallbackVerificationProcess.java'
    pause_source=args.module/'src/test/java/bankjoint/testsupport/RootSettlementPause.java'
    inputs=[signature_source,*cp,args.module/'src',args.module/'pom.xml',*[x for x in Path(__file__).parent.glob('*.py')]];before=dependency_snapshot(inputs)
    compiled=args.evidence/'fixture-classes';compiled.mkdir();file=args.evidence/'compile.args'
    argfile(file,['-parameters','-encoding','UTF-8','-cp',os.pathsep.join(map(str,cp)),'-d',str(compiled),str(args.module/'src/test/java/bankjoint/testsupport/BankJointRecoveryProcess.java'),str(pause_source),str(signature_source.resolve())])
    actual=run_process([str(args.java.with_name('javac.exe')),'@'+str(file)],args.evidence/'compile.log');require(actual['actual_exit']==0,'REFUSAL_COMPILE')
    java_args=args.evidence/'java.args';argfile(java_args,['-cp',os.pathsep.join(map(str,[compiled,*cp]))]);baseline=dependency_snapshot([*inputs,compiled,file,java_args])
    report={'complete':False,'cases':{},'scope':'Actual old signed waiting callback while HELD before/after durable append; no native/C04'};code=1
    try:
        for name in [p+'-'+entry for p in ['before','after'] for entry in ['query','stream','legacy-query','legacy-stream']] if args.case=='all' else [args.case]:
            report['cases'][name]=run_case(args,name,java_args)
            report.setdefault('postRunOracle',{})[name]=validate_case_on_disk(args.evidence/name,'m23')
        require(dependency_snapshot(inputs)==before and dependency_snapshot([*inputs,compiled,file,java_args])==baseline,'REFUSAL_INPUT_DRIFT');report.update(complete=True,sourceStable=True);code=0
    finally:
        report.update(actualExit=code,inputSha256=baseline);(args.evidence/'summary.json').write_text(json.dumps(report,ensure_ascii=False,indent=2),encoding='utf-8')
    return code

if __name__=='__main__':raise SystemExit(main())
