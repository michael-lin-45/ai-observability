"""Validate the private workflow receipt (v1 or v2 envelope) and bind runs to exact published revisions."""
import json
import re
import uuid


GRAPH_NAMES = {
    'card_rights': '信用卡权益查询',
    'local_deal': '本地优惠',
    'marketing': '营销活动',
    'points_mall': '积分商城',
}

SUBGRAPH_NAMES = {
    'get_card_list': '获取信用卡列表',
    'safety_fence_check': '安全围栏判定',
    'get_card_point_balance': '获取卡积分余额',
    'get_card_point_balance_loop': '单卡积分余额查询',
    'get_user_cif_id': '获取用户CIFID',
    'traditional_points_rec': '传统积分商品推荐',
    'get_user_profile': '获取用户画像',
    'get_default_coupon_list': '默认优惠券兜底',
    'check_user_coupon_eligibility': '校验用户用券资格',
    'fallback_rec4_coupon': '本地优惠降级推荐',
}

PARALLEL_SUBGRAPHS = {'fallback_rec4_coupon'}

MAX_CHILDREN = 32
MAX_DEPTH = 4
MAX_ENVELOPE_BYTES = 256 * 1024

_ROOT_NODE_ID = re.compile(r'[a-z_]{1,64}')
_SUB_NODE_ID = re.compile(r'[a-z0-9_]{1,64}')
_ROOT_LABEL = re.compile(r'[一-鿿]{1,32}')
_SUB_LABEL = re.compile(r'[一-鿿A-Za-z0-9_\- ]{1,48}')
_CONTENT_HASH = re.compile(r'[0-9a-f]{64}')


def _canonical(obj):
    return json.dumps(obj, sort_keys=True, ensure_ascii=False, separators=(',', ':'))


def _is_uuid(value):
    if not isinstance(value, str):
        return False
    try:
        return str(uuid.UUID(value)) == value
    except (ValueError, AttributeError):
        return False


def _validate_receipt(frame, allowed_names=GRAPH_NAMES, is_subgraph=False):
    # Only the internal SSE stream can supply this frame. Never retain arbitrary message fields.
    if not isinstance(frame, dict) or set(frame) != {'runId', 'definition', 'executions'}:
        raise ValueError('bad receipt')
    run = frame['runId']
    if not _is_uuid(run):
        raise ValueError('bad run')
    definition = frame['definition']
    if not isinstance(definition, dict) or set(definition) != {'graphId', 'name', 'nodes', 'edges'}:
        raise ValueError('bad definition')
    graph_id = definition['graphId']
    if not isinstance(graph_id, str) or allowed_names.get(graph_id) != definition['name']:
        raise ValueError('unexpected graph')
    nodes, edges = definition['nodes'], definition['edges']
    if not isinstance(nodes, list) or not 0 < len(nodes) <= 100 or not isinstance(edges, list) or len(edges) > 200:
        raise ValueError('bad topology')
    node_pat = _SUB_NODE_ID if is_subgraph else _ROOT_NODE_ID
    label_pat = _SUB_LABEL if is_subgraph else _ROOT_LABEL
    ids = set()
    for node in nodes:
        if not isinstance(node, dict) or set(node) != {'id', 'label'}:
            raise ValueError('bad node')
        if not isinstance(node['id'], str) or not node_pat.fullmatch(node['id']) or node['id'] in ids:
            raise ValueError('bad node')
        if not isinstance(node['label'], str) or not label_pat.fullmatch(node['label']):
            raise ValueError('bad label')
        ids.add(node['id'])
    links = set()
    for edge in edges:
        if not isinstance(edge, dict):
            raise ValueError('bad edge')
        if set(edge) == {'from', 'to'}:
            targets = [edge['to']]
        elif set(edge) == {'from', 'cond'} and isinstance(edge['cond'], dict) and edge['cond']:
            if not all(isinstance(key, str) and label_pat.fullmatch(key) for key in edge['cond']):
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
    parallel_allowed = is_subgraph and graph_id in PARALLEL_SUBGRAPHS
    previous = None
    entered = set()
    for i, row in enumerate(rows):
        if not isinstance(row, dict):
            raise ValueError('bad execution')
        if parallel_allowed:
            keys = set(row)
            if not ({'executionId', 'index', 'nodeId'} <= keys <= {'executionId', 'index', 'nodeId', 'predecessorNodeId'}):
                raise ValueError('bad execution')
        else:
            expected = {'executionId', 'index', 'nodeId'} | ({'predecessorNodeId'} if i else set())
            if set(row) != expected:
                raise ValueError('bad execution')
        if row['executionId'] != f'{run}-{i}' or type(row['index']) is not int or row['index'] != i:
            raise ValueError('bad execution')
        node = row['nodeId']
        if node not in ids or node in entered:
            raise ValueError('bad predecessor')
        if parallel_allowed:
            pred = row.get('predecessorNodeId')
            if pred is not None and (pred not in entered or (pred, node) not in links):
                raise ValueError('unrecognized transition')
        else:
            if row.get('predecessorNodeId') != previous:
                raise ValueError('bad predecessor')
            if previous is not None and (previous, node) not in links:
                raise ValueError('unrecognized transition')
        entered.add(node)
        previous = node
    return frame


