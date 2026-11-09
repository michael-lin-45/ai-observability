"""D93 native Root/query client reset after private SDK durable WORKING; healthy control; no UI or funds.
The recorder forwards original bytes and the backend's actual status/body; it never ACKs events itself.
"""
from pathlib import Path
from datetime import datetime,timezone,timedelta
import argparse,base64,hashlib,http.cookiejar,http.server,importlib.util,json,os,psutil,secrets,shutil,socket,sqlite3,subprocess,sys,threading,time,urllib.request,urllib.error,urllib.parse,yaml
W=Path('D:/GitHub/worktrees/mobile-ai-bank-demo-integration-1101');sys.path.insert(0,str(W/'test/observability'))
from jiuwen_money_http import redis
from jiuwen_owned_client_abort import abort_owned_socket
parser=argparse.ArgumentParser(description=__doc__);parser.add_argument('--config-folder',type=Path,required=True);parser.add_argument('--label',required=True);cliArgs=parser.parse_args();root=cliArgs.config_folder.absolute();read=lambda p:json.loads(Path(p).read_text(encoding='utf-8'))
now=lambda:datetime.now(timezone.utc).isoformat()
def sha(p):
 with Path(p).open('rb') as f:return hashlib.file_digest(f,'sha256').hexdigest()
def write(p,v):
 with Path(p).open('x',encoding='utf-8') as f:json.dump(v,f,indent=2,ensure_ascii=False)
def replace(p,v):Path(p).write_text(json.dumps(v,indent=2,ensure_ascii=False)+'\n',encoding='utf-8')
scenario='query-admission-outage';enabled=True;roles=['balance','transfer','wealth-advisor','wealth-purchase','general-assistant'];allRoles=roles+['intent']
label=cliArgs.label;assert label.startswith('run-') and label.replace('-','').isalnum()
out=root/label;out.mkdir();(out/'temp').mkdir();(out/'wire').mkdir();(out/'redis').mkdir()
inputs=read(root/'inputs.json');ports=read(root/'endpoints.json');profile=read(root/'durable-profile.json')
for name in ['backend','redis']:assert sha(inputs[name])==inputs[name+'Sha256']
for value in inputs['artifacts'].values():assert sha(value['path'])==value['sha256']
assert all(sha(root/name)==digest for name,digest in inputs['frozenFiles'].items())
assert sha(inputs['metricDecoderArgs'])==inputs['metricDecoderArgsSha256']
assert sha(inputs['helperReference']['path'])==inputs['helperReference']['sha256']
spec=importlib.util.spec_from_file_location('deploy',inputs['deploymentHelper']);deploy=importlib.util.module_from_spec(spec);spec.loader.exec_module(deploy)
profile=deploy.public_profile(ports,os.urandom(32).hex(),'BUSINESS_ARTIFACTS_V2','DELAY_REMOTE_FINAL_V2',1000)
write(out/'durable-profile.json',profile)
assert sha(inputs['deploymentHelper'])==inputs['deploymentHelperSha256']
receipt={'startedAt':now(),'scope':inputs['scope'],'inputsSha256':sha(root/'inputs.json'),'sourceSha256':sha(__file__),
 'launches':[],'requests':[],'forwarded':[],'error':None,'CoreExternalSmoke':'BLOCKED/NOT_RUN','formalNetChange':0,'runtimeProfileSha256':sha(out/'durable-profile.json'),'scenario':scenario,'recommendationV1Enabled':enabled,'activeRoles':allRoles,'inactiveRoles':[]}
available=psutil.virtual_memory().available;receipt['memoryGate']={'availableBytes':available,'requiredBytes':3200*1024**2}
if available<3200*1024**2:
 receipt['error']={'type':'ResourceGate','message':'available memory below 3200 MiB; no services started'};write(out/'receipt.json',receipt);sys.exit(2)
def bound(port):
 with socket.socket() as s:s.settimeout(.1);return s.connect_ex(('127.0.0.1',port))==0
activePorts=[ports[r] for r in allRoles+['redis','reranker','backend','collectorHttp','gateway']]+[inputs['managementPort']]
assert all(not bound(port) for port in activePorts)
assert sha(inputs['modelDefaults'])==inputs['modelDefaultsSha256']
defaults=yaml.safe_load(Path(inputs['modelDefaults']).read_text(encoding='utf-8-sig'));local=yaml.safe_load((W/'config/application-local.yml').read_text(encoding='utf-8-sig'))
chat={**defaults['models']['chat'],**local['models']['chat']}
def resolve(v):
 v=str(v)
 if v.startswith('${') and v.endswith('}'):
  name,_,fallback=v[2:-1].partition(':');return os.environ.get(name,fallback)
 return v
