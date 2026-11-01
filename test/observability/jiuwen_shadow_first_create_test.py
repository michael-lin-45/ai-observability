import copy
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from unittest import mock

import jiuwen_shadow_first_create as subject
from jiuwen_shadow_first_create import Rejected, oracle


def fixture(phase='current', preferred='A'):
    spec = dict(phase=phase, preferred=preferred, run='owned', pid=123,
                coordinatorSource='owned-current.jar', storeSource='owned-current.jar')
    def task(writer):
        return json.dumps({'task':dict(id='shadow:bank:parent-owned', contextId='sid-owned',
            status=dict(state='TASK_STATE_INPUT_REQUIRED'), metadata={'_remote_batch': dict(
                batchId='batch-'+writer+'-owned', parentTaskId='parent-owned', state='WAITING_INPUT', resume=True,
                request=dict(conversationId='sid-owned', messages=[dict(role='user',content='request-'+writer)]),
                inputBoundary=dict(version='1', producer='r37-owned', session_id='sid-owned',
                                   turn_id='turn-'+writer+'-owned'),
                members=[dict(toolCallId='call-'+writer, toolName='a2a_delegate', agentName='leaf-'+writer,
                              inputPrompt='prompt-'+writer)])})})
    legacy = phase == 'legacy'
    other = 'B' if preferred == 'A' else 'A'
    winner = other if legacy else preferred
    observations = {writer: dict(nullReadsBeforeCreate=[True, True], saveCalls=1 if legacy else 0,
        casNewCalls=0 if legacy else 1, casResult=None if legacy else writer == preferred,
        attemptedRaw=task(writer)) for writer in ('A', 'B')}
    report = dict(schemaVersion=1, pid=123, run='owned', preferred=preferred,
        coordinatorSource=spec['coordinatorSource'], storeSource=spec['storeSource'],
        independentPools=True, remoteCalls=0, firstReadsRendezvoused=True, createsRendezvoused=True,
        observations=observations,
        outcomes={writer: {'kind':'OK'} if legacy or writer==preferred else dict(
            kind='FENCED', type='java.lang.IllegalStateException', code='REMOTE_BATCH_SHADOW_FENCED')
            for writer in ('A','B')},
        anchors={writer: task(writer) if legacy or writer==preferred else None for writer in ('A','B')},
        storedRaw=task(winner), singleWinner=not legacy,
        verdict='FIRST_CREATE_SINGLE_WINNER_VIOLATED' if legacy else 'SINGLE_WINNER')
    return report, spec, 3 if legacy else 0


