"""SP-B3 real Root→leaf transport-failure contract. RED until production retention is wired.

Owned JVMs/Redis/SQLite and original bank rails only. Not immutable candidate/UI acceptance.
Exit 3 is a proved contract failure; infrastructure/drift/cleanup failures are exit 1.
"""
import argparse
import hashlib
import json
import os
from pathlib import Path
import subprocess
import sys
import time
import uuid
import xml.etree.ElementTree as ET
from jiuwen_confirmation_joint_recovery import Node, free_port, request, turn, outbox, task_state
from jiuwen_money_http import OwnedRedis, redis, send, http_failure, await_pending, await_events, task_updates, failure_descriptor
from jiuwen_shadow_first_create import dependency_snapshot, normalize_classpath, argfile, run_process

class ContractFailure(AssertionError): pass

def require(value,code):
    if not value: raise ContractFailure(code)

def terminal_task_refusal(frames):
    """Exact SDK terminal-task refusal. Missing/extra events cannot count as rejection."""
    require(type(frames) is list and len(frames)==1 and type(frames[0]) is dict,'SDK_REFUSAL_SHAPE')
    frame=frames[0];error=frame.get('error')
    require(type(error) is dict and 'result' not in frame,'SDK_REFUSAL_MISSING')
    require(type(error.get('code')) is int and error['code']==-32004,'SDK_REFUSAL_CODE')
    return True


def terminal_task_probe(port,sid,task,stream):
    import urllib.request
    body={'jsonrpc':'2.0','id':str(uuid.uuid4()),'method':'SendStreamingMessage' if stream else 'SendMessage',
          'params':{'message':{'role':'ROLE_USER','parts':[{'kind':'text','text':'确认'}],
                     'messageId':str(uuid.uuid4()),'contextId':sid,'taskId':task},
                    'configuration':{'returnImmediately':False}}}
    req=urllib.request.Request(f'http://127.0.0.1:{port}/a2a/',data=json.dumps(body).encode(),
                               headers={'Content-Type':'application/json'})
    with urllib.request.urlopen(req,timeout=20) as response:
        require(response.status==200,'SDK_REFUSAL_HTTP');raw=response.read().decode('utf-8')
    # The streaming controller can reject synchronously as JSON before an SSE emitter exists.
    frames=[json.loads(line[5:].strip()) for line in raw.splitlines()
            if line.startswith('data:') and line[5:].strip()!='[DONE]'] if raw.lstrip().startswith('data:') else [json.loads(raw)]
    terminal_task_refusal(frames)
    return raw,frames


def legacy_send(port,sid,text,stream):
    import urllib.request,urllib.error
    body={'conversation_id':sid,'messages':[{'role':'user','content':text}],'stream':stream}
    req=urllib.request.Request(f'http://127.0.0.1:{port}/query',data=json.dumps(body).encode(),
                               headers={'Content-Type':'application/json'})
    try:
        with urllib.request.urlopen(req,timeout=100) as response:
            status=response.status;raw=response.read().decode('utf-8')
    except urllib.error.HTTPError as failed:
        status=failed.code;raw=failed.read().decode('utf-8')
    frames=[json.loads(line[5:].strip()) for line in raw.splitlines()
            if line.startswith('data:') and line[5:].strip()!='[DONE]'] if stream else json.loads(raw)
    return status,raw,frames


def legacy_failure(status,frames,sid,stream,expected_code="REMOTE_UNAVAILABLE"):
    if not stream:
        require(status==500 and type(frames) is dict and frames.get('type')=='error'
                and frames.get('code')=='AGENT_EXECUTION_FAILED' and frames.get('conversation_id')==sid,
                'LEGACY_SYNC_FAILURE')
        return True
    require(status==200 and type(frames) is list and bool(frames)
            and all(type(frame) is dict for frame in frames),'LEGACY_STREAM_SHAPE')
    errors=[frame for frame in frames if frame.get('type')=='error']
    require(len(errors)==1 and not any(frame.get('type') in ('complete','COMPLETE') for frame in frames),
            'LEGACY_STREAM_TERMINAL')
    failure=errors[0].get('failure')
    require(type(failure) is dict and failure.get('code')==expected_code
            and failure.get('isRetryable') is False and set(failure)<={'code','numericCode','isRetryable'}
            and (failure.get('numericCode') is None or type(failure['numericCode']) is int),
            'LEGACY_STREAM_FAILURE_DESCRIPTOR')
    return True


def retained_wait_contract(value):
    """Validate a pre-declared same-Task expectation; absent evidence is never a pass."""
    require(isinstance(value,dict),'REPORT_INVALID')
    before=value.get('before');after=value.get('after');leaf=value.get('leaf_after')
    require(isinstance(before,dict) and before.get('corePending') is True
            and isinstance(before.get('corePendingData'),dict),'ORIGINAL_WAIT_MISSING')
    require(isinstance(after,dict) and 'corePending' in after,'ROOT_STATE_MISSING')
    require(after['corePending'] is True,'ROOT_WAIT_LOST')
    require(isinstance(after.get('corePendingData'),dict),'CORE_WAIT_SHAPE')
    old=before['corePendingData'].get('interruptedTools');new=after['corePendingData'].get('interruptedTools')
    require(isinstance(old,list) and isinstance(new,list) and len(old)==len(new)==1,'CORE_WAIT_SHAPE')
    require(isinstance(old[0],dict) and isinstance(new[0],dict) and isinstance(old[0].get('toolCall'),dict)
            and all(type(old[0]['toolCall'].get(key)) is str and bool(old[0]['toolCall'][key].strip())
                    for key in ('id','name','arguments'))
            and old[0]['toolCall']==new[0].get('toolCall'),'ORIGINAL_ROOT_CALL_CHANGED')
    require(isinstance(leaf,dict) and leaf.get('corePending') is True and leaf.get('task')==value.get('leaf_before',{}).get('task'),
            'LEAF_WAIT_CHANGED')
    shadow=after.get('shadow');original=value.get('member')
    require(isinstance(shadow,dict) and isinstance(original,dict),'RETRY_SHADOW_MISSING')
    members=shadow.get('metadata',{}).get('_remote_batch',{}).get('members')
    require(isinstance(members,list) and len(members)==1,'RETRY_MEMBER_MISSING')
    member=members[0]
    require(isinstance(member,dict),'RETRY_MEMBER_MISSING')
    require(member.get('remoteTaskId')==original.get('remoteTaskId') and bool(member.get('remoteTaskId'))
            and member.get('toolCallId')==original.get('toolCallId') and bool(member.get('toolCallId'))
            and member.get('state')=='INPUT_REQUIRED','ORIGINAL_MEMBER_NOT_REARMED')
    return True

