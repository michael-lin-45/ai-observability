"""Reconcile execution receipts against the two normal benefits queries, without writing telemetry."""
import json
import sys
from pathlib import Path
from stack import base, login, system, w


def check_graph(client, turn):
    tid = turn['trace']
    with client.open(f'{base}/api/v1/traces/{tid}?systemKey={system}', timeout=30) as response:
        detail = json.load(response)['data']
    assert detail['systemKey'] == system and detail['sessionId'] == turn['session']
    assert detail['missingParentCount'] == 0
    definition = json.loads(detail['graphDefinition'])
    assert definition['layoutHint'] == 'wrap-observed'
    assert len(definition['nodes']) == 24
    links = {(edge['from'], target) for edge in definition['edges']
             for target in ([edge['to']] if 'to' in edge else edge['cond'].values())}
    assert len(links) == 26
    run, = detail['businessRuns']
    assert run['systemKey'] == system
    spans = detail['collectedSpans']
    graph, = [s for s in spans if s['spanKind'] == 'GRAPH_RUN']
    assert graph['graphId'] == definition['graphId'] and graph['graphRunId'] == run['runId']
    nodes = [s for s in spans if s['spanKind'] == 'GRAPH_NODE']
    assert all(s['graphRunId'] == run['runId'] for s in nodes)
    actual = {s['attributes']['graph.node.execution.id']: s['nodeId'] for s in nodes}
    executions = run['executions']
    assert len(nodes) == len(actual) == len(executions) == 15
    assert len(run['edges']) == len(executions)-1
    assert len([s for s in spans if s['spanKind'] == 'GEN_AI' and s['ioPrompt'] and s['ioResponse']]) == 2
    previous = None
    for i, row in enumerate(executions):
        assert row['stepIndex'] == i and actual[row['executionId']] == row['nodeId']
        assert row.get('predecessorNodeId') == previous
        if i:
            assert (previous, row['nodeId']) in links
            assert any(e['state'] == 'OBSERVED' and e['from'] == previous and e['to'] == row['nodeId']
                       and e['evidenceIds'] == [row['executionId']] for e in run['edges'])
        previous = row['nodeId']
    assert previous == 'benefit_reply'
    assert all(n['state'] == ('OBSERVED' if n['nodeId'] in actual.values() else 'UNKNOWN') for n in run['nodes'])
    return dict(traceId=tid, runId=run['runId'], revision=run['definitionRef']['revision'],
                definitionNodes=len(definition['nodes']), definitionEdges=len(links), spans=len(spans),
                observedEdges=len(run['edges']), steps=[e['nodeId'] for e in executions])


if __name__ == '__main__':
    client = login()
    turns = json.loads((Path(sys.argv[1]) if len(sys.argv)>1 else w/'ui-turns.json').read_text(encoding='utf8'))
    results = [check_graph(client,t) for t in turns]
    assert len({r['runId'] for r in results}) == len(results) == 2
    assert len({r['revision'] for r in results}) == 1
    print(json.dumps(results,indent=2))
