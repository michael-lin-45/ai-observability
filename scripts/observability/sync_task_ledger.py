"""Mirror 1101 Markdown work items into the existing Excel workbook."""

import argparse
from copy import copy
import hashlib
from io import BytesIO
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import tempfile

from openpyxl import load_workbook


ROOT = Path(__file__).resolve().parents[2]
PLANS = ROOT / "docs/plans"
MARKDOWN = PLANS / "2026-10-05-遗留任务总表.md"
COMPLETED = PLANS / "2026-10-05-遗留任务总表-已通过工作项.md"
WORKBOOK = PLANS / "Jiuwen-Java高码-任务总表.xlsx"
WORK_SHEET = "全量工作项"
HEADERS = ("编号", "优先级", "当前状态", "交付线", "线内顺位", "开工条件", "处理位置",
           "议题", "进展与证据", "剩余条件与准出")
EXCEL_COLUMNS = (2, 5, 6, 7, 8, 9, 10, 4, 11, 12)
HEADER_LINE = "| " + " | ".join(HEADERS) + " |"
RUNTIME = Path.home() / ".cache/codex-runtimes/codex-primary-runtime/dependencies"
GUIDE = {
    "A3": "Markdown 遗留总表是当前工作项的来源。本表每 24 小时镜像，1102 只读。",
    "B17": "日常按任务 ID 单写 Markdown。本表按编号回读校验，历史和正式状态独立保留。",
}


def encode_cell(value):
    if value is None:
        return "—"
    return str(value).replace("\r\n", "\n").replace("\r", "\n").replace("|", "&#124;").replace("\n", "<br>")


def parse_markdown(text):
    records = {}
    in_table = False
    for line in text.splitlines():
        if line == HEADER_LINE:
            in_table = True
            continue
        if not in_table:
            continue
        if not line.startswith("|"):
            in_table = False
            continue
        fields = [cell.strip() for cell in line.strip("|").split("|")]
        if all(re.fullmatch(r":?-+:?", cell) for cell in fields):
            continue
        if len(fields) != len(HEADERS):
            raise ValueError(f"Invalid Markdown task row: {fields[0]}")
        task_id = fields[0]
        if not task_id or task_id in records:
            raise ValueError(f"Missing or duplicate Markdown task ID: {task_id}")
        values = [cell.replace("&#124;", "|").replace("<br>", "\n") for cell in fields]
        values = [None if value in ("", "—") else value for value in values]
        if values[4] is not None:
            values[4] = int(values[4])
        records[task_id] = values
    if not records:
        raise ValueError("Markdown work-item tables are missing")
    return records


def workbook_rows(book):
    sheet = book[WORK_SHEET]
    for header, column in zip(HEADERS, EXCEL_COLUMNS):
        if sheet.cell(4, column).value != header:
            raise ValueError(f"Excel column {column} changed from {header}")
    rows = {}
    for row in range(5, sheet.max_row + 1):
        if sheet.cell(row, 3).value != "工作项":
            continue
        task_id = sheet.cell(row, 2).value
        if not task_id or task_id in rows:
            raise ValueError(f"Missing or duplicate Excel task ID: {task_id}")
        rows[task_id] = row
    return rows


def diff_cells(book, records):
    rows = workbook_rows(book)
    if rows.keys() != records.keys():
        raise ValueError(f"Task IDs differ: Markdown-only={sorted(records.keys() - rows.keys())}, "
                         f"Excel-only={sorted(rows.keys() - records.keys())}")
    sheet = book[WORK_SHEET]
    changes = {}
    for task_id, values in records.items():
        for column, value in zip(EXCEL_COLUMNS[1:], values[1:]):
            cell = sheet.cell(rows[task_id], column)
            if cell.value != value:
                changes[cell.coordinate] = value
    return changes


