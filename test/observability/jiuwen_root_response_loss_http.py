"""Two actual money READ resets, real Core hold and durable FAILED receipt, then a fresh explicit input."""
import concurrent.futures
import http.client
from jiuwen_root_recovery_oracle import validate_case_on_disk,paused_identity,same_json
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


def held_completed_probe(args,folder,d,rp,server,task,key,sid,java_args,point):
    """Test-only existing boundary SPI pause; never changes the old default response-loss leg."""
    deadline=time.monotonic()+20
    while True:
        paused=request(f'http://127.0.0.1:{rp}/owned/settlement-pause')
        if paused['arrived']:break
        require(time.monotonic()<deadline,'COMPLETED_HELD_PAUSE_NOT_ARRIVED');time.sleep(.02)
    marker=strict_json((folder/'root/settlement-paused.json').read_bytes())
    d.update(settlementPoint=point,pauseMarker=marker,pauseSnapshot=paused,
        pauseBeforeCallback=durable_view(folder,server.port,task,key,sid),
        pausedRoot=request(f'http://127.0.0.1:{rp}/owned/session?sid={sid}'))
    paused_identity(d)
    require(strict_json(d['pauseBeforeCallback']['permit'])=={**strict_json(d['permitBefore']),'state':'CONSUMED'},'COMPLETED_HELD_NOT_CONSUMED')
    body_observation(d['pauseBeforeCallback']['body'],[d['leafReady']['pid']],1)
    completed_raw=task_raw(server.port,d['originalLeafTask']);completed=strict_json(completed_raw)['task']
    require(task_state(completed)=='completed','COMPLETED_HELD_NOT_REAL_TASK')
    d.update(heldCompletedSourceTask=completed,heldCompletedTaskRaw=completed_raw)
    binding=strict_json(d['beforeRemoteExecute']['shadowRaw'])['task']['metadata']['_remote_batch']['members'][0]['businessResultBinding']
    vf=folder/'held-verify-input.json';vf.write_text(json.dumps({'binding':binding,'task':completed}),encoding='utf-8')
    actual=run_process([str(args.java),'@'+str(java_args),'bankjoint.testsupport.BankCallbackVerificationProcess',str(vf)],folder/'held-verify.log')
    require(actual['actual_exit']==0,'COMPLETED_HELD_SIGNATURE_EXIT')
    verified=strict_json((folder/'held-verify.log').read_text().strip());d['heldCallbackSignatureVerification']=verified
    require(all(verified.get(x) is True for x in ['verified','tamperedMacRejected','foreignTaskRejected','foreignBindingRejected']),'COMPLETED_HELD_SIGNATURE')
    def release(payload,expected):
        connection=http.client.HTTPConnection('127.0.0.1',rp,timeout=10)
        try:
            connection.request('POST','/owned/settlement-release',json.dumps(payload).encode(),{'Content-Type':'application/json'})
            response=connection.getresponse();result=strict_json(response.read())
            require(response.status==expected and result.get('released') is (expected==200),'COMPLETED_HELD_RELEASE')
            return {'status':response.status,'input':payload,'body':result}
        finally:connection.close()
    d['wrongRelease']=release({'point':point,'sid':sid,'executionId':'foreign-owner'},409)
    d['heldCompletedCallback']=old_callback(rp,completed,folder,'held-completed',404)
    d['pauseAfterCallback']=durable_view(folder,server.port,task,key,sid)
    require(same_json(d['pauseBeforeCallback'],d['pauseAfterCallback'])
        and same_json(request(f'http://127.0.0.1:{rp}/owned/settlement-pause'),paused)
        and task_raw(server.port,d['originalLeafTask'])==completed_raw,'COMPLETED_HELD_CALLBACK_MUTATION')
    d['release']=release({'point':point,'sid':sid,'executionId':marker['executionId']},200)
    d['repeatRelease']=release({'point':point,'sid':sid,'executionId':marker['executionId']},409)
    d['releasedPause']=request(f'http://127.0.0.1:{rp}/owned/settlement-pause')


