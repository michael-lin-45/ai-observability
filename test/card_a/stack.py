"""Run only in the isolated Windows demo workspace. No shared ports or production traffic."""
from pathlib import Path
import hashlib, json, os, secrets, shutil, socket, subprocess, sys, time, urllib.request, urllib.parse, http.cookiejar
import yaml, psutil

root = Path(__file__).resolve().parents[2]
app = root.parent/'service-app-demo'
w = Path(os.getenv('CARD_WORK',root.parent/'run'))
git = Path(os.getenv('CARD_REPOS','D:/GitHub'))
tools = Path(os.environ['CARD_TOOLS'])
jdk = next(w.glob('jdk-21*/bin/java.exe'))
private = w/'private'
system = 'credit-card-jiuwen-java'
addr = '127.0.0.1'
base = 'http://127.0.0.1:29600'
env = {k:v for k,v in os.environ.items() if not k.startswith(('OBS_','SPRING_','OTEL_','REDIS_','VITE_','LLM_','MODEL_','JAVA_TOOL','CARD_'))}
def secret(name):
    path = private/name
    if not path.exists(): path.write_text(secrets.token_hex(20),encoding='utf8')
    return path.read_text(encoding='utf8').strip()

def ready(port, proc):
    for _ in range(360):
        if proc.poll() is not None: raise RuntimeError(f'process {proc.pid} exited, check local log')
        try:
            with socket.create_connection((addr,port),.3): return
        except OSError: time.sleep(.5)
    raise TimeoutError(port)

def start(name,port,cmd,cwd=w,**updates):
    child = env | updates
    if name in ('spring', 'jw', 'rag') or updates.get('CARD_APP_LOGS') == 'true':
        if __package__:
            from .observation_defaults import observation_environment, direct_model_environment
        else:
            from observation_defaults import observation_environment, direct_model_environment
        if name in ('spring', 'jw', 'rag') and 'OTEL_EXPORTER_OTLP_ENDPOINT' in updates:
            child = env | observation_environment(name, updates['OTEL_EXPORTER_OTLP_ENDPOINT'], updates)
        if 'JDK_JAVA_OPTIONS' in env and 'JDK_JAVA_OPTIONS' not in updates:
            child['JDK_JAVA_OPTIONS'] = env['JDK_JAVA_OPTIONS']
        child = direct_model_environment(child)
    with socket.socket() as s: s.bind((addr,port))
    with (w/f'{name}.log').open('ab') as out:
        proc=subprocess.Popen(cmd,env=child,cwd=cwd,creationflags=subprocess.CREATE_NO_WINDOW,stdout=out,stderr=subprocess.STDOUT,stdin=subprocess.DEVNULL)
    info=dict(pid=proc.pid,created=psutil.Process(proc.pid).create_time(),port=port)
    (w/f'{name}.pid.json').write_text(json.dumps(info))
    print(name,proc.pid,port,flush=True)
    ready(port,proc)
    return proc

def stop(name):
    path=w/f'{name}.pid.json'
    if not path.exists():return
    record=json.loads(path.read_text())
    try:
        p=psutil.Process(record['pid'])
        if p.create_time()!=record['created']:raise RuntimeError('pid changed')
        p.terminate()
        p.wait(30)
    except psutil.NoSuchProcess: pass

def jar(name,path):
    dest=w/f'{name}.jar'
    shutil.copyfile(path,dest)
    print(name,hashlib.sha256(dest.read_bytes()).hexdigest(),flush=True)
    return dest

# The unified platform processes several applications' histories concurrently.
# Do not inherit the per-demo JVM's startup-only compilation and small serial heap.
platform_flags=['-XX:ActiveProcessorCount=4','-XX:+UseG1GC','-Xms384m','-Xmx1280m','-Dfile.encoding=UTF-8']
flags=['-XX:TieredStopAtLevel=1','-XX:ActiveProcessorCount=3','-Xmx700m','-Dfile.encoding=UTF-8']
def api():
    cfg=dict(OBS_BOOTSTRAP_ADMIN_USERNAME='cardadmin',OBS_BOOTSTRAP_ADMIN_PASSWORD=secret('admin'),
             OBS_INGEST_TOKEN=secret('ingest'),OBS_REDIS_PORT='29601',OBS_REDIS_DATABASE='0',
             OBS_PROMETHEUS_URL='http://127.0.0.1:29610',OBS_ALERT_SCHEDULER_ENABLED='false',
             OBS_DEMO_SEED_SYSTEMS='false',OBS_CORS_ALLOWED_ORIGINS='http://127.0.0.1:29605')
    p=start('backend',29600,['java',*platform_flags,'-jar',w/'backend.jar','--server.port=29600','--server.address='+addr,
                 '--management.server.port=29602','--management.server.address='+addr],**cfg)
    ready(29602,p)
    time.sleep(5)

