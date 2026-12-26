"""Validate the private workflow receipt and bind a run to its exact published revision."""
import re
import uuid


GRAPH_NAMES = {
    'card_rights': '信用卡权益查询',
    'local_deal': '本地优惠',
    'marketing': '营销活动',
    'points_mall': '积分商城',
}


def validate(frame):
    # Only the internal SSE stream can supply this frame. Never retain arbitrary message fields.
    if not isinstance(frame, dict) or set(frame) != {'runId', 'definition', 'executions'}:
        raise ValueError('bad receipt')
    run = frame['runId']
    if not isinstance(run, str) or str(uuid.UUID(run)) != run:
        raise ValueError('bad run')
    definition = frame['definition']
    if not isinstance(definition, dict) or set(definition) != {'graphId', 'name', 'nodes', 'edges'}:
        raise ValueError('bad definition')
    if not isinstance(definition['graphId'], str) or GRAPH_NAMES.get(definition['graphId']) != definition['name']:
        raise ValueError('unexpected graph')
    nodes, edges = definition['nodes'], definition['edges']
    if not isinstance(nodes, list) or not 0 < len(nodes) <= 100 or not isinstance(edges, list) or len(edges) > 200:
        raise ValueError('bad topology')
    ids = set()
    for node in nodes:
        if set(node) != {'id', 'label'} or not re.fullmatch('[a-z_]{1,64}', node['id']) or node['id'] in ids:
            raise ValueError('bad node')
        if not re.fullmatch('[一-鿿]{1,32}', node['label']):
            raise ValueError('bad label')
        ids.add(node['id'])
    links = set()
    for edge in edges:
        if set(edge) == {'from', 'to'}:
            targets = [edge['to']]
        elif set(edge) == {'from', 'cond'} and isinstance(edge['cond'], dict) and edge['cond']:
            if not all(re.fullmatch('[一-鿿]{1,32}', key) for key in edge['cond']):
                raise ValueError('bad branch')
            targets = edge['cond'].values()
        else:
            raise ValueError('bad edge')
        for target in targets:
            if edge['from'] not in ids or target not in ids:
                raise ValueError('unknown endpoint')
            links.add((edge['from'], target))
    rows = frame['executions']
    if not isinstance(rows, list) or not 0 < len(rows) <= len(ids):
        raise ValueError('bad executions')
    previous = None
    entered = set()
    for i, row in enumerate(rows):
        expected = {'executionId', 'index', 'nodeId'} | ({'predecessorNodeId'} if i else set())
        if set(row) != expected or row['executionId'] != f'{run}-{i}' or type(row['index']) is not int or row['index'] != i:
            raise ValueError('bad execution')
        node = row['nodeId']
        if node not in ids or node in entered or row.get('predecessorNodeId') != previous:
            raise ValueError('bad predecessor')
        if previous is not None and (previous, node) not in links:
            raise ValueError('unrecognized transition')
        entered.add(node)
        previous = node
    return frame


def publish(frame, system, submit):
    # Version the presentation preference with the static definition, never the current run.
    graph = dict(frame['definition'], layoutHint='wrap-observed')
    scope = dict(systemKey=system, graphId=graph['graphId'])
    result = submit('graph-topologies', dict(**scope, source='workflow_snapshot', definition=graph))
    content_hash = result.get('contentHash')
    if not isinstance(content_hash, str) or not re.fullmatch('[0-9a-f]{64}', content_hash):
        raise ValueError('invalid topology acknowledgment')
    rows = frame['executions']
    result = submit('graph-runs', dict(**scope, contentHash=content_hash, runId=frame['runId'],
                                       executions=rows, totalSteps=len(rows)))
    if result.get('accepted') is not True:
        raise ValueError('run not accepted')
