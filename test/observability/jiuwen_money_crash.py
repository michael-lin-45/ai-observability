"""Real consumed-before-body and body-return-before-ACK crash windows.

The fixture only observes and halts. Production policy decides every admission.
"""

import argparse
import hashlib
import json
import os
from pathlib import Path
import subprocess
import time
import urllib.request
import uuid
import xml.etree.ElementTree as ET

from jiuwen_confirmation_permit_recovery import check
from jiuwen_confirmation_joint_recovery import Node, free_port, request, task_state, outbox
from jiuwen_money_http import redis, send, task_updates, http_failure, failure_code, await_pending, await_events


def crash_verdict(mode, actual_exit, rows, expected_permit, durable_permit):
    check(mode in ('after-consume','after-body'),'INVALID_CRASH_MODE')
    check(actual_exit==(79 if mode=='after-consume' else 80),'NOT_REAL_REQUESTED_HALT')
    check(expected_permit==durable_permit and durable_permit.get('state')=='CONSUMED','CRASH_PERMIT_DRIFT')
    events=[row.get('event') for row in rows]
    check(events.count('BODY_ENTER')==(0 if mode=='after-consume' else 1),'CRASH_BODY_BOUNDARY')
    check(events.count('BODY_RETURN')==(0 if mode=='after-consume' else 1),'CRASH_RETURN_BOUNDARY')
    marker='CRASH_AFTER_CONSUME' if mode=='after-consume' else 'CRASH_AFTER_BODY'
    check(events.count(marker)==1 and events[-1]==marker,'CRASH_NOT_OBSERVED')
    if mode=='after-body':check(events.index('BODY_ENTER')<events.index('BODY_RETURN')<events.index(marker),'CRASH_ORDER')


def recovery_verdict(original_task, task, frames, before_rows, after_rows,
                     expected_permit, durable_permit, waiting, events):
    check(task.get('id')==original_task and task_state(task)=='failed','RESTORE_TASK_NOT_SAME_FAILURE')
    check(failure_code(task)=='BANK_MONEY_EXECUTION_UNCERTAIN','RESTORE_CODE_LOST')
    http_failure(frames,original_task,'BANK_MONEY_EXECUTION_UNCERTAIN')
    check(before_rows==after_rows,'BODY_OR_DECISION_REPLAYED')
    check(expected_permit==durable_permit and durable_permit.get('state')=='CONSUMED','RESTORE_PERMIT_DRIFT')
    check(len(events)==2 and events[0]==waiting and events[0].get('event_type')=='TURN_WAITING_USER'
          and events[1].get('event_type')=='TURN_FAILED','CRASH_SETTLEMENT_MISMATCH')
    check(events[1].get('event_id') and events[1]['event_id']!=waiting['event_id'] and events[1].get('turn_id')
          and events[1]['turn_id']!=waiting['turn_id'] and events[1].get('sequence')==waiting['sequence']+1,'RECOVERY_INPUT_IDENTITY')
    for event in events:
        projection=event.get('safe_projection')
        check(isinstance(projection,dict) and not (projection.get('business_result') or {}).get('operations'),'FORGED_CRASH_OPERATION')


def terminal_repeat(original_task,response):
    error=response.get('error') or {}
    check('result' not in response and error.get('code')==-32004 and error.get('message')==
          f'Cannot send message to task {original_task}: task is in terminal state TASK_STATE_FAILED and cannot accept further messages',
          'NOT_EXACT_TERMINAL_TASK_REJECTION')


class CrashRedis:
    """Own one AOF directory and held processes across two hard-start stages."""
    def __init__(self,root,exe):
        self.root=root;self.exe=exe;self.port=free_port();self.process=None;self.log=None;self.stage=0
        self.directory=root/'redis';self.directory.mkdir()

    def start(self):
        check(self.process is None or self.process.poll() is not None,'REDIS_STILL_RUNNING')
        self.stage+=1;self.log=(self.root/f'redis-{self.stage}.log').open('wb')
        try:
            self.process=subprocess.Popen([str(self.exe),'--bind','127.0.0.1','--port',str(self.port),'--dir',str(self.directory),
                '--save','','--appendonly','yes','--appendfsync','always'],stdout=self.log,stderr=subprocess.STDOUT)
            deadline=time.monotonic()+15
            while True:
                check(self.process.poll() is None,'CRASH_REDIS_START_FAILED')
                try:
                    if redis(self.port,'PING')=='PONG':
                        check(b'process_id:'+str(self.process.pid).encode() in redis(self.port,'INFO','server').splitlines(),'REDIS_PID_MISMATCH')
                        check(redis(self.port,'CONFIG','GET','appendfsync')==[b'appendfsync',b'always'],'REDIS_NOT_DURABLE')
                        check(redis(self.port,'CONFIG','GET','appendonly')==[b'appendonly',b'yes'],'REDIS_NOT_DURABLE');return
                except OSError:pass
                check(time.monotonic()<deadline,'CRASH_REDIS_READY_TIMEOUT');time.sleep(.02)
        except BaseException:
            self.stop();raise

    def stop(self):
        if self.log is None:return
        try:
            if self.process is not None:
                if self.process.poll() is None:self.process.kill()
                self.process.wait(timeout=15)
        finally:
            self.log.close();self.log=None
            (self.root/f'redis-{self.stage}.exit.json').write_text(json.dumps({'pid':self.process.pid if self.process else None,
                'actual_exit':self.process.returncode if self.process else None,'hard_stop':True}),encoding='utf-8')


