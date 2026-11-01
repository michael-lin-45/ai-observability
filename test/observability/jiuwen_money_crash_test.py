"""Negative controls for real-crash evidence; no live service dependency."""
import copy
import unittest
from jiuwen_money_crash import crash_verdict, recovery_verdict, terminal_repeat


class CrashOracleTest(unittest.TestCase):
    def setUp(self):
        self.permit={'version':1,'state':'CONSUMED','binding':'original-binding','owner':'old-owner'}
        self.task={'id':'original-task','status':{'state':'TASK_STATE_FAILED','message':{
            'metadata':{'openjiuwen.error':{'schemaVersion':'1','code':'BANK_MONEY_EXECUTION_UNCERTAIN','retryable':False}}}}}
        self.frames=[{'result':self.task}]
        self.waiting={'event_id':'wait-1','turn_id':'turn-1','sequence':1,'event_type':'TURN_WAITING_USER','safe_projection':{}}
        self.events=[self.waiting,{'event_id':'recover-3','turn_id':'turn-3','sequence':2,'event_type':'TURN_FAILED','safe_projection':{}}]

    def test_accepts_both_exact_crash_windows(self):
        crash_verdict('after-consume',79,[{'event':'CRASH_AFTER_CONSUME'}],self.permit,self.permit)
        crash_verdict('after-body',80,[{'event':'BODY_ENTER'},{'event':'BODY_RETURN'},{'event':'CRASH_AFTER_BODY'}],self.permit,self.permit)

    def test_rejects_wrong_exit_or_impossible_body_boundary(self):
        for code,rows in [(0,[{'event':'CRASH_AFTER_CONSUME'}]),(79,[]),(79,[{'event':'BODY_ENTER'},{'event':'CRASH_AFTER_CONSUME'}])]:
            with self.assertRaises(AssertionError):crash_verdict('after-consume',code,rows,self.permit,self.permit)
        with self.assertRaises(AssertionError):crash_verdict('after-body',80,[{'event':'CRASH_AFTER_BODY'}],self.permit,self.permit)

    def test_rejects_permit_drift_or_unconsumed(self):
        for change in ({'state':'PREPARED'},{'binding':'new-binding'},{'owner':'new-owner'}):
            bad={**self.permit,**change}
            with self.assertRaises(AssertionError):crash_verdict('after-consume',79,[{'event':'CRASH_AFTER_CONSUME'}],self.permit,bad)

    def verify(self,**changes):
        args=dict(original_task='original-task',task=self.task,frames=self.frames,before_rows=[{'event':'CRASH_AFTER_CONSUME'}],
            after_rows=[{'event':'CRASH_AFTER_CONSUME'}],expected_permit=self.permit,durable_permit=self.permit,waiting=self.waiting,events=self.events)
        args.update(changes);return recovery_verdict(**args)

    def test_recovery_requires_real_failure_same_task_and_no_new_body(self):
        self.verify()
        for changes in ({'task':{**self.task,'id':'replacement'}},{'task':{'id':'original-task','status':{'state':'TASK_STATE_COMPLETED'}}},
                        {'after_rows':[{'event':'CRASH_AFTER_CONSUME'},{'event':'BODY_ENTER'}]},
                        {'frames':[{'result':{'id':'original-task','status':{'state':'TASK_STATE_COMPLETED'}}}]},
                        {'durable_permit':{**self.permit,'owner':'replacement'}}):
            with self.assertRaises(AssertionError):self.verify(**changes)

    def test_recovery_rejects_lost_waiting_duplicate_inputs_and_forged_success(self):
        for transform in ('lost','duplicate','success'):
            events=copy.deepcopy(self.events)
            if transform=='lost':events[0]['event_type']='TURN_COMPLETED'
            if transform=='duplicate':events[1]['turn_id']=events[0]['turn_id']
            if transform=='success':events[1]['safe_projection']={'business_result':{'operations':[{'outcome':'COMPLETED'}]}}
            with self.assertRaises(AssertionError):self.verify(events=events)

    def test_terminal_task_repeat_requires_exact_sdk_error_for_original_task(self):
        response={'error':{'code':-32004,'message':'Cannot send message to task original-task: task is in terminal state TASK_STATE_FAILED and cannot accept further messages'}}
        terminal_repeat('original-task',response)
        for bad in ({'error':{**response['error'],'code':-32001}}, {'error':{**response['error'],'code':-32602}}, {'error':{**response['error'],'message':'different terminal task'}}, {'result':self.task}):
            with self.assertRaises(AssertionError):terminal_repeat('original-task',bad)


if __name__=='__main__':unittest.main()
