#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""按四个批次循环下发业务/UI Seed，供长期指标曲线观测使用。

每次调用只执行业务用例池和客户端事件用例池各自的一个四分之一批次。
两个阶段都成功后才推进 ``tmp/test/periodic-seed-state.json``；因此调度
任务中断时不会悄悄跳过未完成批次。每次成功下发都会生成新的 userId 和
sessionId 前缀，避免长期曲线只有固定用户/会话。

推荐由外部定时器每 30 分钟调用一次：

    python scripts/seed/periodic_quarter_seed.py

用 ``--dry-run`` 可查看当前批次而不发送请求或改变进度状态。
"""

import argparse
import importlib.util
import json
import os
import subprocess
import sys
import time
from dataclasses import dataclass
from pathlib import Path


ROOT = Path(__file__).resolve().parents[2]
SEED_DIR = Path(__file__).resolve().parent
BUSINESS_SCRIPT = SEED_DIR / "business_seed.py"
CLIENT_EVENT_SCRIPT = SEED_DIR / "client_event_seed.py"
DEFAULT_STATE = ROOT / "tmp" / "test" / "periodic-seed-state.json"
DEFAULT_LOCK = ROOT / "tmp" / "test" / "periodic-seed.lock"
DEFAULT_EVENTS = "http://127.0.0.1:9090/api/v1/public/business-events"
BATCH_COUNT = 4


def _load_module(name, path):
    spec = importlib.util.spec_from_file_location(name, path)
    if spec is None or spec.loader is None:
        raise RuntimeError("cannot load seed module: %s" % path)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


_BUSINESS = _load_module("periodic_business_seed", BUSINESS_SCRIPT)
_CLIENT_EVENTS = _load_module("periodic_client_event_seed", CLIENT_EVENT_SCRIPT)


@dataclass(frozen=True)
class PeriodicArgs:
    base_url: str
    events_url: str
    users: int
    channel: str
    delay: float
    event_delay: float
    timeout: float
    event_timeout: float
    prefix: str | None
    skip_health: bool
    sse: bool
    no_feedback: bool
    no_handoff: bool
    user_prefix: str = "periodic-seed-user"


def ordered_ids(module):
    """Return the seed's deterministic balanced order, preserving all IDs."""
    cases = list(module.CASES)
    orderer = getattr(module, "balanced_order", None)
    ordered = orderer(cases) if orderer else cases
    return [case[0] for case in ordered]


def split_batches(items, batch_count=BATCH_COUNT):
    """Split items into contiguous, balanced batches without dropping IDs."""
    if batch_count < 1:
        raise ValueError("batch_count must be positive")
    items = list(items)
    quotient, remainder = divmod(len(items), batch_count)
    batches = []
    cursor = 0
    for index in range(batch_count):
        size = quotient + (1 if index < remainder else 0)
        batches.append(items[cursor:cursor + size])
        cursor += size
    return batches


def default_state():
    return {"next_batch": 0, "cycle": 0, "run_number": 0}


def load_state(path, batch_count=BATCH_COUNT):
    path = Path(path)
    if not path.exists():
        return default_state()
    try:
        raw = json.loads(path.read_text(encoding="utf-8"))
    except (OSError, ValueError) as error:
        raise RuntimeError("cannot read periodic seed state %s: %s" % (path, error))
    if not isinstance(raw, dict):
        raise RuntimeError("periodic seed state must be a JSON object: %s" % path)
    state = default_state()
    for key in state:
        value = raw.get(key, state[key])
        if not isinstance(value, int) or value < 0:
            raise RuntimeError("invalid periodic seed state %s=%r" % (key, value))
        state[key] = value
    state["next_batch"] %= batch_count
    return state


def save_state(path, state):
    path = Path(path)
    path.parent.mkdir(parents=True, exist_ok=True)
    temporary = path.with_name("%s.tmp-%s" % (path.name, os.getpid()))
    payload = json.dumps(state, ensure_ascii=False, indent=2) + "\n"
    try:
        temporary.write_text(payload, encoding="utf-8")
        os.replace(str(temporary), str(path))
    finally:
        if temporary.exists():
            temporary.unlink()