def held_rearm_contract(value):
    """Owner/execution/FAILED receipt proof, beyond preservation of a call alone."""
    retained_wait_contract(value)
    metadata=value['after']['shadow'].get('metadata',{});batch=metadata.get('_remote_batch',{})
    hold=metadata.get('_restricted_recovery_hold');audit=metadata.get('_restricted_recovery_audit')
    require(type(hold) is dict and hold.get('version')=='1' and hold.get('phase')=='REARMED'
            and hold.get('preparedObserved') is True,'ROOT_NOT_REARMED')
    require(type(audit) is dict and type(audit.get('hold')) is dict and type(audit.get('continuation')) is dict,
            'ROOT_REARM_AUDIT_MISSING')
    require('_core_resume_claim' not in metadata and '_core_resume_continuation' not in metadata,'ROOT_ACTIVE_CLAIM_REMAINED')
    context=value['after']['corePendingData']['interruptedTools'][0].get('request',{}).get('context',{})
    require(type(context) is dict and context.get('_interrupt_kind')=='remote_failure_hold'
            and type(hold.get('executionId')) is str and bool(hold['executionId'])
            and context.get('executionId')==hold['executionId'],'ROOT_HOLD_EXECUTION_MISMATCH')
    previous=audit['hold'];completed=audit['continuation']
    require(previous.get('phase')=='HELD' and previous.get('preparedObserved') is False
            and completed.get('state')=='COMPLETED','ROOT_AUDIT_NOT_COMPLETED')
    for field in ('batchId','continuationId','attempt','owner','executionId'):
        require(hold.get(field) is not None and hold[field]==previous.get(field)==completed.get(field),'ROOT_AUDIT_OWNER_MISMATCH')
    require(previous.get('originDigest')==hold.get('originDigest') and previous.get('waitDigest')==hold.get('waitDigest')
            and batch.get('recoveryWait',{}).get('digest')==hold.get('waitDigest'),'ROOT_WAIT_DIGEST_CHANGED')
    require(value.get('frozenRecoveryOrigin') is not None
            and value['frozenRecoveryOrigin']==batch.get('recoveryOrigin'),'ROOT_FROZEN_ORIGIN_CHANGED')
    for field in ('businessResultBinding','businessResultEnvelope','dispatchOperationId'):
        require(value['member'].get(field) is not None and value['member'][field]==batch['members'][0].get(field),'ORIGINAL_SIGNED_WAIT_CHANGED')
    receipt=metadata.get('_root_input_settlement_receipt');events=value.get('events')
    require(type(receipt) is dict and receipt==audit.get('receipt') and type(events) is list and len(events)==2,
            'ROOT_FAILED_RECEIPT_MISSING')
    failed=events[1]
    require(failed.get('event_type')=='TURN_FAILED' and failed.get('status')=='FAILED'
            and receipt.get('event_id')==failed.get('event_id') and type(receipt.get('sequence')) is int
            and receipt['sequence']>=1 and receipt['sequence']==failed.get('sequence')
            and type(receipt.get('snapshot_digest')) is str and len(receipt['snapshot_digest'])==64,'ROOT_FAILED_RECEIPT_INVALID')
    return True


def frozen_event_payloads(db,sid):
    import sqlite3
    from contextlib import closing
    with closing(sqlite3.connect(db.resolve().as_uri()+'?mode=ro',uri=True)) as connection:
        rows=connection.execute('SELECT event_id,sequence_no,event_json FROM session_event_outbox WHERE session_id=? ORDER BY sequence_no',(sid,)).fetchall()
    require(bool(rows),'FROZEN_EVENTS_MISSING')
    result={}
    for event_id,sequence,raw in rows:
        value=json.loads(raw)
        require(type(value) is dict and value.get('event_id')==event_id and value.get('session_id')==sid
                and type(value.get('sequence')) is int and value['sequence']==sequence and event_id not in result,'FROZEN_EVENT_IDENTITY')
        result[event_id]={'sequence':sequence,'sha256':hashlib.sha256(raw.encode('utf-8')).hexdigest()}
    return result


def retained_event_payloads(before,after,added):
    require(type(before) is dict and bool(before) and type(after) is dict and type(added) is int and added>=0,'FROZEN_EVENT_BASELINE')
    require(set(before)<=set(after) and len(after)==len(before)+added
            and all(after[key]==value for key,value in before.items()),'FROZEN_EVENT_BYTES_CHANGED')
    return True


def original_operation(projection,origin,decision="confirm"):
    from jiuwen_confirmation_joint_recovery import business_operation
    require(decision in ('confirm','cancel'),'EXPLICIT_RETRY_DECISION_INVALID')
    try:operation=business_operation(projection,decision)
    except AssertionError as invalid:raise ContractFailure('EXPLICIT_RETRY_BUSINESS_PROJECTION:'+str(invalid)) from invalid
    require(type(origin) is dict and operation['tool_call_id']==origin.get('toolCallId')
            and operation['operation_id']==origin.get('operationId') and operation['attempt']==origin.get('attempt'),
            'EXPLICIT_RETRY_NEW_MONEY_IDENTITY')
    return operation


def legacy_clean_eof(frames):
    # MVC emits payload frames and closes the successful stream; it has no COMPLETE frame.
    # This is only transport shape: the caller must still prove the completed fact/body/permit.
    require(type(frames) is list and bool(frames) and all(type(x) is dict for x in frames),'LEGACY_SUCCESS_STREAM_EMPTY')
    require(not any(x.get('type') in ('error','ERROR','interrupt','INTERRUPTED','cancel','CANCELLED')
                    or '_interrupt' in x for x in frames),'LEGACY_SUCCESS_STREAM_FAILURE')
    return True


def body_observation(rows,pids,expected):
    require(type(rows) is list and type(expected) is int and expected in (0,1),'EXPLICIT_RETRY_BODY_SHAPE')
    for pid in pids:
        require(type(pid) is int and sum(row.get('event')=='COUNTER_READY' and row.get('role')=='leaf' and row.get('pid')==pid
                for row in rows)==1,'EXPLICIT_RETRY_COUNTER_NOT_HEALTHY')
    enters=sum(row.get('event')=='BODY_ENTER' for row in rows)
    returns=sum(row.get('event')=='BODY_RETURN' for row in rows)
    require(enters==returns==expected,'EXPLICIT_RETRY_BODY_COUNT')
    return {'bodyEnters':enters,'bodyReturns':returns}


