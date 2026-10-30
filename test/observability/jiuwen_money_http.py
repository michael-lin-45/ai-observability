"""PG-B real A2A HTTP query/stream, original rail/body and per-input settlement.

Dedicated JVM/Redis/SQLite only. Not intent-root cross-leaf/native UI acceptance.
"""
import argparse
from contextlib import closing
import hashlib
import json
import os
from pathlib import Path
import socket
import subprocess
import time
import urllib.request
import uuid
import xml.etree.ElementTree as ET
from jiuwen_confirmation_joint_recovery import Node, free_port, request, task_state, outbox, business_operation
from jiuwen_confirmation_permit_recovery import check


def redis(port,*parts):
    words=[str(p).encode() for p in parts]
    wire=b'*'+str(len(words)).encode()+b'\r\n'+b''.join(b'$'+str(len(w)).encode()+b'\r\n'+w+b'\r\n' for w in words)
    with socket.create_connection(('127.0.0.1',port),timeout=5) as connection:
        connection.sendall(wire)
        with connection.makefile('rb') as stream:
            def read():
                kind=stream.read(1);line=stream.readline();check(bool(kind) and line.endswith(b'\r\n'),'REDIS_TRUNCATED');line=line[:-2]
                if kind==b'+':return line.decode()
                if kind==b':':return int(line)
                if kind==b'$':
                    size=int(line)
                    if size==-1:return None
                    check(0<=size<=16*1024*1024,'REDIS_SIZE_INVALID');data=stream.read(size)
                    check(len(data)==size and stream.read(2)==b'\r\n','REDIS_TRUNCATED');return data
                if kind==b'*':return [read() for _ in range(int(line))]
                raise RuntimeError('REDIS_ERROR_OR_INVALID_REPLY')
            return read()


def send(port,sid,text,stream,task=None):
    message={'role':'ROLE_USER','parts':[{'kind':'text','text':text}],'messageId':str(uuid.uuid4()),'contextId':sid}
    if task:message['taskId']=task
    body={'jsonrpc':'2.0','id':str(uuid.uuid4()),'method':'SendStreamingMessage' if stream else 'SendMessage',
          'params':{'message':message,'configuration':{'returnImmediately':False}}}
    req=urllib.request.Request(f'http://127.0.0.1:{port}/a2a/',data=json.dumps(body).encode(),headers={'Content-Type':'application/json'})
    with urllib.request.urlopen(req,timeout=100) as response:
        check(response.status==200,'HTTP_STATUS');raw=response.read().decode('utf-8')
    frames=[json.loads(line[5:].strip()) for line in raw.splitlines() if line.startswith('data:') and line[5:].strip()!='[DONE]'] if stream else [json.loads(raw)]
    check(bool(frames),'EMPTY_HTTP_RESPONSE')
    check(all('error' not in item for item in frames),'A2A_PROTOCOL_ERROR')
    return raw,frames


def failure_descriptor(task):
    """Read the actual encoded A2A extension; validation belongs to assert_descriptor."""
    return (((task.get('status') or {}).get('message') or {}).get('metadata') or {}).get('openjiuwen.error')


def assert_descriptor(task, expected):
    """Assert the complete production A2aErrorMetadata.encode contract, not a code echo."""
    value = failure_descriptor(task)
    check(isinstance(value, dict), 'DESCRIPTOR_MISSING_OR_SHAPE')
    check(value.get('schemaVersion') == '1' and type(value.get('schemaVersion')) is str, 'DESCRIPTOR_SCHEMA')
    check(type(value.get('code')) is str and bool(value['code'].strip()), 'DESCRIPTOR_CODE_TYPE')
    check(type(value.get('retryable')) is bool, 'DESCRIPTOR_RETRYABLE_TYPE')
    if 'numericCode' in value:
        check(type(value['numericCode']) is int and -(2**31) <= value['numericCode'] < 2**31,
              'DESCRIPTOR_NUMERIC_TYPE')
    check(set(value) <= {'schemaVersion', 'code', 'numericCode', 'retryable'}, 'DESCRIPTOR_UNEXPECTED_FIELD')
    check(value == expected, 'DESCRIPTOR_FIELDS_CHANGED')
    return dict(value)


