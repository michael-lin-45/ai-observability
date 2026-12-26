"""Compare platform read-back and browser turn IDs. No prompts or credentials in artifacts."""
import json
import sys
from pathlib import Path
from urllib.parse import urlencode

from stack import base, login, system
from verify_domain_runs import verify
from verify_domains import SERVICE


def check(out):
    run = json.loads((out / 'browser.json').read_text('utf8'))
    turns = run['turns']
    assert not run['failures']
    client = login()
    def get(path, **params):
        scope = urlencode(dict(systemKey=system, **params))
        with client.open(f'{base}/api/v1/{path}?{scope}',timeout=40) as response:
            payload = json.load(response)
        assert payload['code'] == 0
        return payload['data']

    def logs(**params):
        result=[]
        for page in range(100):
            data = get('logs', size=100, page=page, **params)
            result.extend(data['content'])
            if data.get('last') or len(data['content']) < 100:
                return result
        raise RuntimeError('too many log pages')

    sid=turns[0]['session']
    session=get('sessions/'+sid, producer='card-gateway')
    session_logs=logs(sessionId=sid)
    print('Session',sid,session['tokens'],session['turnCount'],session.get('userId'))
    assert session['userId']==turns[0]['user']
    assert len({row['trace'] for row in turns})==len(turns)
    rows=[]
    for row,turn in zip(turns,session['turns'],strict=True):
        tid=row['trace']
        trace=get('traces/'+tid)
        spans=trace['collectedSpans']
        ids={s['spanId'] for s in spans}
        roots=[s for s in spans if not s.get('parentSpanId')]
        entries=logs(traceId=tid)
        services=sorted({r['serviceName'] for r in entries})
        linked=all(r.get('turnId')==tid and r.get('sessionId')==sid and r.get('producer')=='card-gateway'
                   and r.get('spanId') in ids for r in entries)
        same={r['id'] for r in entries}=={r['id'] for r in session_logs if r['traceId']==tid}
        models=[s for s in spans if s['spanKind']=='GEN_AI']
        usage=[s['tokenBreakdown'] for s in models if s.get('tokenBreakdown') is not None]
        incoming=sum(u['inputTokens'] for u in usage)
        outgoing=sum(u['outputTokens'] for u in usage)
        assert turn.get('tokens')==(incoming+outgoing if len(usage)==len(models) else None),tid
        summary=dict(trace=tid,root=roots[0]['spanId'] if len(roots)==1 else None,
                     technical=trace['statusCode'], modelCalls=len(models), reported=len(usage),
                     incoming=incoming,outgoing=outgoing,
                     retrieval=[{k:v for k,v in s['attributes'].items() if k.startswith('rag.')}
                                for s in spans if s['spanKind']=='RAG'], intent=turn.get('intent'), state=trace.get('businessStatus'),
                     spans=len(ids),roots=len(roots),missing=trace['missingParentCount'],
                     graphs=len(trace.get('businessRuns') or []),tokens=turn.get('tokens'),
                     aux=turn.get('auxModelGroups'),services=services,logs=len(entries),linked=linked,same=same,
                     traceMatch=tid==turn['traceId'] and sid==trace['sessionId'] and
                       trace['systemKey']==system and row['intent']==turn.get('intent'),
                     gateway=len(roots)==1 and roots[0]['attributes'].get('url.path')=='/api/bank/chat/stream')
        print(row['intent'],summary['state'],summary['tokens'],summary['graphs'],list(summary['aux'] or {}),services,linked,same)
        rows.append(summary)
    (out/'readback.json').write_text(json.dumps(rows,ensure_ascii=False,indent=2),'utf8')
    if run['mode']=='S':
        reconciled=verify(turns)
        (out/'graphs.json').write_text(json.dumps(reconciled,ensure_ascii=False,indent=2),'utf8')
    for r,row in zip(rows,turns,strict=True):
        assert r['traceMatch'] and r['gateway'] and r['missing']==0 and r['state']=='COMPLETED', r['trace']
        assert r['technical']=='OK' and row['status']==200 and row['session']==sid
        assert r['same'] and r['linked'] and {'card-gateway','card-intent',SERVICE[row['domain']]}<=set(r['services']),r['trace']


if __name__=='__main__':
    check(Path(sys.argv[1]))