def unsafe_retry_case(args,root,root_port,leaf_port,sid,root_task,leaf_task,server,keys,events,stream,legacy,summary,proxy=None):
    """Mutate only this owned case's real money record; never mint a retry grant."""
    mode=args.refuse_retry_permission
    before_root=request(f'http://127.0.0.1:{root_port}/owned/state?task={root_task}')
    before_root.update(request(f'http://127.0.0.1:{root_port}/owned/session?sid={sid}'))
    before_leaf=request(f'http://127.0.0.1:{leaf_port}/owned/state?task={leaf_task}')
    key=keys[0].decode()
    original=redis(server.port,'GET',key)
    require(json.loads(original)['state']=='PREPARED','UNSAFE_FIXTURE_NOT_PREPARED')
    if mode=='consumed':
        result=request(f'http://127.0.0.1:{leaf_port}/owned/money-fault',{'mode':'consume','task':leaf_task})
        require(result.get('mode')=='consume' and result.get('task')==leaf_task,'REAL_CONSUME_NOT_OBSERVED')
        fault=redis(server.port,'GET',key)
        require(json.loads(fault)['state']=='CONSUMED','REAL_CONSUME_NOT_DURABLE')
    elif mode=='missing':
        require(redis(server.port,'DEL',key)==1,'OWNED_PERMIT_DELETE_FAILED')
        fault=None
    elif mode=='malformed':
        require(redis(server.port,'SET',key,'{"version":1,"state":"PREPARED"}')=='OK','OWNED_MALFORMED_WRITE_FAILED')
        fault=redis(server.port,'GET',key)
    elif mode=='unavailable':
        require(proxy is not None,'MONEY_READ_PROXY_MISSING')
        proxy.arm(key);fault=original
    else:raise ContractFailure('UNKNOWN_PERMISSION_FAULT')
    expected_keys=[] if fault is None else keys
    require(redis(server.port,'KEYS','bank:money-execution:v1:*')==expected_keys,'OWNED_FAULT_NAMESPACE')
    if legacy:
        status,wire,frames=legacy_send(root_port,sid,'确认',stream)
        legacy_failure(status,frames,sid,stream,'REMOTE_RECOVERY_UNCERTAIN')
        new_task=None
    else:
        wire,frames=send(root_port,sid,'确认',stream)
        tasks=task_updates(frames);terminal=[task for task in tasks if task_state(task)=='failed']
        require(bool(terminal),'UNSAFE_RETRY_NOT_FAILED')
        new_task=terminal[-1]['id'];require(new_task!=root_task,'UNSAFE_REOPENED_OLD_TASK')
        try:http_failure(frames,new_task,'REMOTE_RECOVERY_UNCERTAIN')
        except AssertionError as invalid:raise ContractFailure('UNSAFE_TYPED_VERDICT:'+str(invalid)) from invalid
    (root/'unsafe-retry-wire.txt').write_text(wire,encoding='utf-8')
    rows=await_events(root/'root/outbox.db',sid,3)
    require(len(rows)==3 and rows[:2]==events and rows[2]['event_type']=='TURN_FAILED','UNSAFE_RETRY_FACTS')
    retained_event_payloads(summary['failureEventBytes'],frozen_event_payloads(root/'root/outbox.db',sid),1)
    after_root=request(f'http://127.0.0.1:{root_port}/owned/state?task={root_task}')
    after_root.update(request(f'http://127.0.0.1:{root_port}/owned/session?sid={sid}'))
    after_leaf=request(f'http://127.0.0.1:{leaf_port}/owned/state?task={leaf_task}')
    require(after_root==before_root and after_leaf==before_leaf,'UNSAFE_CHANGED_ORIGINAL_WAIT')
    require(redis(server.port,'GET',key)==fault
            and redis(server.port,'KEYS','bank:money-execution:v1:*')==expected_keys,'UNSAFE_REPAIRED_PERMISSION')
    if legacy:require(after_root.get('task') is None,'UNSAFE_LEGACY_CREATED_TASK')
    else:require(task_state(after_root['task'])=='failed','UNSAFE_CHANGED_OLD_FAILED_TASK')
    body=[json.loads(line) for line in (root/'body.jsonl').read_text(encoding='utf-8').splitlines()]
    counts=body_observation(body,[summary['leaf_ready']['pid'],summary['leaf_restored_ready']['pid']],0)
    summary['unsafeRetry']={'mode':mode,'newTask':new_task,'events':rows,'originalRoot':after_root,
            'originalLeaf':after_leaf,'faultSha256':hashlib.sha256(fault).hexdigest() if fault is not None else None,**counts}
    if mode=='unavailable':
        summary['moneyNetworkFault']=proxy.snapshot()
        proxy.recover()
        summary['transportFailureEventBytes']=summary['failureEventBytes']
        summary['failureEventBytes']=frozen_event_payloads(root/'root/outbox.db',sid)
        explicit_retry_case(args,root,root_port,leaf_port,sid,root_task,leaf_task,server,keys,rows,stream,legacy,summary)


def explicit_retry_case(args,root,root_port,leaf_port,sid,root_task,leaf_task,server,keys,events,stream,legacy,summary):
    baseline=summary['failureEventBytes']
    retained_event_payloads(baseline,frozen_event_payloads(root/'root/outbox.db',sid),0)
    decision=args.retry_decision
    text='确认' if decision=='confirm' else '取消'
    if legacy:
        status,wire,frames=legacy_send(root_port,sid,text,stream)
        summary['retry_wire']=frames
        (root/'retry-wire.txt').write_text(wire,encoding='utf-8')
        require(status==200,'EXPLICIT_RETRY_HTTP_FAILURE')
        if stream:legacy_clean_eof(frames)
        else:require(type(frames) is dict and not frames.get('result',{}).get('_interrupt'),'EXPLICIT_RETRY_NOT_COMPLETED')
        new_task=None
    else:
        wire,frames=send(root_port,sid,text,stream)
        updates=task_updates(frames);terminal=[t for t in updates if task_state(t) in ('completed','failed','canceled','input-required')]
        summary['retry_wire']=frames
        require(bool(terminal) and task_state(terminal[-1])=='completed','EXPLICIT_RETRY_NOT_COMPLETED')
        new_task=terminal[-1]['id'];require(new_task!=root_task,'OLD_FAILED_TASK_REOPENED')
        old=request(f'http://127.0.0.1:{root_port}/owned/state?task={root_task}')
        require(task_state(old['task'])=='failed','ORIGINAL_FAILED_TASK_CHANGED')
    (root/'retry-wire.txt').write_text(wire,encoding='utf-8')
    prefix=len(events)
    rows=await_events(root/'root/outbox.db',sid,prefix+1);require(rows[:prefix]==events and len(rows)==prefix+1 and rows[prefix]['event_type']=='TURN_COMPLETED','EXPLICIT_RETRY_FACTS_CHANGED')
    final_bytes=frozen_event_payloads(root/'root/outbox.db',sid);retained_event_payloads(baseline,final_bytes,1)
    summary['retryEventBytes']=final_bytes
    summary['retryObservation']={'newTask':new_task,'events':rows,
            'root':request(f'http://127.0.0.1:{root_port}/owned/session?sid={sid}'),
            'leaf':request(f'http://127.0.0.1:{leaf_port}/owned/state?task={leaf_task}')}
    settled_root=request(f'http://127.0.0.1:{root_port}/owned/state?task={root_task}')
    summary['retryObservation']['originalRootState']=settled_root
    if legacy:require(settled_root.get('task') is None,'LEGACY_RETRY_CREATED_ROOT_SDK_TASK')
    require(settled_root.get('shadow') is None and summary['retryObservation']['root'].get('corePending') is False,'EXPLICIT_RETRY_ROOT_NOT_SETTLED')
    operation=original_operation(rows[prefix]['safe_projection'],summary['frozenRecoveryOrigin']['leaf'],decision)
    require(redis(server.port,'KEYS','bank:money-execution:v1:*')==keys,'EXPLICIT_RETRY_CREATED_PERMIT')
    permit=json.loads(redis(server.port,'GET',keys[0].decode()));expected_permit='CONSUMED' if decision=='confirm' else 'CANCELLED'
    require(permit['state']==expected_permit,'EXPLICIT_RETRY_PERMIT_WRONG_STATE')
    body=[json.loads(x) for x in (root/'body.jsonl').read_text(encoding='utf-8').splitlines()]
    counts=body_observation(body,[summary['leaf_ready']['pid'],summary['leaf_restored_ready']['pid']],1 if decision=='confirm' else 0)
    after=request(f'http://127.0.0.1:{leaf_port}/owned/state?task={leaf_task}')
    require(task_state(after['task'])=='completed' and after.get('corePending') is False,'EXPLICIT_RETRY_ORIGINAL_LEAF_NOT_COMPLETED')
    summary['explicitRetry']={'newTask':new_task,'originalRootTask':root_task,'originalLeafTask':leaf_task,'events':rows,'decision':decision,**counts,'permit':expected_permit}


