"""Run against an isolated WP-5 backend only. Credentials are supplied by the caller."""
import argparse
import datetime as dt
import hashlib
import json
import os
from pathlib import Path

import requests


def digest(data):
    return hashlib.sha256(json.dumps(data, ensure_ascii=False, sort_keys=True).encode()).hexdigest()


class Client:
    def __init__(self, port):
        self.base = f'http://127.0.0.1:{port}'
        self.ui = requests.Session()
        self.ui.trust_env = False
        self.machine = requests.Session()
        self.machine.trust_env = False

    def query(self, path, method='GET', **kwargs):
        if method != 'GET':
            csrf = self.query('/auth/csrf')
            kwargs['headers'] = {csrf['headerName']: csrf['token']}
        r = self.ui.request(method, self.base + '/api/v1' + path, timeout=75, **kwargs)
        assert r.ok, (path, r.status_code)
        body = r.json()
        assert body.get('code') == 0, (path, body.get('code'), body.get('message'))
        return body.get('data')

    def login(self, init=False):
        def auth(password):
            self.query('/auth/login', 'POST', data=[
                ('username', os.environ['OBS_BOOTSTRAP_ADMIN_USERNAME']), ('password', password)])
        if init:
            auth(os.environ['OBS_BOOTSTRAP_ADMIN_PASSWORD'])
            self.query('/auth/change-password', 'POST', json=dict([
                ('oldPassword', os.environ['OBS_BOOTSTRAP_ADMIN_PASSWORD']), ('newPassword', os.environ['WP5_CURRENT'])]))
            self.ui.cookies.clear()
        auth(os.environ['WP5_CURRENT'])
        return self.query('/auth/me')

    def ingest(self, path, body, status=200):
        r = self.machine.post(self.base + path, json=body, timeout=30,
                              headers={'Authorization': 'Bearer ' + os.environ['OBS_INGEST_TOKEN']})
        assert r.status_code == status, (path, r.status_code, r.text[:200])
        return r.json() if r.content else None


A = 'customer-service-agent'
B = 'delivery-agent'
PRODUCERS = {A: 'support-runtime', B: 'delivery-runtime'}
TRACE = {A: '61'*16, B: '62'*16}


def attr(k, v):
    return {'key': k, 'value': {'stringValue': v}}


def otlp(system, kind, now):
    attrs = [attr('service.name', system + '-api'), attr('obs.system.key', system),
             attr('producer.id', PRODUCERS[system])]
    at = int(now.timestamp() * 1000) * 1000000
    timing = dict(timeUnixNano=str(at), startTimeUnixNano=str(at - 60000000000))
    resource = {'resource': {'attributes': attrs}}
    if kind == 'traces':
        resource['scopeSpans'] = [{'spans': [dict(traceId=TRACE[system], spanId=TRACE[system][:16],
            name='L0-SupportRouter', kind=1, startTimeUnixNano=timing['startTimeUnixNano'],
            endTimeUnixNano=timing['timeUnixNano'], attributes=[])]}]
        return {'resourceSpans': [resource]}
    point = dict(**timing, asInt='17' if system == A else '31',
                 attributes=[attr('gen_ai.token.type', 'input'), attr('gen_ai.request.model', 'support-v1')])
    resource['scopeMetrics'] = [{'metrics': [{'name':'gen_ai.client.token.usage', 'unit':'{token}',
        'sum':dict(aggregationTemporality=2, isMonotonic=True, dataPoints=[point])}]}]
    return {'resourceMetrics':[resource]}


def negative(c, report):
    assert c.query('/settings/systems') == []
    bad = otlp(A,'traces',dt.datetime.now(dt.timezone.utc))
    attrs = bad['resourceSpans'][0]['resource']['attributes']
    del attrs[1:]
    c.ingest('/v1/traces',bad,403)
    attrs.extend([attr('obs.system.key','invalid owner')])
    c.ingest('/v1/traces',bad,403)
    attrs.extend([attr('obs.system.key',A)])
    c.ingest('/v1/traces',bad,400)
    bad_session = dict(schema_version='1.0',event_id='orphan',event_type='TURN_COMPLETED',
        session_id='orphan',turn_id='t0',producer='never-registered',sequence=1,
        occurred_at=dt.datetime.now(dt.timezone.utc).isoformat(),safe_projection={})
    c.ingest('/api/v1/sessions/events',bad_session,400)
    b = c.ingest('/api/v1/business-events',dict(event_type='app_page_view',page='home'))
    assert b['code']==40002, b
    assert c.query('/settings/systems') == []
    report['denials']=[403,403,400,400,b['code']]


