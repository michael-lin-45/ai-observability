#!/usr/bin/env python
"""run-vitest.py — 在「Git Bash 缺 tail/cat/head/dirname」的 Windows 环境下跑前端单测。

背景：本机 PortableGit 未提供 `tail`/`dirname`，因此
`node node_modules/vitest/vitest.mjs run <file> 2>&1 | tail -n 40` 会以 127 退出
（管道拿不到 tail），输出全丢。改为 Python 直接 subprocess 捕获 stdout，
落盘后再回显尾部。

用法：
    python scripts/run-vitest.py --file src/pages/__tests__/TokenCostTab.p2.test.jsx
    python scripts/run-vitest.py --run                 # 全量
    python scripts/run-vitest.py --file a.test.jsx --file b.test.jsx --tail 0
"""
import argparse
import os
import subprocess
import sys

FRONTEND = os.path.join('observability', 'frontend')


def main():
    ap = argparse.ArgumentParser(add_help=True)
    ap.add_argument('--file', action='append', default=[], help='单个 spec 相对 src 的路径或关键字（可多次）')
    ap.add_argument('--run', action='store_true', help='跑全量（不传 --file 时等价）')
    ap.add_argument('--root', default=None, help='前端工程目录，默认 observability/frontend')
    ap.add_argument('--log', default=None, help='日志落盘路径（可选）')
    ap.add_argument('--tail', type=int, default=4000, help='回显末尾字符数；0 = 全量')
    ap.add_argument('--timeout', type=int, default=1800, help='秒；默认 1800')
    ns = ap.parse_args()

    root = os.path.abspath(ns.root or FRONTEND)
    if not os.path.isdir(root):
        raise SystemExit('未找到前端目录：%s' % root)

    args = ['node', os.path.join('node_modules', 'vitest', 'vitest.mjs'), 'run'] + list(ns.file)
    if not ns.file and not ns.run:
        print('[run-vitest] 未指定 --file，按全量执行')

    print('[run-vitest] cwd  = %s' % root)
    print('[run-vitest] args = %s' % ' '.join(args))
    sys.stdout.flush()

    try:
        proc = subprocess.run(
            args,
            cwd=root,
            stdout=subprocess.PIPE,
            stderr=subprocess.STDOUT,
            timeout=ns.timeout,
            env={**os.environ, 'CI': '1'},
        )
        text = proc.stdout.decode('utf-8', errors='replace')
        code = proc.returncode
    except subprocess.TimeoutExpired as exc:
        text = (exc.output or b'').decode('utf-8', errors='replace')
        text += '\n[run-vitest] TIMEOUT after %ss\n' % ns.timeout
        code = 124

    if ns.log:
        out_path = os.path.abspath(ns.log)
        parent = os.path.dirname(out_path)
        if parent:
            os.makedirs(parent, exist_ok=True)
        with open(out_path, 'w', encoding='utf-8') as fh:
            fh.write(text)
        print('[run-vitest] log -> %s' % out_path)

    print(text if ns.tail <= 0 else text[-ns.tail:])
    print('[run-vitest] EXIT=%d' % code)
    return code


if __name__ == '__main__':
    sys.exit(main())
