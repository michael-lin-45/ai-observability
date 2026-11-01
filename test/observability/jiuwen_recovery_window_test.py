"""Deployment boundary tests; synthetic artifacts do not prove native recovery."""
import copy
import hashlib
import importlib.util
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

ROOT = Path(__file__).resolve().parents[2]
ENTRY = ROOT / 'scripts/observability/run-jiuwen-recovery-window.py'
BASE = ROOT / 'scripts/observability/run-jiuwen-native-window.py'


def module(path, name):
    spec = importlib.util.spec_from_file_location(name, path)
    result = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(result)
    return result


class RecoveryWindowTest(unittest.TestCase):
    def setUp(self):
        self.m = module(ENTRY, 'recovery_window')
        self.base = module(BASE, 'original_window')
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)
        self.database = self.root / 'owned-db'
        self.database.with_suffix('.mv.db').write_bytes(b'owned-db-fixture')
        self.release = self.root / 'release'
        self.release.mkdir()
        self.evidence = self.root / 'evidence'
        self.evidence.mkdir()
        for phase in self.m.STAGES:
            self.put('evidence/' + phase + '/result.json', {'actual': 0})
        self.put('evidence/all-source-after.json', {'source': 'stable'})
        snapshot = {'schema': 1, 'capturePoint': 'after-five-successful-fresh-stages-before-freeze',
                    'compileWorktreeCommit': 'a' * 40,
                    'sourceAfterSha256': self.sha(self.evidence / 'all-source-after.json'),
                    'stageResultSha256': {p: self.sha(self.evidence / p / 'result.json') for p in self.m.STAGES},
                    'files': {'fixture.class': 'b' * 64}}
        self.put('release/output-attestation.json', snapshot)
        self.put('evidence/output-attestation.json', snapshot)
        digest = self.sha(self.release / 'output-attestation.json')
        controller = self.release / 'controller.py'
        controller.write_bytes(BASE.read_bytes())
        modules = {}
        for role in self.base.MONEY_ROLES:
            jar = self.release / ('bank-' + role + '-agent-runtime-0.1.2.jar')
            jar.write_bytes(b'synthetic-tool-fixture')
            modules['bank-' + role + '-agent-runtime'] = {'path': str(jar), 'sha256': self.sha(jar)}
        self.put('release/sut-manifest-experiment.json', {'baseline': {
            'outputAttestationSha256': digest, 'worktreeCommit': 'a' * 40}, 'modules': modules})
        self.put('release/role-lock.json', {'outputAttestationSha256': digest,
            'frozen_artifacts': {'launcher/run-jiuwen-native-window.py': {
                'path': str(controller), 'sha256': self.sha(controller)}}})
        self.put('evidence/build-summary.json', {'complete': True, 'outputAttestationSha256': digest,
            'manifestSha256': self.sha(self.release / 'sut-manifest-experiment.json'),
            'roleLockSha256': self.sha(self.release / 'role-lock.json')})
        self.profile = {'schema': 1, 'profileId': 'consumer-restricted-recovery-v1',
            'system_key': 'mobile-bank-jiuwen-java', 'producer': 'mobile-bank-jiuwen-java-e2e',
            'enabled_roles': ['intent'], 'redis_port': 16384,
            'manifest_sha256': self.sha(self.release / 'sut-manifest-experiment.json'),
            'role_lock_sha256': self.sha(self.release / 'role-lock.json'),
            'output_attestation_sha256': digest,
            'producer_summary_sha256': self.sha(self.evidence / 'build-summary.json'),
            'controller_sha256': self.sha(controller), 'overlay_sha256': self.sha(ENTRY)}
        self.profile_path = self.put('profile.json', self.profile)
        self.money = {'schema': 1, 'profileId': 'consumer-transfer-money-v1',
            'system_key': 'mobile-bank-jiuwen-java', 'enabled_roles': ['transfer'],
            'manifest_sha256': self.profile['manifest_sha256'],
            'role_lock_sha256': self.profile['role_lock_sha256'],
            'controller_sha256': self.profile['controller_sha256']}

    def put(self, name, value):
        path = self.root / name
        path.parent.mkdir(exist_ok=True, parents=True)
        path.write_text(json.dumps(value), encoding='utf-8')
        return path

    @staticmethod
    def sha(path):
        return hashlib.sha256(path.read_bytes()).hexdigest()

    def load(self):
        return self.m.load_profile(self.profile_path, self.release, ENTRY)

    def command(self, role):
        return ['java', '-jar', 'bank-' + role + '-agent-runtime-0.1.2.jar']

    def test_exact_profile_and_original_controller_identity(self):
        self.assertEqual(self.profile, self.load())
        controller = self.m.load_controller(self.profile, self.release)
        self.assertEqual(self.release / 'controller.py', Path(controller.__file__))
        self.assertEqual(self.sha(BASE), self.sha(Path(controller.__file__)))

    def test_closed_shape_and_binding_mutations(self):
        changes = [{'schema': True}, {'redis_port': True}, {'redis_port': 80},
                   {'producer': 'other'}, {'system_key': 'other'}, {'enabled_roles': ['transfer']},
                   {'extra': 'no'}, {'profileId': 'other'}]
        changes += [{key: '0' * 64} for key in self.profile if key.endswith('sha256')]
        for change in changes:
            with self.subTest(change=change):
                self.put('profile.json', {**self.profile, **change})
                with self.assertRaises(RuntimeError): self.load()

    def test_duplicate_keys_reject_and_missing_profile_is_not_an_opt_in(self):
        self.profile_path.write_text('{"schema":2,' + json.dumps(self.profile)[1:], encoding='utf-8')
        with self.assertRaises(RuntimeError): self.load()
        with self.assertRaises(RuntimeError): self.m.load_profile(None, self.release, ENTRY)

    def test_unqualified_missing_or_changed_producer_inputs_reject(self):
        changes = ['release/NOT_QUALIFIED.json', 'NOT_QUALIFIED.json',
                   'evidence/runtime/result.json', 'evidence/all-source-after.json',
                   'evidence/output-attestation.json', 'release/output-attestation.json']
        for name in changes:
            path = self.root / name
            old = path.read_bytes() if path.exists() else None
            self.put(name, {'mutated': True})
            with self.subTest(name=name), self.assertRaises(RuntimeError): self.load()
            if old is None: path.unlink()
            else: path.write_bytes(old)
        self.put('evidence/build-summary.json', {'complete': False})
        self.profile['producer_summary_sha256'] = self.sha(self.evidence / 'build-summary.json')
        self.put('profile.json', self.profile)
        with self.assertRaises(RuntimeError): self.load()

    def test_all_roles_enforce_separate_recovery_and_money_domains(self):
        for role in self.base.MONEY_ROLES:
            original = self.command(role)
            command, env = self.m.prepare_launch(role, original, {'MODEL_SETTING': 'kept'},
                                                self.profile, self.money, self.base.prepare_agent_launch)
            self.assertEqual(self.command(role), original)
            self.assertIn('--bank.restricted-recovery.enabled=' + str(role == 'intent').lower(), command)
            self.assertIn('--openjiuwen.service.a2a.original-wait.enabled=' + str(role == 'intent').lower(), command)
            self.assertIn('--bank.money-execution.enabled=' + str(role == 'transfer').lower(), command)
            self.assertEqual('16384', env['OPENJIUWEN_SERVICE_MIDDLEWARE_REDIS_DEFAULT_PORT'])
            self.assertEqual('kept', env['MODEL_SETTING'])
            self.assertEqual(role == 'intent', any(a.startswith('--openjiuwen.service.a2a.original-wait.producer=') for a in command))
        with self.assertRaises(RuntimeError):
            self.m.prepare_launch('intent', self.command('intent'), {}, self.profile, None, self.base.prepare_agent_launch)

    def test_relaxed_environment_removed_and_cli_conflicts_rejected(self):
        dirty = {'BANK_RESTRICTEDRECOVERY_ENABLED': 'true', 'OPENJIUWEN_SERVICE_A2A_ORIGINALWAIT_PRODUCER': 'other',
                 'OPENJIUWEN_SERVICE_MIDDLEWARE_REDIS_DEFAULT_PASSWORD': 'private-placeholder',
                 'SPRING_CONFIG_ADDITIONALLOCATION': 'other', 'SPRING_PROFILES_INCLUDE': 'other',
                 'JAVA_TOOL_OPTIONS': 'private-placeholder', 'SPRING_APPLICATION_JSON': 'private-placeholder',
                 'MODEL_SETTING': 'kept'}
        self.assertEqual({'MODEL_SETTING': 'kept'}, self.m.clean_environment(dirty, self.base.clean_money_environment))
        for arg in ['--bank.restrictedRecovery.enabled=true', '-Dopenjiuwen.service.a2a.original-wait.producer=other',
                    '--openjiuwen.service.middleware.redis.default.port=1', '--spring.config.location=other']:
            with self.subTest(arg=arg), self.assertRaises(RuntimeError):
                self.m.prepare_launch('intent', self.command('intent') + [arg], {}, self.profile, self.money, self.base.prepare_agent_launch)

    def test_install_keeps_frozen_module_file_and_original_money_loader(self):
        controller = self.m.load_controller(self.profile, self.release)
        original_file, loader = controller.__file__, controller.load_money_profile
        self.m.install(controller, self.profile)
        command, env = controller.prepare_agent_launch('intent', self.command('intent'), {}, self.money)
        self.assertIn('--bank.restricted-recovery.enabled=true', command)
        self.assertEqual(original_file, controller.__file__)
        self.assertIs(loader, controller.load_money_profile)
        self.assertEqual({}, controller.clean_money_environment({'BANK_RESTRICTED_RECOVERY_ENABLED': 'true'}))

    def test_receipt_is_create_only_and_resume_must_match(self):
        data = self.root / 'data'
        receipt = {'profile_sha256': self.sha(self.profile_path), 'controller': self.profile['controller_sha256']}
        self.m.bind_receipt(data, receipt, False)
        self.assertEqual(receipt, json.loads((data / 'deployment-inputs.json').read_text()))
        with self.assertRaises(RuntimeError): self.m.bind_receipt(data, receipt, False)
        self.m.bind_receipt(data, receipt, True)
        with self.assertRaises(RuntimeError): self.m.bind_receipt(data, {**receipt, 'controller': 'other'}, True)
        with self.assertRaises(RuntimeError): self.m.bind_receipt(self.root / 'absent', receipt, True)

    def test_verify_only_never_creates_data_or_spawns(self):
        money = self.put('money.json', self.money)
        data = self.root / 'not-created'
        args = ['--recovery-profile', str(self.profile_path), '--money-profile', str(money),
                '--release', str(self.release), '--data', str(data), '--database', str(self.database),
                '--redis-port', '16384', '--verify-only']
        with patch('subprocess.Popen', side_effect=AssertionError('NO_SPAWN')):
            self.m.main(args)
        self.assertFalse(data.exists())
        with patch('subprocess.Popen', side_effect=AssertionError('NO_SPAWN')), self.assertRaisesRegex(RuntimeError, 'PORT_MISMATCH'):
            self.m.main([value if value != '16384' else '16385' for value in args])

    def test_real_entrypoint_preserves_base_argv_and_records_overlay_identity(self):
        money = self.put('money.json', self.money)
        data = self.root / 'owned-data'
        captured = []
        controller = self.m.load_controller(self.profile, self.release)
        controller.main = lambda: captured.append(list(__import__('sys').argv))
        args = ['--recovery-profile=' + str(self.profile_path), '--money-profile', str(money),
                '--release', str(self.release), '--data', str(data), '--database', str(self.database), '--redis-port', '16384',
                '--workspace', str(ROOT), '--vault', str(self.root / 'vault')]
        with patch.object(self.m, 'load_controller', return_value=controller):
            self.m.main(args)
        self.assertEqual(1, len(captured))
        self.assertEqual([controller.__file__, *args[1:]], captured[0])
        receipt = json.loads((data / 'deployment-inputs.json').read_text())
        self.assertEqual(str(ENTRY), receipt['entrypoint'])
        self.assertEqual(str(Path(controller.__file__).resolve()), receipt['frozen_controller'])
        self.assertNotEqual(receipt['entrypoint'], receipt['frozen_controller'])

    def test_resume_cannot_redirect_backend_database_before_base_main(self):
        money = self.put('money.json', self.money)
        data = self.root / 'same-business-data'
        first, second = self.root / 'db-a', self.root / 'db-b'
        for database in (first, second): database.with_suffix('.mv.db').write_bytes(b'owned-db-fixture')
        controller = self.m.load_controller(self.profile, self.release)
        calls = []
        controller.main = lambda: calls.append('entered')
        args = ['--recovery-profile', str(self.profile_path), '--money-profile', str(money),
                '--release', str(self.release), '--data', str(data), '--redis-port', '16384',
                '--database', str(first)]
        with patch.object(self.m, 'load_controller', return_value=controller):
            self.m.main(args)
        # Bind the path, never its changing content. A legitimate DB write is OK.
        first.with_suffix('.mv.db').write_bytes(b'legitimate-runtime-write')
        controller = self.m.load_controller(self.profile, self.release)
        controller.main = lambda: calls.append('resumed')
        with patch.object(self.m, 'load_controller', return_value=controller):
            self.m.main([*args, '--resume-data'])
        with patch.object(self.m, 'load_controller', return_value=controller), self.assertRaisesRegex(RuntimeError, 'RESUME_BINDING_MISMATCH'):
            self.m.main([str(second) if value == str(first) else value for value in args] + ['--resume-data'])
        self.assertEqual(['entered', 'resumed'], calls)


if __name__ == '__main__': unittest.main()
