"""Reconcile each demo turn's complete LLM usage and versioned outer workflow execution."""
import argparse
import json
from datetime import datetime, timezone
from pathlib import Path
from urllib.parse import urlencode

import card_graph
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
        graph_spans = [s for s in spans if s['spanKind'] == 'GRAPH_RUN']
        runs = trace['businessRuns']
        assert len(graph_spans) == len(runs) >= 1, tid
        run_by_id = {r['runId']: r for r in runs}
        assert len(run_by_id) == len(runs), tid

        root_spans = []
        child_spans = []
        for gs in graph_spans:
            assert gs['graphRunId'] in run_by_id, (tid, gs['graphRunId'])
            parent = by_id.get(gs.get('parentSpanId'))
            if parent and parent['spanKind'] == 'GRAPH_NODE':
                child_spans.append(gs)
            else:
                root_spans.append(gs)
        assert len(root_spans) == 1, (tid, len(root_spans))
        graph = root_spans[0]
        assert graph['graphId'] == domain, tid
        run = run_by_id[graph['graphRunId']]
        assert graph['graphRunId'] == run['runId'] and run['systemKey'] == system, tid

        def load_def(target_run, graph_id):
            ref = target_run['definitionRef']
            gid = ref.get('graphId') or graph_id
            raw_global = trace.get('graphDefinition')
            if raw_global:
                parsed = json.loads(raw_global)
                if parsed.get('graphId') == gid:
                    return parsed
            return json.loads(get('graph-definitions', graphId=gid, contentHash=ref['contentHash'])['definitionJson'])

        definition = load_def(run, graph['graphId'])
        assert definition['graphId'] == domain and definition['layoutHint'] == 'wrap-observed', tid
        all_nodes = [s for s in spans if s['spanKind'] == 'GRAPH_NODE']
        nodes = [s for s in all_nodes if s['graphRunId'] == run['runId']]
        assert all(n['parentSpanId'] == graph['spanId'] for n in nodes), tid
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

        child_summaries = []
        for cs in child_spans:
            parent_node = by_id[cs['parentSpanId']]
            assert parent_node['spanKind'] == 'GRAPH_NODE' and parent_node['graphRunId'] in run_by_id, tid
            crun = run_by_id[cs['graphRunId']]
            assert crun['systemKey'] == system, tid
            cdef = load_def(crun, cs['graphId'])
            assert cdef['graphId'] in card_graph.SUBGRAPH_NAMES, (tid, cdef['graphId'])
            cnodes = [n for n in all_nodes if n['graphRunId'] == crun['runId']]
            assert all(n['parentSpanId'] == cs['spanId'] for n in cnodes), tid
            cactual = {n['attributes']['graph.node.execution.id']: n['nodeId'] for n in cnodes}
            cexecs = crun['executions']
            assert len(cexecs) == len(cactual) == len(cnodes), tid
            clinks = {(edge['from'], target) for edge in cdef['edges']
                      for target in ([edge['to']] if 'to' in edge else edge['cond'].values())}
            cparallel = cdef['graphId'] in card_graph.PARALLEL_SUBGRAPHS
            csteps = [e['nodeId'] for e in cexecs]
            center = set()
            cexpected = {}
            for idx, row in enumerate(cexecs):
                assert row['stepIndex'] == idx and cactual[row['executionId']] == row['nodeId'], tid
                pred = row.get('predecessorNodeId')
                if cparallel:
                    if pred is not None:
                        assert pred in center and (pred, row['nodeId']) in clinks, (tid, row)
                        cexpected[(pred, row['nodeId'])] = [row['executionId']]
                else:
                    assert pred == (csteps[idx - 1] if idx else None), (tid, row)
                    if idx:
                        assert (csteps[idx - 1], row['nodeId']) in clinks, (tid, row)
                        cexpected[(csteps[idx - 1], row['nodeId'])] = [row['executionId']]
                center.add(row['nodeId'])
            cobs = {(e['from'], e['to']): e['evidenceIds'] for e in crun['edges'] if e['state'] == 'OBSERVED'}
            assert cobs == cexpected, (tid, cdef['graphId'], cobs, cexpected)
            assert {n['nodeId'] for n in crun['nodes'] if n['state'] == 'OBSERVED'} == set(csteps), tid
            child_summaries.append(dict(
                runId=crun['runId'], graphId=cdef['graphId'],
                parentRunId=parent_node['graphRunId'],
                parentExecutionId=parent_node['attributes']['graph.node.execution.id'],
                revision=crun['definitionRef']['revision'], steps=csteps))

        models = [span for span in spans if span['spanKind'] == 'GEN_AI']
        control = [m for m in models if m['attributes'].get('ai.model.role') == 'control']
        business = [m for m in models if m not in control]
        assert bool(business) == (intent != 'POINTS_MALL_BALANCE'), tid
        for model in control:
            assert model['parentSpanId'] in by_id and model['attributes'].get('ai.control.layer'), tid
            assert model['attributes']['turn.id'] == tid and model['attributes']['session.id'] == session, tid
        for model in business:
            parent = by_id.get(model['parentSpanId'])
            while parent and parent['spanKind'] != 'GRAPH_NODE':
                parent = by_id.get(parent['parentSpanId'])
            assert parent and parent['graphRunId'] in run_by_id, (tid, model['spanId'])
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
        def subtotal(items):
            if any(m['tokenBreakdown'] is None for m in items):
                return None
            return sum(m['tokenBreakdown']['inputTokens'] + m['tokenBreakdown']['outputTokens'] for m in items)
        split = trace.get('modelTokenSplit')
        if control or split or recorded.get('modelTokenSplit'):
            if not missing:
                assert split == recorded.get('modelTokenSplit') == dict(control=subtotal(control),
                    business=subtotal(business), total=expected, control_calls=len(control)), tid
            else:
                assert not split and not recorded.get('modelTokenSplit'), tid
        results.append(dict(traceId=tid, intent=intent, graphId=domain, runId=run['runId'],
                            controlLayers=[m['attributes']['ai.control.layer'] for m in control],
                            businessModelCalls=len(business), modelTokenSplit=split,
                            revision=run['definitionRef']['revision'], modelCalls=len(models),
                            callsMissingUsage=missing, measuredInputTokens=incoming, measuredOutputTokens=outgoing,
                            tokens=recorded['tokens'], steps=steps, childRuns=child_summaries))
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
