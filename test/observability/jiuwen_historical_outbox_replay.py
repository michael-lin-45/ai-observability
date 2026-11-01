"""Owned historical Outbox replay driver; original databases are read only.

Uses the strict copied-requeue CLI implementation and the original background
worker. The backend is independently owned by the controlled JUnit gate.
"""
import argparse
from contextlib import closing
import copy
import hashlib
import importlib.util
import json
import os
from pathlib import Path
import sqlite3
import subprocess
import sys
import time
import uuid


class ReplayFailure(RuntimeError): pass


def require(value, code):
    if not value: raise ReplayFailure(code)


def sha(data): return hashlib.sha256(data).hexdigest()


def encoded(value): return json.dumps(value, ensure_ascii=False, sort_keys=True, separators=(',', ':'), allow_nan=False).encode('utf-8')


def create_json(path, value):
    with path.open('xb') as output:
        output.write(encoded(value)); output.flush(); os.fsync(output.fileno())


def inventory(state, expected_rows=64, expected_sequences=33, expected_dead=14):
    rows = state['session_event_outbox']
    require(len(rows) == expected_rows and len(state['session_event_sequence']) == expected_sequences, 'INVENTORY_CARDINALITY')
    require(len({r['event_id'] for r in rows}) == len(rows), 'DUPLICATE_EVENT_ID')
    require(all(r['status'] in {'SENT', 'DEAD'} for r in rows), 'UNEXPECTED_RUNNABLE_SOURCE')
    entries = []
    for r in rows:
        if r['status'] != 'DEAD': continue
        p = json.loads(r['event_json'])
        require(p['event_id'] == r['event_id'] and p['session_id'] == r['session_id']
                and type(p['sequence']) is int and p['sequence'] == r['sequence_no'], 'ENVELOPE_IDENTITY')
        require(r['last_error'] == 'UNSUPPORTED_SCHEMA' and r['attempt'] == 1
                and r['next_attempt_at'] == 0 and r['lease_until'] == 0, 'HISTORICAL_LIFECYCLE')
        entries.append(dict(producer=p['producer'], sessionId=p['session_id'], turnId=p['turn_id'],
                            sequence=p['sequence'], eventId=p['event_id'], payloadSha256=sha(r['event_json'].encode('utf-8')),
                            expectedStatus='DEAD', expectedReason=r['last_error'], oldAttempt=r['attempt'],
                            oldCreatedAt=r['created_at'], oldNextAttemptAt=r['next_attempt_at'], oldLeaseUntil=r['lease_until']))
    require(len(entries) == expected_dead, 'DEAD_CARDINALITY')
    require(len({(r['producer'],r['sessionId'],r['sequence']) for r in entries}) == len(entries), 'DUPLICATE_SEQUENCE_IDENTITY')
    require(len({(r['producer'],r['sessionId'],r['turnId']) for r in entries}) == len(entries), 'DUPLICATE_TURN_IDENTITY')
    return sorted(entries, key=lambda r:(r['producer'],r['sessionId'],r['sequence']))


def assert_only_runnable(state, event):
    runnable = [r for r in state['session_event_outbox'] if r['status'] in {'PENDING','IN_FLIGHT'}]
    require(len(runnable) == 1 and runnable[0]['event_id'] == event and runnable[0]['status'] == 'PENDING', 'NON_APPROVED_RUNNABLE')


