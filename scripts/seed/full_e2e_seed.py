#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""新版全量 E2E 数据播种总入口。

阶段 1 调用真实 Agent 业务用例，阶段 2 补齐新版手机端 UI 事件旅程。
任一阶段失败时立即停止并透传退出码，避免用不完整数据继续验收。
"""

import argparse
import subprocess
import sys
from pathlib import Path


ROOT = Path(__file__).resolve().parents[2]
SEED_DIR = Path(__file__).resolve().parent
DEFAULT_EVENTS = "http://127.0.0.1:9090/api/v1/public/business-events"


def parse_args():
    parser = argparse.ArgumentParser(description="新版手机银行全量 E2E 数据播种")
    parser.add_argument("--business-count", type=int, default=35,
                        help="真实 Agent 业务用例数（默认 35）")
    parser.add_argument("--base-url", default="http://127.0.0.1:8080/api/bank/chat",
                        help="Agent 对话接口")
    parser.add_argument("--events-url", default=DEFAULT_EVENTS,
                        help="观测业务事件接口")
    parser.add_argument("--users", type=int, default=3, help="轮换用户数")
    parser.add_argument("--user-id", default=None, help="固定 userId")
    parser.add_argument("--channel", default="app", help="UI 事件 channel")
    parser.add_argument("--delay", type=float, default=1.0,
                        help="真实 Agent 对话轮次间隔秒数")
    parser.add_argument("--event-delay", type=float, default=0.02,
                        help="UI 事件间隔秒数")
    parser.add_argument("--timeout", type=float, default=180,
                        help="真实 Agent 单次请求超时秒数")
    parser.add_argument("--event-timeout", type=float, default=15,
                        help="UI 事件单次请求超时秒数")
    parser.add_argument("--prefix", default=None, help="本次播种 sessionId 前缀")
    parser.add_argument("--dry-run", action="store_true", help="仅打印两个阶段的用例清单")
    parser.add_argument("--skip-health", action="store_true", help="跳过两个后端健康检查")
    parser.add_argument("--sse", action="store_true", help="真实 Agent 阶段使用 SSE")
    parser.add_argument("--no-feedback", action="store_true", help="真实 Agent 阶段不提交评价")
    parser.add_argument("--no-handoff", action="store_true",
                        help="真实 Agent 阶段不补旧版 mbank_human_click")
    return parser.parse_args()


def build_commands(args):
    business = [
        sys.executable,
        str(SEED_DIR / "business_seed.py"),
        "--count", str(args.business_count),
        "--base-url", args.base_url,
        "--events-url", args.events_url,
        "--users", str(args.users),
        "--delay", str(args.delay),
        "--timeout", str(args.timeout),
    ]
    ui_events = [
        sys.executable,
        str(SEED_DIR / "client_event_seed.py"),
        "--orphan",
        "--events-url", args.events_url,
        "--users", str(args.users),
        "--channel", args.channel,
        "--delay", str(args.event_delay),
        "--timeout", str(args.event_timeout),
    ]

    if args.prefix:
        business.extend(["--prefix", "%s-biz" % args.prefix])
        ui_events.extend(["--prefix", "%s-ui" % args.prefix])
    if args.user_id:
        business.extend(["--user-id", args.user_id])
        ui_events.extend(["--user-id", args.user_id])
    if args.dry_run:
        business.append("--dry-run")
        ui_events.append("--dry-run")
    if args.skip_health:
        business.append("--skip-health")
        ui_events.append("--skip-health")
    if args.sse:
        business.append("--sse")
    if args.no_feedback:
        business.append("--no-feedback")
    if args.no_handoff:
        business.append("--no-handoff")
    return [business, ui_events]


def run_commands(commands, cwd=ROOT):
    labels = ("business seed", "ui event seed")
    for index, command in enumerate(commands, 1):
        label = labels[index - 1] if index <= len(labels) else "seed phase %d" % index
        print("[%d/%d] %s" % (index, len(commands), label), flush=True)
        result = subprocess.run(command, cwd=cwd)
        if result.returncode:
            print("[FAILED] %s exited with code %d" % (label, result.returncode),
                  file=sys.stderr, flush=True)
            return result.returncode
    print("[DONE] full E2E seed completed", flush=True)
    return 0


def main():
    args = parse_args()
    return run_commands(build_commands(args), ROOT)


if __name__ == "__main__":
    sys.exit(main())
