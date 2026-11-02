"""Real HTTP A2A, original rails and durable same-pending recovery; no native UI sign-off."""
from contextlib import closing
import argparse
import hashlib
import json
import os
from pathlib import Path
import socket
import sqlite3
import subprocess
import time
import urllib.request
import uuid
import xml.etree.ElementTree as ET

from jiuwen_confirmation_permit_fault_matrix import Case
from shutil import rmtree as shutil_rmtree
from jiuwen_confirmation_permit_recovery import check, redis_command


def free_port():
    with socket.socket() as s:
        s.bind(("127.0.0.1",0))
        return s.getsockname()[1]


def request(url, body=None):
    data=None if body is None else json.dumps(body).encode()
    req=urllib.request.Request(url,data=data,headers={"Content-Type":"application/json"})
    with urllib.request.urlopen(req,timeout=100) as response:
        check(response.status==200,"HTTP status is not 200")
        result=json.load(response)
    check(isinstance(result,dict),"HTTP result is not an object")
    return result


def turn(port,sid,text,task=None,evidence=None):
    message={"role":"ROLE_USER","parts":[{"kind":"text","text":text}],"messageId":str(uuid.uuid4()),"contextId":sid}
    if task is not None: message["taskId"]=task
    result=request(f"http://127.0.0.1:{port}/a2a/",{"jsonrpc":"2.0","id":str(uuid.uuid4()),
        "method":"SendMessage","params":{"message":message,"configuration":{"returnImmediately":False}}})
    if evidence is not None: evidence.write_text(json.dumps(result,indent=2),encoding="utf-8")
    check("error" not in result,"A2A error: "+str(result.get("error")))
    value=result.get("result")
    if isinstance(value,dict) and isinstance(value.get("task"),dict): value=value["task"]
    check(isinstance(value,dict) and isinstance(value.get("id"),str) and isinstance(value.get("status"),dict),
          "response does not contain a real SDK Task")
    return value


def task_state(task):
    value=task["status"]["state"]
    value={"TASK_STATE_INPUT_REQUIRED":"input-required","TASK_STATE_COMPLETED":"completed",
           "TASK_STATE_FAILED":"failed","TASK_STATE_CANCELED":"canceled",
           "TASK_STATE_WORKING":"working","TASK_STATE_SUBMITTED":"submitted"}.get(value,value)
    check(value in ("input-required","completed","failed","canceled","working","submitted"),"unknown SDK state: "+str(value))
    return value


def outbox(path,sid):
    check(path.exists(),"root Outbox missing")
    with closing(sqlite3.connect(path.resolve().as_uri()+"?mode=ro",uri=True)) as db:
        rows=db.execute("SELECT event_json FROM session_event_outbox WHERE session_id=? ORDER BY sequence_no",(sid,)).fetchall()
    return [json.loads(row[0]) for row in rows]


def checkpoint_rows(path):
    check(path.is_file(),'Core checkpoint evidence missing')
    with closing(sqlite3.connect(path.resolve().as_uri()+'?mode=ro',uri=True)) as db:
        rows=db.execute('SELECT k,v,value_kind,expires_at FROM checkpointer_kv_store ORDER BY k').fetchall()
    check(bool(rows),'Core checkpoint evidence empty')
    return [{'key_sha256':hashlib.sha256(key.encode()).hexdigest(),
             'value_sha256':hashlib.sha256(value).hexdigest(),'value_kind':kind,'expires_at':expires}
            for key,value,kind,expires in rows]


def missing_task_error(wire):
    error=wire.get('error') if isinstance(wire,dict) else None
    check(isinstance(error,dict) and type(error.get('code')) is int and error['code']==-32001
          and 'result' not in wire,'expected exact TASK_NOT_FOUND without success result')


