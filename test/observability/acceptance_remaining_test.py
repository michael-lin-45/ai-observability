import hashlib
import unittest

from acceptance_ledger import DOCS_TESTS, SUITES
from acceptance_remaining import inventory


class RemainingInventoryTest(unittest.TestCase):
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
        paths = [path for key in ('oj', 't0')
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
