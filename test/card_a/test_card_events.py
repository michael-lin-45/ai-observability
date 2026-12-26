"""Isolated event contract checks. No service, model or durable DB required."""
import json
import sqlite3
import time
import unittest
import card_events as ev


class Events(unittest.TestCase):
    def setUp(self):
        self.db = sqlite3.connect(':memory:')
        self.addCleanup(self.db.close)
        self.db.execute('create table pending (trace text,kind text,payload text)')
        ev.initialize(self.db)
        self.view = dict(sessionId='s', eventType='mbank_page_view', page='chat', eventId='v1',
                         producer='forged', userId='forged', systemKey='forged')
        self.prompt = dict(sessionId='s', suggestionId='p1', exposureId='exp')
        self.ask = dict(self.prompt, turnId='client')
        self.paint = dict(sessionId='s', turnId='client', eventType='mbank_turn_client_timing',
                          durationMs=31, result='completed')
        self.facts = dict(card_inference='ENTERED', card_result='ANSWER')

    def send(self, data, endpoint='track'):
        with self.db:
            return ev.browser(self.db, 'a', '/api/bank/' + endpoint, data)

    def admit(self):
        with self.db:
            return ev.admit(self.db, 'a', 's', self.ask, 'trace', time.time_ns())

    def settle(self, result='completed', reason=None):
        with self.db:
            ev.settle(self.db, 'a', 's', 'trace', time.time_ns(), result, reason, self.facts, False)

    def pending(self):
        return [json.loads(row[0]) for row in self.db.execute('select payload from pending order by rowid')]

    def test_authority_retry_and_display(self):
        self.assertEqual(self.send(dict(self.view,eventType='mbank_question_submit')),403)
        self.assertEqual(self.send(self.prompt,'suggestion-impressions'),400)
        for _ in range(2):
            self.assertEqual(self.send(self.view),204)
            self.assertEqual(self.send(self.prompt,'suggestion-impressions'),204)
        self.assertEqual(self.admit(),200)
        self.assertEqual(self.admit(),409)
        self.assertEqual(self.send(self.paint),409)
        self.settle()
        self.settle()
        self.assertEqual(self.send(dict(self.paint,sessionId='other')),409)
        self.assertEqual(self.send(self.paint),204)
        self.assertEqual(self.send(self.paint),204)
        self.assertEqual(self.send(dict(self.paint,result='cancelled')),409)
        rows = self.pending()
        self.assertEqual(len(rows),6)
        self.assertTrue(all(r['system_key']=='a' and r['user_id']=='card_demo' for r in rows))
        self.assertEqual(rows[2]['exposure_id'],'exp')
        self.assertEqual(rows[3]['technical_outcome'],'SUCCESS')
        self.assertEqual(rows[5]['result'],'completed')
        self.assertNotIn('technical_outcome',rows[5])

    def test_cancel_before_return(self):
        self.send(self.view)
        self.admit()
        self.assertEqual(self.send(dict(self.paint,result='cancelled')),204)
        self.settle()
        self.assertEqual(self.pending()[-1]['technical_outcome'],'CANCELLED')
        self.assertEqual(self.pending()[-2]['event_type'],'mbank_session_interrupted')
        self.assertFalse(any(r.get('result')=='completed' for r in self.pending()))

    def test_unverified_inference_not_counted(self):
        self.send(self.view)
        self.admit()
        self.facts={}
        self.settle('error','UPSTREAM_ERROR')
        self.assertFalse(any('technical_outcome' in r for r in self.pending()))

    def test_failure_cannot_be_upgraded_by_client(self):
        self.send(self.view)
        self.admit()
        self.facts['card_inference']='CONTEXT_LIMIT_FAILURE'
        self.settle('fallback','UNABLE_TO_ANSWER')
        self.send(self.paint)
        self.assertEqual(self.pending()[-3]['inference_status'],'CONTEXT_LIMIT_FAILURE')
        self.assertEqual(self.pending()[-1]['result'],'fallback')

    def test_classification(self):
        check=lambda facts:ev.classify(True,False,'CARD_RIGHTS_QUERY',facts,'response',0)
        self.assertEqual(check(self.facts),('completed',None))
        self.assertEqual(check({'card_result':'UNBOUND'}),('completed',None))
        self.assertEqual(check({'card_result':'DEPENDENCY_UNAVAILABLE'}),('fallback','DEPENDENCY_UNAVAILABLE'))
        self.assertEqual(ev.classify(True,False,'CHAT',{},'hello',0),('chitchat',None))
        self.assertTrue(ev.handoff('请转人工客服，转客服'))
        self.assertFalse(ev.handoff('不要转人工客服'))
        self.assertFalse(ev.handoff('人工智能查权益'))
