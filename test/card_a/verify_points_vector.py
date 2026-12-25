"""Click the scale recommendation and reconcile the real retrieval and TTFT for that turn."""

from datetime import datetime, timedelta, timezone
from pathlib import Path
import base64
import http.client
import json
import math
import re
import ssl
import subprocess
import tempfile
import time
import urllib.parse
import urllib.request
import zipfile

from stack import addr, base, login, psutil, system, w

QUESTION = '积分商城有体重计可以用积分换吗？'
DOMAIN = 'points_mall'
METRIC = 'workbuddy_gen_ai_client_operation_time_to_first_chunk_milliseconds'
TTFT = 'gen_ai.client.operation.time_to_first_chunk'


def points_runtime():
    record = json.loads((w/'points-mall.pid.json').read_text(encoding='utf8'))
    process = psutil.Process(record['pid'])
    assert process.create_time() == record['created'], '积分商城运行记录已失效'
    env = process.environ()
    assert env.get('LLM_STREAM_ENABLED') == 'true', '积分商城需要开启 LLM_STREAM_ENABLED'
    args = process.cmdline()
    with zipfile.ZipFile(args[args.index('-jar') + 1]) as jar:
        config = jar.read('BOOT-INF/classes/application.yml').decode('utf8')

    def property_value(name):
        if name in env:
            return env[name]
        match = re.search(r'\$\{' + name + r':([^}]*)}', config)
        assert match, f'制品缺少 {name} 配置'
        return match[1]

    es = urllib.parse.urlsplit(property_value('ES_ADDRESS'))
    embedding = urllib.parse.urlsplit(property_value('EMBEDDING_URL'))
    for endpoint in (es, embedding):
        assert endpoint.scheme in ('https', 'http') and endpoint.hostname not in (
            None, 'localhost', '127.0.0.1', '::1'), '该用例需要真实 ES 和向量服务'
        assert not endpoint.username and not endpoint.password, '端点配置不能含用户信息'
    product_index = property_value('ES_PRODUCT_INDEX')
    vector_index = property_value('ES_VECTOR_INDEX')
    for index in (product_index, vector_index):
        assert re.fullmatch(r'[a-z0-9_-]+', index), '需要明确的测试索引'
    username = property_value('ES_USERNAME')
    password = property_value('ES_PASSWORD')
    ssl_verify = env.get('HTTP_SSL_VERIFY', 'false').lower() == 'true'
    return process, es, embedding, product_index, vector_index, username, password, ssl_verify


def lexical_count(endpoint, index, username, password, ssl_verify):
    if endpoint.scheme == 'https':
        context = ssl.create_default_context() if ssl_verify else ssl._create_unverified_context()
        conn = http.client.HTTPSConnection(endpoint.hostname, endpoint.port, context=context, timeout=20)
    else:
        conn = http.client.HTTPConnection(endpoint.hostname, endpoint.port, timeout=20)
    headers = {'Content-Type': 'application/json'}
    if username or password:
        token = base64.b64encode(f'{username}:{password}'.encode()).decode()
        headers['Authorization'] = 'Basic ' + token
    # Use the same required name match as Q_n. Extra filters cannot create hits.
    body = json.dumps({'query': {'match': {'name': '体重计'}}}, ensure_ascii=False).encode()
    try:
        conn.request('POST', endpoint.path.rstrip('/')+'/'+index+'/_count', body, headers)
        response = conn.getresponse()
        assert response.status == 200, f'关键词计数返回 HTTP {response.status}'
        return json.load(response)['count']
    finally:
        conn.close()


def histogram(pid):
    query = ('{__name__=~"' + METRIC + '_(count|sum)",system_key="' + system
             + '",business_type="' + DOMAIN + '",service_name="card-points-mall",'
             + 'streaming="true",process_pid="' + str(pid) + '"}')
    url = f'http://{addr}:29610/api/v1/query?' + urllib.parse.urlencode({'query': query})
    client = urllib.request.build_opener(urllib.request.ProxyHandler({}))
    with client.open(url, timeout=15) as response:
        results = json.load(response)['data']['result']
    if not results:
        return None
    by_name = {}
    instances = set()
    for item in results:
        labels = item['metric']
        stat = labels['__name__'].rsplit('_', 1)[1]
        value = float(item['value'][1])
        assert math.isfinite(value) and value >= 0
        by_name[stat] = by_name.get(stat, 0) + value
        instances.add(labels['service_instance_id'])
    assert set(by_name) == {'count', 'sum'} and len(instances) == 1, '直方图来源或样本不完整'
    return dict(by_name, instance=instances.pop())