def advance_state(state, batch_count=BATCH_COUNT):
    next_batch = (state["next_batch"] + 1) % batch_count
    return {
        "next_batch": next_batch,
        "cycle": state["cycle"] + (1 if next_batch == 0 else 0),
        "run_number": state["run_number"] + 1,
    }


def _now_token():
    return int(time.time() * 1000)


def build_batch(args, state, batch_count=BATCH_COUNT):
    business_batches = split_batches(ordered_ids(_BUSINESS), batch_count)
    ui_batches = split_batches(ordered_ids(_CLIENT_EVENTS), batch_count)
    index = state["next_batch"] % batch_count
    business_ids = business_batches[index]
    ui_ids = ui_batches[index]
    invocation = state["run_number"] + 1
    token = _now_token()
    user_id = "%s-%04d-%d" % (args.user_prefix, invocation, token)
    prefix_base = args.prefix or "periodic-seed"
    prefix = "%s-c%04d-b%d-r%06d-%d" % (
        prefix_base,
        state["cycle"] + 1,
        index + 1,
        invocation,
        token,
    )
    return {
        "index": index,
        "business_ids": business_ids,
        "ui_ids": ui_ids,
        "user_id": user_id,
        "prefix": prefix,
    }


def _append_common(command, args):
    if args.skip_health:
        command.append("--skip-health")
    return command


def build_commands(args, batch, batch_count=BATCH_COUNT):
    if not batch["business_ids"] or not batch["ui_ids"]:
        raise RuntimeError(
            "batch %d/%d is empty (business=%d, ui=%d)" % (
                batch["index"] + 1,
                batch_count,
                len(batch["business_ids"]),
                len(batch["ui_ids"]),
            )
        )
    business = [
        sys.executable,
        str(BUSINESS_SCRIPT),
        "--ids", ",".join(batch["business_ids"]),
        "--base-url", args.base_url,
        "--events-url", args.events_url,
        "--user-id", batch["user_id"],
        "--prefix", batch["prefix"] + "-biz",
        "--delay", str(args.delay),
        "--timeout", str(args.timeout),
    ]
    if args.sse:
        business.append("--sse")
    if args.no_feedback:
        business.append("--no-feedback")
    if args.no_handoff:
        business.append("--no-handoff")
    _append_common(business, args)

    ui_events = [
        sys.executable,
        str(CLIENT_EVENT_SCRIPT),
        "--ids", ",".join(batch["ui_ids"]),
        "--events-url", args.events_url,
        "--user-id", batch["user_id"],
        "--prefix", batch["prefix"] + "-ui",
        "--channel", args.channel,
        "--delay", str(args.event_delay),
        "--timeout", str(args.event_timeout),
    ]
    _append_common(ui_events, args)
    return [business, ui_events]


def print_plan(batch, state, batch_count=BATCH_COUNT):
    print("[PERIODIC] cycle=%d batch=%d/%d run=%d" % (
        state["cycle"] + 1,
        batch["index"] + 1,
        batch_count,
        state["run_number"] + 1,
    ))
    print("[PERIODIC] userId=%s" % batch["user_id"])
    print("[PERIODIC] sessionPrefix=%s" % batch["prefix"])
    print("[PERIODIC] business(%d): %s" % (
        len(batch["business_ids"]), ",".join(batch["business_ids"])))
    print("[PERIODIC] ui-events(%d): %s" % (
        len(batch["ui_ids"]), ",".join(batch["ui_ids"])))


def run_phase(command):
    print("[PERIODIC] run: %s" % subprocess.list2cmdline(command), flush=True)
    result = subprocess.run(command, cwd=ROOT)
    return result.returncode


def execute_batch(args, state_path, batch_count=BATCH_COUNT):
    state = load_state(state_path, batch_count)
    batch = build_batch(args, state, batch_count)
    print_plan(batch, state, batch_count)
    commands = build_commands(args, batch, batch_count)
    labels = ("business", "ui-events")
    for index, command in enumerate(commands):
        code = run_phase(command)
        if code:
            print("[PERIODIC] %s phase failed with exit code %d; state unchanged" % (
                labels[index], code), file=sys.stderr, flush=True)
            return code
    next_state = advance_state(state, batch_count)
    save_state(state_path, next_state)
    print("[PERIODIC] completed; next batch=%d/%d cycle=%d" % (
        next_state["next_batch"] + 1,
        batch_count,
        next_state["cycle"] + 1,
    ), flush=True)
    return 0


