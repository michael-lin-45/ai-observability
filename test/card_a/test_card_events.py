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

    def test_answer_presented_after_settlement_and_deduped(self):
        self.send(self.view)
        self.admit()
        with self.db:
            self.assertTrue(ev.register_answer(self.db, 's', 'trace', intent='CARD_RIGHTS_QUERY'))
        # Before settlement, feedback is rejected.
        with self.db:
            self.assertEqual(ev.can_accept_feedback(self.db, 's', 'trace'), 409)
        self.settle('completed', None)
        # Not yet visibly presented -> feedback rejected with 404.
        with self.db:
            self.assertEqual(ev.can_accept_feedback(self.db, 's', 'trace'), 404)
        # Browser ack emits exactly ONE mbank_answer_presented.
        ack = dict(sessionId='s', eventType='mbank_answer_presented', answerId='trace',
                   answerStatus='ERROR', userId='forged', systemKey='forged')
        self.assertEqual(self.send(ack), 204)
        self.assertEqual(self.send(ack), 204)
        presented = [r for r in self.pending() if r['event_type'] == 'mbank_answer_presented']
        self.assertEqual(len(presented), 1)
        self.assertEqual(presented[0]['answer_id'], 'trace')
        self.assertEqual(presented[0]['turn_id'], 'trace')
        self.assertEqual(presented[0]['answer_status'], 'COMPLETED')
        self.assertEqual(presented[0]['user_id'], 'card_demo')
        self.assertEqual(presented[0]['system_key'], 'a')
        self.assertEqual(presented[0]['intent'], 'CARD_RIGHTS_QUERY')
        # Wrong session rejected; right session accepted.
        with self.db:
            self.assertEqual(ev.can_accept_feedback(self.db, 'other', 'trace'), 403)
            self.assertEqual(ev.can_accept_feedback(self.db, 's', 'unknown'), 404)
            self.assertEqual(ev.can_accept_feedback(self.db, 's', 'trace'), 200)

    def test_f04_render_before_settlement_ordering_and_no_elevation(self):
        # Case A: completed turn, browser ack arrives BEFORE settle() -> 202, emitted on settle()
        self.send(self.view)
        self.admit()
        with self.db:
            ev.register_answer(self.db, 's', 'trace', intent='LOCAL_DEAL')
        ack = dict(sessionId='s', eventType='mbank_answer_presented', answerId='trace')
        self.assertEqual(self.send(ack), 202)
        self.assertFalse(any(r['event_type'] == 'mbank_answer_presented' for r in self.pending()))
        # Cross-session ack rejected
        self.assertEqual(self.send(dict(ack, sessionId='evil')), 403)
        self.assertEqual(self.send(dict(ack, answerId='missing')), 404)
        self.settle('completed', None)
        presented = [r for r in self.pending() if r['event_type'] == 'mbank_answer_presented']
        self.assertEqual(len(presented), 1)
        self.assertEqual(presented[0]['answer_status'], 'COMPLETED')
        # Duplicate ack after emission is idempotent
        self.assertEqual(self.send(ack), 204)
        self.assertEqual(len([r for r in self.pending() if r['event_type'] == 'mbank_answer_presented']), 1)

        # Case B: failed turn, browser ack arrives BEFORE settle() -> NEVER elevated!
        with self.db:
            ev.admit(self.db, 'a', 's', dict(turnId='client2'), 'trace2', time.time_ns())
        with self.db:
            ev.register_answer(self.db, 's', 'trace2', intent='LOCAL_DEAL')
        self.assertEqual(self.send(dict(sessionId='s', eventType='mbank_answer_presented', answerId='trace2')), 202)
        with self.db:
            ev.settle(self.db, 'a', 's', 'trace2', time.time_ns(), 'fallback', 'UNABLE_TO_ANSWER', self.facts, False)
        self.assertFalse(any(r.get('answer_id') == 'trace2' and r['event_type'] == 'mbank_answer_presented'
                             for r in self.pending()))
        self.assertEqual(self.send(dict(sessionId='s', eventType='mbank_answer_presented', answerId='trace2')), 409)
        with self.db:
            self.assertEqual(ev.can_accept_feedback(self.db, 's', 'trace2'), 409)

        # Case C: cancelled/disconnected turn -> NEVER elevated!
        with self.db:
            ev.admit(self.db, 'a', 's', dict(turnId='client3'), 'trace3', time.time_ns())
        with self.db:
            ev.register_answer(self.db, 's', 'trace3', intent='LOCAL_DEAL')
        with self.db:
            ev.settle(self.db, 'a', 's', 'trace3', time.time_ns(), 'completed', None, self.facts, True)
        self.assertEqual(self.send(dict(sessionId='s', eventType='mbank_answer_presented', answerId='trace3')), 409)
        self.assertFalse(any(r.get('answer_id') == 'trace3' and r['event_type'] == 'mbank_answer_presented'
                             for r in self.pending()))

        # Case D: server-failed turn without inference receipt -> still NOT evaluable!
        with self.db:
            ev.admit(self.db, 'a', 's', dict(turnId='client4'), 'trace4', time.time_ns())
        with self.db:
            ev.register_answer(self.db, 's', 'trace4', intent='LOCAL_DEAL')
        with self.db:
            ev.settle(self.db, 'a', 's', 'trace4', time.time_ns(), 'error', 'UPSTREAM_ERROR', {}, False)
        self.assertEqual(self.send(dict(sessionId='s', eventType='mbank_answer_presented', answerId='trace4')), 409)
        self.assertFalse(any(r.get('answer_id') == 'trace4' and r['event_type'] == 'mbank_answer_presented'
                             for r in self.pending()))

    def test_f01_non_card_rights_domains_without_inference_receipt_emit_answer_presented(self):
        # local_deal, marketing, and points_mall do not emit card_inference receipts.
        # Server-settled COMPLETED turns must still be evaluable and accept feedback,
        # while NEVER fabricating a turn_outcome with inference_status.
        for idx, intent in enumerate(('LOCAL_DEAL', 'MARKETING_RECOMMEND', 'POINTS_MALL_BROWSE'), start=1):
            trace = f'domaintrace{idx}'
            client = f'domainclient{idx}'
            with self.db:
                ev.admit(self.db, 'a', 's', dict(turnId=client), trace, time.time_ns())
            with self.db:
                ev.register_answer(self.db, 's', trace, intent=intent)
            # Test render-before-settlement ordering for empty receipt too.
            self.assertEqual(self.send(dict(sessionId='s', eventType='mbank_answer_presented', answerId=trace)), 202)
            with self.db:
                ev.settle(self.db, 'a', 's', trace, time.time_ns(), 'completed', None, {}, False, intent=intent)
            presented = [r for r in self.pending() if r['event_type'] == 'mbank_answer_presented' and r.get('answer_id') == trace]
            self.assertEqual(len(presented), 1, intent)
            self.assertEqual(presented[0]['answer_status'], 'COMPLETED')
            self.assertEqual(presented[0]['intent'], intent)
            with self.db:
                self.assertEqual(ev.can_accept_feedback(self.db, 's', trace), 200, intent)
            # No fabricated turn_outcome / inference_status for this trace.
            self.assertFalse(any(r['event_type'] == 'mbank_turn_outcome' and r.get('turn_id') == trace
                                 for r in self.pending()), intent)

    def test_f04_ack_before_register_answer_uses_card_requests(self):
        self.send(self.view)
        self.admit()
        # Ack arrives even before register_answer ran
        self.assertEqual(self.send(dict(sessionId='s', eventType='mbank_answer_presented', answerId='trace')), 202)
        self.settle('completed', None)
        presented = [r for r in self.pending() if r['event_type'] == 'mbank_answer_presented']
        self.assertEqual(len(presented), 1)

    def test_c01_to_c05_result_card_validation_and_dedupe(self):
        cards_t1 = [
            dict(cardId='card-aaa', exposureId='exp-1', cardType='LOCAL_DEAL', position=0),
            dict(cardId='card-bal', exposureId='exp-bal', cardType='POINTS_MALL_BALANCE', position=1),
            dict(cardId='card-spc', exposureId='exp-spc', cardType='spec', position=2),
            dict(cardId='card-neg', exposureId='exp-neg', cardType='CARD_RIGHTS', position=-1),
        ]
        with self.db:
            inserted = ev.register_result_cards(self.db, 's', 'trace1', 'srch-1', cards_t1)
        # Only qualified LOCAL_DEAL with position>=0 is registered; balance/spec/negative rejected.
        self.assertEqual(inserted, 1)

        base_imp = dict(sessionId='s', eventType='mbank_result_card_impression',
                        turnId='trace1', searchId='srch-1', cardId='card-aaa',
                        exposureId='exp-1', cardType='LOCAL_DEAL', position=0)
        base_clk = dict(sessionId='s', eventType='mbank_result_card_click',
                        turnId='trace1', searchId='srch-1', cardId='card-aaa',
                        exposureId='exp-1', cardType='LOCAL_DEAL', actionType='open')

        # Whitelist stays closed for unauthorized event types.
        self.assertEqual(self.send(dict(sessionId='s', eventType='mbank_business_flow_started')), 403)
        self.assertEqual(self.send(dict(sessionId='s', eventType='mbank_business_flow_completed')), 403)
        self.assertEqual(self.send(dict(sessionId='s', eventType='mbank_turn_outcome')), 403)

        # Tampered fields rejected.
        self.assertEqual(self.send(dict(base_imp, sessionId='other')), 403)
        self.assertEqual(self.send(dict(base_imp, searchId='forged')), 403)
        self.assertEqual(self.send(dict(base_imp, cardId='forged')), 403)
        self.assertEqual(self.send(dict(base_imp, exposureId='forged')), 403)
        self.assertEqual(self.send(dict(base_imp, turnId='other')), 403)
        self.assertEqual(self.send(dict(base_imp, cardType='POINTS_PRODUCT')), 403)
        self.assertEqual(self.send(dict(base_imp, cardType='POINTS_MALL_BALANCE')), 403)
        self.assertEqual(self.send(dict(base_imp, position=1)), 403)
        self.assertEqual(self.send(dict(base_imp, position=-1)), 400)
        self.assertEqual(self.send(dict(base_imp, position='0')), 400)

        # Orphan click BEFORE impression rejected (409).
        self.assertEqual(self.send(base_clk), 409)
        self.assertEqual(len(self.pending()), 0)

        # Non-open actionType rejected (400) — never fabricate buy/redeem/enroll.
        self.assertEqual(self.send(base_imp), 204)
        self.assertEqual(self.send(base_imp), 204)  # deduped
        self.assertEqual(self.send(dict(base_clk, actionType='primary_action')), 400)
        self.assertEqual(self.send(base_clk), 204)
        self.assertEqual(self.send(base_clk), 204)  # deduped

        # Cross-turn same cardId gets NEW turn/search/exposure and counts independently.
        with self.db:
            ev.register_result_cards(self.db, 's', 'trace2', 'srch-2', [
                dict(cardId='card-aaa', exposureId='exp-2', cardType='LOCAL_DEAL', position=0),
            ])
        imp2 = dict(base_imp, turnId='trace2', searchId='srch-2', exposureId='exp-2')
        clk2 = dict(base_clk, turnId='trace2', searchId='srch-2', exposureId='exp-2')
        self.assertEqual(self.send(imp2), 204)
        self.assertEqual(self.send(clk2), 204)

        rows = self.pending()
        imps = [r for r in rows if r['event_type'] == 'mbank_result_card_impression']
        clks = [r for r in rows if r['event_type'] == 'mbank_result_card_click']
        self.assertEqual(len(imps), 2)
        self.assertEqual(len(clks), 2)
        self.assertEqual(imps[0]['position'], 0)
        self.assertEqual(imps[0]['card_type'], 'LOCAL_DEAL')
        self.assertEqual(clks[0]['action_type'], 'open')
        self.assertNotEqual(imps[0]['exposure_id'], imps[1]['exposure_id'])
        self.assertEqual(imps[0]['card_id'], imps[1]['card_id'])