def assert_no_descriptor(task):
    metadata = ((task.get('status') or {}).get('message') or {}).get('metadata') or {}
    check(isinstance(metadata, dict) and 'openjiuwen.error' not in metadata,
          'DESCRIPTOR_ON_NONFAILURE')


def assert_owned_task(task, task_id, state):
    check(isinstance(task, dict) and task.get('id') == task_id, 'OWNED_TASK_ID_CHANGED')
    check(task_state(task) == state, 'OWNED_TASK_TERMINAL_CHANGED')


def failure_code(task):
    return (((task.get('status') or {}).get('message') or {}).get('metadata') or {}).get('openjiuwen.error',{}).get('code')


def task_updates(frames):
    updates=[]
    for item in frames:
        value=item.get('result',{});value=value.get('task',value.get('statusUpdate',value))
        if value.get('status') and (value.get('id') or value.get('taskId')):
            updates.append({'id':value.get('id') or value['taskId'],'status':value['status']})
    return updates


def http_failure(frames,task_id,code,expected=None):
    terminal=[value for value in task_updates(frames) if task_state(value) in ('failed','completed','canceled')]
    check(len(terminal)==1 and task_state(terminal[0])=='failed','HTTP_TERMINAL_NOT_SINGLE_FAILURE')
    check(terminal[0]['id']==task_id,'HTTP_TASK_ID_CHANGED')
    check(failure_code(terminal[0])==code,'HTTP_FAILURE_CODE_LOST')
    return assert_descriptor(terminal[0], expected if expected is not None else
                             {'schemaVersion':'1','code':code,'retryable':False})


def refusal_state(before,after,permit_before,permit_after,mode):
    check(permit_before==permit_after,'PERMIT_CHANGED_ON_REFUSAL')
    check(before.get('pendingCapture') and after.get('pendingCapture')==before['pendingCapture'],'PENDING_CAPTURE_STATE_CHANGED')
    if mode in ('binding','snapshot'):
        check(before.get('corePending') is True and after.get('corePending') is True
              and before.get('corePendingData') and after.get('corePendingData')==before['corePendingData'],'ORIGINAL_CORE_STATE_CHANGED')


def await_events(path,sid,count):
    deadline=time.monotonic()+10
    while True:
        events=outbox(path,sid)
        check(len(events)<=count,'EXTRA_INPUT_SETTLEMENT')
        if len(events)==count:return events
        check(time.monotonic()<deadline,'INPUT_SETTLEMENT_TIMEOUT');time.sleep(.02)


def await_pending(port,task):
    deadline=time.monotonic()+10
    while True:
        value=request(f'http://127.0.0.1:{port}/owned/state?task={task}')
        check(task_state(value['task'])=='input-required','NO_ORIGINAL_WAITING_TASK')
        if value.get('corePending') is True and value.get('pendingCapture'):return value
        check(time.monotonic()<deadline,'ORIGINAL_CHECKPOINT_TIMEOUT');time.sleep(.02)


def verdict(task,events,rows,code):
    check(task_state(task)=='failed','FALSE_COMPLETED_OR_NONFAILED_TASK')
    check(failure_code(task)==code,'TASK_FAILURE_CODE_LOST')
    assert_descriptor(task, {'schemaVersion':'1','code':code,'retryable':False})
    check(len(events)==2 and events[0].get('event_type')=='TURN_WAITING_USER' and events[1].get('event_type')=='TURN_FAILED','INPUT_SETTLEMENT_COUNT_OR_STATE')
    check(len({event.get('event_id') for event in events})==2,'EVENT_ID_REUSED')
    check(events[0]==rows[0],'WAITING_FACT_CHANGED')
    check(all(type(event.get('sequence')) is int and event['sequence']>0 and event.get('turn_id') for event in events),'INPUT_IDENTITY_MISSING')
    check(events[1]['sequence']==events[0]['sequence']+1 and events[1]['turn_id']!=events[0]['turn_id'],'INPUT_IDENTITY_REUSED')
    check(not any(row.get('event') in ('BODY_ENTER','BODY_RETURN') for row in rows[1:]),'BODY_REENTERED')
    for event in events:
        projection=event.get('safe_projection')
        check(isinstance(projection,dict),'PROJECTION_MISSING')
        check(not (projection.get('business_result') or {}).get('operations'),'FORGED_BUSINESS_OPERATION')


