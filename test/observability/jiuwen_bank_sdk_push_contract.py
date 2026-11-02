"""Audit actual SDK push delivery; missing automatic recovery remains FAIL-OPEN."""
import argparse,copy,hashlib,http.client,json,os,threading,time,uuid
from http.server import BaseHTTPRequestHandler,ThreadingHTTPServer
from pathlib import Path
from jiuwen_bank_sdk_inactive_callback import idle,root_confirm,body_once,body_records
from jiuwen_bank_sdk_callback_cancel import journal,raw_task,wait,save
from jiuwen_confirmation_joint_recovery import Node,free_port,task_state,request,checkpoint_rows
from jiuwen_money_http import OwnedRedis,redis,send,task_updates,await_events
from jiuwen_restricted_recovery import require,frozen_event_payloads,retained_event_payloads
from jiuwen_shadow_first_create import argfile,run_process,strict_json

class CallbackRelay:
 """Fixed owned Root target; inject delay/503, forward original bytes without synthesis."""
 def __init__(self,root_port,folder,mode):
  self.mode=mode;self.folder=folder;self.lock=threading.Lock();self.events=[];self.errors=[];self.closed=False
  self.arrived=threading.Event();self.release=threading.Event();self.replied=threading.Event();owner=self
  class Handler(BaseHTTPRequestHandler):
   def log_message(self,*args):pass
   def do_POST(self):
    connection=None
    try:
     size=int(self.headers['Content-Length']);require(0<size<=1048576,'PUSH_RELAY_SIZE')
     raw=self.rfile.read(size);require(len(raw)==size,'PUSH_RELAY_TRUNCATED')
     payload=strict_json(raw)
     with owner.lock:
      index=len(owner.events);mode=owner.mode
      (folder/f'callback-{index}-request.bin').write_bytes(raw)
      event={'index':index,'requestSha256':hashlib.sha256(raw).hexdigest(),'notificationId':payload['notificationId'],'mode':mode,'forwarded':False,'status':None}
      owner.events.append(event)
     owner.arrived.set()
     if mode=='blocked':
      require(owner.release.wait(30),'PUSH_RELAY_RELEASE_TIMEOUT')
      mode='unavailable' if owner.closed else 'forward'
     if mode=='unavailable':status,response=503,b'{"error":"owned receiver unavailable"}'
     else:
      require(mode=='forward' and self.path=='/a2a/push-notifications/callback','PUSH_RELAY_TARGET')
      connection=http.client.HTTPConnection('127.0.0.1',root_port,timeout=25)
      connection.request('POST',self.path,raw,{'Content-Type':'application/json','X-A2A-Notification-Id':payload['notificationId']})
      reply=connection.getresponse();response=reply.read();status=reply.status
      with owner.lock:event['forwarded']=True
     (folder/f'callback-{index}-response.bin').write_bytes(response)
     self.send_response(status);self.send_header('Content-Type','application/json');self.send_header('Content-Length',str(len(response)));self.end_headers();self.wfile.write(response)
     with owner.lock:event.update(status=status,responseSha256=hashlib.sha256(response).hexdigest())
     owner.replied.set()
    except BaseException as error:
     with owner.lock:owner.errors.append(type(error).__name__+':'+str(error))
    finally:
     if connection:connection.close()
  class Server(ThreadingHTTPServer):
   daemon_threads=False
   allow_reuse_address=False
  self.server=Server(('127.0.0.1',0),Handler);self.port=self.server.server_port
  self.thread=threading.Thread(target=self.server.serve_forever,name='owned-push-relay');self.thread.start()
 def healthy(self):
  with self.lock:self.mode='forward'
 def snapshot(self):
  with self.lock:return copy.deepcopy({'events':self.events,'errors':self.errors,'closed':self.closed,'threadStopped':not self.thread.is_alive()})
 def close(self):
  self.closed=True;self.release.set();self.server.shutdown();self.server.server_close();self.thread.join(5)
  result=self.snapshot();save(self.folder/'relay.json',result)
  require(result['threadStopped'] and not result['errors'],'PUSH_RELAY_CLEANUP')

def probe(port,task):return request(f'http://127.0.0.1:{port}/owned/push?task={task}')