def query_metric(c, mid, system):
    end=dt.datetime.now(dt.timezone.utc)+dt.timedelta(seconds=3)
    start=end-dt.timedelta(minutes=10)
    return c.query('/metrics/query',params={'metricId':mid,'systemKey':system,'step':'5m',
                                             'from':start.isoformat(),'to':end.isoformat()})


def registered(c, report):
    now=dt.datetime.now(dt.timezone.utc)-dt.timedelta(seconds=2)
    for system in (A,B):
        for kind in ('traces','metrics'):
            ack=c.ingest('/v1/'+kind,otlp(system,kind,now))
            assert ack['code']==0 and ack['data']['parsed']==1,ack
        me=c.query('/auth/me')
        assert system in me['readableSystemKeys']
        report[system]={'traceId':TRACE[system]}
    report['directory']=c.query('/settings/systems')
    assert {row['systemKey'] for row in report['directory']}=={A,B}
    for system in (A,B):
        traces=c.query('/traces',params=dict(systemKey=system,traceId=TRACE[system]))
        assert traces['totalElements']==1 and TRACE[system] in str(traces['content']),traces
        other=B if system==A else A
        assert c.query('/traces',params=dict(systemKey=system,traceId=TRACE[other]))['totalElements']==0
        report[system]['traceCount']=traces['totalElements']
        metric=query_metric(c,'RUN-011',system)
        assert [(p['systemKey'],p['value']) for p in metric['points']]==[(system,17 if system==A else 31)],metric
        print('token',system,str(metric)[:600],flush=True)
        report[system]['token']=metric
    rule=c.query('/alerts/rules','POST',json=dict(ruleName='Support usage',metricId='RUN-011',
        metricName='gen_ai.client.token.usage',threshold=10,operator='GT',durationSeconds=0,
        enabled=True,severity='WARNING',aggregation='LAST_VALUE',window='5m'))
    report['ruleId']=rule['id']
    report['evaluation']=c.query('/alerts/evaluate','POST')
    for system in (A,B):
        result=c.query('/alerts/events',params=dict(systemKey=system,ruleId=rule['id']))
        report[system]['alerts']=result
        assert [(x['systemKey'],x['observedValue'],x['status']) for x in result['content']]==[
            (system,17 if system==A else 31,'FIRING')], result
        print('alerts',system,str(result)[:620],flush=True)


def protocol(c, report):
    when=dt.datetime.now(dt.timezone.utc)-dt.timedelta(seconds=2)
    for system, prefix in [(A,'mbank_'),(B,'app_')]:
        base=dict(system_key=system,producer=PRODUCERS[system],session_id='shared-session',
                  user_id='visitor_042',turn_id='shared-turn',channel='app')
        post=lambda data:c.ingest('/api/v1/business-events',data)
        def send(name, **fields):
            request={**base,'event_type':prefix+name,'event_id':name,**fields}
            ack=post(request)
            assert ack['code']==0 and ack['message']=='ok', (name,ack)
            replay=post({**request,'event_type':('app_' if prefix=='mbank_' else 'mbank_')+name})
            assert replay['code']==0 and replay['message']=='duplicate',(name,replay)
        send('page_view',page='chat')
        send('question_submit',page='chat')
        turns=[('SUCCESS','ENTERED'),('FAILURE','CONTEXT_LIMIT_FAILURE'),('CANCELLED','NOT_ENTERED')]
        if system==B:
            turns.append(('SUCCESS','ENTERED'))
        for i,(technical,inference) in enumerate(turns):
            send('turn_outcome',turn_id='shared-'+str(i),event_id='turn-'+str(i),
                 admitted_at=when.isoformat(),technical_outcome=technical,inference_status=inference,
                 result={'SUCCESS':'completed','FAILURE':'error','CANCELLED':'cancelled'}[technical],
                 **({'outcome_reason':'UPSTREAM_ERROR'} if technical=='FAILURE' else {}))
        card=dict(card_id='item1',search_id='search1',exposure_id='view1',card_type='product')
        send('result_card_impression',**card,position=1)
        send('result_card_click',**card,action_type='open')
        flow=dict(flow_id='flow1',business_type='purchase',card_id='item1',search_id='search1',exposure_id='view1')
        send('business_flow_started',**flow)
        send('business_flow_completed',**flow,result='SUCCESS')
        forged=post({**base,'event_type':'app_page_view','page':'chat','event_id':'forged',
                     'producer':PRODUCERS[B if system==A else A]})
        assert forged['code']==40002,forged
        report[system]={'replays':6+len(turns),'forgedCode':forged['code']}
    verify_protocol(c,report)


