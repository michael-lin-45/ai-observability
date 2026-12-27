"""Loopback launcher for synthetic bank users and configured demo catalogs and model services."""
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

def service(name,port,path,args,resource_attributes="",**extra):
    cmd=[jdk,*flags,'-javaagent:'+str(tools/'opentelemetry-javaagent.jar'),'-jar',jar(name,path),*args]
    work=w/name
    work.mkdir(exist_ok=True)
    start(name,port,cmd,work,OTEL_SERVICE_NAME='card-'+name,
          OTEL_RESOURCE_ATTRIBUTES='system_key='+system+',deployment.environment.name=demo'+resource_attributes,
          OTEL_EXPORTER_OTLP_ENDPOINT='http://127.0.0.1:29608',OTEL_EXPORTER_OTLP_PROTOCOL='http/protobuf',
          OTEL_LOGS_EXPORTER='otlp',CARD_APP_LOGS='true',
          OTEL_INSTRUMENTATION_LOGBACK_APPENDER_ENABLED='false',
          OTEL_INSTRUMENTATION_LOG4J_APPENDER_ENABLED='false',
          OTEL_INSTRUMENTATION_JAVA_UTIL_LOGGING_ENABLED='false',
          OTEL_METRIC_EXPORT_INTERVAL='10000',OTEL_BSP_SCHEDULE_DELAY='1000',
          OTEL_INSTRUMENTATION_RUNTIME_TELEMETRY_ENABLED='false',OTEL_INSTRUMENTATION_MICROMETER_ENABLED='false',
          OTEL_INSTRUMENTATION_OPENTELEMETRY_API_ENABLED='true',OTEL_PROPAGATORS='tracecontext',**extra)

def mock():
    service('mock',29613,mock_jar(),['--host',addr,'--port','29613'],
            MOCK_DEMO_CARDS='true',ES_ADDRESS='http://127.0.0.1:1',PARAMS_LOG_DIR=str(w/'mock/params'))

DOMAINS = {
    'local-deal': (29626, 'local_deal'),
    'marketing-activities': (29627, 'marketing'),
    'points-mall': (29628, 'points_mall'),
}
DOMAINS_ENABLED = os.getenv('CARD_ENABLE_EXTRA_DOMAINS', 'true') == 'true'


def bank_life_jar(module):
    checkout = Path(os.getenv('CARD_BANK_LIFE_BUILD', git/'bank-life'))
    return checkout/module/'target'/(module+'.jar')


def mock_jar():
    return git/'credit-card-internal-system-mock/target/life-mock.jar'


def bank_life_settings():
    env_path = Path(os.getenv('CARD_BANK_LIFE_ENV', git/'bank-life/deployment/env.local'))
    settings = {}
    for line in env_path.read_text(encoding='utf-8-sig').splitlines():
        line = line.strip()
        if line and not line.startswith('#') and '=' in line:
            key, value = line.split('=', 1)
            settings[key.strip()] = value.strip().strip(chr(34)+chr(39))
    return settings


def domain_mock():
    settings = bank_life_settings()
    options = {k: settings[k] for k in (
        'ES_ADDRESS','ES_USERNAME','ES_PASSWORD','ES_MARKETING_INDEX',
        'ES_TRADITIONAL_PRODUCT_INDEX') if settings.get(k)}
    if es := os.getenv('CARD_DOMAIN_ES_URL'):
        options['ES_ADDRESS'] = es
    service('domain-mock',29629,mock_jar(),['--host',addr,'--port','29629'],
            MOCK_DEMO_CARDS='true',PARAMS_LOG_DIR=str(w/'domain-mock/params'),**options)


