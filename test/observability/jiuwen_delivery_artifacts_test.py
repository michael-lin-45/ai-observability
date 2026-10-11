"""Required operational entry points must survive Git's source packaging rules."""
from pathlib import Path
import subprocess
import unittest

ROOT = Path(__file__).resolve().parents[2]


class JiuwenDeliveryArtifactsTest(unittest.TestCase):
    def test_graph_contract_runner_is_deliverable(self):
        relative = 'scripts/observability/verify-jiuwen-graph-contract.ps1'
        self.assertTrue((ROOT / relative).is_file())
        result = subprocess.run(['git', 'check-ignore', '--no-index', '--quiet', relative],
                                cwd=ROOT, capture_output=True, text=True, timeout=10)
        self.assertEqual(1, result.returncode, 'Graph contract runner must be delivered')

    def test_cold_measurement_runs_before_any_login_page_or_native_warmup(self):
        source = (ROOT / 'scripts/observability/verify-jiuwen-manual-stack.ps1').read_text(encoding='utf-8')
        self.assertIn('[switch]$MeasureColdInsight', source)
        self.assertLess(source.index('e2e-jiuwen-insight-cold.spec.mjs'), source.index('$specs ='))
        cold = (ROOT / 'test/observability/e2e-jiuwen-insight-cold.spec.mjs').read_text(encoding='utf-8')
        self.assertIn("import { test, expect } from '@playwright/test'", cold)
        self.assertNotIn("import { test, expect } from './auth.setup.mjs'", cold)
        self.assertIn('form: { username:', cold)

    def test_t0_admission_runner_is_deliverable(self):
        relative = 'test/observability/run-t0-admission.ps1'
        self.assertTrue((ROOT / relative).is_file())
        result = subprocess.run(['git', 'check-ignore', '--no-index', '--quiet', relative],
                                cwd=ROOT, capture_output=True, text=True, timeout=10)
        self.assertEqual(1, result.returncode,
                         'Formal T0 runner is ignored and would be omitted from delivery')

    def test_manual_stack_without_prometheus_pins_sql_query_source(self):
        # Source-packaging guard only; the real deployed metric test separately
        # proves an empty cumulative baseline comes from SQL, not Prometheus.
        source = (ROOT / 'scripts/observability/restart-jiuwen-manual-stack.ps1').read_text(encoding='utf-8')
        self.assertIn("$env:OBS_METRIC_QUERY_SOURCE = 'sql'", source)
        self.assertIn("$env:OBS_PROMETHEUS_ENABLED = 'false'", source)

    def test_readiness_dependency_is_deliverable_not_only_present_locally(self):
        relative = 'scripts/observability/wait-jiuwen-backend-ready.ps1'
        self.assertTrue((ROOT / relative).is_file())
        result = subprocess.run(['git', 'check-ignore', '--no-index', '--quiet', relative],
                                cwd=ROOT, capture_output=True, text=True, timeout=10)
        self.assertEqual(1, result.returncode,
                         'Required readiness helper is ignored and would be omitted from delivery')


if __name__ == '__main__':
    unittest.main(verbosity=2)
