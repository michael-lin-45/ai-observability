"""Reconcile four-domain demo browser turns with the public platform read APIs."""
from datetime import datetime, timezone
import json
import math
import urllib.parse

from stack import base, login, system, w

SERVICE = {
    'card_rights': 'card-rights',
    'local_deal': 'card-local-deal',
    'marketing': 'card-marketing-activities',
    'points_mall': 'card-points-mall',
}
PERFORMANCE = {
    'card_rights_query', 'local_deal', 'marketing_recommend',
    'points_mall_browse', 'points_mall_extract',
}


def check(ui_turns):
    session = ui_turns[0]['session']
    assert len(ui_turns) == 6 and {turn['domain'] for turn in ui_turns} == set(SERVICE)
    assert all(turn['session'] == session and turn['count'] > 0 for turn in ui_turns)
    client = login()

    def get(route, **params):
        url = base + '/api/v1/' + route + '?' + urllib.parse.urlencode(dict(systemKey=system, **params))
        with client.open(url, timeout=45) as response:
            result = json.load(response)
        assert result['code'] == 0, route
        return result['data']

    replay = get('sessions/' + session, producer='card-gateway')
    assert replay['systemKey'] == system
    assert replay['turnCount'] == len(ui_turns)
    session_logs = get('logs', sessionId=session, size=200)['content']
    report = dict(system=system, session=session, turns=[])
    for ui, turn in zip(ui_turns, replay['turns'], strict=True):
        tid = ui['trace']
        assert turn['traceId'] == tid and turn['intent'] == ui['intent'], ui['intent']
        assert turn['userMessage'] == ui['question'] and turn['aiMessage'], ui['intent']
        trace = get('traces/' + tid)
        assert trace['sessionId'] == session and trace['systemKey'] == system, tid
        assert trace['missingParentCount'] == 0, tid
        assert trace['businessStatus'] == 'COMPLETED', (tid, trace['businessStatus'])
        assert trace['businessStatusSource'] == 'EXACT_SESSION_TURN', tid
        assert trace['fieldEvidence']['businessStatus']['turnId'] == turn['turnId'], tid
        spans = trace['collectedSpans']
        span_ids = {span['spanId'] for span in spans}
        roots = [span for span in spans if not span['parentSpanId']]
        assert len(span_ids) == len(spans) and len(roots) == 1, tid
        assert roots[0]['statusCode'] == 'OK' and roots[0]['attributes'].get('url.path') == '/api/bank/chat', tid
        paths = {span['attributes'].get('url.path') for span in spans}
        assert {'/api/bank/chat/stream', '/agent/' + ui['domain']} <= paths, tid
        logs = get('logs', traceId=tid, size=100)['content']
        services = {log['serviceName'] for log in logs}
        mock = 'card-mock' if ui['domain'] == 'card_rights' else 'card-domain-mock'
        assert {'card-gateway', 'card-intent', SERVICE[ui['domain']], mock} <= services, (tid, services)
        assert all(log['sessionId'] == session and log['traceId'] == tid and log['turnId'] == tid
                   and log['producer'] == 'card-gateway' and log['spanId'] in span_ids for log in logs), tid
        assert {log['id'] for log in logs} == {log['id'] for log in session_logs if log['traceId'] == tid}, tid
        models = [span for span in spans if span['spanKind'] == 'GEN_AI']
        if ui['intent'] != 'POINTS_MALL_BALANCE':
            assert models and any(span['tokenBreakdown'] for span in models), tid
            assert any(float(span['attributes'].get('gen_ai.client.operation.time_to_first_chunk', 0)) > 0
                       for span in models), tid
        if ui['domain'] == 'card_rights':
            assert len(models) == 2 and all(span['ioPrompt'] and span['ioResponse'] for span in models)
            assert {'query_cards', 'query_benefits', 'match_benefit_llm', 'guide_llm', 'benefit_reply'} <= {
                span['nodeId'] for span in spans if span['spanKind'] == 'GRAPH_NODE'
            }
        report['turns'].append(dict(**ui, spans=len(spans), modelSpans=len(models),
                                    businessStatus=trace['businessStatus'], technicalStatus=trace['statusCode'],
                                    logs=len(logs), services=sorted(services)))
    report['metrics'] = {}
    for metric in ('REL-016', 'RUN-002', 'RUN-004', 'RUN-005', 'REL-018'):
        data = get('metrics/query', metricId=metric)
        points = [p for p in data['points'] if p['value'] is not None and math.isfinite(p['value'])]
        assert data['status'] == 'FRESH' and points, (metric, data['status'])
        domains = sorted({p.get('tags', {}).get('business_type') for p in points} & set(SERVICE))
        if metric in ('RUN-004', 'RUN-005'):
            assert set(domains) == set(SERVICE), (metric, domains)
        report['metrics'][metric] = dict(source=data['source'], points=len(points), domains=domains)
    overview = get('ai/insights/v2/overview', range='24h')
    assert overview['appliedSystems'] == [system]
    coverage = {row['metricId']: row['queryStatus'] for row in overview['coverage']}
    assert all(coverage.get(metric) == 'FRESH' for metric in ('REL-016', 'RUN-005', 'REL-018'))
    performance = get('ai/agent-performance', dimension='agent')
    agents = performance['categories']['agent']
    assert PERFORMANCE <= {agent.split('/', 1)[-1] for agent in agents}, agents
    report['insight'] = dict(generatedAt=overview['generatedAt'], agents=agents)
    report['verifiedAt'] = datetime.now(timezone.utc).isoformat()
    return report


if __name__ == '__main__':
    turns = json.loads((w/'four-domains-turns.json').read_text(encoding='utf8'))
    result = check(turns)
    (w/'four-domains-verified.json').write_text(json.dumps(result, ensure_ascii=False, indent=2), encoding='utf8')
    print(json.dumps(result, ensure_ascii=False))
