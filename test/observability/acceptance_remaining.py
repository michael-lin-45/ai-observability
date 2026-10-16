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
from acceptance_execution_plan import plan_for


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
            record['executionPlan'] = plan_for(row.case_id)
            remaining.append(record)
        suites[key] = {
            'total': scan.case_count, 'counts': dict(counts),
            'caseSource': scan.spec.case_file.relative_to(REPO_ROOT).as_posix(),
            'remaining': remaining,
        }
    routes = Counter(row['executionPlan']['readiness']
                     for suite in suites.values() for row in suite['remaining'])
    return {'totals': dict(totals), 'suites': suites, 'executionReadiness': dict(routes),
            'verdictPolicy': 'Existing formal verdicts only; a passing slice never promotes a whole case.',
            'excluded': 'LC and SP are separate acceptance scopes.'}


def render_workplan(payload: dict) -> str:
    lines = ['# OJ/T0 未签逐案施工矩阵（只读生成）', '',
             '由 acceptance_remaining.py 读取当前正式账本与用例定义；归类不是判分。原案条件原样保留，不能据此批量签 PASS。', '',
             f"正式统计：{json.dumps(payload['totals'], ensure_ascii=False)}。", '',
             f"执行条件分类（含 NOT_RUN/BLOCKED）：{json.dumps(payload['executionReadiness'], ensure_ascii=False)}。", '',
             'LOCAL=我方可独立推进，不表示现已通过；LOCAL_DEPENDENCY=需另起本地依赖/延期环境；CONTRACT_REVIEW=先同步旧判据；PHASE2=Studio生产后续；EXTERNAL=真实客户/业务/可选实例条件。', '']
    for key, suite in payload['suites'].items():
        lines.extend([f'## {key.upper()}：{suite["total"]}案中的未签项', ''])
        for row in suite['remaining']:
            plan = row['executionPlan']
            lines.extend([f'### {row["case_id"]} — {row["verdict"]} / {plan["readiness"]}', '',
                          f'原定义：[{row["case_id"]}](<{(REPO_ROOT / suite["caseSource"]).as_posix()}:{row["source_line"]}>)；{row["priority"]}。', '',
                          '```text', row['criterionSourceLineFull'], '```', '',
                          f'工作线：{plan["workstream"]}；入口：`{plan["entryPoint"]}`。', '',
                          f'下一动作：{plan["action"]}', '',
                          f'必须补齐：{plan["evidenceRequired"]}', '',
                          f'条件：{"；".join(plan["dependencies"]) or "我方本地执行，隔离写入/故障，不清共享库"}。', '',
                          f'已有证据索引（不等于整案通过）：{row["evidence"] or "无"}。', ''])
    return '\n'.join(lines)


def write_outputs(payload: dict, output: Path, markdown: Path | None) -> None:
    protected = {spec.case_file.resolve() for spec in SUITES.values()}
    protected.update((DOCS_TESTS / f'验收账本-{key}.md').resolve() for key in SUITES)
    destinations = [output.resolve()] + ([markdown.resolve()] if markdown else [])
    if any(path in protected for path in destinations):
        raise ValueError('protected acceptance input: reports cannot overwrite cases or formal ledgers')
    if len(destinations) != len(set(destinations)):
        raise ValueError('JSON and Markdown report destinations must differ')
    # Validate every destination before making any directory or writing either report.
    encoded = json.dumps(payload, ensure_ascii=False, indent=2) + '\n'
    rendered = render_workplan(payload) + '\n' if markdown else None
    output.parent.mkdir(parents=True, exist_ok=True)
    output.write_text(encoded, encoding='utf-8')
    if markdown:
        markdown.parent.mkdir(parents=True, exist_ok=True)
        markdown.write_text(rendered, encoding='utf-8')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--output', type=Path, required=True)
    parser.add_argument('--markdown', type=Path, help='Optional reviewable per-case workplan; never the formal ledger')
    args = parser.parse_args()
    payload = inventory()
    write_outputs(payload, args.output, args.markdown)
    print(json.dumps(payload['totals']))
    print(json.dumps(payload['executionReadiness']))