def refused_input_case(args,root,root_port,leaf_port,sid,root_task,leaf_task,server,keys,permit,waiting,before,leaf_before,stream,legacy,summary):
    require(redis(server.port,'DEL','a2a:task:'+leaf_task)==1,'FIXTURE_LEAF_TASK_DELETE_FAILED')
    require(redis(server.port,'GET','a2a:task:'+leaf_task) is None,'FIXTURE_LEAF_TASK_STILL_EXISTS')
    if legacy:
        status,raw,frames=legacy_send(root_port,sid,'确认',stream)
    else:
        raw,frames=send(root_port,sid,'确认',stream,root_task);status=200
    (root/'refusal-wire.txt').write_text(raw,encoding='utf-8')
    summary.update(wire_http_status=status,refusal_wire=frames,scenario='missing-leaf-task-before-dispatch')
    end=time.monotonic()+8
    events=outbox(root/'root/outbox.db',sid)
    while len(events)<2 and time.monotonic()<end:
        time.sleep(.05);events=outbox(root/'root/outbox.db',sid)
    summary['events']=events
    require(len(events)==2 and events[0]==waiting[0] and events[1]['event_type']=='TURN_FAILED','REFUSED_INPUT_FACT_MISSING')
    if legacy:legacy_failure(status,frames,sid,stream,'REMOTE_RECOVERY_UNCERTAIN')
    else:
        try:http_failure(frames,root_task,'REMOTE_RECOVERY_UNCERTAIN')
        except AssertionError as bad:raise ContractFailure('REFUSED_INPUT_TYPED_VERDICT:'+str(bad)) from bad
    after=request(f'http://127.0.0.1:{root_port}/owned/state?task={root_task}')
    after.update(request(f'http://127.0.0.1:{root_port}/owned/session?sid={sid}'))
    leaf=request(f'http://127.0.0.1:{leaf_port}/owned/session?sid={sid}')
    summary.update(after=after,leaf_after=leaf)
    require(after.get('corePending') is True and after.get('corePendingData')==before.get('corePendingData'),'REFUSED_INPUT_CHANGED_ROOT_WAIT')
    require(after.get('rootOriginalWait')==before.get('rootOriginalWait') and after.get('shadow')==before.get('shadow'),'REFUSED_INPUT_CHANGED_ORIGINAL_SHADOW')
    require(leaf.get('corePending') is True and leaf.get('corePendingData')==leaf_before.get('corePendingData'),'REFUSED_INPUT_CHANGED_LEAF_CORE')
    require(redis(server.port,'GET',keys[0].decode())==permit and redis(server.port,'TTL',keys[0].decode())==-1,'REFUSED_INPUT_CHANGED_PERMIT')
    require(redis(server.port,'GET','a2a:task:'+leaf_task) is None,'REFUSED_INPUT_REPAIRED_LEAF_TASK')
    body=[json.loads(line) for line in (root/'body.jsonl').read_text(encoding='utf-8').splitlines()]
    require(any(row.get('event')=='COUNTER_READY' and row.get('role')=='leaf' and row.get('pid')==summary['leaf_ready']['pid'] for row in body),'REFUSED_INPUT_COUNTER_MISSING')
    require(not any(row.get('event') in ('BODY_ENTER','BODY_RETURN') for row in body),'REFUSED_INPUT_ENTERED_BODY')
    summary['wire_terminal']='FAILED/REMOTE_RECOVERY_UNCERTAIN'