class OwnedRedis:
    def __init__(self,root,exe):
        self.port=free_port();self.process=None;self.log=(root/'redis.log').open('wb')
        try:
            directory=root/'redis';directory.mkdir()
            self.process=subprocess.Popen([str(exe),'--bind','127.0.0.1','--port',str(self.port),'--dir',str(directory),'--save','',
                '--appendonly','yes','--appendfsync','always'],stdout=self.log,stderr=subprocess.STDOUT)
            deadline=time.monotonic()+15
            while time.monotonic()<deadline:
                check(self.process.poll() is None,'OWNED_REDIS_EXITED')
                try:
                    if redis(self.port,'PING')=='PONG':
                        check(b'process_id:'+str(self.process.pid).encode() in redis(self.port,'INFO','server').splitlines(),'REDIS_PID_MISMATCH')
                        check(redis(self.port,'CONFIG','GET','appendfsync')==[b'appendfsync',b'always'],'AOF_MODE')
                        check(redis(self.port,'CONFIG','GET','appendonly')==[b'appendonly',b'yes'],'AOF_MODE');return
                except OSError:pass
                time.sleep(.02)
            raise TimeoutError('OWNED_REDIS_READY')
        except BaseException:
            self.close(root)
            raise
    def close(self,root):
        try:
            if self.process is not None:
                if self.process.poll() is None:self.process.terminate()
                try:self.process.wait(timeout=10)
                except subprocess.TimeoutExpired:self.process.kill();self.process.wait(timeout=10)
        finally:
            self.log.close()
            (root/'redis.exit.json').write_text(json.dumps({'pid':self.process.pid if self.process else None,'actual_exit':self.process.returncode if self.process else None}),encoding='utf-8')


