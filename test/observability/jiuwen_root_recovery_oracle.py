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
  and entry['toolCall']==d['before']['corePendingData']['interruptedTools'][0]['toolCall'] and d['heldRoot']['rootOriginalWait']==d['before']['rootOriginalWait'],'RECOVERY_ORACLE_CORE_OWNER')
 require(a['receipt']==d['receipt'] and d['receipt']['event_id']==d['failedEvents'][1]['event_id'] and type(d['receipt']['sequence']) is int and d['receipt']['sequence']==2,'RECOVERY_ORACLE_FAILED_RECEIPT')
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
def event_prefixes(d,rows):
 require(type(rows) is list and len(rows)==3,'RECOVERY_ORACLE_THREE_ROWS')
 frozen={};events=[]
 for index,row in enumerate(rows,1):
  require(type(row['event_json']) is str and type(row['sequence_no']) is int and row['sequence_no']==index and row['session_id']==d['sid'],'RECOVERY_ORACLE_ROW_OWNER')
  event=json.loads(row['event_json']);require(event['session_id']==row['session_id'] and type(event['sequence']) is int and event['sequence']==index and event['event_id']==row['event_id'] and event['event_id'] not in frozen,'RECOVERY_ORACLE_EVENT_ROW_BINDING')
  frozen[event['event_id']]={'sequence':index,'sha256':sha(row['event_json'].encode('utf-8'))};events.append(event)
 require(events==d['finalEvents'] and d['failedEvents']==events[:2],'RECOVERY_ORACLE_EVENT_VALUES')
 require(d['waitingBytes']==dict(list(frozen.items())[:1]) and d['failureBytes']==dict(list(frozen.items())[:2]) and d['finalBytes']==frozen,'RECOVERY_ORACLE_RAW_PREFIX')
 return True

@strict
def validate_case_on_disk(folder,mode,db_relative='root/outbox.db'):
 require(mode in ['m19','m20','m21'] and db_relative in ['root/outbox.db','outbox.db'],'RECOVERY_ORACLE_MODE')
 folder=Path(folder);file=folder/'summary.json';original=file.read_bytes();d=json.loads(original)
 require(d['complete'] is True and d['cleanupErrors']==[],'RECOVERY_ORACLE_INCOMPLETE')
 if mode in ['m19','m20']:identity_chain(d)
 if mode=='m20':network_release(d)
 expected=['TURN_WAITING_USER','TURN_FAILED','TURN_FAILED' if mode=='m21' else 'TURN_COMPLETED']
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
  event_prefixes(d,rows)
 require(bundle()==before and file.read_bytes()==original,'RECOVERY_ORACLE_SOURCE_MUTATED')
 return {'mode':mode,'case':d['case'],'facts':len(rows),'rawPrefixesUnchanged':True,'sourceBundleSha256':before,'summarySha256':sha(original)}


if __name__=='__main__':
 import argparse
 parser=argparse.ArgumentParser(description=__doc__);parser.add_argument('--case-folder',type=Path,required=True);parser.add_argument('--mode',choices=['m19','m20','m21'],required=True);parser.add_argument('--db-relative',choices=['root/outbox.db','outbox.db'],default='root/outbox.db')
 args=parser.parse_args();print(json.dumps(validate_case_on_disk(args.case_folder,args.mode,args.db_relative),ensure_ascii=False))
