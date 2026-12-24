"""Reconcile real card UI turns with platform query APIs. No DB or metric writes."""
import json, time, urllib.parse
from stack import base, login, system, w

def check(turns):
    client=login()
    def get(route,**params):
        url=base+'/api/v1/'+route+'?'+urllib.parse.urlencode(dict(systemKey=system,**params))
        return json.load(client.open(url,timeout=45))['data']
    session=turns[0]['session']
    replay=get('sessions/'+session,producer='card-gateway')
    assert replay['systemKey']==system and replay['turnCount']==len(turns)
    report={'session':session,'system':system,'turns':[]}
    for ui,turn in zip(turns,replay['turns'],strict=True):
        tid=turn['traceId']
        assert tid==ui['trace'] and ui['session']==session and turn['intent']=='CARD_RIGHTS_QUERY'
        assert turn['userMessage'] and turn['aiMessage']
        trace=get('traces/'+tid)
        assert trace['systemKey']==system and trace['sessionId']==session and trace['missingParentCount']==0
        assert trace['rootServiceName']=='card-gateway' and trace['statusCode']=='OK'
        spans=trace['collectedSpans']
        assert len({s['spanId'] for s in spans})==len(spans)
        assert len([s for s in spans if not s['parentSpanId']])==1
        paths={s['attributes'].get('url.path') for s in spans}
        assert {'/api/bank/chat','/api/bank/chat/stream','/agent/card_rights','/paycard/findBindCard.json',
                '/ciblive/api/myrights/myallright'}<=paths
        calls=[s['tokenBreakdown'] for s in spans if s['spanKind']=='GEN_AI']
        assert calls and all(c is not None for c in calls)
        inputs=sum(c['inputTokens'] for c in calls)
        outputs=sum(c['outputTokens'] for c in calls)
        assert turn['tokens']==inputs+outputs
        logs=get('logs',traceId=tid)['content']
        assert any(l['traceId']==tid and l['systemKey']==system and l['sessionId']==session and
                   f"COMPLETED | benefits={ui['count']} |" in l['message'] for l in logs)
        report['turns'].append(dict(trace=tid,benefits=ui['count'],spans=len(spans),missingParents=0,
              calls=len(calls),input=inputs,output=outputs,tokens=turn['tokens'],ms=turn['durationMs']))
    assert sum(t['tokens'] for t in report['turns'])==replay['tokens']
    report['sessionTokens']=replay['tokens']
    report['metrics']={}
    for mid in ('REL-016','RUN-005','RUN-011','RUN-012','RUN-014'):
        res=get('metrics/query',metricId=mid)
        points=[p for p in res['points'] if p['value'] is not None]
        assert points and res['status']=='FRESH', (mid,res['status'])
        report['metrics'][mid]=dict(status=res['status'],source=res['source'],points=len(points))
    snapshot=get('ai/insights/v2/overview',range='24h')
    assert snapshot['appliedSystems']==[system]
    coverage=snapshot['coverage']
    fresh=[row['metricId'] for row in coverage if row['queryStatus']=='FRESH' and row['value'] is not None]
    assert set(report['metrics'])<=set(fresh)
    report['insight']=dict(generatedAt=snapshot['generatedAt'],fresh=fresh,
            noData=snapshot['dataReadiness']['noData'],waiting=snapshot['dataReadiness']['waiting'],
            evidence=snapshot['factEvidenceStatus'])
    return report
if __name__=='__main__':
    turns=json.loads((w/'ui-turns.json').read_text())
    result=check(turns)
    (w/'verified.json').write_text(json.dumps(result,indent=2),encoding='utf8')
    print(json.dumps(result,ensure_ascii=False))