def run_case(args,name,argfile):
    mode,leg=name.rsplit('-',1); stream=leg=='stream';root=args.evidence/name;root.mkdir()
    result={'name':name,'complete':False};node=None;server=None
    def save():(root/'summary.json').write_text(json.dumps(result,indent=2),encoding='utf-8')
    try:
        server=OwnedRedis(root,args.redis);port=free_port();sid='money-http-'+uuid.uuid4().hex[:12]
        node=Node(root,'leaf',1,port,port,server.port,argfile,args.module,args.java,
                  money_enabled=mode not in ('off','model-error','core-error','model-retry','model-raw','model-untyped','model-partial-empty','model-partial-skipped','model-partial-recovered'),
                  money_http=True,model_failure=mode in ('model-error','model-money-error'),core_failure=mode=='core-error',
                  model_scenario=mode.removeprefix('model-') if mode in
                  ('model-retry','model-raw','model-untyped','model-partial-empty','model-partial-skipped','model-partial-recovered') else None)
        result['ready']=node.await_ready()
        raw,frames=send(port,sid,'向张三转账100元',stream);(root/'turn1.txt').write_text(raw,encoding='utf-8')
        # Query Task result or final streaming status identifies the real original Task.
        candidates=task_updates(frames)
        check(bool(candidates),'NO_ORIGINAL_TASK');task=candidates[-1];task_id=task['id']
        if mode in ('model-error','model-money-error','core-error','model-retry','model-raw','model-untyped','model-partial-empty','model-partial-skipped','model-partial-recovered'):
            expected={'schemaVersion':'1','code':'MODEL_CALL_FAILED','numericCode':181001,'retryable':False}
            if mode=='model-untyped':expected={'schemaVersion':'1','code':'AGENT_EXECUTION_FAILED','retryable':False}
            after=request(f'http://127.0.0.1:{port}/owned/state?task={task_id}')
            successful=mode in ('model-retry','model-raw','model-partial-recovered')
            assert_owned_task(after['task'],task_id,'completed' if successful else 'failed')
            if successful:
                terminal=[value for value in candidates if task_state(value) in ('failed','completed','canceled')]
                check(len(terminal)==1 and task_state(terminal[0])=='completed','MODEL_RECOVERY_NOT_SINGLE_SUCCESS')
                for value in [*candidates,after['task']]:assert_no_descriptor(value)
            else:
                result['httpDescriptor']=http_failure(frames,task_id,expected['code'],expected)
                result['ownedDescriptor']=assert_descriptor(after['task'],expected)
            events=await_events(root/'leaf/outbox.db',sid,1)
            check(events[0]['event_type']==('TURN_COMPLETED' if successful else 'TURN_FAILED'),'MODEL_TERMINAL_NOT_SETTLED')
            check(not (events[0]['safe_projection'].get('business_result') or {}).get('operations'),
                  'MODEL_FAULT_FORGED_BUSINESS_OPERATION')
            check(redis(server.port,'KEYS','bank:money-execution:v1:*')==[],'MODEL_FAULT_CREATED_PERMIT')
            body=root/'body.jsonl'
            records=[json.loads(line) for line in body.read_text(encoding='utf-8').splitlines()] if body.exists() else []
            check(not any(row.get('event') in ('BODY_ENTER','BODY_RETURN') for row in records),'MODEL_FAULT_ENTERED_BODY')
            if mode in ('model-retry','model-raw'):
                check([row.get('attempt') for row in records if row.get('event')=='MODEL_ATTEMPT']==
                      ([1,2] if mode=='model-retry' else [1]),'REAL_MODEL_ATTEMPTS_NOT_PROVEN')
            if mode in ('model-partial-empty','model-partial-skipped','model-partial-recovered'):
                check(sum(row.get('event')=='MODEL_PARTIAL' for row in records)==1,'PARTIAL_RESPONSE_NOT_PROVEN')
                check([(row.get('attempt'),row.get('method')) for row in records if row.get('event')=='MODEL_ATTEMPT']==
                      ([(1,'stream')] if mode=='model-partial-skipped' else [(1,'stream'),(2,'stream'),(3,'invoke')]),
                      'PARTIAL_RETRY_ATTEMPTS_NOT_PROVEN')
                check(sum(row.get('event')=='MODEL_SKIPPED' for row in records)==
                      (1 if mode=='model-partial-skipped' else 0),'SKIPPED_RETRY_NOT_PROVEN')
                check(sum(row.get('event')=='MODEL_FALLBACK_EMPTY' for row in records)==
                      (1 if mode=='model-partial-empty' else 0),'EMPTY_FALLBACK_NOT_PROVEN')
            result.update(sid=sid,task=task_id,task_after=after['task'],events=events,body=records,complete=True)
            return result
        for update in candidates:assert_no_descriptor(update)
        before=await_pending(port,task_id)
        assert_no_descriptor(before['task'])
        carrier=before.get('pendingCapture');check(isinstance(carrier,dict),'NO_ORIGINAL_CAPTURE');operation=carrier['capture']['registry']['operations'][0]
        check(operation.get('confirmationDecision') is None,'PREDECIDED_CAPTURE');check(operation['toolCallId']=='joint-transfer-call','ORIGINAL_CALL_CHANGED')
        keys=redis(server.port,'KEYS','bank:money-execution:v1:*');check(len(keys)==(0 if mode=='off' else 1),'PERMIT_COUNT')
        key=None;permit=None
        if keys:
            key=keys[0].decode();permit=json.loads(redis(server.port,'GET',key));check(permit['state']=='PREPARED','NO_REAL_PREPARED')
            binding=json.loads(permit['binding']);check(binding[2:7]==[sid,task_id,operation['toolCallId'],operation['operationId'],operation['attempt']],'PERMIT_BINDING_MISMATCH')
        (root/'identities.json').write_text(json.dumps({'rootTask':task_id,'leafTask':task_id}),encoding='utf-8')
        initial=await_events(root/'leaf/outbox.db',sid,1);check(initial[0]['event_type']=='TURN_WAITING_USER','NO_WAITING_FACT')
        result.update(sid=sid,task=task_id,operation=operation,permit_before=permit)
        if mode in ('consume','binding','snapshot'):request(f'http://127.0.0.1:{port}/owned/money-fault',{'task':task_id,'mode':mode})
        baseline=request(f'http://127.0.0.1:{port}/owned/state?task={task_id}')
        permit_baseline=json.loads(redis(server.port,'GET',key)) if key else None
        result.update(persistence_baseline=baseline,permit_baseline=permit_baseline)
        raw,frames=send(port,sid,'取消' if mode=='cancel' else '确认',stream,task_id);(root/'turn2.txt').write_text(raw,encoding='utf-8')
        after=request(f'http://127.0.0.1:{port}/owned/state?task={task_id}')
        assert_owned_task(after['task'],task_id,'failed' if mode in ('consume','binding','snapshot') else 'completed')
        events=await_events(root/'leaf/outbox.db',sid,2)
        body=[json.loads(line) for line in (root/'body.jsonl').read_text(encoding='utf-8').splitlines()] if (root/'body.jsonl').exists() else []
        result.update(persistence_after=after,task_after=after['task'],events=events,body=body,permit_after=json.loads(redis(server.port,'GET',key)) if key else None)
        if mode in ('consume','binding','snapshot'):
            code='BANK_MONEY_EXECUTION_UNCERTAIN' if mode=='consume' else 'BANK_MONEY_CAPTURE_REQUIRED'
            verdict(after['task'],events,[initial[0],*body],code)
            result['httpDescriptor']=http_failure(frames,task_id,code)
            result['ownedDescriptor']=assert_descriptor(after['task'],result['httpDescriptor'])
            refusal_state(baseline,after,permit_baseline,result['permit_after'],mode)
        else:
            assert_no_descriptor(after['task'])
            for update in task_updates(frames):assert_no_descriptor(update)
            check(task_state(after['task'])=='completed','NORMAL_NOT_COMPLETED');check(len(events)==2 and events[0]==initial[0] and events[1]['event_type']=='TURN_COMPLETED','NORMAL_SETTLEMENT')
            check(sum(row.get('event')=='BODY_ENTER' for row in body)==(0 if mode=='cancel' else 1),'ORIGINAL_BODY_COUNT')
            final_operation=business_operation(events[1]['safe_projection'],'cancel' if mode=='cancel' else 'confirm')
            check(final_operation['operation_id']==operation['operationId'] and final_operation['attempt']==operation['attempt'],'FINAL_OPERATION_CHANGED')
            if mode=='off':check(redis(server.port,'KEYS','bank:money-execution:v1:*')==[],'OFF_ALLOCATED_LEDGER')
            else:check(result['permit_after']['state']==('CANCELLED' if mode=='cancel' else 'CONSUMED'),'FINAL_PERMIT_STATE')
        result['complete']=True
    except BaseException as failure:
        result['failure_type']=type(failure).__name__;result['failure']=str(failure);raise
    finally:
        try:save()
        finally:
            try:
                if node:node.stop()
            finally:
                if server:server.close(root)
    return result


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    for name in ['module','evidence','java','redis']:parser.add_argument('--'+name,type=Path,required=True)
    parser.add_argument('--case',default='all',choices=['all','model-all','off-query','off-stream','confirm-query','confirm-stream','cancel-query','cancel-stream','consume-query','consume-stream','binding-query','binding-stream','snapshot-query','snapshot-stream','core-error-query','core-error-stream','model-error-query','model-error-stream','model-money-error-query','model-money-error-stream','model-retry-query','model-retry-stream','model-raw-query','model-raw-stream','model-untyped-query','model-untyped-stream','model-partial-empty-stream','model-partial-skipped-stream','model-partial-recovered-stream'])
    args=parser.parse_args();args.module=args.module.resolve();args.evidence=args.evidence.resolve();args.evidence.mkdir(parents=True,exist_ok=False)
    report=ET.parse(args.module/'target/surefire-reports/TEST-com.bankdemo.jiuwen.result.BankConfirmationRecoveryProcessTest.xml').getroot()
    props={p.get('name'):p.get('value') for p in report.find('properties')};cp=props.get('surefire.test.class.path') or props.get('java.class.path')
    check(bool(cp) and all(Path(p).exists() for p in cp.split(os.pathsep)),'CLASSPATH_MISSING')
    fixture=args.module/'src/test/java/bankjoint/testsupport/BankJointRecoveryProcess.java'
    compiled=args.evidence.resolve()/'fixture-classes';compiled.mkdir()
    compile_args=args.evidence.resolve()/'javac.args'
    quoted=lambda value:'"'+str(value).replace(chr(92),'/')+'"'
    compile_args.write_text('-parameters\n-encoding\nUTF-8\n-cp\n'+quoted(cp)+'\n-d\n'+quoted(compiled)+'\n'+quoted(fixture)+'\n',encoding='utf-8')
    with (args.evidence/'fixture-compile.log').open('wb') as log:
        compiled_process=subprocess.run([str(args.java.with_name('javac.exe')),'@'+str(compile_args)],stdout=log,stderr=subprocess.STDOUT)
    (args.evidence/'fixture-compile.exit.json').write_text(json.dumps({'actual_exit':compiled_process.returncode}),encoding='utf-8')
    check(compiled_process.returncode==0,'FRESH_FIXTURE_COMPILE_FAILED')
    cp=str(compiled)+os.pathsep+cp
    argfile=args.evidence.resolve()/'java.args';argfile.write_text('-cp\n"'+cp.replace(chr(92),'/')+'"\n',encoding='utf-8')
    sources=[Path(__file__),Path(__file__).with_name('jiuwen_money_http_test.py'),Path(__file__).with_name('jiuwen_confirmation_permit_recovery.py'),Path(__file__).with_name('jiuwen_confirmation_joint_recovery.py'),args.module/'pom.xml',*list((args.module/'src/main/resources').rglob('*')),*args.module.glob('src/main/java/com/bankdemo/jiuwen/result/*.java'),args.module/'src/test/java/bankjoint/testsupport/BankJointRecoveryProcess.java']
    artifacts=[Path(p) for p in cp.split(os.pathsep) if p.endswith('.jar')]+[p for p in (args.module/'target/classes').rglob('*') if p.is_file()]+list((args.module/'target/test-classes/bankjoint').rglob('*.class'))+list(compiled.rglob('*.class'))
    fingerprint=lambda:{str(p.resolve()):hashlib.sha256(p.read_bytes()).hexdigest() if p.is_file() else None for p in sources+artifacts}
    before=fingerprint();summary={'complete':False,'before':before,'cases':{}}
    try:
        names=['off-query','off-stream','confirm-query','confirm-stream','cancel-query','cancel-stream','consume-query','consume-stream','binding-query','binding-stream','snapshot-query','snapshot-stream','core-error-query','core-error-stream'] if args.case=='all' else [args.case]
        if args.case=='model-all':
            names=[mode+'-'+leg for mode in ('model-error','model-money-error','model-retry','model-raw','model-untyped') for leg in ('query','stream')]
            names+=['model-partial-empty-stream','model-partial-skipped-stream','model-partial-recovered-stream']
        for name in names:
            summary['active_case']=name;summary['cases'][name]=run_case(args,name,argfile);print('PASS '+name,flush=True)
        check(fingerprint()==before,'SOURCE_OR_DEPENDENCY_DRIFT');summary['complete']=True
    finally:
        summary['after']=fingerprint()
        if summary['after']!=before:summary['complete']=False;summary['source_drift']=True
        (args.evidence/'summary.json').write_text(json.dumps(summary,indent=2),encoding='utf-8')

if __name__=='__main__':main()
