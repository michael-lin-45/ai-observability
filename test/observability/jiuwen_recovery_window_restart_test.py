"""Installed M35 recovery commands stay intact across the original restart.

Synthetic owned records and a fake spawn do not start Java, Redis, or a window.
"""
import hashlib
import importlib.util
import json
import os
from pathlib import Path
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[2]
ENTRY = ROOT / 'scripts/observability/run-jiuwen-recovery-window.py'
BASE = ROOT / 'scripts/observability/run-jiuwen-native-window.py'
REDIS_PORT = 16384


def module(path, name):
    spec = importlib.util.spec_from_file_location(name, path)
    result = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(result)
    return result


class Process:
    def __init__(self, pid):
        self.pid = pid
        self.code = None

    def poll(self):
        return self.code

    def terminate(self):
        self.code = 1

    def wait(self, timeout=None):
        return self.code


class RecoveryWindowRestartTest(unittest.TestCase):
    def setUp(self):
        self.overlay = module(ENTRY, 'installed_recovery_overlay')
        self.original = module(BASE, 'original_restart_control')
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)
        self.release = self.root / 'release'
        self.release.mkdir()
        self.evidence = self.root / 'evidence'
        self.evidence.mkdir()
        for phase in self.overlay.STAGES:
            self.put('evidence/' + phase + '/result.json', {'actual': 0})
        self.put('evidence/all-source-after.json', {'source': 'stable'})
        snapshot = {'schema': 1, 'capturePoint': 'after-five-successful-fresh-stages-before-freeze',
                    'compileWorktreeCommit': 'a' * 40,
                    'sourceAfterSha256': self.sha(self.evidence / 'all-source-after.json'),
                    'stageResultSha256': {p: self.sha(self.evidence / p / 'result.json') for p in self.overlay.STAGES},
                    'files': {'fixture.class': 'b' * 64}}
        self.put('release/output-attestation.json', snapshot)
        self.put('evidence/output-attestation.json', snapshot)
        digest = self.sha(self.release / 'output-attestation.json')
        controller_path = self.release / 'controller.py'
        controller_path.write_bytes(BASE.read_bytes())
        modules = {}
        self.jars = {}
        for role in self.original.MONEY_ROLES:
            jar = self.release / ('bank-' + role + '-agent-runtime-0.1.2.jar')
            jar.write_bytes(b'synthetic-restart-fixture')
            self.jars[role] = jar
            modules['bank-' + role + '-agent-runtime'] = {'path': str(jar), 'sha256': self.sha(jar)}
        self.put('release/sut-manifest-experiment.json', {'baseline': {
            'outputAttestationSha256': digest, 'worktreeCommit': 'a' * 40}, 'modules': modules})
        self.put('release/role-lock.json', {'outputAttestationSha256': digest,
            'frozen_artifacts': {'launcher/run-jiuwen-native-window.py': {
                'path': str(controller_path), 'sha256': self.sha(controller_path)}}})
        self.put('evidence/build-summary.json', {'complete': True, 'outputAttestationSha256': digest,
            'manifestSha256': self.sha(self.release / 'sut-manifest-experiment.json'),
            'roleLockSha256': self.sha(self.release / 'role-lock.json')})
        self.profile = {'schema': 1, 'profileId': 'consumer-restricted-recovery-v1',
            'system_key': 'mobile-bank-jiuwen-java', 'producer': 'mobile-bank-jiuwen-java-e2e',
            'enabled_roles': ['intent'], 'redis_port': REDIS_PORT,
            'manifest_sha256': self.sha(self.release / 'sut-manifest-experiment.json'),
            'role_lock_sha256': self.sha(self.release / 'role-lock.json'),
            'output_attestation_sha256': digest,
            'producer_summary_sha256': self.sha(self.evidence / 'build-summary.json'),
            'controller_sha256': self.sha(controller_path), 'overlay_sha256': self.sha(ENTRY)}
        self.money = {'schema': 1, 'profileId': 'consumer-transfer-money-v1',
            'system_key': 'mobile-bank-jiuwen-java', 'enabled_roles': ['transfer'],
            'manifest_sha256': self.profile['manifest_sha256'],
            'role_lock_sha256': self.profile['role_lock_sha256'],
            'controller_sha256': self.profile['controller_sha256']}
        self.controller = self.overlay.load_controller(self.profile, self.release)
        self.controller_file = self.controller.__file__
        self.money_loader = self.controller.load_money_profile
        self.overlay.install(self.controller, self.profile)
        self.environment = {
            'MODEL_SETTING': 'kept',
            'JAVA_TOOL_OPTIONS': 'private-placeholder',
            'SPRING_APPLICATION_JSON': 'private-placeholder',
            'BANK_MONEY_EXECUTION_ENABLED': 'true',
            'BANK_RESTRICTED_RECOVERY_ENABLED': 'true',
            'OPENJIUWEN_SERVICE_A2A_ORIGINAL_WAIT_PRODUCER': 'other',
            'OPENJIUWEN_SERVICE_MIDDLEWARE_REDIS_DEFAULT_PASSWORD': 'private-placeholder',
            'SPRING_PROFILES_ACTIVE': 'other'}
        self.expected_env = {
            'MODEL_SETTING': 'kept',
            'OPENJIUWEN_SERVICE_MIDDLEWARE_CHECKPOINTER_TYPE': 'redis',
            'OPENJIUWEN_SERVICE_MIDDLEWARE_REDIS_DEFAULT_HOST': '127.0.0.1',
            'OPENJIUWEN_SERVICE_MIDDLEWARE_REDIS_DEFAULT_PORT': str(REDIS_PORT)}

    def put(self, name, value):
        path = self.root / name
        path.parent.mkdir(exist_ok=True, parents=True)
        path.write_text(json.dumps(value), encoding='utf-8')
        return path

    @staticmethod
    def sha(path):
        return hashlib.sha256(path.read_bytes()).hexdigest()

    def generate(self, role):
        source = ['java', '-jar', 'bank-' + role + '-agent-runtime-0.1.2.jar']
        command, env = self.controller.prepare_agent_launch(role, source, dict(self.environment), self.money)
        self.assertEqual(['java', '-jar', 'bank-' + role + '-agent-runtime-0.1.2.jar'], source)
        return source, command, env

    def restart(self, role, command, env):
        def forbid_prepare(*args, **kwargs):
            raise AssertionError('RESTART_CALLED_PREPARE')
        self.controller.prepare_agent_launch = forbid_prepare
        self.overlay.prepare_launch = forbid_prepare
        jar = self.jars[role]
        item = {'process': Process(100), 'created': 42, 'command': command, 'env': env,
                'cwd': str(self.root), 'artifact': str(jar), 'sha256': self.sha(jar)}
        owned = {role: item}
        spawned = []

        def spawn(actual_role, actual_command, cwd, child_env, artifact):
            spawned.append((actual_role, actual_command, cwd, child_env, artifact))
            owned[actual_role] = {**item, 'process': Process(201), 'created': 43,
                                  'command': actual_command, 'env': child_env}

        before = os.environ.copy()
        result = self.original.perform_control({'action': 'restart', 'roles': [role]}, owned, spawn,
                                               identity=lambda pid: 42)
        self.assertEqual(before, os.environ.copy())
        self.assertEqual({'state': 'DONE'}, {k: result[k] for k in ('state',)})
        self.assertEqual(1, len(spawned))
        self.assertEqual(role, spawned[0][0])
        self.assertIs(command, spawned[0][1])
        self.assertIs(env, spawned[0][3])
        self.assertEqual(self.controller_file, self.controller.__file__)
        self.assertIs(self.money_loader, self.controller.load_money_profile)
        return spawned[0]

    def assert_once(self, command, flag):
        self.assertEqual(1, command.count(flag), flag)

    def assert_unified_redis(self, command, env):
        self.assertEqual(self.expected_env, env)
        self.assert_once(command, '--openjiuwen.service.middleware.checkpointer.type=redis')
        self.assert_once(command, '--openjiuwen.service.middleware.redis.default.host=127.0.0.1')
        self.assert_once(command, '--openjiuwen.service.middleware.redis.default.port=%s' % REDIS_PORT)
        self.assertEqual(str(REDIS_PORT), env['OPENJIUWEN_SERVICE_MIDDLEWARE_REDIS_DEFAULT_PORT'])

    def test_root_restart_keeps_the_recovery_domain(self):
        source, command, env = self.generate('intent')
        self.restart('intent', command, env)
        self.assertEqual(source, ['java', '-jar', 'bank-intent-agent-runtime-0.1.2.jar'])
        self.assert_once(command, '--bank.restricted-recovery.enabled=true')
        self.assert_once(command, '--openjiuwen.service.a2a.original-wait.enabled=true')
        self.assert_once(command, '--openjiuwen.service.a2a.original-wait.system-key=mobile-bank-jiuwen-java')
        self.assert_once(command, '--openjiuwen.service.a2a.original-wait.producer=mobile-bank-jiuwen-java-e2e')
        self.assert_once(command, '--bank.money-execution.enabled=false')
        self.assertFalse(any(flag.startswith('--bank.money-execution.system-key=') for flag in command))
        self.assert_unified_redis(command, env)

    def test_transfer_restart_keeps_transfer_only_money(self):
        source, command, env = self.generate('transfer')
        self.restart('transfer', command, env)
        self.assertEqual(source, ['java', '-jar', 'bank-transfer-agent-runtime-0.1.2.jar'])
        self.assert_once(command, '--bank.money-execution.enabled=true')
        self.assert_once(command, '--bank.money-execution.system-key=mobile-bank-jiuwen-java')
        self.assert_once(command, '--bank.restricted-recovery.enabled=false')
        self.assert_once(command, '--openjiuwen.service.a2a.original-wait.enabled=false')
        self.assertFalse(any(flag.startswith('--openjiuwen.service.a2a.original-wait.producer=') for flag in command))
        self.assertFalse(any(flag.startswith('--openjiuwen.service.a2a.original-wait.system-key=') for flag in command))
        self.assert_unified_redis(command, env)

    def test_other_role_restart_keeps_redis_without_recovery_or_money(self):
        source, command, env = self.generate('balance')
        self.restart('balance', command, env)
        self.assertEqual(source, ['java', '-jar', 'bank-balance-agent-runtime-0.1.2.jar'])
        self.assert_once(command, '--bank.restricted-recovery.enabled=false')
        self.assert_once(command, '--openjiuwen.service.a2a.original-wait.enabled=false')
        self.assert_once(command, '--bank.money-execution.enabled=false')
        self.assertFalse(any(flag.startswith('--openjiuwen.service.a2a.original-wait.producer=') for flag in command))
        self.assertFalse(any(flag.startswith('--bank.money-execution.system-key=') for flag in command))
        self.assert_unified_redis(command, env)


if __name__ == '__main__':
    unittest.main()