def verify_protocol(c,report):
    for system in (A,B):
        report.setdefault(system,{})
        for mid in ('RUN-016','AGT-002','USG-001','USG-002','USG-003','BUS-009','BUS-017','BUS-020'):
            data=query_metric(c,mid,system)
            report[system][mid]=data
            points=data['points']
            if points:
                assert data['status']=='FRESH',data
                assert all(p.get('systemKey')==system or (not p.get('systemKey') and set(data['source_states'])=={system}) for p in points),data
                assert all(p.get('systemKey',system)==system for p in points)
            if mid in ('USG-001','USG-002','BUS-009','BUS-017'):
                assert points and points[-1]['value']==1,data
            if mid=='BUS-020':
                assert data['status']=='WAITING_EXTERNAL' and not points,data
            if mid in ('RUN-016','AGT-002'):
                expected={'RUN-016':(1,2) if system==A else (1,3),
                          'AGT-002':(1,3) if system==A else (2,4)}[mid]
                assert [(x['sum'],x['count']) for x in points]==[expected],points
                assert abs(points[0]['value']-expected[0]/expected[1])<1e-9
                assert points[0]['tags']['producer_id']==PRODUCERS[system]
            print(system,mid,data['status'],[(x.get('value'),x.get('count'),x.get('sum')) for x in data['points']][:6],flush=True)


def history(c, report):
    period=dict(to='2026-12-20T00:00:00Z')
    period['from']='2026-12-18T00:00:00Z'
    sessions=c.query('/sessions',params=dict(**period,size=100))
    traces=c.query('/traces',params={'from':period['from'],'size':100})
    report['sessions']=sessions
    report['traces']=traces
    report['conversion']=c.query('/ai/conversion-funnel',params=period)
    assert len(sessions['content'])==sessions['totalElements']==8
    assert len(traces['content'])==traces['totalElements']==15
    assert report['conversion']['sourceStatus']=='FRESH'
    assert len(report['conversion']['stages'])==5
    for t in ('diagnosis','accuracy','perf','token','external','funnel','satisfaction'):
        tab=c.query('/ai/insights/v2/tabs/'+t,params={'range':'7d'})
        assert tab['tabKey']==t and tab['dataReadiness']
        report[t]=tab
        print(t,len(tab['observations']),len(tab['metrics']),tab['factEvidenceStatus'],flush=True)


if __name__=='__main__':
    p=argparse.ArgumentParser()
    p.add_argument('mode',choices=['negative','registered','protocol','history','identity','verify_protocol'])
    p.add_argument('port',type=int)
    p.add_argument('output',type=Path)
    p.add_argument('--init',action='store_true')
    args=p.parse_args()
    client=Client(args.port)
    user=client.login(args.init)
    receipt={}
    try:
        if args.mode=='identity':
            receipt.update(systems=client.query('/settings/systems'),roles=user['roles'])
            assert 'SUPER_ADMIN' in user['roles']
        else:
            globals()[args.mode](client,receipt)
    finally:
        args.output.write_text(json.dumps(receipt,ensure_ascii=False,indent=2),encoding='utf8')
