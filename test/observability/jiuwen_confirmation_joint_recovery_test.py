"""Joint-runner parsing failures must stay failures even under python -O."""
from contextlib import closing
import json
from pathlib import Path
import sqlite3
import tempfile
import unittest
import subprocess
import io
from unittest.mock import patch

from jiuwen_confirmation_joint_recovery import turn,task_state,outbox,business_operation,Node,scenario
from unittest.mock import Mock


class JointOracleTest(unittest.TestCase):
    def test_checkpoint_evidence_cannot_be_missing_or_empty(self):
        from jiuwen_confirmation_joint_recovery import checkpoint_rows
        with tempfile.TemporaryDirectory() as temp:
            path=Path(temp)/'core.db'
            with self.assertRaises(AssertionError):checkpoint_rows(path)
            with closing(sqlite3.connect(path)) as db:
                db.execute('CREATE TABLE checkpointer_kv_store(k TEXT,v BLOB,value_kind INTEGER,expires_at INTEGER)')
                db.commit()
                with self.assertRaises(AssertionError):checkpoint_rows(path)
                db.execute("INSERT INTO checkpointer_kv_store VALUES ('original',X'01',1,NULL)");db.commit()
                before=checkpoint_rows(path)
                db.execute("UPDATE checkpointer_kv_store SET v=X'02'");db.commit()
                self.assertNotEqual(before,checkpoint_rows(path))
    def missing_task_fixture(self):
        before={'task':{'id':'original-root'},'shadow':{'id':'shadow-root','metadata':{'original':True}}}
        leaf={'task':{'id':'original-leaf'},'corePending':True}
        after={'task':None,'shadow':before['shadow']}
        events=[{'event_id':'original-wait','event_type':'TURN_WAITING_USER','sequence':1}]
        body=[{'event':'CAPTURE_SNAPSHOT','restoredProcess':False}]
        return before,leaf,after,leaf.copy(),events,events.copy(),body

    def test_missing_task_error_requires_the_exact_protocol_code(self):
        from jiuwen_confirmation_joint_recovery import missing_task_error
        missing_task_error({'jsonrpc':'2.0','error':{'code':-32001,'message':'Task not found'}})
        for wire in ({}, {'result':{'task':{'id':'replacement'}}},
                     {'error':{'code':-32603}}, {'error':{'code':'-32001'}},
                     {'error':{'code':True}}, {'error':{'code':-32001},'result':None}):
            with self.subTest(wire=wire), self.assertRaises(AssertionError):missing_task_error(wire)

    def test_missing_task_must_preserve_nonempty_wait_and_leaf_evidence(self):
        from jiuwen_confirmation_joint_recovery import missing_task_effects
        missing_task_effects(*self.missing_task_fixture())
        for index,value in ((0,{}),(1,{}),(2,{'task':{'id':'replacement'},'shadow':{}}),
                            (2,{'task':None,'shadow':None}),(3,{}),(4,[]),(5,[]),
                            (5,[{'event_type':'TURN_COMPLETED'}]),
                            (6,[]),(6,[{'event':'BODY_ENTER'}]),(6,[{'event':'BODY_RETURN'}]),
                            (6,[{'event':'CONFIRMATION'}]),
                            (6,[{'event':'CAPTURE_SNAPSHOT','restoredProcess':True}])):
            args=list(self.missing_task_fixture());args[index]=value
            with self.subTest(index=index,value=value), self.assertRaises(AssertionError):missing_task_effects(*args)

    def whole_redis_fixture(self):
        before={'task':{'id':'original-root'},'shadow':{'id':'shadow-root','metadata':{'original':True}}}
        leaf={'task':{'id':'original-leaf'},'corePending':True}
        after={'task':None,'shadow':None}
        leaf_after={'task':None,'corePending':True}
        events=[{'event_id':'original-wait','event_type':'TURN_WAITING_USER','sequence':1}]
        body=[{'event':'CAPTURE_SNAPSHOT','restoredProcess':False}]
        core={'root':[('k','v')],'leaf':[('k','v')]}
        return before,leaf,after,leaf_after,events,events.copy(),body,core

    def test_missing_whole_redis_effects_accepts_full_identity_loss_and_rejects_minted_business(self):
        from jiuwen_confirmation_joint_recovery import missing_whole_redis_effects
        missing_whole_redis_effects(*self.whole_redis_fixture())
        fixture=self.whole_redis_fixture()
        for index,value in ((0,{}),(2,{'task':{'id':'x'},'shadow':{}}),
                            (3,{'task':{'id':'leaf'},'corePending':True}),(4,[]),(5,fixture[5]+[{'event_type':'TURN_COMPLETED'}]),
                            (6,[{'event':'BODY_ENTER'}]),(6,[{'event':'CONFIRMATION'}]),(7,{})):
            args=list(fixture);args[index]=value
            with self.subTest(index=index,value=value), self.assertRaises(AssertionError):
                missing_whole_redis_effects(*args)

    def test_one_cleanup_failure_does_not_skip_another_owned_jvm(self):
        with tempfile.TemporaryDirectory() as temp:
            case=Mock();case.root=Path(temp);case.port=1
            first,second=Mock(),Mock()
            first.await_ready.return_value=second.await_ready.return_value={"owned":True}
            first.stop.side_effect=RuntimeError('owned first stop failed')
            with patch('jiuwen_confirmation_joint_recovery.Node',side_effect=[first,second]), \
                    patch('jiuwen_confirmation_joint_recovery.turn',return_value={'id':'root-task','status':{'state':'completed'}}), \
                    self.assertRaises(RuntimeError):
                scenario(case,'confirm',None,None,None)
            second.stop.assert_called_once()
    def test_owned_child_timeout_is_reclaimed_and_the_real_exit_is_saved(self):
        with tempfile.TemporaryDirectory() as temp:
            node=object.__new__(Node);node.root=Path(temp);node.role='root';node.stage=1;node.started=0
            node.log=io.BytesIO();node.process=Mock()
            node.process.poll.return_value=None
            node.process.wait.side_effect=[subprocess.TimeoutExpired('owned',15),9]
            node.process.returncode=9
            node.stop()
            node.process.kill.assert_called_once()
            value=json.loads((Path(temp)/'root-1.exit.json').read_text(encoding='utf-8'))
            self.assertEqual(9,value['actual_exit']);self.assertTrue(value['cleanup_forced'])
    def cancellation(self):
        return {'business_result_state':'AVAILABLE','business_result':{'scope':'DEMO','operations':[{
            'operation_id':'original-operation','attempt':1,'tool_name':'execute_transfer','tool_call_id':'joint-transfer-call',
            'outcome':'CANCELLED','result_code':'CANCELLED','code_source':'CONFIRMATION_STATUS','confirmation_decision':'CANCELLED'}]}}

    def test_exact_cancellation_tuple_and_no_success_receipt(self):
        self.assertEqual('original-operation',business_operation(self.cancellation(),'cancel')['operation_id'])

    def test_cancellation_word_cannot_replace_the_structured_source(self):
        value=self.cancellation();value['business_result']['operations'][0]['code_source']='CANCELLED_TEXT'
        with self.assertRaisesRegex(AssertionError,'tuple mismatch'):business_operation(value,'cancel')

    def test_cancellation_cannot_borrow_a_success_receipt(self):
        value=self.cancellation();value['business_result']['operations'][0]['receipt']={'amount':100}
        with self.assertRaisesRegex(AssertionError,'forged a success receipt'):business_operation(value,'cancel')
    def test_current_sdk_task_wrapper_is_read_exactly(self):
        task={"id":"original-task","status":{"state":"TASK_STATE_INPUT_REQUIRED"}}
        with patch("jiuwen_confirmation_joint_recovery.request",return_value={"result":{"task":task}}):
            value=turn(1,"original-session","owned input")
        self.assertIs(value,task)
        self.assertEqual("input-required",task_state(value))

    def test_protocol_error_cannot_be_passed_as_a_task(self):
        with patch("jiuwen_confirmation_joint_recovery.request",return_value={"error":{"code":-32602}}), \
                self.assertRaisesRegex(AssertionError,"A2A error"):
            turn(1,"session","owned input")

    def test_empty_result_or_message_is_not_a_task(self):
        for result in ({},{"message":{"text":"completed"}},None):
            with self.subTest(result=result), \
                    patch("jiuwen_confirmation_joint_recovery.request",return_value={"result":result}), \
                    self.assertRaisesRegex(AssertionError,"real SDK Task"):
                turn(1,"session","owned input")

    def test_unknown_sdk_state_is_not_normalized_to_success(self):
        with self.assertRaisesRegex(AssertionError,"unknown SDK state"):
            task_state({"status":{"state":"DONE"}})

    def test_missing_outbox_does_not_become_zero_rows(self):
        with tempfile.TemporaryDirectory() as temp, self.assertRaisesRegex(AssertionError,"Outbox missing"):
            outbox(Path(temp)/"missing.db","session")

    def test_sql_and_event_parse_errors_do_not_become_zero_rows(self):
        with tempfile.TemporaryDirectory() as temp:
            path=Path(temp)/"outbox.db"
            with closing(sqlite3.connect(path)) as db:
                db.execute("CREATE TABLE session_event_outbox(session_id TEXT, sequence_no INTEGER, event_json TEXT)")
                db.execute("INSERT INTO session_event_outbox VALUES ('session', 1, 'invalid-json')")
                db.commit()
            with self.assertRaises(json.JSONDecodeError):outbox(path,"session")


if __name__=="__main__":unittest.main()
