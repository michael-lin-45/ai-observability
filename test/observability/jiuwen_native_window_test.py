"""Ownership guards for the native acceptance supervisor; no services are started."""
import importlib.util
import json
import os
from pathlib import Path
import socket
import subprocess
import sys
import tempfile
import threading
import unittest
from unittest.mock import patch


PATH = Path(__file__).resolve().parents[2] / 'scripts/observability/run-jiuwen-native-window.py'


class Child:
    pid = 123
    def __init__(self): self.terminated = False
    def poll(self): return None
    def terminate(self): self.terminated = True
    def wait(self, timeout): return 0


class OwnershipTest(unittest.TestCase):
    def setUp(self):
        spec = importlib.util.spec_from_file_location('native_window', PATH)
        self.m = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(self.m)

    def test_frozen_ui_uses_built_assets_and_frozen_preview_tools(self):
        self.assertTrue(hasattr(self.m, 'ui_launch_spec'), 'frozen UI needs an asset-only launch selection')
        lock = {'ui': {'mobile': {'root': 'frozen/mobile', 'mode': 'frozen-build'}},
                'frozen_artifacts': {'ui-runtime/node.exe': {'path': 'frozen/node.exe'},
                                     'launcher/serve-jiuwen-frozen-ui.mjs': {'path': 'frozen/serve.mjs'}},
                'frozen_trees': {'ui-runtime': {'root': 'frozen/node_modules'}}}
        command, cwd, marker = self.m.ui_launch_spec(lock, 'mobile', 18478, Path('owned-data'))
        self.assertEqual('frozen/node.exe', command[0])
        self.assertIn(str(Path('frozen/serve.mjs')), command)
        self.assertIn(str(Path('frozen/mobile').resolve()), command)
        self.assertIn('mobile', command)
        self.assertEqual(Path('owned-data'), cwd)
        self.assertEqual(Path('frozen/serve.mjs'), marker)
        self.assertNotIn('--strictPort', command)  # strictness is fixed inside the versioned server
        with self.assertRaises(KeyError): self.m.ui_launch_spec({**lock, 'frozen_trees': {}}, 'mobile', 18478, cwd)

    def test_reused_pid_is_not_stopped(self):
        child = Child()
        with self.assertRaisesRegex(RuntimeError, 'PROCESS_IDENTITY_CHANGED'):
            self.m.stop_owned({'process': child, 'created': 10}, lambda pid: 11)
        self.assertFalse(child.terminated)

    def test_matching_owned_handle_can_stop(self):
        child = Child()
        self.m.stop_owned({'process': child, 'created': 10}, lambda pid: 10)
        self.assertTrue(child.terminated)

    def test_unknown_role_is_rejected_before_stop(self):
        with self.assertRaisesRegex(RuntimeError, 'ROLE_NOT_OWNED'):
            self.m.require_owned({}, 'external')

    def test_agent_card_or_old_discovery_is_not_recovery_ready(self):
        old = "Discovered remote agent 'transfer-agent'\n"
        self.assertFalse(self.m.registry_ready(old + 'Started IntentAgentApplication', len(old), ['transfer-agent']))
        self.assertFalse(self.m.registry_ready('Started IntentAgentApplication', 0, ['transfer-agent']))

    def test_fresh_root_discovery_is_required_for_each_remote(self):
        lines = "Discovered remote agent 'transfer-agent'\n"
        self.assertTrue(self.m.registry_ready(lines, 0, ['transfer-agent']))
        self.assertFalse(self.m.registry_ready(lines, 0, ['transfer-agent', 'balance-agent']))

    def test_missing_or_malformed_control_does_not_become_stop_all(self):
        for data in [{}, {'action': 'stop'}, {'id': 'r1', 'action': 'restart', 'roles': []},
                     {'id': 'r2', 'action': 'restart', 'roles': ['external']},
                     {'id': 'r3', 'action': 'stop', 'roles': ['intent', 'intent']}]:
            with self.subTest(data=data), self.assertRaises(ValueError):
                self.m.validate_control(data, {'intent': {}})

    def test_driver_reaches_requested_redis_and_rejects_empty_state_before_control(self):
        requests = []
        with socket.socket() as server, tempfile.TemporaryDirectory() as directory:
            server.bind(('127.0.0.1', 0)); server.listen(); server.settimeout(2)
            def receive():
                try:
                    connection, _ = server.accept()
                    with connection, connection.makefile('rb') as stream:
                        count = int(stream.readline()[1:]); parts = []
                        for _ in range(count):
                            size = int(stream.readline()[1:]); parts.append(stream.read(size)); stream.read(2)
                        requests.append(parts); connection.sendall(b'*0\r\n')
                except TimeoutError: pass
            thread = threading.Thread(target=receive, daemon=True); thread.start()
            root = Path(directory); (root / 'native/control').mkdir(parents=True)
            result = subprocess.run([sys.executable, str(PATH.parents[2] / 'test/observability/jiuwen_native_recovery_restart.py'),
                                     '--evidence', str(root), '--redis-port', str(server.getsockname()[1])],
                                    capture_output=True, encoding='utf-8', timeout=10,
                                    env=dict(os.environ, PYTHONUTF8='1'))
            thread.join(3)
            self.assertEqual([[b'KEYS', b'*']], requests)
            self.assertNotEqual(0, result.returncode)
            self.assertIn('PERSISTENT_STATE_ABSENT', result.stderr)
            self.assertNotIn('AttributeError', result.stderr)
            self.assertEqual([], list((root / 'native/control').iterdir()))

    def test_json_is_complete_before_final_name_is_published_and_never_overwrites(self):
        with tempfile.TemporaryDirectory() as directory:
            target = Path(directory) / 'r1.request.json'; original = os.rename
            def inspect(source, destination):
                self.assertFalse(target.exists())
                self.assertEqual({'id': 'r1'}, json.loads(Path(source).read_text(encoding='utf-8')))
                return original(source, destination)
            with patch.object(self.m.os, 'rename', side_effect=inspect):
                self.m.publish_json(target, {'id': 'r1'})
            with self.assertRaises(FileExistsError): self.m.publish_json(target, {'id': 'other'})
            self.assertEqual({'id': 'r1'}, json.loads(target.read_text(encoding='utf-8')))

    def test_duplicate_control_returns_original_result_without_repeating_actions(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / 'r1.request.json'; cache = {}; applied = []
            request = {'id': 'r1', 'action': 'restart', 'roles': ['intent']}
            for _ in range(2):
                path.write_text(json.dumps(request), encoding='utf-8')
                result = self.m.handle_control(path, {'intent': {}, 'transfer': {}}, applied.append, cache)
                self.assertEqual('DONE', result['state'])
            self.assertEqual([request], applied)
            original = path.with_name('r1.result.json').read_bytes()
            path.write_text(json.dumps(dict(request, roles=['transfer'])), encoding='utf-8')
            result = self.m.handle_control(path, {'intent': {}, 'transfer': {}}, applied.append, cache)
            self.assertEqual('CONTROL_ID_REUSE_CONFLICT', result['reason'])
            self.assertEqual([request], applied)
            self.assertEqual(original, path.with_name('r1.result.json').read_bytes())

    def test_result_publish_failure_retries_receipt_without_repeating_action(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / 'r1.request.json'; cache = {}; applied = []
            request = {'id': 'r1', 'action': 'stop', 'roles': ['transfer']}
            path.write_text(json.dumps(request), encoding='utf-8')
            with patch.object(self.m, 'publish_json', side_effect=OSError('owned disk unavailable')):
                result = self.m.handle_control(path, {'transfer': {}}, applied.append, cache)
            self.assertEqual('CONTROL_FILE_ERROR', result['reason'])
            self.assertTrue(path.exists())
            self.assertEqual('DONE', self.m.handle_control(path, {'transfer': {}}, applied.append, cache)['state'])
            self.assertEqual([request], applied)

    def test_archive_failure_isolated_and_completed_action_is_not_repeated(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / 'r1.request.json'; cache = {}; applied = []
            request = {'id': 'r1', 'action': 'stop', 'roles': ['transfer']}
            path.write_text(json.dumps(request), encoding='utf-8')
            with patch.object(self.m, 'archive_request', side_effect=OSError('owned archive locked')):
                result = self.m.handle_control(path, {'transfer': {}}, applied.append, cache)
            self.assertEqual('DONE', result['state'])
            self.assertEqual('OSError', result['archive_error'])
            self.assertEqual('DONE', self.m.handle_control(path, {'transfer': {}}, applied.append, cache)['state'])
            self.assertEqual([request], applied)

    def test_control_response_must_match_exact_request_id(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / 'r1.result.json'
            path.write_text(json.dumps({'id': 'different', 'state': 'DONE'}), encoding='utf-8')
            with self.assertRaisesRegex(RuntimeError, 'CONTROL_RESPONSE_ID_MISMATCH'):
                self.m.read_control_result(path, 'r1')

    def test_resume_requires_same_manifest_and_all_previous_owners_stopped(self):
        state = {'manifest_sha256': 'candidate', 'supervisor_pid': 1, 'supervisor_created': 10,
                 'processes': {'intent': {'pid': 2, 'created': 20}}}
        with self.assertRaisesRegex(RuntimeError, 'PRIOR_OWNER_RUNNING'):
            self.m.validate_resume(state, 'candidate', lambda pid: {1: 11, 2: 20}[pid])
        with self.assertRaisesRegex(RuntimeError, 'RESUME_MANIFEST_MISMATCH'):
            self.m.validate_resume(state, 'other', lambda pid: 0)
        def stopped(pid): raise ProcessLookupError()
        self.m.validate_resume(state, 'candidate', stopped)


if __name__ == '__main__': unittest.main()
