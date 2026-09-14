#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""给权威工作簿的公式补上跨表引用的单引号（Excel 对中文表名要求加引号）。

背景：`MetricWorkbookFormulaContractTest` 的第三项断言要求「跨表引用必须加引号」。
实测 2933 个公式单元格里有 11623 处写成 `指标字典!$B$3`（应为 `'指标字典'!$B$3`），
Excel 端会把整列算成 `#NAME?`。

安全网（改完必须逐项确认）：
  1. 本脚本只改 <f> 的公式文本，不动值、不动样式；
  2. 改完用 `tmp/debug/scan-workbook-formulas.py` 复核三项断言（unquotedRefs 应归零）；
  3. 再用生成器重跑 yml 并与改前逐行 diff —— **只应差 source_sha256**，
     若出现别的差异说明 openpyxl 往返把工作簿改坏了，必须回滚备份。

用法：
    python scripts/fix-workbook-sheet-quotes.py            # dry-run，只统计
    python scripts/fix-workbook-sheet-quotes.py --apply    # 落盘改写
"""
from __future__ import annotations

import argparse
import re
import sys

import openpyxl

WORKBOOK = (
    "docs/specs/AI_Agent可观测指标体系_整合_0830V10_整改版_0910全链路口径同步_公式修复.xlsx"
)
# 合法"无需引号"的表名：字母/下划线开头，后接字母数字下划线
BARE_NAME = re.compile(r"^[A-Za-z_][A-Za-z0-9_]*$")


def needs_quote(name: str) -> bool:
    return not BARE_NAME.match(name)


def fix_formula(formula: str, quoted_names: list[str]) -> tuple[str, int]:
    hits = 0
    result = formula
    for name in quoted_names:
        # (?<!') 保证已经加过引号的不重复处理
        result, count = re.subn(r"(?<!')" + re.escape(name) + r"!", "'" + name + "'!", result)
        hits += count
    return result, hits


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--apply", action="store_true", help="落盘改写工作簿")
    parser.add_argument("--workbook", default=WORKBOOK)
    args = parser.parse_args()

    workbook = openpyxl.load_workbook(args.workbook)
    quoted_names = [name for name in workbook.sheetnames if needs_quote(name)]
    print("sheets needing quotes:", quoted_names)

    touched_cells = 0
    total_hits = 0
    per_sheet: dict[str, int] = {}
    for sheet in workbook.worksheets:
        for row in sheet.iter_rows():
            for cell in row:
                value = cell.value
                if not isinstance(value, str) or not value.startswith("="):
                    continue
                fixed, hits = fix_formula(value, quoted_names)
                if hits:
                    touched_cells += 1
                    total_hits += hits
                    per_sheet[sheet.title] = per_sheet.get(sheet.title, 0) + hits
                    if args.apply:
                        cell.value = fixed

    print("cells with unquoted refs = %d, total refs = %d" % (touched_cells, total_hits))
    for title, hits in sorted(per_sheet.items(), key=lambda kv: -kv[1]):
        print("   %-16s %d" % (title, hits))

    if not args.apply:
        print("dry-run only (pass --apply to write the workbook)")
        return 0

    workbook.save(args.workbook)
    print("written ->", args.workbook)
    return 0


if __name__ == "__main__":
    sys.exit(main())
