import copy
import hashlib
import json
import unittest
from jiuwen_restricted_recovery import ContractFailure
from jiuwen_sdk_terminal_store_fault_test import sample
from jiuwen_terminal_enqueue_fault import ITEM, validate_trace, validate_at_fault, validate_final
from jiuwen_terminal_response_fault import DESCRIPTOR


def data(mode='before'):
    snapshot = sample('before' if mode == 'before' else 'healthy')
    entry = snapshot['journal']['entry']
    event = json.loads(entry['event'])
    event['statusUpdate']['status']['message'] = dict(metadata={'openjiuwen.error': copy.deepcopy(DESCRIPTOR)})
    entry['event'] = json.dumps(event)
    entry['checksum'] = hashlib.sha1((entry['event']+entry['fingerprint']).encode()).hexdigest()
    snapshot['journal']['head'] = entry['source']
    if mode == 'before': snapshot['writes'] = []
    else:
        entry['state'] = 'ACKNOWLEDGED'
        snapshot['task']['status']['message'] = copy.deepcopy(event['statusUpdate']['status']['message'])
        snapshot['writes'].insert(0,dict(snapshot['writes'][0],phase='BEFORE',reply=None))
    phases = {'before':['BEFORE','REJECT_BEFORE'], 'after':['BEFORE','FORWARDED','DROP_RETURN'],
              'healthy':['BEFORE','FORWARDED']}[mode]
    rows=[]
    for phase in phases:
        before = phase in ('BEFORE','REJECT_BEFORE')
        task = dict(id='task', contextId='sid', status=dict(state='TASK_STATE_WORKING' if before else 'TASK_STATE_FAILED'))
        rows.append(dict(phase=phase, mode=mode, pid=321, sid='sid', task='task', contextId='sid',
                         contextTask='task', itemClass=ITEM, readStatus='FOUND', binding=json.loads(entry['binding']),
                         generation=2, claimFence=1, claimWorker='producer-owned', source=entry['source'],
                         fingerprint=entry['fingerprint'], event=entry['event'], journalEvent=entry['event'],
                         forwarded=not before, journalState='SEALED' if before else 'ACKNOWLEDGED', sdkTask=json.dumps({'task':task})))
    return rows,snapshot


class EnqueueOracleTest(unittest.TestCase):
    def test_three_actual_boundary_shapes(self):
        for mode in ('before','after','healthy'):
            rows,snapshot=data(mode);validate_at_fault(mode,'sid','task',321,rows,snapshot)

    def test_wrong_execution_and_public_item_never_authorize_fault_evidence(self):
        for field,value in [('pid',True),('pid',123),('sid','foreign'),('contextTask','foreign'),
                            ('itemClass','public.Map'),('readStatus','STALE')]:
            rows,_=data();rows[0][field]=value
            with self.subTest(field=field,value=value),self.assertRaises(ContractFailure):
                validate_trace(rows,'before','sid','task',321)

    def test_missing_claim_or_changed_sealed_input_is_red(self):
        for field,value in [('generation',True),('claimFence',0),('claimFence',True),('claimWorker','fixture'),
                            ('journalEvent','{}'),('source','z'*64),('binding',[]),('forwarded',True)]:
            rows,_=data();rows[0][field]=value
            with self.subTest(field=field),self.assertRaises(ContractFailure):validate_trace(rows,'before','sid','task',321)

    def test_before_can_neither_forward_nor_use_already_durable_task(self):
        for mode in ('task','journal','writes'):
            rows,snapshot=data()
            if mode=='task':snapshot['task']['status']['state']='TASK_STATE_FAILED'
            elif mode=='journal':snapshot['journal']['entry']['state']='ACKNOWLEDGED'
            else:snapshot['writes']=[{'phase':'RETURN','reply':[1,'OK']}]
            with self.subTest(mode=mode),self.assertRaises(ContractFailure):validate_at_fault('before','sid','task',321,rows,snapshot)

    def test_actual_sdk_task_union_is_required(self):
        for value in [{'id':'task'}, {'task':None}, {'task':{},'extra':True}]:
            rows,_=data();rows[0]['sdkTask']=json.dumps(value)
            with self.subTest(value=value),self.assertRaises(ContractFailure):validate_trace(rows,'before','sid','task',321)

    def test_queue_return_is_not_automatically_sdk_commit(self):
        rows,snapshot=data('after');snapshot['journal']['entry']['state']='SEALED';snapshot['task']['status']['state']='TASK_STATE_WORKING';snapshot['writes']=[]
        validate_at_fault('after','sid','task',321,rows,snapshot)
        with self.assertRaises(ContractFailure):validate_final(snapshot,'sid','task',321)

    def test_final_needs_single_real_sdk_write_and_original_seal(self):
        _,snapshot=data('after');validate_final(snapshot,'sid','task',321)
        for mode in ('again','bool','checksum'):
            value=copy.deepcopy(snapshot)
            if mode=='again':value['writes']+=copy.deepcopy(value['writes'])
            elif mode=='bool':value['writes'][1]['reply']=[True,'OK']
            else:value['journal']['entry']['checksum']='bad'
            with self.subTest(mode=mode),self.assertRaises(ContractFailure):validate_final(value,'sid','task',321)


if __name__=='__main__':unittest.main()
