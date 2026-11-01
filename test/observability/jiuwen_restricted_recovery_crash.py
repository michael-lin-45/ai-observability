"""Owned real-JVM Root settlement crashes. No release/native acceptance implied."""
import argparse
import hashlib
import http.client
import json
import os
from pathlib import Path
import time
import urllib.error
import uuid
import xml.etree.ElementTree as ET

from jiuwen_confirmation_joint_recovery import Node, free_port, request, turn, task_state, outbox
from jiuwen_money_http import OwnedRedis, redis, send, await_pending, await_events
from jiuwen_shadow_first_create import dependency_snapshot, normalize_classpath, argfile, run_process
from jiuwen_restricted_recovery import (
    ContractFailure, require, legacy_send, held_rearm_contract, explicit_retry_case,
    frozen_event_payloads, retained_event_payloads, body_observation, select_verified_runtime, verify_runtime_classes,
)

POINTS = {'before-append': 91, 'after-append': 92, 'after-rearm': 93}


def crash_exit_contract(point, exit_record, markers, pid):
    require(point in POINTS, 'UNKNOWN_CRASH_POINT')
    require(type(exit_record) is dict and exit_record.get('actual_exit') == POINTS[point]
            and exit_record.get('owned_stop') is False, 'WRONG_ACTUAL_CRASH_EXIT')
    hits = [row for row in markers if row.get('event') == 'ROOT_CRASH_READY']
    require(len(hits) == 1 and hits[0].get('point') == point
            and hits[0].get('pid') == pid and hits[0].get('expectedExit') == POINTS[point],
            'CRASH_MARKER_IDENTITY')
    return hits[0]


def state(port, task, sid):
    value = request(f'http://127.0.0.1:{port}/owned/state?task={task}')
    value.update(request(f'http://127.0.0.1:{port}/owned/session?sid={sid}'))
    return value


def body_rows(root):
    return [json.loads(line) for line in (root/'body.jsonl').read_text(encoding='utf-8').splitlines()]


