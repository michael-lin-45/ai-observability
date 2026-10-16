r"""验收账本"覆盖守卫"契约测试。

`--write` 会整体重写账本骨架。账本一旦开始有人逐案签核，无脑重写就会把人填的
PASS/FAIL/BLOCKED 全部冲掉——这比没有守卫更危险，因为它静默。本测试钉住四件事：

1. 骨架行（`⬜`）不算已填判定，不会被误当结论读回；
2. 人工判定能被原样套回同名行，且新增行保持未填；
3. 账本里存在、用例文件已消失的 ID（孤儿）必须被报出来，不得静默丢行；
4. 列数对不上的行（典型成因：单元里写了未转义竖线）必须报警，不能静默忽略判定。

用法::

    pytest test/observability/acceptance_ledger_guard_test.py
    python test/observability/acceptance_ledger_guard_test.py
"""

from __future__ import annotations

import importlib.util
import sys
import tempfile
from pathlib import Path

_MODULE_PATH = Path(__file__).with_name("acceptance_ledger.py")


def _load_module():
    spec = importlib.util.spec_from_file_location("acceptance_ledger_under_test", _MODULE_PATH)
    module = importlib.util.module_from_spec(spec)
    assert spec.loader is not None
    sys.modules[spec.name] = module
    spec.loader.exec_module(module)
    return module


ledger = _load_module()

_FIELDS = ("verdict", "evidence", "command", "defect", "blocked_reason", "unblock", "retest_at")


def _row(module, case_id: str, group: str = "OJ-JAVA", **kwargs):
    return module.CaseRow(case_id=case_id, group=group, priority="P0", **kwargs)


def _scan(module, rows):
    spec = module.SuiteSpec(
        key="oj",
        title="测试套件",
        case_file=Path("样例用例.md"),
        expected_cases=len(rows),
        expected_groups=1,
        id_layout="qualified",
        qualified_prefix="OJ",
    )
    groups: dict[str, int] = {}
    for row in rows:
        groups[row.group] = groups.get(row.group, 0) + 1
    return module.SuiteScan(spec=spec, rows=rows, groups=groups)


def _data_line(case_id: str, verdict: str, evidence: str = "", blocked: str = "", unblock: str = "") -> str:
    """11 列：序号/ID/组/级/判定/证据/命令/缺陷/阻断原因/解除条件/复测时间。"""
    return (
        f"| 1 | `{case_id}` | `OJ-JAVA` | P0 | {verdict} | {evidence} | cmd.sh "
        f"|  | {blocked} | {unblock} |  |"
    )


def test_skeleton_rows_are_not_treated_as_verdicts():
    text = "\n".join([_data_line("OJ-JAVA-01", "⬜"), _data_line("OJ-JAVA-02", "PASS", "report.md")])
    filled = ledger.parse_ledger_verdicts(text).filled
    assert list(filled) == ["OJ-JAVA-02"], "未填骨架行不得被读成判定"
    assert filled["OJ-JAVA-02"]["evidence"] == "report.md"


def test_header_and_summary_rows_are_ignored():
    text = (
        "| 组 | 条数 | PASS | FAIL | BLOCKED | NOT_RUN | SKIP | 未填 |\n"
        "|---|---|---|---|---|---|---|---|\n"
        + _data_line("OJ-JAVA-03", "BLOCKED", blocked="缺 Studio DB", unblock="拿到只读库")
    )
    parsed = ledger.parse_ledger_verdicts(text)
    assert list(parsed.filled) == ["OJ-JAVA-03"]
    assert parsed.filled["OJ-JAVA-03"]["blocked_reason"] == "缺 Studio DB"
    assert parsed.malformed == [], "表头与统计行不该被判为畸形"


def test_malformed_row_is_reported_not_silently_dropped():
    """单元里混入未转义竖线 ⇒ 12 列。这类行的判定必须被报警，不能被静默吞掉。"""
    broken = "| 1 | `OJ-JAVA-04` | `OJ-JAVA` | P0 | FAIL | a.md | cmd.sh |  | 断言 `a|b` 不过 |  |  |"
    parsed = ledger.parse_ledger_verdicts(broken)
    assert parsed.filled == {}, "畸形行不得被当成正常读回"
    assert len(parsed.malformed) == 1, "畸形数据行必须被报出"