def assert_delivery_delta(before, after, event, old_attempt, status):
    expected = copy.deepcopy(before)
    matches = [r for r in expected['session_event_outbox'] if r['event_id'] == event]
    require(len(matches) == 1, 'DELIVERY_TARGET_CARDINALITY')
    # Lifecycle times are checked separately against the actual worker receipt.
    actual = [r for r in after['session_event_outbox'] if r['event_id'] == event]
    require(len(actual) == 1, 'DELIVERY_RESULT_CARDINALITY')
    r = actual[0]
    require(r['status'] == status and r['attempt'] == old_attempt + 1 and r['lease_until'] == 0, 'DELIVERY_NOT_CONFIRMED')
    require((status == 'SENT' and r['last_error'] is None) or (status == 'DEAD' and r['last_error'] == 'HTTP_409'), 'DELIVERY_REASON')
    for key in ['status','attempt','next_attempt_at','lease_until','last_error']: matches[0][key] = r[key]
    expected['session_event_outbox'].sort(key=lambda row: row['event_id'])
    actual_state=copy.deepcopy(after)
    actual_state['session_event_outbox'].sort(key=lambda row: row['event_id'])
    require(expected == actual_state, 'NON_APPROVED_DATABASE_MUTATION')


def validate_control(value, nonce, sequence):
    require(set(value) == {'version','nonce','sequence','command'} and value['version'] == 'historical-outbox-control/v1'
            and value['nonce'] == nonce and type(value['sequence']) is int and value['sequence'] == sequence
            and value['command'] in {'SNAPSHOT','FINISH'}, 'CONTROL_BINDING')


def with_config(path, content, invoke):
    created=False
    try:
        with path.open('xb') as output:
            created=True
            output.write(content);output.flush();os.fsync(output.fileno())
        return invoke()
    finally:
        if created:path.unlink(missing_ok=True)


def assert_http(sql, ready, event, count, status, code, ingest_status, reason=''):
    from urllib.parse import urlparse
    require(len(sql['http'])==count,'HTTP_CALL_CARDINALITY')
    response=sql['http'][-1]
    require(response['backendPid']==ready['backendPid'] and response['localAddress']=='127.0.0.1'
            and response['localPort']==urlparse(ready['endpoint']).port and response['appliedFault']=='NONE'
            and response['idempotencyKey']==ready['producer']+':'+event,'HTTP_OWNED_BINDING')
    for row in [response,response['wire']]:
        require(row['httpStatus']==status and row['code']==code and row['eventId']==event
                and row['ingestStatus']==ingest_status and row['reason']==reason,'HTTP_EXACT_OUTCOME')
    require(response['wire']['jsonValid'] and response['wire']['body']==response['backendBody']
            and response['wire']['bodySha256']==response['backendBodySha256']
            and sha(response['wire']['body'].encode('utf-8'))==response['backendBodySha256'],'HTTP_WIRE_UNMODIFIED')


def load_module(path, name):
    spec = importlib.util.spec_from_file_location(name, path)
    module = importlib.util.module_from_spec(spec); spec.loader.exec_module(module); return module