key=resolve(chat['api-key']);base=resolve(chat['base-url']).rstrip('/');model=resolve(chat['model'])
assert key and base in ['https://token.sensenova.cn','https://token.sensenova.cn/v1'] and model=='sensenova-6.8-flash-lite'
if not base.endswith('/v1'):base+='/v1'
token=secrets.token_urlsafe(36);pairKey=base64.b64encode(os.urandom(32)).decode()
env={k:v for k,v in os.environ.items() if k.upper() not in {'HTTP_PROXY','HTTPS_PROXY','ALL_PROXY','NO_PROXY','JAVA_TOOL_OPTIONS','_JAVA_OPTIONS','JDK_JAVA_OPTIONS','SPRING_PROFILES_ACTIVE','SPRING_APPLICATION_JSON','SERVER__PORT'} and not k.startswith('JIUWEN_BR_PAIR_')}
env.update(NO_PROXY='*',TEMP=str(out/'temp'),TMP=str(out/'temp'),OBS_INGEST_TOKEN=token,OBS_INGEST_SYSTEMS='mobile-bank-jiuwen-java',
 BANK_DEMO_LLM_API_KEY=key,BANK_DEMO_LLM_API_BASE=base,BANK_DEMO_LLM_MODEL_NAME=model,BANK_DEMO_LLM_PROVIDER='OpenAI',
 BANK_DEMO_RERANKER_API_KEY='owned-reranker',BANK_DEMO_RERANKER_API_BASE=f"http://127.0.0.1:{ports['reranker']}",BANK_DEMO_RERANKER_MODEL_NAME='local-mock',
 OPENJIUWEN_SERVICE_OTEL_SESSION_EVENTS_TOKEN=token,JIUWEN_BR_PAIR_1=pairKey,
 OPENJIUWEN_SERVICE_MIDDLEWARE_CHECKPOINTER_TYPE='redis',OPENJIUWEN_SERVICE_MIDDLEWARE_REDIS_DEFAULT_HOST='127.0.0.1',OPENJIUWEN_SERVICE_MIDDLEWARE_REDIS_DEFAULT_PORT=str(ports['redis']))
for role in allRoles:
 for name in deploy.required_environment(profile,ports,role):
  if name not in env:env[name]='Bearer '+secrets.token_urlsafe(32) if name.endswith('_AUTHORIZATION') else base64.urlsafe_b64encode(os.urandom(32)).decode().rstrip('=')
private=out/'private';private.mkdir();who=subprocess.check_output(['whoami'],text=True).strip()
assert subprocess.run(['icacls',str(private),'/inheritance:r','/grant:r',who+':(OI)(CI)F','SYSTEM:(OI)(CI)F'],capture_output=True).returncode==0
# Keep only newly generated deployment keys for a tracked, restartable diagnostic.
# The existing cloud API key stays in its original vault and is never copied.
write(private/'generated-deployment-keys.json',{k:v for k,v in env.items() if k.startswith(('JIUWEN_PUSH_','JIUWEN_BR_PAIR_')) or k in ['OBS_INGEST_TOKEN','OPENJIUWEN_SERVICE_OTEL_SESSION_EVENTS_TOKEN']})
receipt['privateContinuationKeys']={'path':str(private/'generated-deployment-keys.json'),'sha256':sha(private/'generated-deployment-keys.json'),'acl':'current user and SYSTEM only; excluded from public evidence'}
receipt['model']={'base':base,'name':model,'proxy':'disabled','configSha256':sha(W/'config/application-local.yml'),'credentialsPersisted':False}
original=Path(inputs['backend']);originalSha=sha(original)
# Fresh H2: schema and explicit system registration, no historical database or auth copied.
import zipfile
with zipfile.ZipFile(original) as z:
 schema=z.read('BOOT-INF/classes/schema.sql').decode('utf-8');(out/'h2.jar').write_bytes(z.read('BOOT-INF/lib/h2-2.3.232.jar'))
