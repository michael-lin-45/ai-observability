"""Ownership guards for the native acceptance supervisor; no services are started."""
import importlib.util
from pathlib import Path
import unittest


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


if __name__ == '__main__': unittest.main()
