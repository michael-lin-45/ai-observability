"""Negative controls for the PREPARE transport proof, without replacing business decisions."""
import copy
import threading
import unittest
import jiuwen_money_write_fault as subject
from jiuwen_money_write_fault_test import SOURCE,BINDING,KEY,OWNER
from jiuwen_restricted_recovery import ContractFailure
import json


def sample(mode):
    script=subject.read_store_script(SOURCE);binding=json.dumps(BINDING,separators=(',',':')).encode()
    ping=dict(phase='HEALTHY',kind='OTHER',command='PING',handshake='PING',forwarded=True,clientReply=True,dropped=False)
    target=subject.transition_info([b'EVAL',script,b'1',KEY.encode(),b'PREPARE',binding,OWNER.encode()],script)
    target.update(phase='FAULT',forwarded=mode=='after',clientReply=False,dropped=True,backendReplyCode=1 if mode=='after' else None)
    return dict(schemaVersion=1,mode=mode,phases=['HEALTHY','FAULT','RECOVERED'],events=[ping,target],closed=True,threadStopped=True,remainingHandlers=0,errors=[],port=12345),script,binding


class MoneyPrepareFaultTest(unittest.TestCase):
    def verify(self,v,mode,s,b):return subject.validate_prepare_transcript(v,mode,s,KEY,b)
    def test_both_real_transport_boundaries_have_separate_proofs(self):
        for mode in ['before','after']:
            v,s,b=sample(mode);self.assertTrue(self.verify(v,mode,s,b))
    def test_health_chronology_target_count_and_cleanup_are_required(self):
        for mutation in ['no-health','reverse','duplicate','missing','open','thread','handlers','errors','schema-bool']:
            v,s,b=sample('after')
            if mutation=='no-health':v['events']=v['events'][1:]
            elif mutation=='reverse':v['events'].reverse()
            elif mutation=='duplicate':v['events'].append(copy.deepcopy(v['events'][-1]))
            elif mutation=='missing':v['events']=v['events'][:1]
            elif mutation=='open':v['closed']=False
            elif mutation=='thread':v['threadStopped']=False
            elif mutation=='handlers':v['remainingHandlers']=1
            elif mutation=='errors':v['errors']=['OSError']
            else:v['schemaVersion']=True
            with self.subTest(mutation=mutation),self.assertRaises(ContractFailure):self.verify(v,'after',s,b)
    def test_lost_reply_is_not_received_ack_or_uncommitted_before(self):
        for mode,field,val in [('after','clientReply',True),('after','forwarded',False),('after','backendReplyCode',True),('after','backendReplyCode',2),('before','forwarded',True),('before','backendReplyCode',1),('after','dropped',False)]:
            v,s,b=sample(mode);v['events'][-1][field]=val
            with self.subTest(mode=mode,field=field),self.assertRaises(ContractFailure):self.verify(v,mode,s,b)
        v,s,b=sample('after')
        with self.assertRaises(ContractFailure):self.verify(v,'before',s,b)
    def test_wrong_script_key_binding_or_action_never_proves_prepare(self):
        for field,val in [('scriptSha256','b'*64),('keySha256','b'*64),('bindingSha256','b'*64),('action','CONSUME'),('phase','RECOVERED'),('ownerSha256',None)]:
            v,s,b=sample('after');v['events'][-1][field]=val
            with self.subTest(field=field),self.assertRaises(ContractFailure):self.verify(v,'after',s,b)
    def test_hidden_commands_and_late_health_are_rejected(self):
        for mutation in ['unknown','hidden-eval','late-health','no-forward','fake-reply']:
            v,s,b=sample('before')
            if mutation=='unknown':v['events'].append(dict(v['events'][0],command='AUTH'))
            elif mutation=='hidden-eval':v['events'].append(dict(v['events'][0],command='EVAL'))
            elif mutation=='late-health':v['events'].append(copy.deepcopy(v['events'][0]))
            elif mutation=='no-forward':v['events'][0]['forwarded']=False
            else:v['events'][0]['clientReply']=False
            with self.subTest(mutation=mutation),self.assertRaises(ContractFailure):self.verify(v,'before',s,b)
    def test_arm_requires_health_and_no_existing_transition(self):
        for mutation in ['no-ping','transition','twice','blank']:
            p=object.__new__(subject.MoneyConsumeFaultProxy);p.lock=threading.Lock();p.phase='HEALTHY';p.phases=['HEALTHY'];p.key=None;p.prepare_sid=None
            p.events=[dict(command='PING',kind='OTHER',forwarded=True,clientReply=True)]
            if mutation=='no-ping':p.events=[]
            elif mutation=='transition':p.events.append(dict(kind='MONEY_TRANSITION'))
            elif mutation=='twice':p.arm_prepare('owned')
            with self.subTest(mutation=mutation),self.assertRaises(ContractFailure):p.arm_prepare('' if mutation=='blank' else 'owned')
        p.events=[dict(command='PING',kind='OTHER',forwarded=True,clientReply=True)];p.arm_prepare('owned');self.assertEqual(p.phases,['HEALTHY','FAULT'])


if __name__=='__main__':unittest.main()