schema+='\nINSERT INTO obs_system (system_key,display_name,status,mapping_profile,resource_service_names,deployment_environment,default_catalog_version,created_at,updated_at) VALUES (\'mobile-bank-jiuwen-java\',\'D93 isolated bank\',\'ACTIVE\',\'openjiuwen-v1\',\'["intent-bank-router","balance-agent","transfer-agent","wealth-advisor-agent","wealth-purchase-agent","general-assistant-agent"]\',\'d93-isolated\',NULL,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP);\n'
schema+='\n'+''.join("INSERT INTO obs_system_producer(producer,system_key,created_at) VALUES ('"+producer+"','mobile-bank-jiuwen-java',CURRENT_TIMESTAMP);\n" for producer in ['mobile-bank-jiuwen-java-e2e','d93-handoff-intent','d93-user-request-intent','d93-root-start-intent','d93-query-turn-intent']+['d93-'+r for r in allRoles])
(out/'init.sql').write_bytes(schema.encode('utf-8'))
import jiuwen_candidate_build as builder
init=out/'init';init.mkdir();java='C:/Program Files/Eclipse Adoptium/jdk-17.0.19.10-hotspot/bin/java.exe';dburl='jdbc:h2:file:'+(out/'observability').as_posix()+';MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_ON_EXIT=FALSE'
result=builder.owned_command([java,'-Xmx128m','-cp',str(out/'h2.jar'),'org.h2.tools.RunScript','-url',dburl,'-user','sa','-script',str(out/'init.sql')],out,env,init/'command.log');assert result['actual_exit']==0
identity={'username':'d93_readback','initial':'D93!aA7'+secrets.token_hex(12),'postChange':'D93!bB8'+secrets.token_hex(12)};write(private/'reader-identity.json',identity)
env.update(OBS_BOOTSTRAP_ADMIN_USERNAME=identity['username'],OBS_BOOTSTRAP_ADMIN_PASSWORD=identity['initial'])
receipt.update(database='fresh isolated H2; no historical auth/data copied',newFundsCalls=0,manualHuman='NOT_RUN')
owned=[];deliberatelyStopped=set();server=None;thread=None;lock=threading.Lock();opener=urllib.request.build_opener(urllib.request.ProxyHandler({}))
cookies=http.cookiejar.CookieJar();user=urllib.request.build_opener(urllib.request.ProxyHandler({}),urllib.request.HTTPCookieProcessor(cookies))
java='C:/Program Files/Eclipse Adoptium/jdk-17.0.19.10-hotspot/bin/java.exe'
def launch(role,argv,cwd,processEnv):
 with (out/(role+'.log')).open('xb') as log:p=subprocess.Popen(argv,cwd=cwd,env=processEnv,stdout=log,stderr=subprocess.STDOUT,creationflags=subprocess.CREATE_NO_WINDOW)
 birth=psutil.Process(p.pid).create_time();owned.append((role,p,birth));receipt['launches'].append({'role':role,'pid':p.pid,'birth':birth,'argv':argv,'cwd':str(cwd),'startedAt':now()});replace(out/'owned-processes.json',receipt['launches']);print('START '+role,flush=True);return p
def ready(role,port,marker=None,budget=120):
 deadline=time.monotonic()+budget
 while time.monotonic()<deadline:
  assert all(p.poll() is None or p.pid in deliberatelyStopped for _,p,_ in owned),'owned process exited before readiness'
  if bound(port) and (marker is None or marker in (out/(role+'.log')).read_text(encoding='utf-8',errors='replace')):print('READY '+role,flush=True);return
  time.sleep(.5)
 raise TimeoutError('READINESS_'+role)
class Forward(http.server.BaseHTTPRequestHandler):
 def log_message(self,*args):pass
 def do_POST(self):
  size=int(self.headers.get('Content-Length','0'))
  if size<=0 or size>16*1024**2:self.send_error(413);return
  raw=self.rfile.read(size)
  with lock:
   n=len(receipt['forwarded'])+1;entry={'number':n,'path':self.path,'receivedAt':now(),'bytes':len(raw),'sha256':hashlib.sha256(raw).hexdigest(),'contentType':self.headers.get('Content-Type','application/json'),'encoding':self.headers.get('Content-Encoding','')};receipt['forwarded'].append(entry)
   (out/'wire'/f'{n}-request.bin').write_bytes(raw)
  try:
   headers={'Content-Type':entry['contentType'],'Authorization':'Bearer '+token}
   if entry['encoding']:headers['Content-Encoding']=entry['encoding']
   req=urllib.request.Request(f"http://127.0.0.1:{ports['backend']}"+self.path,data=raw,headers=headers)
   try:
    with opener.open(req,timeout=20) as response:status=response.status;data=response.read();kind=response.headers.get('Content-Type','application/json')
   except urllib.error.HTTPError as response:status=response.code;data=response.read();kind=response.headers.get('Content-Type','application/json')
   (out/'wire'/f'{n}-response.bin').write_bytes(data);entry.update(backendStatus=status,backendResponseSha256=hashlib.sha256(data).hexdigest(),completedAt=now())
   self.send_response(status);self.send_header('Content-Type',kind);self.send_header('Content-Length',str(len(data)));self.end_headers();self.wfile.write(data)
  except BaseException as error:entry['error']=type(error).__name__;self.send_error(502)
def request(label,path,body=None,client=user,headers=None):
 req=urllib.request.Request(f"http://127.0.0.1:{ports['backend']}"+path,data=body,headers=headers or {});start=now()
 try:
  with client.open(req,timeout=15) as response:status=response.status;data=response.read()
 except urllib.error.HTTPError as response:status=response.code;data=response.read()
 (out/(label+'-response.json')).write_bytes(data);receipt['requests'].append({'label':label,'path':path,'status':status,'startedAt':start,'endedAt':now(),'responseSha256':hashlib.sha256(data).hexdigest()});return status,json.loads(data)