def rows(root):
    p=root/'body.jsonl'
    return [json.loads(line) for line in p.read_text(encoding='utf-8').splitlines()] if p.exists() else []


def run_case(args,mode,argfile):
    root=args.evidence/mode;root.mkdir();server=CrashRedis(root,args.redis);nodes=[];result={'complete':False,'mode':mode}
    try:
        server.start();port=free_port();sid='money-crash-'+uuid.uuid4().hex[:12]
        node=Node(root,'leaf',1,port,port,server.port,argfile,args.module,args.java,money_enabled=True,money_http=True,money_crash=mode)
        nodes.append(node);result['firstReady']=node.await_ready()
        raw,frames=send(port,sid,'向张三转账100元',False);(root/'waiting-http.txt').write_text(raw,encoding='utf-8')
        updates=task_updates(frames);check(bool(updates),'ORIGINAL_TASK_MISSING');task_id=updates[-1]['id']
        original=await_pending(port,task_id);operation=original['pendingCapture']['capture']['registry']['operations'][0]
        (root/'identities.json').write_text(json.dumps({'rootTask':task_id,'leafTask':task_id}),encoding='utf-8')
        keys=redis(server.port,'KEYS','bank:money-execution:v1:*');check(len(keys)==1,'PERMIT_COUNT');key=keys[0].decode()
        prepared=json.loads(redis(server.port,'GET',key));check(prepared['state']=='PREPARED','NOT_PREPARED')
        binding=json.loads(prepared['binding']);check(binding[2:7]==[sid,task_id,operation['toolCallId'],operation['operationId'],operation['attempt']],'BINDING_CHANGED')
        waiting=await_events(root/'leaf/outbox.db',sid,1)[0];check(waiting['event_type']=='TURN_WAITING_USER','MISSING_WAITING')
        result.update(sid=sid,task=task_id,operation=operation,original=original,prepared=prepared,waiting=waiting)
        try:
            raw,_=send(port,sid,'确认',False,task_id);(root/'unexpected-crash-response.txt').write_text(raw,encoding='utf-8')
            raise AssertionError('CRASH_REQUEST_RETURNED')
        except (OSError,ConnectionError) as disconnected:
            result['crashHttpException']=type(disconnected).__name__
        node.process.wait(timeout=20);result['crashActualExit']=node.process.returncode;node.stop();nodes.remove(node)
        consumed=json.loads(redis(server.port,'GET',key));check(consumed['state']=='CONSUMED' and consumed['binding']==prepared['binding'],'NO_PRODUCTION_CONSUME')
        crashed_rows=rows(root);crash_verdict(mode,node.process.returncode,crashed_rows,consumed,consumed)
        check(outbox(root/'leaf/outbox.db',sid)==[waiting],'CRASH_INVENTED_SETTLEMENT')
        result.update(consumed=consumed,crashRows=crashed_rows)
        server.stop();server.start()
        durable=json.loads(redis(server.port,'GET',key));crash_verdict(mode,node.process.returncode,crashed_rows,consumed,durable)
        check(redis(server.port,'TTL',key)==-1,'PERMIT_TTL_REGRANT');result['redisRestoredPermit']=durable
        recovered=Node(root,'leaf',2,port,port,server.port,argfile,args.module,args.java,money_enabled=True,money_http=True)
        nodes.append(recovered);result['recoveryReady']=recovered.await_ready()
        check(result['firstReady']['pid']!=result['recoveryReady']['pid'],'SAME_JVM')
        before=request(f'http://127.0.0.1:{port}/owned/state?task={task_id}')
        result['beforeRecovery']=before
        check(before.get('corePending') is True and before.get('corePendingData')==original.get('corePendingData')
              and before.get('pendingCapture')==original.get('pendingCapture'),'ORIGINAL_PENDING_LOST')
        raw,frames=send(port,sid,'确认',True,task_id);(root/'recovery-http.txt').write_text(raw,encoding='utf-8')
        after=request(f'http://127.0.0.1:{port}/owned/state?task={task_id}');events=await_events(root/'leaf/outbox.db',sid,2)
        final_permit=json.loads(redis(server.port,'GET',key));final_rows=rows(root)
        result.update(afterRecovery=after,events=events,finalPermit=final_permit,finalRows=final_rows)
        recovery_verdict(task_id,after['task'],frames,crashed_rows,final_rows,consumed,final_permit,waiting,events)
        check(after.get('pendingCapture')==original['pendingCapture'],'CARRIER_CHANGED_ON_REFUSAL')
        # A second public input must not re-enter even if SDK regards the prior Task as terminal.
        repeated={'jsonrpc':'2.0','id':str(uuid.uuid4()),'method':'SendMessage','params':{'message':{'role':'ROLE_USER',
            'parts':[{'kind':'text','text':'确认'}],'messageId':str(uuid.uuid4()),'contextId':sid,'taskId':task_id},
            'configuration':{'returnImmediately':False}}}
        repeat_req=urllib.request.Request(f'http://127.0.0.1:{port}/a2a/',data=json.dumps(repeated).encode(),headers={'Content-Type':'application/json'})
        with urllib.request.urlopen(repeat_req,timeout=30) as response:
            check(response.status==200,'REPEAT_HTTP_STATUS');raw=response.read().decode('utf-8')
        (root/'repeat-http.txt').write_text(raw,encoding='utf-8');terminal_repeat(task_id,json.loads(raw))
        result['repeatDisposition']='sdk-terminal-unsupported-operation'
        check(rows(root)==crashed_rows and json.loads(redis(server.port,'GET',key))==consumed,'REPEAT_REGRANTED')
        repeat_events=outbox(root/'leaf/outbox.db',sid)
        check(repeat_events==events,'PROTOCOL_REJECTION_CREATED_INPUT_SETTLEMENT')
        result['repeatEvents']=repeat_events;result['complete']=True
    except BaseException as failure:
        result.update(failure=type(failure).__name__,failureMessage=str(failure));raise
    finally:
        try:(root/'summary.json').write_text(json.dumps(result,indent=2),encoding='utf-8')
        finally:
            try:
                for node in reversed(nodes):node.stop()
            finally:server.stop()
    return result


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    for name in ('module','evidence','java','redis'):parser.add_argument('--'+name,type=Path,required=True)
    parser.add_argument('--case',choices=['all','after-consume','after-body'],default='all')
    args=parser.parse_args();args.module=args.module.resolve();args.evidence.mkdir(parents=True,exist_ok=False)
    report=ET.parse(args.module/'target/surefire-reports/TEST-com.bankdemo.jiuwen.result.BankConfirmationRecoveryProcessTest.xml').getroot()
    props={p.get('name'):p.get('value') for p in report.find('properties')};cp=props.get('surefire.test.class.path') or props.get('java.class.path')
    check(bool(cp) and all(Path(p).exists() for p in cp.split(os.pathsep)),'CLASSPATH_MISSING')
    argfile=args.evidence.resolve()/'java.args';argfile.write_text('-cp\n"'+cp.replace(chr(92),'/')+'"\n',encoding='utf-8')
    sources=[Path(__file__),Path(__file__).with_name('jiuwen_money_crash_test.py'),Path(__file__).with_name('jiuwen_money_http.py'),
        Path(__file__).with_name('jiuwen_confirmation_joint_recovery.py'),Path(__file__).with_name('jiuwen_confirmation_permit_recovery.py'),args.module/'pom.xml',
        *args.module.glob('src/main/java/com/bankdemo/jiuwen/result/*.java'),*args.module.glob('src/main/resources/**/*'),
        args.module/'src/test/java/bankjoint/testsupport/BankJointRecoveryProcess.java']
    artifacts=[Path(p) for p in cp.split(os.pathsep) if p.endswith('.jar')]+[p for d in ('classes','test-classes/bankjoint') for p in (args.module/'target'/d).rglob('*') if p.is_file()]
    fingerprint=lambda:{str(p.resolve()):hashlib.sha256(p.read_bytes()).hexdigest() if p.is_file() else None for p in sources+artifacts}
    before=fingerprint();summary={'complete':False,'before':before,'cases':{}}
    try:
        for mode in (['after-consume','after-body'] if args.case=='all' else [args.case]):
            summary['activeCase']=mode;summary['cases'][mode]=run_case(args,mode,argfile);print('PASS '+mode,flush=True)
        check(before==fingerprint(),'SOURCE_DEPENDENCY_DRIFT');summary['complete']=True
    finally:
        summary['after']=fingerprint()
        if before!=summary['after']:summary['complete']=False
        (args.evidence/'summary.json').write_text(json.dumps(summary,indent=2),encoding='utf-8')


if __name__=='__main__':main()
