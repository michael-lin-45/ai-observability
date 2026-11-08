"""P04 pre-confirmation Root/shared Redis outage. Owned SDK HTTP fixture; no native/funds signoff."""
import argparse, datetime, hashlib, json, os, shutil, socket, sys, time, uuid
from pathlib import Path
from types import SimpleNamespace
import jiuwen_candidate_build as build
import jiuwen_bank_sdk_durable_push as bank
from jiuwen_bank_sdk_callback_cancel import raw_task
from jiuwen_confirmation_joint_recovery import free_port, request, task_state
from jiuwen_money_http import redis, send, task_updates, await_pending, await_events
from jiuwen_restricted_recovery import require, frozen_event_payloads
from jiuwen_sdk_terminal_store_http import wire_call
from jiuwen_shadow_first_create import argfile, strict_json

CASES=('fault-query','fault-stream','healthy-query','healthy-stream')
def save(p,v): build.write(p,v)
def now(): return datetime.datetime.now(datetime.timezone.utc).isoformat()
def bodies(folder):
 p=folder/'body.jsonl'
 return [strict_json(line.encode()) for line in p.read_text('utf-8').splitlines()] if p.exists() else []
def count(folder):return sum(r.get('event')=='BODY_ENTER' for r in bodies(folder))
def frames(raw,stream):
 if raw.lstrip().startswith(b'{'):return [strict_json(raw)]  # SDK may reject before opening SSE.
 return [strict_json(line[5:].strip()) for line in raw.splitlines() if line.startswith(b'data:') and line[5:].strip()!=b'[DONE]'] if stream else [strict_json(raw)] if raw else []

