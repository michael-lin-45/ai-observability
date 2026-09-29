r"""设计/测试文档表格列数体检（`AGENTS.md §4` 配套检查）。

判定口径：
- 表头列数 = 分隔行上一行按**未转义**竖线切分后的单元格数
- 真缺陷 = 数据行切分出的单元格数多于表头 ⇒ GFM 会丢弃超出的单元格，判据/编号/命令在页面上不可见
- 观感 = 行内含 `\|` ⇒ 列数保留，但代码段里会渲染出字面反斜杠，且容易被后来者误读

用法：
    python scripts/observability/table_pipe_audit.py                     # 扫默认四组
    python scripts/observability/table_pipe_audit.py "docs/specs/**/*.md"  # 指定 glob

退出码：0 = 无真缺陷；1 = 存在真缺陷（可直接进 CI/提交前检查）。
"""
from __future__ import annotations

import argparse
import glob
import re
import sys

# 本脚本要当提交前检查用：GBK 控制台打印中文会先崩在编码上，判据反而看不到
for _stream in (sys.stdout, sys.stderr):
    if hasattr(_stream, "reconfigure"):
        _stream.reconfigure(encoding="utf-8", errors="replace")

SPLIT = re.compile(r"(?<!\\)\|")
SEPARATOR = re.compile(r"^\s*\|[\s:|-]+\|\s*$")

DEFAULT_PATTERNS = (
    "docs/specs/observability/design/*.md",
    "docs/tests/observability/*.md",
    "docs/plans/*.md",
    "docs/reviews/observability/*.md",
)


def cells(line: str) -> list[str]:
    return SPLIT.split(line.strip().strip("|"))


def audit(path: str) -> tuple[list[tuple[int, int, int]], int]:
    real: list[tuple[int, int, int]] = []
    cosmetic = 0
    header_cols = 0
    previous = ""
    with open(path, encoding="utf-8") as handle:
        for num, line in enumerate(handle, 1):
            stripped = line.strip()
            if SEPARATOR.match(stripped) and "-" in stripped and previous.strip().startswith("|"):
                header_cols = len(cells(previous))
                previous = line
                continue
            if stripped.startswith("|") and header_cols:
                got = len(cells(stripped))
                if got > header_cols:
                    real.append((num, got, header_cols))
                if "\\|" in stripped:
                    cosmetic += 1
            elif not stripped.startswith("|"):
                header_cols = 0
            previous = line
    return real, cosmetic


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("patterns", nargs="*", default=list(DEFAULT_PATTERNS))
    parser.add_argument("--show-cosmetic", action="store_true", help="一并列出仅观感问题的行")
    args = parser.parse_args()

    total = 0
    for pattern in args.patterns:
        for path in sorted(glob.glob(pattern, recursive=True)):
            real, cosmetic = audit(path)
            if not real and not (args.show_cosmetic and cosmetic):
                continue
            total += len(real)
            print(f"{path}  真缺陷={len(real)}  转义观感={cosmetic}")
            for num, got, hdr in real[:8]:
                print(f"    行{num}: 单元格 {got} > 表头 {hdr}")
    print(f"\n合计真缺陷行 = {total}")
    return 1 if total else 0


if __name__ == "__main__":
    sys.exit(main())
