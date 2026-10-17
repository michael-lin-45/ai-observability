"""银行专项用例表的**状态复算器**（详设 79 §14.1 与测试方案 §11 的"数字必须可核"落点）。

为什么要有它：这一路的基数与四状态数每轮都要写进 79、测试方案、用例与实跑记录，
而"凭记忆引用"在本仓已经错过三次（折叠写法 `SEC-01..05` 是一行 5 条、BLOCKED 一度并入 NOT_RUN、
并行会话把我 04:5x 的数写成旧快照）。复算口径固定成一条命令，谁改状态谁重跑。

口径（与 79 §14.1 那句一致）：
- 行首单元必须是 `两到四个大写字母-两位数字` 形态的用例 ID（`T-17` 这类计划行靠状态单元自然找不到而被跳过）；
- 状态 = 该行**第一个**以 PASS / FAIL / NOT_RUN / SKIP / BLOCKED 开头的单元（所以单元里别写裸竖线，AGENTS.md §4）；
- 重复 ID、找不到状态的行都要报出来；给了 `--expect-total` 就把它当断言（不等就非 0 退出）。

用法::

    python -X utf8 test/observability/jiuwen_bank_case_ledger_count.py \\
        docs/tests/observability/Jiuwen高码银行业务验收载体-测试用例-1014.md --expect-total 94

退出码：0 = 复算通过；1 = 有异常（重复 ID、无状态行、总数不等）。
"""
from __future__ import annotations

import argparse
import io
import re
import sys
from collections import Counter

STATUS = ('PASS', 'FAIL', 'NOT_RUN', 'SKIP', 'BLOCKED')
ID_RE = re.compile(r'[A-Z]{2,4}-\d{2}$')


def parse_rows(path):
    """返回 [(用例 ID, 状态)]；同时把异常清单带回去，不静默吞掉。"""
    ids, problems = [], []
    with io.open(path, encoding='utf-8') as f:
        for line in f:
            if not line.startswith('|'):
                continue
            cells = [c.strip() for c in line.strip().strip('|').split('|')]
            if len(cells) < 2 or not ID_RE.fullmatch(cells[0]):
                continue
            state = None
            for cell in cells[1:]:
                head = cell.split('（')[0].split(' ')[0].strip()
                if head in STATUS:
                    state = head
                    break
            if state is None:
                problems.append('%s 找不到状态单元' % cells[0])
                continue
            ids.append((cells[0], state))
    return ids, problems


def main(argv=None):
    ap = argparse.ArgumentParser()
    ap.add_argument('case_file')
    ap.add_argument('--expect-total', type=int, default=0, help='期望的用例条数（0 = 不断言）')
    args = ap.parse_args(argv)

    pairs, problems = parse_rows(args.case_file)
    counts = Counter(state for _, state in pairs)
    dups = sorted(cid for cid, n in Counter(cid for cid, _ in pairs).items() if n > 1)
    groups = Counter(cid.split('-')[0] for cid, _ in pairs)

    print('用例 %d 条 = ' % len(pairs) + ' / '.join('%s %d' % (s, counts[s]) for s in STATUS if counts[s]))
    print('分组：' + '、'.join('%s %d' % (g, groups[g]) for g in sorted(groups)))
    for label in ('FAIL', 'SKIP', 'BLOCKED'):
        rows = [cid for cid, state in pairs if state == label]
        if rows:
            print('%s 明细：%s' % (label, '、'.join(rows)))
    ok = True
    if dups:
        print('重复 ID：%s' % dups)
        ok = False
    if problems:
        print('异常：%s' % '；'.join(problems))
        ok = False
    if args.expect_total and len(pairs) != args.expect_total:
        print('总数不等：期望 %d 实到 %d' % (args.expect_total, len(pairs)))
        ok = False
    print('RESULT %s' % ('PASS' if ok else 'FAIL'))
    return 0 if ok else 1


if __name__ == '__main__':
    sys.exit(main())
