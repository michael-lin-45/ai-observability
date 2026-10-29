"""T11 owned native restart driver; preserve keys, TaskStore, checkpoint and outbox."""
from pathlib import Path
import json,time,socket,hashlib,urllib.request,argparse,importlib.util
parser=argparse.ArgumentParser(description='Restart this owned root/transfer/Redis and verify persistent bytes plus fresh root discovery. No acceptance signoff.')
parser.add_argument('--evidence',type=Path,required=True)
parser.add_argument('--redis-port',type=int,required=True)
args=parser.parse_args();D=args.evidence;N=D/'native'
guard_path=Path(__file__).resolve().parents[2]/'scripts/observability/run-jiuwen-native-window.py'
spec=importlib.util.spec_from_file_location('native_guard',guard_path);guard=importlib.util.module_from_spec(spec);spec.loader.exec_module(guard)
def control(action,roles):
 ident=action+str(time.time_ns());req=N/'control'/(ident+'.request.json');result=req.with_name(ident+'.result.json');guard.publish_json(req,{'id':ident,'action':action,'roles':roles});end=time.monotonic()+70
 while not result.exists():
  if time.monotonic()>end:raise TimeoutError('CONTROL_TIMEOUT')
  time.sleep(.1)
 data=guard.read_control_result(result,ident)
 outcomes=guard.validate_action_evidence(data,action,roles)
 print('CONTROL',action,roles,json.dumps(outcomes,sort_keys=True),flush=True)
def redis(*parts):
 s=socket.create_connection(('127.0.0.1',args.redis_port));f=s.makefile('rb');s.sendall(('*'+str(len(parts))+'\r\n'+''.join('$'+str(len(a.encode()))+'\r\n'+a+'\r\n' for a in parts)).encode())
 def read():
  tag=f.read(1);line=f.readline().rstrip(b'\r\n')
  if tag==b'*':return [read() for _ in range(int(line))]
  if tag==b'$':
   n=int(line)
   if n<0:return None
   value=f.read(n);f.read(2);return value
  if tag==b':':return int(line)
  if tag==b'-':raise RuntimeError('REDIS_ERROR')
  return line.decode()
 try:return read()
 finally:f.close();s.close()
def snapshot():
 keys=redis('KEYS','*');return {k.decode():hashlib.sha256(redis('DUMP',k.decode())).hexdigest() for k in keys}
before=snapshot();assert before,'PERSISTENT_STATE_ABSENT';control('stop',['intent','transfer']);assert redis('SAVE')=='OK';control('restart',['redis']);end=time.monotonic()+20
while True:
 try:
  after=snapshot();break
 except ConnectionError:
  if time.monotonic()>end:raise
  time.sleep(.1)
assert after==before,'REDIS_PERSISTED_BYTES_CHANGED'
(D/('restart-'+str(time.time_ns())+'.json')).write_text(json.dumps({'before':before,'after':after,'same':True},indent=2));print('REDIS_RESTART_EQUAL_KEYS',len(after),flush=True)
rootlog=N/'intent.log';offset=len(rootlog.read_text(encoding='utf-8',errors='replace')) if rootlog.exists() else 0
control('start',['intent','transfer']);end=time.monotonic()+100
for port in [18200,18202]:
 while True:
  try:
   with urllib.request.urlopen('http://127.0.0.1:'+str(port)+'/.well-known/agent-card.json',timeout=2) as r:assert r.status==200
   break
  except Exception:
   if time.monotonic()>end:raise TimeoutError('AGENT_CARD_NOT_READY')
   time.sleep(.5)
while True:
 text=rootlog.read_text(encoding='utf-8',errors='replace')
 if guard.registry_ready(text,offset,['transfer-agent']):break
 if time.monotonic()>end:raise TimeoutError('ROOT_REMOTE_REGISTRY_NOT_READY')
 time.sleep(.3)
print('ROOT_TRANSFER_RESTART_AND_REGISTRY_READY',flush=True)
