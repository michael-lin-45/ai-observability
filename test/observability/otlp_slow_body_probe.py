#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""半开连接慢发探针（PRO-09 的"改造前基线"，只读、不入库、不写业务数据）。

要量的两件事（详设 79 §7-3 给阶段③ 定了"连接 10s / 读 30s"，但今天这条链路上
到底有没有边界、边界在哪，此前只有定值没有实测）：

1. **服务端会不会主动断开"头已发全、body 只发一半且每分钟几个字节"的连接**？
   不会 ⇒ 攻击者/故障客户端可以用"少量慢连接"长期占用 servlet 线程与连接配额；
   会 ⇒ 把实测断开时间记下来，作为定值是否够用的依据。
2. **半发的报文会不会被部分接受**（半写是 PRO-06 明确禁止的形态）。
   探针只看客户端事实：body 没发完之前**不该收到任何响应**。落库行数增量的核对
   要登录态读路径，本探针**不做**，留给 PRO-06 实做时用 `bad-*.bin` 夹具一起断言。

安全边界（写死）：
* 并发慢发连接数 `--connections` 上限 12，本机共用栈的 servlet 池远大于此，不会打挂别人；
* 每个连接总时长上限 `--hold-sec`（默认 60），到点自己 close；
* ingest ingest_bearer 只从 gitignore 的文件按行取，**不打印、不落盘**（本探针连 ingest_bearer 值都不回显）；
* 只 POST 到 `/v1/traces`，body 是**刻意不完整**的 OTLP/JSON，永远不会成为合法报文。

用法：
  python -X utf8 test/observability/otlp_slow_body_probe.py \\
      --connections 3 --chunk-bytes 64 --chunk-interval-sec 2 --hold-sec 60 \\
      --json-out tmp/debug/slow-body.json
