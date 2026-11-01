"""Owned two-Root JVM race at the actual Redis admission CAS; no native sign-off."""
import argparse
from concurrent.futures import ThreadPoolExecutor
import json
import os
from pathlib import Path
import time
import uuid
import xml.etree.ElementTree as ET

from jiuwen_confirmation_joint_recovery import Node, free_port, request, turn, task_state
from jiuwen_money_http import OwnedRedis, redis, send, await_pending, await_events, task_updates, http_failure
from jiuwen_shadow_first_create import dependency_snapshot, normalize_classpath, argfile, run_process
from jiuwen_restricted_recovery import (ContractFailure, require, frozen_event_payloads, retained_event_payloads,
    body_observation, original_operation, held_rearm_contract, select_verified_runtime, verify_runtime_classes)
from jiuwen_restricted_recovery_crash import state, body_rows


def admission_contract(markers, pids, sid):
    ready = [row for row in markers if row.get('event') == 'ROOT_ADMISSION_READY']
    cas = [row for row in markers if row.get('event') == 'ROOT_ADMISSION_CAS']
    require(len(ready) == len(cas) == 2 and len(set(pids)) == 2, 'ADMISSION_PARTICIPANTS')
    require({row.get('pid') for row in ready} == {row.get('pid') for row in cas} == set(pids)
            and all(row.get('sid') == sid for row in ready+cas), 'ADMISSION_IDENTITY')
    digests = {row.get('expectedDigest') for row in ready}
    require(len(digests) == 1 and all(type(d) is str and len(d) == 64 for d in digests), 'ADMISSION_NOT_SAME_BASELINE')
    require(sorted(row.get('won') for row in cas if type(row.get('won')) is bool) == [False, True], 'ADMISSION_NOT_SINGLE_CAS')
    return dict(participants=pids, expectedDigest=next(iter(digests)), winners=1, losers=1)


