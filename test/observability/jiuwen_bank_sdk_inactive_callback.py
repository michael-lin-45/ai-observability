"""Actual signed Leaf completion resumes an inactive durable Root; owned fixtures only."""
import argparse,copy,hashlib,http.client,json,os,time,uuid,concurrent.futures,threading
from http.server import BaseHTTPRequestHandler,ThreadingHTTPServer
from pathlib import Path
from jiuwen_bank_sdk_callback_cancel import journal,raw_task,wait,save
from jiuwen_confirmation_joint_recovery import Node,free_port,task_state,request,checkpoint_rows
from jiuwen_money_http import OwnedRedis,redis,send,task_updates,await_events
from jiuwen_leaf_network_gate import LeafNetworkGate
from jiuwen_restricted_recovery import require,frozen_event_payloads,retained_event_payloads
from jiuwen_shadow_first_create import argfile,run_process,strict_json

def idle(port,task):
 def read():
  value=request(f'http://127.0.0.1:{port}/owned/execution?task={task}')
  require(value['task']==task and type(value['pid']) is int,'INACTIVE_PROBE_IDENTITY')
  return value if all(value[k] is False for k in ['active','sdkRunning','coordinatorActive','continuationActive']) else None
 return wait(read,'INACTIVE_ROOT_STILL_RUNNING',20)

def post_callback(port,task,folder,label,payload=None,expected=200,raw_bytes=None):
 payload=payload or {'jsonrpc':'2.0','id':uuid.uuid4().hex,'notificationId':'inactive-'+uuid.uuid4().hex,'result':{'task':task}}
 raw=raw_bytes if raw_bytes is not None else json.dumps(payload,ensure_ascii=False,separators=(',',':')).encode()
 require(strict_json(raw)==payload,'INACTIVE_CALLBACK_RAW_IDENTITY')
 connection=http.client.HTTPConnection('127.0.0.1',port,timeout=25)
 try:
  connection.request('POST','/a2a/push-notifications/callback',raw,{'Content-Type':'application/json'})
  response=connection.getresponse();data=response.read();status=response.status
 finally:connection.close()
 (folder/(label+'-request.json')).write_bytes(raw);(folder/(label+'-response.json')).write_bytes(data)
 result=strict_json(data)
 require(status==expected and result.get('notificationId')==payload['notificationId'],'INACTIVE_CALLBACK_STATUS_'+label)
 require(result.get('status' if expected==200 else 'error')==('accepted' if expected==200 else 'callback binding not found'),'INACTIVE_CALLBACK_RESULT_'+label)
 return {'status':status,'payload':payload,'requestSha256':hashlib.sha256(raw).hexdigest(),'response':result}

class CallbackCapture:
 """Owned network fault: preserve actual sender bytes, return 503, never acknowledge Root."""
 def __init__(self,folder):
  self.folder=folder;self.payloads=[];self.lock=threading.Lock();owner=self
  class Handler(BaseHTTPRequestHandler):
   def do_POST(self):
    raw=self.rfile.read(int(self.headers['Content-Length']))
    with owner.lock:
     index=len(owner.payloads);(folder/f'captured-callback-{index}.json').write_bytes(raw);owner.payloads.append(strict_json(raw))
    self.send_response(503);self.send_header('Content-Length','0');self.end_headers()
   def log_message(self,*args):pass
  class Server(ThreadingHTTPServer):
   daemon_threads=False
   allow_reuse_address=False
  self.server=Server(('127.0.0.1',0),Handler);self.port=self.server.server_port
  self.thread=threading.Thread(target=self.server.serve_forever,name='owned-callback-capture');self.thread.start()
 def read(self):
  with self.lock:return copy.deepcopy(self.payloads)
 def close(self):
  self.server.shutdown();self.server.server_close();self.thread.join(5)
  require(not self.thread.is_alive(),'INACTIVE_CALLBACK_CAPTURE_EXIT')

def root_confirm(port,payload,folder,stream):
 connection=http.client.HTTPConnection('127.0.0.1',port,timeout=100)
 try:
  connection.request('POST','/a2a/',json.dumps(payload,ensure_ascii=False).encode(),{'Content-Type':'application/json'})
  reply=connection.getresponse();raw=reply.read().decode('utf-8');status=reply.status
 finally:connection.close()
 (folder/'root-confirm-wire.txt').write_text(raw,encoding='utf-8')
 frames=[strict_json(line[5:].strip()) for line in raw.splitlines() if line.startswith('data:') and line[5:].strip()!='[DONE]'] if stream else [strict_json(raw)]
 require(status==200 and frames and all('error' not in item for item in frames),'INACTIVE_ROOT_CONFIRM_RPC_ERROR')
 updates=task_updates(frames);require(bool(updates),'INACTIVE_ROOT_CONFIRM_TASK_MISSING')
 return updates[-1]

