"""Run from the integration checkout. Damage temporary copies only."""
import json
import os
from pathlib import Path
import re
import shutil
import sys
import tempfile
import unittest
import xml.etree.ElementTree as ET

APP = Path(os.environ['SPL_APP']).resolve(strict=True)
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
            shutil.copyfile(APP / directory / name, self.base / name)
        self.pin = validate(self.root, 'bank')

    def test_published_pin(self):
        self.assertEqual(validate(ROOT, 'platform'), self.pin)

    def test_joint_checks_require_explicit_selection(self):
        pom = ET.parse(APP / 'demo/mobile-bank-spring-ai/pom.xml')
        profiles = {p.findtext('{*}id'): p for p in pom.findall('.//{*}profile')}
        excludes = '{*}properties/{*}surefire.excludedGroups'
        self.assertEqual(set(pom.findtext(excludes).split(',')), {'external', 'platform-contract'})
        self.assertEqual(profiles['external-tests'].findtext(excludes), 'platform-contract')
        joint = profiles['platform-contract']
        self.assertEqual(joint.findtext(excludes), 'external')
        self.assertEqual(joint.findtext('.//{*}groups'), 'platform-contract')
        self.assertEqual(joint.findtext('.//{*}failIfNoTests'), 'true')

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

    def test_historical_cache_and_local_override_boundaries(self):
        for path in [
            'data/memory.db', 'scripts/wealth/db/customer_risk.db',
            'scripts/wealth/__pycache__/db_helper.cpython-311.pyc',
            'demo/mobile-bank-spring-ai/__pycache__/index.json',
            'scripts/wealth/fund_purchase.pyc', 'observability/runtime.PYC',
            'config/application-local-extra.yaml',
            'demo/mobile-bank-spring-ai/config/application-local - RAG.yml',
            'config/application-local.example.backup.yml',
        ]:
            with self.subTest(path=path):
                self.assertEqual(owner(path), 'excluded')
        self.assertEqual(owner('config/application-local.example.yaml'), 'platform')
        self.assertEqual(owner('demo/mobile-bank-spring-ai/config/application-local.example.yml'), 'bank')
        self.assertEqual(owner('demo/mobile-bank-spring-ai/config/bank-routing-registry.yml'), 'bank')
        self.assertEqual(owner('scripts/wealth/db/init_db.py'), 'bank')

    def test_private_or_legacy_inputs(self):
        for name in ['demo/a.db', 'demo/.env', 'demo/a.jar', 'demo/application-local.yml',
                     'demo/file.db.bak-001', 'demo/a.pem', 'demo/node_modules/a.js']:
            self.assertEqual(owner(name), 'excluded', name)
        self.assertEqual(owner('demo/mobile-bank-jiuwen-java/adapter/legacy-root/pom.xml'), 'archive')

    def test_bank_model_defaults_match_both_launchers(self):
        gateway = 'https://token.sensenova.cn'
        model = 'sensenova-6.8-flash-lite'
        spring = APP / 'demo/mobile-bank-spring-ai'
        source = (spring / 'src/main/resources/application.yml').read_text(encoding='utf8')
        roles = {'domain', 'context', 'intent', 'param-extract', 'chat', 'wealth-interpret',
                 'wealth-recommend', 'wealth-purchase', 'orch-planner', 'orch', 'decompose'}
        for role in roles:
            prefix = role.upper().replace('-', '_')
            self.assertIn('model: ${' + prefix + '_MODEL:' + model + '}', source)
            default = '${models.wealth-interpret.base-url}' if role == 'wealth-recommend' else gateway
            self.assertIn('base-url: ${' + prefix + '_BASE_URL:' + default + '}', source)
        deploy = APP / 'scripts/deploy/demo-mobile-bank'
        example = (deploy / 'env/bank-demo.env.example').read_text(encoding='utf8').splitlines()
        self.assertIn('LLM_BASE_URL=' + gateway, example)
        self.assertIn('LLM_MODEL_NAME=' + model, example)
        jiuwen = (APP / 'demo/mobile-bank-jiuwen-java/.env.example').read_text(encoding='utf8').splitlines()
        self.assertIn('OJ_MODEL_BASE_URL=' + gateway, jiuwen)
        self.assertIn('OJ_MODEL_NAME=' + model, jiuwen)
        for script in ('run-spring-bank.sh', 'run-jiuwen-bank.sh'):
            body = (deploy / 'bin' / script).read_text(encoding='utf8')
            block = body.split('roles = [', 1)[1].split(']', 1)[0]
            self.assertEqual(set(re.findall(r'"([a-z-]+)"', block)), roles)
            self.assertIn('os.environ["LLM_BASE_URL"]', body)
            self.assertIn('os.environ["LLM_MODEL_NAME"]', body)


if __name__ == '__main__':
    unittest.main()
