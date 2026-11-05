import copy
import hashlib
import json
import unittest
from jiuwen_restricted_recovery import ContractFailure
from jiuwen_sdk_terminal_store_fault_test import sample
from jiuwen_terminal_enqueue_fault import ITEM, validate_trace, validate_at_fault, validate_final, validate_source_receipts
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


def source_data():
    binding=['mobile-bank-jiuwen-java','intent-bank-router','task','sid','sid','turn-original','joint-root']
    facts=[dict(event_type='TURN_WAITING_USER',turn_id='turn-first'),
           dict(event_type='TURN_FAILED',status='FAILED',turn_id=binding[5],session_id='sid',producer='joint-root',event_id='failed',sequence=2,
                schema_version='1.1',occurred_at='2026-11-05T00:00:00Z',safe_projection={})]
    metadata=dict(_root_input_settlement_receipt=dict(event_id='failed',sequence=2,snapshot_digest='a'*64),
                  _root_input_settlement=dict(producer='joint-root',session_id='sid',turn_id=binding[5],
                    frozen=dict(event_id='failed',event_type='TURN_FAILED',status='FAILED',schema_version='1.1',occurred_at='2026-11-05T00:00:00Z',projection={})),
                  _remote_batch=dict(batchId='batch',inputBoundary=dict(turn_id=binding[5]),sdkInput=dict(zip(
                      ('system','agent','task','context','conversation','input','producer'),binding))),
                  _core_resume_claim=dict(batchId='batch',continuationId='continuation',attempt=1,token='owner'),
                  _core_resume_continuation=dict(batchId='batch',continuationId='continuation',attempt=1,owner='owner',executionId='execution'))
    task=dict(id='shadow:intent-bank-router:task',contextId='sid',metadata=metadata,status=dict(state='TASK_STATE_INPUT_REQUIRED'))
    row=dict(pid=321,sid='sid',snapshotDigestCalculated='a'*64,raw=json.dumps(dict(taskJson=json.dumps(dict(task=task)))))
    return facts,[row],dict(binding=json.dumps(binding))


class SourceReceiptOracleTest(unittest.TestCase):
    def check(self, facts, rows, journal):
        return validate_source_receipts(facts,rows,journal,321,'sid','task')

    def test_private_receipt_matches_original_input_despite_public_waiting(self):
        facts,rows,journal=source_data();self.assertEqual(self.check(facts,rows,journal),rows)

    def test_public_failed_without_private_receipt_is_red(self):
        facts,rows,journal=source_data()
        raw=json.loads(rows[0]['raw']);task=json.loads(raw['taskJson'])['task']
        task['metadata']={};task['status']['state']='TASK_STATE_FAILED'
        raw['taskJson']=json.dumps(dict(task=task));rows[0]['raw']=json.dumps(raw)
        with self.assertRaises(ContractFailure):self.check(facts,rows,journal)

    def test_foreign_turn_receipt_sdk_identity_and_execution_are_red(self):
        for field in ['turn','receipt','digest','sdk','owner','execution','bool-attempt','frozen']:
            facts,rows,journal=source_data()
            raw=json.loads(rows[0]['raw']);task=json.loads(raw['taskJson'])['task'];m=task['metadata']
            if field=='turn':facts[1]['turn_id']='foreign'
            elif field=='receipt':m['_root_input_settlement_receipt']['sequence']=True
            elif field=='digest':rows[0]['snapshotDigestCalculated']='b'*64
            elif field=='sdk':m['_remote_batch']['sdkInput']['input']='foreign'
            elif field=='owner':m['_core_resume_continuation']['owner']='foreign'
            elif field=='execution':m['_core_resume_continuation'].pop('executionId')
            elif field=='frozen':m['_root_input_settlement']['frozen']['status']='COMPLETED'
            else:m['_core_resume_claim']['attempt']=m['_core_resume_continuation']['attempt']=True
            raw['taskJson']=json.dumps(dict(task=task));rows[0]['raw']=json.dumps(raw)
            with self.subTest(field=field),self.assertRaises(ContractFailure):self.check(facts,rows,journal)

    def test_old_receipt_or_extra_fact_cannot_sign_the_confirmation_turn(self):
        for field in ['old','extra']:
            facts,rows,journal=source_data()
            if field=='old':facts[1]['event_id']='different'
            else:facts.append(copy.deepcopy(facts[1]))
            with self.subTest(field=field),self.assertRaises(ContractFailure):self.check(facts,rows,journal)


if __name__=='__main__':unittest.main()
