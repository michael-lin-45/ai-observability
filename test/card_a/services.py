"""Business launchers. Only local synthetic data and approved SenseNova endpoint."""
import re
from pathlib import Path
from stack import (addr,app,env,flags,git,jar,jdk,json,os,private,root,secret,shutil,start,sys,system,tools,w,yaml)

def model():
    src=(app/'demo/mobile-bank-spring-ai/src/main/resources/application.yml').read_text(encoding='utf8')
    name=re.search(r'DOMAIN_MODEL:([^}]+)',src)[1]
    url=re.search(r'DOMAIN_BASE_URL:([^}]+)',src)[1].rstrip('/')
    assert url.startswith('https://') and name.startswith('sensenova-')
    key=yaml.safe_load(Path(os.environ['BANK_LOCAL_CONFIG']).read_text(encoding='utf-8-sig'))['models']['domain']['api-key']
    assert key and not key.startswith('$')
    return dict(name=name,base_url=url if url.endswith('/v1') else url+'/v1',api_key=key,api_key_encrypted=False,enable_thinking=False)

def service(name,port,path,args,**extra):
    cmd=[jdk,*flags,'-javaagent:'+str(tools/'opentelemetry-javaagent.jar'),'-jar',jar(name,path),*args]
    work=w/name
    work.mkdir(exist_ok=True)
    start(name,port,cmd,work,OTEL_SERVICE_NAME='card-'+name,
          OTEL_RESOURCE_ATTRIBUTES='system_key='+system+',deployment.environment.name=demo',
          OTEL_EXPORTER_OTLP_ENDPOINT='http://127.0.0.1:29608',OTEL_EXPORTER_OTLP_PROTOCOL='http/protobuf',
          OTEL_LOGS_EXPORTER='otlp',CARD_APP_LOGS='true',
          OTEL_INSTRUMENTATION_LOGBACK_APPENDER_ENABLED='false',
          OTEL_INSTRUMENTATION_LOG4J_APPENDER_ENABLED='false',
          OTEL_INSTRUMENTATION_JAVA_UTIL_LOGGING_ENABLED='false',
          OTEL_METRIC_EXPORT_INTERVAL='10000',OTEL_BSP_SCHEDULE_DELAY='1000',
          OTEL_INSTRUMENTATION_RUNTIME_TELEMETRY_ENABLED='false',OTEL_INSTRUMENTATION_MICROMETER_ENABLED='false',
          OTEL_INSTRUMENTATION_OPENTELEMETRY_API_ENABLED='true',OTEL_PROPAGATORS='tracecontext',**extra)

def mock():
    service('mock',29613,git/'credit-card-internal-system-mock/target/life-mock.jar',['--host',addr,'--port','29613'],
            MOCK_DEMO_CARDS='true',ES_ADDRESS='http://127.0.0.1:1',PARAMS_LOG_DIR=str(w/'mock/params'))

def rights():
    cfg=model()
    mock='http://127.0.0.1:29613'
    service('rights',29612,git/'bank-life/life-card-rights/target/life-card-rights.jar',
            ['--server.address='+addr,'--server.port=29612'],LLM_API_BASE=cfg['base_url'],
            LLM_MODEL=cfg['name'],LLM_API_KEY=cfg['api_key'],HTTP_SSL_VERIFY='true',
            URL_FIND_BIND_CARD=mock+'/paycard/findBindCard.json',URL_MY_RIGHTS=mock+'/ciblive/api/myrights/myallright',
            CARD_MOCK_ORIGIN=mock,CARD_DEMO_MODEL_IO='true',CARD_USAGE_RECEIPT='true',CARD_TURN_RECEIPT='true',CARD_GRAPH_RECEIPT='true',WORKFLOW_EXECUTE_TIMEOUT='115',LLM_TIMEOUT_MS='48000',
            SAFETY_FENCE_URL=mock+'/text/v4',DEFAULT_USER_ID='card_demo')

def intent():
    path=private/'model_config.json'
    path.write_text(json.dumps({'model_config':model()}),encoding='utf8')
    try:
        service('intent',29611,next((git/'openJiuwen-mobile-bank-intent-core/openJiuwen-mobile-bank-server/target').glob('*.jar')),
            ['--server.address='+addr,'--server.port=29611','--model.config.path='+str(path)],
            WORKFLOW_EXECUTE_TIMEOUT='150',CARD_RIGHTS_TIMEOUT_SECONDS='125',
            CARD_RIGHTS_URL='http://127.0.0.1:29612',CONTENT_SECURITY_ENABLED='false',
            LOCAL_DEAL_URL='http://127.0.0.1:1',MARKETING_URL='http://127.0.0.1:1',
            POINTS_MALL_URL='http://127.0.0.1:1',PROXY_BASE_URL='http://127.0.0.1:1')
    finally:
        # Only our temporary runtime model file, never a tracked source configuration.
        path.write_text('{}',encoding='utf8')

def phone():
    start('phone',29615,['node','node_modules/vite/bin/vite.js','--port','29615','--host',addr,'--strictPort'],app/'demo/mobile-bank-ui',
          VITE_CARD_MODE='true',VITE_BACKEND_HOST=addr,VITE_BACKEND_PORT='29614',VITE_OBS_TARGET='http://127.0.0.1:29600')
def gateway():
    start('gateway',29614,[sys.executable,'-B',root/'test/card_a/gateway.py'],CARD_TOOLS=str(tools),CARD_WORK=str(w))
if __name__=='__main__':
    for item in sys.argv[1:]:
        dict(mock=mock,rights=rights,intent=intent,phone=phone,gateway=gateway)[item]()
