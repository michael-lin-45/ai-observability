"""Private source-stage and directory-rollback regression for CAR-11."""

import importlib.util
import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch


SCRIPT = Path(__file__).resolve().parents[2] / 'scripts/observability/rehearse-jiuwen-carrier-upgrade.py'
SPEC = importlib.util.spec_from_file_location('carrier_upgrade', SCRIPT)
UPGRADE = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(UPGRADE)
TRUSTED = 'refs/remotes/origin/common'


class CarrierUpgradeTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory(prefix='jiuwen-upgrade-')
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.repo = self.root / 'solution'
        self.repo.mkdir()
        self.output = self.root / 'owned'
        self.git('init', '-q')
        self.git('config', 'user.name', 'isolated carrier fixture')
        self.git('config', 'user.email', 'fixture@example.invalid')
        self.git('config', 'core.autocrlf', 'false')
        for demo in UPGRADE.DEMOS:
            directory = self.repo / 'common/example' / demo
            directory.mkdir(parents=True)
            (directory / 'pom.xml').write_text('<project/>', encoding='utf-8')
            (directory / 'example.txt').write_text('Copyright fixture\ninitial\n', encoding='utf-8')
        self.baseline = self.commit('baseline')

    def git(self, *args):
        return subprocess.check_output(['git', '-C', str(self.repo), *args]).decode().strip()

    def commit(self, message, trust=True):
        self.git('add', '.')
        self.git('commit', '-qm', message, '--allow-empty')
        revision = self.git('rev-parse', 'HEAD')
        if trust:
            self.git('update-ref', TRUSTED, revision)
        return revision

    def run_cli(self, candidate, *extra):
        return subprocess.run([sys.executable, '-B', '-X', 'utf8', str(SCRIPT),
                               '--source-repo', str(self.repo), '--baseline', self.baseline,
                               '--candidate', candidate, '--output', str(self.output), *extra],
                              capture_output=True, text=True, encoding='utf-8')

    def receipt(self):
        return json.loads((self.output / 'receipt.json').read_text(encoding='utf-8'))

    def test_zero_delta_keeps_rehearsal_not_run(self):
        candidate = self.commit('unrelated upstream change')
        result = self.run_cli(candidate, '--rehearse')
        self.assertEqual(result.returncode, 0, result.stderr)
        receipt = self.receipt()
        self.assertEqual(receipt['upstreamCommit'], candidate)
        self.assertEqual(receipt['delta'], {name: {} for name in UPGRADE.DEMOS})
        self.assertEqual(receipt['privateDirectoryRehearsal'], 'NOT_RUN')
        self.assertEqual(receipt['formalCar11'], 'NOT_RUN')
        baseline = json.loads((self.output / 'baseline/manifest.json').read_text(encoding='utf-8'))
        self.assertEqual(len(baseline['files']), 6)
        self.assertEqual(baseline['copyrightFiles'], 3)
        self.assertEqual(baseline['scanExit'], 0)

    def test_changed_complete_directory_switches_and_restores(self):
        demo = UPGRADE.DEMOS[0]
        path = self.repo / 'common/example' / demo / 'example.txt'
        path.write_text('Copyright fixture\nupdated\n', encoding='utf-8')
        candidate = self.commit('changed demo')
        result = self.run_cli(candidate, '--rehearse')
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn('Activated private bundle', result.stdout)
        self.assertEqual(self.receipt()['delta'][demo], {demo + '/example.txt': 'modified'})
        self.assertEqual(self.receipt()['privateDirectoryRehearsal'], 'PASS')
        for role, expected in [('baseline', 'initial'), ('candidate', 'updated')]:
            self.assertIn(expected, (self.output / role / 'upstream' / demo / 'example.txt').read_text())
        self.assertFalse((self.output / 'backup').exists())
        self.assertEqual(self.git('status', '--porcelain'), '')

    def test_untrusted_local_commit_rejected_before_stage(self):
        candidate = self.commit('local only', trust=False)
        result = self.run_cli(candidate)
        self.assertEqual(result.returncode, 1)
        self.assertFalse(self.output.exists())

    def test_missing_demo_rejected_without_activation(self):
        self.git('rm', '-qr', 'common/example/' + UPGRADE.DEMOS[2])
        candidate = self.commit('incomplete upgrade')
        result = self.run_cli(candidate, '--rehearse')
        self.assertEqual(result.returncode, 1)
        self.assertFalse((self.output / 'receipt.json').exists())
        self.assertFalse((self.output / 'backup').exists())

    def test_candidate_scanner_red_preserves_baseline(self):
        path = self.repo / 'common/example' / UPGRADE.DEMOS[0] / 'unsafe.txt'
        private_ip_fixture = '.'.join(('10', '5', '2', '1'))
        path.write_text(f'test address {private_ip_fixture}\n', encoding='utf-8')
        candidate = self.commit('scan failure fixture')
        result = self.run_cli(candidate, '--rehearse')
        self.assertEqual(result.returncode, 1)
        self.assertIn('returned non-zero exit status 1', result.stderr)
        self.assertFalse((self.output / 'candidate/manifest.json').exists())
        self.assertFalse((self.output / 'receipt.json').exists())
        self.assertFalse((self.output / 'backup').exists())
        baseline = json.loads((self.output / 'baseline/manifest.json').read_text(encoding='utf-8'))
        self.assertEqual(baseline['sourceCommit'], self.baseline)

    def test_existing_output_is_never_replaced(self):
        self.output.mkdir()
        sentinel = self.output / 'sentinel'
        sentinel.write_bytes(b'owned by a different run')
        result = self.run_cli(self.baseline)
        self.assertEqual(result.returncode, 1)
        self.assertEqual(sentinel.read_bytes(), b'owned by a different run')

    def test_output_cannot_write_into_the_source_repository(self):
        self.output = self.repo / 'nested-stage'
        result = self.run_cli(self.baseline)
        self.assertEqual(result.returncode, 1)
        self.assertFalse(self.output.exists())
        self.assertEqual(self.git('status', '--porcelain'), '')

    def test_file_mode_change_is_a_source_delta(self):
        demo = UPGRADE.DEMOS[0]
        self.git('update-index', '--chmod=+x', 'common/example/' + demo + '/example.txt')
        self.git('commit', '-qm', 'mode-only fixture')
        candidate = self.git('rev-parse', 'HEAD')
        self.git('update-ref', TRUSTED, candidate)
        result = self.run_cli(candidate)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(self.receipt()['delta'][demo], {demo + '/example.txt': 'modified'})

    def bundles(self):
        for role in ('baseline', 'candidate'):
            bundle = self.root / role
            (bundle / 'upstream').mkdir(parents=True)
            for name in ('upstream/input', 'VENDOR.md', 'manifest.json', 'startup-args.json'):
                (bundle / name).write_bytes(role.encode())
        (self.root / 'private-data').write_bytes(b'retained data')
        return UPGRADE.file_hashes(self.root)

    def test_interrupted_activation_restores_source_and_metadata(self):
        before = self.bundles()

        def interrupted(active):
            self.assertEqual((active / 'startup-args.json').read_bytes(), b'candidate')
            raise KeyboardInterrupt()

        with self.assertRaises(KeyboardInterrupt):
            UPGRADE.rehearse_switch(self.root, interrupted)
        self.assertEqual(UPGRADE.file_hashes(self.root), before)

    def test_failed_second_rename_restores_baseline(self):
        before = self.bundles()
        rename = Path.rename

        def inject_fault(path, target):
            if path.name == 'candidate':
                raise OSError('injected rename failure')
            return rename(path, target)

        with patch.object(Path, 'rename', inject_fault), self.assertRaisesRegex(OSError, 'injected'):
            UPGRADE.rehearse_switch(self.root, self.fail)
        self.assertEqual(UPGRADE.file_hashes(self.root), before)


if __name__ == '__main__':
    unittest.main()