class FirstCreateOracleTest(unittest.TestCase):
    def test_historical_red_and_both_current_winners(self):
        for phase, preferred in [('legacy','A'),('current','A'),('current','B')]:
            with self.subTest(phase=phase, preferred=preferred):
                result = oracle(*fixture(phase, preferred))
                self.assertEqual('B' if phase=='legacy' else preferred, result['winner'])

    def test_missing_boundary_or_nonactual_null_reads_cannot_pass(self):
        for mutate in [lambda r:r.update(firstReadsRendezvoused=False),
                       lambda r:r.update(createsRendezvoused=False),
                       lambda r:r['observations']['A'].update(nullReadsBeforeCreate=[]),
                       lambda r:r['observations']['B'].update(nullReadsBeforeCreate=[True,False]),
                       lambda r:r['observations']['A'].update(nullReadsBeforeCreate=[1,1])]:
            report,spec,code=fixture();mutate(report)
            with self.assertRaises(Rejected):oracle(report,spec,code)

    def test_two_winners_two_losers_or_fake_fenced_cannot_pass(self):
        for outcome in [dict(kind='OK'),dict(kind='FENCED',type='RuntimeException',code='REMOTE_BATCH_SHADOW_FENCED'),
                        dict(kind='FENCED',type='java.lang.IllegalStateException',code='OTHER')]:
            report,spec,code=fixture();report['outcomes']['B']=outcome
            with self.assertRaises(Rejected):oracle(report,spec,code)
        report,spec,code=fixture();report['outcomes']['A']=copy.deepcopy(report['outcomes']['B'])
        with self.assertRaises(Rejected):oracle(report,spec,code)

    def test_wrong_winner_or_anchor_and_loser_adoption_cannot_pass(self):
        for mutate in [lambda r:r.update(storedRaw=r['observations']['B']['attemptedRaw']),
                       lambda r:r['anchors'].update(B=r['anchors']['A']),
                       lambda r:r['anchors'].update(A=r['observations']['B']['attemptedRaw'])]:
            report,spec,code=fixture();mutate(report)
            with self.assertRaises(Rejected):oracle(report,spec,code)

    def test_batch_turn_member_and_context_mix_cannot_pass_even_when_raw_and_anchor_agree(self):
        for kind in ['batch','turn','member','context']:
            report,spec,code=fixture();envelope=json.loads(report['storedRaw']);value=envelope['task'];batch=value['metadata']['_remote_batch']
            if kind=='batch':batch['batchId']='batch-B-owned'
            if kind=='turn':batch['inputBoundary']['turn_id']='turn-B-owned'
            if kind=='member':batch['members'][0]['toolCallId']='call-B'
            if kind=='context':value['contextId']='sid-other'
            raw=json.dumps(envelope);report['storedRaw']=raw;report['anchors']['A']=raw
            report['observations']['A']['attemptedRaw']=raw
            with self.assertRaises(Rejected):oracle(report,spec,code)

    def test_save_bypass_or_false_cas_result_cannot_pass(self):
        for changes in [dict(saveCalls=1),dict(casNewCalls=0),dict(casResult=False),dict(casResult=1)]:
            report,spec,code=fixture();report['observations']['A'].update(changes)
            with self.assertRaises(Rejected):oracle(report,spec,code)

    def test_wrong_exit_or_code_source_pid_or_remote_call_cannot_pass(self):
        for changes in [dict(coordinatorSource='wrong.jar'),dict(storeSource='wrong.jar'),dict(pid=124),
                        dict(independentPools=False),dict(remoteCalls=1),dict(remoteCalls=False)]:
            report,spec,code=fixture();report.update(changes)
            with self.assertRaises(Rejected):oracle(report,spec,code)
        for code in [1,3,False]:
            report,spec,_=fixture()
            with self.assertRaises(Rejected):oracle(report,spec,code)

    def test_malformed_empty_or_duplicate_raw_json_is_controlled_failure(self):
        for raw in ['', '[]', '{', '{"id":1,"id":2}', '{"status":[],"metadata":{}}']:
            report,spec,code=fixture();report['observations']['A']['attemptedRaw']=raw
            with self.assertRaises(Rejected):oracle(report,spec,code)
        for value in [None,[],{}]:
            _,spec,code=fixture()
            with self.assertRaises(Rejected):oracle(value,spec,code)


