"""Input admission, not HTTP 200, decides whether an outage has a business turn."""
import copy
import unittest
import jiuwen_root_store_outage as subject
from jiuwen_restricted_recovery import ContractFailure

SID='owned-sid';TASK='owned-task';RID='owned-request'

class OutageResponseTest(unittest.TestCase):
    def test_sdk_protocol_error_is_not_an_admitted_business_failure(self):
        frames=[{'jsonrpc':'2.0','id':RID,'error':{'code':-32603,'message':'Internal error'}}]
        self.assertEqual(subject.classify(200,frames,SID,False,False,TASK,RID),{'kind':'protocol-rejected','admitted':False,'task':None})
        for field,value in [('id','foreign'),('jsonrpc','1.0'),('result',{'task':{'id':TASK}})]:
            bad=copy.deepcopy(frames);bad[0][field]=value
            with self.subTest(field=field),self.assertRaises(ContractFailure):subject.classify(200,bad,SID,False,False,TASK,RID)
    def test_sdk_failure_requires_original_task_exact_typed_code(self):
        task={'id':TASK,'contextId':SID,'status':{'state':'TASK_STATE_FAILED','message':{'metadata':{'openjiuwen.error':{'schemaVersion':'1','code':'REMOTE_RECOVERY_UNCERTAIN','retryable':False}}}}}
        frames=[{'jsonrpc':'2.0','id':RID,'result':{'task':task}}]
        self.assertEqual(subject.classify(200,frames,SID,False,False,TASK,RID),{'kind':'failed','admitted':True,'task':TASK})
        for mutation in ['foreign-task','retryable','completed-and-failed','unknown-code']:
            bad=copy.deepcopy(frames)
            if mutation=='foreign-task':bad[0]['result']['task']['id']='foreign'
            elif mutation=='retryable':bad[0]['result']['task']['status']['message']['metadata']['openjiuwen.error']['retryable']=True
            elif mutation=='unknown-code':bad[0]['result']['task']['status']['message']['metadata']['openjiuwen.error']['code']='unknown'
            else:bad.append({'result':{'task':{'id':TASK,'status':{'state':'TASK_STATE_COMPLETED'}}}})
            with self.subTest(mutation=mutation),self.assertRaises(AssertionError):subject.classify(200,bad,SID,False,False,TASK,RID)
    def test_legacy_failure_is_admitted_and_cannot_borrow_another_sid(self):
        value={'type':'error','code':'AGENT_EXECUTION_FAILED','error':'agent execution failed','conversation_id':SID}
        self.assertEqual(subject.classify(500,value,SID,True,False,None,None),{'kind':'failed','admitted':True,'task':None})
        with self.assertRaises(ContractFailure):subject.classify(500,{**value,'conversation_id':'foreign'},SID,True,False,None,None)
        with self.assertRaises(ContractFailure):subject.classify(200,value,SID,True,False,None,None)
    def test_empty_partial_or_fake_success_cannot_hide_rejection(self):
        for frames in [[],[{}],[{'error':{'code':-32603}}],[{'result':{'task':{'id':TASK,'status':{'state':'TASK_STATE_INPUT_REQUIRED'}}}}]]:
            with self.subTest(frames=frames),self.assertRaises(AssertionError):subject.classify(200,frames,SID,False,False,TASK,RID)
        with self.assertRaises(ContractFailure):subject.classify(200,{'result':{},'conversation_id':SID},SID,True,False,None,None)

    def test_result_frames_require_request_and_session_ownership(self):
        for state in ['TASK_STATE_COMPLETED','TASK_STATE_FAILED']:
            task={'id':TASK,'contextId':SID,'status':{'state':state}}
            if state=='TASK_STATE_FAILED':task['status']['message']={'metadata':{'openjiuwen.error':{'schemaVersion':'1','code':'REMOTE_RECOVERY_UNCERTAIN','retryable':False}}}
            good=[{'jsonrpc':'2.0','id':RID,'result':{'task':task}}]
            self.assertEqual(subject.classify(200,good,SID,False,False,None,RID)['task'],TASK)
            for mutation in ['version','request','session','missing-session']:
                bad=copy.deepcopy(good)
                if mutation=='version':bad[0]['jsonrpc']='1.0'
                elif mutation=='request':bad[0]['id']='foreign-request'
                elif mutation=='session':bad[0]['result']['task']['contextId']='foreign-sid'
                else:del bad[0]['result']['task']['contextId']
                with self.subTest(state=state,mutation=mutation),self.assertRaises(ContractFailure):subject.classify(200,bad,SID,False,False,None,RID)

    def test_real_stream_wrappers_bind_status_and_artifacts_to_one_task(self):
        good=[{'jsonrpc':'2.0','id':RID,'result':{'artifactUpdate':{'taskId':TASK,'artifact':{'parts':[{'text':'owned answer'}]},'contextId':SID}}},
              {'jsonrpc':'2.0','id':RID,'result':{'statusUpdate':{'taskId':TASK,'contextId':SID,'status':{'state':'TASK_STATE_COMPLETED'}}}}]
        self.assertEqual(subject.classify(200,good,SID,False,True,TASK,RID)['kind'],'completed')
        absent=copy.deepcopy(good);del absent[0]['result']['artifactUpdate']['contextId']
        self.assertEqual(subject.classify(200,absent,SID,False,True,TASK,RID)['kind'],'completed')
        for mutation in ['foreign-artifact-task','foreign-artifact-context','ambiguous-wrapper']:
            bad=copy.deepcopy(good)
            if mutation=='foreign-artifact-task':bad[0]['result']['artifactUpdate']['taskId']='foreign-task'
            elif mutation=='foreign-artifact-context':bad[0]['result']['artifactUpdate']['contextId']='foreign-sid'
            else:bad[0]['result']['statusUpdate']=copy.deepcopy(good[1]['result']['statusUpdate'])
            with self.subTest(mutation=mutation),self.assertRaises(ContractFailure):subject.classify(200,bad,SID,False,True,None,RID)

if __name__=='__main__':unittest.main()
