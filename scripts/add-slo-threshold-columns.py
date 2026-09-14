# -*- coding: utf-8 -*-
"""向权威指标工作簿的 D1-D7 明细表追加「预警阈值」「危险阈值」两列，并填入首轮 SLO 值。

背景见 docs/specs/observability/design/28-指标字典SLO阈值补齐-开发设计-0913.md
- 数值列为纯数值（可带 %），属基础单位（unit），由 MetricCatalogGenerator 解析进 yaml。
- 只追加在每张 D 表**最后两列**，不插入中间列，避免破坏「指标字典」主表对源表的公式引用。
- 幂等：列已存在则复用；值已相同则跳过。
- 永不覆写公式单元格（assert 旧值不以 '=' 开头）。

用法：
    python scripts/add-slo-threshold-columns.py --dry-run
    python scripts/add-slo-threshold-columns.py
"""

import argparse
import os
import shutil
import sys

from openpyxl import load_workbook

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
WORKBOOK = os.path.join(
    ROOT,
    "docs/specs/AI_Agent可观测指标体系_整合_0830V10_整改版_0910全链路口径同步_公式修复.xlsx",
)
WARN_COL = "预警阈值"
RISK_COL = "危险阈值"
ID_COL = "指标ID"

SHEETS = [
    "D1_用户交互",
    "D2_运行性能",
    "D3_Agent工具链",
    "D4_服务可靠性",
    "D5_模型知识质量",
    "D6_业务价值",
    "D7_安全观测治理",
]

# 首轮 SLO 值（metric_id -> (预警, 危险)）。依据见设计文档 §3。
SLO = {
    # 大屏可见区 A-D
    "AGT-002": ("97%", "95%"),    # Agent 执行成功率，↑，LOW_BAD
    "REL-005": ("1%", "2%"),      # 服务异常报错率，↓，HIGH_BAD
    "RUN-003": ("800", "1500"),   # 服务端首可见内容耗时 ms，↓
    "RUN-004": ("1500", "3000"),  # 模型 TTFT ms，↓
    "RUN-006": ("200", "400"),    # 知识库向量检索平均耗时 ms，↓
    "RUN-007": ("150", "300"),    # Rerank 精排耗时 ms，↓
    "QLT-011": ("5%", "8%"),      # RAG 无有效检索结果占比，↓
    "QLT-027": ("6%", "8%"),      # 兜底拒答触发率，↓
    "QLT-023": ("50%", "30%"),    # 有评价回答覆盖率，↑
    "BUS-017": ("12%", "6%"),     # 搜索结果卡片点击率，↑（草稿 10/8 档距过窄，已拉开）
    "BUS-012": ("60%", "40%"),    # 业务跳转转化率，↑（草稿 80/75 档距过窄且偏高，已修正）
    # 非大屏，但为让现有 5 条告警规则恢复可用
    "RUN-001": ("3000", "5000"),  # 整轮耗时 ms，↓（对齐告警原 WARNING 5000）
    "REL-018": ("1%", "5%"),      # LLM 调用错误率，↓（告警原值 0.5 无单位，语义歧义，按 0.5% 量级重定）
    "BUS-015": ("80%", "60%"),    # 服务满意度，↑（对齐告警原 < 0.8）
}


def header_of(ws, max_scan=8):
    """返回 (header_row, {header: column})，找不到指标ID列则抛出。"""
    for row in range(1, max_scan + 1):
        values = [ws.cell(row=row, column=col).value for col in range(1, ws.max_column + 1)]
        if any(v is not None and str(v).strip() == ID_COL for v in values):
            headers = {
                str(v).strip(): col
                for col, v in enumerate(values, start=1)
                if v is not None and str(v).strip()
            }
            return row, headers
    raise SystemExit("未找到表头行（含『指标ID』）")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--dry-run", action="store_true", help="只打印计划，不写盘")
    args = parser.parse_args()

    if not os.path.exists(WORKBOOK):
        raise SystemExit("权威工作簿不存在: " + WORKBOOK)

    if not args.dry_run:
        backup = WORKBOOK.replace(".xlsx", ".bak-add-slo-columns.xlsx")
        if not os.path.exists(backup):
            shutil.copy2(WORKBOOK, backup)
            print("已备份 ->", os.path.basename(backup))

    wb = load_workbook(WORKBOOK)
    planned = []
    written = 0
    skipped = 0
    found_ids = set()

    for sheet in SHEETS:
        if sheet not in wb.sheetnames:
            raise SystemExit("缺少工作表: " + sheet)
        ws = wb[sheet]
        header_row, headers = header_of(ws)
        id_column = headers[ID_COL]

        next_column = ws.max_column
        if WARN_COL in headers:
            warn_column = headers[WARN_COL]
        else:
            next_column += 1
            warn_column = next_column
            ws.cell(row=header_row, column=warn_column, value=WARN_COL)
        if RISK_COL in headers:
            risk_column = headers[RISK_COL]
        else:
            next_column += 1
            risk_column = next_column
            ws.cell(row=header_row, column=risk_column, value=RISK_COL)

        for row in range(header_row + 1, ws.max_row + 1):
            raw_id = ws.cell(row=row, column=id_column).value
            if raw_id is None:
                continue
            metric_id = str(raw_id).strip()
            if metric_id not in SLO:
                continue
            found_ids.add(metric_id)
            warn_value, risk_value = SLO[metric_id]
            old_warn = ws.cell(row=row, column=warn_column).value
            old_risk = ws.cell(row=row, column=risk_column).value
            for old in (old_warn, old_risk):
                if old is not None and str(old).startswith("="):
                    raise SystemExit(
                        "%s 第%d行 目标单元格为公式，拒绝覆写" % (sheet, row)
                    )
            if str(old_warn) == warn_value and str(old_risk) == risk_value:
                skipped += 1
                continue
            planned.append((sheet, metric_id, warn_value, risk_value))
            if not args.dry_run:
                ws.cell(row=row, column=warn_column, value=warn_value)
                ws.cell(row=row, column=risk_column, value=risk_value)
                written += 1

    missing = sorted(set(SLO) - found_ids)
    print("=" * 72)
    print("目标指标 %d 项，命中 %d 项" % (len(SLO), len(found_ids)))
    for sheet, metric_id, warn_value, risk_value in planned:
        print("  %-14s %-9s warn=%-7s risk=%-7s" % (sheet, metric_id, warn_value, risk_value))
    if skipped:
        print("  已是最新，跳过 %d 项" % skipped)
    if missing:
        print("!! 未在工作簿中找到: %s" % missing)
        raise SystemExit(1)

    if not args.dry_run and planned:
        wb.save(WORKBOOK)
        print("已写盘: %d 项" % written)
    elif args.dry_run:
        print("[dry-run] 未写盘")
    print("完成")


if __name__ == "__main__":
    sys.exit(main())
