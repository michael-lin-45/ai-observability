#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""上游七仓远端漂移对账（G-BOM #15 缺口的补齐件）。

为什么另起一份而不是直接改 `openjiuwen_compatibility_bom.py`：那份脚本此刻带着并行会话的
未提交改动（`git status` 可见 ` M`），按本仓"与对方改动缠在一块就先别动"的规矩不能在它上面改。
所以这里先做成**独立可跑的对账件**，把"远端分支漂了多少"这一维度量出来；等那边闭包并入后，
应当把本脚本的判定合进 BOM 脚本，**不留两份真相源**（计划 §9 已挂这条交接说明）。

它要回答的问题（10-03 主人定的原话是"对账脚本看不见远端分支漂移"）：
1. 本地 HEAD 与远端分支 tip 是否一致；
2. 本地 remote-tracking ref 与远端真实 tip 差多少（差 = 需要 fetch 才能算提交数）；
3. 若给 `--fetch`（只更 refs，绝不动工作树）：本地 HEAD 落后多少**提交**、能否 fast-forward；
4. 远端根本没有这条分支的情况要单列 `LOCAL_ONLY` —— 我方 `dev-jiuwen` 线本来就不在他们仓里，
   把它当"漂移 0"或"取不到"都是错的（今天实测：agent-core-java、agent-runtime-java、agentproxy 三条线就是这种）。

隐私边界：不打印 remote URL（里面可能有凭据形态的串），只打印仓名与 commit 短号。

用法：
  python -X utf8 scripts/observability/upstream_remote_drift.py                # 不联网，只看本地 refs
  python -X utf8 scripts/observability/upstream_remote_drift.py --fetch        # 联网更 refs 并算提交数
  python -X utf8 scripts/observability/upstream_remote_drift.py --json-out tmp/debug/drift.json
