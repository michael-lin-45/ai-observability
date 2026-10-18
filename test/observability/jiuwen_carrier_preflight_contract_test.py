"""`jiuwen_carrier_preflight.py` 的合同测试（详设 79 §14.1 的 A2 前置、§13-P-97）。

为什么单独立一份：10-16 我在"证据归属"上连踩三次——18301 端口挂两只进程、
`-PortOffset` 没平移 a2a 委托结果串到旧叶子、冷启动那轮**根本没委托**却差点当对照读数用。
预检脚本本身若没测试，就会变成"永远绿"的摆设，所以这里对**每一条判据都配一个反向样本**。

纯函数不吃真机：采集（netstat / PowerShell / HTTP）留在 main() 里，测试只喂字符串与字典。
"""

import io
import json
import hashlib
import os
import sys
import tempfile
import unittest
from unittest import mock
from contextlib import redirect_stdout, redirect_stderr

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

import jiuwen_carrier_preflight as pf  # noqa: E402


def netstat(lines):
    return '\n'.join('  TCP    %s     LISTENING       %s' % (addr, pid) for addr, pid in lines)


class OwnerChecks(unittest.TestCase):
    def test_one_pid_per_port_is_ok(self):
        owners = pf.parse_listeners(netstat([('127.0.0.1:18200', '11'), ('0.0.0.0:18201', '22')]))
        bad = pf.check_unique_owners(owners, [18200, 18201])
        self.assertEqual([], bad)

    def test_two_pids_on_one_port_must_fail(self):
        # 10-16 的真实形状：18301 上同时挂着前一天与当天两只网关
        owners = pf.parse_listeners(netstat([('127.0.0.1:18301', '32020'), ('127.0.0.1:18301', '33216')]))
        bad = pf.check_unique_owners(owners, [18301])
        self.assertEqual(1, len(bad))
        self.assertIn('两只', bad[0])

    def test_missing_listener_must_fail(self):
        owners = pf.parse_listeners(netstat([('127.0.0.1:18200', '11')]))
        bad = pf.check_unique_owners(owners, [18200, 18201])
        self.assertEqual(1, len(bad))
        self.assertIn('18201', bad[0])

    def test_previous_batch_still_listening_must_fail(self):
        procs = {
            '11': {'cmd': 'java -cp D:/…/jiuwen-bank-run/20261016-235058/exploded/…'},
            '22': {'cmd': 'java -cp D:/…/jiuwen-bank-run/20261016-200323/exploded/…'},
        }
        bad = pf.check_no_stale_batch(procs, {'18200': '11', '18201': '22'}, '20261016-235058')
        self.assertEqual(1, len(bad))
        self.assertIn('20261016-200323', bad[0])

    def test_same_batch_is_ok(self):
        cmd = 'java -cp D:/…/jiuwen-bank-run/20261016-235058/exploded/…'
        bad = pf.check_no_stale_batch({'11': {'cmd': cmd}, '22': {'cmd': cmd}},
                                      {'18200': '11', '18201': '22'}, '20261016-235058')
        self.assertEqual([], bad)


class ArtifactChecks(unittest.TestCase):
    def setUp(self):
        self.dir = tempfile.mkdtemp(prefix='pf-jars-')
        self.expected = {'agent-service-adapters-agentcore-ext': 349001}

    def _write(self, name, size):
        p = os.path.join(self.dir, name + '.jar')
        with open(p, 'wb') as f:
            f.write(b'x' * size)
        return p

    def test_bytes_and_sha_match(self):
        p = self._write('agent-service-adapters-agentcore-ext', 349001)
        sha = pf.sha256_of(p)
        bad = pf.check_ext_jars({'agent-service-adapters-agentcore-ext': {'path': p, 'sha256': sha}},
                                self.expected, {'agent-service-adapters-agentcore-ext': sha})
        self.assertEqual([], bad)

    def test_wrong_sha_must_fail(self):
        p = self._write('agent-service-adapters-agentcore-ext', 349001)
        bad = pf.check_ext_jars({'agent-service-adapters-agentcore-ext': {'path': p, 'sha256': 'deadbeef'}},
                                self.expected, {'agent-service-adapters-agentcore-ext': 'cafe' * 16})
        self.assertEqual(1, len(bad))
        self.assertIn('SHA256', bad[0])

    def test_missing_jar_must_fail_not_silently_pass(self):
        bad = pf.check_ext_jars({}, self.expected, {})
        self.assertTrue(bad)

    def test_unverified_sha_is_reported(self):
        p = self._write('agent-service-adapters-agentcore-ext', 349001)
        bad = pf.check_ext_jars({'agent-service-adapters-agentcore-ext': {'path': p, 'sha256': 'a' * 64}},
                                self.expected, {})
        self.assertEqual(1, len(bad))
        self.assertIn('§14.1', bad[0])