def missing_task_effects(before,leaf_before,after,leaf_after,events,rows,body):
    check(isinstance(before.get('task'),dict) and bool(before['task'].get('id'))
          and isinstance(before.get('shadow'),dict) and bool(before['shadow']), 'original root evidence missing')
    check(isinstance(leaf_before.get('task'),dict) and bool(leaf_before['task'].get('id'))
          and leaf_before.get('corePending') is True,'original leaf pending evidence missing')
    check('task' in after and after['task'] is None and after.get('shadow')==before['shadow'],
          'missing root Task was recreated or its original shadow changed')
    check(leaf_after==leaf_before,'rejected input changed the original leaf pending')
    check(len(events)==1 and events[0].get('event_type')=='TURN_WAITING_USER'
          and rows==events,'original waiting fact changed or an extra settlement appeared')
    check(bool(body) and all(isinstance(item,dict) and item.get('event')=='CAPTURE_SNAPSHOT'
          and item.get('restoredProcess') is False for item in body),
          'rejected input entered body, made a decision, restored capture, or lacks original evidence')


def missing_whole_redis_effects(before,leaf_before,after,leaf_after,events,rows,body,core_after):
 """Whole-Redis loss: every Redis-side identity is gone and a rejected resume
 must not mint events, re-enter the body or touch the surviving checkpoints."""
 check(before.get('task') is not None and before.get('shadow') is not None,'fixture lacks the original root identity')
 check(after.get('task') is None and after.get('shadow') is None,'root Redis identity survived the wipe')
 check(leaf_after.get('task') is None,'leaf Task survived the wipe')
 check(rows==list(events),'rejected attempts minted outbox settlements')
 check(rows and all(row['event_type']=='TURN_WAITING_USER' for row in rows),'original waiting evidence changed')
 check(not [x for x in body if x.get('event') in ('BODY_ENTER','BODY_RETURN','CONFIRMATION')],
       'rejected attempts touched the bank body')
 check(bool(core_after) and core_after,'core checkpoint evidence missing after rejections')


def business_operation(projection,decision):
    check(projection.get('business_result_state')=='AVAILABLE','verified business projection missing')
    body=projection.get('business_result')
    check(isinstance(body,dict) and body.get('scope')=='DEMO','business scope missing')
    operations=body.get('operations')
    check(isinstance(operations,list) and len(operations)==1,'expected exactly one real transfer operation')
    op=operations[0]
    expected=('COMPLETED','COMPLETED','TOOL_STATUS','CONFIRMED') if decision=='confirm' else ('CANCELLED','CANCELLED','CONFIRMATION_STATUS','CANCELLED')
    check(tuple(op.get(k) for k in ('outcome','result_code','code_source','confirmation_decision'))==expected,
          'business outcome/source/decision tuple mismatch')
    check(op.get('tool_name')=='execute_transfer' and op.get('tool_call_id')=='joint-transfer-call', 'wrong bank tool identity')
    check(isinstance(op.get('operation_id'),str) and bool(op['operation_id']) and type(op.get('attempt')) is int and op['attempt']>0,
          'missing operation/attempt identity')
    if decision=='cancel': check('receipt_kind' not in op and 'receipt' not in op,'cancellation forged a success receipt')
    else: check(op.get('receipt_kind')=='DEMO_SIMULATION_RESULT' and bool(op.get('receipt')),'missing DEMO result receipt')
    if 'confirmation_wait_ms' in op: check(type(op['confirmation_wait_ms']) is int and op['confirmation_wait_ms']>0,'fabricated waiting time')
    return op