def run_domain(name):
    port, domain = DOMAINS[name]
    cfg = model()
    settings = bank_life_settings()
    mock = 'http://127.0.0.1:29629'
    fixture = os.getenv('CARD_DOMAIN_FIXTURE_EMBEDDING_URL')
    if not fixture and not settings.get('EMBEDDING_API_KEY'):
        raise ValueError('Configure EMBEDDING_API_KEY in bank-life deployment/env.local')
    options = {k: settings[k] for k in (
        'ES_ADDRESS', 'ES_USERNAME', 'ES_PASSWORD', 'ES_PRODUCT_INDEX', 'ES_ITEM_INDEX',
        'ES_MARKETING_INDEX', 'ES_USER_PROFILE_INDEX', 'ES_USER_BEHAVIOR_INDEX',
        'EMBEDDING_MODEL', 'EMBEDDING_URL') if settings.get(k)}
    options.update(
        EMBEDDING_API_KEY=settings.get('EMBEDDING_API_KEY',''), CARD_MOCK_ORIGIN=mock,
        CARD_DEMO_MODEL_IO='true', CARD_USAGE_RECEIPT='true', CARD_GRAPH_RECEIPT='true',
        LLM_API_BASE=cfg['base_url'], LLM_MODEL=cfg['name'], LLM_API_KEY=cfg['api_key'],
        LLM_STREAM_ENABLED=os.getenv('LLM_STREAM_ENABLED','false'),
        LLM_TIMEOUT_MS='48000', DEFAULT_USER_ID='card_demo', SAFETY_FENCE_URL=mock+'/text/v4')
    if domain == 'local_deal':
        options.update({k:settings[k] for k in ('REC_URL','REC_MODEL','REC_API_KEY')})
        options.update(URL_QUERY_USER_INFO=mock+'/accountApi/queryUserInfoNew',
                       URL_POLICY_RESPONSE=mock+'/accountApi/getResponse')
    elif domain == 'marketing':
        options['URL_ACT_QUALIFICATION'] = mock+'/eaip/cib/xlife/mkt/aiAgent/judgeActQualification.json'
    else:
        product_index = settings.get('ES_PRODUCT_INDEX') or 'point_products_embed_new'
        options.update(ES_PRODUCT_INDEX=product_index,
                       ES_VECTOR_INDEX=settings.get('ES_VECTOR_INDEX') or product_index,
                       ES_TRADITIONAL_PRODUCT_INDEX=settings.get('ES_TRADITIONAL_PRODUCT_INDEX') or product_index,
                       URL_FIND_BIND_CARD=mock+'/paycard/findBindCard.json',
                       URL_POINT_BALANCE=mock+'/bonus/httpservice.do',
                       URL_QUERY_USER_INFO=mock+'/accountApi/queryUserInfoNew',
                       URL_CIF_QUERY=mock+'/accountApi/getCif',
                       URL_TRADITIONAL_REC=mock+'/api/traditionalPointsRec')
    es = os.getenv('CARD_DOMAIN_ES_URL')
    if es:
        options['ES_ADDRESS'] = es
    if fixture:
        options.update(EMBEDDING_URL=fixture, EMBEDDING_API_KEY='')
        if domain == 'local_deal':
            options['REC_ENABLED'] = 'false'
    service(name,port,bank_life_jar('life-'+name),['--server.address='+addr,'--server.port='+str(port)],
            resource_attributes=',business_type='+domain,**options)


def rights():
    cfg=model()
    mock='http://127.0.0.1:29613'
    service('rights',29612,bank_life_jar('life-card-rights'),
            ['--server.address='+addr,'--server.port=29612'],resource_attributes=',business_type=card_rights',
            LLM_API_BASE=cfg['base_url'],
            LLM_MODEL=cfg['name'],LLM_API_KEY=cfg['api_key'],HTTP_SSL_VERIFY='true',
            LLM_STREAM_ENABLED=os.getenv('LLM_STREAM_ENABLED','false'),
            URL_FIND_BIND_CARD=mock+'/paycard/findBindCard.json',URL_MY_RIGHTS=mock+'/ciblive/api/myrights/myallright',
            CARD_MOCK_ORIGIN=mock,CARD_DEMO_MODEL_IO='true',CARD_USAGE_RECEIPT='true',CARD_TURN_RECEIPT='true',CARD_GRAPH_RECEIPT='true',WORKFLOW_EXECUTE_TIMEOUT='115',LLM_TIMEOUT_MS='48000',
            SAFETY_FENCE_URL=mock+'/text/v4',DEFAULT_USER_ID='card_demo')

def intent():
    path=private/'model_config.json'
    path.write_text(json.dumps({'model_config':model()}),encoding='utf8')
    try:
        service('intent',29611,next((git/'openJiuwen-mobile-bank-intent-core/openJiuwen-mobile-bank-server/target').glob('*.jar')),
            ['--server.address='+addr,'--server.port=29611','--model.config.path='+str(path)],
            CARD_DEMO_MODEL_IO='true',WORKFLOW_EXECUTE_TIMEOUT='150',CARD_RIGHTS_TIMEOUT_SECONDS='125',
            CARD_RIGHTS_URL='http://127.0.0.1:29612',CONTENT_SECURITY_ENABLED='false',
            LOCAL_DEAL_URL='http://127.0.0.1:'+('29626' if DOMAINS_ENABLED else '1'),
            MARKETING_URL='http://127.0.0.1:'+('29627' if DOMAINS_ENABLED else '1'),
            POINTS_MALL_URL='http://127.0.0.1:'+('29628' if DOMAINS_ENABLED else '1'),
            PROXY_BASE_URL='http://127.0.0.1:1')
    finally:
        # Only our temporary runtime model file, never a tracked source configuration.
        path.write_text('{}',encoding='utf8')

def phone():
    start('phone',29615,['node','node_modules/vite/bin/vite.js','--port','29615','--host',addr,'--strictPort'],app/'demo/mobile-bank-ui',
          VITE_CARD_MODE='true',VITE_BACKEND_HOST=addr,VITE_BACKEND_PORT='29614',VITE_OBS_TARGET='http://127.0.0.1:29600')
def gateway():
    start('gateway',29614,[sys.executable,'-B',root/'test/card_a/gateway.py'],CARD_TOOLS=str(tools),CARD_WORK=str(w))
def all_domains():
    mock()
    rights()
    if DOMAINS_ENABLED:
        domain_mock()
        for name in DOMAINS:
            run_domain(name)
    intent()
    gateway()
    phone()


if __name__=='__main__':
    for item in sys.argv[1:]:
        if item in DOMAINS:
            run_domain(item)
        else:
            dict(mock=mock,rights=rights,intent=intent,phone=phone,gateway=gateway,
                 **{'domain-mock':domain_mock, 'all':all_domains})[item]()
