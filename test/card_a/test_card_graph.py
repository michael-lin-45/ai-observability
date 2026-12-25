import copy
import unittest
import uuid

import card_graph


class GraphReceiptTest(unittest.TestCase):
    def setUp(self):
        run = str(uuid.uuid4())
        self.frame = dict(runId=run, definition=dict(
            graphId='card_rights', name='信用卡权益查询',
            nodes=[dict(id='check',label='检查'),dict(id='ok',label='通过'),dict(id='err',label='失败')],
            edges=[{'from':'check', 'cond':{'正常':'ok','异常':'err'}}]),
            executions=[dict(nodeId='check',executionId=run+'-0',index=0),
                        dict(nodeId='ok',executionId=run+'-1',index=1,predecessorNodeId='check')])

    def test_submission_binds_to_ack_and_preserves_exact_evidence_on_retry(self):
        sent = []
        def submit(path, msg):
            sent.append((path, msg))
            return dict(contentHash='c'*64) if path=='graph-topologies' else dict(accepted=True)
        for _ in range(2):
            card_graph.publish(card_graph.validate(self.frame), 'demo', submit)
        self.assertEqual(sent[:2],sent[2:])
        self.assertEqual(sent[0][1]['definition']['layoutHint'],'wrap-observed')
        self.assertNotIn('layoutHint',self.frame['definition'])
        self.assertEqual(sent[1][1]['contentHash'],'c'*64)
        self.assertEqual(sent[1][1]['systemKey'],'demo')
        self.assertEqual(sent[1][1]['executions'],self.frame['executions'])
        self.assertEqual(sent[1][1]['totalSteps'],2)

    def test_accepts_each_domain_and_rejects_mismatched_names(self):
        for graph_id, name in card_graph.GRAPH_NAMES.items():
            frame = copy.deepcopy(self.frame)
            frame['definition'].update(graphId=graph_id, name=name)
            self.assertEqual(frame, card_graph.validate(frame))
            frame['definition']['name'] = '其他定义'
            with self.assertRaises(ValueError):
                card_graph.validate(frame)

    def test_no_binding_without_topology_ack(self):
        calls=[]
        def submit(path,msg):
            calls.append(path)
            return {}
        with self.assertRaises(ValueError):
            card_graph.publish(self.frame,'demo',submit)
        self.assertEqual(calls,['graph-topologies'])

    def test_reject_unrelated_data_and_inconsistent_runs(self):
        for extra in [dict(prompt='private'),dict(predecessorNodeId='err'),dict(index=2),
                      dict(executionId='other-1'),dict(nodeId='unknown'),dict(nodeId='check')]:
            frame=copy.deepcopy(self.frame)
            frame['executions'][1].update(extra)
            with self.assertRaises(ValueError):
                card_graph.validate(frame)
        self.frame['definition']['edges']=[]
        with self.assertRaises(ValueError):
            card_graph.validate(self.frame)

    # --- Helpers for v2 envelopes ---

    def _make_root(self, graph_id='points_mall', name='积分商城', nodes=None, edges=None, steps=None):
        run = str(uuid.uuid4())
        nodes = nodes or [dict(id='start_node', label='入口节点'), dict(id='balance_query', label='查询余额')]
        edges = edges if edges is not None else [{'from': 'start_node', 'to': 'balance_query'}]
        steps = steps or ['start_node', 'balance_query']
        execs = []
        for idx, nid in enumerate(steps):
            row = dict(executionId=f'{run}-{idx}', index=idx, nodeId=nid)
            if idx:
                row['predecessorNodeId'] = steps[idx - 1]
            execs.append(row)
        return dict(runId=run, definition=dict(graphId=graph_id, name=name, nodes=nodes, edges=edges), executions=execs)

    def _make_fence_child(self, parent_run_id, parent_exec_id, run_id=None):
        run = run_id or str(uuid.uuid4())
        receipt = dict(
            runId=run,
            definition=dict(
                graphId='safety_fence_check',
                name='安全围栏判定',
                nodes=[
                    dict(id='code_exec_2', label='组装校验请求'),
                    dict(id='safety_fence_http', label='调用安全围栏'),
                    dict(id='extract_result', label='提取判定结果'),
                ],
                edges=[
                    {'from': 'code_exec_2', 'to': 'safety_fence_http'},
                    {'from': 'safety_fence_http', 'to': 'extract_result'},
                ],
            ),
            executions=[
                dict(executionId=f'{run}-0', index=0, nodeId='code_exec_2'),
                dict(executionId=f'{run}-1', index=1, nodeId='safety_fence_http', predecessorNodeId='code_exec_2'),
                dict(executionId=f'{run}-2', index=2, nodeId='extract_result', predecessorNodeId='safety_fence_http'),
            ],
        )
        return dict(parentRunId=parent_run_id, parentExecutionId=parent_exec_id, receipt=receipt)

    def _make_balance_child(self, parent_run_id, parent_exec_id, run_id=None):
        run = run_id or str(uuid.uuid4())
        receipt = dict(
            runId=run,
            definition=dict(
                graphId='get_card_point_balance',
                name='获取卡积分余额',
                nodes=[
                    dict(id='api_get_card_list', label='获取卡列表接口'),
                    dict(id='loop_card_balance', label='循环查询卡余额'),
                ],
                edges=[{'from': 'api_get_card_list', 'to': 'loop_card_balance'}],
            ),
            executions=[
                dict(executionId=f'{run}-0', index=0, nodeId='api_get_card_list'),
                dict(executionId=f'{run}-1', index=1, nodeId='loop_card_balance', predecessorNodeId='api_get_card_list'),
            ],
        )
        return dict(parentRunId=parent_run_id, parentExecutionId=parent_exec_id, receipt=receipt)

    def _make_loop_grandchild(self, parent_run_id, parent_exec_id):
        run = str(uuid.uuid4())
        receipt = dict(
            runId=run,
            definition=dict(
                graphId='get_card_point_balance_loop',
                name='单卡积分余额查询',
                nodes=[
                    dict(id='code_get_card_no', label='读取卡号'),
                    dict(id='api_get_balance', label='调用余额接口'),
                ],
                edges=[{'from': 'code_get_card_no', 'to': 'api_get_balance'}],
            ),
            executions=[
                dict(executionId=f'{run}-0', index=0, nodeId='code_get_card_no'),
                dict(executionId=f'{run}-1', index=1, nodeId='api_get_balance', predecessorNodeId='code_get_card_no'),
            ],
        )
        return dict(parentRunId=parent_run_id, parentExecutionId=parent_exec_id, receipt=receipt)

    def test_g05_duplicate_instances_grandchild_and_out_of_order_children(self):
        root = self._make_root()
        root_exec = root['executions'][1]['executionId']
        fence_1 = self._make_fence_child(root['runId'], root_exec)
        fence_2 = self._make_fence_child(root['runId'], root_exec)
        balance = self._make_balance_child(root['runId'], root_exec)
        loop_gc = self._make_loop_grandchild(balance['receipt']['runId'], balance['receipt']['executions'][1]['executionId'])

        # Deliver grandchild BEFORE its parent balance run!
        envelope = dict(version=2, root=root, children=[loop_gc, fence_1, fence_2, balance])
        validated, rejections = card_graph.validate_envelope_with_report(envelope, expected_root='points_mall')
        self.assertEqual([], rejections)
        self.assertEqual(2, validated['version'])
        self.assertEqual(4, len(validated['children']))
        # Topological order puts balance before loop_gc.
        ids = [c['receipt']['runId'] for c in validated['children']]
        self.assertLess(ids.index(balance['receipt']['runId']), ids.index(loop_gc['receipt']['runId']))
        self.assertNotEqual(fence_1['receipt']['runId'], fence_2['receipt']['runId'])

    def test_g05_parallel_fallback_child_without_fabricated_linear_edges(self):
        root = self._make_root(graph_id='local_deal', name='本地优惠')
        root_exec = root['executions'][1]['executionId']
        run = str(uuid.uuid4())
        parallel_child = dict(
            parentRunId=root['runId'],
            parentExecutionId=root_exec,
            receipt=dict(
                runId=run,
                definition=dict(
                    graphId='fallback_rec4_coupon',
                    name='本地优惠降级推荐',
                    nodes=[
                        dict(id='build_embedding_query', label='构建向量文本'),
                        dict(id='llm_expand', label='模型联想扩词'),
                        dict(id='sid_dedup', label='去重汇合'),
                    ],
                    edges=[
                        {'from': 'build_embedding_query', 'to': 'sid_dedup'},
                        {'from': 'llm_expand', 'to': 'sid_dedup'},
                    ],
                ),
                executions=[
                    dict(executionId=f'{run}-0', index=0, nodeId='build_embedding_query'),
                    dict(executionId=f'{run}-1', index=1, nodeId='llm_expand'),
                    dict(executionId=f'{run}-2', index=2, nodeId='sid_dedup'),
                ],
            ),
        )
        envelope = dict(version=2, root=root, children=[parallel_child])
        validated, rejections = card_graph.validate_envelope_with_report(envelope, expected_root='local_deal')
        self.assertEqual([], rejections)
        self.assertEqual(1, len(validated['children']))

        # A fabricated bogus predecessor on a parallel graph is still rejected.
        bad = copy.deepcopy(parallel_child)
        bad['receipt']['executions'][1]['predecessorNodeId'] = 'build_embedding_query'
        _, bad_rej = card_graph.validate_envelope_with_report(dict(version=2, root=root, children=[bad]))
        self.assertEqual(1, len(bad_rej))
        self.assertIn('unrecognized transition', bad_rej[0]['reason'])

    def test_g06_isolates_bad_subtrees_and_preserves_valid_root_and_sibling(self):
        root = self._make_root()
        root_exec = root['executions'][1]['executionId']
        good = self._make_fence_child(root['runId'], root_exec)
        missing_parent = self._make_fence_child(str(uuid.uuid4()), 'missing-0')
        bad_exec = self._make_fence_child(root['runId'], f"{root['runId']}-99")
        uncontrolled = self._make_fence_child(root['runId'], root_exec)
        uncontrolled['receipt']['definition']['graphId'] = 'rogue_graph'
        uncontrolled['receipt']['definition']['name'] = '非法子图'

        conflict_id = str(uuid.uuid4())
        conflict_a = self._make_fence_child(root['runId'], root_exec, run_id=conflict_id)
        conflict_b = self._make_fence_child(root['runId'], root_exec, run_id=conflict_id)
        conflict_b['receipt']['executions'] = conflict_b['receipt']['executions'][:2]

        self_loop_id = str(uuid.uuid4())
        self_loop = self._make_fence_child(self_loop_id, f'{self_loop_id}-0', run_id=self_loop_id)

        cyc_a_id, cyc_b_id = str(uuid.uuid4()), str(uuid.uuid4())
        cyc_a = self._make_fence_child(cyc_b_id, f'{cyc_b_id}-0', run_id=cyc_a_id)
        cyc_b = self._make_fence_child(cyc_a_id, f'{cyc_a_id}-0', run_id=cyc_b_id)

        envelope = dict(
            version=2,
            root=root,
            children=[good, missing_parent, bad_exec, uncontrolled, conflict_a, conflict_b, self_loop, cyc_a, cyc_b],
        )
        validated, rejections = card_graph.validate_envelope_with_report(envelope, expected_root='points_mall')
        self.assertEqual(root, validated['root'])
        self.assertEqual([good], validated['children'])
        reasons = {r['reason'] for r in rejections}
        self.assertIn('missing_parent', reasons)
        self.assertIn('parent_execution_mismatch', reasons)
        self.assertIn('run_id_conflict', reasons)
        self.assertIn('self_loop', reasons)
        self.assertIn('cycle_detected', reasons)
        self.assertTrue(any(r['reason'].startswith('invalid_child:') for r in rejections))

    def test_g06_enforces_depth_child_count_and_envelope_size_caps(self):
        root = self._make_root()
        root_exec = root['executions'][1]['executionId']

        # Build chain depth 5 (max_depth=4): depth 5 must be isolated.
        chain = []
        parent_id, parent_exec = root['runId'], root_exec
        for _ in range(5):
            child = self._make_fence_child(parent_id, parent_exec)
            chain.append(child)
            parent_id = child['receipt']['runId']
            parent_exec = child['receipt']['executions'][0]['executionId']
        validated, rejections = card_graph.validate_envelope_with_report(dict(version=2, root=root, children=chain))
        self.assertEqual(4, len(validated['children']))
        self.assertEqual(['max_depth_exceeded'], [r['reason'] for r in rejections])

        # Build 34 siblings (max_children=32): 2 must be isolated.
        many = [self._make_fence_child(root['runId'], root_exec) for _ in range(34)]
        validated_many, rej_many = card_graph.validate_envelope_with_report(dict(version=2, root=root, children=many))
        self.assertEqual(32, len(validated_many['children']))
        self.assertEqual(['max_children_exceeded', 'max_children_exceeded'], [r['reason'] for r in rej_many])

        # Oversized envelope raises ValueError.
        with self.assertRaises(ValueError):
            card_graph.validate_envelope_with_report(dict(version=2, root=root, children=many), max_bytes=1024)

    def test_g06_publish_isolates_child_failure_and_skips_its_descendant(self):
        root = self._make_root()
        root_exec = root['executions'][1]['executionId']
        sibling = self._make_fence_child(root['runId'], root_exec)
        bad_parent = self._make_balance_child(root['runId'], root_exec)
        grandchild = self._make_loop_grandchild(bad_parent['receipt']['runId'], bad_parent['receipt']['executions'][1]['executionId'])
        envelope = card_graph.validate_envelope(dict(version=2, root=root, children=[sibling, bad_parent, grandchild]))

        calls = []
        def submit(path, msg):
            calls.append((path, msg['graphId'], msg.get('runId')))
            if path == 'graph-runs' and msg.get('runId') == bad_parent['receipt']['runId']:
                return dict(accepted=False)
            return dict(contentHash='a' * 64) if path == 'graph-topologies' else dict(accepted=True)

        summary = card_graph.publish(envelope, 'demo', submit)
        self.assertEqual(root['runId'], summary['rootRunId'])
        self.assertEqual([sibling['receipt']['runId']], summary['publishedChildren'])
        failed = {item['runId']: item['reason'] for item in summary['failedChildren']}
        self.assertIn(bad_parent['receipt']['runId'], failed)
        self.assertEqual('parent_publish_failed', failed[grandchild['receipt']['runId']])

    def test_g07_idempotent_duplicate_child_and_redelivery(self):
        root = self._make_root()
        child = self._make_fence_child(root['runId'], root['executions'][1]['executionId'])
        envelope = dict(version=2, root=root, children=[child, copy.deepcopy(child)])
        validated, rejections = card_graph.validate_envelope_with_report(envelope)
        self.assertEqual([], rejections)
        self.assertEqual(1, len(validated['children']))

        sent = []
        def submit(path, msg):
            sent.append((path, msg))
            return dict(contentHash='b' * 64) if path == 'graph-topologies' else dict(accepted=True)
        card_graph.publish(validated, 'demo', submit)
        card_graph.publish(validated, 'demo', submit)
        self.assertEqual(sent[:4], sent[4:])

    def test_g10_v1_backward_compatibility_and_strict_envelope_checks(self):
        self.assertEqual(self.frame, card_graph.validate_envelope(self.frame, expected_root='card_rights'))
        with self.assertRaises(ValueError):
            card_graph.validate_envelope(self.frame, expected_root='local_deal')
        for bad_version in (1, 3, True, '2'):
            with self.assertRaises(ValueError):
                card_graph.validate_envelope(dict(version=bad_version, root=self.frame, children=[]))
        with self.assertRaises(ValueError):
            card_graph.validate_envelope(dict(version=2, root=self.frame, children=[], extra='x'))