def run_case(args,stream,java_args,legacy=False):
    label=('legacy-' if legacy else '')+('stream' if stream else 'query');root=args.evidence/label;root.mkdir()
    nodes=[];server=None;proxy=None;summary={'complete':False,'leg':label,'entry':'legacy' if legacy else 'a2a','cleanup_errors':[]};primary=None
    try:
        server=OwnedRedis(root,args.redis);root_port,leaf_port=free_port(),free_port()
        if args.refuse_retry_permission=='unavailable':
            from jiuwen_money_read_fault import MoneyReadFaultProxy
            proxy=MoneyReadFaultProxy(server.port,root/'money-read-proxy.json')
        leaf=Node(root,'leaf',1,leaf_port,leaf_port,server.port,java_args,args.module,args.java,money_enabled=True)
        nodes.append(leaf);summary['leaf_ready']=leaf.await_ready()
        node=Node(root,'root',1,root_port,leaf_port,server.port,java_args,args.module,args.java,origin_observation=args.observe_origin,recovery_inspection=args.inspect_recovery,root_money_read_port=proxy.port if proxy else None)
        nodes.append(node);summary['root_ready']=node.await_ready()
        if proxy:require(summary['root_ready'].get('rootMoneyReadPort')==proxy.port and proxy.port!=server.port,'MONEY_READ_ROUTE_NOT_BOUND')
        if args.observe_origin:
            require(summary['root_ready'].get('originalWaitProfileCount')==1
                    and summary['leaf_ready'].get('originalWaitProfileCount')==0,'PRODUCTION_ORIGIN_PROFILE_NOT_BOUND')

        if args.inspect_recovery:
            require(summary['root_ready'].get('recoveryPolicyCount')==1 and summary['leaf_ready'].get('recoveryPolicyCount')==0
                    and summary['root_ready'].get('moneyStoreBeanCount')==0
                    and summary['root_ready'].get('recoveryPolicyClass')=='com.bankdemo.jiuwen.result.BankRestrictedRecoveryPolicy',
                    'REAL_ROOT_READONLY_POLICY_NOT_BOUND')
        if args.runtime_worktree:
            for ready in (summary['root_ready'],summary['leaf_ready']):
                verify_runtime_classes(args.runtime_worktree,ready)
        sid='sp-restricted-'+label+'-'+uuid.uuid4().hex[:10];summary['sid']=sid
        if legacy:
            initial_status,initial_raw,initial=legacy_send(root_port,sid,'向张三转账100元',False)
            (root/'first-wire.json').write_text(initial_raw,encoding='utf-8')
            require(initial_status==200 and type(initial) is dict and type(initial.get('result')) is dict
                    and bool(initial['result'].get('_interrupt')),'ORIGINAL_LEGACY_INPUT_NOT_WAITING')
            root_task=sid
        else:
            first=turn(root_port,sid,'向张三转账100元',evidence=root/'first-wire.json')
            require(task_state(first)=='input-required','ORIGINAL_INPUT_NOT_WAITING');root_task=first['id']
        before=request(f'http://127.0.0.1:{root_port}/owned/state?task={root_task}')
        if legacy:
            require(before.get('task') is None,'LEGACY_UNEXPECTED_ROOT_SDK_TASK')
            before.update(request(f'http://127.0.0.1:{root_port}/owned/session?sid={sid}'))
        elif args.observe_origin:before.update(request(f'http://127.0.0.1:{root_port}/owned/session?sid={sid}'))
        require(before.get('corePending') is True,'ROOT_INITIAL_PENDING_MISSING')
        members=before['shadow']['metadata']['_remote_batch']['members'];require(len(members)==1,'ORIGINAL_MEMBER_COUNT')
        member=members[0];leaf_task=member['remoteTaskId'];leaf_before=await_pending(leaf_port,leaf_task)
        require(task_state(leaf_before['task'])=='input-required','LEAF_NOT_WAITING')
        identities={'rootTask':root_task,'leafTask':leaf_task,'batchId':before['shadow']['metadata']['_remote_batch']['batchId'],
                    'toolCallId':member['toolCallId'],'parentKind':'LEGACY_SESSION' if legacy else 'SDK_TASK'}
        (root/'identities.json').write_text(json.dumps(identities),encoding='utf-8')
        if args.inspect_recovery:
            original=before['shadow']['metadata']['_remote_batch']
            anchor=original.get('recoveryAnchor'); frozen=original.get('recoveryOrigin')
            require(type(anchor) is dict and type(frozen) is dict,'SIGNED_ORIGIN_NOT_FROZEN')
            require(anchor.get('version')=='1' and frozen.get('version')=='1' and frozen.get('anchor')==anchor,'SIGNED_ORIGIN_VERSION_OR_ANCHOR')
            require(anchor.get('batchId')==original['batchId'] and anchor.get('toolCallId')==member['toolCallId'],'SIGNED_ORIGIN_ROOT_BINDING')
            scope=anchor.get('scope');owner=before.get('rootOriginalWait')
            require(type(scope) is dict and type(owner) is dict and scope=={key:owner[key] for key in
                    ('systemKey','agentId','conversationId','parentTaskId','producer','turnId')},'SIGNED_ORIGIN_FIRST_OWNER')
            require(frozen.get('rootArgumentDigest')==owner['argumentDigest'],'SIGNED_ORIGIN_ROOT_ARGUMENTS')
            money=frozen.get('leaf');core=leaf_before['corePendingData']['interruptedTools'][0]['toolCall']
            require(type(money) is dict and set(money)=={'systemKey','agentId','conversationId','parentTaskId','toolCallId','operationId','attempt','toolName'}
                    and money['systemKey']=='mobile-bank-jiuwen-java' and money['agentId']=='transfer-agent'
                    and money['conversationId']==sid and money['parentTaskId']==leaf_task and money['toolCallId']==core['id']
                    and money['toolName']==core['name'] and type(money['attempt']) is int and money['attempt']>=1,'SIGNED_ORIGIN_LEAF_BINDING')
            require(frozen.get('leafArgumentDigest')==hashlib.sha256(core['arguments'].encode()).hexdigest(),'SIGNED_ORIGIN_LEAF_ARGUMENTS')
            carrier=leaf_before.get('pendingCapture');require(type(carrier) is dict,'ORIGINAL_LEAF_CAPTURE_MISSING')
            operations=carrier.get('capture',{}).get('registry',{}).get('operations',[])
            matching=[row for row in operations if type(row) is dict and row.get('toolCallId')==core['id']]
            require(len(matching)==1 and matching[0].get('operationId')==money['operationId']
                    and matching[0].get('attempt')==money['attempt'],'SIGNED_ORIGIN_OPERATION_ATTEMPT')
            summary['frozenRecoveryOrigin']=frozen
        keys=redis(server.port,'KEYS','bank:money-execution:v1:*');require(len(keys)==1,'ORIGINAL_PERMIT_MISSING')
        permit=redis(server.port,'GET',keys[0].decode());require(json.loads(permit)['state']=='PREPARED','ORIGINAL_PERMIT_NOT_PREPARED')
        require(redis(server.port,'TTL',keys[0].decode())==-1,'ORIGINAL_PERMIT_TTL')
        if args.inspect_recovery:
            expected=[money[key] for key in ('systemKey','agentId','conversationId','parentTaskId','toolCallId','operationId','attempt','toolName')]
            require(json.loads(json.loads(permit)['binding'])==expected,'SIGNED_ORIGIN_PERMIT_BINDING')
        waiting=await_events(root/'root/outbox.db',sid,1)
        require(waiting[0]['event_type']=='TURN_WAITING_USER','ORIGINAL_WAITING_EVENT_MISSING')
        waiting_bytes=frozen_event_payloads(root/'root/outbox.db',sid);summary['waitingEventBytes']=waiting_bytes
        if args.observe_origin:
            owner=before.get('rootOriginalWait')
            require(type(owner) is dict and set(owner)=={'version','systemKey','agentId','conversationId','parentTaskId',
                    'producer','turnId','toolCallId','toolName','argumentDigest'},'ROOT_ORIGINAL_OWNER_MISSING')
            call=before['corePendingData']['interruptedTools'][0]['toolCall']
            require(owner==dict(version='1',systemKey='mobile-bank-jiuwen-java',agentId='intent-bank-router',
                    conversationId=sid,parentTaskId=root_task,producer=waiting[0]['producer'],turnId=waiting[0]['turn_id'],
                    toolCallId=call['id'],toolName=call['name'],argumentDigest=hashlib.sha256(call['arguments'].encode()).hexdigest()),
                    'ROOT_ORIGINAL_OWNER_MISMATCH')
            from urllib.parse import urlencode
            from jiuwen_confirmation_joint_recovery import checkpoint_rows
            query=dict(sid=sid,parent=root_task,producer=owner['producer'],turn=owner['turnId'],call=owner['toolCallId'])
            core_rows_before=checkpoint_rows(root/'root/core.db')
            observed=request(f'http://127.0.0.1:{root_port}/owned/root-owner?'+urlencode(query))
            expected={key:owner[key] for key in ('systemKey','conversationId','parentTaskId','producer','turnId','toolCallId','argumentDigest')}
            require(observed==dict(owner=expected,issueCode=None),'ROOT_READER_NOT_ORIGINAL_OWNER')
            for changed in ('parent','turn'):
                wrong={**query,changed:query[changed]+'-foreign'}
                refused=request(f'http://127.0.0.1:{root_port}/owned/root-owner?'+urlencode(wrong))
                require(refused.get('owner') is None and type(refused.get('issueCode')) is str and bool(refused['issueCode']),
                        'ROOT_READER_BORROWED_CURRENT_OWNER')
            require(checkpoint_rows(root/'root/core.db')==core_rows_before,'ROOT_READER_CHANGED_PERSISTENCE')
            summary['originalOwnerRead']=observed


        summary.update(before=before,member=member,leaf_before=leaf_before,permit_sha256=hashlib.sha256(permit).hexdigest())
        if args.refuse_missing_leaf_task:
            refused_input_case(args,root,root_port,leaf_port,sid,root_task,leaf_task,server,keys,permit,waiting,before,leaf_before,stream,legacy,summary)
            failed_bytes=frozen_event_payloads(root/'root/outbox.db',sid);retained_event_payloads(waiting_bytes,failed_bytes,1)
            summary['failureEventBytes']=failed_bytes
        else:
            leaf.stop();nodes.remove(leaf)
            require(leaf.process.poll() is not None,'OWNED_LEAF_NOT_STOPPED')
            if legacy:
                wire_status,raw,frames=legacy_send(root_port,sid,'确认',stream)
                summary['wire_http_status']=wire_status;summary['legacy_wire']=frames
                legacy_failure(wire_status,frames,sid,stream)
            else:
                raw,frames=send(root_port,sid,'确认',stream,root_task)
                summary['wire_descriptors']=[failure_descriptor(task) for task in task_updates(frames)]
                try:http_failure(frames,root_task,'REMOTE_UNAVAILABLE')
                except AssertionError as invalid:
                    raise ContractFailure('ROOT_WIRE_VERDICT:'+str(invalid)) from invalid
            (root/'failure-wire.txt').write_text(raw,encoding='utf-8')
            events=await_events(root/'root/outbox.db',sid,2)
            require(events[0]==waiting[0] and events[1]['event_type']=='TURN_FAILED','FAILURE_SETTLEMENT_WRONG')
            failed_bytes=frozen_event_payloads(root/'root/outbox.db',sid);retained_event_payloads(waiting_bytes,failed_bytes,1)
            summary['failureEventBytes']=failed_bytes
            ops=events[1].get('safe_projection',{}).get('business_result',{}).get('operations')
            require(type(ops) is list and len(ops)==1 and ops[0].get('result_code')=='REMOTE_UNAVAILABLE','CURRENT_FACT_FAILURE_CODE')
            after=request(f'http://127.0.0.1:{root_port}/owned/state?task={root_task}')
            if legacy or args.observe_origin:after.update(request(f'http://127.0.0.1:{root_port}/owned/session?sid={sid}'))
            if args.observe_origin:require(after.get('rootOriginalWait')==before.get('rootOriginalWait'),'ROOT_OWNER_OVERWRITTEN_ON_RESUME')
            if args.observe_origin:
                source_lost=request(f'http://127.0.0.1:{root_port}/owned/root-owner?'+urlencode(query))
                if after.get('corePending') is False:
                    require(source_lost.get('owner') is None and bool(source_lost.get('issueCode')),
                            'STALE_OWNER_WITHOUT_WAIT_AUTHORIZED')
                summary['ownerAfterFailure']=source_lost

            # Rejected terminal-Task input is an SDK protocol negative control, not a bank retry.
            if args.probe_terminal_task and not legacy:
                probes=[]
                for protocol_stream in (False,True):
                    raw_probe,probe=terminal_task_probe(root_port,sid,root_task,protocol_stream)
                    (root/('terminal-task-'+('stream' if protocol_stream else 'query')+'.txt')).write_text(raw_probe,encoding='utf-8')
                    probes.append({'stream':protocol_stream,'frames':probe})
                    require(outbox(root/'root/outbox.db',sid)==events,'SDK_REJECT_CREATED_SETTLEMENT')
                    probe_state=request(f'http://127.0.0.1:{root_port}/owned/state?task={root_task}')
                    if args.observe_origin:probe_state.update(request(f'http://127.0.0.1:{root_port}/owned/session?sid={sid}'))
                    require(probe_state==after,'SDK_REJECT_CHANGED_ROOT')
                summary['terminal_task_refusals']=probes
            # Read the durable original SDK leaf Task directly; no restart/extra bank input is sent.
            from jiuwen_money_http import redis as redis_read
            leaf_raw=redis_read(server.port,'GET','a2a:task:'+leaf_task)
            require(leaf_raw is not None,'ORIGINAL_LEAF_TASK_LOST')
            require(redis(server.port,'GET',keys[0].decode())==permit,'PERMIT_CHANGED_ON_TRANSPORT_FAILURE')
            require(redis(server.port,'TTL',keys[0].decode())==-1,'PERMIT_TTL_CHANGED')
            summary.update(after=after,events=events,wire_terminal='FAILED/REMOTE_UNAVAILABLE',
                           leaf_task_sha256=hashlib.sha256(leaf_raw).hexdigest())
            # The leaf process is stopped; its saved state is read from the persisted Task and
            # checkpoint by the controlled restart below, never inferred from a port being open.
            restarted=Node(root,'leaf',2,leaf_port,leaf_port,server.port,java_args,args.module,args.java,money_enabled=True)
            nodes.append(restarted);summary['leaf_restored_ready']=restarted.await_ready()
            summary['leaf_after']=request(f'http://127.0.0.1:{leaf_port}/owned/state?task={leaf_task}')
            body=[json.loads(line) for line in (root/'body.jsonl').read_text(encoding='utf-8').splitlines()]
            require(any(row.get('event')=='COUNTER_READY' and row.get('role')=='leaf'
                        and row.get('pid')==summary['leaf_ready']['pid'] for row in body),'ORIGINAL_COUNTER_SOURCE_MISSING')
            require(any(row.get('event')=='COUNTER_READY' and row.get('role')=='leaf'
                        and row.get('pid')==summary['leaf_restored_ready']['pid'] for row in body),'RESTORED_COUNTER_SOURCE_MISSING')
            require(not any(row.get('event') in ('BODY_ENTER','BODY_RETURN') for row in body),'BODY_ENTERED_ON_FAILURE')
            retained_wait_contract(summary)
            if args.inspect_recovery:held_rearm_contract(summary)
            if args.resume_explicit_input:explicit_retry_case(args,root,root_port,leaf_port,sid,root_task,leaf_task,server,keys,events,stream,legacy,summary)
            if args.refuse_retry_permission:unsafe_retry_case(args,root,root_port,leaf_port,sid,root_task,leaf_task,server,keys,events,stream,legacy,summary,proxy)
        summary['complete']=True
    except BaseException as failure:
        primary=failure;summary['failure_type']=type(failure).__name__
        summary['failure_code']=str(failure) if isinstance(failure,ContractFailure) else 'INFRASTRUCTURE_FAILURE'
    finally:
        for child in reversed(nodes):
            try:child.stop()
            except BaseException as cleanup:summary['cleanup_errors'].append(type(cleanup).__name__)
        if proxy is not None:
            try:
                proxy.close();summary['moneyReadProxy']=proxy.snapshot()
                if summary['complete']:
                    from jiuwen_money_read_fault import validate_transcript
                    validate_transcript(summary['moneyReadProxy'])
            except BaseException as cleanup:summary['cleanup_errors'].append(type(cleanup).__name__)
        if server is not None:
            try:server.close(root)
            except BaseException as cleanup:summary['cleanup_errors'].append(type(cleanup).__name__)
        if summary['cleanup_errors']:summary['complete']=False
        summary['actual_exits']=[json.loads(p.read_text(encoding='utf-8')) for p in sorted(root.glob('*.exit.json'))]
        (root/'summary.json').write_text(json.dumps(summary,indent=2),encoding='utf-8')
    if summary['cleanup_errors']:raise RuntimeError('OWNED_CLEANUP_FAILED') from primary
    if primary and not isinstance(primary,ContractFailure):raise primary
    return summary