def session_log_links(cfg):
    # Only this dedicated deployment has one session producer. Keep the actual JVM service.name.
    marker = '          - delete_key(attributes, "ai.io.prompt")'
    if cfg.count(marker) != 1:
        raise ValueError("Collector log pipeline changed")
    statement = ('          - set(attributes["obs.producer"], "card-gateway") where '
                 'resource.attributes["system_key"] == "credit-card-jiuwen-java" and '
                 'IsMatch(resource.attributes["service.name"], "^card-(intent|rights|mock|domain-mock|local-deal|marketing-activities|points-mall)$") and '
                 'attributes["session.id"] != nil and attributes["turn.id"] != nil and '
                 'attributes["obs.producer"] == nil and attributes["producer"] == nil')
    return cfg.replace(marker, statement + "\n" + marker)


def collector():
    cfg=(root/'observability'/'otel-collector/config-demo.yaml').read_text(encoding='utf8')
    for k,v in [('0.0.0.0:4317',addr+':29607'),('0.0.0.0:4318',addr+':29608'),(':9090',':29600'),(':9464',':29604'),(':13133',':29603'),('port: 8887','port: 29609')]:
        cfg=cfg.replace(k,v)
    (w/'collector.yaml').write_text(session_log_links(cfg),encoding='utf8')
    start('collector',29608,[tools/'otelcol-contrib.exe','--config=collector.yaml'],OBS_INGEST_TOKEN=secret('ingest'))


def platform():
    start('redis',29601,['redis-server','--port','29601','--bind',addr,'--save','','--appendonly','no'])
    obs=root/'observability'
    jar('backend',next((obs/'backend/target').glob('observability-backend-*.jar')))
    if not (w/'registered').exists():
        api()
        stop('backend')
        sql=f"""INSERT INTO obs_system (system_key,display_name,status,mapping_profile,resource_service_names,deployment_environment,created_at,updated_at)
        VALUES ('{system}','信用卡-惠享生活','ACTIVE','openjiuwen-v1','["card-gateway","card-intent","card-rights","card-mock","card-domain-mock","card-local-deal","card-marketing-activities","card-points-mall"]','demo',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP);
        INSERT INTO obs_system_producer (producer,system_key,created_at) VALUES ('card-gateway','{system}',CURRENT_TIMESTAMP);"""
        h2=w/'m2/com/h2database/h2/2.3.232/h2-2.3.232.jar'
        r=subprocess.run(['java','-Dfile.encoding=UTF-8','-cp',h2,'org.h2.tools.Shell','-url',
            'jdbc:h2:file:./data/observability;MODE=MySQL;DATABASE_TO_LOWER=TRUE;IFEXISTS=TRUE','-user','sa','-password','','-sql',sql],
            cwd=w,check=True,capture_output=True)
        if r.stdout.count(b'Update count: 1')!=2: raise RuntimeError(r.stdout[-300:])
        (w/'registered').touch()
    api()
    collector()
    for file in ['prometheus.yml','recording-rules.yml','alert-rules.yml']:
        (w/file).write_text((obs/'prometheus'/file).read_text(encoding='utf8').replace('127.0.0.1:9464','127.0.0.1:29604'),encoding='utf8')
    start('prometheus',29610,[next(tools.glob('prometheus-*/prometheus.exe')),'--config.file=prometheus.yml','--web.listen-address=127.0.0.1:29610','--storage.tsdb.path=./promdata'])
    start('platform-ui',29605,['node','node_modules/vite/bin/vite.js','--host',addr,'--strictPort'],obs/'frontend',OBS_UI_PORT='29605',OBS_API_PROXY_TARGET=base)

def login():
    client=urllib.request.build_opener(urllib.request.ProxyHandler({}),urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar()))
    def post(route,data,form=False):
        c=json.load(client.open(base+'/api/v1/auth/csrf'))['data']
        body=(urllib.parse.urlencode(data) if form else json.dumps(data)).encode()
        return client.open(urllib.request.Request(base+'/api/v1/auth/'+route,body,headers={c['headerName']:c['token'],'Content-Type':'application/x-www-form-urlencoded' if form else 'application/json'})).read()
    pw=secret('admin')
    post('login',dict(username='cardadmin',password=pw),True)
    me=json.load(client.open(base+'/api/v1/auth/me'))['data']
    if me['mustChangePassword']:
        new=secrets.token_hex(16)
        post('change-password',dict(oldPassword=pw,newPassword=new))
        (private/'admin').write_text(new,encoding='utf8')
        return login()
    assert system in me['readableSystemKeys']
    return client
if __name__=='__main__':
    if sys.argv[1]=='platform':platform()
    elif sys.argv[1]=='login':login();print('access ok')
    elif sys.argv[1]=='stop':
        for name in sys.argv[2:]:stop(name)
    elif sys.argv[1]=='api':api()
    elif sys.argv[1]=='collector':collector()