def wait_for(check, description, timeout=90):
    deadline = time.monotonic() + timeout
    while True:
        value = check()
        if value is not None:
            return value
        if time.monotonic() >= deadline:
            raise AssertionError(description)
        time.sleep(4)


def phone(output):
    output.parent.mkdir(parents=True, exist_ok=True)
    browser_script = Path(__file__).with_name('browser.cjs')
    subprocess.run(['node', str(browser_script), 'points-vector', str(output), QUESTION],
                   cwd=browser_script.parent, check=True, timeout=190)
    return json.loads(output.read_text(encoding='utf8'))


def trace_samples(trace, turn, es, embedding, vector_index):
    assert trace['systemKey'] == system and trace['sessionId'] == turn['session']
    assert trace['intent'] == 'POINTS_MALL_EXTRACT', trace['intent']
    assert trace['missingParentCount'] == 0 and turn['names']
    spans = trace['collectedSpans']
    by_id = {span['spanId']: span for span in spans}
    assert len(by_id) == len(spans) and sum(not s['parentSpanId'] for s in spans) == 1
    roots = {span['spanId'] for span in spans if span['attributes'].get('url.path') == '/agent/points_mall'}
    assert roots, 'Trace 缺少积分商城入口'
    # A completed turn may contain a failed optional model call.
    assert any(not span['parentSpanId'] and span['statusCode'] == 'OK' and
               span['attributes'].get('url.path') == '/api/bank/chat' and
               span['attributes'].get('business_type') == DOMAIN for span in spans), '手机入口 Span 未成功完成'

    def inside_domain(span):
        seen = set()
        while span is not None and span['spanId'] not in seen:
            if span['spanId'] in roots:
                return True
            seen.add(span['spanId'])
            span = by_id.get(span['parentSpanId'])
        return False

    def http_call(span, endpoint, path):
        attributes = span['attributes']
        url = attributes.get('url.full') or attributes.get('http.url') or ''
        expected = (endpoint.scheme, endpoint.hostname, endpoint.port or
                    (443 if endpoint.scheme == 'https' else 80))
        if url:
            actual = urllib.parse.urlsplit(url)
            address = (actual.scheme, actual.hostname, actual.port or
                       (443 if actual.scheme == 'https' else 80))
            matched = address == expected and actual.path == path
        else:
            matched = (attributes.get('server.address') == expected[1] and
                       str(attributes.get('server.port', '')) == str(expected[2]) and
                       attributes.get('url.path') == path)
        return (matched and attributes.get('http.request.method') == 'POST' and
                str(attributes.get('http.response.status_code')) == '200')

    # Trace query returns the collected spans in start-time order.
    domain = [span for span in spans if inside_domain(span)]
    targets = [
        ('keyword', es, es.path.rstrip('/')+'/_msearch'),
        ('embedding', embedding, embedding.path),
        ('vectorSearch', es, es.path.rstrip('/')+'/'+vector_index+'/_search'),
    ]
    found = {}
    cursor = 0
    for name, endpoint, path in targets:
        for idx in range(cursor, len(domain)):
            if http_call(domain[idx], endpoint, path):
                found[name] = dict(spanId=domain[idx]['spanId'], path=path, httpStatus=200)
                cursor = idx + 1
                break
        assert name in found, f'同一条 Trace 缺少 {name} 调用'
    samples = []
    for span in domain:
        attributes = span['attributes']
        if span['spanKind'] != 'GEN_AI' or TTFT not in attributes:
            continue
        ms = float(attributes[TTFT])
        assert attributes.get('streaming') in (True, 'true') and span['statusCode'] == 'OK'
        assert math.isfinite(ms) and 0 < ms <= span['durationMs'] + 1
        samples.append(dict(spanId=span['spanId'], ttftMs=ms))
    assert samples, 'Trace 缺少模型 TTFT'
    return found, samples


