"""Reconcile each demo turn's complete LLM usage and versioned outer workflow execution."""
import argparse
import json
from datetime import datetime, timezone
from pathlib import Path
from urllib.parse import urlencode

from stack import base, login, system, w

EXPECTED = {
    'CARD_RIGHTS_QUERY': ('query_cards', 'query_benefits', 'benefit_reply'),
    'LOCAL_DEAL': ('geo_guard', 'search_keyword', 'copywriting'),
    'MARKETING_RECOMMEND': ('select_parse', 'recommend_qualification', 'recommend_copywriting'),
    'POINTS_MALL_BROWSE': ('traditional_cif', 'traditional_products', 'traditional_copywriting'),
    'POINTS_MALL_EXTRACT': ('extract_params', 'extract_retrieve', 'extract_copywriting'),
    'POINTS_MALL_BALANCE': ('balance_guard', 'balance_query', 'balance_reply'),
}
OFF_PATH = {
    'MARKETING_RECOMMEND': ('general_rule_qualify', 'specific_rule_extract', 'progress_qualify'),
    'POINTS_MALL_BROWSE': ('balance_query', 'extract_retrieve'),
    'POINTS_MALL_EXTRACT': ('balance_query', 'traditional_products'),
    'POINTS_MALL_BALANCE': ('traditional_products', 'extract_retrieve'),
}


def verify(turns, allow_incomplete=False):
    session = turns[0]['session']
    assert {t['intent'] for t in turns} == set(EXPECTED)
    assert len(turns) == len(EXPECTED) and all(t['session'] == session for t in turns)
    client = login()

    def get(path, **params):
        scope = urlencode(dict(systemKey=system, **params))
        with client.open(f'{base}/api/v1/{path}?{scope}', timeout=35) as response:
            payload = json.load(response)
        assert payload['code'] == 0, path
        return payload['data']

    replay = get('sessions/' + session, producer='card-gateway')
    assert replay['turnCount'] == len(turns) and replay['systemKey'] == system
    results = []
    for turn, recorded in zip(turns, replay['turns'], strict=True):
        tid, intent, domain = turn['trace'], turn['intent'], turn['domain']
        assert recorded['traceId'] == tid and recorded['intent'] == intent, tid
        trace = get('traces/' + tid)
        assert trace['sessionId'] == session and trace['systemKey'] == system, tid
        assert trace['missingParentCount'] == 0, tid
        spans = trace['collectedSpans']
        by_id = {s['spanId']: s for s in spans}
        graph, = (s for s in spans if s['spanKind'] == 'GRAPH_RUN')
        assert graph['graphId'] == domain, tid
        run, = trace['businessRuns']
        assert graph['graphRunId'] == run['runId'] and run['systemKey'] == system, tid
        definition = json.loads(trace['graphDefinition'])
        assert definition['graphId'] == domain and definition['layoutHint'] == 'wrap-observed', tid
        nodes = [s for s in spans if s['spanKind'] == 'GRAPH_NODE']
        assert all(n['graphRunId'] == run['runId'] and n['parentSpanId'] == graph['spanId'] for n in nodes), tid
        actual = {n['attributes']['graph.node.execution.id']: n['nodeId'] for n in nodes}
        executions = run['executions']
        assert len(executions) == len(actual) == len(nodes), tid
        steps = [e['nodeId'] for e in executions]
        assert set(EXPECTED[intent]) <= set(steps) and not set(OFF_PATH.get(intent, ())) & set(steps), (intent, steps)
        assert [steps.index(node) for node in EXPECTED[intent]] == sorted(steps.index(node) for node in EXPECTED[intent]), tid
        assert all(e['stepIndex'] == index and actual[e['executionId']] == e['nodeId']
                   and e.get('predecessorNodeId') == (steps[index - 1] if index else None)
                   for index, e in enumerate(executions)), tid
        observed = {(e['from'], e['to']): e['evidenceIds'] for e in run['edges'] if e['state'] == 'OBSERVED'}
        assert observed == {(steps[i - 1], steps[i]): [executions[i]['executionId']] for i in range(1, len(steps))}, tid
        assert {node['nodeId'] for node in run['nodes'] if node['state'] == 'OBSERVED'} == set(steps), tid

        models = [span for span in spans if span['spanKind'] == 'GEN_AI']
        assert bool(models) == (intent != 'POINTS_MALL_BALANCE'), tid
        for model in models:
            parent = by_id.get(model['parentSpanId'])
            while parent and parent['spanKind'] != 'GRAPH_NODE':
                parent = by_id.get(parent['parentSpanId'])
            assert parent and parent['graphRunId'] == run['runId'], (tid, model['spanId'])
        measured = [m['tokenBreakdown'] for m in models if m['tokenBreakdown'] is not None]
        missing = len(models) - len(measured)
        if missing:
            assert allow_incomplete and recorded['tokens'] is None, (tid, missing, recorded['tokens'])
        else:
            assert trace['statusCode'] == 'OK', tid
        incoming = sum(usage['inputTokens'] for usage in measured)
        outgoing = sum(usage['outputTokens'] for usage in measured)
        expected = None if missing else incoming + outgoing
        assert recorded['tokens'] == expected, (intent, recorded['tokens'], expected)
        results.append(dict(traceId=tid, intent=intent, graphId=domain, runId=run['runId'],
                            revision=run['definitionRef']['revision'], modelCalls=len(models),
                            callsMissingUsage=missing, measuredInputTokens=incoming, measuredOutputTokens=outgoing,
                            tokens=recorded['tokens'], steps=steps))
    total = None if any(row['tokens'] is None for row in results) else sum(row['tokens'] for row in results)
    assert replay['tokens'] == total
    assert len({row['runId'] for row in results}) == len(results)
    return dict(session=session, system=system, tokens=total, turns=results,
                verifiedAt=datetime.now(timezone.utc).isoformat())


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('directory', type=Path, nargs='?', default=w)
    parser.add_argument('--allow-incomplete', action='store_true', help='Require missing usage to stay missing')
    args = parser.parse_args()
    directory = args.directory
    turns = json.loads((directory/'four-domains-turns.json').read_text(encoding='utf8'))
    result = verify(turns, allow_incomplete=args.allow_incomplete)
    (directory/'domain-runs-verified.json').write_text(json.dumps(result, ensure_ascii=False, indent=2), encoding='utf8')
    for turn in result['turns']:
        print(turn['intent'], turn['traceId'], turn['tokens'], len(turn['steps']))