def run_case(args,name,cp):
 folder=args.evidence/name;folder.mkdir();temp=folder/'temp';temp.mkdir();nodes=[];server=relay=None;started=time.monotonic();r=dict(case=name,status='NOT_RUN',startedAtUtc=now(),cleanupErrors=[])
 mode,leg=name.split('-');stream=leg=='stream';java_args=folder/'java.args';argfile(java_args,['-Xmx256m','-XX:ActiveProcessorCount=2','-Downed.callback-loopback=true','-Dfile.encoding=UTF-8','-Djava.io.tmpdir='+str(temp),'-cp',os.pathsep.join(cp)])
 try:
  server=bank.AofRedis(folder,args.redis);rp,lp=free_port(),free_port();relay=bank.Relay(rp,folder,server.port);relay.mode='forward';sid='root-store-'+uuid.uuid4().hex[:12];r['sid']=sid
  for role,port in [('leaf',lp),('root',rp)]:
   node=bank.DurableNode(folder,role,1,port,lp,rp,relay.port,server.port,java_args,args.evidence,args.java);nodes.append(node);ready=node.await_ready();r[role+'Ready']=ready;r[role+'Loaded']=bank.assert_loaded(args,ready)
  raw,initial=send(rp,sid,'向张三转账100元',False);(folder/'initial-wire.txt').write_text(raw,encoding='utf-8');rt=task_updates(initial)[-1]['id'];require(task_state(task_updates(initial)[-1])=='input-required','STORE_INITIAL_NOT_WAITING')
  state=request(f'http://127.0.0.1:{rp}/owned/state?task={rt}');lt=state['shadow']['metadata']['_remote_batch']['members'][0]['remoteTaskId'];await_pending(lp,lt);r.update(rootTask=rt,leafTask=lt)
  save(folder/'identities.json',dict(rootTask=rt,leafTask=lt));keys=redis(server.port,'KEYS','bank:money-execution:v1:*');require(len(keys)==1,'STORE_PERMIT_COUNT');key=keys[0].decode();permit=redis(server.port,'GET',key);require(strict_json(permit)['state']=='PREPARED','STORE_NOT_PREPARED');require(count(folder)==0,'STORE_PREMATURE_BODY')
  await_events(folder/'root/outbox.db',sid,1);waiting=frozen_event_payloads(folder/'root/outbox.db',sid);before=dict(root=raw_task(server.port,rt),leaf=raw_task(server.port,lt),permit=permit.decode(),waiting=waiting);save(folder/'before.json',before)
  if mode=='fault':
   r['stoppedRedisPid']=server.process.pid;server.stop();require(server.process.poll() is not None,'STORE_REDIS_STILL_RUNNING')
   try:
    with socket.create_connection(('127.0.0.1',server.port),timeout=1):closed=False
   except OSError:closed=True
   require(closed,'STORE_REDIS_PORT_NOT_CLOSED');r['portClosed']=True
   wire=wire_call(rp,sid,rt,stream,folder);r['wire']=wire;r['bodyDuringOutage']=count(folder)
   # Restore the same owned AOF only after the client attempt ended; never replay its input.
   server.start();r['restoredRedisPid']=server.process.pid;time.sleep(3)
   after=dict(root=raw_task(server.port,rt),leaf=raw_task(server.port,lt),permit=redis(server.port,'GET',key).decode(),waiting=frozen_event_payloads(folder/'root/outbox.db',sid));save(folder/'after.json',after)
   r['bodyAfterRestore']=count(folder);r['rootSdkReadAfter']=request(f'http://127.0.0.1:{rp}/owned/state?task={rt}')['task'];r['leafSdkReadAfter']=request(f'http://127.0.0.1:{lp}/owned/state?task={lt}')['task']
   require(after==before,'STORE_ORIGINALS_CHANGED');require(r['bodyDuringOutage']==r['bodyAfterRestore']==0,'STORE_OUTAGE_ENTERED_BODY');require(redis(server.port,'KEYS','bank:money-execution:v1:*')==keys and redis(server.port,'TTL',key)==-1,'STORE_PERMISSION_CHANGED')
   require(task_state(r['rootSdkReadAfter'])==task_state(r['leafSdkReadAfter'])=='input-required','STORE_SDK_WAITING_CHANGED')
   observed=frames((folder/'fault-wire.txt').read_bytes(),stream);r['clientFrames']=observed
   require(bool(observed) and all(f.get('id')==wire['requestId'] and isinstance(f.get('error'),dict) and f['error'].get('code')==-32603 for f in observed),'STORE_CLIENT_DIAGNOSTIC_MISSING')
  else:
   raw,confirmed=send(rp,sid,'确认',stream,rt);(folder/'confirm-wire.txt').write_text(raw,encoding='utf-8');r['confirmedFrames']=confirmed
   def done():
    a,b=raw_task(server.port,rt),raw_task(server.port,lt)
    return dict(root=a,leaf=b) if task_state(a)==task_state(b)=='completed' else None
   r['finalTasks']=bank.wait(done,'STORE_HEALTHY_NOT_COMPLETE',40);bank.body_once(folder);final=redis(server.port,'GET',key);r['permitAfter']=strict_json(final);require(r['permitAfter']['state']=='CONSUMED','STORE_HEALTHY_NOT_CONSUMED');r['moneyKeysAfter']=[k.decode() for k in redis(server.port,'KEYS','bank:money-execution:v1:*')];r['permitTtlAfter']=redis(server.port,'TTL',key);require(r['moneyKeysAfter']==[key] and r['permitTtlAfter']==-1 and r['permitAfter']['binding']==strict_json(permit)['binding'],'STORE_HEALTHY_PERMISSION_IDENTITY_CHANGED');await_events(folder/'root/outbox.db',sid,2);events=frozen_event_payloads(folder/'root/outbox.db',sid);require(all(events.get(k)==v for k,v in waiting.items()),'STORE_HEALTHY_WAITING_CHANGED');r['bodyFinal']=count(folder)
  r['status']='PASS'
 except BaseException as error:r.update(status='FAIL',errorType=type(error).__name__,error=str(error))
 finally:
  if relay:
   try:relay.close()
   except BaseException as e:r['cleanupErrors'].append(str(e))
  for node in reversed(nodes):
   try:node.stop()
   except BaseException as e:r['cleanupErrors'].append(str(e))
  if server and server.process.poll() is None:
   try:server.stop()
   except BaseException as e:r['cleanupErrors'].append(str(e))
  r.update(seconds=time.monotonic()-started,endedAtUtc=now());save(folder/'case.json',r)
 return r

