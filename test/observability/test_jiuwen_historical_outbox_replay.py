import copy
import hashlib
import json
from pathlib import Path
import sys
import unittest
from unittest.mock import patch
import tempfile

sys.path.insert(0, str(Path(__file__).resolve().parent))
import jiuwen_historical_outbox_replay as replay


class HistoricalReplayOracleTest(unittest.TestCase):
    def fixture(self):
        payload = dict(producer='owned', session_id='sid', event_id='event', turn_id='turn', sequence=1)
        row = dict(event_id='event', session_id='sid', sequence_no=1, event_json=json.dumps(payload),
                   status='DEAD', attempt=1, created_at=1, next_attempt_at=0, lease_until=0,
                   last_error='UNSUPPORTED_SCHEMA')
        return dict(schema=[['table', 'x']], session_event_outbox=[row],
                    session_event_sequence=[dict(session_id='sid', last_sequence=1)])

    def test_exact_inventory(self):
        item = replay.inventory(self.fixture(), expected_rows=1, expected_sequences=1, expected_dead=1)[0]
        self.assertEqual(item['payloadSha256'], hashlib.sha256(self.fixture()['session_event_outbox'][0]['event_json'].encode()).hexdigest())
        self.assertEqual(item['oldAttempt'], 1)

    def test_missing_dead_is_not_green(self):
        state = self.fixture(); state['session_event_outbox'][0]['status'] = 'SENT'
        with self.assertRaises(replay.ReplayFailure): replay.inventory(state, 1, 1, 1)

    def test_payload_identity_mutation_rejected(self):
        state = self.fixture(); state['session_event_outbox'][0]['sequence_no'] = 2
        with self.assertRaises(replay.ReplayFailure): replay.inventory(state, 1, 1, 1)

    def test_duplicate_identity_rejected(self):
        state = self.fixture(); state['session_event_outbox'] *= 2
        with self.assertRaises(replay.ReplayFailure): replay.inventory(state, 2, 1, 2)

    def test_only_target_lifecycle_can_change(self):
        before = self.fixture(); after = copy.deepcopy(before)
        after['session_event_outbox'][0].update(status='SENT', attempt=2, last_error=None)
        replay.assert_delivery_delta(before, after, 'event', 1, 'SENT')
        for column, value in [('event_json', '{}'), ('created_at', 3), ('sequence_no', 2)]:
            bad = copy.deepcopy(after); bad['session_event_outbox'][0][column] = value
            with self.subTest(column=column), self.assertRaises(replay.ReplayFailure):
                replay.assert_delivery_delta(before, bad, 'event', 1, 'SENT')

    def test_sequence_and_schema_are_immutable(self):
        before = self.fixture(); after = copy.deepcopy(before)
        after['session_event_outbox'][0].update(status='SENT', attempt=2, last_error=None)
        for key in ['schema', 'session_event_sequence']:
            bad = copy.deepcopy(after); bad[key] = []
            with self.subTest(key=key), self.assertRaises(replay.ReplayFailure):
                replay.assert_delivery_delta(before, bad, 'event', 1, 'SENT')

    def test_other_row_lifecycle_cannot_change(self):
        before = self.fixture(); extra = dict(before['session_event_outbox'][0], event_id='other', status='SENT')
        before['session_event_outbox'].append(extra); after = copy.deepcopy(before)
        after['session_event_outbox'][0].update(status='SENT', attempt=2, last_error=None)
        after['session_event_outbox'][1]['attempt'] = 2
        with self.assertRaises(replay.ReplayFailure): replay.assert_delivery_delta(before, after, 'event', 1, 'SENT')

    def test_changed_attempt_does_not_turn_row_reordering_into_mutation(self):
        before=self.fixture()
        before['session_event_outbox'].append(dict(before['session_event_outbox'][0],event_id='other',status='SENT'))
        before['session_event_outbox'].sort(key=replay.encoded)
        after=copy.deepcopy(before)
        next(r for r in after['session_event_outbox'] if r['event_id']=='event').update(status='SENT',attempt=2,last_error=None)
        after['session_event_outbox'].sort(key=replay.encoded)
        replay.assert_delivery_delta(before,after,'event',1,'SENT')

    def test_unapproved_runnable_rejected(self):
        state = self.fixture(); state['session_event_outbox'][0]['status'] = 'PENDING'
        replay.assert_only_runnable(state, 'event')
        state['session_event_outbox'].append(dict(state['session_event_outbox'][0], event_id='other', status='IN_FLIGHT'))
        with self.assertRaises(replay.ReplayFailure): replay.assert_only_runnable(state, 'event')

    def test_protocol_nonce_and_sequence(self):
        good = dict(version='historical-outbox-control/v1', nonce='nonce', sequence=1, command='SNAPSHOT')
        replay.validate_control(good, 'nonce', 1)
        for key, value in [('nonce', 'bad'), ('sequence', True), ('command', 'SQL')]:
            bad = dict(good); bad[key] = value
            with self.subTest(key=key), self.assertRaises(replay.ReplayFailure): replay.validate_control(bad, 'nonce', 1)

    def test_invalid_ack_cannot_be_delivery_success(self):
        before = self.fixture(); after = copy.deepcopy(before)
        after['session_event_outbox'][0].update(status='PENDING', attempt=2, last_error='INVALID_INGEST_ACK')
        with self.assertRaises(replay.ReplayFailure): replay.assert_delivery_delta(before, after, 'event', 1, 'SENT')

    def test_http_must_be_exact_content_conflict(self):
        ready=dict(nonce='n',backendPid=123,producer='owned',endpoint='http://127.0.0.1:1234/api/v1/sessions/events')
        record=dict(httpStatus=409,code='SESSION_EVENT_CONFLICT',reason='EVENT_CONTENT_CONFLICT',eventId='event',
                    ingestStatus='REJECTED',idempotencyKey='owned:event',backendPid=123,localAddress='127.0.0.1',
                    localPort=1234,appliedFault='NONE',backendBody='{}',backendBodySha256=replay.sha(b'{}'))
        record['wire']=dict(record,jsonValid=True,body='{}',bodySha256=replay.sha(b'{}'))
        sql=dict(http=[record])
        replay.assert_http(sql,ready,'event',1,409,'SESSION_EVENT_CONFLICT','REJECTED','EVENT_CONTENT_CONFLICT')
        for key,value in [('reason','SEQUENCE_CONTENT_CONFLICT'),('code','SESSION_EVENT_SEQUENCE_CONFLICT'),('httpStatus',200),('backendPid',999)]:
            bad=copy.deepcopy(sql);bad['http'][0][key]=value
            with self.subTest(key=key),self.assertRaises(replay.ReplayFailure):
                replay.assert_http(bad,ready,'event',1,409,'SESSION_EVENT_CONFLICT','REJECTED','EVENT_CONTENT_CONFLICT')

    def test_partial_token_config_write_is_cleaned(self):
        with tempfile.TemporaryDirectory() as folder:
            path=Path(folder)/'credential.properties'
            real_open=Path.open
            class BrokenWrite:
                def __enter__(self): self.output=real_open(path,'xb');return self
                def write(self,data):self.output.write(data[:3]);raise OSError('owned injected partial write')
                def __exit__(self,*args):self.output.close()
            with patch.object(Path,'open',return_value=BrokenWrite()):
                with self.assertRaises(OSError):replay.with_config(path,b'owned-secret',lambda: self.fail('must not invoke'))
            self.assertFalse(path.exists())

    def test_all_materialized_identities_belong_to_owned_system(self):
        state=self.fixture();payload=json.loads(state['session_event_outbox'][0]['event_json'])
        payload.update(event_type='TURN_COMPLETED',status='COMPLETED',safe_projection={})
        state['session_event_outbox'][0]['event_json']=json.dumps(payload)
        entry=replay.inventory(state,1,1,1)[0]
        fact=dict(system_key='system',producer='owned',session_id='sid',turn_id='turn',sequence_no=1,event_id='event',
                  event_type='TURN_COMPLETED',status='COMPLETED',safe_projection_json='{}')
        turn=dict(system_key='system',producer='owned',session_id='sid',turn_id='turn',sequence_no=1,status='completed')
        inbox=dict(system_key='system',producer='owned',session_id='sid',event_id='event',sequence_no=1,status='PROCESSED')
        sql=dict(system='system',facts=[fact],turns=[turn],inbox=[inbox],sessions=[dict(system_key='system',producer='owned',session_id='sid')])
        replay.assert_platform_event(sql,entry,state)
        for table in ['facts','turns','inbox','sessions']:
            for key in ['system_key','producer']:
                bad=copy.deepcopy(sql);bad[table][0][key]='wrong-owner'
                with self.subTest(table=table,key=key),self.assertRaises(replay.ReplayFailure):replay.assert_platform_event(bad,entry,state)


if __name__ == '__main__': unittest.main()
