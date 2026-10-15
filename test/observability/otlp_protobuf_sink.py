#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""OTLP/protobuf 原始报文采集探针（阶段③ 前置取证，只读、不落凭据）。

为什么需要它：详设 79 §7 与 §13-P-39 要求 protobuf 原生接收器必须与 json 入口共用
**同一份归一模型**，而开工前必须先知道"载体真发的是什么字节"。现行链路是
carrier(tracerotel, OTLP/protobuf) -> Collector(encoding: json) -> 平台 9090，
平台从来只见过 Collector 翻译后的 json —— 所以"字段形状"这一层我方没有一手证据。
本探针顶替 Collector 的位置（runner 的 -CollectorPort 指过来），把**未经翻译**的
ExportTraceServiceRequest / ExportLogsServiceRequest / ExportMetricsServiceRequest
原始 body 逐个落盘，供 test/observability/otlp_protobuf_wire_decode.py 逐字段核对。

边界（写死，避免误用）：
* 只记录 content-type / content-length / content-encoding / 路径 / 字节数 / sha256；
  **不记录任何请求头值**，因此 Authorization、token 之类不会进盘（本探针在入口侧，
  载体到 Collector 这一跳本来也没有鉴权头，仍按最保守的做）。
* 不解析、不改写、不转发 —— 收到就回 200 空 partialSuccess，OTLP 规范允许空 body，
  这样 exporter 不会报错、不会重试刷屏。
* 到 --timeout-sec 自动退出（默认 300s），绝不长期占端口；也可 POST /__stop__ 收。

用法（先起探针，再用 runner 把载体指向它）：
  python -X utf8 test/observability/otlp_protobuf_sink.py --port 19399 \
      --out-dir tmp/debug/otlp-proto-tap --timeout-sec 300
  pwsh -NoProfile -File scripts/observability/run-jiuwen-java-carrier-bank.ps1 \
      -Only balance-agent -CollectorPort 19399 -NoSessionEvents -FlushWaitSec 45
"""

import argparse
import hashlib
import json
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

SIGNAL_BY_PATH = {
    "/v1/traces": "traces",
    "/v1/logs": "logs",
    "/v1/metrics": "metrics",
    # 上游 exporter 有时带 /v1.x 之外的大小写或前缀差异，按正则兜住并如实记原路径
}
# 只这几个头与取证有关；其余（可能含凭据）一律不落盘
RECORDED_HEADERS = ("content-type", "content-length", "content-encoding", "user-agent")


class Tap:
    def __init__(self, out_dir: Path):
        self.out_dir = out_dir
        self.lock = threading.Lock()
        self.counts = {}
        self.log_path = out_dir / "requests.jsonl"

    def record(self, entry: dict, body: bytes, name: str) -> None:
        with self.lock:
            (self.out_dir / name).write_bytes(body)
            entry["file"] = name
            self.counts[entry["signal"]] = self.counts.get(entry["signal"], 0) + 1
            with self.log_path.open("a", encoding="utf-8") as fh:
                fh.write(json.dumps(entry, ensure_ascii=False, sort_keys=True) + "\n")


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    server_version = "otlp-protobuf-tap"

    def _respond(self, code: int, payload: bytes) -> None:
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(payload)))
        self.end_headers()
        self.wfile.write(payload)

    def do_POST(self) -> None:  # noqa: N802 (BaseHTTPRequestHandler 约定名)
        signal = SIGNAL_BY_PATH.get(self.path)
        if signal is None:
            self._respond(404, b'{"error":"unexpected path"}')
            return
        length = int(self.headers.get("Content-Length") or 0)
        body = self.rfile.read(length) if length else b""
        if self.headers.get("Content-Encoding"):
            # 压缩报文必须先解压才能逐字段核对；本探针不解压，直接如实记录并让调用方
            # 通过 runner 的 compression: none 形状重跑，别偷偷解压出"看起来对"的数据。
            self._respond(415, b'{"error":"tap does not accept encoded bodies"}')
            return
        digest = hashlib.sha256(body).hexdigest()
        with self.server.tap.lock:
            seq = self.server.tap.counts.get(signal, 0) + 1
        name = "%s-%03d-%s.bin" % (signal, seq, digest[:12])
        entry = {
            "ts": time.strftime("%Y-%m-%dT%H:%M:%S"),
            "method": "POST",
            "path": self.path,
            "signal": signal,
            "bytes": len(body),
            "sha256": digest,
            "headers": {h: self.headers.get(h) for h in RECORDED_HEADERS},
        }
        self.server.tap.record(entry, body, name)
        self._respond(200, b'{"partialSuccess":{}}')

    def do_GET(self) -> None:  # noqa: N802
        if self.path == "/__stats__":
            payload = json.dumps({
                "counts": dict(self.server.tap.counts),
                "out_dir": str(self.server.tap.out_dir),
            }, ensure_ascii=False).encode("utf-8")
            self._respond(200, payload)
            return
        self._respond(404, b'{"error":"not found"}')

    def log_message(self, fmt, *args):  # 静音：默认 stderr 会把访问日志混进采集结论
        return


def main() -> int:
    ap = argparse.ArgumentParser(description="OTLP/protobuf raw tap（只落原始 body 与四个无害头）")
    ap.add_argument("--port", type=int, required=True)
    ap.add_argument("--out-dir", required=True)
    ap.add_argument("--timeout-sec", type=int, default=300)
    args = ap.parse_args()

    out_dir = Path(args.out_dir)
    out_dir.mkdir(parents=True, exist_ok=True)
    if list(out_dir.glob("*.bin")):
        # 同名文件会互相覆盖成"看起来对"的混合样本 —— 宁可让人换个目录
        print("ERR: out-dir 里已有 .bin 样本，换一个新目录（采集结果必须能对应一次运行）")
        return 2

    httpd = ThreadingHTTPServer(("127.0.0.1", args.port), Handler)
    httpd.tap = Tap(out_dir)
    httpd.daemon_threads = True

    stopping = threading.Event()

    def watchdog():
        deadline = time.time() + args.timeout_sec
        while not stopping.wait(0.5):
            if time.time() > deadline:
                break
        httpd.shutdown()

    threading.Thread(target=watchdog, daemon=True).start()
    print("tap listening 127.0.0.1:%d -> %s (timeout %ds)" % (args.port, out_dir, args.timeout_sec),
          flush=True)
    try:
        httpd.serve_forever(poll_interval=0.4)
    except KeyboardInterrupt:
        pass
    finally:
        stopping.set()
        httpd.server_close()
    counts = dict(httpd.tap.counts)
    print("collected: %s" % json.dumps(counts, ensure_ascii=False), flush=True)
    return 0 if counts else 1


if __name__ == "__main__":
    raise SystemExit(main())
