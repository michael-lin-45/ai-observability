#!/usr/bin/env python
"""run-mvn.py — 在「Git Bash 缺 uname/dirname」的 Windows 环境下执行 Maven。

背景：仓库自带 `mvnw` / `mvnw.cmd`，但本机 PortableGit 未提供 `uname` / `dirname`，
直接 `./mvnw` 会报：
    ./mvnw: line 37: uname: command not found
    ./mvnw: line 108: dirname: command not found
因此改为直接调用 Maven Wrapper **已缓存的发行版** `~/.m2/wrapper/dists/**/bin/mvn.cmd`，
经 cmd.exe 执行，并把 stdout/stderr 全量落盘后再回显尾部，避免管道丢输出。

参数约定（★ 刻意不用短参数，避免与 maven 自身的 `-o` / `-q` 等冲突）：
    --module  模块目录（含 pom.xml），必填
    --log     日志落盘路径，可选
    --tail    回显末尾字符数，默认 6000，0 = 全量
    其余参数**原样透传**给 mvn

用法：
    python scripts/run-mvn.py --module observability/backend -- -o -Dtest=FooTest test
    python scripts/run-mvn.py --module observability/backend --log tmp/x.log -- \\
        -o -DskipTests compile
"""
import argparse
import glob
import os
import subprocess
import sys


def find_mvn_cmd():
    """定位 Maven Wrapper 已缓存的 mvn.cmd（取最新一个）。"""
    root = os.path.join(os.path.expanduser('~'), '.m2', 'wrapper', 'dists')
    hits = glob.glob(os.path.join(root, '**', 'bin', 'mvn.cmd'), recursive=True)
    if not hits:
        raise SystemExit(
            '未找到缓存的 mvn.cmd（%s）。请先在本机成功执行过一次 mvnw 生成缓存。' % root
        )
    hits.sort(key=os.path.getmtime, reverse=True)
    return hits[0]


def main():
    ap = argparse.ArgumentParser(add_help=True)
    ap.add_argument('--module', required=True, help='模块目录（含 pom.xml）')
    ap.add_argument('--log', default=None, help='日志落盘路径（可选）')
    ap.add_argument('--tail', type=int, default=6000, help='回显末尾字符数；0 = 全量')
    ns, mvn_args = ap.parse_known_args()

    if mvn_args and mvn_args[0] == '--':
        mvn_args = mvn_args[1:]
    if not mvn_args:
        raise SystemExit('缺少要透传给 mvn 的参数，例如：-- -o -Dtest=FooTest test')

    mvn = find_mvn_cmd()
    cmd = ['cmd', '/c', mvn] + mvn_args
    workdir = os.path.abspath(ns.module)
    if os.path.samefile(workdir, os.path.dirname(os.path.dirname(os.path.abspath(__file__)))):
        workdir = os.path.join(workdir, "demo", "mobile-bank-spring-ai")
    print('[run-mvn] cwd  = %s' % workdir)
    print('[run-mvn] mvn  = %s' % mvn)
    print('[run-mvn] args = %s' % ' '.join(mvn_args))
    sys.stdout.flush()

    proc = subprocess.run(cmd, cwd=workdir, stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
    text = proc.stdout.decode('utf-8', errors='replace')

    if ns.log:
        out_path = os.path.abspath(ns.log)
        parent = os.path.dirname(out_path)
        if parent:
            os.makedirs(parent, exist_ok=True)
        with open(out_path, 'w', encoding='utf-8') as fh:
            fh.write(text)
        print('[run-mvn] log  -> %s' % out_path)

    print(text if ns.tail <= 0 else text[-ns.tail:])
    print('[run-mvn] EXIT=%d' % proc.returncode)
    return proc.returncode


if __name__ == '__main__':
    sys.exit(main())