def test_apply_verdicts_carries_values_and_reports_orphans():
    rows = [_row(ledger, "OJ-JAVA-01"), _row(ledger, "OJ-JAVA-02")]
    scan = _scan(ledger, rows)
    existing = {
        "OJ-JAVA-01": dict(zip(_FIELDS, ("PASS", "a.md", "mvn -q test", "", "", "", ""))),
        "OJ-JAVA-99": dict(zip(_FIELDS, ("FAIL", "b.md", "", "", "", "", ""))),
    }
    applied, orphans = ledger.apply_verdicts(scan, existing)
    assert applied == 1
    assert rows[0].verdict == "PASS" and rows[0].evidence == "a.md"
    assert rows[1].verdict == "", "新增用例必须保持未填"
    assert orphans == ["OJ-JAVA-99"], "孤儿 ID 必须被报出，不得静默丢弃"


def test_render_then_parse_roundtrip_keeps_verdicts_stable():
    """守卫的闭环判据：带着已填判定重生成一次，再读回来必须一模一样。"""
    scan = _scan(ledger, [_row(ledger, "OJ-JAVA-01"), _row(ledger, "OJ-JAVA-02")])
    ledger.apply_verdicts(
        scan,
        {"OJ-JAVA-01": dict(zip(_FIELDS, ("BLOCKED", "e", "c", "D-1", "无 key", "给测试 key", "2026-09-29")))},
    )
    first = ledger.render_suite(scan)
    refilled = ledger.parse_ledger_verdicts(first)
    assert refilled.malformed == []
    assert refilled.filled["OJ-JAVA-01"]["blocked_reason"] == "无 key"

    scan2 = _scan(ledger, [_row(ledger, "OJ-JAVA-01"), _row(ledger, "OJ-JAVA-02")])
    applied, orphans = ledger.apply_verdicts(scan2, refilled.filled)
    second = ledger.render_suite(scan2)
    assert (applied, orphans) == (1, [])
    assert second == first, "重生成必须幂等：同内容不得漂移"


def test_probe_verdicts_survive_the_guard():
    """Studio 探针只产 `BACKEND_PROBE_*`；若词表缺这两个值，守卫会把探针结论当未填丢掉。"""
    line = _data_line("SP-A", "BACKEND_PROBE_FAIL", evidence="tmp/debug/sp-a.log")
    parsed = ledger.parse_ledger_verdicts(line)
    assert list(parsed.filled) == ["SP-A"], "探针判定必须被读回"
    assert parsed.filled["SP-A"]["evidence"] == "tmp/debug/sp-a.log"


def test_summary_is_derived_from_all_five_verdicts_and_unfilled_rows():
    scan = _scan(ledger, [_row(ledger, f"OJ-JAVA-0{index}", verdict=value)
                          for index, value in enumerate(("PASS", "FAIL", "BLOCKED", "NOT_RUN", "SKIP", ""), 1)])
    rendered = ledger.render_suite(scan)
    assert "| `OJ-JAVA` | 6 | 1 | 1 | 1 | 1 | 1 | 1 |" in rendered
    assert "| **合计** | **6** | 1 | 1 | 1 | 1 | 1 | 1 |" in rendered


def test_probe_summary_preserves_backend_only_verdict_names():
    scan = _scan(ledger, [_row(ledger, f"SP-{index}", group="SP", verdict=value)
                          for index, value in enumerate(("BACKEND_PROBE_PASS", "BACKEND_PROBE_FAIL", "BLOCKED", ""), 1)])
    scan.spec = ledger.SuiteSpec(key="sp", title="探针", case_file=Path("probe.md"),
                                expected_cases=4, expected_groups=1, id_layout="probe")
    rendered = ledger.render_suite(scan)
    assert "| 组 | 条数 | BACKEND_PROBE_PASS | BACKEND_PROBE_FAIL | BLOCKED | NOT_RUN | 未填 |" in rendered
    assert "| `SP` | 4 | 1 | 1 | 1 | 0 | 1 |" in rendered
    assert "| **合计** | **4** | 1 | 1 | 1 | 0 | 1 |" in rendered


def test_qualified_scanner_ignores_prose_and_other_cases_expectation_cells():
    text = (
        '> 决策注：OJ-STUDIO-01 只在生产阶段验收。\n'
        '| OJ-IDENT-01 | 参考 OJ-STUDIO-02，不是本行定义 | P1 |\n'
        '| `OJ-STUDIO-01` | mode=1 生产过滤 | P0 |\n'
        '| OJ-STUDIO-02 | PII 掩码 | P0 |\n'
    )
    with tempfile.TemporaryDirectory() as directory:
        path = Path(directory) / 'cases.md'
        path.write_text(text, encoding='utf-8')
        spec = ledger.SuiteSpec(key='oj', title='fixture', case_file=path,
                                expected_cases=3, expected_groups=2,
                                id_layout='qualified', qualified_prefix='OJ')
        scan = ledger.scan_suite(spec)
    assert scan.problems == []
    rows = {row.case_id: row for row in scan.rows}
    assert rows['OJ-STUDIO-01'].source_line == 3, '正文引用不能抢占真实定义'
    assert rows['OJ-STUDIO-01'].priority == 'P0'
    assert rows['OJ-STUDIO-02'].source_line == 4, '别行预期引用不是定义'