RUNTIME_CLASS_MODULES={
    'com.openjiuwen.service.spec.dto.ServeRequest':'service/agent-service-spec',
    'com.openjiuwen.service.spec.spi.RemoteRecoveryOriginProfile':'service/agent-service-spec',
    'com.openjiuwen.service.app.controller.a2a.A2AAgentExecutor':'service/agent-service-app',
    'com.openjiuwen.service.app.orchestrator.RemoteInvocationBatchCoordinator':'service/agent-service-app',
    'com.openjiuwen.service.app.orchestrator.A2AEnabledServeOrchestrator':'service/agent-service-app',
    'com.openjiuwen.service.app.autoconfigure.RemoteRecoveryOriginAutoConfiguration':'service/agent-service-app',
}

def verify_runtime_classes(runtime,ready):
    from urllib.parse import urlparse
    from urllib.request import url2pathname
    loaded=ready.get('loadedClasses')
    require(type(loaded) is dict and set(loaded)==set(RUNTIME_CLASS_MODULES),'ACTUAL_RUNTIME_CLASSES_MISSING')
    for name,module in RUNTIME_CLASS_MODULES.items():
        stamp=loaded[name]
        require(type(stamp) is dict and set(stamp)=={'source','sha256'} and type(stamp['source']) is str,'ACTUAL_RUNTIME_CLASS_STAMP_INVALID')
        classes=(runtime/module/'target/classes').resolve()
        actual=classes/Path(*name.split('.')).with_suffix('.class')
        source=urlparse(stamp['source'])
        require(source.scheme=='file' and not source.netloc and not source.query and not source.fragment
                and Path(url2pathname(source.path)).resolve()==classes,'ACTUAL_RUNTIME_CLASS_SOURCE_MISMATCH')
        require(actual.is_file() and stamp['sha256']==hashlib.sha256(actual.read_bytes()).hexdigest(),'ACTUAL_RUNTIME_CLASS_MISMATCH')