def body_records(folder):return [strict_json(line) for line in (folder/'body.jsonl').read_text(encoding='utf-8').splitlines()]
def body_once(folder):
 records=body_records(folder)
 require(sum(row['event']=='BODY_ENTER' for row in records)==1 and sum(row['event']=='BODY_RETURN' for row in records)==1,'INACTIVE_BODY_NOT_ONCE')
 return records

def case(args,name,java_args,compiled):
 folder=args.evidence/name;folder.mkdir();cold=name.startswith('cold-');stream=name.endswith('stream');nodes=[];server=gate=capture=None;task=leaf_task=money_key=None
 report={'case':name,'complete':False,'cleanupErrors':[]};failure=None;started=time.time()
 try:
  server=OwnedRedis(folder,args.redis);rp,lp=free_port(),free_port();sid='inactive-'+uuid.uuid4().hex[:12];report['sid']=sid
  gate=LeafNetworkGate(lp,folder/'gate.json',pause_at='after-response');capture=CallbackCapture(folder)
  leaf=Node(folder,'leaf',1,lp,lp,server.port,java_args,args.module,args.java,money_enabled=True,strict_delivery=True);nodes.append(leaf);report['leafReady']=leaf.await_ready()
  root=Node(folder,'root',1,rp,gate.port,server.port,java_args,args.module,args.java,strict_delivery=True);nodes.append(root);report['rootReady']=root.await_ready()
  for role in ['rootReady','leafReady']:
   ready=report[role];require(ready['strictDelivery'] is True and ready['deliveryProfile']=='ROOT','INACTIVE_STRICT_ROLE')
   for cls in ['bankjoint.testsupport.BankJointRecoveryProcess','bankjoint.testsupport.BankJointRecoveryProcess$Inspection']:
    require(ready['loadedClasses'][cls]['sha256']==hashlib.sha256((compiled/(cls.replace('.','/')+'.class')).read_bytes()).hexdigest(),'INACTIVE_ACTUAL_FIXTURE_CLASS')
  raw,frames=send(rp,sid,'向张三转账100元',stream)
  (folder/'initial-wire.txt').write_text(raw,encoding='utf-8');first=task_updates(frames)[-1]
  require(task_state(first)=='input-required','INACTIVE_INITIAL_ROOT_WAIT');task=first['id'];report['rootTask']=task
  report['firstJournal']=journal(server.port,'intent-bank-router',task,1);report['inactiveBeforeLeaf']=idle(rp,task)
  shadow=raw_task(server.port,'shadow:intent-bank-router:'+task);report['originalShadow']=shadow
  member=shadow['metadata']['_remote_batch']['members'][0];leaf_task=member['remoteTaskId'];report['leafTask']=leaf_task
  save(folder/'identities.json',{'rootTask':task,'leafTask':leaf_task})
  original_leaf=raw_task(server.port,leaf_task);leaf_context=original_leaf['contextId'];require(task_state(original_leaf)=='input-required','INACTIVE_LEAF_WAIT')
  journal(server.port,'transfer-agent',leaf_task,1)
  report['rootCoreBefore']=request(f'http://127.0.0.1:{rp}/owned/session?sid={sid}');require(report['rootCoreBefore']['corePending'] is True,'INACTIVE_ROOT_NO_CORE_PENDING')
  original_events=await_events(folder/'root/outbox.db',sid,1);require(original_events[0]['event_type']=='TURN_WAITING_USER','INACTIVE_ORIGINAL_FACT')
  original_bytes=frozen_event_payloads(folder/'root/outbox.db',sid)
  money_keys=redis(server.port,'KEYS','bank:money-execution:v1:*');require(len(money_keys)==1,'INACTIVE_MONEY_COUNT');money_key=money_keys[0].decode();prepared=strict_json(redis(server.port,'GET',money_key));report['preparedMoney']=prepared
  require(prepared['state']=='PREPARED' and not any(x['event'] in ('BODY_ENTER','BODY_RETURN') for x in body_records(folder)),'INACTIVE_INITIAL_BODY')
  # Public Root confirmation creates a fresh signed delegation. Production callback
  # configuration, not altered response bytes, selects the real SDK async profile.
  confirmation={'jsonrpc':'2.0','id':uuid.uuid4().hex,'method':'SendStreamingMessage' if stream else 'SendMessage',
      'params':{'message':{'role':'ROLE_USER','taskId':task,'contextId':sid,'messageId':uuid.uuid4().hex,'parts':[{'kind':'text','text':'确认'}]},
      'configuration':{'returnImmediately':False},'metadata':{'runtime.a2a.callbackUrl':f'http://127.0.0.1:{capture.port}/owned-callback'}}}
  save(folder/'root-confirm-request.json',confirmation)
  gate.arm()
  with concurrent.futures.ThreadPoolExecutor(max_workers=1) as confirmation_pool:
   pending=confirmation_pool.submit(root_confirm,rp,confirmation,folder,stream)
   try:
    require(gate.arrived.wait(25),'INACTIVE_CONFIRM_WIRE_NOT_CAPTURED')
    delegated=strict_json((folder/'gate-blocked-request.bin').read_bytes())
    require(delegated['params']['configuration']['returnImmediately'] is True,'INACTIVE_NOT_REAL_ASYNC_PROFILE')
    require(delegated['params']['message']['taskId']==leaf_task,'INACTIVE_CHANGED_LEAF_TASK')
   finally:gate.release()
   root_confirmation=pending.result(timeout=30)
  save(folder/'root-confirm-response.json',root_confirmation)
  value=root_confirmation
  require(value['id']==task and task_state(value)=='input-required','INACTIVE_ROOT_NOT_CALLBACK_WAITING')
  report['waitingJournal']=journal(server.port,'intent-bank-router',task,2)
  report['inactiveAfterConfirmation']=idle(rp,task)
  shadow=raw_task(server.port,'shadow:intent-bank-router:'+task);report['callbackShadow']=shadow
  member=shadow['metadata']['_remote_batch']['members'][0]
  require(member['remoteTaskId']==leaf_task,'INACTIVE_CONFIRM_BINDING_TASK')
  if cold:
   root.stop();nodes.remove(root);report['rootStoppedBeforeCallback']=True
   root=Node(folder,'root',2,rp,gate.port,server.port,java_args,args.module,args.java,strict_delivery=True);nodes.append(root);report['rootRestartReady']=root.await_ready()
   require(report['rootRestartReady']['pid']!=report['rootReady']['pid'],'INACTIVE_ROOT_NOT_NEW_PROCESS')
   report['inactiveAfterRestart']=idle(rp,task);require(raw_task(server.port,'shadow:intent-bank-router:'+task)==shadow,'INACTIVE_RESTART_CHANGED_SHADOW')
  wait(lambda:task_state(raw_task(server.port,leaf_task))=='completed','INACTIVE_REAL_LEAF_DID_NOT_COMPLETE',30)
  stored_completion=raw_task(server.port,leaf_task)
  payload=wait(lambda:next((p for p in capture.read() if p.get('result',{}).get('task',p.get('result',{})).get('id')==leaf_task),None),'INACTIVE_NO_ACTUAL_SENDER_ORIGINAL',10)
  originals=[p for p in folder.glob('captured-callback-*.json') if strict_json(p.read_bytes())==payload]
  require(len(originals)==1,'INACTIVE_AMBIGUOUS_SENDER_ORIGINAL');original_raw=originals[0].read_bytes()
  completed=payload['result'].get('task',payload['result']);report['storedLeafCompletion']=stored_completion
  require(completed['status']==stored_completion['status'],'INACTIVE_SENDER_STORE_STATUS_MISMATCH')
  require(completed['id']==leaf_task and completed['contextId']==leaf_context,'INACTIVE_LEAF_IDENTITY')
  report['leafCompletion']=completed;report['leafSecondJournal']=journal(server.port,'transfer-agent',leaf_task,2);report['leafBody']=body_once(folder)
  consumed=strict_json(redis(server.port,'GET',money_key));require(consumed['state']=='CONSUMED' and consumed['binding']==prepared['binding'],'INACTIVE_MONEY_IDENTITY')
  require(task_state(raw_task(server.port,task))=='input-required' and raw_task(server.port,'shadow:intent-bank-router:'+task)==shadow,'INACTIVE_ROOT_ADVANCED_BEFORE_CALLBACK')
  report['inactiveBeforeCallback']=idle(rp,task)
  report['rootCoreAtCallback']=request(f'http://127.0.0.1:{rp}/owned/session?sid={sid}')
  current_core=report['rootCoreAtCallback'];initial_core=report['rootCoreBefore']
  require(current_core['coreSessionExists'] is True and current_core['corePending'] is True,'INACTIVE_ORIGINAL_CORE_WAIT_LOST')
  for observed in [initial_core,current_core]:
   tools=observed['corePendingData']['interruptedTools']
   require(len(tools)==1 and tools[0]['toolCall']['id']==member['toolCallId'] and tools[0]['toolCall']['name']=='a2a_delegate','INACTIVE_CORE_WAIT_IDENTITY')
  save(folder/'verify-input.json',{'binding':member['businessResultBinding'],'task':completed})
  verified=run_process([str(args.java),'@'+str(java_args),'bankjoint.testsupport.BankCallbackVerificationProcess',str(folder/'verify-input.json')],folder/'verify.log');require(verified['actual_exit']==0,'INACTIVE_SIGNATURE_OR_BINDING')
  report['signatureVerification']=verified
  root_posts_before=sum(x['method']=='POST' for x in gate.snapshot()['events']);report['rootPostsBeforeCallback']=root_posts_before
  def durable_snapshot():
   return {'task':raw_task(server.port,task),'shadow':raw_task(server.port,'shadow:intent-bank-router:'+task),
       'journal':journal(server.port,'intent-bank-router',task,2),'money':redis(server.port,'GET',money_key).decode(),
       'body':(folder/'body.jsonl').read_bytes().hex(),'events':frozen_event_payloads(folder/'root/outbox.db',sid),
       'core':{role:checkpoint_rows(folder/role/'core.db') for role in ['root','leaf']}}
  negative_before=durable_snapshot();report['publicNegatives']={}
  # MAC verification rejects the business projection, not the legacy Task control plane.
  # See the approved cross-A2A contract §5.1; the verifier process covers that negative.
  for mutation in ['task','binding']:
   bad=copy.deepcopy(payload);bad['notificationId']='invalid-'+uuid.uuid4().hex
   bad_task=bad['result'].get('task',bad['result']);envelope=bad_task['status']['message']['metadata']['openjiuwen.business_result']
   if mutation=='task':bad_task['id']+='-foreign'
   else:envelope['delegationId']='foreign-delegation'
   report['publicNegatives'][mutation]=post_callback(rp,bad_task,folder,'invalid-'+mutation,payload=bad,expected=404)
   idle(rp,task);require(durable_snapshot()==negative_before,'INACTIVE_INVALID_CALLBACK_MUTATED_'+mutation)
  save(folder/'before-invalid-callbacks.json',negative_before);save(folder/'after-invalid-callbacks.json',durable_snapshot())
  report['callback']=post_callback(rp,completed,folder,'original',payload=payload,raw_bytes=original_raw)
  wait(lambda:task_state(raw_task(server.port,task))=='completed','INACTIVE_ROOT_CALLBACK_NOT_COMPLETED',25)
  report['secondJournal']=journal(server.port,'intent-bank-router',task,3);report['inactiveAfterCallback']=idle(rp,task)
  report['rootCoreAfter']=request(f'http://127.0.0.1:{rp}/owned/session?sid={sid}');require(report['rootCoreAfter']['corePending'] is False,'INACTIVE_ROOT_CORE_NOT_RESUMED')
  require(sum(x['method']=='POST' for x in gate.snapshot()['events'])==root_posts_before,'INACTIVE_CALLBACK_REDISPATCHED_LEAF')
  retained_event_payloads(original_bytes,frozen_event_payloads(folder/'root/outbox.db',sid),len(original_bytes))
  before={'task':raw_task(server.port,task),'shadow':raw_task(server.port,'shadow:intent-bank-router:'+task),'money':redis(server.port,'GET',money_key).decode(),'body':(folder/'body.jsonl').read_bytes().hex(),'events':frozen_event_payloads(folder/'root/outbox.db',sid),'core':{r:checkpoint_rows(folder/r/'core.db') for r in ['root','leaf']},'journal':report['secondJournal']}
  report['sameNotification']=post_callback(rp,completed,folder,'same-notification',payload=report['callback']['payload'],raw_bytes=original_raw)
  locator=before['shadow'];late=404
  if locator is not None:
   metadata=locator['metadata'];members=metadata['_remote_batch']['members']
   require('_restricted_recovery_hold' not in metadata and len(members)==1 and members[0]['remoteTaskId']==leaf_task and members[0]['state']=='COMPLETED','INACTIVE_RETAINED_LOCATOR_INVALID');late=200
  report['newNotification']=post_callback(rp,completed,folder,'new-notification',expected=late)
  idle(rp,task)
  after={'task':raw_task(server.port,task),'shadow':raw_task(server.port,'shadow:intent-bank-router:'+task),'money':redis(server.port,'GET',money_key).decode(),'body':(folder/'body.jsonl').read_bytes().hex(),'events':frozen_event_payloads(folder/'root/outbox.db',sid),'core':{r:checkpoint_rows(folder/r/'core.db') for r in ['root','leaf']},'journal':journal(server.port,'intent-bank-router',task,3)}
  save(folder/'before-duplicates.json',before);save(folder/'after-duplicates.json',after);require(before==after,'INACTIVE_DUPLICATE_MUTATED_DURABLE_STATE')
  require(redis(server.port,'KEYS','bank:money-execution:v1:*')==money_keys and redis(server.port,'TTL',money_key)==-1,'INACTIVE_MONEY_DUPLICATED')
  report.update(rootEvents=after['events'],finalTask=after['task'],finalMoney=consumed,gate=gate.snapshot(),complete=True)
 except BaseException as error:
  failure=error;report.update(error=str(error),errorType=type(error).__name__)
  if server and task:
   try:save(folder/'failure-durable.json',{'rootTask':raw_task(server.port,task),'rootShadow':raw_task(server.port,'shadow:intent-bank-router:'+task),'leafTask':raw_task(server.port,leaf_task) if leaf_task else None,'money':redis(server.port,'GET',money_key).decode() if money_key else None,'body':body_records(folder)})
   except BaseException as inspection:report['failureInspectionError']=str(inspection)
 finally:
  if capture:
   try:capture.close()
   except BaseException as error:report['cleanupErrors'].append(str(error))
  if gate:
   try:gate.close()
   except BaseException as error:report['cleanupErrors'].append(str(error))
  for node in reversed(nodes):
   try:node.stop()
   except BaseException as error:report['cleanupErrors'].append(str(error))
  if server:
   try:server.close(folder)
   except BaseException as error:report['cleanupErrors'].append(str(error))
  report.update(startedAtUtc=time.strftime('%Y-%m-%dT%H:%M:%SZ',time.gmtime(started)),elapsedSeconds=time.time()-started);save(folder/'case.json',report)
 if failure:raise failure
 require(not report['cleanupErrors'],'INACTIVE_RESOURCE_CLEANUP')
 return report