def scenario(args, java_args):
    root = args.evidence/'race'
    root.mkdir()
    nodes = []
    server = None
    primary = None
    report = dict(complete=False, cleanup_errors=[])
    try:
        server = OwnedRedis(root, args.redis)
        first_port, second_port, third_port, leaf_port = [free_port() for _ in range(4)]
        leaf = Node(root, 'leaf', 1, leaf_port, leaf_port, server.port, java_args, args.module, args.java, money_enabled=True)
        nodes.append(leaf)
        report['leaf_ready'] = leaf.await_ready()
        if getattr(args, 'runtime_worktree', None) is not None: verify_runtime_classes(args.runtime_worktree, report['leaf_ready'])
        first = Node(root, 'root', 1, first_port, leaf_port, server.port, java_args, args.module, args.java,
                     origin_observation=True, recovery_inspection=True)
        nodes.append(first)
        report['root_ready'] = first.await_ready()
        if getattr(args, 'runtime_worktree', None) is not None: verify_runtime_classes(args.runtime_worktree, report['root_ready'])
        sid = 'sp-owner-'+uuid.uuid4().hex[:10]
        report['sid'] = sid
        initial = turn(first_port, sid, '向张三转账100元', evidence=root/'first-wire.json')
        require(task_state(initial) == 'input-required', 'ORIGINAL_WAIT_MISSING')
        original_task = initial['id']
        before = state(first_port, original_task, sid)
        batch = before['shadow']['metadata']['_remote_batch']
        require(len(batch['members']) == 1, 'ORIGINAL_MEMBER_COUNT')
        member = batch['members'][0]
        leaf_task = member['remoteTaskId']
        leaf_before = await_pending(leaf_port, leaf_task)
        (root/'identities.json').write_text(json.dumps(dict(rootTask=original_task, leafTask=leaf_task,
            batchId=batch['batchId'], toolCallId=member['toolCallId'], parentKind='SDK_TASK')), encoding='utf-8')
        keys = redis(server.port, 'KEYS', 'bank:money-execution:v1:*')
        require(len(keys) == 1, 'PERMIT_MISSING')
        permit = redis(server.port, 'GET', keys[0].decode())
        require(json.loads(permit)['state'] == 'PREPARED', 'PERMIT_NOT_PREPARED')
        await_events(root/'root/outbox.db', sid, 1)
        original_bytes = frozen_event_payloads(root/'root/outbox.db', sid)
        leaf.stop()
        nodes.remove(leaf)
        raw, frames = send(first_port, sid, '确认', False, original_task)
        http_failure(frames, original_task, 'REMOTE_UNAVAILABLE')
        (root/'failure-wire.txt').write_text(raw, encoding='utf-8')
        events = await_events(root/'root/outbox.db', sid, 2)
        failed_bytes = frozen_event_payloads(root/'root/outbox.db', sid)
        retained_event_payloads(original_bytes, failed_bytes, 1)
        after = state(first_port, original_task, sid)
        first.stop()
        nodes.remove(first)
        leaf2 = Node(root, 'leaf', 2, leaf_port, leaf_port, server.port, java_args, args.module, args.java, money_enabled=True)
        nodes.append(leaf2)
        report['leaf_restored_ready'] = leaf2.await_ready()
        if getattr(args, 'runtime_worktree', None) is not None: verify_runtime_classes(args.runtime_worktree, report['leaf_restored_ready'])
        report.update(before=before, after=after, leaf_before=leaf_before,
            leaf_after=request(f'http://127.0.0.1:{leaf_port}/owned/state?task={leaf_task}'),
            member=member, frozenRecoveryOrigin=batch['recoveryOrigin'], events=events)
        held_rearm_contract(report)
        require(redis(server.port, 'GET', keys[0].decode()) == permit, 'ORIGINAL_PERMIT_CHANGED')
        body_observation(body_rows(root), [report['leaf_ready']['pid'], report['leaf_restored_ready']['pid']], 0)
        contenders = []
        for stage, port in [(2, second_port), (3, third_port)]:
            node = Node(root, 'root', stage, port, leaf_port, server.port, java_args, args.module, args.java,
                        origin_observation=True, recovery_inspection=True, root_admission_barrier=True)
            nodes.append(node)
            ready = node.await_ready()
            if getattr(args, 'runtime_worktree', None) is not None: verify_runtime_classes(args.runtime_worktree, ready)
            contenders.append((node, port, ready))
        report['contenders'] = [ready for _, _, ready in contenders]
        with ThreadPoolExecutor(max_workers=2) as pool:
            jobs = [pool.submit(send, port, sid, '确认', False) for _, port, _ in contenders]
            deadline = time.monotonic()+25
            while True:
                ready_rows = [row for row in body_rows(root) if row.get('event') == 'ROOT_ADMISSION_READY']
                if len(ready_rows) == 2:
                    break
                require(not any(job.done() for job in jobs), 'CONTENDER_FINISHED_BEFORE_BARRIER')
                require(time.monotonic() < deadline, 'TWO_ROOT_BARRIER_NOT_REACHED')
                time.sleep(.02)
            require({row.get('pid') for row in ready_rows} == {ready['pid'] for _, _, ready in contenders}
                    and len({row.get('expectedDigest') for row in ready_rows}) == 1, 'BARRIER_DIFFERENT_EXPECTED')
            redis(server.port, 'SET', 'owned:root-admission:'+sid, 'release')
            replies = []
            for index, job in enumerate(jobs):
                wire, frames = job.result(timeout=100)
                (root/f'contender-{index}-wire.txt').write_text(wire, encoding='utf-8')
                terminal = [task for task in task_updates(frames) if task_state(task) in ('completed', 'failed')]
                require(bool(terminal), 'CONTENDER_NO_TERMINAL_TASK')
                replies.append(terminal[-1])
        require(sorted(task_state(task) for task in replies) == ['completed', 'failed'], 'CONTENDERS_NOT_ONE_SUCCESS')
        require(len({task['id'] for task in replies}) == 2 and all(task['id'] != original_task for task in replies), 'NEW_TASK_IDENTITY')
        rows = await_events(root/'root/outbox.db', sid, 4)
        require(len(rows) == 4 and rows[:2] == events
                and sorted(row['event_type'] for row in rows[2:]) == ['TURN_COMPLETED', 'TURN_FAILED'], 'RACE_FACT_COUNT')
        retained_event_payloads(failed_bytes, frozen_event_payloads(root/'root/outbox.db', sid), 2)
        completed = next(row for row in rows[2:] if row['event_type'] == 'TURN_COMPLETED')
        original_operation(completed['safe_projection'], batch['recoveryOrigin']['leaf'], 'confirm')
        require(redis(server.port, 'KEYS', 'bank:money-execution:v1:*') == keys
                and json.loads(redis(server.port, 'GET', keys[0].decode()))['state'] == 'CONSUMED', 'RACE_PERMIT')
        counts = body_observation(body_rows(root), [report['leaf_ready']['pid'], report['leaf_restored_ready']['pid']], 1)
        final_roots = [state(port, original_task, sid) for _, port, _ in contenders]
        require(all(task_state(item['task']) == 'failed' and item.get('shadow') is None
                    and item.get('corePending') is False for item in final_roots), 'RACE_ROOT_NOT_SETTLED')
        final_leaf = request(f'http://127.0.0.1:{leaf_port}/owned/state?task={leaf_task}')
        require(task_state(final_leaf['task']) == 'completed' and final_leaf.get('corePending') is False, 'RACE_LEAF_NOT_SETTLED')
        report.update(admission=admission_contract(body_rows(root), [ready['pid'] for _, _, ready in contenders], sid),
                      replies=replies, finalEvents=rows, finalRoots=final_roots, finalLeaf=final_leaf, **counts, complete=True)
    except BaseException as failure:
        primary = failure
        report.update(failure_type=type(failure).__name__,
                      failure_code=str(failure) if isinstance(failure, ContractFailure) else 'INFRASTRUCTURE_FAILURE')
    finally:
        for node in reversed(nodes):
            try:
                node.stop()
            except BaseException as cleanup:
                report['cleanup_errors'].append(type(cleanup).__name__)
        if server is not None:
            try:
                server.close(root)
            except BaseException as cleanup:
                report['cleanup_errors'].append(type(cleanup).__name__)
        report['actual_exits'] = [json.loads(p.read_text(encoding='utf-8')) for p in sorted(root.glob('*.exit.json'))]
        report['complete'] = report['complete'] and not report['cleanup_errors']
        (root/'summary.json').write_text(json.dumps(report, indent=2), encoding='utf-8')
    if report['cleanup_errors']:
        raise RuntimeError('OWNED_CLEANUP_FAILED') from primary
    if primary and not isinstance(primary, ContractFailure):
        raise primary
    return report


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('module', 'evidence', 'java', 'redis'):
        parser.add_argument('--'+name, type=Path, required=True)
    parser.add_argument('--runtime-worktree', type=Path)
    parser.add_argument('--runtime-build-summary', type=Path)
    args = parser.parse_args()
    args.module, args.evidence = args.module.resolve(), args.evidence.resolve()
    args.evidence.mkdir(parents=True, exist_ok=False)
    suite = ET.parse(args.module/'target/surefire-reports/TEST-com.bankdemo.jiuwen.result.BankConfirmationRecoveryProcessTest.xml').getroot()
    props = {item.get('name'): item.get('value') for item in suite.find('properties')}
    cp = normalize_classpath(props.get('surefire.test.class.path') or props.get('java.class.path') or '', args.module)
    cp = select_verified_runtime(args, cp)
    inputs = [*cp, args.module/'src', args.module/'pom.xml', Path(__file__),
        *[Path(__file__).with_name(name) for name in ('jiuwen_confirmation_joint_recovery.py', 'jiuwen_money_http.py',
         'jiuwen_shadow_first_create.py', 'jiuwen_restricted_recovery.py', 'jiuwen_restricted_recovery_crash.py')]]
    if args.runtime_build_summary is not None:
        inputs.extend([args.runtime_build_summary, args.runtime_build_summary.parent/'report-map.json'])
    before = dependency_snapshot(inputs)
    compiled = args.evidence/'fixture-classes'
    compiled.mkdir()
    compile_args = args.evidence/'javac.args'
    argfile(compile_args, ['-parameters', '-encoding', 'UTF-8', '-cp', os.pathsep.join(map(str, cp)), '-d', str(compiled),
                          str(args.module/'src/test/java/bankjoint/testsupport/BankJointRecoveryProcess.java'),
                          str(args.module/'src/test/java/bankjoint/testsupport/RootSettlementPause.java')])
    result = run_process([str(args.java.with_name('javac.exe')), '@'+str(compile_args)], args.evidence/'javac.log')
    (args.evidence/'javac.exit.json').write_text(json.dumps(result, indent=2), encoding='utf-8')
    require(result['actual_exit'] == 0, 'FRESH_FIXTURE_COMPILE_FAILED')
    java_args = args.evidence/'java.args'
    argfile(java_args, ['-cp', os.pathsep.join(map(str, [compiled, *cp]))])
    baseline = dependency_snapshot([*inputs, compiled, compile_args, java_args])
    report = dict(complete=False, scope='Owned real Redis/two-Root HTTP race; no candidate/native acceptance')
    report['runtimeOverlaySelected'] = args.runtime_worktree is not None
    code = 1
    try:
        report['case'] = scenario(args, java_args)
        select_verified_runtime(args, cp) # Recheck the exact full build after the real HTTP run.
        require(dependency_snapshot(inputs) == before
                and dependency_snapshot([*inputs, compiled, compile_args, java_args]) == baseline, 'SOURCE_OR_DEPENDENCY_DRIFT')
        report.update(sourceStable=True, complete=report['case']['complete'])
        code = 0 if report['complete'] else 3
    finally:
        report.update(actual_exit=code, input_sha256=baseline)
        (args.evidence/'summary.json').write_text(json.dumps(report, indent=2), encoding='utf-8')
    return code


if __name__ == '__main__':
    raise SystemExit(main())