def case(args,name,java_args,compiled):
 folder=args.evidence/name;folder.mkdir();nodes=[];server=relay=None;root_task=leaf_task=money_key=None;started=time.time()
 report={'case':name,'auditComplete':False,'contractStatus':'NOT_RUN','cleanupErrors':[]};failure=None
 try:
  server=OwnedRedis(folder,args.redis);rp,lp=free_port(),free_port();sid='push-'+uuid.uuid4().hex[:12];report['sid']=sid
  relay=CallbackRelay(rp,folder,'blocked' if name=='automatic' else 'unavailable')
  leaf=Node(folder,'leaf',1,lp,lp,server.port,java_args,args.module,args.java,money_enabled=True,strict_delivery=True);nodes.append(leaf);report['leafReady']=leaf.await_ready()
  root=Node(folder,'root',1,rp,lp,server.port,java_args,args.module,args.java,strict_delivery=True);nodes.append(root);report['rootReady']=root.await_ready()
  for role in ['rootReady','leafReady']:
   for cls in ['bankjoint.testsupport.BankJointRecoveryProcess','bankjoint.testsupport.BankJointRecoveryProcess$Inspection']:
    require(report[role]['loadedClasses'][cls]['sha256']==hashlib.sha256((compiled/(cls.replace('.','/')+'.class')).read_bytes()).hexdigest(),'PUSH_ACTUAL_FIXTURE_CLASS')
  raw,frames=send(rp,sid,'向张三转账100元',False);(folder/'initial-wire.txt').write_text(raw,encoding='utf-8')
  first=task_updates(frames)[-1];require(task_state(first)=='input-required','PUSH_INITIAL_WAIT');root_task=first['id'];report['rootTask']=root_task
  report['initialJournal']=journal(server.port,'intent-bank-router',root_task,1)
  shadow=raw_task(server.port,'shadow:intent-bank-router:'+root_task);member=shadow['metadata']['_remote_batch']['members'][0];leaf_task=member['remoteTaskId'];report['leafTask']=leaf_task
  save(folder/'identities.json',{'rootTask':root_task,'leafTask':leaf_task})
  await_events(folder/'root/outbox.db',sid,1);original_events=frozen_event_payloads(folder/'root/outbox.db',sid)
  keys=redis(server.port,'KEYS','bank:money-execution:v1:*');require(len(keys)==1,'PUSH_MONEY_COUNT');money_key=keys[0].decode();prepared=strict_json(redis(server.port,'GET',money_key));require(prepared['state']=='PREPARED','PUSH_NOT_PREPARED')
  require(not any(r['event'] in ('BODY_ENTER','BODY_RETURN') for r in body_records(folder)),'PUSH_INITIAL_BODY')
  confirmation={'jsonrpc':'2.0','id':uuid.uuid4().hex,'method':'SendMessage','params':{'message':{'role':'ROLE_USER','taskId':root_task,'contextId':sid,'messageId':uuid.uuid4().hex,'parts':[{'kind':'text','text':'确认'}]},'configuration':{'returnImmediately':False},'metadata':{'runtime.a2a.callbackUrl':f'http://127.0.0.1:{relay.port}/a2a/push-notifications/callback'}}}
  save(folder/'confirmation-request.json',confirmation);confirmed=root_confirm(rp,confirmation,folder,False)
  require(task_state(confirmed)=='input-required' and confirmed['id']==root_task,'PUSH_ROOT_NOT_WAITING')
  report['waitingJournal']=journal(server.port,'intent-bank-router',root_task,2);report['inactiveBeforeDelivery']=idle(rp,root_task)
  require(relay.arrived.wait(20),'PUSH_NO_ORIGINAL_HTTP')
  wait(lambda:task_state(raw_task(server.port,leaf_task))=='completed','PUSH_LEAF_NOT_COMPLETED',20)
  report['body']=body_once(folder);consumed=strict_json(redis(server.port,'GET',money_key));require(consumed['state']=='CONSUMED' and consumed['binding']==prepared['binding'],'PUSH_MONEY_IDENTITY')
  report['rootCoreBefore']=request(f'http://127.0.0.1:{rp}/owned/session?sid={sid}');core=report['rootCoreBefore'];tools=core['corePendingData']['interruptedTools']
  require(core['corePending'] is True and len(tools)==1 and tools[0]['toolCall']['id']==member['toolCallId'],'PUSH_ORIGINAL_CORE_WAIT')
  latest=raw_task(server.port,'shadow:intent-bank-router:'+root_task)['metadata']['_remote_batch']['members'][0]
  completed=raw_task(server.port,leaf_task);save(folder/'verify-input.json',{'binding':latest['businessResultBinding'],'task':completed})
  verification=run_process([str(args.java),'@'+str(java_args),'bankjoint.testsupport.BankCallbackVerificationProcess',str(folder/'verify-input.json')],folder/'verify.log');require(verification['actual_exit']==0,'PUSH_SIGNED_ORIGINAL_INVALID');report['signatureVerification']=verification
  def durable():
   return {'rootTask':raw_task(server.port,root_task),'shadow':raw_task(server.port,'shadow:intent-bank-router:'+root_task),'leafTask':raw_task(server.port,leaf_task),'rootJournal':journal(server.port,'intent-bank-router',root_task,2),'leafJournal':journal(server.port,'transfer-agent',leaf_task,2),'money':redis(server.port,'GET',money_key).decode(),'body':[r for r in body_records(folder) if r['event']!='COUNTER_READY'],'events':frozen_event_payloads(folder/'root/outbox.db',sid),'core':{r:checkpoint_rows(folder/r/'core.db') for r in ['root','leaf']}}
  if name=='automatic':
   relay.release.set();require(relay.replied.wait(25),'PUSH_ORIGINAL_HTTP_NOT_REPLIED')
   wait(lambda:task_state(raw_task(server.port,root_task))=='completed','PUSH_AUTO_ROOT_NOT_COMPLETED',25)
   report['finalJournal']=journal(server.port,'intent-bank-router',root_task,3);journal(server.port,'transfer-agent',leaf_task,2);idle(rp,root_task)
   report['rootCoreAfter']=request(f'http://127.0.0.1:{rp}/owned/session?sid={sid}');require(report['rootCoreAfter']['corePending'] is False,'PUSH_CORE_NOT_RESUMED')
   events=relay.snapshot()['events'];require(len(events)==1 and events[0]['forwarded'] and events[0]['status']==200,'PUSH_NOT_ORIGINAL_AUTO_FORWARD')
   report['pushAfter']=probe(lp,leaf_task);records=report['pushAfter']['records'];require(len(records)==1 and records[0]['attempts']==1 and records[0]['isSuccess'] is True,'PUSH_SUCCESS_RECORD')
   retained_event_payloads(original_events,frozen_event_payloads(folder/'root/outbox.db',sid),1);report['contractStatus']='PASS'
  else:
   require(relay.replied.wait(20),'PUSH_503_NOT_REPLIED');journal(server.port,'transfer-agent',leaf_task,2)
   report['pushBefore']=probe(lp,leaf_task);require(report['pushBefore']['configCount']==1 and len(report['pushBefore']['records'])==1 and report['pushBefore']['records'][0]['isSuccess'] is False,'PUSH_FAILED_RECORD_MISSING')
   before=durable();save(folder/'before-recovery.json',before)
   if name=='restart':
    leaf.stop();nodes.remove(leaf);relay.healthy()
    leaf=Node(folder,'leaf',2,lp,lp,server.port,java_args,args.module,args.java,money_enabled=True,strict_delivery=True);nodes.append(leaf);report['leafRestartReady']=leaf.await_ready()
    require(report['leafRestartReady']['pid']!=report['leafReady']['pid'],'PUSH_LEAF_NOT_NEW_PROCESS')
   else:relay.healthy()
   observe_start=time.monotonic();deadline=observe_start+args.observe_seconds;samples=[]
   while time.monotonic()<deadline:
    samples.append({'elapsedSeconds':time.monotonic()-observe_start,'httpRequests':len(relay.snapshot()['events'])});time.sleep(.05)
   report['observation']={'elapsedSeconds':time.monotonic()-observe_start,'requestedSeconds':args.observe_seconds,'samples':samples}
   report['pushAfter']=probe(lp,leaf_task);after=durable();save(folder/'after-recovery.json',after)
   events=relay.snapshot()['events'];report['observedHttpRequests']=len(events)
   # Audit the existing implementation without manufacturing a retry or a Root callback.
   require(before==after and len(events)==1 and events[0]['status']==503,'PUSH_AUDIT_BEHAVIOR_CHANGED')
   if name=='restart':require(report['pushAfter']['configCount']==0 and report['pushAfter']['records']==[],'PUSH_EXPECTED_MEMORY_STATE_NOT_LOST')
   else:require(report['pushAfter']==report['pushBefore'],'PUSH_FAILURE_RECORD_CHANGED_WITHOUT_SEND')
   report['contractStatus']='FAIL-OPEN';report['gap']='NO_DURABLE_CONFIG_OR_STARTUP_DELIVERY' if name=='restart' else 'NO_AUTOMATIC_RETRY_OBSERVED_OR_SCHEDULED'
  body_once(folder);require(strict_json(redis(server.port,'GET',money_key))==consumed,'PUSH_MONEY_CHANGED')
  require(redis(server.port,'KEYS','bank:money-execution:v1:*')==keys and redis(server.port,'TTL',money_key)==-1,'PUSH_MONEY_DUPLICATED_OR_EXPIRED')
  report.update(auditComplete=True,finalRootTask=raw_task(server.port,root_task),finalLeafTask=raw_task(server.port,leaf_task),money=consumed)
 except BaseException as error:
  failure=error;report.update(error=str(error),errorType=type(error).__name__)
 finally:
  if relay:
   try:relay.close();report['relay']=relay.snapshot()
   except BaseException as error:report['cleanupErrors'].append(str(error))
  for node in reversed(nodes):
   try:node.stop()
   except BaseException as error:report['cleanupErrors'].append(str(error))
  if server:
   try:server.close(folder)
   except BaseException as error:report['cleanupErrors'].append(str(error))
  report.update(startedAtUtc=time.strftime('%Y-%m-%dT%H:%M:%SZ',time.gmtime(started)),elapsedSeconds=time.time()-started);save(folder/'case.json',report)
 if failure:raise failure
 require(not report['cleanupErrors'],'PUSH_OWNED_CLEANUP')
 return report