def runtime_overlay(runtime,summary_path):
    runtime=runtime.resolve();evidence=json.loads(summary_path.read_text(encoding='utf-8'))
    require(type(evidence.get('exit')) is int and evidence['exit']==0 and evidence.get('sourceStable') is True,
            'RUNTIME_BUILD_NOT_VERIFIED')
    require(Path(evidence.get('sourceRoot','')).resolve()==runtime,'RUNTIME_BUILD_SOURCE_MISMATCH')
    command=evidence.get('command');require(isinstance(command,list) and 'clean' in command
            and any(goal in command for goal in ('test','install')),'RUNTIME_NOT_FRESH')
    require(command.count('-pl')==1 and command.count('-am')==1
            and command.index('-pl')+1<len(command)
            and command[command.index('-pl')+1]=='service/agent-service-app','RUNTIME_REACTOR_SCOPE')
    allowed={'-o','-B','-ntp','-pl','-am','service/agent-service-app','clean','test','install'}
    require(all(word.startswith('-D') or word in allowed for word in command[1:]),'RUNTIME_UNDECLARED_BUILD_OPTION')
    require(not any(word.startswith(('-Dtest=','-DskipTests','-Dmaven.test.skip')) for word in command),'RUNTIME_TARGETED_OR_SKIPPED')
    require(all(not word.startswith('-D') or word.startswith(('-Dmaven.repo.local=','-Dfeat037.redis.executable='))
            for word in command) and not any(word.startswith(('-P','--settings','-s')) for word in command),
            'RUNTIME_UNDECLARED_BUILD_OPTION')
    source={str(p.relative_to(runtime)):hashlib.sha256(p.read_bytes()).hexdigest() for p in runtime.rglob('*')
            if p.is_file() and p.name!='.flattened-pom.xml' and 'target' not in p.parts and '.git' not in p.parts
            and p.suffix in ('.java','.xml','.yml','.yaml','.properties')}
    require(bool(source) and source==evidence.get('sourceBefore')==evidence.get('sourceAfter'),'RUNTIME_SOURCE_DRIFT')
    mapping_path=summary_path.parent/'report-map.json'
    mapping=json.loads(mapping_path.read_text(encoding='utf-8'))
    require(type(mapping) is dict and bool(mapping),'RUNTIME_REPORTS_MISSING')
    actual=set();modules=set();required={'com.openjiuwen.service.spec.dto.ServeRequestExternalTaskAdmissionSlotTest',
            'com.openjiuwen.service.app.controller.a2a.A2AExternalTaskInputAdmissionTest',
            'com.openjiuwen.service.app.orchestrator.RootSettlementReceiptWaitTest',
            'com.openjiuwen.service.app.controller.a2a.A2AAgentExecutorTest'}
    for archive,relative in mapping.items():
        report=Path(archive).resolve();original=(runtime/relative).resolve()
        require(report.is_relative_to(summary_path.parent.resolve()) and original.is_relative_to(runtime),'RUNTIME_REPORT_PATH')
        require(report.is_file() and original.is_file() and report.read_bytes()==original.read_bytes(),'RUNTIME_REPORT_DRIFT')
        require(str(original) not in actual,'RUNTIME_DUPLICATE_REPORT');actual.add(str(original))
        suite=ET.parse(report).getroot();cases=suite.findall('testcase')
        counts={'tests':len(cases),'failures':sum(c.find('failure') is not None for c in cases),
                'errors':sum(c.find('error') is not None for c in cases),'skipped':sum(c.find('skipped') is not None for c in cases)}
        require(suite.tag=='testsuite' and all(suite.get(k)==str(v) for k,v in counts.items()),'RUNTIME_REPORT_COUNTER')
        require(counts['failures']==counts['errors']==0,'RUNTIME_REPORT_FAILURE')
        if counts['tests']>counts['skipped']:modules.add(str(original.parent.parent.parent.relative_to(runtime)).replace(chr(92),'/'))
        if suite.get('name') in required:
            require(counts['tests']>0 and counts['skipped']==0,'RUNTIME_REQUIRED_GATE_SKIPPED');required.remove(suite.get('name'))
    on_disk={str(p.resolve()) for p in runtime.rglob('TEST-*.xml') if p.parent.name=='surefire-reports'}
    require(on_disk==actual and not required,'RUNTIME_REPORT_SET_INCOMPLETE')
    require({'service/agent-service-spec','service/agent-service-app',
            'service/agent-service-adapters/agent-service-adapters-common'}<=modules,'RUNTIME_MODULE_EXECUTION_MISSING')
    classes=[runtime/'service/agent-service-spec/target/classes',
             runtime/'service/agent-service-adapters/agent-service-adapters-common/target/classes',
             runtime/'service/agent-service-app/target/classes']
    require(all(p.is_dir() for p in classes),'RUNTIME_CLASSES_MISSING')
    require((classes[0]/'com/openjiuwen/service/spec/spi/ExternalTaskInputAdmission.class').is_file(),'RUNTIME_ADMISSION_CLASS_MISSING')
    return classes

