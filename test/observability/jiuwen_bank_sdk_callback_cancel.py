"""Owned two-JVM banking HTTP callback/cancel races after the real leaf body returned.
No model network, native/candidate/formal acceptance or external money rollback claim.
"""
import argparse
import concurrent.futures
import hashlib
import http.client
import json
import os
from pathlib import Path
import time
import uuid
from jiuwen_confirmation_joint_recovery import Node,free_port,task_state,checkpoint_rows,request
from jiuwen_money_http import OwnedRedis,redis,send,task_updates,await_events
from jiuwen_root_store_outage_http import sdk,task_raw
from jiuwen_root_late_waiting_callback_http import old_callback
from jiuwen_leaf_network_gate import LeafNetworkGate
from jiuwen_shadow_first_create import argfile,run_process,strict_json
from jiuwen_restricted_recovery import require,frozen_event_payloads,retained_event_payloads

def save(p,x):p.write_text(json.dumps(x,ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
def wait(fn,code,seconds=10):
 deadline=time.monotonic()+seconds
 while True:
  result=fn()
  if result:return result
  require(time.monotonic()<deadline,code);time.sleep(.02)
def raw_task(port,task):
 raw=task_raw(port,task);return strict_json(raw)['task'] if raw else None
def journal(port,agent,task,generation):
 def read():
  matches=[]
  for raw in redis(port,'KEYS','a2a:terminal-delivery:v1:*'):
   key=raw.decode()
   if not key.endswith('}'):continue
   root=redis(port,'HGET',key,'root')
   if not root:continue
   binding=strict_json(root)
   if binding[1:3]==[agent,task]:matches.append(key)
  require(len(matches)<=1,'SDK_RACE_JOURNAL_DUPLICATE')
  if not matches:return None
  key=matches[0];head=redis(port,'HGET',key,'head').decode();entry=strict_json(redis(port,'HGET',key,'entry:'+head))
  require(entry['generation']<=generation,'SDK_RACE_UNEXPECTED_INPUT_GENERATION')
  return dict(key=key,head=head,entry=entry) if entry['generation']==generation and entry['state']=='ACKNOWLEDGED' else None
 return wait(read,'SDK_RACE_JOURNAL_ACK')
def cancel(port,task,folder,label):
 rid='cancel-'+uuid.uuid4().hex;payload={'jsonrpc':'2.0','id':rid,'method':'CancelTask','params':{'id':task}}
 connection=http.client.HTTPConnection('127.0.0.1',port,timeout=15)
 try:
  connection.request('POST','/a2a/',json.dumps(payload).encode(),{'Content-Type':'application/json'})
  r=connection.getresponse();raw=r.read();status=r.status
 finally:connection.close()
 save(folder/(label+'-request.json'),payload);(folder/(label+'-response.json')).write_bytes(raw)
 value=strict_json(raw);require(status==200 and value.get('id')==rid,'SDK_RACE_CANCEL_RPC_BINDING')
 return value

def case(args,name,java_args,compiled):
 folder=args.evidence/name;folder.mkdir();stream=name.startswith('stream');callback_first=name.endswith('callback-first')
 report={'case':name,'complete':False,'cleanupErrors':[]};nodes=[];server=gate=None;primary=None
 started=time.time()
 try:
  server=OwnedRedis(folder,args.redis);rp,lp=free_port(),free_port()
  gate=LeafNetworkGate(lp,folder/'gate.json',pause_at='after-response')
  sid='sdk-race-'+uuid.uuid4().hex[:12];report.update(sid=sid,redisPid=server.process.pid)
  leaf=Node(folder,'leaf',1,lp,lp,server.port,java_args,args.module,args.java,money_enabled=True,strict_delivery=True);nodes.append(leaf)
  report['leafReady']=leaf.await_ready()
  root=Node(folder,'root',1,rp,gate.port,server.port,java_args,args.module,args.java,strict_delivery=True);nodes.append(root)
  report['rootReady']=root.await_ready()
  for role in ['root','leaf']:
   ready=report[role+'Ready'];require(ready['strictDelivery'] is True and ready['deliveryProfile']=='ROOT' and ready['callbackEnabled'] is True,'SDK_RACE_STRICT_ROLE')
   actual=ready['loadedClasses']['bankjoint.testsupport.BankJointRecoveryProcess']
   expected=compiled/'bankjoint/testsupport/BankJointRecoveryProcess.class'
   require(actual['sha256']==hashlib.sha256(expected.read_bytes()).hexdigest(),'SDK_RACE_FIXTURE_CLASS_DRIFT')
  first_raw,first_frames=send(rp,sid,'向张三转账100元',False)
  (folder/'initial-wire.txt').write_text(first_raw,encoding='utf-8');first=task_updates(first_frames)[-1]
  require(task_state(first)=='input-required','SDK_RACE_BLOCKING_RETURNED_PROGRESS');task=first['id'];report['rootTask']=task
  report['initialHttpTask']=first
  wait(lambda:task_state(raw_task(server.port,task))=='input-required','SDK_RACE_ROOT_DURABLE_WAIT')
  durable_first=raw_task(server.port,task);marker='openjiuwen.internal.terminal-delivery'
  first_wire=first_frames[-1].get('result',{}).get('task')
  require(isinstance(first_wire,dict) and first_wire.get('id')==task and first_wire.get('contextId')==durable_first.get('contextId') and first_wire.get('metadata',{}).get(marker) is not None and first_wire['metadata'][marker]==durable_first.get('metadata',{}).get(marker),'SDK_RACE_BLOCKING_SOURCE_CHANGED')
  report['initialHttpRawTask']=first_wire
  report['initialBlockingResult']='INPUT_REQUIRED_SAME_DURABLE_INPUT'
  initial_journal=journal(server.port,'intent-bank-router',task,1)
  shadow=raw_task(server.port,'shadow:intent-bank-router:'+task);batch=shadow['metadata']['_remote_batch'];member=batch['members'][0];leaf_task=member['remoteTaskId']
  require(task_state(raw_task(server.port,leaf_task))=='input-required','SDK_RACE_LEAF_NOT_WAITING')
  journal(server.port,'transfer-agent',leaf_task,1)
  save(folder/'identities.json',{'rootTask':task,'leafTask':leaf_task});report['leafTask']=leaf_task
  money_keys=redis(server.port,'KEYS','bank:money-execution:v1:*');require(len(money_keys)==1,'SDK_RACE_MONEY_COUNT');money_key=money_keys[0].decode()
  prepared=strict_json(redis(server.port,'GET',money_key));require(prepared['state']=='PREPARED','SDK_RACE_NOT_PREPARED')
  initial_events=await_events(folder/'root/outbox.db',sid,1);require(initial_events[0]['event_type']=='TURN_WAITING_USER','SDK_RACE_WAIT_FACT')
  initial_bytes=frozen_event_payloads(folder/'root/outbox.db',sid)
  initial_body=[strict_json(x) for x in (folder/'body.jsonl').read_text(encoding='utf-8').splitlines()]
  require(not any(x['event'] in ('BODY_ENTER','BODY_RETURN') for x in initial_body),'SDK_RACE_INITIAL_BODY_ALREADY_EXECUTED')
  report['initialBody']=initial_body
  gate.arm()
  with concurrent.futures.ThreadPoolExecutor() as pool:
   future=pool.submit(sdk,rp,sid,stream,task)
   try:
    require(gate.arrived.wait(25),'SDK_RACE_RESPONSE_GATE_NOT_REACHED')
    gate_state=gate.snapshot();blocked=[e for e in gate_state['events'] if e['blocked']]
    require(len(blocked)==1 and blocked[0]['forwarded'] and not blocked[0]['clientReply'] and blocked[0]['status']==200,'SDK_RACE_NOT_POST_RESPONSE')
    backend=(folder/'gate-backend-response.bin').read_bytes();wire=strict_json(backend);leaf_final=wire['result'];leaf_final=leaf_final.get('task',leaf_final)
    require(leaf_final['id']==leaf_task and task_state(leaf_final)=='completed','SDK_RACE_NOT_REAL_LEAF_COMPLETION')
    require(hashlib.sha256(backend).hexdigest()==blocked[0]['responseSha256'],'SDK_RACE_RESPONSE_NOT_ORIGINAL')
    require(task_state(raw_task(server.port,task))=='working','SDK_RACE_ROOT_ALREADY_TERMINAL')
    body=[strict_json(x) for x in (folder/'body.jsonl').read_text(encoding='utf-8').splitlines()]
    require(sum(x['event']=='BODY_ENTER' for x in body)==1 and sum(x['event']=='BODY_RETURN' for x in body)==1,'SDK_RACE_BODY_NOT_RETURNED_ONCE')
    consumed=strict_json(redis(server.port,'GET',money_key));require(consumed['state']=='CONSUMED' and consumed['binding']==prepared['binding'],'SDK_RACE_MONEY_CHANGED_IDENTITY')
    current=raw_task(server.port,'shadow:intent-bank-router:'+task)['metadata']['_remote_batch']['members'][0]
    save(folder/'verify-input.json',{'binding':current['businessResultBinding'],'task':leaf_final})
    verification=run_process([str(args.java),'@'+str(java_args),'bankjoint.testsupport.BankCallbackVerificationProcess',str(folder/'verify-input.json')],folder/'verify.log')
    require(verification['actual_exit']==0,'SDK_RACE_ACTUAL_CALLBACK_SIGNATURE')
    report.update(signatureVerification=verification,gateAtRace=gate_state,realLeafCompletion=leaf_final,bodyAtRace=body,moneyAtRace=consumed,firstJournal=initial_journal)
    if callback_first:report['callbackBeforeCancel']=old_callback(rp,leaf_final,folder,'before-cancel',200)
    cancelled=cancel(rp,task,folder,'active-cancel');report['cancel']=cancelled
    if stream:
     value=cancelled.get('result',{});value=value.get('task',value)
     require(value.get('id')==task and task_state(value)=='canceled' and 'error' not in cancelled,'SDK_RACE_STREAM_CANCEL_NOT_ACCEPTED')
     cancelled_journal=journal(server.port,'intent-bank-router',task,2)
     require(task_state(raw_task(server.port,task))=='canceled','SDK_RACE_CANCEL_NOT_DURABLE')
     report['cancelJournal']=cancelled_journal
    else:require(cancelled.get('error',{}).get('code')==-32002 and 'result' not in cancelled,'SDK_RACE_QUERY_CANCEL_NOT_REJECTED')
    if not callback_first:report['callbackAfterCancel']=old_callback(rp,leaf_final,folder,'after-cancel',200)
   finally:
    if gate.claimed and not gate.released:gate.release()
   status,raw,frames,rid=future.result(timeout=90)
  (folder/'confirm-wire.txt').write_text(raw,encoding='utf-8');report.update(confirmStatus=status,confirmRequestId=rid,confirmFrames=frames)
  require(status==200 and all('error' not in frame for frame in frames),'SDK_RACE_CONFIRM_HTTP_ERROR')
  expected='canceled' if stream else 'completed'
  wait(lambda:task_state(raw_task(server.port,task))==expected,'SDK_RACE_FINAL_TASK')
  final_journal=journal(server.port,'intent-bank-router',task,2);report['finalJournal']=final_journal
  final_task=task_raw(server.port,task);final_money=redis(server.port,'GET',money_key)
  events=await_events(folder/'root/outbox.db',sid,2)
  require(len(events)==2 and events[0]==initial_events[0] and events[1]['event_type']==('SESSION_CANCELLED' if stream else 'TURN_COMPLETED'),'SDK_RACE_ROOT_SETTLEMENT')
  retained_event_payloads(initial_bytes,frozen_event_payloads(folder/'root/outbox.db',sid),1)
  report['executionSamples']=[]
  def execution_finished():
   observed=request(f'http://127.0.0.1:{rp}/owned/execution?task={task}')
   report['executionSamples'].append({**observed,'observedMonotonic':time.monotonic()})
   require(observed['pid']==report['rootReady']['pid'] and observed['task']==task,'SDK_RACE_EXECUTION_OWNER')
   return observed if not observed['active'] else None
  report['originalExecutionSlotEmpty']=wait(execution_finished,'SDK_RACE_ORIGINAL_EXECUTION_STILL_ACTIVE')
  before_core={role:checkpoint_rows(folder/role/'core.db') for role in ['root','leaf']}
  before_body=(folder/'body.jsonl').read_bytes();before_events=frozen_event_payloads(folder/'root/outbox.db',sid)
  locator_before=task_raw(server.port,'shadow:intent-bank-router:'+task)
  late_status=404;late_reason='SETTLED_LOCATOR_REMOVED'
  if locator_before is not None:
   locator=strict_json(locator_before)['task'];require(locator['contextId']==sid,'SDK_RACE_FOREIGN_LATE_LOCATOR')
   if task_state(locator)=='input-required':
    metadata=locator.get('metadata',{});batch=metadata.get('_remote_batch',{});members=batch.get('members',[])
    require('_restricted_recovery_hold' not in metadata and len(members)==1 and members[0]['remoteTaskId']==leaf_task and members[0]['state']=='COMPLETED','SDK_RACE_UNKNOWN_RETAINED_LOCATOR')
    late_status=200;late_reason='ORIGINAL_COMPLETED_MEMBER_RETAINED'
   else:require(task_state(locator) in ('completed','canceled'),'SDK_RACE_UNEXPECTED_FINAL_LOCATOR')
  report.update(lateCallbackExpectedStatus=late_status,lateCallbackReason=late_reason,lateLocatorRaw=locator_before)
  report['repeatCallback']=old_callback(rp,leaf_final,folder,'repeat-completed',late_status)
  require(task_raw(server.port,'shadow:intent-bank-router:'+task)==locator_before,'SDK_RACE_LATE_CALLBACK_LOCATOR_WRITE')
  require(task_raw(server.port,task)==final_task and redis(server.port,'GET',money_key)==final_money,'SDK_RACE_LATE_CALLBACK_TASK_OR_MONEY_WRITE')
  require(journal(server.port,'intent-bank-router',task,2)==final_journal,'SDK_RACE_LATE_CALLBACK_INPUT_CHANGE')
  after_core={role:checkpoint_rows(folder/role/'core.db') for role in ['root','leaf']}
  after_body=(folder/'body.jsonl').read_bytes();after_events=frozen_event_payloads(folder/'root/outbox.db',sid)
  report.update(coreBeforeLate=before_core,coreAfterLate=after_core,bodyBeforeLateSha256=hashlib.sha256(before_body).hexdigest(),bodyAfterLateSha256=hashlib.sha256(after_body).hexdigest(),eventsBeforeLate=before_events,eventsAfterLate=after_events)
  require(after_core==before_core,'SDK_RACE_LATE_CALLBACK_CORE_CHANGED')
  require(after_body==before_body,'SDK_RACE_LATE_CALLBACK_BODY_CHANGED')
  require(after_events==before_events,'SDK_RACE_LATE_CALLBACK_FACT_CHANGED')
  require(redis(server.port,'KEYS','bank:money-execution:v1:*')==money_keys and redis(server.port,'TTL',money_key)==-1,'SDK_RACE_PERMIT_DUPLICATE')
  report.update(finalTask=strict_json(final_task),finalMoney=strict_json(final_money),rootEvents=events,coreAfter=before_core,complete=True)
 except BaseException as error:
  report['error']=str(error);report['errorType']=type(error).__name__;primary=error
 finally:
  if gate:
   try:gate.close()
   except BaseException as error:report['cleanupErrors'].append(str(error))
  for node in reversed(nodes):
   try:node.stop()
   except BaseException as error:report['cleanupErrors'].append(str(error))
  if server:
   try:server.close(folder)
   except BaseException as error:report['cleanupErrors'].append(str(error))
  report.update(startedAtUtc=time.strftime('%Y-%m-%dT%H:%M:%SZ',time.gmtime(started)),elapsedSeconds=time.time()-started)
  save(folder/'case.json',report)
 if primary:raise primary
 require(not report['cleanupErrors'],'SDK_RACE_CLEANUP_FAILED')
 return report

def baseline(args,java_args,compiled):
 folder=args.evidence/'legacy-default';folder.mkdir();nodes=[];server=None;report={'case':'legacy-default','complete':False,'cleanupErrors':[]};primary=None;started=time.time()
 try:
  server=OwnedRedis(folder,args.redis);rp,lp=free_port(),free_port();sid='default-'+uuid.uuid4().hex[:12]
  leaf=Node(folder,'leaf',1,lp,lp,server.port,java_args,args.module,args.java,money_enabled=True);nodes.append(leaf);report['leafReady']=leaf.await_ready()
  root=Node(folder,'root',1,rp,lp,server.port,java_args,args.module,args.java);nodes.append(root);report['rootReady']=root.await_ready()
  for role in ['root','leaf']:
   require(report[role+'Ready']['strictDelivery'] is False and 'WriteThrottlingTaskStore' in report[role+'Ready']['taskStore'],'SDK_RACE_DEFAULT_STORE_CHANGED')
  raw,frames=send(rp,sid,'向张三转账100元',False);first=task_updates(frames)[-1];task=first['id'];require(task_state(first) in ('working','submitted','input-required'),'SDK_RACE_DEFAULT_WAIT')
  wait(lambda:task_state(raw_task(server.port,task))=='input-required','SDK_RACE_DEFAULT_DURABLE_WAIT')
  member=raw_task(server.port,'shadow:intent-bank-router:'+task)['metadata']['_remote_batch']['members'][0]
  save(folder/'identities.json',{'rootTask':task,'leafTask':member['remoteTaskId']})
  status,raw,frames,rid=sdk(rp,sid,False,task);(folder/'confirm-wire.txt').write_text(raw,encoding='utf-8')
  require(status==200 and task_state(raw_task(server.port,task))=='completed','SDK_RACE_DEFAULT_COMPLETE')
  body=[strict_json(x) for x in (folder/'body.jsonl').read_text(encoding='utf-8').splitlines()]
  require(sum(x['event']=='BODY_ENTER' for x in body)==1 and sum(x['event']=='BODY_RETURN' for x in body)==1,'SDK_RACE_DEFAULT_BODY')
  require(not redis(server.port,'KEYS','a2a:terminal-delivery:v1:*'),'SDK_RACE_DEFAULT_STRICT_IO')
  events=await_events(folder/'root/outbox.db',sid,2);require([e['event_type'] for e in events]==['TURN_WAITING_USER','TURN_COMPLETED'],'SDK_RACE_DEFAULT_FACTS')
  report.update(body=body,rootEvents=events,complete=True)
 except BaseException as error:primary=error;report.update(error=str(error),errorType=type(error).__name__)
 finally:
  for node in reversed(nodes):
   try:node.stop()
   except BaseException as error:report['cleanupErrors'].append(str(error))
  if server:
   try:server.close(folder)
   except BaseException as error:report['cleanupErrors'].append(str(error))
  report['elapsedSeconds']=time.time()-started;save(folder/'case.json',report)
 if primary:raise primary
 require(not report['cleanupErrors'],'SDK_RACE_DEFAULT_CLEANUP')
 return report

def main():
 parser=argparse.ArgumentParser()
 for name in ['module','evidence','java','redis','classpath-result']:parser.add_argument('--'+name,type=Path,required=True)
 parser.add_argument('--cases',default='query-callback-first,query-cancel-first,stream-callback-first,stream-cancel-first')
 args=parser.parse_args();args.evidence.mkdir(parents=True,exist_ok=False)
 result={'complete':False,'cases':{},'scope':'active Root input, actual leaf response held after original body returned'}
 try:
  cp=[Path(p) for p in strict_json(args.classpath_result.read_bytes())['classpath']]
  require(all(p.exists() for p in cp),'SDK_RACE_CLASSPATH_MISSING')
  compiled=args.evidence/'compiled';compiled.mkdir()
  compile_args=args.evidence/'javac.args'
  sources=[args.module/'src/test/java/bankjoint/testsupport/BankJointRecoveryProcess.java',Path(__file__).parent/'fixtures/BankCallbackVerificationProcess.java']
  argfile(compile_args,['-parameters','-encoding','UTF-8','-cp',os.pathsep.join(map(str,cp)),'-d',str(compiled),*map(str,sources)])
  result['compile']=run_process([str(args.java.with_name('javac.exe')),'@'+str(compile_args)],args.evidence/'compile.log')
  require(result['compile']['actual_exit']==0,'SDK_RACE_COMPILE_FAILED')
  java_args=args.evidence/'java.args';argfile(java_args,['-cp',os.pathsep.join(map(str,[compiled,*cp]))])
  for name in args.cases.split(','):
   require(name in ['legacy-default','query-callback-first','query-cancel-first','stream-callback-first','stream-cancel-first'],'SDK_RACE_UNKNOWN_CASE')
   try:result['cases'][name]=baseline(args,java_args,compiled) if name=='legacy-default' else case(args,name,java_args,compiled)
   except BaseException:
    path=args.evidence/name/'case.json'
    require(path.is_file(),'SDK_RACE_CASE_EVIDENCE_MISSING')
    result['cases'][name]=strict_json(path.read_bytes())
    require(not result['cases'][name].get('cleanupErrors'),'SDK_RACE_FAILED_CASE_RESOURCES_NOT_CLOSED')
  result['complete']=len(result['cases'])==len(args.cases.split(',')) and all(c['complete'] and not c['cleanupErrors'] for c in result['cases'].values());code=0 if result['complete'] else 1
 except BaseException as error:result.update(error=str(error),errorType=type(error).__name__);code=1
 save(args.evidence/'result.json',result)
 return code
if __name__=='__main__':raise SystemExit(main())