class TrajectoryChecks(unittest.TestCase):
    def test_no_warning_is_ok(self):
        text = '2026-10-17 INFO c.o.s.a.o.A2AEnabledServeOrchestrator - Orchestrator streamQuery START conversationId=x\n'
        bad = pf.check_no_trajectory_disabled([text])
        self.assertEqual([], bad)

    def test_warning_present_must_fail(self):
        text = ('… Orchestrator streamQuery START conversationId=abc\n'
                '… WARN c.o.s.a.a.e.m.otel.OtelRailBinding - otel trajectory disabled for request: '
                'missing conversationId\n')
        bad = pf.check_no_trajectory_disabled([text])
        self.assertEqual(1, len(bad))
        self.assertIn('1 次', bad[0])

    def test_unreadable_log_is_never_a_pass(self):
        bad = pf.check_no_trajectory_disabled([None])
        self.assertTrue(bad)
        self.assertIn('读不到', bad[0])


class DelegationChecks(unittest.TestCase):
    def test_delegated_round_needs_a2a_span(self):
        self.assertEqual([], pf.check_trace_shape(['chain.IntentBankRouter', 'tool.a2a_delegate',
                                                   'llm.qwen3.7-flash'], 'delegated', 'chain.BalanceAgent'))

    def test_delegated_round_without_a2a_must_fail(self):
        # 10-16 冷启动那轮：只有 intent_match，没委托，差点被当对照读数
        bad = pf.check_trace_shape(['chain.IntentBankRouter', 'tool.intent_match'], 'delegated',
                                   'chain.BalanceAgent')
        self.assertEqual(1, len(bad))
        self.assertIn('tool.a2a_delegate', bad[0])

    def test_empty_span_list_is_never_a_pass(self):
        # 没给 --spans-json 时必须失败；否则"取不到证据"会被当成"预检通过"
        bad = pf.check_trace_shape([], 'delegated', 'chain.BalanceAgent')
        self.assertEqual(1, len(bad))
        self.assertIn('spans-json', bad[0])

    def test_direct_round_needs_the_leaf_chain_root_not_a2a(self):
        self.assertEqual([], pf.check_trace_shape(['chain.BalanceAgent', 'tool.query_balance'],
                                                  'direct', 'chain.BalanceAgent'))
        bad = pf.check_trace_shape(['chain.BalanceAgent'], 'direct', 'chain.TransferAgent')
        self.assertEqual(1, len(bad))
        self.assertIn('chain.TransferAgent', bad[0])


class SummaryShape(unittest.TestCase):
    def test_failed_round_is_not_ok(self):
        checks = [('端口唯一归属', True, 'ok'), ('制品字节', False, 'SHA256 不等')]
        ok, lines = pf.summarize(checks)
        self.assertFalse(ok)
        self.assertIn('预检不通过', '\n'.join(lines))

    def test_all_green(self):
        ok, _ = pf.summarize([('a', True, ''), ('b', True, '')])
        self.assertTrue(ok)


