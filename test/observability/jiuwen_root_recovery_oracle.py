"""Strict post-run checks for frozen Root recovery identities, network chronology and raw durable facts."""
import functools
from contextlib import closing
import hashlib
import json
from pathlib import Path
import shutil
import sqlite3
import tempfile

from jiuwen_restricted_recovery import require,ContractFailure

def strict(fn):
 @functools.wraps(fn)
 def run(*args,**kwargs):
  try:return fn(*args,**kwargs)
  except (KeyError,IndexError,TypeError,AttributeError,ValueError) as error:raise ContractFailure('RECOVERY_ORACLE_MISSING_OR_WRONG_TYPE') from error
 return run

def sha(raw):return hashlib.sha256(raw).hexdigest()
def hex64(value):return type(value) is str and len(value)==64 and all(x in "0123456789abcdef" for x in value)

def same_json(left,right):
 """JSON equality with exact scalar types; Python bool/int/float equality is insufficient."""
 if type(left) is not type(right):return False
 if type(left) is dict:
  return all(type(k) is str for k in left) and all(type(k) is str for k in right) and left.keys()==right.keys() and all(same_json(v,right[k]) for k,v in left.items())
 if type(left) is list:return len(left)==len(right) and all(same_json(a,b) for a,b in zip(left,right))
 return type(left) in [str,int,float,bool,type(None)] and left==right

@strict
def paused_identity(d):
 marker=d['pauseMarker'];snapshot=d['pauseSnapshot'];point=d['settlementPoint'];sid=d['sid'];task=d['originalRootTask']
 require(point in ['before-append','after-append'] and marker['point']==point==snapshot['point']
  and marker['role']=='root' and marker['event']=='ROOT_SETTLEMENT_PAUSED'
  and type(marker['pid']) is int and marker['pid']>0 and type(d['rootReady']['pid']) is int and marker['pid']==d['rootReady']['pid']
  and type(sid) is str and bool(sid) and marker['sid']==sid and type(task) is str and bool(task) and marker['originalRootTask']==task,'RECOVERY_ORACLE_PAUSE_OWNER')
 require(snapshot['arrived'] is True and snapshot['released'] is False and snapshot['aborted'] is False
  and same_json(snapshot['proof'],marker),'RECOVERY_ORACLE_PAUSE_MARKER')
 raw=json.loads(d['pauseBeforeCallback']['shadowRaw'])['task'];m=raw['metadata'];h=m['_restricted_recovery_hold'];c=m['_core_resume_continuation'];claim=m['_core_resume_claim'];b=m['_remote_batch']
 require(raw['id']=='shadow:intent-bank-router:'+task and raw['contextId']==sid and raw['status']['state']=='TASK_STATE_INPUT_REQUIRED'
  and h['phase']=='HELD' and h['preparedObserved'] is False and c['state']=='EXECUTED_SETTLEMENT_PENDING'
  and '_root_input_settlement_receipt' not in m,'RECOVERY_ORACLE_PAUSE_PHASE')
 for key in ['owner','batchId','continuationId','executionId']:
  require(type(h[key]) is str and bool(h[key]) and h[key]==c[key]==marker['hold'][key],'RECOVERY_ORACLE_PAUSE_'+key)
 require(type(h['attempt']) is int and h['attempt']>0 and type(c['attempt']) is int and type(claim['attempt']) is int
  and type(marker['hold']['attempt']) is int and h['attempt']==c['attempt']==claim['attempt']==marker['hold']['attempt'],'RECOVERY_ORACLE_PAUSE_ATTEMPT')
 require(claim['token']==h['owner'] and claim['batchId']==h['batchId']==b['batchId'] and claim['continuationId']==h['continuationId']
  and b['parentTaskId']==task and same_json(h,marker['hold']),'RECOVERY_ORACLE_PAUSE_CLAIM')
 for key in ['originDigest','waitDigest']:
  require(hex64(h[key]) and h[key]==marker['hold'][key],'RECOVERY_ORACLE_PAUSE_'+key)
 require(h['waitDigest']==b['recoveryWait']['digest'] and same_json(b['recoveryOrigin'],marker['origin']) and same_json(marker['origin'],d['origin'])
  and same_json(b['recoveryOrigin'],d['before']['shadow']['metadata']['_remote_batch']['recoveryOrigin'])
  and b['recoveryOrigin']['anchor']['batchId']==h['batchId'],'RECOVERY_ORACLE_PAUSE_ORIGIN')
 original=d['before']['rootOriginalWait'];owner=marker['coreOwner']
 for key in ['systemKey','conversationId','parentTaskId','producer','turnId','toolCallId','argumentDigest']:
  require(type(owner[key]) is str and bool(owner[key]) and owner[key]==original[key],'RECOVERY_ORACLE_PAUSE_CORE_'+key)
 entry=d['pausedRoot']['corePendingData']['interruptedTools'][0];ctx=entry['request']['context']
 require(d['pausedRoot']['corePending'] is True and ctx['_interrupt_kind']=='remote_failure_hold'
  and ctx['executionId']==h['executionId']==marker['executionId'] and same_json(d['pausedRoot']['rootOriginalWait'],original)
  and same_json(entry['toolCall'],d['before']['corePendingData']['interruptedTools'][0]['toolCall']),'RECOVERY_ORACLE_PAUSE_CORE_HOLD')
 frozen=m['_root_input_settlement']['frozen'];events=d['pauseBeforeCallback']['events']
 require(hex64(marker['snapshotDigest']) and hex64(marker['frozenEventId']) and marker['frozenEventId']==frozen['event_id']
  and frozen['event_type']=='TURN_FAILED' and frozen['status']=='FAILED','RECOVERY_ORACLE_PAUSE_FROZEN')
 require(type(events) is dict and len(events)==(1 if point=='before-append' else 2),'RECOVERY_ORACLE_PAUSE_FACT_COUNT')
 for value in events.values():
  require(type(value['sequence']) is int and value['sequence']>0 and hex64(value['sha256']),'RECOVERY_ORACLE_PAUSE_FACT_TYPE')
 if point=='before-append':require('durableReceipt' not in marker and marker['frozenEventId'] not in events,'RECOVERY_ORACLE_PAUSE_PREAPPEND')
 else:
  receipt=marker['durableReceipt'];require(type(receipt['sequence']) is int and receipt['sequence']==2 and receipt['eventId']==marker['frozenEventId']
   and events[marker['frozenEventId']]['sequence']==2,'RECOVERY_ORACLE_PAUSE_APPEND_RECEIPT')
 return True

