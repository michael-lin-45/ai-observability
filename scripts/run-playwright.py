#!/usr/bin/env python
"""run-playwright.py — 在本机（Git Bash 缺 tail/head/dirname）跑 Playwright E2E。

为什么需要它：
  ① `node .../cli.js test ... 2>&1 | tail -n 40` 在本机必然 127（无 tail），输出全丢；
  ② Playwright 默认输出目录是仓库根 `test-results/`，累计超 50 项后清理会被
     `SAFE_DELETE_BULK_CONFIRM_REQUIRED` 拦下，导致**整个 run 全败**（看起来像产品坏了）。
     ⇒ 每次运行必须显式 `--output=tmp/test/pw-<tag>`。

用法：
    python scripts/run-playwright.py --tag p0-token --file test/observability/e2e-ai-insights-p0.spec.mjs
    python scripts/run-playwright.py --tag full --all          # 全量（自动 --workers=1）
    python scripts/run-playwright.py --tag x --file a.spec.mjs --workers 1 --tail 0
"""
import argparse
import os
import shutil
import subprocess
import sys
import time

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
CLI = os.path.join('node_modules', '@playwright', 'test', 'cli.js')


def main():
    ap = argparse.ArgumentParser(add_help=True)
    ap.add_argument('--tag', required=True, help='本次运行的标签，用于隔离输出目录')
    ap.add_argument('--file', action='append', default=[], help='spec 路径（相对仓库根，可多次）')
    ap.add_argument('--all', action='store_true', help='跑全量（等价于不传 --file）')
    ap.add_argument('--grep', default=None, help='按标题过滤')
    ap.add_argument('--workers', type=int, default=None, help='默认不传（由 config 决定）；改全局状态的 spec 必传 1')
    ap.add_argument('--tail', type=int, default=6000, help='回显末尾字符数；0 = 全量')
    ap.add_argument('--timeout', type=int, default=3600, help='秒；默认 3600')
    ap.add_argument('--keep-output', action='store_true', help='保留上一次同 tag 的输出目录')
    ns = ap.parse_args()

    out_rel = os.path.join('tmp', 'test', 'pw-%s' % ns.tag)
    out_abs = os.path.join(ROOT, out_rel)
    if os.path.isdir(out_abs) and not ns.keep_output:
        # 只删本次专用目录；绝不触碰 test-results / 其它 tag
        shutil.rmtree(out_abs, ignore_errors=True)
    os.makedirs(out_abs, exist_ok=True)

    args = ['node', CLI, 'test']
    if ns.file:
        args += list(ns.file)
    if ns.grep:
        args += ['--grep', ns.grep]
    args += ['--output=%s' % out_rel]
    if ns.workers is not None:
        args += ['--workers=%d' % ns.workers]

    print('[run-playwright] cwd  = %s' % ROOT)
    print('[run-playwright] args = %s' % ' '.join(args))
    print('[run-playwright] output -> %s' % out_rel)
    sys.stdout.flush()

    started = time.time()
    try:
        proc = subprocess.run(
            args, cwd=ROOT, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
            timeout=ns.timeout, env={**os.environ, 'CI': '1'},
        )
        text = proc.stdout.decode('utf-8', errors='replace')
        code = proc.returncode
    except subprocess.TimeoutExpired as exc:
        text = (exc.output or b'').decode('utf-8', errors='replace')
        text += '\n[run-playwright] TIMEOUT after %ss\n' % ns.timeout
        code = 124

    text = text.replace('\x1b[', '\n\x1b[')  # 保留原文，只做可读性换行
    import re
    text = re.sub(r'\x1b\[[0-9;]*[A-Za-z]', '', text)

    log_path = os.path.join(out_abs, 'stdout.log')
    with open(log_path, 'w', encoding='utf-8') as fh:
        fh.write(text)
    print('[run-playwright] log -> %s' % os.path.relpath(log_path, ROOT))
    print('=' * 100)
    print(text if ns.tail <= 0 else text[-ns.tail:])
    print('=' * 100)
    print('[run-playwright] 用时 %.1fs | EXIT=%d' % (time.time() - started, code))
    return code


if __name__ == '__main__':
    sys.exit(main())