class ExplicitClosureManifest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory(prefix='bank-closure-manifest-')
        self.addCleanup(self.temp.cleanup)
        self.path = os.path.join(self.temp.name, 'expected.json')
        self.data = {'schemaVersion': 1, 'upstreamCommit': 'c2b801fac2eb4f52c4b3b4e46e117cf8e390dd6a',
                     'artifacts': {name: {'bytes': 10, 'sha256': hashlib.sha256(b'closure-v2').hexdigest()}
                                   for name in pf.EXPECTED_EXT}}

    def write(self):
        with open(self.path, 'w', encoding='utf-8') as stream:
            json.dump(self.data, stream)

    def test_valid_explicit_manifest_preserves_the_new_expected_identity(self):
        self.write()
        self.assertEqual(self.data['artifacts'], pf.load_expected_manifest(self.path))

    def test_missing_or_extra_artifact_is_rejected(self):
        for kind in ('missing', 'extra'):
            with self.subTest(kind=kind):
                previous = dict(self.data['artifacts'])
                if kind == 'missing':
                    self.data['artifacts'].pop('agent-core-ext-intent-suite')
                else:
                    self.data['artifacts']['unexpected'] = {'bytes': 10, 'sha256': 'a' * 64}
                self.write()
                with self.assertRaises(ValueError):
                    pf.load_expected_manifest(self.path)
                self.data['artifacts'] = previous

    def test_invalid_size_hash_version_and_commit_are_rejected(self):
        for key, value in [('bytes', 0), ('bytes', True), ('bytes', '10'), ('sha256', ''), ('sha256', 'z' * 64)]:
            with self.subTest(key=key, value=value):
                row = self.data['artifacts']['agent-core-ext-intent-suite']
                previous = row[key]
                row[key] = value
                self.write()
                with self.assertRaises(ValueError):
                    pf.load_expected_manifest(self.path)
                row[key] = previous
        for key, value in [('schemaVersion', 2), ('upstreamCommit', '')]:
            previous = self.data[key]
            self.data[key] = value
            self.write()
            with self.assertRaises(ValueError):
                pf.load_expected_manifest(self.path)
            self.data[key] = previous

    def test_explicit_missing_file_never_falls_back_to_old_baseline(self):
        with self.assertRaises(OSError):
            pf.load_expected_manifest(self.path)

    def test_main_uses_frozen_manifest_and_detects_actual_jar_change(self):
        self.write()
        for name in pf.EXPECTED_EXT:
            folder = os.path.join(self.temp.name, 'com', 'openjiuwen', name, '0.1.2')
            os.makedirs(folder)
            with open(os.path.join(folder, name + '-0.1.2.jar'), 'wb') as stream:
                stream.write(b'closure-v2')
        log = os.path.join(self.temp.name, 'leaf.log')
        with open(log, 'w', encoding='utf8') as stream:
            stream.write('Started synthetic leaf')
        spans = os.path.join(self.temp.name, 'spans.json')
        with open(spans, 'w', encoding='utf8') as stream:
            json.dump(['chain.BalanceAgent'], stream)
        args = ['--expected-manifest', self.path, '--jar-dir', self.temp.name, '--ports', '18500',
                '--batch-tag', '20261018-090000', '--mode', 'direct', '--leaf-log', log, '--spans-json', spans]
        with mock.patch.object(pf, 'collect_listeners', return_value={'18500': {'11'}}), \
                mock.patch.object(pf, 'collect_processes', return_value={
                    '11': {'cmd': 'java -cp D:/tmp/jiuwen-bank-run/20261018-090000/exploded'}}), \
                redirect_stdout(io.StringIO()), redirect_stderr(io.StringIO()):
            self.assertEqual(0, pf.main(args))
            jar = os.path.join(self.temp.name, 'com', 'openjiuwen', 'agent-core-ext-intent-suite', '0.1.2',
                               'agent-core-ext-intent-suite-0.1.2.jar')
            with open(jar, 'wb') as stream:
                stream.write(b'changed-v2')
            self.assertEqual(1, pf.main(args))

    def test_process_without_a_recognizable_batch_tag_is_not_owned(self):
        self.assertTrue(pf.check_no_stale_batch({'11': {'cmd': 'java -cp D:/unrelated'}},
                                              {'18500': '11'}, '20261018-090000'))


if __name__ == '__main__':
    unittest.main(verbosity=2)
