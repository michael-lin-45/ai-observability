"""Only disposable Git fixtures containing public contract files, no production repos."""
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch

APP = Path(os.environ['SPL_APP']).resolve(strict=True)
ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / 'scripts/split'))
sys.path.insert(0, str(ROOT / 'test/split'))
from contract import CAT, DOCS, FILES, PIN, RES
from delivery import CONTROL, digest, export
from joint import check_source, check_pair, check_artifact
import suite


class Sources(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        temp = tempfile.TemporaryDirectory()
        cls.addClassCleanup(temp.cleanup)
        cls.base = Path(temp.name)
        cls.cases = {}
        catalog = 'observability/backend/' + RES + '/' + CAT
        workbook = next(l.split('"')[1] for l in (ROOT / catalog).read_text(encoding='utf8').splitlines()
                        if l.startswith('source_workbook:'))
        for side, paths in {
            'platform': [catalog, 'tools/observability/' + workbook, *[DOCS + '/' + p for p in [PIN, *FILES]]],
            'bank': ['demo/mobile-bank-spring-ai/' + RES + '/' + p for p in (PIN, CAT)]
        }.items():
            source = cls.base / side
            for path in paths:
                (source / path).parent.mkdir(parents=True, exist_ok=True)
                shutil.copyfile((APP if side == 'bank' else ROOT) / path, source / path)

            def git(*args):
                return subprocess.check_output(['git', '-C', source, '-c', 'core.autocrlf=false',
                    '-c', 'user.name=fixture', '-c', 'user.email=fixture@example.invalid',
                    '-c', 'commit.gpgsign=false', *args]).decode().strip()

            git('init', '-q', '-b', 'same-name')
            git('add', '--', *paths)
            git('commit', '-qm', side)
            ref = git('rev-parse', 'HEAD')
            out = cls.base / ('out-' + side)
            export(side, out, ref, source, side + '-v1')
            cls.cases[side] = (out, side, source, ref, side + '-v1', digest((out / CONTROL).read_bytes()))

    def test_two_object_databases(self):
        check_pair(*(check_source(*args) for args in self.cases.values()))

    def test_required_sources(self):
        for side, args in self.cases.items():
            with self.subTest(side=side), self.assertRaises(FileNotFoundError):
                check_source(*args[:2], self.base / 'absent-checkout', *args[3:])

    def test_wrong_repo_same_branch(self):
        a, b = self.cases.values()
        with self.assertRaisesRegex(ValueError, 'wrong source'):
            check_source(*a[:2], *b[2:4], *a[4:])

    def test_bad_version_or_digest(self):
        a = self.cases['bank']
        with self.assertRaisesRegex(ValueError, 'version'):
            check_source(*a[:4], 'future', a[-1])
        with self.assertRaisesRegex(ValueError, 'digest'):
            check_source(*a[:-1], '0' * 64)
        with self.assertRaisesRegex(ValueError, 'artifact'):
            check_artifact(a[0] / CONTROL, '0' * 64)
        check_artifact(a[0] / CONTROL, a[-1])

    def test_contract_mismatch(self):
        a = check_source(*self.cases['platform'])
        with self.assertRaisesRegex(ValueError, 'contract mismatch'):
            check_pair(a, {**a, 'sha256': {**a['sha256'], FILES[0]: '0' * 64}})

    def test_missing_or_forged_inputs(self):
        args = self.cases['bank']
        for kind in ('missing', 'forged', 'extra', 'foreign', 'commit'):
            out = self.base / kind
            shutil.copytree(args[0], out)
            control = out / CONTROL
            info = json.loads(control.read_bytes())
            path = next(iter(info['files']))
            if kind == 'missing':
                del info['files'][path]
                (out / path).unlink()
            elif kind == 'forged':
                (out / path).write_bytes(b'forged')
                info['files'][path] = digest(b'forged')
            elif kind == 'commit':
                info['commit'] = '0' * 40
            else:
                (out / ('observability' if kind == 'foreign' else 'extra.py')).touch()
            control.write_text(json.dumps(info), encoding='utf8')
            with self.subTest(kind=kind), self.assertRaises(ValueError):
                check_source(out, *args[1:-1], digest(control.read_bytes()))


class Registry(unittest.TestCase):
    def test_missing_empty_duplicate_broken_foreign(self):
        rows = json.loads((APP / 'test/split/A.json').read_bytes())
        for bad in ([], rows * 2, [{**rows[0], 'tests': []}], [{**rows[0], 'tests': ['missing.py']}],
                    [{**rows[0], 'fixtures': ['P:AGENTS.md']}], [{**rows[0], 'spec': 'missing.md'}],
                    [{**rows[0], 'command': 'false'}], [{**rows[0], 'tests': ['scripts/split/contract.py']}]):
            with patch.object(suite.json, 'loads', return_value=bad), self.assertRaises(ValueError):
                suite.registry('A', {'A': APP}, full=True)

    def test_pytest_empty_collection(self):
        with tempfile.TemporaryDirectory() as tmp:
            p = Path(tmp) / 'test_no_cases.py'
            p.write_text('def helper(): pass\n', encoding='utf8')
            result = subprocess.run([sys.executable, '-I', '-B', suite.__file__, '_pytest', p],
                                    capture_output=True, text=True, encoding='utf8', errors='replace')
            self.assertNotEqual(result.returncode, 0)
            self.assertIn('pytest exit 5', result.stderr)

    def test_independent_rejects_combined_checkout(self):
        with tempfile.TemporaryDirectory() as temp:
            combined = Path(temp)
            script = combined / 'test/split/suite.py'
            script.parent.mkdir(parents=True)
            shutil.copyfile(suite.__file__, script)
            for directory in ('demo', 'observability'):
                (combined / directory).mkdir()
            self.check_foreign(script)

    def check_foreign(self, script):
        for name in ('P-dify', 'A-langchain'):
            result = subprocess.run([sys.executable, '-I', '-B', script, 'run', name],
                                    capture_output=True, text=True, encoding='utf8', errors='replace')
            self.assertNotEqual(result.returncode, 0)
            self.assertIn('foreign sources', result.stderr)
