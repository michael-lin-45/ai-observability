#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""验收账本生成器（openJiuwen 七仓 / 共享 T0 / LangChain 二期）。

用途
----
把三套测试用例文件里的**用例 ID 行**扫描成"一 ID 一行"的账本骨架，
供逐案签核使用（`AGENTS.md §1` 要求"只出规划/记录"，本脚本只读不判分）。

设计原则（对应 `docs/plans/openJiuwen与LangChain可观测补测整改计划-20260929.md §0.3`）
-----------------------------------------------------------------------------
1. **一 ID 一行**，含：范围/优先级、证据状态、证据指针、命令、判定、缺陷号、复测时间。
2. **不在脚本里判分**：脚本只负责"把 ID 与已有证据对上"，判定由人/测试运行填。
   这样可以避免"生成器替报告下结论"这种自欺。
3. **证据状态只有 5 个合法值**（禁止用 PASS 冲抵不可执行项）：
   `PASS` / `FAIL` / `BLOCKED` / `NOT_RUN` / `SKIP`。
   其中 `BLOCKED` 必须填 `阻断原因` 与 `解除条件`（这两列由人填，脚本只留空位）。
4. **ID 不重编号**：沿用现行三套基数（OJ 94/15、T0 135/16、LC 140/14）。

用法
----
    python test/observability/acceptance_ledger.py --dry-run      # 只统计，不写文件
    python test/observability/acceptance_ledger.py --write        # 写骨架（默认读回并保留已填判定）
    python test/observability/acceptance_ledger.py --write --discard-verdicts   # 强制重置为骨架
    python test/observability/acceptance_ledger.py --check        # 校验已生成账本的自洽性