@strict
def identity_chain(d):
 h=d['hold'];a=d['audit'];c=a['continuation'];old=a['hold'];entry=d['heldRoot']['corePendingData']['interruptedTools'][0]
 require(h['phase']=='REARMED' and h['preparedObserved'] is True and old['phase']=='HELD' and old['preparedObserved'] is False and c['state']=='COMPLETED','RECOVERY_ORACLE_HOLD_PHASE')
 for key in ['owner','batchId','continuationId','executionId']:
  require(type(h[key]) is str and bool(h[key]) and h[key]==old[key]==c[key],'RECOVERY_ORACLE_HOLD_'+key)
 require(type(h['attempt']) is int and h['attempt']>0 and type(old['attempt']) is int and type(c['attempt']) is int and h['attempt']==old['attempt']==c['attempt'],'RECOVERY_ORACLE_ATTEMPT')
 for key in ['originDigest','waitDigest']:
  value=h[key];require(type(value) is str and len(value)==64 and all(x in '0123456789abcdef' for x in value) and value==old[key],'RECOVERY_ORACLE_DIGEST_'+key)
 require(entry['request']['context']['_interrupt_kind']=='remote_failure_hold' and entry['request']['context']['executionId']==h['executionId']
  and same_json(entry['toolCall'],d['before']['corePendingData']['interruptedTools'][0]['toolCall']) and same_json(d['heldRoot']['rootOriginalWait'],d['before']['rootOriginalWait']),'RECOVERY_ORACLE_CORE_OWNER')
 require(same_json(a['receipt'],d['receipt']) and d['receipt']['event_id']==d['failedEvents'][1]['event_id'] and type(d['receipt']['sequence']) is int and d['receipt']['sequence']==2,'RECOVERY_ORACLE_FAILED_RECEIPT')
 return True