def test_qualified_scanner_expands_only_first_cell_folded_definitions():
    text = (
        '> 说明 OJ-STUDIO-01..03\n'
        '| **OJ-STUDIO-01..03** | 逐案验证，另见 OJ-IDENT-09 | P0 |\n'
    )
    with tempfile.TemporaryDirectory() as directory:
        path = Path(directory) / 'folded.md'
        path.write_text(text, encoding='utf-8')
        spec = ledger.SuiteSpec(key='oj', title='fixture', case_file=path,
                                expected_cases=3, expected_groups=1,
                                id_layout='qualified', qualified_prefix='OJ')
        scan = ledger.scan_suite(spec)
    assert scan.problems == [], scan.problems
    assert [row.case_id for row in scan.rows] == ['OJ-STUDIO-01', 'OJ-STUDIO-02', 'OJ-STUDIO-03']
    assert all(row.source_line == 2 and row.priority == 'P0' for row in scan.rows)


def _check_text(scan, text):
    with tempfile.TemporaryDirectory() as directory:
        original = ledger.DOCS_TESTS
        ledger.DOCS_TESTS = Path(directory)
        try:
            (ledger.DOCS_TESTS / f"验收账本-{scan.spec.key}.md").write_text(text, encoding="utf-8")
            return ledger.check_ledger(scan)
        finally:
            ledger.DOCS_TESTS = original


def test_check_accepts_summary_derived_from_detail_without_changing_scan():
    scan = _scan(ledger, [_row(ledger, "OJ-JAVA-01", verdict="PASS"),
                          _row(ledger, "OJ-JAVA-02", verdict="NOT_RUN"),
                          _row(ledger, "OJ-JAVA-03")])
    text = ledger.render_suite(scan)
    for row in scan.rows:
        row.verdict = ""
    assert _check_text(scan, text) == []
    assert all(row.verdict == "" for row in scan.rows), "只读检查不得修改扫描结果或判定"


def test_check_rejects_stale_group_even_when_total_is_correct():
    scan = _scan(ledger, [_row(ledger, "OJ-JAVA-01", verdict="PASS"),
                          _row(ledger, "OJ-JAVA-02", verdict="NOT_RUN")])
    text = ledger.render_suite(scan).replace(
        "| `OJ-JAVA` | 2 | 1 | 0 | 0 | 1 | 0 | 0 |",
        "| `OJ-JAVA` | 2 | 0 | 0 | 0 | 2 | 0 | 0 |")
    problems = _check_text(scan, text)
    assert any("汇总" in p and "OJ-JAVA" in p for p in problems), problems


def test_check_rejects_stale_total_even_when_groups_are_correct():
    scan = _scan(ledger, [_row(ledger, "OJ-JAVA-01", verdict="PASS"),
                          _row(ledger, "OJ-JAVA-02", verdict="NOT_RUN")])
    text = ledger.render_suite(scan).replace(
        "| **合计** | **2** | 1 | 0 | 0 | 1 | 0 | 0 |",
        "| **合计** | **2** | 0 | 0 | 0 | 2 | 0 | 0 |")
    problems = _check_text(scan, text)
    assert any("汇总" in p and "合计" in p for p in problems), problems


def test_check_keeps_probe_vocabulary_and_rejects_stale_probe_total():
    scan = _scan(ledger, [_row(ledger, "SP-A", group="SP", verdict="BACKEND_PROBE_PASS"),
                          _row(ledger, "SP-B", group="SP", verdict="NOT_RUN")])
    scan.spec = ledger.SuiteSpec(key="sp", title="探针", case_file=Path("probe.md"),
                                expected_cases=2, expected_groups=1, id_layout="probe")
    text = ledger.render_suite(scan)
    assert _check_text(scan, text) == []
    stale = text.replace("| **合计** | **2** | 1 | 0 | 0 | 1 | 0 |",
                         "| **合计** | **2** | 0 | 0 | 0 | 2 | 0 |")
    problems = _check_text(scan, stale)
    assert any("汇总" in p and "合计" in p for p in problems), problems


def _main() -> int:
    tests = [obj for name, obj in sorted(globals().items()) if name.startswith("test_")]
    failed = 0
    for test in tests:
        try:
            test()
            print(f"  PASS {test.__name__}")
        except AssertionError as exc:
            failed += 1
            print(f"  FAIL {test.__name__}: {exc}")
    print(f"\n{len(tests) - failed}/{len(tests)} 通过")
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(_main())