def run_case(args,name,java_args,settlement_point=None):
    folder=args.evidence/name;folder.mkdir();entry=name.split('-',1)[1] if settlement_point else name;legacy=entry.startswith('legacy');stream=entry.endswith('stream')
    nodes=[];server=None;gate=None;primary=None;d={'case':name,'complete':False,'cleanupErrors':[]}
    try:
        server=OwnedRedis(folder,args.redis);rp,lp=free_port(),free_port();gate=LeafNetworkGate(lp,folder/'leaf-gate.json');sid='response-lost-'+name+'-'+uuid.uuid4().hex[:10];d['sid']=sid
        leaf=Node(folder,'leaf',1,lp,lp,server.port,java_args,args.module,args.java,money_enabled=True);nodes.append(leaf);d['leafReady']=leaf.await_ready()
        root=Node(folder,'root',1,rp,gate.port,server.port,java_args,args.module,args.java,origin_observation=True,recovery_inspection=True,root_settlement_pause=settlement_point);nodes.append(root);d['rootReady']=root.await_ready()
        for ready in [d['rootReady'],d['leafReady']]:verify_runtime_classes(args.runtime_worktree,ready)
        if legacy:
            status,raw,first=legacy_send(rp,sid,'向张三转账100元',False);task=sid;require(status==200 and first.get('result',{}).get('_interrupt'),'LOST_INITIAL_LEGACY_WAIT')
        else:
            raw,frames=send(rp,sid,'向张三转账100元',False);first=task_updates(frames)[-1];task=first['id'];require(task_state(first)=='input-required','LOST_INITIAL_SDK_WAIT')
        (folder/'first-wire.txt').write_text(raw,encoding='utf-8');d['originalRootTask']=task
        before=request(f'http://127.0.0.1:{rp}/owned/state?task={task}');before.update(request(f'http://127.0.0.1:{rp}/owned/session?sid={sid}'));d['before']=before
        batch=before['shadow']['metadata']['_remote_batch'];origin=batch['recoveryOrigin'];lt=batch['members'][0]['remoteTaskId'];d.update(origin=origin,originalLeafTask=lt)
        d['leafBefore']=await_pending(lp,lt);d['leafTaskBeforeRaw']=task_raw(server.port,lt)
        (folder/'identities.json').write_text(json.dumps({'rootTask':task,'leafTask':lt}),encoding='utf-8')
        keys=redis(server.port,'KEYS','bank:money-execution:v1:*');require(len(keys)==1,'LOST_ONE_ORIGINAL_PERMIT');key=keys[0].decode();permit=redis(server.port,'GET',key);d.update(key=key,permitBefore=permit.decode())
        require(strict_json(permit)['state']=='PREPARED' and redis(server.port,'TTL',key)==-1,'LOST_ORIGINAL_PERMIT')
        initial=await_events(folder/'root/outbox.db',sid,1);d['waitingBytes']=frozen_event_payloads(folder/'root/outbox.db',sid)
        d['leafWaitingBytes']=frozen_event_payloads(folder/'leaf/outbox.db',sid)
        d['coreBefore']={role:checkpoint_rows(folder/role/'core.db') for role in ['root','leaf']}
        body_before=[strict_json(x) for x in (folder/'body.jsonl').read_text().splitlines()];body_observation(body_before,[d['leafReady']['pid']],0)
        original_waiting=strict_json(d['leafTaskBeforeRaw'])['task'];d['positiveCallback']=old_callback(rp,original_waiting,folder,'waiting-positive',200)
        gate.arm(drop_after_response=True)
        def explicit(old):
            if legacy:
                status,raw,frames=legacy_send(rp,sid,'确认',stream);return status,raw,frames,None
            return sdk(rp,sid,stream,old)
        with concurrent.futures.ThreadPoolExecutor() as pool:
            future=pool.submit(explicit,task)
            try:
                require(gate.arrived.wait(15) and not future.done(),'LOST_NO_ACTUAL_CONFIRM_POST')
                d['beforeRemoteExecute']=durable_view(folder,server.port,task,key,sid)
                d['networkGateBeforeExecution']=gate.snapshot();gate.release()
                if settlement_point:held_completed_probe(args,folder,d,rp,server,task,key,sid,java_args,settlement_point)
                status,raw,frames,rid=future.result(timeout=90)
            except BaseException:gate.close();raise
        (folder/'failure-wire.txt').write_text(raw,encoding='utf-8')
        # Probe records exact production protocol/typed result before any later matrix freezes it.
        d['failure']={'status':status,'frames':frames,'requestId':rid,'verdict':classify(status,frames,sid,legacy,stream,task,rid,('REMOTE_UNAVAILABLE',))}
        require(d['failure']['verdict']['kind']=='failed','LOST_FIRST_NOT_TYPED_FAILED')
        events=await_events(folder/'root/outbox.db',sid,2);d['failedEvents']=events;d['failureBytes']=frozen_event_payloads(folder/'root/outbox.db',sid)
        require(events[0]==initial[0] and events[1]['event_type']=='TURN_FAILED','LOST_ROOT_FALSE_COMPLETED')
        require(strict_json(redis(server.port,'GET',key))=={**strict_json(permit),'state':'CONSUMED'} and redis(server.port,'TTL',key)==-1,'LOST_NO_REAL_CONSUMPTION')
        body=[strict_json(x) for x in (folder/'body.jsonl').read_text().splitlines()];d['bodyAfterResponseLoss']=body;d.update(body_observation(body,[d['leafReady']['pid']],1))
        d['completedLeafTaskRaw']=task_raw(server.port,lt);completed=strict_json(d['completedLeafTaskRaw'])['task'];require(task_state(completed)=='completed','LOST_NO_ACTUAL_LEAF_COMPLETION')
        d['leafEvents']=await_events(folder/'leaf/outbox.db',sid,2);d['leafFinalBytes']=frozen_event_payloads(folder/'leaf/outbox.db',sid)
        require([x['event_type'] for x in d['leafEvents']]==['TURN_WAITING_USER','TURN_COMPLETED'],'LOST_LEAF_DURABLE_COMPLETION')
        retained_event_payloads(d['leafWaitingBytes'],d['leafFinalBytes'],1)
        original_operation(d['leafEvents'][-1]['safe_projection'],origin['leaf'],'confirm')
        d['completedSourceTask']=completed
        if settlement_point:require(same_json(completed,d['heldCompletedSourceTask']),'COMPLETED_HELD_SOURCE_CHANGED')
        prepared=strict_json(d['beforeRemoteExecute']['shadowRaw'])['task']['metadata']['_remote_batch']['members'][0]['businessResultBinding']
        vf=folder/'verify-input.json';vf.write_text(json.dumps({'binding':prepared,'task':completed}),encoding='utf-8')
        actual=run_process([str(args.java),'@'+str(java_args),'bankjoint.testsupport.BankCallbackVerificationProcess',str(vf)],folder/'verify.log')
        require(actual['actual_exit']==0,'LOST_ACTUAL_SIGNATURE_NOT_VERIFIED')
        d['callbackSignatureVerification']=strict_json((folder/'verify.log').read_text().strip())
        require(all(d['callbackSignatureVerification'].get(x) is True for x in ['verified','tamperedMacRejected','foreignTaskRejected','foreignBindingRejected']),'LOST_SIGNATURE_NEGATIVES')
        dropped=[e for e in gate.snapshot()['events'] if e['blocked']]
        require(len(dropped)==1 and dropped[0]['forwarded'] and dropped[0]['released'] and dropped[0]['status']==200
                and dropped[0]['responseDropped'] and not dropped[0]['clientReply'],'LOST_REAL_RESPONSE_DROP')
        backend=(folder/'leaf-gate-backend-response.bin').read_bytes();backend_frame=strict_json(backend)
        require(hashlib.sha256(backend).hexdigest()==dropped[0]['responseSha256'] and backend_frame['result']['task']['id']==lt
                and backend_frame['result']['task']['status']['state']=='TASK_STATE_COMPLETED'
                and backend_frame['result']['task']['status']['message']['metadata']['openjiuwen.business_result']==completed['status']['message']['metadata']['openjiuwen.business_result'],'LOST_NOT_SAME_ACTUAL_COMPLETED_REPLY')
        deadline=time.monotonic()+8
        while True:
            shadow=strict_json(redis(server.port,'GET','a2a:task:shadow:intent-bank-router:'+task))['task'];hold=shadow['metadata'].get('_restricted_recovery_hold')
            if hold and hold.get('phase')=='ADJUDICATION':break
            require(time.monotonic()<deadline,'LOST_NO_ADJUDICATION');time.sleep(.02)
        d.update(heldShadow=shadow,hold=hold,audit=shadow['metadata'].get('_restricted_recovery_audit'),receipt=shadow['metadata'].get('_root_input_settlement_receipt'))
        d['heldRoot']=request(f'http://127.0.0.1:{rp}/owned/session?sid={sid}');d['coreHeld']={role:checkpoint_rows(folder/role/'core.db') for role in ['root','leaf']}
        require(d['heldRoot']['corePending'] and d['heldRoot']['rootOriginalWait']==before['rootOriginalWait'],'LOST_ROOT_WAIT_LOST')
        d['completedCallbackBefore']=durable_view(folder,server.port,task,key,sid)
        d['completedCallback']=old_callback(rp,completed,folder,'late-completed',404)
        d['completedCallbackAfter']=durable_view(folder,server.port,task,key,sid)
        require(d['completedCallbackBefore']==d['completedCallbackAfter'],'LOST_LATE_COMPLETED_CHANGED_ADJUDICATION')
        if not legacy:
            for st in [False,True]:
                wire,_=terminal_task_probe(rp,sid,task,st);(folder/('old-task-'+('stream' if st else 'query')+'.txt')).write_text(wire,encoding='utf-8')
        d['beforeReconfirm']=durable_view(folder,server.port,task,key,sid)
        status,raw,frames,rid=explicit(None);(folder/'reconfirm-wire.txt').write_text(raw,encoding='utf-8');d['reconfirm']={'status':status,'frames':frames,'requestId':rid,'verdict':classify(status,frames,sid,legacy,stream,None,rid)}
        require(d['reconfirm']['verdict']['kind']=='failed','LOST_RECONFIRM_NOT_UNCERTAIN')
        if not legacy:
            require(d['reconfirm']['verdict']['task']!=task and strict_json(task_raw(server.port,task))['task']['status']['state']=='TASK_STATE_FAILED'
                    and strict_json(task_raw(server.port,d['reconfirm']['verdict']['task']))['task']['contextId']==sid,'LOST_REOPENED_FAILED_SDK')
        final=await_events(folder/'root/outbox.db',sid,3);d.update(finalEvents=final,finalBytes=frozen_event_payloads(folder/'root/outbox.db',sid),afterReconfirm=durable_view(folder,server.port,task,key,sid))
        require(final[:2]==events and final[2]['event_type']=='TURN_FAILED','LOST_RECONFIRM_FALSE_SUCCESS')
        for field in ['shadowRaw','permit','checkpoints','body']:require(d['beforeReconfirm'][field]==d['afterReconfirm'][field],'LOST_RECONFIRM_MUTATED_'+field)
        require(task_raw(server.port,lt)==d['completedLeafTaskRaw'] and redis(server.port,'KEYS','bank:money-execution:v1:*')==keys,'LOST_REBOUND_OR_CHANGED_LEAF')
        held_entry=d['heldRoot']['corePendingData']['interruptedTools'][0]
        require(held_entry['toolCall']==before['corePendingData']['interruptedTools'][0]['toolCall']
                and held_entry['request']['context']['_interrupt_kind']=='remote_failure_hold'
                and held_entry['request']['context']['executionId']==hold['executionId'] and hold['phase']=='ADJUDICATION' and hold['preparedObserved'] is False
                and d['receipt']['event_id']==events[1]['event_id'] and d['receipt']['sequence']==2 and d['audit'] is None,'LOST_HELD_ADJUDICATION_RECEIPT')
        gate_events=gate.snapshot()['events'];post_loss=gate_events[gate_events.index(dropped[0]):]
        require(all(e.get('rpcIdentity',{}).get('contextId')==sid and e['rpcIdentity'].get('taskId')==lt
                    and e['rpcIdentity']['metadataSha256']==dropped[0]['rpcIdentity']['metadataSha256'] for e in post_loss),'LOST_TRANSPORT_RETRY_CHANGED_BINDING')
        d['transportAttempts']=len(post_loss)
        require(d['transportAttempts']==4,'LOST_UNEXPECTED_TRANSPORT_RETRY_COUNT')
        claim=shadow['metadata']['_core_resume_claim'];continuation=shadow['metadata']['_core_resume_continuation']
        require(continuation['state']=='EXECUTED_SETTLEMENT_PENDING' and all(hold[field]==continuation[field] for field in ['batchId','continuationId','attempt','owner','executionId'])
                and claim['batchId']==hold['batchId'] and claim['continuationId']==hold['continuationId'] and claim['attempt']==hold['attempt']
                and claim['token']==hold['owner'],'LOST_ADJUDICATION_OWNER_NOT_RETAINED')
        d['complete']=True
    except BaseException as error:primary=error;d.update(failureType=type(error).__name__,failureCode=str(error))
    finally:
        for node in reversed(nodes):
            try:node.stop()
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
    require(d['complete'],'LOST_CLEANUP_FAILED');return d