class Node:
    def __init__(self,root,role,stage,port,leaf_port,redis_port,argfile,module,java,force_in_memory=False,money_enabled=False,money_http=False,money_crash=None,model_failure=False,core_failure=False,model_scenario=None,origin_observation=False,recovery_inspection=False,root_crash=None,resume_recovery=False,root_admission_barrier=False,root_money_read_port=None,money_write_port=None,root_settlement_pause=None,strict_delivery=False):
        check(root_crash in (None,"before-append","after-append","after-rearm"),"unknown Root fault point")
        check(not (root_crash or resume_recovery or root_admission_barrier) or role=="root","Root fault controls on leaf")
        check(root_money_read_port is None or role=='root' and recovery_inspection
              and type(root_money_read_port) is int and 0<root_money_read_port<65536,'owned Root money read route')
        check(money_write_port is None or role=='leaf' and money_enabled
              and type(money_write_port) is int and 0<money_write_port<65536,'owned leaf money write route')
        check(root_settlement_pause is None or role=="root" and root_crash is None and root_settlement_pause in ("before-append","after-append"),"owned settlement pause point")
        self.root,self.role,self.stage=root,role,stage
        self.ready=root/f"{role}-{stage}-ready.json"
        workspace=root/role
        workspace.mkdir(exist_ok=True)
        check(type(strict_delivery) is bool,"strict delivery flag must be boolean")
        settings=dict(strictDelivery=strict_delivery,rootAdmissionBarrier=root_admission_barrier,rootCrashPoint=root_crash,resumeRecovery=resume_recovery,recoveryInspection=recovery_inspection,leafCheckpoint=str(root/'leaf/core.db'),originObservation=origin_observation,modelScenario=model_scenario,coreFailure=core_failure,modelFailure=model_failure,moneyCrash=money_crash,moneyHttp=money_http,moneyEnabled=money_enabled,role=role,port=port,leafPort=leaf_port,redisPort=redis_port,restored=stage>=2,forceInMemory=force_in_memory,
            workspace=str(workspace),checkpoint=str(workspace/'core.db'),outbox=str(workspace/'outbox.db'),
            ready=str(self.ready),identities=str(root/'identities.json'),counter=str(root/'body.jsonl'))
        if root_money_read_port is not None:settings['rootMoneyReadPort']=root_money_read_port
        if money_write_port is not None:settings['moneyWritePort']=money_write_port
        if root_settlement_pause is not None:settings['rootSettlementPause']=root_settlement_pause
        config=root/f"{role}-{stage}-config.json"
        config.write_text(json.dumps(settings),encoding="utf-8")
        self.log=(root/f"{role}-{stage}.log").open("wb")
        self.started=time.monotonic()
        try:
            self.process=subprocess.Popen([str(java),"@"+str(argfile),"bankjoint.testsupport.BankJointRecoveryProcess",str(config)],
                cwd=module,stdout=self.log,stderr=subprocess.STDOUT)
        except BaseException:
            self.log.close()
            raise

    def await_ready(self):
        deadline=time.monotonic()+70
        while time.monotonic()<deadline:
            check(self.process.poll() is None,f"{self.role} stage{self.stage} exited before ready")
            if self.ready.exists():
                try: value=json.loads(self.ready.read_text(encoding="utf-8"))
                except PermissionError:
                    time.sleep(.02)
                    continue
                check(value["pid"]==self.process.pid,"server readiness PID mismatch")
                check("PersistenceCheckpointer" in value["checkpoint"],"Core checkpoint is not persistent")
                if value.get('strictDelivery'):
                    check(value.get('deliveryProfile')=='ROOT' and 'TerminalDeliveryTaskStore' in value['taskStore'],"SDK strict store/profile not active")
                else:
                    check("WriteThrottlingTaskStore" in value["taskStore"],"SDK store is not the deployment Redis chain")
                return value
            time.sleep(.05)
        raise TimeoutError(f"{self.role} stage{self.stage} readiness")

    def stop(self):
        was_alive=self.process.poll() is None
        forced=False
        error=None
        try:
            if was_alive:
                self.process.terminate()
                try:self.process.wait(timeout=15)
                except subprocess.TimeoutExpired:
                    forced=True
                    self.process.kill()
                    self.process.wait(timeout=10)
        except BaseException as failure:
            error=failure
        finally:
            self.log.close()
            (self.root/f"{self.role}-{self.stage}.exit.json").write_text(json.dumps(dict(
                actual_exit=self.process.returncode,owned_stop=was_alive,cleanup_forced=forced,
                cleanup_error=type(error).__name__ if error else None,seconds=time.monotonic()-self.started)),encoding="utf-8")
        if error:raise error


def stop_nodes(nodes):
    errors=[]
    for node in nodes:
        try:node.stop()
        except BaseException as failure:errors.append(type(failure).__name__)
    if errors:raise RuntimeError('OWNED_JVM_CLEANUP_FAILED: '+','.join(errors))


