"""Reconcile root and child execution receipts against the two normal benefits queries, without writing telemetry."""
import json
import sys
from pathlib import Path
from urllib.parse import urlencode
import card_graph
from stack import base, login, system, w


def _fetch_definition(client, detail, run, graph_id):
    ref = run['definitionRef']
    gid = ref.get('graphId') or graph_id
    content_hash = ref.get('contentHash')
    raw_global = detail.get('graphDefinition')
    if raw_global:
        parsed = json.loads(raw_global)
        if parsed.get('graphId') == gid:
            return parsed
    if content_hash:
        query = urlencode(dict(systemKey=system, graphId=gid, contentHash=content_hash))
        with client.open(f'{base}/api/v1/graph-definitions?{query}', timeout=30) as response:
            payload = json.load(response)['data']
        return json.loads(payload['definitionJson'])
    raise AssertionError(f'missing definition for run {run["runId"]} ({gid})')


def _links(definition):
    return {(edge['from'], target) for edge in definition['edges']
            for target in ([edge['to']] if 'to' in edge else edge['cond'].values())}


def _verify_run(run, graph_span, run_nodes, definition, is_root=False):
    assert run['systemKey'] == system
    assert graph_span['graphId'] == definition['graphId']
    assert graph_span['graphRunId'] == run['runId']
    assert all(s['graphRunId'] == run['runId'] and s['parentSpanId'] == graph_span['spanId'] for s in run_nodes)
    actual = {s['attributes']['graph.node.execution.id']: s['nodeId'] for s in run_nodes}
    executions = run['executions']
    assert len(run_nodes) == len(actual) == len(executions)
    links = _links(definition)
    parallel_allowed = (not is_root) and definition['graphId'] in card_graph.PARALLEL_SUBGRAPHS
    previous = None
    entered = set()
    expected_edges = {}
    for i, row in enumerate(executions):
        assert row['stepIndex'] == i and actual[row['executionId']] == row['nodeId']
        pred = row.get('predecessorNodeId')
        if parallel_allowed:
            if pred is not None:
                assert pred in entered and (pred, row['nodeId']) in links
                expected_edges[(pred, row['nodeId'])] = [row['executionId']]
        else:
            assert pred == previous
            if i:
                assert (previous, row['nodeId']) in links
                expected_edges[(previous, row['nodeId'])] = [row['executionId']]
        entered.add(row['nodeId'])
        previous = row['nodeId']
    observed = {(e['from'], e['to']): e['evidenceIds'] for e in run['edges'] if e['state'] == 'OBSERVED'}
    assert observed == expected_edges
    assert all(n['state'] == ('OBSERVED' if n['nodeId'] in actual.values() else 'UNKNOWN') for n in run['nodes'])
    return links, actual, [e['nodeId'] for e in executions]


def check_graph(client, turn):
    tid = turn['trace']
    with client.open(f'{base}/api/v1/traces/{tid}?systemKey={system}', timeout=30) as response:
        detail = json.load(response)['data']
    assert detail['systemKey'] == system and detail['sessionId'] == turn['session']
    assert detail['missingParentCount'] == 0
    spans = detail['collectedSpans']
    by_id = {s['spanId']: s for s in spans}
    graph_spans = [s for s in spans if s['spanKind'] == 'GRAPH_RUN']
    runs = detail['businessRuns']
    assert len(graph_spans) == len(runs) >= 1
    run_by_id = {r['runId']: r for r in runs}
    assert len(run_by_id) == len(runs)

    root_spans = []
    child_spans = []
    for gs in graph_spans:
        assert gs['graphRunId'] in run_by_id
        parent = by_id.get(gs.get('parentSpanId'))
        if parent and parent['spanKind'] == 'GRAPH_NODE':
            child_spans.append(gs)
        else:
            root_spans.append(gs)
    assert len(root_spans) == 1, f'expected exactly 1 root GRAPH_RUN, got {len(root_spans)}'
    root_span = root_spans[0]
    root_run = run_by_id[root_span['graphRunId']]
    root_def = _fetch_definition(client, detail, root_run, root_span['graphId'])
    assert root_def['layoutHint'] == 'wrap-observed'
    assert len(root_def['nodes']) == 24
    all_nodes = [s for s in spans if s['spanKind'] == 'GRAPH_NODE']
    root_nodes = [s for s in all_nodes if s['graphRunId'] == root_run['runId']]
    links, _, steps = _verify_run(root_run, root_span, root_nodes, root_def, is_root=True)
    assert len(links) == 26
    assert len(steps) == 15
    assert steps[-1] == 'benefit_reply'

    children = []
    for cs in child_spans:
        parent = by_id[cs['parentSpanId']]
        assert parent['spanKind'] == 'GRAPH_NODE' and parent['graphRunId'] in run_by_id
        crun = run_by_id[cs['graphRunId']]
        cdef = _fetch_definition(client, detail, crun, cs['graphId'])
        assert cdef['graphId'] in card_graph.SUBGRAPH_NAMES
        cnodes = [s for s in all_nodes if s['graphRunId'] == crun['runId']]
        _, _, csteps = _verify_run(crun, cs, cnodes, cdef, is_root=False)
        children.append(dict(runId=crun['runId'], graphId=cdef['graphId'],
                             parentRunId=parent['graphRunId'],
                             parentExecutionId=parent['attributes']['graph.node.execution.id'],
                             revision=crun['definitionRef']['revision'], steps=csteps))

    assert len([s for s in spans if s['spanKind'] == 'GEN_AI' and s['ioPrompt'] and s['ioResponse']]) == 2
    return dict(traceId=tid, runId=root_run['runId'], revision=root_run['definitionRef']['revision'],
                definitionNodes=len(root_def['nodes']), definitionEdges=len(links), spans=len(spans),
                observedEdges=len(root_run['edges']), steps=steps, childRuns=children)


if __name__ == '__main__':
    client = login()
    turns = json.loads((Path(sys.argv[1]) if len(sys.argv)>1 else w/'ui-turns.json').read_text(encoding='utf8'))
    results = [check_graph(client,t) for t in turns]
    assert len({r['runId'] for r in results}) == len(results) == 2
    assert len({r['revision'] for r in results}) == 1
    print(json.dumps(results,indent=2))