class SeedLock:
    def __init__(self, path):
        self.path = Path(path)
        self.owned = False

    def acquire(self):
        self.path.parent.mkdir(parents=True, exist_ok=True)
        try:
            descriptor = os.open(
                str(self.path),
                os.O_CREAT | os.O_EXCL | os.O_WRONLY,
            )
        except FileExistsError:
            raise RuntimeError("periodic seed is already running: %s" % self.path)
        with os.fdopen(descriptor, "w", encoding="utf-8") as handle:
            handle.write("pid=%d\nstartedAt=%s\n" % (os.getpid(), time.strftime("%Y-%m-%dT%H:%M:%S%z")))
        self.owned = True

    def release(self):
        if self.owned:
            try:
                self.path.unlink()
            except FileNotFoundError:
                pass
            self.owned = False

    def __enter__(self):
        self.acquire()
        return self

    def __exit__(self, _exc_type, _exc_value, _traceback):
        self.release()


def _resolved_path(value, default):
    if value is None:
        return default
    path = Path(value)
    return path if path.is_absolute() else ROOT / path


def parse_args():
    parser = argparse.ArgumentParser(description="每30分钟循环下发四分之一 Seed 批次")
    parser.add_argument("--state-file", default=None,
                        help="进度 JSON（默认 tmp/test/periodic-seed-state.json）")
    parser.add_argument("--lock-file", default=None,
                        help="互斥锁文件（默认 tmp/test/periodic-seed.lock）")
    parser.add_argument("--base-url", default="http://127.0.0.1:8080/api/bank/chat",
                        help="Agent 对话接口")
    parser.add_argument("--events-url", default=DEFAULT_EVENTS,
                        help="观测业务事件接口")
    parser.add_argument("--channel", default="app", help="客户端事件 channel")
    parser.add_argument("--delay", type=float, default=1.0,
                        help="业务对话轮次间隔秒数")
    parser.add_argument("--event-delay", type=float, default=0.02,
                        help="客户端事件间隔秒数")
    parser.add_argument("--timeout", type=float, default=180,
                        help="业务请求超时秒数")
    parser.add_argument("--event-timeout", type=float, default=15,
                        help="事件请求超时秒数")
    parser.add_argument("--prefix", default=None, help="sessionId 前缀基名")
    parser.add_argument("--user-prefix", default="periodic-seed-user",
                        help="每次调度生成的 userId 前缀")
    parser.add_argument("--skip-health", action="store_true", help="跳过健康检查")
    parser.add_argument("--sse", action="store_true", help="业务阶段使用 SSE")
    parser.add_argument("--no-feedback", action="store_true", help="不提交回答评价")
    parser.add_argument("--no-handoff", action="store_true", help="不补旧版转人工事件")
    parser.add_argument("--dry-run", action="store_true", help="只打印当前批次，不发送或推进状态")
    return parser.parse_args()


def main():
    raw = parse_args()
    state_path = _resolved_path(raw.state_file, DEFAULT_STATE)
    lock_path = _resolved_path(raw.lock_file, DEFAULT_LOCK)
    args = PeriodicArgs(
        base_url=raw.base_url,
        events_url=raw.events_url,
        users=1,
        channel=raw.channel,
        delay=raw.delay,
        event_delay=raw.event_delay,
        timeout=raw.timeout,
        event_timeout=raw.event_timeout,
        prefix=raw.prefix,
        skip_health=raw.skip_health,
        sse=raw.sse,
        no_feedback=raw.no_feedback,
        no_handoff=raw.no_handoff,
        user_prefix=raw.user_prefix,
    )
    try:
        if raw.dry_run:
            state = load_state(state_path)
            batch = build_batch(args, state)
            print_plan(batch, state)
            for command in build_commands(args, batch):
                print("[DRY-RUN] %s" % subprocess.list2cmdline(command))
            return 0
        with SeedLock(lock_path):
            return execute_batch(args, state_path)
    except (RuntimeError, OSError) as error:
        print("[PERIODIC] ERROR: %s" % error, file=sys.stderr, flush=True)
        return 2


if __name__ == "__main__":
    sys.exit(main())