try:
 backendEnv=dict(env);backendEnv.update(OBS_RETENTION_DAYS='0',OBS_DEMO_SEED_BUSINESS_EVENTS='false',OBS_METRIC_QUERY_SOURCE='sql',OBS_METRIC_CACHE_ENABLED='false',OBS_ALERT_SCHEDULER_ENABLED='false',OBS_LEGACY_REALTIME_WARMUP_ENABLED='false',OBS_LEGACY_REDIS_SNAPSHOT_SYNC_ENABLED='false',SPRING_DATASOURCE_URL='jdbc:h2:file:'+(out/'observability').as_posix()+';MODE=MySQL;DATABASE_TO_LOWER=TRUE;IFEXISTS=TRUE')
 args=[java,'-Xms32m','-Xmx512m','-XX:ActiveProcessorCount=2','-Dfile.encoding=UTF-8','-Djava.net.useSystemProxies=false','-Xlog:class+load=info:file=backend-class-load.log:time,level,tags','-jar',inputs['backend'],f"--server.port={ports['backend']}",'--server.address=127.0.0.1',f"--management.server.port={inputs['managementPort']}",'--observability.ingest.span-source-v1-enabled=true','--observability.metrics.run005-range-summary-v1-enabled=false','--observability.trace.root-fact-binding.enabled=true','--observability.trace.root-fact-binding.file='+str(root/'root-fact-profile.json'),'--observability.trace.root-fact-binding.sha256='+sha(root/'root-fact-profile.json')]
 launch('backend',args,out,backendEnv);ready('backend',ports['backend'],'Started ')
 server=http.server.ThreadingHTTPServer(('127.0.0.1',ports['collectorHttp']),Forward);thread=threading.Thread(target=server.serve_forever,daemon=True);thread.start()
 launch('redis',[inputs['redis'],'--bind','127.0.0.1','--port',str(ports['redis']),'--dir',str(out/'redis'),'--dbfilename','dump.rdb','--appendonly','yes','--appendfsync','always'],out/'redis',env);ready('redis',ports['redis']);assert redis(ports['redis'],'PING')=='PONG'
 launch('reranker',[sys.executable,'-X','utf8',str(root/'reranker.py'),str(ports['reranker'])],out,env);ready('reranker',ports['reranker'])
 for role in allRoles:
  work=out/role;work.mkdir();sid='intent-bank-router' if role=='intent' else role+'-agent'
  descriptor={'schema_version':'1','system_key':'mobile-bank-jiuwen-java','local_service':sid,'service_pairs':[{'caller':'intent-bank-router','source':r+'-agent','active_key_id':'k1','keys':{'k1':'JIUWEN_BR_PAIR_1'}} for r in (roles if role=='intent' else [role])],'outgoing_peers':{r+'-agent':r+'-agent' for r in roles} if role=='intent' else {}}
  write(work/'business-result-deployment.json',descriptor)
  properties=deploy.agent_properties(profile,ports,role)
  if role=='intent':properties['openjiuwen']['service']['a2a']['remote-agents']=[{'name':r+'-agent','url':f"http://127.0.0.1:{ports[r]}",'timeout-seconds':120,'streaming':True} for r in roles]
  write(work/'deployment-properties.json',properties)
  childEnv=dict(env);childEnv['SPRING_APPLICATION_JSON']=json.dumps(properties,separators=(',',':'))
  args=[java,'-Xms32m','-Xmx384m' if role=='intent' else '-Xmx256m','-XX:ActiveProcessorCount=2','-Dfile.encoding=UTF-8','-Djava.net.useSystemProxies=false','-Xlog:class+load=info:file=class-load.log:time,level,tags','-jar',inputs['artifacts'][role]['path'],f"--server.port={ports[role]}",'--server.address=127.0.0.1','--bank.business-result.enabled=true','--bank.business-result.recommendation-v1-enabled='+str(enabled).lower(),'--bank.business-result.projection-enabled=true','--bank.business-terminal.enabled=true','--bank.money-execution.enabled=false','--openjiuwen.service.a2a.business-result.enabled=true','--openjiuwen.service.a2a.business-result.sender-enabled='+str(role=='intent').lower(),'--openjiuwen.service.a2a.business-result.deployment-file='+str(work/'business-result-deployment.json'),'--openjiuwen.service.otel.enabled=true','--openjiuwen.service.otel.protocol=http',f"--openjiuwen.service.otel.endpoint=http://127.0.0.1:{ports['collectorHttp']}",'--openjiuwen.service.otel.service-name='+sid,'--openjiuwen.service.otel.logs.enabled=true','--openjiuwen.service.otel.session-events.enabled='+str(role=='intent').lower(),'--bank.genai-metrics.enabled=true','--bank.genai-metrics.source-version=GENAI_MODEL_V1','--bank.genai-metrics.system-key=mobile-bank-jiuwen-java','--bank.genai-metrics.service-name='+sid,'--bank.genai-metrics.producer-id=d93-'+role,f"--bank.genai-metrics.endpoint=http://127.0.0.1:{ports['collectorHttp']}/v1/metrics",'--bank.genai-metrics.interval-ms=1000','--bank.genai-metrics.freshness-ms=30000']
  if role=='intent':args+=['--bank.query-turn-metrics.enabled=true','--bank.query-turn-metrics.source-version=SDK_QUERY_HTTP_TURN_V1','--bank.query-turn-metrics.system-key=mobile-bank-jiuwen-java','--bank.query-turn-metrics.service-name=intent-bank-router','--bank.query-turn-metrics.producer-id=d93-query-turn-intent','--bank.query-turn-metrics.source-agent-id=intent-bank-router','--bank.query-turn-metrics.source-producer=mobile-bank-jiuwen-java-e2e',f"--bank.query-turn-metrics.endpoint=http://127.0.0.1:{ports['collectorHttp']}/v1/metrics",'--bank.query-turn-metrics.interval-ms=1000','--bank.query-turn-metrics.freshness-ms=30000']
  if role=='intent':args+=['--bank.run-start-metrics.enabled=true','--bank.run-start-metrics.source-version=SDK_ROOT_TASK_START_V1','--bank.run-start-metrics.system-key=mobile-bank-jiuwen-java','--bank.run-start-metrics.service-name=intent-bank-router','--bank.run-start-metrics.producer-id=d93-root-start-intent','--bank.run-start-metrics.source-agent-id=intent-bank-router','--bank.run-start-metrics.source-producer=mobile-bank-jiuwen-java-e2e',f"--bank.run-start-metrics.endpoint=http://127.0.0.1:{ports['collectorHttp']}/v1/metrics",'--bank.run-start-metrics.interval-ms=1000','--bank.run-start-metrics.freshness-ms=30000']
  if role=='intent':args+=['--bank.user-request-metrics.enabled=true','--bank.user-request-metrics.source-version=SDK_USER_REQUEST_V1','--bank.user-request-metrics.system-key=mobile-bank-jiuwen-java','--bank.user-request-metrics.service-name=intent-bank-router','--bank.user-request-metrics.producer-id=d93-user-request-intent','--bank.user-request-metrics.source-agent-id=intent-bank-router','--bank.user-request-metrics.source-producer=mobile-bank-jiuwen-java-e2e',f"--bank.user-request-metrics.endpoint=http://127.0.0.1:{ports['collectorHttp']}/v1/metrics",'--bank.user-request-metrics.interval-ms=1000','--bank.user-request-metrics.freshness-ms=30000']
  if role=='intent':args+=['--bank.user-handoff-metrics.enabled=true','--bank.user-handoff-metrics.source-version=HANDOFF_KEYWORD_V1','--bank.user-handoff-metrics.system-key=mobile-bank-jiuwen-java','--bank.user-handoff-metrics.service-name=intent-bank-router','--bank.user-handoff-metrics.producer-id=d93-handoff-intent','--bank.user-handoff-metrics.source-agent-id=intent-bank-router','--bank.user-handoff-metrics.source-producer=mobile-bank-jiuwen-java-e2e',f"--bank.user-handoff-metrics.endpoint=http://127.0.0.1:{ports['collectorHttp']}/v1/metrics",'--bank.user-handoff-metrics.interval-ms=1000','--bank.user-handoff-metrics.freshness-ms=30000']
  if role=='intent':args+=['--openjiuwen.service.query.legacy-sdk-stream-enabled=true','--openjiuwen.service.otel.session-events.input-turns.enabled=true','--openjiuwen.service.otel.session-events.input-turns.presentation-capture=true',f"--openjiuwen.service.otel.session-events.endpoint=http://127.0.0.1:{ports['collectorHttp']}/api/v1/sessions/events",'--openjiuwen.service.otel.session-events.producer=mobile-bank-jiuwen-java-e2e','--openjiuwen.service.otel.session-events.outbox-path='+str(out/'root-outbox.db')]
  launch(role,args,work,childEnv);ready(role,ports[role],'Agent init phase completed')
 time.sleep(1)
 def auth_send(path,payload,form=False):
  with user.open(f"http://127.0.0.1:{ports['backend']}/api/v1/auth/csrf",timeout=5) as response:csrf=json.load(response)['data']
  raw=urllib.parse.urlencode(payload).encode() if form else json.dumps(payload).encode()
  headers={'Content-Type':'application/x-www-form-urlencoded' if form else 'application/json',csrf['headerName']:csrf['token']}
  with user.open(urllib.request.Request(f"http://127.0.0.1:{ports['backend']}"+path,data=raw,headers=headers),timeout=10) as response:assert response.status==200
 auth_send('/api/v1/auth/login',{'username':identity['username'],'password':identity['initial']},True)
 auth_send('/api/v1/auth/change-password',{'oldPassword':identity['initial'],'newPassword':identity['postChange']});cookies.clear()
 auth_send('/api/v1/auth/login',{'username':identity['username'],'password':identity['postChange']},True)
 launch('gateway',[sys.executable,'-B',inputs['gateway'],'--upstream',f"http://127.0.0.1:{ports['intent']}/query",'--port',str(ports['gateway']),'--system-key','mobile-bank-jiuwen-java'],out,env);ready('gateway',ports['gateway'])

 def events_now():
  path=out/'root-outbox.db'
  if not path.exists():return []
  with sqlite3.connect(path.as_uri()+'?mode=ro',uri=True) as db:
   if not db.execute("select 1 from sqlite_master where type='table' and name='session_event_outbox'").fetchone():return []
   return [{'status':s,'event':json.loads(v)} for s,v in db.execute('select status,event_json from session_event_outbox order by session_id,sequence_no')]
 def redis_state():
  return {prefix:sorted(k.decode() for k in redis(ports['redis'],'KEYS',prefix)) for prefix in ['a2a:task:*','a2a:terminal-delivery:v1:*','bank:money-execution:v1:*']}
 def metric_api(name,expected,query_expected=None):
  query_expected=expected if query_expected is None else query_expected
  with user.open(f"http://127.0.0.1:{ports['backend']}/api/v1/auth/csrf",timeout=5) as response:csrf=json.load(response)['data']
  end=datetime.now(timezone.utc);query={'metricIds':['RUN-002','RUN-005','REL-016','BUS-001','AGT-001','AGT-002','REL-005'],'from':(end-timedelta(minutes=15)).isoformat(),'to':end.isoformat(),'step':'5m','systemKey':'mobile-bank-jiuwen-java'}
  status,value=request(name+'-metrics','/api/v1/metrics/query/batch',json.dumps(query).encode(),headers={'Content-Type':'application/json',csrf['headerName']:csrf['token']});assert status==200
  data=value['data']
  for mid in ['AGT-002','REL-005']:assert data[mid]['status']=='NO_DATA' and not data[mid]['points'],(name,mid,'false ratio')
  if expected==0:
   for mid in ['RUN-002','REL-016','AGT-001','BUS-001']:assert data[mid]['status']=='NO_DATA' and not data[mid]['points'],(name,mid,'phantom metric')
  else:
   assert sum(float(p['value']) for p in data['REL-016']['points'])==expected
   assert sum(float(p['value']) for p in data['AGT-001']['points'])==expected
   assert sum(float(p['count']) for p in data['RUN-002']['points'])==query_expected
  if query_expected==0:assert data['RUN-002']['status']=='NO_DATA' and not data['RUN-002']['points']
  return data
 def metric_snapshot(name,expected,query_expected=None):
  query_expected=expected if query_expected is None else query_expected
  time.sleep(4);folder=out/'phases'/name;folder.mkdir(parents=True)
  with lock:cutoff=len(receipt['forwarded'])
  deadline=time.monotonic()+30
  while True:
   with lock:captured=json.loads(json.dumps(receipt['forwarded'][:cutoff]))
   if all(e.get('completedAt') or e.get('error') for e in captured):break
   assert time.monotonic()<deadline,'wire acknowledgement timeout at fixed prefix'
   time.sleep(.05)
  for e in captured:
   if e['path']=='/api/v1/sessions/events':
    response=json.loads((out/'wire'/(str(e['number'])+'-response.bin')).read_bytes());event=json.loads((out/'wire'/(str(e['number'])+'-request.bin')).read_bytes());data=response['data']
    assert (e.get('backendStatus'),response['code'],data['ingest_status']) in [(202,'SESSION_EVENT_ACCEPTED','ACCEPTED'),(200,'SESSION_EVENT_DUPLICATE','DUPLICATE')],('session acknowledgement rejected',e['number'])
    assert data['event_id']==event['event_id'],'session acknowledgement identity mismatch'
   else:assert e['path'] in ['/v1/metrics','/v1/traces','/v1/logs'] and e.get('backendStatus')==200,('OTLP rejected',e['number'])
  write(folder/'barrier.json',dict(forwardedThrough=cutoff,allActualResponsesMatchTheirProtocol=True,completedAt=now(),scope='Exact immutable received prefix; OTLP200 versus session202/200 and original event id checked; no rejected/inflight frame dropped'))
  write(folder/'forwarded.json',{'forwarded':captured})
  decode=folder/'decode';decode.mkdir();result=builder.owned_command([java,'@'+inputs['metricDecoderArgs'],str(folder/'forwarded.json'),str(out/'wire'),str(folder/'metrics.json')],out,env,decode/'command.log');assert result['actual_exit']==0
  metrics=read(folder/'metrics.json');assert metrics['requests']==metrics['rootBirths']==expected and metrics['queryCount']==query_expected,(name,metrics)
  assert metrics['handoffs']==0,(name,'unadmitted handoff')
  if expected==0:assert metrics['modelCalls']==0,(name,'unexpected provider execution')
  else:assert metrics['modelCalls']>0 and (metrics['querySumMs']>0 if query_expected else metrics['querySumMs']==0)
  write(folder/'api.json',metric_api(name,expected,query_expected));return metrics
 def native_request(name,sid,gateway=False,text='转人工'):
  payload={'message':text,'agentId':'intent-bank-router'} if gateway else {'conversation_id':sid,'message':text,'stream':True}
  path=f"http://127.0.0.1:{ports['gateway']}/api/bank/chat?sessionId={sid}" if gateway else f"http://127.0.0.1:{ports['intent']}/query"
  write(out/(name+'-request.json'),dict(url=path,payload=payload));start=now();raw=json.dumps(payload,ensure_ascii=False).encode();req=urllib.request.Request(path,data=raw,headers={'Content-Type':'application/json'})
  try:
   with opener.open(req,timeout=100) as response:status=response.status;body=response.read();kind=response.headers.get('Content-Type')
  except urllib.error.HTTPError as response:status=response.code;body=response.read();kind=response.headers.get('Content-Type')
  (out/(name+'-wire.txt')).write_bytes(body)
  frames=[json.loads(line[5:].strip()) for line in body.splitlines() if line.startswith(b'data:') and line[5:].strip()!=b'[DONE]'] if not body.lstrip().startswith(b'{') else [json.loads(body)]
  value={'name':name,'session':sid,'gateway':gateway,'status':status,'contentType':kind,'startedAt':start,'endedAt':now(),'frames':frames,'wireSha256':hashlib.sha256(body).hexdigest()};write(out/(name+'-http.json'),value);return value
 current_redis=next((p,birth) for role,p,birth in owned if role=='redis')
 def stop_redis(name):
  p,birth=current_redis;assert abs(psutil.Process(p.pid).create_time()-birth)<.001
  assert 'process_id:'+str(p.pid) in redis(ports['redis'],'INFO','server').decode()
  assert redis(ports['redis'],'CONFIG','GET','appendfsync')==[b'appendfsync',b'always']
  try:redis(ports['redis'],'SHUTDOWN','SAVE')
  except (ConnectionError,OSError,EOFError):pass
  actual=p.wait(timeout=15);deliberatelyStopped.add(p.pid);assert not bound(ports['redis'])
  write(out/(name+'-redis-stop.json'),dict(pid=p.pid,birth=birth,actualExit=actual,portClosed=True,stoppedAt=now(),scope='Only this round owned AOF server; no shared data'))
 def restore_redis(name):
  p=launch('redis-'+name,[inputs['redis'],'--bind','127.0.0.1','--port',str(ports['redis']),'--dir',str(out/'redis'),'--dbfilename','dump.rdb','--appendonly','yes','--appendfsync','always'],out/'redis',env)
  ready('redis-'+name,ports['redis']);assert 'process_id:'+str(p.pid) in redis(ports['redis'],'INFO','server').decode();return p,psutil.Process(p.pid).create_time()

 def root_task(sid):
  matches=[]
  for raw_key in redis(ports['redis'],'KEYS','a2a:terminal-delivery:v1:{*}'):
   key=raw_key.decode('ascii')
   fields=redis(ports['redis'],'HGETALL',key)
   for field,raw in zip(fields[::2],fields[1::2]):
    if not field.startswith(b'entry:'):continue
    entry=json.loads(raw);binding=json.loads(entry['binding'])
    if entry['generation']!=1 or binding[0]!='mobile-bank-jiuwen-java' or binding[1]!='intent-bank-router' or binding[3:5]!=[sid,sid]:continue
    value=redis(ports['redis'],'GET','a2a:task:'+binding[2])
    if value is None:continue
    task=json.loads(value);task=task.get('task',task);matches.append(dict(binding=binding,task=task,taskSha256=hashlib.sha256(value).hexdigest(),journalKey=key,journalField=field.decode(),journalRecordSha256=hashlib.sha256(raw).hexdigest()))
  assert len(matches)<=1,'multiple original root identities';return matches[0] if matches else None
 def state(value):return value['task']['status']['state'].lower().replace('task_state_','')
 receipt['nativeCases']=[];assert all(not keys for keys in redis_state().values()) and not events_now();metric_snapshot('baseline',0,0)
 sid='d93-reset-'+secrets.token_hex(8);payload=dict(conversation_id=sid,message='查一下我的账户余额',stream=True);raw=json.dumps(payload,ensure_ascii=False).encode();write(out/'reset-request.json',dict(session=sid,payload=payload,targetPort=ports['intent']));client=socket.create_connection(('127.0.0.1',ports['intent']),timeout=5)
 try:
  client.sendall((f"POST /query HTTP/1.1\r\nHost: 127.0.0.1:{ports['intent']}\r\nContent-Type: application/json\r\nContent-Length: {len(raw)}\r\n\r\n").encode()+raw)
  deadline=time.monotonic()+20;working=None
  while time.monotonic()<deadline:
   found=root_task(sid)
   if found and state(found)=='working':working=found;break
   if found and state(found) in ['completed','failed','canceled','cancelled']:raise RuntimeError('RESET_PRECONDITION_MISSED_TERMINAL_ALREADY_PRESENT')
   time.sleep(.01)
  assert working is not None,'RESET_NO_DURABLE_WORKING';assert working['binding'][6]==profile['owner'];write(out/'before-reset.json',dict(observedAt=now(),source=working,scope='Original SDK persisted WORKING only; not an execution/body claim'))
  reset=abort_owned_socket(client);client=None;write(out/'client-reset.json',dict(at=now(),session=sid,originalTask=working['task']['id'],option=reset,explicitCancelTaskCalls=0))
 finally:
  if client is not None:client.close()
 deadline=time.monotonic()+65;final=None
 while time.monotonic()<deadline:
  value=root_task(sid)
  if value and state(value) in ['completed','failed','canceled','cancelled']:final=value;break
  time.sleep(.1)
 assert final is not None,'RESET_ORIGINAL_TASK_STILL_UNSETTLED';write(out/'after-reset-task.json',final)
 assert final['task']['id']==working['task']['id'] and state(final)=='completed','RESET_TASK_NOT_ORIGINAL_COMPLETED'
 deadline=time.monotonic()+20
 while True:
  own=[e for e in events_now() if e['event']['session_id']==sid]
  if len(own)==1 and own[0]['status']=='SENT':break
  assert time.monotonic()<deadline,'RESET_SOURCE_NOT_SENT';time.sleep(.1)
 write(out/'reset-source-proof.json',dict(session=sid,task=final,events=own));metric_snapshot('reset-settled',1,0);receipt['nativeCases'].append(dict(case='reset-during-working',session=sid,originalTask=working['task']['id'],finalState=state(final),metrics=read(out/'phases/reset-settled/metrics.json'),status='PASS'))
 sid='d93-control-'+secrets.token_hex(8);reply=native_request('healthy-gateway',sid,True,'查一下我的账户余额');assert reply['status']==200 and not any(f.get('type')=='ERROR' for f in reply['frames']) and any(f.get('type')=='COMPLETE' for f in reply['frames']);metric_snapshot('healthy-gateway',2,1)
 own=[e for e in events_now() if e['event']['session_id']==sid];assert len(own)==1 and own[0]['status']=='SENT' and len(events_now())==2;write(out/'healthy-source-proof.json',dict(session=sid,root=root_task(sid),events=own));receipt['nativeCases'].append(dict(case='healthy-gateway',session=sid,metrics=read(out/'phases/healthy-gateway/metrics.json'),status='PASS'))
 write(out/'outbox-originals.json',events_now());receipt['metricQuery']=metric_api('final',2,1)
 funds=[]
 for pattern in ['*money*','*permit*','*dispatch*']:funds += [k.decode() for k in redis(ports['redis'],'KEYS',pattern)]
 write(out/'funds-key-scan.json',dict(keys=funds,allMoneyFlagsFalse=True,confirmRequests=0,explicitCancelTaskCalls=0));assert not funds
 write(out/'case-summary.json',dict(complete=True,cases=receipt['nativeCases'],scope='Direct Root/query socket reset after private durable WORKING; normal gateway control. Not a guarantee about downstream client receipt, UI or funds.'))