def verify(before, after, changes):
    if before.sheetnames != after.sheetnames:
        raise ValueError("Excel sheet names changed")
    for left, right in zip(before, after):
        expected = changes.get(left.title, {})
        metadata = lambda sheet: (sheet.dimensions, sheet.freeze_panes, sheet.auto_filter.ref,
                                  str(sheet.merged_cells), sheet.data_validations,
                                  dict(sheet.tables), list(sheet.conditional_formatting),
                                  {k: dict(v) for k, v in sheet.column_dimensions.items()},
                                  {k: dict(v) for k, v in sheet.row_dimensions.items()})
        if metadata(left) != metadata(right):
            raise ValueError(f"Excel metadata changed in {left.title}")
        for old_row, new_row in zip(left.rows, right.rows):
            for old, new in zip(old_row, new_row):
                if new.value != expected.get(old.coordinate, old.value):
                    raise ValueError(f"Unexpected Excel value at {left.title}!{old.coordinate}")
                for field in ("font", "fill", "border", "alignment", "number_format", "protection"):
                    if copy(getattr(old, field)) != copy(getattr(new, field)):
                        raise ValueError(f"Excel formatting changed at {left.title}!{old.coordinate}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apply", action="store_true", help="Publish after independent readback")
    args = parser.parse_args()
    source = MARKDOWN.read_bytes()
    completed = COMPLETED.read_bytes()
    original = WORKBOOK.read_bytes()
    records = parse_markdown((source + b"\n" + completed).decode("utf-8"))
    book = load_workbook(BytesIO(original))
    work_changes = diff_cells(book, records)
    guide = book["使用说明"]
    guide_changes = {cell: text for cell, text in GUIDE.items() if guide[cell].value != text}
    changes = {WORK_SHEET: work_changes, guide.title: guide_changes}
    changed = len(work_changes) + len(guide_changes)
    print(f"Matched {len(records)} work items by ID, {changed} changed cells.", flush=True)
    if not args.apply or not changed:
        return
    lock = WORKBOOK.with_name("~$" + WORKBOOK.name)
    if lock.exists():
        raise RuntimeError("Excel workbook is open")
    parent = ROOT / "tmp/test"
    parent.mkdir(parents=True, exist_ok=True)
    if not parent.resolve().is_relative_to(ROOT):
        raise RuntimeError("Scratch directory is outside the worktree")
    with tempfile.TemporaryDirectory(prefix="task-ledger-", dir=parent) as raw:
        scratch = Path(raw)
        modules = scratch / "node_modules"
        env = os.environ | {"LEDGER_MODULES_LINK": str(modules),
                            "LEDGER_MODULES_TARGET": str(RUNTIME / "node/node_modules")}
        node = RUNTIME / "node/bin/node.exe"
        try:
            subprocess.run(["pwsh.exe", "-Command",
                            "New-Item -ItemType Junction -Path $env:LEDGER_MODULES_LINK "
                            "-Target $env:LEDGER_MODULES_TARGET -ErrorAction Stop | Out-Null"],
                           env=env, check=True)
            script = scratch / "write.mjs"
            shutil.copyfile(Path(__file__).with_suffix(".mjs"), script)
            (scratch / "before.xlsx").write_bytes(original)
            (scratch / "changes.json").write_text(json.dumps(changes, ensure_ascii=False), encoding="utf-8")
            subprocess.run([str(node), str(script)], cwd=scratch, check=True)
            candidate = scratch / "next.xlsx"
            verify(book, load_workbook(candidate), changes)
            if (lock.exists() or MARKDOWN.read_bytes() != source
                    or COMPLETED.read_bytes() != completed or WORKBOOK.read_bytes() != original):
                raise RuntimeError("Markdown or Excel changed during mirror preparation")
            expected = candidate.read_bytes()
            os.replace(candidate, WORKBOOK)
            if WORKBOOK.read_bytes() != expected:
                raise RuntimeError("Excel publication readback differed")
        finally:
            if modules.is_junction():
                modules.rmdir()
    print(f"Published Excel SHA-256 {hashlib.sha256(expected).hexdigest()}")
    print(f"Source Markdown SHA-256 {hashlib.sha256(source).hexdigest()}")
    print(f"Completed Markdown SHA-256 {hashlib.sha256(completed).hexdigest()}")


if __name__ == "__main__":
    main()