@strict
def adjudication_chain(d):
 h=d['hold'];m=d['heldShadow']['metadata'];c=m['_core_resume_continuation'];claim=m['_core_resume_claim'];r=d['receipt']
 require(h['phase']=='ADJUDICATION' and h['preparedObserved'] is False and d['audit'] is None and c['state']=='EXECUTED_SETTLEMENT_PENDING'
  and same_json(m['_restricted_recovery_hold'],h) and same_json(m['_root_input_settlement_receipt'],r),'RECOVERY_ORACLE_ADJUDICATION_PHASE')
 for field in ['owner','batchId','continuationId','executionId']:
  require(type(h[field]) is str and bool(h[field]) and h[field]==c[field],'RECOVERY_ORACLE_ADJUDICATION_'+field)
 require(type(h['attempt']) is int and h['attempt']>0 and type(c['attempt']) is int and type(claim['attempt']) is int
  and h['attempt']==c['attempt']==claim['attempt'] and claim['token']==h['owner'] and claim['batchId']==h['batchId']
  and claim['continuationId']==h['continuationId'],'RECOVERY_ORACLE_ADJUDICATION_CLAIM')
 entry=d['heldRoot']['corePendingData']['interruptedTools'][0]
 require(d['heldRoot']['corePending'] is True and same_json(d['heldRoot']['rootOriginalWait'],d['before']['rootOriginalWait'])
  and same_json(entry['toolCall'],d['before']['corePendingData']['interruptedTools'][0]['toolCall'])
  and entry['request']['context']['executionId']==h['executionId'] and entry['request']['context']['_interrupt_kind']=='remote_failure_hold','RECOVERY_ORACLE_ADJUDICATION_CORE')
 require(type(r['sequence']) is int and r['sequence']==2 and r['event_id']==d['failedEvents'][1]['event_id'] and hex64(r['snapshot_digest']),'RECOVERY_ORACLE_ADJUDICATION_RECEIPT')
 return True

@strict
def settlement_store_outage_chain(d):
 identity_chain(d);paused_identity(d)
 for field in ['owner','batchId','continuationId','executionId','attempt','originDigest','waitDigest']:
  require(same_json(d['hold'][field],d['pauseMarker']['hold'][field]),'RECOVERY_ORACLE_STORE_ORIGINAL_'+field)
 old=d['redisStopped'];restored=d['restoredBeforeRecovery'];new_root=d['rootRestoredReady'];view=d['recoveryBeforeBank']
 require(type(old['pid']) is int and old['pid']>0 and type(old['actual_exit']) is int
  and type(restored['pid']) is int and restored['pid']>0 and restored['pid']!=old['pid']
  and type(new_root['pid']) is int and new_root['pid']>0 and new_root['pid']!=d['rootReady']['pid'],'RECOVERY_ORACLE_STORE_PROCESS')
 require(restored['shadowRaw']==d['pauseAfterCallback']['shadowRaw'] and restored['permit']==view['permit']==d['permitBefore']
  and same_json(restored['sdk'],d['sdkAtPause']),'RECOVERY_ORACLE_STORE_AOF_OWNER')
 require(same_json(d['outageCoreBefore'],d['outageCoreAfter']) and same_json(d['outageCoreBefore'],d['coreHeld'])
  and same_json(d['outageCoreBefore'],view['checkpoints']),'RECOVERY_ORACLE_STORE_CORE')
 require(type(d['outageStorageFailureLines']) is list and bool(d['outageStorageFailureLines'])
  and all(type(x) is str and 'settlement failed' in x and 'TaskPersistenceException' in x for x in d['outageStorageFailureLines']),'RECOVERY_ORACLE_STORE_ACTUAL_FAILURE')
 require(same_json(d['outageEvents'],d['failedEvents']) and same_json(d['outageBytes'],d['failureBytes']),'RECOVERY_ORACLE_STORE_LOCAL_FACTS')
 require(type(view['body']) is list and sum(x.get('event') in ['BODY_ENTER','BODY_RETURN'] for x in view['body'])==0,'RECOVERY_ORACLE_STORE_NO_AUTO_BODY')
 require(type(d['activationFailedBeforeRecovery']) is bool,'RECOVERY_ORACLE_ACTIVATION_TYPE')
 failed=d['activationFailedBeforeRecovery'];v=d['activation']['verdict'];prefix=d['preConfirmBytes']
 require(type(prefix) is dict and len(prefix)==(3 if failed else 2) and same_json(prefix,view['events']),'RECOVERY_ORACLE_ACTIVATION_PREFIX')
 if failed:
  require(v['kind']=='failed' and v['admitted'] is True and type(d['activationEvents']) is list and len(d['activationEvents'])==3
   and same_json(d['activationEvents'][:2],d['failedEvents']) and d['activationEvents'][2]['event_type']=='TURN_FAILED'
   and same_json(d['activationEvents'],d['finalEvents'][:3]),'RECOVERY_ORACLE_ACTIVATION_FAILED_FACT')
 else:
  require(v['kind']=='completed' and type(d['admissionMarkersBeforeExecution']) is list and bool(d['admissionMarkersBeforeExecution'])
   and all(x['event']=='ROOT_ADMISSION_READY' and type(x['pid']) is int and x['pid']==new_root['pid'] and x['sid']==d['sid'] and hex64(x['expectedDigest']) for x in d['admissionMarkersBeforeExecution']),'RECOVERY_ORACLE_ACTIVATION_BARRIER')
 require(len(d['finalEvents'])==(4 if failed else 3),'RECOVERY_ORACLE_ACTIVATION_FACT_COUNT')
 return True