输出
----
- 骨架：`docs/tests/observability/验收账本-<suite>.md`（可入库，供逐案签核）
- 统计：stdout（含逐组条数对账，用于核对"折叠写法"展开后的真实条数）
"""

from __future__ import annotations

import argparse
import os
import re
import sys
from dataclasses import dataclass, field
from pathlib import Path
from typing import Iterable

# 账本要当提交前检查用：GBK 控制台下打印 ✓/⊙ 会先崩在编码上，判据反而看不到
for _stream in (sys.stdout, sys.stderr):
    if hasattr(_stream, "reconfigure"):
        _stream.reconfigure(encoding="utf-8", errors="replace")

# ---------------------------------------------------------------------------
# 常量：三套基数与用例文件（相对仓库根）
# ---------------------------------------------------------------------------

REPO_ROOT = Path(__file__).resolve().parents[2]

DOCS_TESTS = REPO_ROOT / "docs" / "tests" / "observability"

SUITES: dict[str, "SuiteSpec"] = {}


@dataclass(frozen=True)
class SuiteSpec:
    """一套用例的规格。

    两套用例文件的 ID 组织方式不同，必须显式声明，不能靠猜：

    - ``qualified``（如 OJ 专项）：表格首列写全限定 ID ``OJ-IDENT-01``。
    - ``grouped``（如 T0 / LC）：行内只写短 ID ``SYS-01``，
      全限定 ID 由**所在 Markdown 标题**声明的组名决定，
      标题形如 ``## 一、系统身份与租户（TC-SYS）`` ⇒ 全限定 ``TC-SYS-01``。
    """

    key: str
    title: str
    case_file: Path
    #: 期望总条数（现行权威基数；不符时脚本会报警而不是静默通过）
    expected_cases: int
    #: 期望组数
    expected_groups: int
    #: 'qualified' = 行内全限定 ID；'grouped' = 标题给组、行内短 ID
    id_layout: str
    #: 短 ID 本体（不含组名），用于 grouped 布局，形如 `SYS-01`
    short_id_re: re.Pattern[str] = re.compile(r"\b([A-Z][A-Z0-9]{1,7}-\d{2})\b")
    #: 标题里的组名，形如 `（TC-SYS）` 或 `（TC-MAPE，双跑对账）`
    group_in_heading_re: re.Pattern[str] = re.compile(
        r"^#{2,4}\s.*?[（(]\s*(TC-[A-Z0-9]+)"
    )
    #: 行内全限定 ID 前缀（qualified 布局用），形如 `OJ`
    qualified_prefix: str = ""


def _spec(
    key: str,
    title: str,
    filename: str,
    expected_cases: int,
    expected_groups: int,
    *,
    id_layout: str,
    qualified_prefix: str = "",
) -> SuiteSpec:
    return SuiteSpec(
        key=key,
        title=title,
        case_file=DOCS_TESTS / filename,
        expected_cases=expected_cases,
        expected_groups=expected_groups,
        id_layout=id_layout,
        qualified_prefix=qualified_prefix,
    )


SUITES["oj"] = _spec(
    "oj",
    "openJiuwen 七仓专项",
    "openJiuwen七仓AI业务可观测整合-测试用例-0927.md",
    expected_cases=94,
    expected_groups=15,
    id_layout="qualified",
    qualified_prefix="OJ",
)
SUITES["sp"] = _spec(
    "sp",
    "Studio 一期后端轨 A 探针（不作生产准出）",
    "openJiuwen七仓AI业务可观测整合-测试用例-0927.md",
    expected_cases=8,
    expected_groups=1,
    id_layout="probe",
)
SUITES["t0"] = _spec(
    "t0",
    "共享 T0（多系统并存）",
    "多系统并存与语义映射配置化-测试用例-0922.md",
    expected_cases=135,
    expected_groups=16,
    id_layout="grouped",
)
SUITES["lc"] = _spec(
    "lc",
    "LangChain 二期",
    "LangChain与LangGraph适配-测试用例-0922.md",
    expected_cases=140,
    expected_groups=14,
    id_layout="grouped",
)


# ---------------------------------------------------------------------------
# 扫描
# ---------------------------------------------------------------------------

#: 折叠写法 `OJ-IDENT-01..05` / `SYS-01..05`（可选带组名前缀）
_FOLDED_RANGE = re.compile(r"\b([A-Z][A-Z0-9]{0,7}(?:-[A-Z0-9]+)?)-(\d{2})\.\.(\d{2})\b")

#: 显式排除的"非用例 ID"：这些短名不是用例，出现时不算
_NOT_A_CASE = frozenset({"STEP-01", "STEP-02", "TBD-01"})


@dataclass
class CaseRow:
    case_id: str
    group: str
    priority: str = ""          # P0 / P1 / P2（从用例行里尽力抽取）
    source_line: int = 0        # 用例文件行号，便于回溯
    raw: str = ""               # 原始行（截断），供人工核对

    # 以下由人/测试运行填写，脚本只留空位
    verdict: str = ""           # PASS / FAIL / BLOCKED / NOT_RUN / SKIP
    evidence: str = ""          # 证据指针（报告路径 / Surefire target / 截图）
    command: str = ""           # 复现命令
    defect: str = ""            # 缺陷号
    blocked_reason: str = ""    # BLOCKED 必填
    unblock: str = ""           # BLOCKED 必填：解除条件
    retest_at: str = ""         # 复测时间


@dataclass
class SuiteScan:
    spec: SuiteSpec
    rows: list[CaseRow] = field(default_factory=list)
    groups: dict[str, int] = field(default_factory=dict)
    problems: list[str] = field(default_factory=list)

    @property
    def case_count(self) -> int:
        return len(self.rows)


def _priority_from(text: str) -> str:
    """从用例行里尽力抽取 P0/P1/P2。抽不到就返回空串（不猜）。"""
    m = re.search(r"\b(P[0-2])\b", text)
    return m.group(1) if m else ""


def _first_table_cell(line: str) -> str | None:
    """取 Markdown 表格行的首列内容；非表格数据行返回 None。

    表头分隔行（`|---|---|`）返回 None。这样只会把真正的用例行算进来，
    正文里引用的其它组 ID 不会被误计。
    """
    stripped = line.strip()
    if not stripped.startswith("|"):
        return None

    cells = [c.strip() for c in stripped.strip("|").split("|")]
    if not cells:
        return None

    first = cells[0]
    # 去掉 Markdown 强调标记：用例文件里有 `| **SEC-11** |` 这种加粗写法
    first = first.replace("**", "").replace("`", "").strip()
    if not first or set(first) <= set("-: "):        # 分隔行
        return None
    if first in ("ID", "编号", "用例", "#"):           # 表头
        return None
    return first


def _expand_folded(line: str, *, prefix: str = "") -> list[str]:
    """展开 `X-01..05` 折叠区间，返回补全后的 ID 列表（不含行内其它 ID）。"""
    out: list[str] = []
    for m in _FOLDED_RANGE.finditer(line):
        stem, start_s, end_s = m.group(1), m.group(2), m.group(3)
        start, end = int(start_s), int(end_s)
        if not (start <= end <= start + 30):      # 防御：区间异常视为误匹配
            continue
        base = f"{prefix}-{stem}" if prefix else stem
        out.extend(f"{base}-{i:02d}" for i in range(start, end + 1))
    return out


def scan_suite(spec: SuiteSpec) -> SuiteScan:
    """扫一套用例文件，返回逐 ID 行。

    两种布局分别处理：
    - ``qualified``：仅表格首列完整全限定 ID 或折叠定义，不收正文/引用。
    - ``grouped``：标题声明当前组（``（TC-XXX）``），行内只有短 ID ``XXX-01``，
      拼成 ``TC-XXX-01``。
    """
    scan = SuiteScan(spec=spec)

    if not spec.case_file.exists():
        scan.problems.append(f"用例文件不存在：{spec.case_file}")
        return scan

    text = spec.case_file.read_text(encoding="utf-8", errors="replace")

    if spec.id_layout == "probe":
        # Studio 一期后端轨 A 探针：ID 形如 `SP-A`，无 P0/P1 分级，判定词是 BACKEND_PROBE_*
        probe_re = re.compile(r"^SP-[A-Z]$")
        candidates = []
        for lineno, line in enumerate(text.splitlines(), start=1):
            cell = _first_table_cell(line)
            if cell is None or not probe_re.fullmatch(cell):
                continue
            candidates.append((lineno, [cell], line))
    elif spec.id_layout == "qualified":
        qualified_re = re.compile(
            rf"\b({spec.qualified_prefix}-[A-Z0-9]+-\d{{2}})\b"
        )
        candidates = []
        for lineno, line in enumerate(text.splitlines(), start=1):
            cell = _first_table_cell(line)
            if cell is None:
                continue
            if qualified_re.fullmatch(cell):
                ids = [cell]
            elif _FOLDED_RANGE.fullmatch(cell):
                ids = [cid for cid in _expand_folded(cell) if qualified_re.fullmatch(cid)]
            else:
                continue
            candidates.append((lineno, ids, line))
    else:
        candidates = []
        current_group = ""
        for lineno, line in enumerate(text.splitlines(), start=1):
            hm = spec.group_in_heading_re.match(line)
            if hm:
                current_group = hm.group(1)
                continue

            if not current_group:
                continue

            # 只认**表格行首列**（`| XXX-01 | ...`）或竖排用例行的开头，
            # 避免把预期/步骤里引用的其它组 ID（如"同 SEC-05"）误算成本组用例。
            cell = _first_table_cell(line)
            if cell is None:
                continue

            ids = _expand_folded(cell)
            ids.extend(m.group(1) for m in spec.short_id_re.finditer(cell))

            # 短 ID 形如 `ADM-01`；组名 `TC-ADM` 已在标题里 ⇒ 补序号即可，
            # 不要叠加组名（否则得到 `TC-ADM-ADM-01`）。
            norm: list[str] = []
            for cid in ids:
                if cid.startswith(f"{current_group}-"):
                    norm.append(cid)                     # 已全限定
                else:
                    stem, _, seq = cid.rpartition("-")
                    norm.append(f"{current_group}-{seq}" if seq else f"{current_group}-{cid}")
            candidates.append((lineno, norm, line))

    seen: set[str] = set()
    for lineno, ids, line in candidates:
        for case_id in ids:
            if case_id in seen or case_id in _NOT_A_CASE:
                continue
            seen.add(case_id)

            group = case_id.rsplit("-", 1)[0]
            scan.rows.append(
                CaseRow(
                    case_id=case_id,
                    group=group,
                    priority=_priority_from(line),
                    source_line=lineno,
                    raw=line.strip()[:160],
                )
            )
            scan.groups[group] = scan.groups.get(group, 0) + 1

    # 对账：条数与组数必须与现行基数一致，否则报警（不静默）
    if scan.case_count != spec.expected_cases:
        scan.problems.append(
            f"{spec.key}: 实测 {scan.case_count} 条，现行基数 {spec.expected_cases} 条，"
            f"差 {scan.case_count - spec.expected_cases:+d} ⇒ 先查折叠写法或基数是否过期"
        )
    if len(scan.groups) != spec.expected_groups:
        scan.problems.append(
            f"{spec.key}: 实测 {len(scan.groups)} 组，现行基数 {spec.expected_groups} 组，"
            f"差 {len(scan.groups) - spec.expected_groups:+d}"
        )

    scan.rows.sort(key=lambda r: (r.group, r.case_id))
    return scan


# ---------------------------------------------------------------------------
# 渲染
# ---------------------------------------------------------------------------

#: 正式用例与 Studio 探针的判定词表分开声明：探针只能产 `BACKEND_PROBE_*`
#: （见用例 §十一 的前置声明），若只收 PASS/FAIL，守卫会把探针结论当"未填"丢掉
_VERDICTS = (
    "PASS", "FAIL", "BLOCKED", "NOT_RUN", "SKIP",
    "BACKEND_PROBE_PASS", "BACKEND_PROBE_FAIL",
)

#: 账本数据行的 11 列：序号/ID/组/级/判定/证据/命令/缺陷/阻断原因/解除条件/复测时间
_LEDGER_COLUMNS = 11
#: 只按未转义竖线切分，避免把单元里的 `a \| b` 误当列分隔
_CELL_SPLIT = re.compile(r"(?<!\\)\|")


@dataclass
class ParsedVerdicts:
    #: case_id → 七列人工填写内容
    filled: dict[str, dict[str, str]] = field(default_factory=dict)
    #: 看着像数据行但列数对不上的行（多因单元里写了未转义竖线）——必须报出来，
    #: 否则判定会被静默忽略，重生成即丢失
    malformed: list[str] = field(default_factory=list)


def parse_ledger_verdicts(text: str) -> ParsedVerdicts:
    """读回已有账本里人工填写的判定列；骨架行（`⬜`）与表头/统计行一律忽略。"""
    result = ParsedVerdicts()
    fields = ("verdict", "evidence", "command", "defect", "blocked_reason", "unblock", "retest_at")
    for line in text.splitlines():
        stripped = line.strip()
        if not stripped.startswith("|"):
            continue
        cells = [c.strip() for c in _CELL_SPLIT.split(stripped.strip("|"))]
        if len(cells) != _LEDGER_COLUMNS:
            if len(cells) > _LEDGER_COLUMNS and re.fullmatch(r"`?[A-Z][A-Z0-9]*-[A-Z]*-?\d{2}`?", cells[1].strip("`")):
                result.malformed.append(stripped[:90])
            continue
        verdict = cells[4].strip("`").strip()
        if verdict not in _VERDICTS:
            continue
        result.filled[cells[1].strip("`").strip()] = dict(zip(fields, cells[4:11]))
    return result


def apply_verdicts(scan: SuiteScan, existing: dict[str, dict[str, str]]) -> tuple[int, list[str]]:
    """把读回的判定套到本次扫描出的同名行上。

    返回（保留条数, 孤儿 ID）：孤儿 = 账本里有但用例文件已不存在的 ID，必须显式报警，
    不得静默丢行——用例增删时这正是"账本与用例文件脱钩"的信号。
    """
    applied = 0
    matched: set[str] = set()
    for row in scan.rows:
        hit = existing.get(row.case_id)
        if not hit:
            continue
        for field, value in hit.items():
            setattr(row, field, value)
        applied += 1
        matched.add(row.case_id)
    return applied, sorted(set(existing) - matched)



def render_suite(scan: SuiteScan) -> str:
    spec = scan.spec
    out: list[str] = []

    out.append(f"# 验收账本 · {spec.title}（{scan.case_count} 条 / {len(scan.groups)} 组）")
    out.append("")
    out.append(
        "> **本文件由 `test/observability/acceptance_ledger.py` 生成骨架，"
        "判定列由逐案执行时填写。**"
    )
    if spec.id_layout == "probe":
        verdict_vocabulary = (
            "> **判定只允许 4 个值**：`BACKEND_PROBE_PASS` / `BACKEND_PROBE_FAIL` / "
            "`BLOCKED` / `NOT_RUN`。"
        )
    else:
        verdict_vocabulary = "> **判定只允许 5 个值**：`PASS` / `FAIL` / `BLOCKED` / `NOT_RUN` / `SKIP`。"
    out.append(">")
    out.append(
        verdict_vocabulary
        + "其中 `BLOCKED` 必须填「阻断原因」与「解除条件」；"
        "**范围内必需项不得以 `SKIP`/`BLOCKED` 冲抵 `PASS` 数**"
        "（依据：补测整改计划 §2、测试报告 §5）。"
    )
    out.append(">")
    out.append(
        f"> 用例来源：`docs/tests/observability/{spec.case_file.name}`；"
        "**ID 不重编号**（现行基数 "
        f"{spec.expected_cases} 条 / {spec.expected_groups} 组）。"
    )
    out.append("")

    # 逐组汇总（方便看进度）
    out.append("## 0. 逐组进度")
    out.append("")
    summary_columns = ("BACKEND_PROBE_PASS", "BACKEND_PROBE_FAIL", "BLOCKED", "NOT_RUN") \
        if spec.id_layout == "probe" else ("PASS", "FAIL", "BLOCKED", "NOT_RUN", "SKIP")
    out.append("| 组 | 条数 | " + " | ".join(summary_columns) + " | 未填 |")
    out.append("|---|" + "---:|" * (len(summary_columns) + 2))

    def summary_counts(rows: list[CaseRow]) -> str:
        counts = [sum(row.verdict == verdict for row in rows) for verdict in summary_columns]
        counts.append(sum(row.verdict not in summary_columns for row in rows))
        return " | ".join(str(count) for count in counts)

    for group in sorted(scan.groups):
        n = scan.groups[group]
        rows = [row for row in scan.rows if row.group == group]
        out.append(f"| `{group}` | {n} | {summary_counts(rows)} |")
    out.append(
        f"| **合计** | **{scan.case_count}** | {summary_counts(scan.rows)} |"
    )
    out.append("")

    # 逐案明细
    out.append("## 1. 逐案明细")
    out.append("")
    out.append(
        "| # | 用例 ID | 组 | 优先级 | 判定 | 证据指针 | 命令/复现 | 缺陷 | 阻断原因 | 解除条件 | 复测时间 |"
    )
    out.append("|---:|---|---|---|---|---|---|---|---|---|---|")

    for idx, row in enumerate(scan.rows, start=1):
        out.append(
            f"| {idx} | `{row.case_id}` | `{row.group}` | {row.priority or '—'} "
            f"| {row.verdict or '⬜'} | {row.evidence or ''} | {row.command or ''} "
            f"| {row.defect or ''} | {row.blocked_reason or ''} | {row.unblock or ''} "
            f"| {row.retest_at or ''} |"
        )
    return "\n".join(out) + "\n"


# ---------------------------------------------------------------------------
# 校验
# ---------------------------------------------------------------------------

def check_ledger(scan: SuiteScan) -> list[str]:
    """校验已生成账本（若存在）的自洽性。"""
    target = DOCS_TESTS / f"验收账本-{scan.spec.key}.md"
    problems: list[str] = []

    if not target.exists():
        problems.append(f"账本未生成：{target}（先跑 --write）")
        return problems

    text = target.read_text(encoding="utf-8")

    # 用例文件里的每个 ID 都必须在账本里出现（账本用反引号包 ID）
    missing = {r.case_id for r in scan.rows if f"`{r.case_id}`" not in text}
    if missing:
        problems.append(
            f"{scan.spec.key}: 账本缺 {len(missing)} 个 ID，例：{sorted(missing)[:5]}"
        )

    # BLOCKED 必须带原因与解除条件
    for line in text.splitlines():
        if "| BLOCKED |" in line:
            cells = [c.strip() for c in line.split("|")]
            if len(cells) >= 12 and (not cells[-4] or not cells[-3]):
                problems.append(f"{scan.spec.key}: BLOCKED 行缺原因/解除条件 → {line[:100]}")

    # A valid ID list does not prove that the displayed progress reflects the
    # detail verdicts. Derive counts from a read-only parse, not from scan rows
    # (which have no verdicts when --check scans the case definition file).
    parsed = parse_ledger_verdicts(text)
    columns = ("BACKEND_PROBE_PASS", "BACKEND_PROBE_FAIL", "BLOCKED", "NOT_RUN") \
        if scan.spec.id_layout == "probe" else ("PASS", "FAIL", "BLOCKED", "NOT_RUN", "SKIP")
    expected: dict[str, list[int]] = {}
    for group in [*sorted(scan.groups), "合计"]:
        members = scan.rows if group == "合计" else [row for row in scan.rows if row.group == group]
        verdicts = [parsed.filled.get(row.case_id, {}).get("verdict", "").strip("`").strip()
                    for row in members]
        expected[group] = [len(members), *[verdicts.count(value) for value in columns],
                           sum(value not in columns for value in verdicts)]
    actual: dict[str, list[int]] = {}
    in_summary = False
    for line in text.splitlines():
        if line.startswith("## 0."):
            in_summary = True
            continue
        if in_summary and line.startswith("## "):
            break
        if not in_summary or not line.lstrip().startswith("|"):
            continue
        cells = [cell.strip().strip("`*").strip()
                 for cell in _CELL_SPLIT.split(line.strip().strip("|"))]
        if not cells or cells[0] not in expected:
            continue
        label = cells[0]
        if label in actual:
            problems.append(f"{scan.spec.key}: 账本汇总 {label} 重复")
        try:
            actual[label] = [int(value) for value in cells[1:]]
        except ValueError:
            problems.append(f"{scan.spec.key}: 账本汇总 {label} 不是有效数字")
    for label, counts in expected.items():
        if actual.get(label) != counts:
            problems.append(f"{scan.spec.key}: 账本汇总 {label} 与明细不符："
                            f"汇总={actual.get(label)}，明细={counts}")

    return problems


# ---------------------------------------------------------------------------
# CLI
# ---------------------------------------------------------------------------

def main(argv: Iterable[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="验收账本生成器")
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--dry-run", action="store_true", help="只统计，不写文件")
    mode.add_argument("--write", action="store_true", help="写首版骨架")
    mode.add_argument("--check", action="store_true", help="校验已生成账本")
    parser.add_argument("--suite", choices=sorted(SUITES), help="只处理某一套")
    parser.add_argument(
        "--discard-verdicts",
        action="store_true",
        help="--write 时不读回已有账本，直接把判定列重置为骨架（默认会保留人工判定）",
    )
    args = parser.parse_args(list(argv) if argv is not None else None)

    keys = [args.suite] if args.suite else sorted(SUITES)
    exit_code = 0

    for key in keys:
        scan = scan_suite(SUITES[key])
        print(f"\n=== {scan.spec.title}（{key}）===")
        print(f"  用例文件：{scan.spec.case_file.relative_to(REPO_ROOT)}")
        print(f"  实测：{scan.case_count} 条 / {len(scan.groups)} 组"
              f"（基数 {scan.spec.expected_cases} / {scan.spec.expected_groups}）")

        if scan.groups:
            for group in sorted(scan.groups):
                print(f"    - {group}: {scan.groups[group]}")

        for p in scan.problems:
            print(f"  ⚠ {p}")
            exit_code = 2

        if args.write:
            target = DOCS_TESTS / f"验收账本-{key}.md"
            if target.exists() and not args.discard_verdicts:
                parsed = parse_ledger_verdicts(target.read_text(encoding="utf-8"))
                applied, orphans = apply_verdicts(scan, parsed.filled)
                print(f"  ⊙ 覆盖守卫：读回并保留 {applied} 条已填判定"
                      f"（用 --discard-verdicts 才重置为骨架）")
                if parsed.malformed:
                    print(f"  ✗ 账本有 {len(parsed.malformed)} 行列数对不上（多为单元里写了未转义竖线），"
                          f"其判定不会被读回：{parsed.malformed[:3]}")
                    exit_code = exit_code or 2
                if orphans:
                    print(f"  ⚠ 账本里 {len(orphans)} 个 ID 已不在用例文件，重生成后不再出现：{orphans[:6]}"
                          f"{'…' if len(orphans) > 6 else ''}")
                    exit_code = exit_code or 2
            target.write_text(render_suite(scan), encoding="utf-8")
            print(f"  ✎ 已写入 {target.relative_to(REPO_ROOT)}")
        elif args.check:
            problems = check_ledger(scan)
            for p in problems:
                print(f"  ✗ {p}")
                exit_code = 3
            # for-else 会在有问题时也打印"通过"，故改成按 problems 判定
            if not problems:
                print("  ✓ 账本自洽性检查通过")

    return exit_code


if __name__ == "__main__":
    sys.exit(main())