except BaseException as error:receipt['error']={'type':type(error).__name__,'message':str(error)};print('WINDOW_ERROR '+type(error).__name__,flush=True)
finally:
 receipt['exits']=[]
 for role,p,birth in [v for v in reversed(owned) if not v[0].startswith('redis')]+[v for v in reversed(owned) if v[0].startswith('redis')]:
  row={'role':role,'pid':p.pid,'birth':birth,'stopStartedAt':now(),'action':'observation cleanup; no cancellation/completion inference'}
  if role.startswith('redis') and p.poll() is None:
   try:
    info=redis(ports['redis'],'INFO','server')
    if isinstance(info,bytes):info=info.decode('utf-8')
    assert 'process_id:'+str(p.pid) in info
    try:redis(ports['redis'],'SHUTDOWN','SAVE')
    except BaseException as responseEnd:
     if p.wait(timeout=10)!=0:raise
     row['shutdownResponseEnd']=type(responseEnd).__name__
   except (ConnectionError,OSError,EOFError):pass
   except BaseException as error:row['gracefulError']=type(error).__name__
   try:p.wait(timeout=10)
   except subprocess.TimeoutExpired:row['gracefulTimeout']=True
  if p.poll() is None:assert abs(psutil.Process(p.pid).create_time()-birth)<.001;p.terminate()
  row['actualExit']=p.wait(timeout=20);row['endedAt']=now();receipt['exits'].append(row)
 if server:server.shutdown();server.server_close()
 if thread:thread.join(timeout=5)
 receipt['endedAt']=now();receipt['portsAfter']={str(port):bound(port) for port in activePorts};receipt['frozenBackendUnchanged']=sha(original)==originalSha
 write(out/'receipt.json',receipt)
print('WINDOW_CLOSED forwarded='+str(len(receipt['forwarded'])),flush=True)
sys.exit(1 if receipt['error'] or any(receipt['portsAfter'].values()) or not receipt['frozenBackendUnchanged'] else 0)