def run_case(args, point, java_args):
    root = args.evidence/point
    root.mkdir()
    legacy = point == 'after-rearm'
    nodes = []
    server = None
    primary = None
    summary = dict(complete=False, point=point, entry='legacy-query' if legacy else 'sdk-query', cleanup_errors=[])
    try:
        server = OwnedRedis(root, args.redis)
        root_port, leaf_port = free_port(), free_port()
        leaf = Node(root, 'leaf', 1, leaf_port, leaf_port, server.port, java_args, args.module, args.java, money_enabled=True)
        nodes.append(leaf)
        summary['leaf_ready'] = leaf.await_ready()
        if getattr(args, 'runtime_worktree', None) is not None: verify_runtime_classes(args.runtime_worktree, summary['leaf_ready'])
        node = Node(root, 'root', 1, root_port, leaf_port, server.port, java_args, args.module, args.java,
                    origin_observation=True, recovery_inspection=True, root_crash=point)
        nodes.append(node)
        summary['root_ready'] = node.await_ready()
        if getattr(args, 'runtime_worktree', None) is not None: verify_runtime_classes(args.runtime_worktree, summary['root_ready'])
        sid = 'sp-crash-'+point+'-'+uuid.uuid4().hex[:10]
        summary['sid'] = sid
        if legacy:
            status, raw, first = legacy_send(root_port, sid, '向张三转账100元', False)
            require(status == 200 and bool(first.get('result', {}).get('_interrupt')), 'INITIAL_LEGACY_WAIT_MISSING')
            (root/'first-wire.json').write_text(raw, encoding='utf-8')
            root_task = sid
        else:
            first = turn(root_port, sid, '向张三转账100元', evidence=root/'first-wire.json')
            require(task_state(first) == 'input-required', 'INITIAL_SDK_WAIT_MISSING')
            root_task = first['id']
        before = state(root_port, root_task, sid)
        require(before.get('corePending') is True, 'ORIGINAL_CORE_WAIT_MISSING')
        batch = before['shadow']['metadata']['_remote_batch']
        require(len(batch['members']) == 1, 'ORIGINAL_MEMBER_COUNT')
        member = batch['members'][0]
        leaf_task = member['remoteTaskId']
        leaf_before = await_pending(leaf_port, leaf_task)
        require(task_state(leaf_before['task']) == 'input-required', 'ORIGINAL_LEAF_NOT_WAITING')
        frozen = batch.get('recoveryOrigin')
        require(type(frozen) is dict and frozen.get('version') == '1', 'ORIGINAL_SIGNED_ORIGIN_MISSING')
        (root/'identities.json').write_text(json.dumps(dict(rootTask=root_task, leafTask=leaf_task,
            batchId=batch['batchId'], toolCallId=member['toolCallId'], parentKind='LEGACY_SESSION' if legacy else 'SDK_TASK')), encoding='utf-8')
        keys = redis(server.port, 'KEYS', 'bank:money-execution:v1:*')
        require(len(keys) == 1, 'ORIGINAL_PERMIT_MISSING')
        permit = redis(server.port, 'GET', keys[0].decode())
        require(json.loads(permit)['state'] == 'PREPARED' and redis(server.port, 'TTL', keys[0].decode()) == -1,
                'ORIGINAL_PERMIT_NOT_PREPARED')
        waiting = await_events(root/'root/outbox.db', sid, 1)
        require(len(waiting) == 1 and waiting[0]['event_type'] == 'TURN_WAITING_USER', 'ORIGINAL_WAITING_FACT')
        waiting_bytes = frozen_event_payloads(root/'root/outbox.db', sid)
        summary.update(before=before, member=member, leaf_before=leaf_before, frozenRecoveryOrigin=frozen,
                       waitingEventBytes=waiting_bytes, permit_sha256=hashlib.sha256(permit).hexdigest())
        leaf.stop()
        nodes.remove(leaf)
        # A disconnect alone is never proof: require the actual crash exit and durable marker below.
        try:
            if legacy:
                result = legacy_send(root_port, sid, '确认', False)
            else:
                result = send(root_port, sid, '确认', False, root_task)
            summary['failureResponseReturned'] = True
            (root/'failure-response.json').write_text(json.dumps(result), encoding='utf-8')
        except (urllib.error.URLError, ConnectionError, http.client.HTTPException, json.JSONDecodeError) as transport:
            summary['failureResponseReturned'] = False
            summary['transportException'] = type(transport).__name__
        node.process.wait(timeout=20)
        node.stop()
        nodes.remove(node)
        exit_record = json.loads((root/'root-1.exit.json').read_text(encoding='utf-8'))
        hit = crash_exit_contract(point, exit_record, body_rows(root), summary['root_ready']['pid'])
        summary['crash'] = hit
        if legacy:
            require(summary['failureResponseReturned'] is False, 'REARM_CRASH_AFTER_RESPONSE')
        rows = outbox(root/'root/outbox.db', sid)
        expected_count = 1 if point == 'before-append' else 2
        require(len(rows) == expected_count and rows[0] == waiting[0], 'CRASH_OUTBOX_WINDOW_WRONG')
        retained_event_payloads(waiting_bytes, frozen_event_payloads(root/'root/outbox.db', sid), expected_count-1)
        require(redis(server.port, 'GET', keys[0].decode()) == permit, 'CRASH_CHANGED_PERMIT')
        require(not any(row.get('event') in ('BODY_ENTER', 'BODY_RETURN') for row in body_rows(root)), 'CRASH_EXECUTED_MONEY')
        summary['crashEvents'] = rows
        restarted_leaf = Node(root, 'leaf', 2, leaf_port, leaf_port, server.port, java_args, args.module, args.java, money_enabled=True)
        nodes.append(restarted_leaf)
        summary['leaf_restored_ready'] = restarted_leaf.await_ready()
        if getattr(args, 'runtime_worktree', None) is not None: verify_runtime_classes(args.runtime_worktree, summary['leaf_restored_ready'])
        restored = Node(root, 'root', 2, root_port, leaf_port, server.port, java_args, args.module, args.java,
                        origin_observation=True, recovery_inspection=True, resume_recovery=True)
        nodes.append(restored)
        summary['root_restored_ready'] = restored.await_ready()
        if getattr(args, 'runtime_worktree', None) is not None: verify_runtime_classes(args.runtime_worktree, summary['root_restored_ready'])
        # This nonfinancial, separate session only starts the real opt-in production recovery scanner.
        auxiliary_sid = 'scanner-probe-'+uuid.uuid4().hex
        status, wire, auxiliary = legacy_send(root_port, auxiliary_sid, '你好', False)
        require(status == 200, 'RECOVERY_SCANNER_PROBE_FAILED')
        summary['scannerProbe'] = dict(sid=auxiliary_sid, response=auxiliary)
        deadline = time.monotonic()+70
        while True:
            after = state(root_port, root_task, sid)
            if after.get('shadow', {}).get('metadata', {}).get('_restricted_recovery_hold', {}).get('phase') == 'REARMED':
                break
            require(time.monotonic() < deadline, 'PRODUCTION_SCANNER_DID_NOT_REARM')
            time.sleep(.1)
        events = await_events(root/'root/outbox.db', sid, 2)
        require(len(events) == 2 and events[0] == waiting[0] and events[1]['event_type'] == 'TURN_FAILED', 'RECOVERED_FACTS_WRONG')
        require(events[1]['event_id'] == hit['frozenEventId'], 'RECOVERY_REPLACED_FAILED_EVENT_ID')
        if expected_count == 2:
            require(events == rows, 'RECOVERY_DUPLICATED_DURABLE_FAILURE')
        failed_bytes = frozen_event_payloads(root/'root/outbox.db', sid)
        retained_event_payloads(waiting_bytes, failed_bytes, 1)
        require(redis(server.port, 'GET', keys[0].decode()) == permit
                and redis(server.port, 'TTL', keys[0].decode()) == -1, 'RECOVERY_CHANGED_PREPARED_PERMIT')
        summary.update(after=after, events=events, failureEventBytes=failed_bytes,
                       leaf_after=request(f'http://127.0.0.1:{leaf_port}/owned/state?task={leaf_task}'))
        held_rearm_contract(summary)
        body_observation(body_rows(root), [summary['leaf_ready']['pid'], summary['leaf_restored_ready']['pid']], 0)
        explicit_retry_case(args, root, root_port, leaf_port, sid, root_task, leaf_task, server, keys,
                            events, False, legacy, summary)
        summary['complete'] = True
    except BaseException as failure:
        primary = failure
        summary['failure_type'] = type(failure).__name__
        summary['failure_code'] = str(failure) if isinstance(failure, ContractFailure) else 'INFRASTRUCTURE_FAILURE'
    finally:
        for child in reversed(nodes):
            try:
                child.stop()
            except BaseException as cleanup:
                summary['cleanup_errors'].append(type(cleanup).__name__)
        if server is not None:
            try:
                server.close(root)
            except BaseException as cleanup:
                summary['cleanup_errors'].append(type(cleanup).__name__)
        if summary['cleanup_errors']:
            summary['complete'] = False
        summary['actual_exits'] = [json.loads(p.read_text(encoding='utf-8')) for p in sorted(root.glob('*.exit.json'))]
        (root/'summary.json').write_text(json.dumps(summary, indent=2), encoding='utf-8')
    if summary['cleanup_errors']:
        raise RuntimeError('OWNED_CLEANUP_FAILED') from primary
    if primary and not isinstance(primary, ContractFailure):
        raise primary
    return summary


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('module', 'evidence', 'java', 'redis'):
        parser.add_argument('--'+name, type=Path, required=True)
    parser.add_argument('--point', choices=['all', *POINTS], default='all')
    parser.add_argument('--runtime-worktree', type=Path)
    parser.add_argument('--runtime-build-summary', type=Path)
    args = parser.parse_args()
    args.retry_decision = 'confirm'
    args.module = args.module.resolve()
    args.evidence = args.evidence.resolve()
    args.evidence.mkdir(parents=True, exist_ok=False)
    suite = ET.parse(args.module/'target/surefire-reports/TEST-com.bankdemo.jiuwen.result.BankConfirmationRecoveryProcessTest.xml').getroot()
    props = {item.get('name'): item.get('value') for item in suite.find('properties')}
    cp = normalize_classpath(props.get('surefire.test.class.path') or props.get('java.class.path') or '', args.module)
    cp = select_verified_runtime(args, cp)
    inputs = [*cp, args.module/'src', args.module/'pom.xml', Path(__file__),
              *[Path(__file__).with_name(name) for name in ('jiuwen_restricted_recovery.py', 'jiuwen_confirmation_joint_recovery.py',
                 'jiuwen_money_http.py', 'jiuwen_shadow_first_create.py')]]
    if args.runtime_build_summary is not None:
        inputs.extend([args.runtime_build_summary, args.runtime_build_summary.parent/'report-map.json'])
    before = dependency_snapshot(inputs)
    compiled = args.evidence/'fixture-classes'
    compiled.mkdir()
    compile_args = args.evidence/'javac.args'
    argfile(compile_args, ['-parameters', '-encoding', 'UTF-8', '-cp', os.pathsep.join(map(str, cp)), '-d', str(compiled),
                          str(args.module/'src/test/java/bankjoint/testsupport/BankJointRecoveryProcess.java'),
                          str(args.module/'src/test/java/bankjoint/testsupport/RootSettlementPause.java')])
    compile_exit = run_process([str(args.java.with_name('javac.exe')), '@'+str(compile_args)], args.evidence/'javac.log')
    (args.evidence/'javac.exit.json').write_text(json.dumps(compile_exit, indent=2), encoding='utf-8')
    require(compile_exit['actual_exit'] == 0, 'FRESH_FIXTURE_COMPILE_FAILED')
    java_args = args.evidence/'java.args'
    argfile(java_args, ['-cp', os.pathsep.join(map(str, [compiled, *cp]))])
    baseline = dependency_snapshot([*inputs, compiled, compile_args, java_args])
    report = dict(complete=False, scope='Owned real JVM crash recovery; no candidate/native sign-off', cases={})
    report['runtimeOverlaySelected'] = args.runtime_worktree is not None
    exit_code = 1
    try:
        for point in POINTS if args.point == 'all' else [args.point]:
            report['cases'][point] = run_case(args, point, java_args)
        select_verified_runtime(args, cp) # Recheck the exact full build after the real HTTP run.
        require(dependency_snapshot(inputs) == before
                and dependency_snapshot([*inputs, compiled, compile_args, java_args]) == baseline, 'SOURCE_OR_DEPENDENCY_DRIFT')
        report['sourceStable'] = True
        report['complete'] = bool(report['cases']) and all(case['complete'] for case in report['cases'].values())
        exit_code = 0 if report['complete'] else 3
    finally:
        report.update(actual_exit=exit_code, input_sha256=baseline)
        (args.evidence/'summary.json').write_text(json.dumps(report, indent=2), encoding='utf-8')
    return exit_code


if __name__ == '__main__':
    raise SystemExit(main())