def validate(frame):
    """Validate a legacy v1 root workflow receipt strictly (preserved for backward compatibility)."""
    return _validate_receipt(frame, allowed_names=GRAPH_NAMES, is_subgraph=False)


def _find_cycle_ids(pending_by_id):
    cyclic = set()
    for cid in pending_by_id:
        visited = set()
        curr = cid
        while curr in pending_by_id:
            if curr in visited:
                cyclic.add(cid)
                break
            visited.add(curr)
            curr = pending_by_id[curr]['parentRunId']
    return cyclic


def validate_envelope_with_report(frame,
                                  expected_root=None,
                                  max_children=MAX_CHILDREN,
                                  max_depth=MAX_DEPTH,
                                  max_bytes=MAX_ENVELOPE_BYTES):
    """Validate a v1 root receipt or v2 multi-run envelope with subtree isolation.

    Returns ``(validated_envelope, rejections)`` where ``rejections`` is a list of
    ``{'index': int, 'runId': str|None, 'reason': str}``. Invalid root frames raise ``ValueError``;
    invalid child subtrees are isolated with explicit rejection reasons while valid siblings and
    the root remain accepted.
    """
    if not isinstance(frame, dict):
        raise ValueError('bad envelope')
    encoded_size = len(_canonical(frame).encode('utf-8'))
    if encoded_size > max_bytes:
        raise ValueError('envelope exceeds size limit')

    if 'version' not in frame:
        root = validate(frame)
        if expected_root is not None and root['definition']['graphId'] != expected_root:
            raise ValueError('unexpected root graph')
        return root, []

    if set(frame) != {'version', 'root', 'children'}:
        raise ValueError('bad envelope')
    if type(frame['version']) is not int or frame['version'] != 2:
        raise ValueError('unsupported envelope version')
    root = validate(frame['root'])
    if expected_root is not None and root['definition']['graphId'] != expected_root:
        raise ValueError('unexpected root graph')
    raw_children = frame['children']
    if not isinstance(raw_children, list):
        raise ValueError('bad children')

    root_run_id = root['runId']
    rejections = []
    seen_canonical = {}
    conflicted_ids = set()
    candidates = {}

    for idx, entry in enumerate(raw_children):
        if not isinstance(entry, dict) or set(entry) != {'parentRunId', 'parentExecutionId', 'receipt'}:
            rejections.append({'index': idx, 'runId': None, 'reason': 'bad_child_entry'})
            continue
        parent_run_id = entry['parentRunId']
        parent_exec_id = entry['parentExecutionId']
        if not _is_uuid(parent_run_id) or not isinstance(parent_exec_id, str) or not parent_exec_id:
            rid = entry['receipt'].get('runId') if isinstance(entry['receipt'], dict) else None
            rejections.append({'index': idx, 'runId': rid, 'reason': 'bad_parent_ref'})
            continue
        try:
            receipt = _validate_receipt(entry['receipt'], allowed_names=SUBGRAPH_NAMES, is_subgraph=True)
        except (ValueError, TypeError, KeyError, AttributeError) as exc:
            rid = entry['receipt'].get('runId') if isinstance(entry['receipt'], dict) else None
            rejections.append({'index': idx, 'runId': rid, 'reason': f'invalid_child:{exc}'})
            continue
        cid = receipt['runId']
        if cid == root_run_id:
            rejections.append({'index': idx, 'runId': cid, 'reason': 'root_run_id_reused'})
            continue
        if parent_run_id == cid:
            rejections.append({'index': idx, 'runId': cid, 'reason': 'self_loop'})
            continue
        digest = _canonical(entry)
        if cid in conflicted_ids:
            rejections.append({'index': idx, 'runId': cid, 'reason': 'run_id_conflict'})
            continue
        if cid in seen_canonical:
            if seen_canonical[cid] == digest:
                # Identical redelivery is idempotent; do not duplicate or reject.
                continue
            conflicted_ids.add(cid)
            candidates.pop(cid, None)
            rejections.append({'index': idx, 'runId': cid, 'reason': 'run_id_conflict'})
            continue
        seen_canonical[cid] = digest
        candidates[cid] = {
            'index': idx,
            'parentRunId': parent_run_id,
            'parentExecutionId': parent_exec_id,
            'receipt': receipt,
            'entry': entry,
        }

    # Resolve parent links in multiple passes to support out-of-order delivery (G05).
    accepted = {
        root_run_id: {
            'depth': 0,
            'exec_ids': {row['executionId'] for row in root['executions']},
        }
    }
    rejected_run_ids = {r['runId'] for r in rejections if r.get('runId')} | conflicted_ids
    valid_children = []
    remaining = dict(candidates)

    while remaining:
        progressed = False
        for cid in list(remaining):
            item = remaining[cid]
            parent_id = item['parentRunId']
            if parent_id not in accepted:
                continue
            remaining.pop(cid)
            progressed = True
            parent_info = accepted[parent_id]
            if item['parentExecutionId'] not in parent_info['exec_ids']:
                rejected_run_ids.add(cid)
                rejections.append({'index': item['index'], 'runId': cid, 'reason': 'parent_execution_mismatch'})
                continue
            depth = parent_info['depth'] + 1
            if depth > max_depth:
                rejected_run_ids.add(cid)
                rejections.append({'index': item['index'], 'runId': cid, 'reason': 'max_depth_exceeded'})
                continue
            if len(valid_children) >= max_children:
                rejected_run_ids.add(cid)
                rejections.append({'index': item['index'], 'runId': cid, 'reason': 'max_children_exceeded'})
                continue
            accepted[cid] = {
                'depth': depth,
                'exec_ids': {row['executionId'] for row in item['receipt']['executions']},
            }
            valid_children.append(item['entry'])
        if not progressed:
            break

    if remaining:
        cyclic_ids = _find_cycle_ids(remaining)
        for cid, item in remaining.items():
            if cid in cyclic_ids:
                reason = 'cycle_detected'
            elif item['parentRunId'] in rejected_run_ids:
                reason = 'parent_rejected'
            else:
                reason = 'missing_parent'
            rejections.append({'index': item['index'], 'runId': cid, 'reason': reason})

    return {'version': 2, 'root': root, 'children': valid_children}, rejections