def main():
 parser=argparse.ArgumentParser(description=__doc__)
 for name in ['module','evidence','java','redis','classpath-result']:parser.add_argument('--'+name,type=Path,required=True)
 parser.add_argument('--cases',default='warm-query')
 args=parser.parse_args();args.evidence.mkdir(parents=True,exist_ok=False);report={'complete':False,'cases':{},'scope':__doc__};code=1
 try:
  cp=[Path(p) for p in strict_json(args.classpath_result.read_bytes())['classpath']];require(all(p.exists() for p in cp),'INACTIVE_CLASSPATH')
  compiled=args.evidence/'compiled';compiled.mkdir();compile_args=args.evidence/'javac.args'
  sources=[args.module/'src/test/java/bankjoint/testsupport/BankJointRecoveryProcess.java',Path(__file__).parent/'fixtures/BankCallbackVerificationProcess.java']
  argfile(compile_args,['-parameters','-encoding','UTF-8','-cp',os.pathsep.join(map(str,cp)),'-d',str(compiled),*map(str,sources)])
  report['compile']=run_process([str(args.java.with_name('javac.exe')),'@'+str(compile_args)],args.evidence/'compile.log');require(report['compile']['actual_exit']==0,'INACTIVE_COMPILE')
  java_args=args.evidence/'java.args';argfile(java_args,['-Downed.callback-loopback=true','-cp',os.pathsep.join(map(str,[compiled,*cp]))])
  for name in args.cases.split(','):
   require(name in ['warm-query','warm-stream','cold-query','cold-stream'],'INACTIVE_UNKNOWN_CASE')
   try:report['cases'][name]=case(args,name,java_args,compiled)
   except BaseException:
    path=args.evidence/name/'case.json';require(path.is_file(),'INACTIVE_CASE_ORIGINAL_MISSING');report['cases'][name]=strict_json(path.read_bytes());break
  report['complete']=len(report['cases'])==len(args.cases.split(',')) and all(v['complete'] and not v['cleanupErrors'] for v in report['cases'].values());code=0 if report['complete'] else 1
 except BaseException as error:report.update(error=str(error),errorType=type(error).__name__)
 save(args.evidence/'result.json',report);return code
if __name__=='__main__':raise SystemExit(main())
