import hashlib
import unittest
import copy
import tempfile
from pathlib import Path
from unittest.mock import patch
import acceptance_remaining

from acceptance_ledger import DOCS_TESTS, SUITES
from acceptance_remaining import inventory


class RemainingInventoryTest(unittest.TestCase):
    def test_each_remaining_case_has_a_concrete_read_only_execution_plan(self):
        for suite in inventory()['suites'].values():
            for row in suite['remaining']:
                with self.subTest(case_id=row['case_id']):
                    self.assertIn('executionPlan', row)
                    plan = row['executionPlan']
                    self.assertTrue(plan['action'])
                    self.assertTrue(plan['evidenceRequired'])
                    self.assertTrue(plan['entryPoint'])
                    self.assertIn(plan['readiness'], ('LOCAL', 'LOCAL_DEPENDENCY', 'CONTRACT_REVIEW', 'PHASE2', 'EXTERNAL'))
                    self.assertEqual('UNASSESSED', plan['executionResult'])

    def test_phase2_external_are_separate_and_resolved_contracts_can_run_locally(self):
        from acceptance_execution_plan import plan_for
        rows = {row['case_id']: row for suite in inventory()['suites'].values()
                for row in suite['remaining']}
        for case_id in ('OJ-BOM-06', 'TC-MODE-03', 'TC-LCSEC-06', 'OJ-STUDIO-04'):
            self.assertIn('executionPlan', rows[case_id])
            self.assertEqual('PHASE2', rows[case_id]['executionPlan']['readiness'])
        for case_id in ('OJ-E2E-03', 'OJ-PY-02', 'TC-GATE-01', 'OJ-SINK-02'):
            self.assertIn('executionPlan', rows[case_id])
            self.assertEqual('EXTERNAL', rows[case_id]['executionPlan']['readiness'])
        for case_id in ('TC-QRY-06', 'TC-SYS-11'):
            self.assertEqual('LOCAL', plan_for(case_id)['readiness'])
        self.assertEqual('BLOCKED', rows['OJ-STUDIO-04']['verdict'])

    def test_report_output_cannot_overwrite_a_formal_ledger_or_case_source(self):
        self.assertTrue(hasattr(acceptance_remaining, 'write_outputs'))
        with tempfile.TemporaryDirectory() as directory:
            protected = Path(directory) / '验收账本-oj.md'
            protected.write_text('UNCHANGED', encoding='utf-8')
            with patch.object(acceptance_remaining, 'DOCS_TESTS', Path(directory)):
                with self.assertRaisesRegex(ValueError, 'protected'):
                    acceptance_remaining.write_outputs({}, protected, None)
                with self.assertRaisesRegex(ValueError, 'protected'):
                    acceptance_remaining.write_outputs({}, Path(directory) / 'allowed.json', protected)
            self.assertEqual('UNCHANGED', protected.read_text(encoding='utf-8'))
            self.assertFalse((Path(directory) / 'allowed.json').exists())

    def test_rendered_workplan_links_to_actual_full_criteria_and_has_one_heading_per_case(self):
        result = inventory()
        rendered = acceptance_remaining.render_workplan(result)
        rows = [row for suite in result['suites'].values() for row in suite['remaining']]
        self.assertEqual(len(rows), rendered.count('\n### '))
        self.assertIn(SUITES['oj'].case_file.as_posix(), rendered)
        self.assertIn(rows[0]['criterionSourceLineFull'], rendered)

    def test_execution_plans_cover_only_the_known_snapshot_and_do_not_mutate_input(self):
        # Import only after verifying the user-facing behavior exists, so RED is an assertion,
        # not a missing-module/import failure.
        result = inventory()
        row = result['suites']['oj']['remaining'][0]
        self.assertIn('executionPlan', row)
        from acceptance_execution_plan import plan_for
        before = copy.deepcopy(row)
        plan_for(row['case_id'])
        self.assertEqual(before, row)
        with self.assertRaisesRegex(ValueError, 'unclassified'):
            plan_for('OJ-NEW-99')

    def test_identity_gaps_have_implementation_routes_not_generic_retest_instructions(self):
        from acceptance_execution_plan import plan_for
        alias = plan_for('OJ-IDENT-03')
        flavor = plan_for('OJ-IDENT-04')
        self.assertEqual('identity_alias', alias['profile'])
        self.assertEqual('identity_flavor', flavor['profile'])
        self.assertIn('CONFLICTING_SESSION_ALIAS', alias['evidenceRequired'])
        self.assertIn('原始', flavor['evidenceRequired'])
        unmapped = plan_for('TC-SYS-06')
        self.assertEqual('identity_counter', unmapped['profile'])
        self.assertIn('obs.metric.unmapped.count', unmapped['evidenceRequired'])
        self.assertNotIn('先补', alias['action'])
        self.assertIn('原生', alias['action'])
        self.assertIn('原生', flavor['action'])
        self.assertIn('已实补', unmapped['action'])
        for plan in (alias, flavor):
            self.assertEqual('LOCAL', plan['readiness'])
            self.assertEqual('UNASSESSED', plan['executionResult'])

    def test_oj_criteria_point_to_definitions_not_earlier_prose_references(self):
        for row in inventory()['suites']['oj']['remaining']:
            with self.subTest(case_id=row['case_id']):
                line = row['criterionSourceLineFull'].strip()
                self.assertTrue(line.startswith('|'), line)
                self.assertEqual(row['case_id'], line.split('|')[1].strip().strip('`* '))

    def test_full_source_criterion_is_not_scanner_excerpt(self):
        result = inventory()
        long_rows = 0
        for key, suite in result['suites'].items():
            lines = SUITES[key].case_file.read_text(encoding='utf-8').splitlines()
            for row in suite['remaining']:
                full_line = lines[row['source_line'] - 1]
                self.assertEqual(full_line, row['criterionSourceLineFull'])
                if len(full_line) > 160:
                    long_rows += 1
        self.assertGreater(long_rows, 0)

    def test_inventory_preserves_source_and_formal_verdicts(self):
        paths = [path for key in SUITES
                 for path in (SUITES[key].case_file, DOCS_TESTS / f'验收账本-{key}.md')]
        before = {path: hashlib.sha256(path.read_bytes()).hexdigest() for path in paths}
        inventory()
        self.assertEqual(before, {path: hashlib.sha256(path.read_bytes()).hexdigest() for path in paths})

    def test_all_remaining_ids_are_unique_and_counts_conserve_229(self):
        result = inventory()
        self.assertEqual(sum(result['totals'].values()), 94 + 135)
        rows = [row for suite in result['suites'].values() for row in suite['remaining']]
        self.assertEqual(len(rows), len({row['case_id'] for row in rows}))
        self.assertTrue(all(row['verdict'] != 'PASS' for row in rows))
        self.assertEqual(len(rows), 229 - result['totals'].get('PASS', 0))


if __name__ == '__main__':
    unittest.main()
