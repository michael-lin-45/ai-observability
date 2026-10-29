"""Real owned child exit receipts; no bank, token, shared service or DB access."""
import importlib.util
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import time
import unittest
from unittest.mock import patch


PATH = Path(__file__).resolve().parents[2] / 'scripts/observability/run-jiuwen-native-window.py'


class ControlExitTest(unittest.TestCase):
    def setUp(self):
        spec = importlib.util.spec_from_file_location('control_exit_window', PATH)
        self.m = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(self.m)
        self.directory = tempfile.TemporaryDirectory()
        self.addCleanup(self.directory.cleanup)
        self.root = Path(self.directory.name)
        self.children = []
        self.addCleanup(self.stop_children)
        self.owned = {}
        self.spawned = []

    def stop_children(self):
        for child in self.children:
            if child.poll() is None:
                child.terminate()
            child.wait(timeout=10)

    def child(self, role, mode='live'):
        script = self.root / (role + '.py')
        script.write_text('import sys,time\nfrom pathlib import Path\n'
                          'Path(sys.argv[1]).touch()\n'
                          'if sys.argv[2] == "exit7": sys.exit(7)\n'
                          'if sys.argv[2] == "gatedExit7":\n'
                          ' while not Path(sys.argv[1]+".exit").exists(): time.sleep(.005)\n'
                          ' sys.exit(7)\n'
                          'time.sleep(120)\n', encoding='utf-8')
        ready = self.root / (role + '.ready')
        command = [sys.executable, str(script), str(ready), mode]
        proc = subprocess.Popen(command, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        self.children.append(proc)
        timestamp = self.m.created(proc.pid)
        deadline = time.monotonic() + 10
        while not ready.exists():
            if time.monotonic() > deadline:
                self.fail('owned fixture did not become ready')
            time.sleep(.005)
        item = dict(process=proc, created=timestamp, command=command, cwd=str(self.root),
                    env=dict(os.environ), artifact=str(script), sha256=self.m.digest(script))
        self.owned[role] = item
        return item

    def spawn(self, role, command, cwd, env, artifact):
        proc = subprocess.Popen(command, cwd=cwd, env=env,
                                stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        self.children.append(proc)
        item = dict(process=proc, created=self.m.created(proc.pid), command=command,
                    cwd=cwd, env=env, artifact=artifact, sha256=self.m.digest(artifact))
        self.owned[role] = item
        self.spawned.append(role)
        return proc

    def perform(self, request, **kwargs):
        return self.m.perform_control(request, self.owned, self.spawn, **kwargs)

    def test_already_exited_child_keeps_real_nonzero_exit(self):
        item = self.child('old', 'exit7')
        self.assertEqual(7, item['process'].wait(timeout=10))
        with patch.object(item['process'], 'terminate') as terminate:
            result = self.m.stop_owned(item)
        self.assertEqual(7, result['exit_code'])
        self.assertEqual(item['process'].pid, result['pid'])
        self.assertEqual(item['created'], result['created'])
        self.assertEqual('ALREADY_EXITED', result['method'])
        terminate.assert_not_called()

    def test_live_stop_records_wait_exit_instead_of_fabricating_zero(self):
        item = self.child('live')
        result = self.m.stop_owned(item)
        self.assertIsNotNone(item['process'].returncode)
        self.assertEqual(item['process'].returncode, result['exit_code'])
        self.assertEqual('TERMINATED', result['method'])
        self.assertEqual('EXITED', result['state'])

    def test_restart_has_old_exit_and_new_identity_without_claiming_readiness(self):
        item = self.child('restart')
        response = self.perform(dict(action='restart', roles=['restart']))
        row = response['outcomes'][0]
        self.assertEqual('DONE', response['state'])
        self.assertEqual(item['process'].pid, row['previous']['pid'])
        self.assertEqual(item['process'].returncode, row['previous']['exit_code'])
        self.assertNotEqual(row['previous']['pid'], row['current']['pid'])
        self.assertEqual(self.owned['restart']['created'], row['current']['created'])
        self.assertIsNone(row['current']['exit_code'])
        self.assertEqual('RUNNING_AT_CHECK', row['current']['state'])

    def test_start_retains_previous_exit_seven(self):
        item = self.child('start', 'exit7')
        item['process'].wait(timeout=10)
        item['command'][-1] = 'live'
        row = self.perform(dict(action='start', roles=['start']))['outcomes'][0]
        self.assertEqual(7, row['previous']['exit_code'])
        self.assertIsNone(row['current']['exit_code'])

    def test_partial_failure_preserves_completed_roles_and_skips_the_rest(self):
        first = self.child('first')
        second = self.child('second')
        third = self.child('third')
        Path(second['artifact']).write_text('# artifact drift\n', encoding='utf-8')
        response = self.perform(dict(action='restart', roles=['first', 'second', 'third']))
        self.assertEqual('FAILED', response['state'])
        self.assertEqual(['first', 'second'], [row['role'] for row in response['outcomes']])
        self.assertEqual('DONE', response['outcomes'][0]['state'])
        self.assertEqual(first['process'].returncode, response['outcomes'][0]['previous']['exit_code'])
        self.assertIn('ARTIFACT_CHANGED', response['outcomes'][1]['reason'])
        self.assertIsNotNone(response['outcomes'][1]['previous']['exit_code'])
        self.assertIsNone(third['process'].poll())
        self.assertEqual(['first'], self.spawned)

    def test_changed_pid_identity_does_not_stop_child_or_invent_exit(self):
        item = self.child('identity')
        with patch.object(item['process'], 'terminate') as terminate:
            response = self.perform(dict(action='stop', roles=['identity']), identity=lambda pid: -1)
        self.assertEqual('FAILED', response['state'])
        self.assertIn('PROCESS_IDENTITY_CHANGED', response['outcomes'][0]['reason'])
        self.assertIsNone(response['outcomes'][0]['previous']['exit_code'])
        terminate.assert_not_called()

    def test_wait_timeout_is_failure_with_unobserved_exit_null(self):
        item = self.child('timeout')
        with patch.object(item['process'], 'terminate'), patch.object(
                item['process'], 'wait', side_effect=subprocess.TimeoutExpired('owned', 30)):
            response = self.perform(dict(action='stop', roles=['timeout']))
        self.assertEqual('FAILED', response['state'])
        self.assertIn('TimeoutExpired', response['outcomes'][0]['reason'])
        self.assertIsNone(response['outcomes'][0]['previous']['exit_code'])
        self.assertEqual('RUNNING_AT_CHECK', response['outcomes'][0]['previous']['state'])

    def test_start_that_has_already_exited_is_failure_with_actual_code(self):
        item = self.child('early', 'exit7')
        item['process'].wait(timeout=10)
        original = self.spawn
        def exited_spawn(*args):
            proc = original(*args)
            proc.wait(timeout=10)
            return proc
        response = self.m.perform_control(dict(action='start', roles=['early']), self.owned, exited_spawn)
        self.assertEqual('FAILED', response['state'])
        self.assertEqual(7, response['outcomes'][0]['current']['exit_code'])
        self.assertIn('OWNED_CHILD_EXITED', response['outcomes'][0]['reason'])

    def test_later_exit_is_observed_without_overwriting_the_original_receipt(self):
        item = self.child('later', 'exit7')
        item['process'].wait(timeout=10)
        item['command'][-1] = 'gatedExit7'
        response = self.perform(dict(action='start', roles=['later']))
        initial = json.dumps(response, sort_keys=True)
        self.assertIsNone(response['outcomes'][0]['current']['exit_code'])
        (self.root / 'later.ready.exit').touch()
        self.owned['later']['process'].wait(timeout=10)
        after = self.m.process_evidence(self.owned['later'])
        self.assertEqual(7, after['exit_code'])
        self.assertEqual('EXITED', after['state'])
        self.assertEqual(initial, json.dumps(response, sort_keys=True))

    def test_action_error_never_serializes_commands_or_arbitrary_exception_text(self):
        self.child('safe')
        with patch.object(self.owned['safe']['process'], 'terminate'), patch.object(
                self.owned['safe']['process'], 'wait', side_effect=subprocess.TimeoutExpired(
                    ['python', 'PRIVATE_CANARY_NOT_A_SECRET'], 30)):
            response = self.perform(dict(action='stop', roles=['safe']))
        self.assertEqual('FAILED', response['state'])
        self.assertNotIn('PRIVATE_CANARY_NOT_A_SECRET', json.dumps(response))
        self.assertNotIn('command', response['outcomes'][0])
        self.assertNotIn('env', response['outcomes'][0])

    def test_partial_failure_receipt_is_cached_without_restarting_successful_role(self):
        self.child('one')
        second = self.child('two')
        Path(second['artifact']).write_text('# drift\n', encoding='utf-8')
        path = self.root / 'partial.request.json'
        request = dict(id='partial', action='restart', roles=['one', 'two'])
        cache = {}
        path.write_text(json.dumps(request), encoding='utf-8')
        original = self.m.handle_control(path, self.owned, self.perform, cache)
        path.write_text(json.dumps(request), encoding='utf-8')
        repeated = self.m.handle_control(path, self.owned, self.perform, cache)
        self.assertEqual('FAILED', repeated['state'])
        self.assertEqual(original, repeated)
        self.assertEqual(2, len(repeated['outcomes']))
        self.assertEqual(['one'], self.spawned)

    def test_result_publish_retry_reuses_exact_real_exit_receipt(self):
        self.child('cached')
        path = self.root / 'cache1.request.json'
        request = dict(id='cache1', action='restart', roles=['cached'])
        path.write_text(json.dumps(request), encoding='utf-8')
        cache = {}
        with patch.object(self.m, 'publish_json', side_effect=OSError('fixture disk fault')):
            result = self.m.handle_control(path, self.owned, self.perform, cache)
        self.assertEqual('CONTROL_FILE_ERROR', result['reason'])
        original = json.dumps(cache['cache1'], sort_keys=True)
        result = self.m.handle_control(path, self.owned, self.perform, cache)
        self.assertEqual(original, json.dumps(result, sort_keys=True))
        self.assertEqual(original, json.dumps(json.loads(path.with_name('cache1.result.json').read_text()), sort_keys=True))
        self.assertEqual(['cached'], self.spawned)

    def test_driver_requires_per_role_exit_evidence_instead_of_bare_done(self):
        for response in [dict(state='DONE'), dict(state='DONE', outcomes=[]),
                         dict(state='DONE', outcomes=[dict(role='intent', action='stop', state='DONE',
                              previous=dict(pid=1, created=1, state='EXITED', exit_code=None))])]:
            with self.subTest(response=response), self.assertRaisesRegex(RuntimeError, 'CONTROL_EVIDENCE_INVALID'):
                self.m.validate_action_evidence(response, 'stop', ['intent'])

    def test_driver_accepts_actual_restart_receipt_and_rejects_wrong_action(self):
        self.child('client')
        response = self.perform(dict(action='restart', roles=['client']))
        self.m.validate_action_evidence(response, 'restart', ['client'])
        with self.assertRaisesRegex(RuntimeError, 'CONTROL_EVIDENCE_INVALID'):
            self.m.validate_action_evidence(response, 'stop', ['client'])

    def test_spawn_registration_then_publish_failure_keeps_new_handle_and_is_not_retried(self):
        old = self.child('registered')
        untouched = self.child('untouched')
        def failing_spawn(*args):
            self.spawn(*args)
            raise OSError('FIXTURE_STATE_PUBLISH_CANARY')
        def perform(request):
            return self.m.perform_control(request, self.owned, failing_spawn)
        path = self.root / 'registration.request.json'
        request = dict(id='registration', action='restart', roles=['registered', 'untouched'])
        path.write_text(json.dumps(request), encoding='utf-8')
        cache = {}
        first = self.m.handle_control(path, self.owned, perform, cache)
        row = first['outcomes'][0]
        self.assertEqual('FAILED', first['state'])
        self.assertEqual(old['process'].returncode, row['previous']['exit_code'])
        self.assertEqual(self.owned['registered']['process'].pid, row['current']['pid'])
        self.assertEqual(self.owned['registered']['created'], row['current']['created'])
        self.assertIsNone(row['current']['exit_code'])
        self.assertIsNone(untouched['process'].poll())
        self.assertEqual(1, len(first['outcomes']))
        self.assertNotIn('FIXTURE_STATE_PUBLISH_CANARY', json.dumps(first))
        path.write_text(json.dumps(request), encoding='utf-8')
        repeated = self.m.handle_control(path, self.owned, perform, cache)
        self.assertEqual(first, repeated)
        self.assertEqual(['registered'], self.spawned)


if __name__ == '__main__':
    unittest.main()