def main():
    p=argparse.ArgumentParser(description=__doc__)
    for name in ['module','evidence','java','redis','runtime-worktree','runtime-build-summary']:p.add_argument('--'+name,type=Path,required=True)
    p.add_argument('--case',choices=['all','query','stream','legacy-query','legacy-stream'],default='all');args=p.parse_args();args.module=args.module.resolve();args.evidence=args.evidence.resolve();args.evidence.mkdir(parents=True,exist_ok=False)
    os.environ['OPENJIUWEN_SERVICE_A2A_PUSH_NOTIFICATIONS']='true'
    suite=ET.parse(args.module/'target/surefire-reports/TEST-com.bankdemo.jiuwen.result.BankConfirmationRecoveryProcessTest.xml').getroot();props={x.get('name'):x.get('value') for x in suite.find('properties')}
    cp=normalize_classpath(props.get('surefire.test.class.path') or props.get('java.class.path') or '',args.module);overlay=runtime_overlay(args.runtime_worktree,args.runtime_build_summary);cp=[*overlay,*[x for x in cp if x not in overlay]]
    signature_source=Path(__file__).parent/'fixtures/BankCallbackVerificationProcess.java'
    inputs=[signature_source,*cp,args.module/'src',args.module/'pom.xml',*[x for x in Path(__file__).parent.glob('*.py')]];before=dependency_snapshot(inputs)
    compiled=args.evidence/'fixture-classes';compiled.mkdir();file=args.evidence/'compile.args'
    argfile(file,['-parameters','-encoding','UTF-8','-cp',os.pathsep.join(map(str,cp)),'-d',str(compiled),str(args.module/'src/test/java/bankjoint/testsupport/BankJointRecoveryProcess.java'),str(signature_source.resolve())])
    actual=run_process([str(args.java.with_name('javac.exe')),'@'+str(file)],args.evidence/'compile.log');require(actual['actual_exit']==0,'REFUSAL_COMPILE')
    java_args=args.evidence/'java.args';argfile(java_args,['-cp',os.pathsep.join(map(str,[compiled,*cp]))]);baseline=dependency_snapshot([*inputs,compiled,file,java_args])
    report={'complete':False,'cases':{},'scope':'Real leaf completed response lost at Root; consumed adjudication, actual completed callback and explicit re-confirm refusal; no native/C04'};code=1
    try:
        for name in ['query','stream','legacy-query','legacy-stream'] if args.case=='all' else [args.case]:
            report['cases'][name]=run_case(args,name,java_args)
            report.setdefault('postRunOracle',{})[name]=validate_case_on_disk(args.evidence/name,'m21')
        require(dependency_snapshot(inputs)==before and dependency_snapshot([*inputs,compiled,file,java_args])==baseline,'REFUSAL_INPUT_DRIFT');report.update(complete=True,sourceStable=True);code=0
    finally:
        report.update(actualExit=code,inputSha256=baseline);(args.evidence/'summary.json').write_text(json.dumps(report,ensure_ascii=False,indent=2),encoding='utf-8')
    return code

if __name__=='__main__':raise SystemExit(main())