class FirstCreateDriverSafetyTest(unittest.TestCase):
    def test_classpath_empty_entries_are_removed_and_relative_entries_are_frozen(self):
        with tempfile.TemporaryDirectory() as name:
            root=Path(name);(root/'test-classes').mkdir();jar=root/'owned.jar';jar.write_bytes(b'jar')
            raw=os.pathsep.join(['','test-classes',str(jar),''])
            self.assertEqual([root/'test-classes',jar],subject.normalize_classpath(raw,root))

    def test_directory_dependency_add_replace_and_delete_are_all_detected(self):
        with tempfile.TemporaryDirectory() as name:
            root=Path(name);folder=root/'test-classes';folder.mkdir()
            (folder/'mapper.class').write_bytes(b'original')
            baseline=subject.dependency_snapshot([folder])
            (folder/'mapper.class').write_bytes(b'replacement')
            self.assertNotEqual(baseline,subject.dependency_snapshot([folder]),'REPLACED_CLASS_MUST_NOT_BE_STABLE')
            baseline=subject.dependency_snapshot([folder]);(folder/'extra.class').write_bytes(b'added')
            self.assertNotEqual(baseline,subject.dependency_snapshot([folder]),'ADDED_CLASS_MUST_NOT_BE_STABLE')
            baseline=subject.dependency_snapshot([folder]);(folder/'extra.class').unlink()
            self.assertNotEqual(baseline,subject.dependency_snapshot([folder]),'REMOVED_CLASS_MUST_NOT_BE_STABLE')

    def test_interrupt_or_wait_error_reaps_real_child_and_preserves_primary_error(self):
        for primary in [KeyboardInterrupt(), OSError('owned wait failure')]:
            with self.subTest(error=type(primary).__name__), tempfile.TemporaryDirectory() as name:
                children=[];real_popen=subprocess.Popen
                def launch(*args,**kwargs):
                    child=real_popen(*args,**kwargs);children.append(child);real_wait=child.wait
                    count=0
                    def interrupted_wait(*a,**kw):
                        nonlocal count
                        count+=1
                        if count==1:raise primary
                        return real_wait(*a,**kw)
                    child.wait=interrupted_wait
                    return child
                log=Path(name)/'child.log'
                try:
                    with mock.patch.object(subject.subprocess,'Popen',side_effect=launch):
                        with self.assertRaises(type(primary)) as raised:
                            subject.run_process([sys.executable,'-c','import time; time.sleep(30)'],log)
                    self.assertIs(raised.exception,primary)
                    self.assertIsNotNone(children[0].poll(),'CANCELLED_DRIVER_MUST_REAP_OWNED_CHILD')
                    actual=json.loads(log.with_suffix('.exit.json').read_text())
                    self.assertEqual(children[0].pid,actual['pid']);self.assertIs(type(actual['actual_exit']),int)
                finally:
                    for child in children:
                        if child.poll() is None:child.kill()
                        child.wait(timeout=10)

    def test_second_wait_failure_still_records_confirmed_child_exit(self):
        with tempfile.TemporaryDirectory() as name:
            children=[];real_popen=subprocess.Popen
            def launch(*args,**kwargs):
                child=real_popen(*args,**kwargs);children.append(child);real_wait=child.wait;count=0
                def failing_wait(*a,**kw):
                    nonlocal count
                    count+=1
                    if count==1:raise subprocess.TimeoutExpired('owned',0)
                    if count==2:raise OSError('owned second wait error')
                    return real_wait(*a,**kw)
                child.wait=failing_wait
                return child
            log=Path(name)/'child.log'
            try:
                with mock.patch.object(subject.subprocess,'Popen',side_effect=launch):
                    with self.assertRaises(Rejected):
                        subject.run_process([sys.executable,'-c','import time; time.sleep(30)'],log)
                actual=json.loads(log.with_suffix('.exit.json').read_text())
                self.assertTrue(actual['timedOut']);self.assertIs(type(actual['actual_exit']),int)
                self.assertIsNotNone(children[0].poll())
            finally:
                for child in children:
                    if child.poll() is None:child.kill()
                    child.wait(timeout=10)

    def test_failed_launch_is_recorded_and_original_exception_is_preserved(self):
        with tempfile.TemporaryDirectory() as name:
            log=Path(name)/'child.log';failure=OSError('owned spawn failure')
            with mock.patch.object(subject.subprocess,'Popen',side_effect=failure):
                with self.assertRaises(OSError) as raised:subject.run_process(['owned-not-started'],log)
            self.assertIs(raised.exception,failure)
            actual=json.loads(log.with_suffix('.exit.json').read_text())
            self.assertIsNone(actual['pid']);self.assertIsNone(actual['actual_exit'])


if __name__ == '__main__':
    unittest.main()
