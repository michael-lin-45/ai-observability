#!/usr/bin/env python
"""Read-only OJ/T0 remaining-case export; never assigns or changes verdicts."""
from __future__ import annotations

import argparse
from collections import Counter
from dataclasses import asdict
import json
from pathlib import Path

from acceptance_ledger import (
    DOCS_TESTS, REPO_ROOT, SUITES, apply_verdicts, check_ledger,
    parse_ledger_verdicts, scan_suite,
)


def inventory() -> dict:
    suites = {}
    totals: Counter = Counter()
    for key in ('oj', 't0'):
        scan = scan_suite(SUITES[key])
        errors = scan.problems + check_ledger(scan)
        parsed = parse_ledger_verdicts((DOCS_TESTS / f'验收账本-{key}.md').read_text(encoding='utf-8'))
        if parsed.malformed:
            errors.append(f'malformed ledger rows: {parsed.malformed}')
        _, orphans = apply_verdicts(scan, parsed.filled)
        if orphans:
            errors.append(f'orphan IDs: {orphans}')
        if errors:
            raise ValueError(f'{key}: {errors}')
        counts = Counter(row.verdict for row in scan.rows)
        totals.update(counts)
        source_lines = scan.spec.case_file.read_text(encoding='utf-8').splitlines()
        remaining = []
        for row in scan.rows:
            if row.verdict == 'PASS':
                continue
            record = asdict(row)
            record['rawExcerpt'] = record.pop('raw') # shared scanner intentionally truncates to 160 chars
            record['criterionSourceLineFull'] = source_lines[row.source_line - 1]
            remaining.append(record)
        suites[key] = {
            'total': scan.case_count, 'counts': dict(counts),
            'caseSource': scan.spec.case_file.relative_to(REPO_ROOT).as_posix(),
            'remaining': remaining,
        }
    return {'totals': dict(totals), 'suites': suites,
            'verdictPolicy': 'Existing formal verdicts only; a passing slice never promotes a whole case.',
            'excluded': 'LC and SP are separate acceptance scopes.'}


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--output', type=Path, required=True)
    args = parser.parse_args()
    payload = inventory()
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(payload, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
    print(json.dumps(payload['totals']))