"""

from __future__ import annotations


import argparse
import json
import re
import socket
import ssl
import statistics
import sys
import threading
import time
from pathlib import Path
from urllib.parse import urlparse

sys.path.insert(0, str(Path(__file__).resolve().parent))
from ingest_token_support import resolve_ingest_token, IngestTokenError  # noqa: E402

MAX_CONNECTIONS = 12
# 刻意残缺的 OTLP/JSON：开头一个左花括号 + 半个字段名，永远解不出对象
PARTIAL_BODY_HEAD = '{"resourceSpans": [{"resource": {"attributes": [{"key": "service.name"'


def read_bearer(token_file: Path) -> str:
    """ingest_bearer 只取形如 64 位小写十六进制的那一行；文件里有中文注释行，别整份 strip。"""
    text = token_file.read_text(encoding="utf-8")
    for line in text.splitlines():
        if re.fullmatch(r"[0-9a-f]{64}", line.strip()):
            return line.strip()
    raise SystemExit("ERR: 没在 %s 里找到 ingest_bearer 行（按 64 位十六进制匹配），不落明文" % token_file)


def open_socket(target: str, timeout: float) -> socket.socket:
    parsed = urlparse(target)
    host, port = parsed.hostname, parsed.port or (443 if parsed.scheme == "https" else 80)
    raw = socket.create_connection((host, port), timeout=timeout)
    if parsed.scheme == "https":
        raw = ssl.create_default_context().wrap_socket(raw, server_hostname=host)
        raw.settimeout(timeout)
    return raw


def send_head(sock: socket.socket, host: str, path: str, declared_len: int,
              ingest_bearer: str) -> None:
    headers = (
        "POST %s HTTP/1.1\r\n"
        "Host: %s\r\n"
        "Content-Type: application/json\r\n"
        "Content-Length: %d\r\n"
        "Authorization: Bearer %s\r\n"
        "Connection: keep-alive\r\n"
        "\r\n" % (path, host, declared_len, ingest_bearer)
    )
    sock.sendall(headers.encode("ascii"))


def try_read(sock: socket.socket) -> tuple[str, str]:
    """非阻塞看一眼服务端有没有回话：'none' / 'bytes' / 'closed'。"""
    try:
        data = sock.recv(4096)
    except (BlockingIOError, TimeoutError, socket.timeout):
        return "none", ""
    except (ConnectionResetError, OSError) as exc:
        return "reset", type(exc).__name__
    if not data:
        return "closed", ""
    first = data.split(b"\r\n", 1)[0].decode("latin-1", "replace")
    return "bytes", first


class Dribbler(threading.Thread):
    """一条"半开慢发"连接：发完头 + 残缺 body 开头，之后每隔 interval 滴几个字节。
    `interval <= 0` 表示**完全不滴**（只把连接静默挂着）—— 用来分辨服务端的 400/断开
    到底是"到点了"（读超时）还是"收到字节才触发"（解析器驱动）。上一轮实测三条都在 6s 回 400，
    光看那组数据分不出这两件事，必须有一组静默对照。
    """

    def __init__(self, index: int, target: str, ingest_bearer: str, chunk_bytes: int,
                 interval: float, hold: float):
        super().__init__(daemon=True)
        self.index, self.target, self.ingest_bearer = index, target, ingest_bearer
        self.chunk_bytes, self.interval, self.hold = chunk_bytes, interval, hold
        self.events: list[dict] = []
        self.server_event = "none"      # 服务端有没有动过这条连接
        self.server_first_line = ""
        self.sent_body = 0
        self.stopped_reason = ""

    def run(self) -> None:
        parsed = urlparse(self.target)
        path = parsed.path or "/v1/traces"
        started = time.time()
        try:
            sock = open_socket(self.target, timeout=0.2)
        except OSError as exc:
            self.stopped_reason = "连接失败 %s" % exc
            return
        self.events.append({"t": 0.0, "what": "connected"})
        try:
            sock.setblocking(False)
            try:
                send_head(sock, parsed.hostname or "127.0.0.1", path,
                          declared_len=4_000_000, ingest_bearer=self.ingest_bearer)
                sock.sendall(PARTIAL_BODY_HEAD.encode("utf-8"))
                self.sent_body = len(PARTIAL_BODY_HEAD)
            except OSError as exc:
                self.stopped_reason = "发送失败 %s" % type(exc).__name__
                return
            next_dribble = started + self.interval if self.interval > 0 else None
            while time.time() - started < self.hold:
                time.sleep(0.25)
                if next_dribble is not None and time.time() >= next_dribble:
                    filler = b"," + b" " * (self.chunk_bytes - 1)
                    try:
                        sock.sendall(filler)
                        self.sent_body += len(filler)
                        next_dribble += self.interval
                    except OSError as exc:
                        self.server_event = "reset"
                        self.stopped_reason = "滴写被拒 %s（已发 body %d 字节）" % (
                            type(exc).__name__, self.sent_body)
                        return
                state, first = try_read(sock)
                if state in ("bytes", "closed", "reset"):
                    self.server_event = state
                    self.server_first_line = first
                    self.stopped_reason = "服务端在 %.0fs 时%s（已发 body %d 字节）" % (
                        time.time() - started,
                        {"bytes": "回了话", "closed": "关掉了连接", "reset": "重置了连接"}[state],
                        self.sent_body)
                    return
            self.stopped_reason = "静默/慢发 %.0fs 用尽：服务端始终未回话也未断开" % self.hold
        finally:
            try:
                sock.close()
            except OSError:
                pass


def control_latencies(target: str, path: str, seconds: float,
                      stop: threading.Event) -> list[float]:
    """对照组：未认证的 GET 走同一条 servlet 链，测连接与响应耗时。
    用它看"慢发连接有没有把线程池吃掉"——池很大时看不出差别也是结论，得如实写。"""
    samples: list[float] = []
    parsed = urlparse(target)
    while not stop.is_set():
        began = time.time()
        try:
            sock = open_socket(target, timeout=3.0)
            sock.sendall(("GET %s HTTP/1.1\r\nHost: %s\r\nConnection: close\r\n\r\n"
                          % (path, parsed.hostname)).encode("ascii"))
            sock.recv(2048)
            sock.close()
        except OSError:
            pass
        samples.append(round((time.time() - began) * 1000, 1))
        stop.wait(1.0)
    return samples


def main() -> int:
    ap = argparse.ArgumentParser(description="半开连接慢发基线探针（只 POST 刻意不完整的 body）")
    ap.add_argument("--url", default="http://127.0.0.1:9090/v1/traces")
    ap.add_argument("--control-path", default="/actuator/health")
    ap.add_argument("--bearer-file", default="observability/backend/data/obs-ingest-token.txt",
                    help="共享权威令牌路径；值不打印、不落盘")
    ap.add_argument("--connections", type=int, default=3)
    ap.add_argument("--chunk-bytes", type=int, default=64)
    ap.add_argument("--chunk-interval-sec", type=float, default=2.0)
    ap.add_argument("--hold-sec", type=float, default=60.0)
    ap.add_argument("--baseline-sec", type=float, default=6.0)
    ap.add_argument("--json-out", default="")
    args = ap.parse_args()

    if args.connections > MAX_CONNECTIONS:
        print("ERR: --connections 不得超过 %d（共用栈别被我打挂）" % MAX_CONNECTIONS)
        return 2
    # 10-22 token 收口：统一走公共读取；保留参数但只允许共享权威路径
    token_file = Path(args.bearer_file)
    if not token_file.is_absolute():
        token_file = Path(__file__).resolve().parents[2] / args.bearer_file
    try:
        ingest_bearer = resolve_ingest_token(Path(__file__).resolve().parents[2], token_file=token_file)
    except IngestTokenError as exc:
        print("ERR: 取不到 bearer（%s），不落明文" % exc.code)
        return 2

    box: dict = {}

    def run_control(seconds, tag):
        ev = threading.Event()
        holder: list = []

        def worker():
            holder.extend(control_latencies(args.url, args.control_path, seconds, ev))
        th = threading.Thread(target=worker, daemon=True)
        th.start()
        time.sleep(seconds)
        ev.set()
        th.join(timeout=6)
        box[tag] = holder
        return holder

    print("对照组基线（%0.fs，无慢发连接）…" % args.baseline_sec)
    base = run_control(args.baseline_sec, "baseline")

    print("起 %d 条半开连接：%s，最多挂 %.0fs…"
          % (args.connections,
             ("静默（只在 0s 发头与残缺 body 开头，之后不滴一个字）" if args.chunk_interval_sec <= 0
              else "滴 %dB / %.1fs" % (args.chunk_bytes, args.chunk_interval_sec)),
             args.hold_sec))
    workers = [Dribbler(i, args.url, ingest_bearer, args.chunk_bytes, args.chunk_interval_sec,
                        args.hold_sec) for i in range(args.connections)]
    ctl_stop = threading.Event()

    def during():
        box["during"] = control_latencies(args.url, args.control_path,
                                          args.hold_sec, ctl_stop)
    ctl_thread = threading.Thread(target=during, daemon=True)
    ctl_thread.start()
    for w in workers:
        w.start()
    for w in workers:
        w.join(timeout=args.hold_sec + 20)
    ctl_stop.set()
    ctl_thread.join(timeout=8)

    print("\n== 每条慢发连接的下场 ==")
    server_touched = 0
    for w in workers:
        print("  连接 %d：已滴 body %d 字节｜服务端动作 %s｜%s"
              % (w.index, w.sent_body, w.server_event, w.stopped_reason or "全程未响应也未断开"))
        if w.server_event != "none":
            server_touched += 1

    def stats(samples):
        if not samples:
            return "无样本"
        return ("n=%d 中位 %.1fms p95 %.1fms 最大 %.1fms"
                % (len(samples), statistics.median(samples),
                   sorted(samples)[max(0, int(len(samples) * 0.95) - 1)], max(samples)))

    print("\n== 对照组（同一条 servlet 链的耗时） ==")
    print("  无慢发时：%s" % stats(box.get("baseline", [])))
    print("  有 %d 条慢发时：%s" % (args.connections, stats(box.get("during", []))))

    verdict = {
        "mode": ("silent-hold" if args.chunk_interval_sec <= 0 else "slow-dribble"),
        "connections": args.connections,
        "chunk_bytes": args.chunk_bytes,
        "chunk_interval_sec": args.chunk_interval_sec,
        "hold_sec": args.hold_sec,
        "server_closed_or_responded": server_touched,
        "all_held_open_to_timeout": server_touched == 0,
        "control_baseline": stats(box.get("baseline", [])),
        "control_during": stats(box.get("during", [])),
        "per_connection": [{"index": w.index, "body_sent": w.sent_body,
                            "server_event": w.server_event, "note": w.stopped_reason,
                            "first_line": w.server_first_line} for w in workers],
        "note": "探针只看客户端事实；未做落库行数增量核对（需登录态读路径，留给 PRO-06 夹具）",
    }
    print("\n判定：%s" % ("**%.0fs 内服务端对半开慢发连接既不回话也不断开** ⇒ 入站没有读超时在守"
                          % args.hold_sec if server_touched == 0
                          else "服务端在观察窗内动过 %d 条连接，见上表" % server_touched))
    if args.json_out:
        out = Path(args.json_out)
        out.parent.mkdir(parents=True, exist_ok=True)
        out.write_text(json.dumps(verdict, ensure_ascii=False, indent=2), encoding="utf-8")
        print("报告：%s" % out)
    return 0


if __name__ == "__main__":
    sys.exit(main())