@strict
def network_release(d):
 before=[e for e in d['networkGateAtCallback']['events'] if e['blocked']]
 after=[e for e in d['networkGate']['events'] if e['blocked']]
 require(len(before)==len(after)==1,'RECOVERY_ORACLE_ONE_GATE')
 require(d['networkGate']['closed'] is True and d['networkGate']['threadStopped'] is True and type(d['networkGate']['remainingHandlers']) is int and d['networkGate']['remainingHandlers']==0 and d['networkGate']['errors']==[],'RECOVERY_ORACLE_GATE_EXIT')
 b=before[0];a=after[0]
 require(b['blocked'] is True and a['blocked'] is True and b['method']=='POST' and b['path'] in ['/a2a','/a2a/'] and type(b['requestBytes']) is int and b['requestBytes']>0
  and b['forwarded'] is False and b['released'] is False and b['status'] is None and b['responseSha256'] is None,'RECOVERY_ORACLE_BEFORE_FORWARD')
 require(hex64(b['requestSha256']) and a['requestSha256']==b['requestSha256'] and a['method']==b['method'] and a['path']==b['path'] and a['requestBytes']==b['requestBytes']
  and a['forwarded'] is True and a['released'] is True and type(a['status']) is int and a['status']==200
  and hex64(a['responseSha256']),'RECOVERY_ORACLE_SAME_WIRE_RELEASE')
 return True

@strict
def event_prefixes(d,rows,expected_count=3):
 require(type(expected_count) is int and expected_count in [3,4] and type(rows) is list and len(rows)==expected_count,'RECOVERY_ORACLE_THREE_ROWS')
 for part,count in [('waitingBytes',1),('failureBytes',2),('finalBytes',expected_count)]:
  values=d[part];require(type(values) is dict and len(values)==count,'RECOVERY_ORACLE_PREFIX_SHAPE')
  for key,value in values.items():
   require(type(key) is str and bool(key) and type(value) is dict and set(value)=={'sequence','sha256'}
    and type(value['sequence']) is int and value['sequence']>0 and hex64(value['sha256']),'RECOVERY_ORACLE_PREFIX_TYPE')
 for part,count in [('failedEvents',2),('finalEvents',expected_count)]:
  events=d[part];require(type(events) is list and len(events)==count,'RECOVERY_ORACLE_SUMMARY_EVENT_SHAPE')
  for index,event in enumerate(events,1):
   require(type(event['sequence']) is int and event['sequence']==index,'RECOVERY_ORACLE_SUMMARY_SEQUENCE_TYPE')
 frozen={};events=[]
 for index,row in enumerate(rows,1):
  require(type(row['event_json']) is str and type(row['sequence_no']) is int and row['sequence_no']==index and row['session_id']==d['sid'],'RECOVERY_ORACLE_ROW_OWNER')
  event=json.loads(row['event_json']);require(event['session_id']==row['session_id'] and type(event['sequence']) is int and event['sequence']==index and event['event_id']==row['event_id'] and event['event_id'] not in frozen,'RECOVERY_ORACLE_EVENT_ROW_BINDING')
  frozen[event['event_id']]={'sequence':index,'sha256':sha(row['event_json'].encode('utf-8'))};events.append(event)
 require(same_json(events,d['finalEvents']) and same_json(d['failedEvents'],events[:2]),'RECOVERY_ORACLE_EVENT_VALUES')
 require(same_json(d['waitingBytes'],dict(list(frozen.items())[:1])) and same_json(d['failureBytes'],dict(list(frozen.items())[:2])) and same_json(d['finalBytes'],frozen),'RECOVERY_ORACLE_RAW_PREFIX')
 return True