class Driver:
    def __init__(self, args):
        self.args = args; self.root = args.repository.resolve(strict=True)
        self.control = args.control.resolve(strict=True); self.run = args.run.resolve()
        self.run.mkdir(exist_ok=False); self.children = []; self.counter = 0; self.control_sequence = 0
        self.requeue = load_module(self.root/'scripts/observability/requeue-jiuwen-outbox-copy.py','strict_historical_requeue')
        self.backup = load_module(self.root/'scripts/observability/backup-jiuwen-outbox.py','historical_backup')
        self.cp_bytes = args.classpath.read_bytes(); self.cp_manifest = json.loads(self.cp_bytes)
        require(self.cp_manifest['version'] == 'session-outbox-worker-classpath/v1', 'WORKER_CP_VERSION')
        self.cp = os.pathsep.join(x['path'] for x in self.cp_manifest['classpath'])
        for x in self.cp_manifest['classpath']: require(sha(Path(x['path']).read_bytes()) == x['sha256'], 'ARTIFACT_SHA')
        self.ready = self.wait_json(self.control/'ready.json', self.control/'ready.signal', 120)
        require(self.ready['version'] == 'historical-outbox-server/v1', 'SERVER_VERSION')
        self.secret = self.control/'access.properties'
        self.token = self.secret.read_text(encoding='utf-8').strip()
        self.compiled = self.run/'carrier-classes'; self.compiled.mkdir()
        self.env = {k:v for k,v in os.environ.items() if k.upper() not in {'JAVA_TOOL_OPTIONS','JDK_JAVA_OPTIONS','_JAVA_OPTIONS','CLASSPATH'}}
        # Observe actual PIDs/exits without changing the strict wrapper's arguments,
        # environment, return values or validation. No fake child is substituted.
        original_popen = subprocess.Popen; owner = self
        class ObservedPopen(original_popen):
            def __init__(self, *a, **kw):
                super().__init__(*a, **kw); owner.children.append(self)
        self.original_popen = original_popen; self.observed_popen = ObservedPopen

    def wait_json(self, path, signal, seconds):
        deadline = time.monotonic()+seconds
        while not signal.exists():
            if (self.control/'server-failed.json').exists(): raise ReplayFailure('SERVER_FAILED')
            require(time.monotonic()<deadline, 'CONTROL_TIMEOUT')
            time.sleep(.05)
        raw=path.read_bytes(); value=json.loads(raw)
        require(signal.read_bytes()==b'', 'NONEMPTY_SIGNAL')
        return value

    def request(self, command):
        self.control_sequence += 1; n=self.control_sequence
        request=dict(version='historical-outbox-control/v1',nonce=self.ready['nonce'],sequence=n,command=command)
        validate_control(request,self.ready['nonce'],n)
        create_json(self.control/f'request-{n}.json',request); (self.control/f'request-{n}.signal').touch(exist_ok=False)
        result=self.wait_json(self.control/f'response-{n}.json',self.control/f'response-{n}.signal',60)
        require(result['nonce']==self.ready['nonce'] and result['sequence']==n, 'RESPONSE_BINDING')
        return result

    def process(self, command, label, seconds=60):
        with (self.run/(label+'.log')).open('xb') as log:
            p=self.observed_popen(command,stdout=log,stderr=subprocess.STDOUT,env=self.env)
            try: code=p.wait(timeout=seconds)
            finally:
                if p.poll() is None: p.kill();p.wait(timeout=10)
        require(code==0,'ACTUAL_CHILD_EXIT_NONZERO:'+label)
        return p

    def carrier(self, mode, db, **extra):
        self.counter += 1; stem=f'carrier-{self.counter:03d}'
        config=db.parent/(stem+'.properties');receipt=db.parent/(stem+'.json')
        props=dict(ownedRoot=db.parent.as_posix(),database=db.as_posix(),receipt=receipt.as_posix(),mode=mode,
                   classpathManifest=self.args.classpath.resolve().as_posix(),classpathManifestSha256=sha(self.cp_bytes),
                   endpoint=self.ready['endpoint'],token=self.token,producer=self.ready['producer'])
        props.update(extra)
        require(all('\n' not in str(v) and '\r' not in str(v) and '\\' not in str(v) for v in props.values()),'PROPERTIES_ENCODING')
        content=''.join(k+'='+str(v)+'\n' for k,v in props.items()).encode('ascii')
        def invoke():
            p=self.process([str(self.args.java),'-cp',str(self.compiled)+os.pathsep+self.cp,'SessionOutboxWorkerCarrier',str(config)],stem)
            value=json.loads(receipt.read_bytes());require(value['pid']==p.pid and value['mode']==mode,'WORKER_PID_MODE')
            return value
        return with_config(config,content,invoke)

    def snapshot(self, db): return self.requeue._snapshot(db)

    def copy_requeue(self, source, entry, name):
        with closing(sqlite3.connect(source.as_uri()+'?mode=ro',uri=True)) as db:
            tables=self.backup.table_evidence(db)
        item=dict(entry,nowMs=time.time_ns()//1_000_000)
        plan=dict(version='outbox-copy-requeue-plan/v1',entry=item,sourceDatabase=str(source),sourceTablesSha256=self.requeue._sha(self.requeue._encoded(tables)))
        path=self.run/(name+'-plan.json');create_json(path,plan)
        dest=self.run/name
        # Call the real CLI entrypoint in-process: its own subprocess.run still
        # launches the actual Java CLI as our directly owned child.
        subprocess.Popen=self.observed_popen
        try:
            code=self.requeue.main(['--plan',str(path),'--plan-sha256',sha(path.read_bytes()),
                    '--classpath-manifest',str(self.requeue_cp),'--classpath-manifest-sha256',sha(self.requeue_cp.read_bytes()),
                    '--run-directory',str(dest),'--java',str(self.args.java)])
        finally: subprocess.Popen=self.original_popen
        require(code==0,'STRICT_REQUEUE_NOT_COMPLETE')
        receipt=json.loads((dest/'receipt.json').read_bytes())
        require(receipt['status']=='COPY_REQUEUED' and receipt['workerAck']=='NOT_RUN' and receipt['childExit']==0,'REQUEUE_RECEIPT')
        db=dest/'work/root-outbox.db';require(db.is_file(),'WORK_DATABASE')
        before=self.snapshot(db);assert_only_runnable(before,item['eventId'])
        plan_copy=db.parent/'approved-plan.json';create_json(plan_copy,plan)
        result=self.carrier('send-approved-entry',db,eventId=item['eventId'],expectedStatus='SENT',
                            approvedPlan=plan_copy.as_posix(),approvedPlanSha256=sha(plan_copy.read_bytes()))
        after=self.snapshot(db);assert_delivery_delta(before,after,item['eventId'],item['oldAttempt'],'SENT')
        require(result['snapshot']['rows']==sorted(after['session_event_outbox'],key=lambda r:r['event_id']),'INDEPENDENT_SQLITE_READER')
        require(len(result['calls'])==1 and result['calls'][0]['acknowledgedEventId']==item['eventId'],'REAL_ACK_ID')
        return db,result

    def run_all(self):
        original=self.args.source.resolve(strict=True)
        self.source_image=self.requeue._database_image(original); original_state=self.snapshot(original)
        entries=inventory(original_state);require(entries==self.ready['entries'],'FROZEN_CASE_INVENTORY');create_json(self.run/'inventory.json',dict(version='historical-outbox-inventory/v1',provenance='R37-v2-current-readback; R35-A01-original-NOT_FOUND',entries=entries))
        approved=json.loads(self.args.seal_manifest.read_bytes())
        require(approved['version']==2,'V2_SEAL_REQUIRED')
        with closing(sqlite3.connect(original.as_uri()+'?mode=ro',uri=True)) as db:
            require(self.backup.table_evidence(db)==approved['tables'],'R37_FULL_SEAL_MISMATCH')
        require({e['producer'] for e in entries}=={self.ready['producer']},'REGISTERED_ORIGINAL_PRODUCER')
        self.requeue_cp=self.run/'requeue-classpath.json'
        cp=dict(version='outbox-requeue-classpath/v1',classpath=self.cp_manifest['classpath'],
                commandClassSha256='a889a91dd860b2bffdfb290bcd2c361c53f7a5d5ed86af921c8597a12e35878a',
                maintenanceClassSha256='4ae05c1b9239801a6ba8f4a307766d5e60e0fcf126582b75ba4e54e24bf99ee5')
        create_json(self.requeue_cp,cp)
        argfile=self.run/'javac.args'
        argfile.write_text('\n'.join('"'+x.replace('\\','/')+'"' for x in ['-encoding','UTF-8','-cp',self.cp,'-d',str(self.compiled),str(self.root/'test/observability/fixtures/SessionOutboxWorkerCarrier.java')]),encoding='utf-8')
        self.process([str(self.args.javac),'@'+str(argfile)],'compile')
        source=original; legs=[]; first_preimage=None
        for i,entry in enumerate(entries,1):
            db,result=self.copy_requeue(source,entry,f'entry-{i:02d}')
            if first_preimage is None:first_preimage=self.run/'entry-01/before/root-outbox.db'
            sql=self.request('SNAPSHOT');assert_platform_event(sql,entry,original_state)
            assert_http(sql,self.ready,entry['eventId'],i,202,'SESSION_EVENT_ACCEPTED','ACCEPTED')
            require(result['calls'][0]['disposition']=='ACCEPTED','ACTUAL_ACCEPTED_REQUIRED')
            legs.append(dict(entry=entry,workerPid=result['pid'],workerExit=0,disposition='ACCEPTED',database=str(db)))
            source=db;create_json(self.run/f'leg-{i:02d}.json',dict(leg=legs[-1],platform=sql))
        committed=self.request('SNAPSHOT')
        require(len(committed['facts'])==14 and len(committed['turns'])==14 and len(committed['sessions'])==6,'FINAL_PLATFORM_CARDINALITY')
        for entry in entries:assert_platform_event(committed,entry,original_state)
        dup_db,dup=self.copy_requeue(first_preimage,entries[0],'duplicate')
        require(dup['calls'][0]['disposition']=='DUPLICATE','ACTUAL_DUPLICATE_REQUIRED')
        duplicate_sql=self.request('SNAPSHOT');require(duplicate_sql['wholePlatform']==committed['wholePlatform'],'DUP_MUTATED_PLATFORM')
        assert_http(duplicate_sql,self.ready,entries[0]['eventId'],15,200,'SESSION_EVENT_DUPLICATE','DUPLICATE')
        create_json(self.run/'duplicate-result.json',dict(worker=dup,platform=duplicate_sql))
        # Synthetic negative only; historical envelopes are never mutated.
        synthetic=self.run/'synthetic';synthetic.mkdir();seed=synthetic/'seed.db'
        self.carrier('prepare11',seed,session='a14-negative-'+uuid.uuid4().hex)
        seed_state=self.snapshot(seed);sid=seed_state['session_event_outbox'][0]['event_id']
        self.backup.seal(seed,synthetic/'accepted');accepted=synthetic/'accepted/root-outbox.db'
        self.carrier('send',accepted,eventId=sid,expectedStatus='SENT')
        negative_before=self.request('SNAPSHOT')
        assert_http(negative_before,self.ready,sid,16,202,'SESSION_EVENT_ACCEPTED','ACCEPTED')
        self.backup.seal(seed,synthetic/'conflict');conflict=synthetic/'conflict/root-outbox.db'
        with closing(sqlite3.connect(conflict)) as db:
            raw=db.execute('SELECT event_json FROM session_event_outbox').fetchone()[0];body=json.loads(raw)
            from datetime import datetime,timedelta,timezone
            occurred=datetime.fromisoformat(body['occurred_at'].replace('Z','+00:00'))-timedelta(seconds=1)
            body['occurred_at']=occurred.astimezone(timezone.utc).isoformat().replace('+00:00','Z')
            db.execute('UPDATE session_event_outbox SET event_json=?',(json.dumps(body,ensure_ascii=False,separators=(',',':')),));db.commit()
        conflict_before=self.snapshot(conflict)
        negative=self.carrier('send',conflict,eventId=sid,expectedStatus='DEAD')
        assert_delivery_delta(conflict_before,self.snapshot(conflict),sid,0,'DEAD')
        negative_after=self.request('SNAPSHOT');require(negative_after['wholePlatform']==negative_before['wholePlatform'],'CONTENT_CONFLICT_MUTATED_PLATFORM')
        assert_http(negative_after,self.ready,sid,17,409,'SESSION_EVENT_CONFLICT','REJECTED','EVENT_CONTENT_CONFLICT')
        create_json(self.run/'content-conflict.json',dict(worker=negative,platform=negative_after))
        final=self.snapshot(source);require(all(r['status']=='SENT' for r in final['session_event_outbox']),'COPIED_CHAIN_NOT_DRAINED')
        require(self.snapshot(original)==original_state and self.requeue._database_image(original)==self.source_image,'ORIGINAL_CHANGED')
        create_json(self.run/'delivery-intermediate.json',dict(completed=False,deliveryChecksPassed=True,legs=legs,historicalDelivered=14,originalSentNotReplayed=50,
                    originalImage=self.source_image,originalUnchanged=True,finalCopy=str(source),finalCopyStatusCounts={'SENT':64},
                    finalPlatform=negative_after,scope='copied schema14 only; original two500 OPEN'))
        return self.request('FINISH')

    def close(self):
        failed=[]
        for p in self.children:
            forced=p.poll() is None
            if forced:p.kill()
            try:p.wait(timeout=10)
            except subprocess.TimeoutExpired:failed.append(p.pid)
        create_json(self.run/'processes.json',[dict(pid=p.pid,actualExit=p.returncode) for p in self.children])
        self.token=None
        require(not failed and all(p.returncode==0 for p in self.children),'OWNED_CHILD_NOT_NATURAL_ZERO')


def assert_platform_event(sql, entry, original):
    payload=json.loads(next(r for r in original['session_event_outbox'] if r['event_id']==entry['eventId'])['event_json'])
    facts=[r for r in sql['facts'] if r['event_id']==entry['eventId']]
    require(len(facts)==1,'FACT_NOT_UNIQUE');fact=facts[0]
    for column,key in [('producer','producer'),('session_id','sessionId'),('turn_id','turnId'),('sequence_no','sequence')]:
        require(fact[column]==entry[key],'FACT_IDENTITY')
    require(json.loads(fact['safe_projection_json'])==payload['safe_projection'],'FACT_PROJECTION')
    require(fact['event_type']==payload['event_type'] and fact['status']==payload['status'],'FACT_EVENT_TYPE_STATUS')
    turns=[r for r in sql['turns'] if r['turn_id']==entry['turnId'] and r['session_id']==entry['sessionId']]
    expected={'TURN_WAITING_USER':'waiting_user','TURN_FAILED':'failed','TURN_COMPLETED':'completed'}[payload['event_type']]
    require(len(turns)==1 and turns[0]['status']==expected and turns[0]['sequence_no']==entry['sequence'],'MATERIALIZED_TURN')
    inbox=[r for r in sql['inbox'] if r['event_id']==entry['eventId']]
    require(len(inbox)==1 and inbox[0]['status']=='PROCESSED' and inbox[0]['sequence_no']==entry['sequence'],'INBOX_NOT_PROCESSED')
    sessions=[r for r in sql['sessions'] if r['session_id']==entry['sessionId']]
    require(len(sessions)==1,'SESSION_CARDINALITY')
    for row in [fact,turns[0],inbox[0],sessions[0]]:
        require(row['system_key']==sql['system'] and row['producer']==entry['producer']
                and row['session_id']==entry['sessionId'],'MATERIALIZED_OWNED_IDENTITY')


def main():
    p=argparse.ArgumentParser(description=__doc__)
    for name in ['repository','control','run','source','seal-manifest','classpath','java','javac']:p.add_argument('--'+name,required=True,type=Path)
    args=p.parse_args();driver=None;complete=False
    try:
        driver=Driver(args);driver.run_all();complete=True
    finally:
        if driver is not None:
            if not complete:
                try: driver.request('FINISH')
                except Exception: pass
            driver.close()
    require(complete,'DRIVER_INCOMPLETE')
    final=json.loads((driver.run/'delivery-intermediate.json').read_bytes());final['completed']=True
    final['finishAndChildrenValidated']=True;create_json(driver.run/'final.json',final)
    print('HISTORICAL_OUTBOX_REPLAY_COMPLETE');return 0


if __name__=='__main__': raise SystemExit(main())
