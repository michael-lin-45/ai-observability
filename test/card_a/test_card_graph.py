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
