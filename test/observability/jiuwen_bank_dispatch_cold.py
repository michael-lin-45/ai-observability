"""150 C13 owned v2 cold boundaries. Only production worker/SDK sends the decision input."""
import argparse, datetime, hashlib, http.client, json, os, sys, time, uuid, zipfile
from pathlib import Path
from types import SimpleNamespace
from jiuwen_bank_sdk_durable_push import (
    DurableNode, AofRedis, Relay, ARCHIVE_V2, assert_loaded, submit_owned_decision,
    shadow, hashes, verify_dependency_source_lock,
)
from jiuwen_confirmation_joint_recovery import business_operation, free_port, outbox, request, task_state
from jiuwen_bank_sdk_callback_cancel import wait, save, journal, raw_task
from jiuwen_bank_sdk_inactive_callback import body_records
from jiuwen_money_http import redis, send, task_updates, await_events
from jiuwen_restricted_recovery import require, frozen_event_payloads, retained_event_payloads
from jiuwen_shadow_first_create import argfile

CASES=('before-dispatch','before-sdk','after-admitted','after-consume','after-body','cancel','dual-worker')


def case(args,name):
    folder=args.evidence/name;folder.mkdir();nodes=[];server=relay=None
    report=dict(case=name,status='NOT_RUN',cleanupErrors=[],startedAtUtc=datetime.datetime.now(datetime.timezone.utc).isoformat())
    started=time.monotonic();failure=None
    try:
        server=AofRedis(folder,args.redis);rp,lp=free_port(),free_port();relay=Relay(rp,folder,server.port);relay.set_mode('forward')
        sid='dispatch-cold-'+uuid.uuid4().hex[:12];report['sid']=sid
        timeout=6000 if name in ('after-consume','after-body') else 120000
        def node(role,stage):
            cwd=folder/f'{role}-{stage}-runtime';cwd.mkdir()
            n=DurableNode(folder,role,stage,lp if role=='leaf' else rp,lp,rp,relay.port,server.port,
                    args.java_args,cwd,args.java,ARCHIVE_V2,True,True,True,True,
                    dispatch_crash=name if stage==1 and name in ('before-dispatch','before-sdk','after-admitted') else None,
                    money_crash=name if stage==1 and name in ('after-consume','after-body') else None,
                    dispatch_timeout_millis=2000 if stage>1 and name in ('before-sdk','after-admitted') else timeout,
                    dual_dispatch_workers=name=='dual-worker',ready_seconds=args.node_ready_seconds)
            nodes.append(n);report[f'{role}{stage}WorkingDirectory']=str(cwd)
            ready=n.await_ready();report[f'{role}{stage}Ready']=ready
            report[f'{role}{stage}StartupSeconds']=time.monotonic()-n.started
            report[f'{role}{stage}Loaded']=assert_loaded(SimpleNamespace(repository=args.repository,evidence=args.bank,artifact=args.artifact,artifact_sha=args.artifact_sha),ready)
            if role=='root':require(ready['originalWaitProfileCount']==ready['recoveryPolicyCount']==1,'C13_REAL_ROOT_SOURCE_NOT_ACTIVE')
            return n
        leaf=node('leaf',1);root=node('root',1)
        raw,frames=send(rp,sid,'请向张三转账100元',False);(folder/'initial-wire.txt').write_text(raw,encoding='utf-8')
        task=task_updates(frames)[-1];require(task_state(task)=='input-required','C13_INITIAL_WAIT')
        rt=task['id'];lt=shadow(rp,rt)['metadata']['_remote_batch']['members'][0]['remoteTaskId']
        save(folder/'identities.json',dict(rootTask=rt,leafTask=lt));report.update(rootTask=rt,leafTask=lt)
        report['initialJournal']=journal(server.port,'intent-bank-router',rt,1)
        await_events(folder/'root/outbox.db',sid,1);original=frozen_event_payloads(folder/'root/outbox.db',sid)
        view=wait(lambda:request(f'http://127.0.0.1:{lp}/owned/state?task={lt}').get('pendingProjectionObservation',{}).get('view'),
                  'C13_ORIGINAL_PENDING_PROJECTION_MISSING',20)
        keys=redis(server.port,'KEYS','bank:money-execution:v1:*');require(len(keys)==1,'C13_ONE_MONEY_IDENTITY')
        money_key=keys[0].decode();prepared=redis(server.port,'GET',money_key)
        def row():
            keys=redis(server.port,'KEYS','bank:transfer-decision:v1:*');require(len(keys)==1,'C13_ONE_DECISION')
            return json.loads(redis(server.port,'GET',keys[0].decode()))
        def observation():return request(f'http://127.0.0.1:{rp}/owned/dispatch-decision?sid={sid}&operation={view["operationId"]}&attempt={view["attempt"]}')
        choice='CANCEL' if name=='cancel' else 'CONFIRM'
        if name=='before-dispatch':
            try:report['admissionReply']=submit_owned_decision(rp,view,choice,uuid.uuid4().hex,True)
            except (OSError, http.client.HTTPException) as lost:report['admissionReplyError']=type(lost).__name__
            require(root.process.wait(timeout=15)==83,'C13_ACCEPTED_CRASH_EXIT');root.stop();nodes.remove(root)
            committed=row();require(committed['dispatch']['phase']=='READY' and committed['dispatch']['admitted'] is None,'C13_ACCEPTED_INTENT_NOT_ATOMIC')
            report['beforeColdDecision']=committed;root=node('root',2)
            replay=submit_owned_decision(rp,dict(view,projectionVersion=2),choice,uuid.uuid4().hex,True)
            require(replay['status']==200 and replay['payload']['replayed'] is True and replay['payload']['receipt']['receiptId']==committed['receiptId'],'C13_COLD_REPLAY_LOST_RECEIPT')
        else:
            admission=submit_owned_decision(rp,view,choice,uuid.uuid4().hex,True);report['admission']=admission
            require(admission['status']==200 and admission['payload']['replayed'] is False,'C13_ADMISSION_FAILED')
            report['beforeColdDecision']=row()
        require(redis(server.port,'GET',money_key)==prepared,'C13_ADMISSION_CONSUMED_MONEY')
        try:report['started']=request(f'http://127.0.0.1:{rp}/owned/start-dispatch',{})
        except OSError as lost:report['startReplyError']=type(lost).__name__
        if name in ('before-sdk','after-admitted'):
            expected=81 if name=='before-sdk' else 82;require(root.process.wait(timeout=20)==expected,'C13_PRODUCER_CRASH_EXIT')
            root.stop();nodes.remove(root);before=row();report['beforeColdDecision']=before
            require(before['dispatch']['phase']==('SENDING' if name=='before-sdk' else 'ADMITTED'),'C13_WRONG_COLD_BOUNDARY')
            require((before['dispatch']['admitted'] is not None)==(name=='after-admitted'),'C13_IDENTITY_CREATED_BEFORE_REAL_ADMISSION')
            root=node('root',2);request(f'http://127.0.0.1:{rp}/owned/start-dispatch',{})
        elif name in ('after-consume','after-body'):
            expected=79 if name=='after-consume' else 80;require(leaf.process.wait(timeout=25)==expected,'C13_BODY_CRASH_EXIT')
            execution_keys=redis(server.port,'KEYS','bank:transfer-decision-execution:v1:*');require(len(execution_keys)==1,'C13_ONE_ORIGINAL_EXECUTION')
            execution_key=execution_keys[0].decode();original_execution=redis(server.port,'GET',execution_key);execution=json.loads(original_execution)
            require(execution['pid']==leaf.process.pid and execution['state']=='CONSUMED_UNRESOLVED','C13_EXECUTION_NOT_BOUND_TO_ORIGINAL_OWNER')
            report['originalExecution']=execution;leaf.stop();nodes.remove(leaf);report['beforeColdDecision']=row();leaf=node('leaf',2)
        if name in ('before-sdk','after-admitted','after-consume','after-body'):
            pre_body = name in ('before-sdk','after-admitted')
            phases = ('DIAGNOSTIC',) if pre_body else ('DIAGNOSTIC','SOURCE_OBSERVED')
            wait(lambda:observation()['dispatchPhase'] in phases,'C13_UNRESOLVED_HANDOFF_NOT_RECORDED',20)
            current=observation();report['observation']=current;report['afterColdDecision']=row()
            require(current['receipt']['state']=='ACCEPTED','C13_TIMEOUT_CHANGED_BUSINESS_RECEIPT')
            if current['dispatchPhase']=='DIAGNOSTIC':
                expected = 'SDK_ADMISSION_UNKNOWN' if name=='before-sdk' else 'SOURCE_WAIT_TIMEOUT'
                require(current['diagnostic']==expected,'C13_MISSING_DURABLE_DIAGNOSTIC')
            if pre_body:
                require(redis(server.port,'GET',money_key)==prepared,'C13_PRE_BODY_COLD_CHANGED_MONEY')
                require(current['source']['status']=='WAITING_SOURCE','C13_MISSING_SOURCE_MADE_A_RESULT')
                require(not redis(server.port,'KEYS','bank:transfer-decision-execution:v1:*'),'C13_PRE_BODY_CREATED_EXECUTION')
            else:
                require(json.loads(redis(server.port,'GET',money_key))['state']=='CONSUMED','C13_UNKNOWN_BODY_ROLLED_BACK')
                require(redis(server.port,'GET',execution_key)==original_execution,'C13_COLD_CHANGED_ORIGINAL_EXECUTION')
                # The real Root input can already have settled as WAITING_INPUT before the Leaf stops.
                # Bind that receipt to the original outbox and keep the execution itself unresolved.
                facts=outbox(folder/'root/outbox.db',sid);report['rootFactsAfterLeafCrash']=facts
                if current['source']['status']=='PERSISTED':
                    ref=current['source']['reference'];require(ref['state']=='WAITING_INPUT','C13_LEAF_CRASH_MADE_A_RESULT')
                    require(len(facts)==2 and facts[1]['status']=='WAITING_USER'
                            and facts[1]['turn_id']==ref['input']['inputId']
                            and ref['receipt']==dict(eventId=facts[1]['event_id'],sequence=facts[1]['sequence']), 'C13_CRASH_SOURCE_NOT_ORIGINAL')
                    retained_event_payloads(original,frozen_event_payloads(folder/'root/outbox.db',sid),1)
                else:
                    require(current['source']['status']=='WAITING_SOURCE' and len(facts)==1,'C13_UNCORRELATED_SOURCE_AFTER_LEAF_CRASH')
            if name=='before-sdk':require(current.get('rootInput') is None,'C13_MESSAGE_ID_BECAME_SOURCE_ID')
            else:
                actual=report['beforeColdDecision']['dispatch']['admitted']['input']
                require(current['rootInput']==actual,'C13_COLD_CHANGED_ORIGINAL_INPUT')
                require(actual['inputId'] not in (row()['receiptId'],row()['dispatch']['messageId']),'C13_PUBLIC_ID_SUBSTITUTED')
            # Observe the live recovery owner again: permanent claim, unchanged identity, no resend.
            time.sleep(.5);after=row();require(after['dispatch']['owner']==report['beforeColdDecision']['dispatch']['owner'],'C13_COLD_OWNER_TAKEN_OVER')
            raw_generation=redis(server.port,'HGET',report['initialJournal']['key'],'generation')
            require(int(raw_generation)==(1 if name=='before-sdk' else 2),'C13_COLD_CREATED_ANOTHER_SDK_INPUT')
            expected_bodies=1 if name=='after-body' else 0
            require(sum(e.get('event')=='BODY_ENTER' for e in body_records(folder))==expected_bodies,'C13_UNKNOWN_REENTERED_BODY')
            require(sum(e.get('event')=='BODY_RETURN' for e in body_records(folder))==expected_bodies,'C13_BODY_ORACLE_CHANGED')
            if name in ('before-sdk','after-admitted'):require(frozen_event_payloads(folder/'root/outbox.db',sid)==original,'C13_CRASH_FABRICATED_SOURCE_SETTLEMENT')
        else:
            wait(lambda:observation()['dispatchPhase']=='SOURCE_OBSERVED','C13_NO_ACTUAL_SOURCE',35);current=observation();report['observation']=current
            require(current['source']['status']=='PERSISTED' and current['source']['reference']['input']==current['rootInput'],'C13_WRONG_SOURCE')
            wait(lambda:task_state(raw_task(server.port,lt))=='completed','C13_ORIGINAL_LEAF_NOT_COMPLETED',25)
            wait(lambda:task_state(raw_task(server.port,rt))=='completed','C13_ORIGINAL_ROOT_NOT_COMPLETED',50)
            completed=row();report['afterColdDecision']=completed
            require(current['rootInput']['inputId'] not in (completed['receiptId'],completed['dispatch']['messageId']),'C13_MESSAGE_ID_USED_AS_SOURCE')
            money=json.loads(redis(server.port,'GET',money_key));report['money']=money
            require(money['state']==('CANCELLED' if name=='cancel' else 'CONSUMED'),'C13_ORIGINAL_MONEY_DECISION')
            require(sum(e.get('event')=='BODY_ENTER' for e in body_records(folder))==(0 if name=='cancel' else 1),'C13_ACTUAL_BODY_COUNT')
            require(sum(e.get('event')=='BODY_RETURN' for e in body_records(folder))==(0 if name=='cancel' else 1),'C13_ACTUAL_BODY_RETURN_COUNT')
            events=await_events(folder/'root/outbox.db',sid,2);report['events']=events
            leaf_events=await_events(folder/'leaf/outbox.db',sid,2);report['leafEvents']=leaf_events
            operation=business_operation(leaf_events[1]['safe_projection'],'cancel' if name=='cancel' else 'confirm')
            require(operation['operation_id']==view['operationId'] and operation['attempt']==view['attempt'],'C13_LEAF_RESULT_IDENTITY_CHANGED')
            retained_event_payloads(original,frozen_event_payloads(folder/'root/outbox.db',sid),1)
            # The Root head is now generation 3, while the admission binds the earlier input 2.
            report['finalJournal']=journal(server.port,'intent-bank-router',rt,3)
            executions=redis(server.port,'KEYS','bank:transfer-decision-execution:v1:*');require(len(executions)==1,'C13_ONE_ORIGINAL_EXECUTION')
            execution=json.loads(redis(server.port,'GET',executions[0].decode()));report['execution']=execution
            require(execution['state']==('CANCELLED_AT_RAIL' if name=='cancel' else 'CONSUMED_UNRESOLVED'),'C13_WRONG_EXECUTION_SOURCE')
            require(execution['choice']==choice and execution['claimId']==money['owner'],'C13_CLAIM_NOT_ORIGINAL')
        before_replay=row();reply=submit_owned_decision(rp,dict(view,projectionVersion=2),choice,uuid.uuid4().hex,True)
        require(reply['status']==200 and reply['payload']['replayed'] is True and row()==before_replay,'C13_REPLAY_DISPATCHED_OR_CHANGED_FACTS')
        raw_fields=redis(server.port,'HGETALL',report['initialJournal']['key'])
        entries=[json.loads(value) for key,value in zip(raw_fields[::2],raw_fields[1::2]) if key.startswith(b'entry:')]
        generation2=[entry for entry in entries if entry['generation']==2]
        if name=='before-sdk':require(not generation2,'C13_COLD_SDK_INPUT_CREATED')
        else:
            sdk=before_replay['dispatch']['admitted']['sdkInputSnapshot']
            expected=[sdk[key] for key in ('system','agent','task','context','conversation','input','producer')]
            require(len(generation2)==1 and json.loads(generation2[0]['binding'])==expected,'C13_ADMISSION_NOT_ORIGINAL_JOURNAL_ENTRY')
            require(generation2[0]['state']==('OPEN' if name=='after-admitted' else 'ACKNOWLEDGED')
                    or name in ('after-consume','after-body') and current['source']['status']=='WAITING_SOURCE',
                    'C13_ORIGINAL_JOURNAL_STATE')
            report['sdkGeneration2']=generation2[0]
        report['replay']=reply;report['bodyRecords']=body_records(folder);report['status']='PASS'
    except BaseException as error:
        failure=error;report.update(status='FAIL',error=str(error),errorType=type(error).__name__)
    finally:
        if relay:
            try:relay.close();report['relay']=relay.snapshot()
            except BaseException as error:report['cleanupErrors'].append(str(error))
        for n in reversed(nodes):
            try:n.stop()
            except BaseException as error:report['cleanupErrors'].append(str(error))
        if server:
            try:server.stop()
            except BaseException as error:report['cleanupErrors'].append(str(error))
        report.update(endedAtUtc=datetime.datetime.now(datetime.timezone.utc).isoformat(),elapsedSeconds=time.monotonic()-started)
        save(folder/'case.json',report)
    if failure:raise failure
    require(not report['cleanupErrors'],'C13_COLD_CLEANUP');return report


