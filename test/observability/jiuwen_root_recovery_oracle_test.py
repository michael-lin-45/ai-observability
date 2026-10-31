import copy
import hashlib
import json
from pathlib import Path
import unittest
from jiuwen_restricted_recovery import ContractFailure
from jiuwen_root_recovery_oracle import identity_chain,network_release,event_prefixes,validate_case_on_disk

E=Path(__file__).resolve().parents[2]/'docs/tests/observability/evidence'
def sample(folder):return json.loads((E/folder/'query/summary.json').read_text(encoding='utf-8'))

class RecoveryOracleTest(unittest.TestCase):
 def test_actual_hold_chain_and_each_foreign_field(self):
  d=sample('r37-root-refusal-application-1101');self.assertTrue(identity_chain(d))
  for field in ['owner','batchId','continuationId','attempt','executionId']:
   for part in ['hold','continuation']:
    v=copy.deepcopy(d);v['audit'][part][field]='foreign'
    with self.subTest(field=field,part=part),self.assertRaises(ContractFailure):identity_chain(v)
  for field in ['originDigest','waitDigest']:
   v=copy.deepcopy(d);v['audit']['hold'][field]='f'*64
   with self.subTest(field=field),self.assertRaises(ContractFailure):identity_chain(v)
 def test_actual_gate_and_each_forged_phase(self):
  d=sample('r37-root-late-waiting-callback-1101');self.assertTrue(network_release(d))
  for field,value in [('forwarded',True),('released',True),('status',200),('responseSha256','a'*64)]:
   v=copy.deepcopy(d);next(x for x in v['networkGateAtCallback']['events'] if x['blocked'])[field]=value
   with self.subTest(field=field),self.assertRaises(ContractFailure):network_release(v)
  for field,value in [('requestSha256','f'*64),('forwarded',False),('released',False),('status',503),('responseSha256','z'*64),('blocked',1)]:
   v=copy.deepcopy(d);next(x for x in v['networkGate']['events'] if x['blocked'])[field]=value
   with self.subTest(final=field),self.assertRaises(ContractFailure):network_release(v)
 def test_missing_fields_and_boolean_attempt_never_pass(self):
  for raw in [None,{},[]]:
   with self.subTest(raw=raw),self.assertRaises(ContractFailure):identity_chain(raw)
  d=sample('r37-root-refusal-application-1101');d['hold']['attempt']=True
  with self.assertRaises(ContractFailure):identity_chain(d)
  d=sample('r37-root-late-waiting-callback-1101');d['networkGate']['closed']=False
  with self.assertRaises(ContractFailure):network_release(d)
 def test_actual_frozen_database_is_closed_before_owned_temp_cleanup(self):
  result=validate_case_on_disk(E/'r37-root-refusal-application-1101/query','m19','outbox.db')
  self.assertTrue(result['rawPrefixesUnchanged']);self.assertEqual(result['facts'],3)
 def rows(self,d):
  out=[]
  for e in d['finalEvents']:
   raw=json.dumps(e,ensure_ascii=False,separators=(',',':'))
   out.append(dict(event_id=e['event_id'],session_id=e['session_id'],sequence_no=e['sequence'],event_json=raw))
  return out
 def test_raw_prefix_rejects_semantically_equal_reformatted_json(self):
  d=sample('r37-root-completed-response-loss-1101');rows=self.rows(d)
  # Rebuild expected raw hashes for this deliberate synthetic formatting; the positive is coherent, not copied SHA.
  frozen={r['event_id']:{'sequence':r['sequence_no'],'sha256':hashlib.sha256(r['event_json'].encode()).hexdigest()} for r in rows}
  d.update(waitingBytes=dict(list(frozen.items())[:1]),failureBytes=dict(list(frozen.items())[:2]),finalBytes=frozen)
  self.assertTrue(event_prefixes(d,rows))
  changed=copy.deepcopy(rows);changed[0]['event_json']=json.dumps(json.loads(changed[0]['event_json']),ensure_ascii=False,indent=2)
  self.assertEqual(json.loads(changed[0]['event_json']),json.loads(rows[0]['event_json']))
  with self.assertRaises(ContractFailure):event_prefixes(d,changed)
  for field,value in [('session_id','foreign'),('event_id','foreign'),('sequence_no',9)]:
   v=copy.deepcopy(rows);v[0][field]=value
   with self.subTest(field=field),self.assertRaises(ContractFailure):event_prefixes(d,v)
  with self.assertRaises(ContractFailure):event_prefixes(d,[])

if __name__=='__main__':unittest.main()