@strict
def validate_case_on_disk(folder,mode,db_relative='root/outbox.db'):
 require(mode in ['m19','m20','m21','m23','m26','m27'] and db_relative in ['root/outbox.db','outbox.db'],'RECOVERY_ORACLE_MODE')
 folder=Path(folder);file=folder/'summary.json';original=file.read_bytes();d=json.loads(original)
 require(d['complete'] is True and d['cleanupErrors']==[],'RECOVERY_ORACLE_INCOMPLETE')
 if mode in ['m19','m20','m23','m27']:identity_chain(d)
 if mode in ['m23','m26','m27']:
  paused_identity(d)
  require(same_json(d['pauseBeforeCallback'],d['pauseAfterCallback']),'RECOVERY_ORACLE_PAUSE_CALLBACK_MUTATION')
  require(d['receipt']['snapshot_digest']==d['pauseMarker']['snapshotDigest'] and d['receipt']['event_id']==d['pauseMarker']['frozenEventId'],'RECOVERY_ORACLE_PAUSE_FINAL_RECEIPT')
 if mode=='m26':
  adjudication_chain(d)
  for field in ['owner','batchId','continuationId','executionId','attempt','originDigest','waitDigest']:
   require(same_json(d['hold'][field],d['pauseMarker']['hold'][field]),'RECOVERY_ORACLE_COMPLETED_PAUSE_REBOUND')
 if mode=='m20':network_release(d)
 expected_count=3
 if mode=='m27':
  settlement_store_outage_chain(d)
  require(type(d['activationFailedBeforeRecovery']) is bool,'RECOVERY_ORACLE_ACTIVATION_TYPE')
  expected_count=4 if d['activationFailedBeforeRecovery'] else 3
 expected=['TURN_WAITING_USER','TURN_FAILED']+(['TURN_FAILED'] if expected_count==4 else [])+['TURN_FAILED' if mode in ['m21','m26'] else 'TURN_COMPLETED']
 require([e['event_type'] for e in d['finalEvents']]==expected,'RECOVERY_ORACLE_TERMINALS')
 db=folder/db_relative
 def bundle():return {p.name:sha(p.read_bytes()) for p in db.parent.glob(db.name+'*') if p.is_file()}
 before=bundle();require(set(before)=={'outbox.db','outbox.db-wal','outbox.db-shm'},'RECOVERY_ORACLE_SQLITE_BUNDLE')
 with tempfile.TemporaryDirectory(prefix='jiuwen-root-oracle-') as temp:
  target=Path(temp)
  for name,value in before.items():shutil.copyfile(db.parent/name,target/name);require(sha((target/name).read_bytes())==value,'RECOVERY_ORACLE_COPY_SHA')
  with closing(sqlite3.connect((target/'outbox.db').as_uri()+'?mode=ro',uri=True)) as connection:
   connection.row_factory=sqlite3.Row;connection.execute('PRAGMA query_only=ON')
   rows=[dict(x) for x in connection.execute('SELECT event_id,session_id,sequence_no,event_json FROM session_event_outbox WHERE session_id=? ORDER BY sequence_no',(d['sid'],))]
  event_prefixes(d,rows,expected_count)
 require(bundle()==before and file.read_bytes()==original,'RECOVERY_ORACLE_SOURCE_MUTATED')
 return {'mode':mode,'case':d['case'],'facts':len(rows),'rawPrefixesUnchanged':True,'sourceBundleSha256':before,'summarySha256':sha(original)}


if __name__=='__main__':
 import argparse
 parser=argparse.ArgumentParser(description=__doc__);parser.add_argument('--case-folder',type=Path,required=True);parser.add_argument('--mode',choices=['m19','m20','m21','m23','m26','m27'],required=True);parser.add_argument('--db-relative',choices=['root/outbox.db','outbox.db'],default='root/outbox.db')
 args=parser.parse_args();print(json.dumps(validate_case_on_disk(args.case_folder,args.mode,args.db_relative),ensure_ascii=False))
