"""149 read-only oracle. Never supplies a production state, lease or receipt."""
import json
import re
from jiuwen_restricted_recovery import require
from jiuwen_sdk_terminal_store_fault import validate_snapshot
from jiuwen_terminal_response_fault import DESCRIPTOR
from jiuwen_shadow_first_create import strict_json


ITEM = 'com.openjiuwen.service.app.controller.a2a.TerminalDeliveryQueueItem'


JDK17_APP_SKIPS = {
    ('com.openjiuwen.service.app.autoconfigure.A2AExecutionResourcesCapacityTest',name)
    for name in ('virtualCapacityDoesNotDependOnPlatformPoolSize(int)[1]',
                 'virtualCapacityDoesNotDependOnPlatformPoolSize(int)[2]',
                 'virtualExecutorAllowsAdmissionLimitAbovePlatformPoolSize',
                 'virtualExecutorsStartTasksBeyondPlatformPoolSize')}


def validate_current_results(app, bank, actual):
    """149-R01 qualification, after digest binding. Never qualify a subset or count skips as passes."""
    def clean(process):
        code = process['actual_exit']
        return type(code) is int and code == 0 and not process['cleanupErrors'] and not process['ownedStillRunning']

    def valid(row):
        return (all(type(row[k]) is int for k in ('tests', 'skipped', 'errors', 'failures'))
                and row['tests'] > 0 and 0 <= row['skipped'] <= row['tests']
                and row['errors'] == row['failures'] == 0)

    suites = app['xml']
    require(clean(app['actual']) and all(app[k] is True for k in ('sourceStable', 'originStable', 'parentStable'))
            and suites and all(valid(row) for row in suites)
            and any(row['tests'] > row['skipped'] for row in suites), 'ENQUEUE_CURRENT_APP_FULL')
    # Java 17 permits only the four previously qualified virtual-thread skips, each exactly once.
    skips = [(row['suite'], name) for row in suites for name in row['skipCases']]
    require(all(row['skipped'] == len(row['skipCases']) for row in suites)
            and len(skips) == len(JDK17_APP_SKIPS) and set(skips) == JDK17_APP_SKIPS,
            'ENQUEUE_CURRENT_APP_SKIP_DRIFT')
    command = app['actual']['command']
    require('clean' in command and 'install' in command and 'service/agent-service-app/pom.xml' in command
            and not any(x.startswith('-Dtest=') for x in command), 'ENQUEUE_CURRENT_APP_NOT_FULL')
    cases = bank['cases']
    require(all(bank[k] is True for k in ('complete', 'sourceStable', 'dependenciesStable', 'dependencySourcesStable'))
            and clean(actual) and set(cases) == {'503', 'leaf-cold', 'root-cold', 'lost-receipt', 'dual-owner', 'aof-cold'}
            and all(v['status'] == 'PASS' and not v.get('cleanupErrors') for v in cases.values()),
            'ENQUEUE_CURRENT_BANK_MATRIX')


def validate_source_receipts(facts, observed, journal, pid, sid, task_id):
    binding=strict_json(journal['binding'])
    require(type(facts) is list and len(facts)==2,'ENQUEUE_SOURCE_FACT_COUNT')
    failed=facts[1]
    require(facts[0]['event_type']=='TURN_WAITING_USER' and facts[0]['turn_id']!=binding[5]
            and failed['event_type']=='TURN_FAILED' and failed['status']=='FAILED'
            and failed['session_id']==sid and failed['turn_id']==binding[5],'ENQUEUE_ORIGINAL_SOURCE_INPUT')
    matching=[]
    for row in observed:
        task=strict_json(strict_json(row['raw'])['taskJson'])['task'];metadata=task.get('metadata',{})
        receipt=metadata.get('_root_input_settlement_receipt',{});boundary=metadata.get('_root_input_settlement',{})
        if receipt.get('event_id')!=failed['event_id']:continue
        require(type(row['pid']) is int and row['pid']==pid and row['sid']==sid and task['contextId']==sid
                and task['id']=='shadow:intent-bank-router:'+task_id and boundary.get('turn_id')==binding[5]
                and boundary.get('session_id')==sid and boundary.get('producer')==failed['producer']
                and receipt.get('sequence')==failed['sequence'] and type(receipt.get('sequence')) is int
                and re.fullmatch('[a-f0-9]{64}',receipt.get('snapshot_digest',''))
                and receipt['snapshot_digest']==row.get('snapshotDigestCalculated'),'ENQUEUE_ORIGINAL_SOURCE_RECEIPT')
        frozen=boundary.get('frozen',{})
        require(all(k in frozen and k in failed and frozen[k]==failed[k] for k in ('event_id','event_type','status','occurred_at','schema_version'))
                and type(frozen.get('projection')) is dict and frozen['projection']==failed.get('safe_projection'),
                'ENQUEUE_ORIGINAL_FROZEN_FACT')
        batch=metadata.get('_remote_batch',{});sdk=batch.get('sdkInput',{})
        require([sdk.get(k) for k in ('system','agent','task','context','conversation','input','producer')]==binding
                and batch.get('inputBoundary',{}).get('turn_id')==binding[5],'ENQUEUE_ORIGINAL_SDK_INPUT')
        claim=metadata.get('_core_resume_claim',{});continuation=metadata.get('_core_resume_continuation',{})
        require(all(claim.get(k) is not None and claim[k]==continuation.get(k) for k in ('batchId','continuationId','attempt'))
                and type(claim.get('attempt')) is int and claim['attempt']>=1
                and claim.get('batchId')==batch.get('batchId') and claim.get('token')==continuation.get('owner')
                and bool(continuation.get('owner')) and bool(continuation.get('executionId')),
                'ENQUEUE_ORIGINAL_CONTINUATION_OWNER')
        matching.append(row)
    require(matching,'ENQUEUE_ORIGINAL_SOURCE_RECEIPT_MISSING')
    return matching