def reconcile(out):
    process, es, embed, product, vector, user, password, verify_ssl = points_runtime()
    count = lexical_count(es, product, user, password, verify_ssl)
    assert count == 0, f'商品名关键词检索命中 {count} 条，当前数据下无法验证回退'
    pid = process.pid
    before = histogram(pid)
    if before is None:
        print('预热积分商城 TTFT 以建立 Prometheus 基线', flush=True)
        phone(out/'warmup'/'turn.json')
        before = wait_for(lambda: histogram(pid), '未收到预热轮次的 RUN-004 基线')
    (out/'histogram-before.json').write_text(json.dumps(before, indent=2), encoding='utf8')
    turn = phone(out/'turn.json')
    client = login()

    def get(route, **params):
        url = base+'/api/v1/'+route+'?'+urllib.parse.urlencode(dict(systemKey=system, **params))
        with client.open(url, timeout=30) as response:
            payload = json.load(response)
        assert payload['code'] == 0, (route, payload['code'])
        return payload['data']

    def ready_trace():
        try:
            trace = get('traces/'+turn['trace'])
        except urllib.error.HTTPError as exc:
            if exc.code != 404:
                raise
            return None
        if (trace['sessionId'] == turn['session'] and trace['missingParentCount'] == 0 and
                trace['rootServiceName'] == 'card-gateway' and trace['businessStatus'] == 'COMPLETED'):
            return trace
        return None

    trace = wait_for(ready_trace, '未收到完整的 Trace')
    assert trace['businessStatus'] == 'COMPLETED', trace['businessStatus']
    assert trace['businessStatusSource'] == 'EXACT_SESSION_TURN'
    assert trace['fieldEvidence']['businessStatus']['turnId'] == trace['traceId']
    calls, samples = trace_samples(trace, turn, es, embed, vector)
    expected = sum(s['ttftMs'] for s in samples)

    def metric_delta():
        after = histogram(pid)
        if after is None:
            return None
        assert after['instance'] == before['instance'], '积分商城进程在验收期间重启'
        added = after['count'] - before['count']
        if added < len(samples):
            return None
        total = after['sum'] - before['sum']
        assert added == len(samples) and math.isclose(total, expected, abs_tol=0.01), (
            '直方图增量与 Trace 不一致', added, total, len(samples), expected)
        return dict(count=int(added), sumMs=round(total, 4))

    delta = wait_for(metric_delta, 'Prometheus 未收到本轮完整的 TTFT 样本')
    completed = datetime.fromisoformat(turn['completedAt'])

    def metric_view():
        result = get('metrics/query', metricId='RUN-004', step='5m')
        matches = []
        for point in result['points']:
            tags = point.get('tags') or {}
            if (tags.get('business_type') == DOMAIN and tags.get('process_pid') == str(pid) and
                    point.get('value') is not None and math.isfinite(point['value']) and
                    datetime.fromisoformat(point['timestamp']) >= completed):
                matches.append(point)
        if matches and result['status'] == 'FRESH':
            point = max(matches, key=lambda p:p['timestamp'])
            return dict(status=result['status'], source=result['source'], metricId='RUN-004',
                        businessType=DOMAIN, point={k:point.get(k) for k in ('timestamp','value','p95')})
        return None

    view = wait_for(metric_view, '平台 RUN-004 没有本轮之后的新数据', timeout=110)
    return dict(turn=turn, keywordMatches=count, traceStatus=trace['statusCode'],
                businessStatus=trace['businessStatus'], businessStatusSource=trace['businessStatusSource'],
                traceCalls=calls, modelSamples=samples,
                histogramDelta=delta, platformMetric=view, verifiedAt=datetime.now(timezone.utc).isoformat())


if __name__ == '__main__':
    out = Path(tempfile.mkdtemp(prefix='points-vector-', dir=w))
    print('evidence', out, flush=True)
    result = reconcile(out)
    (out/'verified.json').write_text(json.dumps(result, ensure_ascii=False, indent=2)+'\n', encoding='utf8')
    print(json.dumps(result, ensure_ascii=False))