def main():
 parser=argparse.ArgumentParser(description=__doc__)
 for name in ['module','evidence','java','redis','classpath-result']:parser.add_argument('--'+name,type=Path,required=True)
 parser.add_argument('--cases',default='automatic,unavailable,restart');parser.add_argument('--observe-seconds',type=float,default=2.2)
 args=parser.parse_args();require(2<=args.observe_seconds<=30,'PUSH_OBSERVATION_WINDOW');args.evidence.mkdir(parents=True,exist_ok=False);report={'complete':False,'contractComplete':False,'cases':{}}
 try:
  cp=[Path(p) for p in strict_json(args.classpath_result.read_bytes())['classpath']];require(all(p.exists() for p in cp),'PUSH_CLASSPATH')
  compiled=args.evidence/'compiled';compiled.mkdir();compile_args=args.evidence/'javac.args';sources=[args.module/'src/test/java/bankjoint/testsupport/BankJointRecoveryProcess.java',Path(__file__).parent/'fixtures/BankCallbackVerificationProcess.java']
  argfile(compile_args,['-parameters','-encoding','UTF-8','-cp',os.pathsep.join(map(str,cp)),'-d',str(compiled),*map(str,sources)])
  report['compile']=run_process([str(args.java.with_name('javac.exe')),'@'+str(compile_args)],args.evidence/'compile.log');require(report['compile']['actual_exit']==0,'PUSH_COMPILE')
  java_args=args.evidence/'java.args';argfile(java_args,['-Downed.callback-loopback=true','-cp',os.pathsep.join(map(str,[compiled,*cp]))])
  names=args.cases.split(',');require(len(set(names))==len(names) and set(names)<=set(['automatic','unavailable','restart']),'PUSH_UNKNOWN_CASE')
  for name in names:
   try:report['cases'][name]=case(args,name,java_args,compiled)
   except BaseException:
    p=args.evidence/name/'case.json';require(p.exists(),'PUSH_CASE_ORIGINAL_MISSING');report['cases'][name]=strict_json(p.read_bytes());break
  report['complete']=len(report['cases'])==len(names) and all(c['auditComplete'] and not c['cleanupErrors'] for c in report['cases'].values())
  report['contractComplete']=report['complete'] and all(c['contractStatus']=='PASS' for c in report['cases'].values())
 except BaseException as error:report.update(error=str(error),errorType=type(error).__name__)
 save(args.evidence/'result.json',report)
 return 0 if report['contractComplete'] else 1
if __name__=='__main__':raise SystemExit(main())