def scenario(case,decision,argfile,module,java):
    nodes=[]
    sid="joint-"+decision+"-"+uuid.uuid4().hex[:10]
    root_port,leaf_port=free_port(),free_port()
    summary={"decision":decision,"sid":sid,"complete":False}
    summary_path=case.root/'joint-summary.json'
    def save(): summary_path.write_text(json.dumps(summary,indent=2),encoding="utf-8")
    def start(stage):
        for role,port in (("leaf",leaf_port),("root",root_port)):
            node=Node(case.root,role,stage,port,leaf_port,case.port,argfile,module,java,case.force_in_memory)
            nodes.append(node)
            summary[f"{role}_stage{stage}"]=node.await_ready()
    try:
        start(1)
        first=turn(root_port,sid,"向张三转账100元",evidence=case.root/'first-wire.json')
        summary["first_task"]=first
        check(task_state(first)=="input-required","original first input did not reach confirmation wait")
        root_task=first['id']
        before=request(f"http://127.0.0.1:{root_port}/owned/state?task={root_task}")
        (case.root/'root-before.json').write_text(json.dumps(before,indent=2),encoding="utf-8")
        batch=before['shadow']['metadata']['_remote_batch']
        members=batch['members']
        check(len(members)==1,"expected one original remote member")
        member=members[0]
        leaf_task=member['remoteTaskId']
        ids=dict(rootTask=root_task,leafTask=leaf_task,batchId=batch['batchId'],toolCallId=member['toolCallId'])
        (case.root/'identities.json').write_text(json.dumps(ids),encoding="utf-8")
        leaf_before=request(f"http://127.0.0.1:{leaf_port}/owned/state?task={leaf_task}")
        (case.root/'leaf-before.json').write_text(json.dumps(leaf_before,indent=2),encoding="utf-8")
        check(before.get('corePending') is True and leaf_before.get('corePending') is True,"original Core pending not durable")
        check(task_state(leaf_before['task'])=='input-required',"leaf Task not pending")
        events=outbox(case.root/'root/outbox.db',sid)
        check(len(events)==1 and events[0]['event_type']=='TURN_WAITING_USER',"first root waiting event missing")
        summary['identities']=ids
        save()
        stop_nodes(nodes)
        nodes.clear()
        if case.missing_root_task or case.missing_whole_redis:
            core_before={role:checkpoint_rows(case.root/role/'core.db') for role in ('root','leaf')}
            summary['core_before']=core_before
            task_key='a2a:task:'+root_task
            deleted=redis_command(case.port,'DEL',task_key)
            absent=redis_command(case.port,'EXISTS',task_key)
            summary['task_payload_fault']={'task':root_task,'deleted':deleted.decode(),'exists':absent.decode()}
            save()
            check(deleted==b':1\r\n' and absent==b':0\r\n','owned original Task deletion did not take effect')
        check(redis_command(case.port,'SAVE').startswith(b'+OK'),"Redis save failed")
        case.stop_redis()
        if case.missing_whole_redis:
            for entry in case.redis_dir.iterdir():
                (entry.unlink() if entry.is_file() else shutil_rmtree(entry))
            summary['whole_redis_wipe']={'dir':str(case.redis_dir),'entriesLeft':[q.name for q in case.redis_dir.iterdir()]}
            save()
            check(not any(case.redis_dir.iterdir()),'owned Redis directory wipe did not take effect')
        case.start()
        start(2)
        restored=request(f"http://127.0.0.1:{root_port}/owned/state?task={root_task}")
        restored_leaf=request(f"http://127.0.0.1:{leaf_port}/owned/state?task={leaf_task}")
        if case.missing_whole_redis:
            check(restored.get('task') is None and restored.get('shadow') is None
                  and restored_leaf.get('task') is None,'whole-Redis wipe left recoverable identity')
            wires=[]
            for attempt in (1,2):
                wire_path=case.root/f'missing-redis-wire-{attempt}.json'
                try:turn(root_port,sid,'确认',root_task,wire_path)
                except AssertionError:pass  # Exact persisted wire is checked below; arbitrary failures never pass.
                wire=json.loads(wire_path.read_text(encoding='utf-8'))
                missing_task_error(wire)
                wires.append(wire)
            after=request(f"http://127.0.0.1:{root_port}/owned/state?task={root_task}")
            leaf_after=request(f"http://127.0.0.1:{leaf_port}/owned/state?task={leaf_task}")
            rows=outbox(case.root/'root/outbox.db',sid)
            body=[json.loads(x) for x in (case.root/'body.jsonl').read_text(encoding='utf-8').splitlines()]
            core_after={role:checkpoint_rows(case.root/role/'core.db') for role in ('root','leaf')}
            summary.update(rejections=wires,root_after=after,leaf_after=leaf_after,events=rows,body=body,core_after=core_after)
            save()
            missing_whole_redis_effects(before,leaf_before,after,leaf_after,events,rows,body,core_after)
            check(core_before==core_after,'rejected input changed the original Core checkpoint rows')
            summary['complete']=True
            save()
            return summary
        if case.missing_root_task:
            check(restored.get('task') is None and restored.get('shadow')==before['shadow']
                  and restored_leaf==leaf_before,'Task-loss injection altered other pending evidence')
            wires=[]
            for attempt in (1,2):
                wire_path=case.root/f'missing-task-wire-{attempt}.json'
                try:turn(root_port,sid,'确认',root_task,wire_path)
                except AssertionError:pass  # Exact persisted wire is checked below; arbitrary failures never pass.
                wire=json.loads(wire_path.read_text(encoding='utf-8'))
                missing_task_error(wire)
                wires.append(wire)
            after=request(f"http://127.0.0.1:{root_port}/owned/state?task={root_task}")
            leaf_after=request(f"http://127.0.0.1:{leaf_port}/owned/state?task={leaf_task}")
            rows=outbox(case.root/'root/outbox.db',sid)
            body=[json.loads(x) for x in (case.root/'body.jsonl').read_text(encoding='utf-8').splitlines()]
            core_after={role:checkpoint_rows(case.root/role/'core.db') for role in ('root','leaf')}
            summary.update(rejections=wires,root_after=after,leaf_after=leaf_after,events=rows,body=body,core_after=core_after)
            save()
            missing_task_effects(before,leaf_before,after,leaf_after,events,rows,body)
            check(core_before==core_after,'rejected input changed the original Core checkpoint rows')
            summary['complete']=True
            save()
            return summary
        check(restored==before and restored_leaf==leaf_before,"pending identity/checkpoint changed before resumed input")
        second=turn(root_port,sid,"确认" if decision=='confirm' else "取消",root_task,case.root/'second-wire.json')
        summary['second_task']=second
        check(second['id']==root_task and task_state(second)=='completed',"same SDK Task did not complete")
        rows=outbox(case.root/'root/outbox.db',sid)
        check(len(rows)==2 and rows[0]==events[0],"waiting event overwritten or extra settlements")
        check(rows[1]['event_type']=='TURN_COMPLETED',"business resolution changed runtime cancellation semantics")
        projection=rows[1]['safe_projection']
        operation=business_operation(projection,decision)
        summary['events']=rows
        body=[json.loads(x) for x in (case.root/'body.jsonl').read_text(encoding='utf-8').splitlines()]
        enters=[x for x in body if x['event']=='BODY_ENTER']
        returns=[x for x in body if x['event']=='BODY_RETURN']
        captures=[x for x in body if x['event']=='CAPTURE_SNAPSHOT']
        pending_ops=[op for x in captures if not x['restoredProcess'] for op in x['snapshot']['registry']['operations']
                     if op['toolCallId']=='joint-transfer-call']
        resumed_ops=[op for x in captures if x['restoredProcess'] for op in x['snapshot']['registry']['operations']
                     if op['toolCallId']=='joint-transfer-call']
        check(bool(pending_ops) and bool(resumed_ops),"actual pending/resume capture evidence missing")
        summary['pending_operation']=pending_ops[-1]
        summary['resumed_operation']=resumed_ops[-1]
        summary['body_mapping']=enters[0] if enters else None
        save()
        check(pending_ops[-1]['operationId']==resumed_ops[-1]['operationId'],"original pending operationId changed across restart")
        check(operation['operation_id']==pending_ops[-1]['operationId'] and operation['attempt']==pending_ops[-1]['attempt'],
              'signed operation identity differs from original pending registry')
        check(len(enters)==len(returns)==(1 if decision=='confirm' else 0),"actual bank body count mismatch")
        if decision=='confirm':
            mapping=enters[0]
            check(mapping['rootShadowExists'] and mapping['rootBatchId']==ids['batchId'],'body is not bound to the original root reservation')
            check(mapping['rootMember']['state']=='RUNNING' and mapping['rootMember']['remoteTaskId']==leaf_task
                  and mapping['rootMember']['toolCallId']==ids['toolCallId']
                  and mapping['rootMember']['dispatchOperationId']==member['dispatchOperationId'], 'wrong remote member execution admission')
        summary['complete']=True
        save()
        return summary
    except BaseException as failure:
        summary['failure_type']=type(failure).__name__
        summary['failure']=str(failure)
        raise
    finally:
        save()
        stop_nodes(nodes)


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--module',type=Path,required=True)
    parser.add_argument('--evidence',type=Path,required=True)
    parser.add_argument('--java',type=Path,required=True)
    parser.add_argument('--redis',type=Path,required=True)
    parser.add_argument('--case',choices=['confirm','cancel','all'],default='all')
    parser.add_argument('--force-in-memory',action='store_true',help='negative control; readiness must fail')
    parser.add_argument('--missing-root-task',action='store_true',help='delete only the owned root SDK Task payload before restart')
    parser.add_argument('--missing-whole-redis',action='store_true',help='wipe the owned Redis directory entirely before restart')
    args=parser.parse_args()
    if (args.missing_root_task or args.missing_whole_redis) and (args.case!='confirm' or args.force_in_memory):
        parser.error('loss scenarios require --case confirm and a persistent checkpoint')
    if args.missing_root_task and args.missing_whole_redis:
        parser.error('loss scenarios are mutually exclusive')
    root,module=args.evidence.resolve(),args.module.resolve()
    root.mkdir(parents=True,exist_ok=False)
    report=ET.parse(module/'target/surefire-reports/TEST-com.bankdemo.jiuwen.result.BankConfirmationRecoveryProcessTest.xml').getroot()
    props={p.get('name'):p.get('value') for p in report.find('properties')}
    cp=props.get('surefire.test.class.path') or props.get('java.class.path')
    check(bool(cp) and all(Path(p).exists() for p in cp.split(os.pathsep)),"compiled classpath unavailable")
    argfile=root/'java.args'
    argfile.write_text('-cp\n"'+cp.replace('\\','/')+'"\n',encoding='utf-8')
    sources=[Path(__file__).resolve(),Path(__file__).with_name('jiuwen_confirmation_joint_recovery_test.py').resolve(),
             module/'src/test/java/bankjoint/testsupport/BankJointRecoveryProcess.java',
             module/'src/main/java/com/bankdemo/jiuwen/result/BankCaptureBinding.java',
             module/'src/main/java/com/bankdemo/jiuwen/result/ObservedConfirmationRail.java']
    artifacts=list((module/'target/test-classes/bankjoint/testsupport').glob('*.class'))
    artifacts+=list((module/'target/classes/com/bankdemo/jiuwen/result').glob('*.class'))
    artifacts+=[Path(p) for p in cp.split(os.pathsep) if Path(p).suffix=='.jar']
    summary={"scope":"HTTP joint mechanism test, deterministic model/matcher; not immutable release/UI acceptance",'cases':{},'complete':False,
             'sha256':{str(p):hashlib.sha256(p.read_bytes()).hexdigest() for p in sources+artifacts}}
    def save_summary(): (root/'summary.json').write_text(json.dumps(summary,indent=2),encoding='utf-8')
    save_summary()
    for decision in (['confirm','cancel'] if args.case=='all' else [args.case]):
        case=Case(root/decision,module,args.java,args.redis,argfile)
        case.force_in_memory=args.force_in_memory
        case.missing_root_task=args.missing_root_task
        case.missing_whole_redis=args.missing_whole_redis
        try: summary['cases'][decision]=scenario(case,decision,argfile,module,args.java)
        finally: case.close()
        print('PASS '+decision,flush=True)
        save_summary()
    check(all(hashlib.sha256(Path(p).read_bytes()).hexdigest()==digest for p,digest in summary['sha256'].items()),'joint source/classes/dependencies changed')
    summary['complete']=True
    save_summary()


if __name__=='__main__':main()
