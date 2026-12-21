"""Run from the integration checkout. Damage temporary copies only."""
import json
from pathlib import Path
import shutil
import sys
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / 'scripts/split'))
from contract import CAT, PIN, RES, validate
from delivery import owner


class ContractTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        directory = Path('demo/mobile-bank-spring-ai') / RES
        self.base = self.root / directory
        self.base.mkdir(parents=True)
        for name in [CAT, PIN]:
            shutil.copyfile(ROOT / directory / name, self.base / name)
        self.pin = validate(self.root, 'bank')

    def test_published_pin(self):
        self.assertEqual(validate(ROOT, 'platform'), self.pin)

    def test_missing_catalog(self):
        (self.base / CAT).unlink()
        with self.assertRaises(FileNotFoundError):
            validate(self.root, 'bank')

    def test_drift(self):
        file = self.base / CAT
        text = file.read_text(encoding='utf8')
        for field in ('unit', 'allowed_tags'):
            with self.subTest(field=field):
                changed = text.replace('    ' + field + ':', '    changed_' + field + ':', 1)
                self.assertNotEqual(changed, text, field)
                file.write_text(changed, encoding='utf8')
                with self.assertRaisesRegex(ValueError, 'drift'):
                    validate(self.root, 'bank')

    def test_future_format(self):
        for key in ['format', 'schema', 'catalog', 'otlp', 'events', 'openapi']:
            with self.subTest(key=key):
                (self.base / PIN).write_text(json.dumps({**self.pin, key: 'future'}), encoding='utf8')
                with self.assertRaisesRegex(ValueError, 'unsupported'):
                    validate(self.root, 'bank')

    def test_private_or_legacy_inputs(self):
        for name in ['demo/a.db', 'demo/.env', 'demo/a.jar', 'demo/application-local.yml',
                     'demo/file.db.bak-001', 'demo/a.pem', 'demo/node_modules/a.js']:
            self.assertEqual(owner(name), 'excluded', name)
        self.assertEqual(owner('demo/mobile-bank-jiuwen-java/adapter/legacy-root/pom.xml'), 'archive')


if __name__ == '__main__':
    unittest.main()