def select_verified_runtime(args, classpath):
    """Opt in to the current full-verified Runtime; a partial selection must never fall back."""
    runtime = getattr(args, 'runtime_worktree', None)
    summary = getattr(args, 'runtime_build_summary', None)
    require((runtime is None) == (summary is None), 'RUNTIME_OVERLAY_ARGUMENT_PAIR')
    if runtime is None:
        return list(classpath)
    overlay = runtime_overlay(runtime, summary)
    return [*overlay, *[entry for entry in classpath if entry not in overlay]]


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    for field in ('module','evidence','java','redis'):parser.add_argument('--'+field,type=Path,required=True)
    parser.add_argument('--leg',choices=('all','query','stream'),default='all')
    parser.add_argument('--entry',choices=('a2a','legacy','all'),default='a2a')
    parser.add_argument('--probe-terminal-task',action='store_true')
    parser.add_argument('--observe-origin',action='store_true',help='Enable production original-wait deployment profile in the owned Root; no recovery policy')
    parser.add_argument('--inspect-recovery',action='store_true',help='Bind real fixed-domain bank read-only policy in the owned Root')
    parser.add_argument('--retry-decision',choices=('confirm','cancel'),default='confirm')
    parser.add_argument('--resume-explicit-input',action='store_true',help='After preserving failure, require a fresh explicit input to finish the original money operation')
    parser.add_argument('--refuse-missing-leaf-task',action='store_true',help='Owned predispatch refusal after deleting only this case SDK Task')
    parser.add_argument('--refuse-retry-permission',choices=('consumed','missing','malformed','unavailable'),help='After real transport failure/rearm, refuse a new input against this owned non-PREPARED/unreadable money record')
    parser.add_argument('--runtime-worktree',type=Path)
    parser.add_argument('--runtime-build-summary',type=Path)
    args=parser.parse_args();args.module=args.module.resolve();args.evidence=args.evidence.resolve()
    require(not args.inspect_recovery or args.observe_origin,'RECOVERY_REQUIRES_ORIGINAL_WAIT_PROFILE')
    require(not args.refuse_missing_leaf_task or args.inspect_recovery,'REFUSAL_REQUIRES_REAL_POLICY')
    require(not args.resume_explicit_input or args.inspect_recovery and not args.refuse_missing_leaf_task,'RETRY_REQUIRES_REAL_POLICY')
    require(not args.refuse_retry_permission or args.inspect_recovery and not args.resume_explicit_input
            and not args.refuse_missing_leaf_task,'UNSAFE_REQUIRES_REAL_POLICY_AND_SEPARATE_CASE')
    args.evidence.mkdir(parents=True,exist_ok=False)
    suite=ET.parse(args.module/'target/surefire-reports/TEST-com.bankdemo.jiuwen.result.BankConfirmationRecoveryProcessTest.xml').getroot()
    props={item.get('name'):item.get('value') for item in suite.find('properties')}
    cp=normalize_classpath(props.get('surefire.test.class.path') or props.get('java.class.path') or '',args.module)
    require(bool(args.runtime_worktree)==bool(args.runtime_build_summary),'RUNTIME_OVERLAY_PAIR_REQUIRED')
    overlay=runtime_overlay(args.runtime_worktree,args.runtime_build_summary) if args.runtime_worktree else []
    cp=[*overlay,*[p for p in cp if p not in overlay]]
    inputs=[*cp,args.module/'src',args.module/'pom.xml',Path(__file__).parent/'jiuwen_confirmation_joint_recovery.py',
            Path(__file__).parent/'jiuwen_money_http.py',Path(__file__).parent/'jiuwen_shadow_first_create.py',Path(__file__)]
    if args.refuse_retry_permission=='unavailable':inputs.extend([Path(__file__).parent/'jiuwen_money_read_fault.py',Path(__file__).parent/'jiuwen_conditional_store_contract.py'])
    if args.runtime_worktree:inputs.extend([args.runtime_worktree,args.runtime_build_summary])
    before=dependency_snapshot(inputs)
    compiled=args.evidence/'fixture-classes';compiled.mkdir()
    compile_args=args.evidence/'javac.args'
    argfile(compile_args,['-parameters','-encoding','UTF-8','-cp',os.pathsep.join(map(str,cp)),'-d',str(compiled),
            str(args.module/'src/test/java/bankjoint/testsupport/BankJointRecoveryProcess.java')])
    compile_exit=run_process([str(args.java.with_name('javac.exe')),'@'+str(compile_args)],args.evidence/'javac.log')
    require(compile_exit['actual_exit']==0,'FRESH_FIXTURE_COMPILE_FAILED')
    java_args=args.evidence/'java.args';argfile(java_args,['-cp',os.pathsep.join(map(str,[compiled,*cp]))])
    baseline=dependency_snapshot([*inputs,compiled,compile_args,java_args])
    report={'runtimeOverlay':bool(overlay),'complete':False,'scope':'Owned HTTP Root transport failure; no native/release sign-off','cases':{}}
    if args.refuse_missing_leaf_task:report['scope']='Owned public HTTP predispatch refusal; not full SP recovery or native acceptance'
    exit_code=1
    try:
        for entry in (['a2a','legacy'] if args.entry=='all' else [args.entry]):
            for leg in (['query','stream'] if args.leg=='all' else [args.leg]):
                key=('legacy-' if entry=='legacy' else '')+leg
                report['cases'][key]=run_case(args,leg=='stream',java_args,entry=='legacy')
        require(dependency_snapshot(inputs)==before,'SOURCE_OR_DEPENDENCY_DRIFT')
        require(dependency_snapshot([*inputs,compiled,compile_args,java_args])==baseline,'INPUT_OR_FRESH_OUTPUT_DRIFT')
        report['sourceStable']=True
        report['complete']=all(case['complete'] for case in report['cases'].values())
        exit_code=0 if report['complete'] else 3
    finally:
        report['actual_exit']=exit_code;report['input_sha256']=baseline
        (args.evidence/'summary.json').write_text(json.dumps(report,indent=2),encoding='utf-8')
    return exit_code

if __name__=='__main__':raise SystemExit(main())