def validate_trace(rows, mode, sid, task, pid):
    phases = [r for r in rows if r['phase'] in ('BEFORE', 'REJECT_BEFORE', 'FORWARDED', 'DROP_RETURN')]
    expected = {'before': ['BEFORE', 'REJECT_BEFORE'], 'after': ['BEFORE', 'FORWARDED', 'DROP_RETURN'],
                'healthy': ['BEFORE', 'FORWARDED']}[mode]
    require([r['phase'] for r in phases] == expected, 'ENQUEUE_REAL_BOUNDARY_PHASES')
    first = phases[0]
    for row in phases:
        require(type(row['pid']) is int and row['pid'] == pid and row['mode'] == mode
                and row['sid'] == sid and row['task'] == task
                and row['contextTask'] == task and row['contextId'] == sid, 'ENQUEUE_ACTUAL_EXECUTION')
        require(row['itemClass'] == ITEM and row['readStatus'] == 'FOUND', 'ENQUEUE_PRIVATE_ITEM')
        binding = row['binding']
        require(type(binding) is list and len(binding) == 7
                and binding[:5] == ['mobile-bank-jiuwen-java', 'intent-bank-router', task, sid, sid]
                and type(binding[5]) is str and bool(binding[5]) and binding[6] == 'joint-root',
                'ENQUEUE_PRIVATE_BINDING')
        require(type(row['generation']) is int and row['generation'] == 2
                and type(row['claimFence']) is int and row['claimFence'] >= 1
                and type(row['claimWorker']) is str and row['claimWorker'].startswith('producer-')
                and re.fullmatch('[a-f0-9]{64}', row['source'])
                and re.fullmatch('[a-f0-9]{64}', row['fingerprint']), 'ENQUEUE_ORIGINAL_CLAIM')
        require(row['event'] == row['journalEvent'] and all(row[k] == first[k] for k in
                ['binding', 'generation', 'source', 'claimFence', 'claimWorker', 'event', 'fingerprint']),
                'ENQUEUE_ORIGINAL_SEALED_BYTES')
        event = json.loads(row['event'])['statusUpdate']
        require(event['taskId'] == task and event['contextId'] == sid
                and event['status']['state'] == 'TASK_STATE_FAILED'
                and event['metadata']['openjiuwen.internal.terminal-delivery'] ==
                dict(generation='2', sourceDigest=row['source'], version='1'), 'ENQUEUE_PRIVATE_MARKER')
        descriptor = event['status']['message']['metadata']['openjiuwen.error']
        require(descriptor == DESCRIPTOR and type(descriptor['retryable']) is bool, 'ENQUEUE_SEALED_DESCRIPTOR')
        require(type(row['forwarded']) is bool and row['forwarded'] == (row['phase'] in ('FORWARDED', 'DROP_RETURN')),
                'ENQUEUE_FALSE_FORWARD')
        envelope = json.loads(row['sdkTask'])
        require(type(envelope) is dict and set(envelope)=={'task'}
                and type(envelope['task']) is dict, 'ENQUEUE_SDK_CODEC_SHAPE')
        sdk = envelope['task']
        require(sdk['id'] == task and sdk['contextId'] == sid, 'ENQUEUE_SDK_TASK_ID')
        if row['phase'] in ('BEFORE', 'REJECT_BEFORE'):
            require(row['journalState'] == 'SEALED' and sdk['status']['state'] == 'TASK_STATE_WORKING',
                    'ENQUEUE_ALREADY_WRITTEN_BEFORE')
        else:
            require(row['journalState'] in ('SEALED', 'ACKNOWLEDGED')
                    and sdk['status']['state'] in ('TASK_STATE_WORKING', 'TASK_STATE_FAILED'), 'ENQUEUE_AFTER_OBSERVATION')
    return first


def validate_at_fault(mode, sid, task, pid, rows, snapshot):
    first = validate_trace(rows, mode, sid, task, pid)
    entry = snapshot['journal']['entry']
    require(snapshot['journal']['head'] == entry['source'] == first['source']
            and entry['generation'] == 2 and entry['event'] == first['event']
            and json.loads(entry['binding']) == first['binding']
            and entry['fingerprint'] == first['fingerprint'], 'ENQUEUE_INDEPENDENT_SOURCE_MISMATCH')
    actual = snapshot['task']
    require(actual['id'] == task and actual['contextId'] == sid, 'ENQUEUE_RAW_TASK_OWNER')
    if mode == 'before':
        require(entry['state'] == 'SEALED' and actual['status']['state'] == 'TASK_STATE_WORKING'
                and snapshot['writes'] == [], 'ENQUEUE_BEFORE_WAS_FORWARDED')
    else:
        require((entry['state'], actual['status']['state']) in
                [('SEALED', 'TASK_STATE_WORKING'), ('ACKNOWLEDGED', 'TASK_STATE_FAILED')],
                'ENQUEUE_AT_FAULT_INCOHERENT')


def validate_final(snapshot, sid, task, pid):
    validate_snapshot('healthy', sid, task, snapshot, pid)
    require(snapshot['journal']['entry']['state'] == 'ACKNOWLEDGED', 'ENQUEUE_FINAL_NOT_ACK')
    require([r['phase'] for r in snapshot['writes']] == ['BEFORE', 'RETURN']
            and type(snapshot['writes'][1]['reply'][0]) is int and snapshot['writes'][1]['reply'] == [1, 'OK'],
            'ENQUEUE_SDK_WRITTEN_AGAIN')