def validate_envelope(frame,
                      expected_root=None,
                      max_children=MAX_CHILDREN,
                      max_depth=MAX_DEPTH,
                      max_bytes=MAX_ENVELOPE_BYTES):
    """Validate a v1 root receipt or v2 envelope and return the accepted payload."""
    validated, _ = validate_envelope_with_report(
        frame,
        expected_root=expected_root,
        max_children=max_children,
        max_depth=max_depth,
        max_bytes=max_bytes,
    )
    return validated


def _publish_single(receipt, system, submit):
    # Version the presentation preference with the static definition, never the current run.
    graph = dict(receipt['definition'], layoutHint='wrap-observed')
    scope = dict(systemKey=system, graphId=graph['graphId'])
    result = submit('graph-topologies', dict(**scope, source='workflow_snapshot', definition=graph))
    content_hash = result.get('contentHash') if isinstance(result, dict) else None
    if not isinstance(content_hash, str) or not _CONTENT_HASH.fullmatch(content_hash):
        raise ValueError('invalid topology acknowledgment')
    rows = receipt['executions']
    result = submit('graph-runs', dict(**scope, contentHash=content_hash, runId=receipt['runId'],
                                       executions=rows, totalSteps=len(rows)))
    if not isinstance(result, dict) or result.get('accepted') is not True:
        raise ValueError('run not accepted')
    return content_hash


def publish(frame, system, submit):
    if isinstance(frame, dict) and frame.get('version') == 2:
        _publish_single(frame['root'], system, submit)
        published_children = []
        failed_children = []
        failed_ids = set()
        for entry in frame.get('children', []):
            cid = entry['receipt']['runId']
            if entry['parentRunId'] in failed_ids:
                failed_ids.add(cid)
                failed_children.append({'runId': cid, 'reason': 'parent_publish_failed'})
                continue
            try:
                _publish_single(entry['receipt'], system, submit)
                published_children.append(cid)
            except Exception as exc:
                failed_ids.add(cid)
                failed_children.append({'runId': cid, 'reason': str(exc) or type(exc).__name__})
        return {
            'rootRunId': frame['root']['runId'],
            'publishedChildren': published_children,
            'failedChildren': failed_children,
        }
    return _publish_single(frame, system, submit)