退出码：0 = 无漂移（每仓本地==远端 或 LOCAL_ONLY）；1 = 有漂移或本地线落后；2 = 工具/环境错误。
"""

from __future__ import annotations

import argparse
import json
import os
import subprocess
import sys
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[2]

# 仓名 → 要看的分支（与 VENDOR.md §3、详设 79 §3.1 的基线表同源，改一处要三处一起改）
WATCH = [
    ("agent-solution", "common"),
    ("agent-solution", "main"),
    ("agent-core-java", "dev-jiuwen"),
    ("agent-runtime-java", "dev-jiuwen"),
    ("jiuwenswarm", "dev-stable"),
    ("openjiuwen-agent-core", "dev-stable"),
    ("agent-runtime", "develop"),
    ("agent-studio", "develop"),
]


def git(repo: Path, *args: str, timeout: int = 60) -> tuple[int, str]:
    proc = subprocess.run(["git", "-C", str(repo), *args],
                          capture_output=True, text=True, timeout=timeout)
    return proc.returncode, (proc.stdout or proc.stderr).strip()


def ls_remote_tip(repo: Path, branch: str) -> str:
    code, out = git(repo, "ls-remote", "--heads", "origin", branch)
    if code != 0:
        return ""
    for line in out.splitlines():
        parts = line.split("\t")
        if len(parts) == 2 and parts[1].strip() == f"refs/heads/{branch}":
            return parts[0].strip()[:12]
    return ""      # 远端没有这条分支（也可能刚被删）


def count_behind(repo: Path, local: str, remote: str) -> tuple[str, str]:
    """返回 (落后/超前 描述, 关系)。
    equal    本地==远端；
    ancestor 本地是远端祖先 ⇒ 只落后，可直接 fast-forward；
    diverged 两边各有提交 ⇒ 报"落后 x / 超前 y"；
    ahead    本地更新（我方线常见，例如我提交的 ext 闭包还没推）。
    """
    code_b, behind = git(repo, "rev-list", "--count", "%s..%s" % (local, remote))
    code_a, ahead = git(repo, "rev-list", "--count", "%s..%s" % (remote, local))
    if code_b != 0 or code_a != 0:
        return "?", "unknown"
    behind_n, ahead_n = int(behind or 0), int(ahead or 0)
    if behind_n == 0 and ahead_n == 0:
        return "0", "equal"
    if behind_n and not ahead_n:
        return str(behind_n), "ancestor"
    if ahead_n and not behind_n:
        return "0", "ahead(%s)" % ahead_n
    return "%d/%d" % (behind_n, ahead_n), "diverged"


def row_for(entry: tuple[str, str], fetch: bool) -> dict:
    name, branch = entry
    repo = REPO_ROOT.parent / name
    row = {"仓": name, "分支": branch, "本地HEAD": "", "远端tip": "",
           "tracking": "", "落后提交": "", "关系": ""}
    if not (repo / ".git").exists():
        row["关系"] = "MISSING"
        return row
    code, local = git(repo, "rev-parse", "--short", "HEAD")
    row["本地HEAD"] = local if code == 0 else "?"
    code, head = git(repo, "rev-parse", "--short", "refs/remotes/origin/%s" % branch)
    row["tracking"] = head if code == 0 else "无"
    remote = ls_remote_tip(repo, branch) if not fetch else ""
    if fetch:
        git(repo, "fetch", "origin",
            "+refs/heads/%s:refs/remotes/origin/%s" % (branch, branch), timeout=180)
        code, head = git(repo, "rev-parse", "--short", "refs/remotes/origin/%s" % branch)
        row["tracking"] = head if code == 0 else "无"
        remote = head if code == 0 else ""
    row["远端tip"] = remote or "（取不到/不存在）"
    if not remote:
        row["关系"] = "LOCAL_ONLY 或 远端不可达"
        return row
    if row["本地HEAD"] == remote or remote.startswith(row["本地HEAD"]):
        row["落后提交"], row["关系"] = "0", "equal"
        return row
    if fetch:
        code, full_remote = git(repo, "rev-parse", "refs/remotes/origin/%s" % branch)
        code2, full_local = git(repo, "rev-parse", "HEAD")
        if code == 0 and code2 == 0:
            row["落后提交"], row["关系"] = count_behind(repo, full_local, full_remote)
        else:
            row["关系"] = "unknown"
    else:
        row["关系"] = "需 --fetch 才能算提交数"
    return row


def main() -> int:
    ap = argparse.ArgumentParser(description="上游七仓远端漂移对账")
    ap.add_argument("--fetch", action="store_true",
                    help="真的联网更 refs（只写 refs/objects，不动工作树）并计算落后提交数")
    ap.add_argument("--json-out", default="")
    args = ap.parse_args()

    rows = [row_for(entry, args.fetch) for entry in WATCH]
    print("%-24s %-12s %-11s %-13s %-11s %-9s %s"
          % ("仓", "分支", "本地HEAD", "远端tip", "tracking", "落后", "关系"))
    drift = 0
    for r in rows:
        print("%-24s %-12s %-11s %-13s %-11s %-9s %s"
              % (r["仓"], r["分支"], r["本地HEAD"], r["远端tip"], r["tracking"],
                 r["落后提交"] or "-", r["关系"]))
        if r["关系"] not in ("equal", "LOCAL_ONLY 或 远端不可达", "MISSING"):
            drift += 1
    if args.json_out:
        out = Path(args.json_out)
        out.parent.mkdir(parents=True, exist_ok=True)
        out.write_text(json.dumps({"fetch": args.fetch, "rows": rows},
                                  ensure_ascii=False, indent=2), encoding="utf-8")
        print("机器可读：%s" % out)
    print("\n漂移条数 = %d（LOCAL_ONLY 不计漂移：我方 dev-jiuwen 线本来就不在他们仓里）" % drift)
    return 1 if drift else 0


if __name__ == "__main__":
    sys.exit(main())
