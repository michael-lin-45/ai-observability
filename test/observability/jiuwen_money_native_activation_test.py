import copy
import json
import unittest
from jiuwen_money_native_activation import prepared_verdict


class ActivationOracleTest(unittest.TestCase):
    def setUp(self):
        self.capture={'version':'1','agentId':'transfer-agent','conversationId':'sid1','parentTaskId':'task1','toolCallId':'call1','operations':[{'toolCallId':'call1','operationId':'op1','attempt':1,'toolName':'execute_transfer'}], 'claimed':[],'frozen':[],'accumulator':[]}
        self.task={'id':'task1','contextId':'sid1','status':{'state':'TASK_STATE_INPUT_REQUIRED'}}
        self.permit={'version':1,'state':'PREPARED','owner':'owner','binding':json.dumps(['mobile-bank-jiuwen-java','transfer-agent','sid1','task1','call1','op1',1,'execute_transfer'])}
        self.events=[{'event_type':'TURN_WAITING_USER','event_id':'e1','turn_id':'t1','sequence':1,'status':'WAITING_USER','safe_projection':{}},
                     {'event_type':'TURN_WAITING_USER','event_id':'e2','turn_id':'t2','sequence':2,'status':'WAITING_USER','safe_projection':{}}]
    def verify(self,**changes):
        args={'sid':'sid1','capture':self.capture,'task':self.task,'permit':self.permit,'ttl':-1,'events':self.events};args.update(changes);prepared_verdict(**args)
    def test_original_pending_and_actual_prepared_is_accepted(self):self.verify()
    def test_other_task_operation_state_or_ttl_is_rejected(self):
        for changes in ({'task':{**self.task,'id':'other'}},{'permit':{**self.permit,'state':'CONSUMED'}},{'ttl':60},
                        {'permit':{**self.permit,'binding':self.permit['binding'].replace('op1','other')}},
                        {'permit':{**self.permit,'version':True}}):
            with self.assertRaises(RuntimeError):self.verify(**changes)
    def test_duplicate_input_and_forged_business_result_are_rejected(self):
        for kind in ('duplicate','success','decision'):
            events=copy.deepcopy(self.events);capture=copy.deepcopy(self.capture)
            if kind=='duplicate':events[1]['turn_id']='t1'
            if kind=='success':events[1]['safe_projection']={'business_result':{'operations':[{'outcome':'COMPLETED'}]}}
            if kind=='decision':capture['operations'][0]['confirmationDecision']='CONFIRMED'
            with self.assertRaises(RuntimeError):self.verify(events=events,capture=capture)


if __name__=='__main__':unittest.main()
