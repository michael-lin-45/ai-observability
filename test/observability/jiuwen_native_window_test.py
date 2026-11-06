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
import shutil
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

    def test_fresh_database_plan_requires_absent_owned_file_and_explicit_bootstrap(self):
        with tempfile.TemporaryDirectory() as directory:
            data=Path(directory); db=data/'database/observability'
            creds=dict(zip(self.m.BOOTSTRAP_KEYS,('owned-test-user',os.urandom(24).hex())))
            plan=self.m.database_launch_plan(db,data,True,False,creds)
            self.assertEqual(creds,plan['bootstrap'])
            self.assertNotIn('AUTO_SERVER',plan['url'])
            self.assertFalse(db.with_suffix('.mv.db').exists())
            with self.assertRaises(RuntimeError): self.m.database_launch_plan(db,data,True,False,{})
            with self.assertRaises(RuntimeError): self.m.database_launch_plan(db,data,True,True,creds)
            with self.assertRaises(RuntimeError): self.m.database_launch_plan(data.parent/'outside',data,True,False,creds)
            db.parent.mkdir(); db.with_suffix('.mv.db').write_bytes(b'old-database')
            with self.assertRaises(RuntimeError): self.m.database_launch_plan(db,data,True,False,creds)
            self.assertEqual(b'old-database',db.with_suffix('.mv.db').read_bytes())

    def test_existing_database_plan_never_supplies_bootstrap_credentials(self):
        with tempfile.TemporaryDirectory() as directory:
            data=Path(directory);db=data/'observability';db.with_suffix('.mv.db').write_bytes(b'copied-db')
            plan=self.m.database_launch_plan(db,data,False,False,{self.m.BOOTSTRAP_KEYS[1]:os.urandom(24).hex()})
            self.assertEqual({},plan['bootstrap'])
            self.assertIn('AUTO_SERVER=TRUE',plan['url'])

    def test_class_load_evidence_uses_new_owned_log_for_each_incarnation(self):
        command=['java','-Xmx128m','-jar','owned.jar']
        first,name=self.m.class_load_command(command,'a'*32)
        self.assertEqual('class-load-'+('a'*32)+'.log',name)
        self.assertLess(first.index(next(x for x in first if x.startswith('-Xlog:'))),first.index('-jar'))
        second,newname=self.m.class_load_command(first,'b'*32)
        self.assertNotEqual(name,newname);self.assertFalse(any(name in x for x in second))
        self.assertEqual(1,sum(x.startswith('-Xlog:') for x in second));self.assertFalse(any(x.startswith('-Xlog:') for x in command))
        with self.assertRaises(RuntimeError):self.m.class_load_command(command,'../external')

    def test_auxiliary_reranker_executes_exact_frozen_script(self):
        command=['python','mutable-source/mock_reranker.py','18099']
        frozen={'reranker/mock_reranker.py':{'path':'release/supporting-artifacts/reranker/mock_reranker.py'}}
        result=self.m.frozen_reranker_command(command,frozen)
        self.assertEqual(frozen['reranker/mock_reranker.py']['path'],result[1]);self.assertEqual('18099',result[2])
        self.assertEqual('mutable-source/mock_reranker.py',command[1])

    def test_frozen_ui_explicit_endpoint_profile_uses_only_owned_proxy_targets(self):
        lock = {'ui': {'mobile': {'root': 'frozen/mobile', 'mode': 'frozen-build'}},
                'frozen_artifacts': {'ui-runtime/node.exe': {'path': 'frozen/node.exe'},
                    'launcher/serve-jiuwen-frozen-ui.mjs': {'path': 'frozen/serve.mjs'}},
                'frozen_trees': {'ui-runtime': {'root': 'frozen/node_modules'}}}
        command, _, _ = self.m.ui_launch_spec(lock, 'mobile', 18478, Path('owned-data'),
                                             {'gateway': 18310, 'backend': 19090})
        self.assertEqual('http://127.0.0.1:18310', command[command.index('--gateway') + 1])
        self.assertEqual('http://127.0.0.1:19090', command[command.index('--observability') + 1])

    def test_legacy_sdk_query_requires_explicit_fresh_no_money_source_v2(self):
        baseline = {'legacySdkQueryBridge': 'readonly-root-v1'}
        profile = {'schema': 3, 'inputSourceMode': 'DELAY_REMOTE_FINAL_V2'}
        prop = 'OPENJIUWEN_SERVICE_QUERY_LEGACYSDKSTREAMENABLED'
        self.assertNotIn(prop, self.m.clean_money_environment({prop: 'true'}))
        self.assertIsNone(self.m.legacy_sdk_query_arg({}, profile, None, True))
        self.assertEqual('--openjiuwen.service.query.legacy-sdk-stream-enabled=true',
                         self.m.legacy_sdk_query_arg(baseline, profile, None, True))
        for selected, durable, money, fresh in (
                (baseline, profile, {}, True), (baseline, profile, None, False),
                (baseline, {'schema': 2}, None, True), ({'legacySdkQueryBridge': True}, profile, None, True)):
            with self.assertRaisesRegex(RuntimeError, 'LEGACY_SDK_QUERY_PROFILE_INVALID'):
                self.m.legacy_sdk_query_arg(selected, durable, money, fresh)

    def test_endpoint_declaration_cannot_fall_back_to_legacy_or_a_different_manifest(self):
        from types import SimpleNamespace
        with tempfile.TemporaryDirectory() as directory:
            manifest = Path(directory) / 'sut-manifest-experiment.json'
            manifest.write_text(json.dumps({'baseline': {'nativeEndpointProfile': {'path': 'config/native-endpoints.json'}}}))
            lock = {'candidateManifestSha256': self.m.digest(manifest)}
            with self.assertRaises(RuntimeError): self.m.native_window_endpoints(SimpleNamespace(), manifest, lock, 16381)
            ports = {'reranker': 18099, **{role: 18200 + i for i, role in enumerate(self.m.MONEY_ROLES)},
                     'gateway': 18310, 'backend': 19090, 'collectorGrpc': 14317, 'collectorHttp': 14318,
                     'collectorPrometheus': 19464, 'collectorHealth': 23133, 'collectorTelemetry': 18887,
                     'mobile': 18478, 'observability': 18765, 'redis': 16381}
            loader = SimpleNamespace(native_endpoints=lambda release, redis: ports)
            self.assertEqual(19090, self.m.native_window_endpoints(loader, manifest, lock, 16381)['backend'])
            lock['candidateManifestSha256'] = '0' * 64
            with self.assertRaises(RuntimeError): self.m.native_window_endpoints(loader, manifest, lock, 16381)

    def test_snapshot_java_comes_from_bound_source_lock_and_rejects_binary_drift(self):
        with tempfile.TemporaryDirectory() as directory:
            release = Path(directory); java = release / 'jdk/bin/java.exe'; java.parent.mkdir(parents=True)
            java.write_bytes(b'qualified-java')
            source = release / 'source-lock.json'
            source.write_text(json.dumps({'java':str(java),'executableInputs':{str(java):self.m.digest(java)}}))
            manifest = {'baseline':{'sourceMode':'snapshot','sourceLockSha256':self.m.digest(source)}}
            self.assertEqual(java, self.m.native_java(release, manifest))
            java.write_bytes(b'drift')
            with self.assertRaises(RuntimeError): self.m.native_java(release, manifest)
            manifest['baseline']['sourceLockSha256']='0'*64
            with self.assertRaises(RuntimeError): self.m.native_java(release, manifest)

    def test_deployment_loader_binds_generator_profile_and_collector_before_launch(self):
        spec=importlib.util.spec_from_file_location('deployment_fixture',PATH.with_name('jiuwen-durable-deployment.py'))
        generator=importlib.util.module_from_spec(spec); spec.loader.exec_module(generator)
        ports={'reranker':18099,**{r:18200+i for i,r in enumerate(self.m.MONEY_ROLES)},
               'gateway':18310,'backend':19090,'collectorGrpc':14317,'collectorHttp':14318,
               'collectorPrometheus':19464,'collectorHealth':23133,'collectorTelemetry':18887,
               'mobile':18478,'observability':18765,'redis':16381}
        with tempfile.TemporaryDirectory() as directory:
            release=Path(directory); (release/'config').mkdir()
            helper=release/'generator.py'; shutil.copyfile(PATH.with_name('jiuwen-durable-deployment.py'),helper)
            profile=release/'config/durable-push-profile.json'; profile.write_text(json.dumps(generator.public_profile(ports,'c'*64)))
            collector=release/'collector.json'
            source={'receivers':{'otlp':{'protocols':{'grpc':{},'http':{}}}},'exporters':{'otlp_http/json_backend':{},'prometheus':{}},'extensions':{'health_check':{}},'service':{'telemetry':{'metrics':{'readers':[{'pull':{'exporter':{'prometheus':{}}}}]}}}}
            collector.write_text(json.dumps(generator.collector_configuration(source,ports)))
            manifest=release/'sut-manifest-experiment.json'
            data={'baseline':{'nativeEndpointProfile':{},'durablePushDeployment':{'path':'config/durable-push-profile.json','sha256':self.m.digest(profile),'generatorSha256':self.m.digest(helper)}}}
            manifest.write_text(json.dumps(data))
            lock={'candidateManifestSha256':self.m.digest(manifest),'frozen_artifacts':{
                'launcher/jiuwen-durable-deployment.py':{'path':str(helper),'sha256':self.m.digest(helper)},
                'collector/config-demo.yaml':{'path':str(collector),'sha256':self.m.digest(collector)}}}
            loaded, declared=self.m.load_native_deployment(release,manifest,lock,ports)
            self.assertEqual('jiuwen-p02-137-no-money',declared['profileId'])
            self.assertTrue(callable(loaded.prepare_agent_environment))
            profile.write_text('{}')
            with self.assertRaises(RuntimeError): self.m.load_native_deployment(release,manifest,lock,ports)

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