def main():
    p=argparse.ArgumentParser(description=__doc__)
    for k in ('bank','artifact','runtime','solution','core','repository','java','redis','evidence'):p.add_argument('--'+k,type=Path,required=True)
    p.add_argument('--dependency-lock',type=Path)
    p.add_argument('--node-ready-seconds',type=int,default=75)
    args=p.parse_args();args.evidence.mkdir(parents=True,exist_ok=False)
    save(args.evidence/'command.json',dict(argv=[sys.executable,*sys.argv],cwd=str(Path.cwd())))
    inputs={str(Path(m.__file__).resolve()):hashlib.sha256(Path(m.__file__).read_bytes()).hexdigest() for name,m in sys.modules.copy().items() if name.startswith('jiuwen_') and getattr(m,'__file__',None)}
    inputs[str(Path(__file__).resolve())]=hashlib.sha256(Path(__file__).read_bytes()).hexdigest();save(args.evidence/'driver-source-before.json',inputs)
    module_before=hashes(args.bank/'source');save(args.evidence/'module-before.json',module_before)
    report=dict(complete=False,cases={n:dict(status='NOT_RUN') for n in CASES},startedAtUtc=datetime.datetime.now(datetime.timezone.utc).isoformat());started=time.monotonic()
    try:
        verify_dependency_source_lock(args)
        classes=args.bank/'source/target/classes';main_classes={n:d for n,d in hashes(classes).items() if n.endswith('.class')}
        args.artifact_sha=hashlib.sha256(args.artifact.read_bytes()).hexdigest()
        with zipfile.ZipFile(args.artifact) as z:
            require({n:hashlib.sha256(z.read(n)).hexdigest() for n in z.namelist() if n.endswith('.class')}==main_classes,'C13_ARTIFACT_CLASS_MISMATCH')
        old=json.loads((args.bank/'classpath.json').read_bytes());cp=old['classpath']
        matches=[i for i,p in enumerate(cp) if Path(p).resolve()==classes.resolve()];require(len(matches)==1,'C13_A1_CLASSES_NOT_UNIQUE')
        cp[matches[0]]=str(args.artifact.resolve());temp=args.evidence/'temp';temp.mkdir();args.java_args=args.evidence/'java.args'
        argfile(args.java_args,['-Downed.callback-loopback=true','-Dfile.encoding=UTF-8','-Djava.io.tmpdir='+str(temp),'-cp',os.pathsep.join(cp)])
        save(args.evidence/'packaged-classpath.json',dict(argvFile=str(args.java_args),classPath=cp,artifact=str(args.artifact),artifactSha256=args.artifact_sha,mainClassSha256=main_classes))
        for name in CASES:
            try:report['cases'][name]=case(args,name)
            except BaseException:report['cases'][name]=json.loads((args.evidence/name/'case.json').read_bytes());break
        report['complete']=all(r['status']=='PASS' and not r['cleanupErrors'] for r in report['cases'].values())
    finally:
        module_after=hashes(args.bank/'source');save(args.evidence/'module-after.json',module_after)
        report['moduleBytesStable']=module_before==module_after
        report['driverSourcesStable']=all(hashlib.sha256(Path(n).read_bytes()).hexdigest()==d for n,d in inputs.items())
        report['complete']=report['complete'] and report['moduleBytesStable'] and report['driverSourcesStable']
        report.update(endedAtUtc=datetime.datetime.now(datetime.timezone.utc).isoformat(),elapsedSeconds=time.monotonic()-started);save(args.evidence/'result.json',report)
    return 0 if report['complete'] else 1


if __name__=='__main__':raise SystemExit(main())
