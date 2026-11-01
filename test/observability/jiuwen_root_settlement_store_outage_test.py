import copy,json,unittest
from pathlib import Path
from jiuwen_restricted_recovery import ContractFailure
from jiuwen_root_settlement_store_outage_http import settlement_outage_verdict
from jiuwen_root_recovery_oracle import settlement_store_outage_chain

class SettlementOutageTest(unittest.TestCase):
 def test_actual_stream_eof_is_not_a_fabricated_terminal(self):
  p=Path(__file__).resolve().parents[2]/'docs/tests/observability/evidence/r37-settlement-redis-outage-1101'
  d=json.loads((p/'stream-probe-case.json').read_text());frames=[json.loads(x[5:]) for x in (p/'stream-probe-wire.txt').read_text().splitlines() if x.startswith('data:')]
  def run(v,fs):return settlement_outage_verdict(v,200,fs,False,True,d['originalRootTask'],frames[0]['id'])
  result=run(d,frames);self.assertEqual(result['kind'],'post-admission-stream-eof-without-terminal');self.assertFalse(result['wireTerminalObserved'])
  for field,value in [('id','foreign'),('contextId','foreign'),('taskId','foreign')]:
   fs=copy.deepcopy(frames)
   if field=='id':fs[0][field]=value
   else:fs[0]['result']['statusUpdate'][field]=value
   with self.subTest(field=field),self.assertRaises(ContractFailure):run(d,fs)
  with self.assertRaises(ContractFailure):run(d,[])
  v=copy.deepcopy(d);v['pauseMarker']['sid']='foreign'
  with self.assertRaises(ContractFailure):run(v,frames)
 def actual(self):
  p=Path(__file__).resolve().parents[2]/'docs/tests/observability/evidence/r37-settlement-redis-outage-1101/pilot-passed-case.json'
  return json.loads(p.read_text(encoding='utf-8'))
 def test_recovered_chain_cannot_substitute_the_original_paused_owner(self):
  for field in ['owner','batchId','continuationId','executionId','attempt','originDigest','waitDigest']:
   d=self.actual();replacement=2 if field=='attempt' else ('f'*64 if field.endswith('Digest') else 'foreign-'+field)
   for obj in [d['hold'],d['audit']['hold']]:obj[field]=replacement
   if field in ['owner','batchId','continuationId','executionId','attempt']:d['audit']['continuation'][field]=replacement
   if field=='executionId':d['heldRoot']['corePendingData']['interruptedTools'][0]['request']['context']['executionId']=replacement
   with self.subTest(field=field),self.assertRaises(ContractFailure):settlement_store_outage_chain(d)
 def test_actual_store_outage_and_each_foreign_owner_or_missing_source(self):
  d=self.actual();self.assertTrue(settlement_store_outage_chain(d))
  for path,value in [(['redisStopped','actual_exit'],True),(['restoredBeforeRecovery','pid'],d['redisStopped']['pid']),(['rootRestoredReady','pid'],d['rootReady']['pid']),(['restoredBeforeRecovery','shadowRaw'],'{}'),(['outageStorageFailureLines'],[]),(['outageCoreAfter','root'],[]),(['recoveryBeforeBank','permit'],'{}')]:
   v=copy.deepcopy(d);obj=v
   for key in path[:-1]:obj=obj[key]
   obj[path[-1]]=value
   with self.subTest(path=path),self.assertRaises(ContractFailure):settlement_store_outage_chain(v)
 def test_activation_and_body_cannot_hide_an_extra_input_or_execution(self):
  for key,value in [('activationFailedBeforeRecovery',False),('activationFailedBeforeRecovery',1),('activationEvents',[]),('preConfirmBytes',{})]:
   v=self.actual();v[key]=value
   with self.subTest(key=key),self.assertRaises(ContractFailure):settlement_store_outage_chain(v)
  v=self.actual();v['recoveryBeforeBank']['body'].append({'event':'BODY_ENTER'})
  with self.assertRaises(ContractFailure):settlement_store_outage_chain(v)
 def test_already_failed_durable_owner_not_inferred_from_protocol_error(self):
  p=Path(__file__).resolve().parents[2]/'docs/tests/observability/evidence/r37-settlement-redis-outage-1101'
  d=json.loads((p/'pilot-failed-case.json').read_text(encoding='utf-8'));frame=json.loads((p/'pilot-failed-wire.txt').read_text(encoding='utf-8'));rid=frame['id']
  def run(x,frames=None):return settlement_outage_verdict(x,200,[frame] if frames is None else frames,False,False,d['originalRootTask'],rid)
  self.assertEqual(run(d)['kind'],'post-admission-protocol-error')
  for state in ['TASK_STATE_WORKING','TASK_STATE_INPUT_REQUIRED','TASK_STATE_COMPLETED']:
   v=copy.deepcopy(d);raw=json.loads(v['sdkAtPause'][d['originalRootTask']]);raw['task']['status']['state']=state;v['sdkAtPause'][d['originalRootTask']]=json.dumps(raw)
   with self.subTest(state=state),self.assertRaises(ContractFailure):run(v)
  v=copy.deepcopy(d);v['pauseMarker']['sid']='foreign'
  with self.assertRaises(ContractFailure):run(v)
  v=copy.deepcopy(frame);v['id']='foreign'
  with self.assertRaises(ContractFailure):run(d,[v])
  v=copy.deepcopy(frame);v['error']['code']=-32603.0
  with self.assertRaises(ContractFailure):run(d,[v])

if __name__=='__main__':unittest.main()
