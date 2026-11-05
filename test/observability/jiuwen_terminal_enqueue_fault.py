"""149 read-only oracle. Never supplies a production state, lease or receipt."""
import json
import re
from jiuwen_restricted_recovery import require
from jiuwen_sdk_terminal_store_fault import validate_snapshot
from jiuwen_terminal_response_fault import DESCRIPTOR


ITEM = 'com.openjiuwen.service.app.controller.a2a.TerminalDeliveryQueueItem'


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