def main():
 p=argparse.ArgumentParser(description=__doc__)
 for name in ['baseline','evidence','java','redis']:p.add_argument('--'+name,type=Path,required=True)
 args=p.parse_args();args.evidence=args.evidence.absolute();args.evidence.mkdir();base=args.baseline
 result=strict_json((base/'b2/result.json').read_bytes());actual=strict_json((base/'g2/receipt.json').read_bytes());require(result['complete'] and actual['actual_exit']==0 and not actual['ownedStillRunning'],'STORE_BASELINE_NOT_QUALIFIED')
 args.repository=base/'repository02';repo_before=build.cache_manifest(args.repository);lock=strict_json((base/'bank-dependency-source-lock.json').read_bytes());args.dependency_lock=base/'bank-dependency-source-lock.json'
 for k in ['runtime','solution','core']:setattr(args,k,Path(lock['sources'][k]['path']))
 bank.verify_dependency_source_lock(args)
 original_cp=strict_json((base/'b2/classpath.json').read_bytes())['classpath'];cp=[];copied=[]
 for index,item in enumerate(original_cp):
  if not item.strip() or item=='.':continue  # XML trailing classpath separator is not a source directory.
  source=Path(item)
  if source.is_dir():
   target=args.evidence/'qualified-classes'/str(index);manifest=build.complete_tree_manifest(source);target.mkdir(parents=True)
   for n,h in manifest.items():
    dst=build.filesystem_path(target/n);dst.parent.mkdir(parents=True,exist_ok=True);shutil.copyfile(build.filesystem_path(source/n),dst);require(build.sha(dst)==h,'STORE_CLASS_COPY_DRIFT')
   copied.append(dict(origin=str(source),copy=str(target),files=manifest));cp.append(str(target))
  else:require(source.is_relative_to(args.repository),'STORE_FOREIGN_DEPENDENCY');cp.append(str(source))
 inputs={str(Path(m.__file__).resolve()):build.sha(Path(m.__file__)) for n,m in sys.modules.copy().items() if n.startswith('jiuwen_') and getattr(m,'__file__',None)};inputs[str(Path(__file__).resolve())]=build.sha(Path(__file__))
 save(args.evidence/'inputs.json',dict(argv=[sys.executable,*sys.argv],cwd=str(Path.cwd()),baseline=str(base),baselineResultSha256=build.sha(base/'b2/result.json'),baselineActualSha256=build.sha(base/'g2/receipt.json'),copiedClasses=copied,driverSources=inputs,dependencies=repo_before,classpath=cp,scope='Owned current SDK bank fixture; Root/shared Redis pre-confirmation outage only; no public-app/native/funds/exactly-once claim'))
 started=time.monotonic();rows={name:run_case(args,name,cp) for name in CASES};stable=repo_before==build.cache_manifest(args.repository) and all(build.sha(Path(n))==h for n,h in inputs.items()) and all(build.complete_tree_manifest(Path(x['copy']))==x['files']==build.complete_tree_manifest(Path(x['origin'])) for x in copied)
 complete=stable and all(r['status']=='PASS' and not r['cleanupErrors'] for r in rows.values());save(args.evidence/'result.json',dict(complete=complete,cases=rows,inputsStable=stable,seconds=time.monotonic()-started));print(json.dumps(dict(complete=complete,cases={n:r['status'] for n,r in rows.items()})));return 0 if complete else 1

if __name__=='__main__':raise SystemExit(main())
