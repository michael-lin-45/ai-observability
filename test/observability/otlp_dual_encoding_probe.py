#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""OTLP 双编码等价探针（阶段③ 开工前置取证，PRO-02 / PRO-03 / PRO-04 的判据来源）。

要回答的问题（详设 79 §13-P-39 事先只做了推断，没有一手数据）：
同一份逻辑数据，以 OTLP/json 进、分别以 **protobuf** 与 **json** 出，两种编码在
"字段是否存在、值是什么形状"上有什么**必须显式映射**的差异。平台若直接套
`JsonFormat`，会得到能解析但归属全错的数据 —— 这条必须用真字节钉死，不能停在预言。

形状（三方独立，防"两边都错得一样"）：
  我方手写 OTLP/json  ──POST──▶  otelcol-contrib（Go，规范实现）
                                      │  ├─ encoding: proto ─┐
                                      │  └─ encoding: json ─┤
                                      ▼                     ▼
                                 本地 tap 落原始 body（不经第三方）
  A 输入 json  B tap 里的 json  C tap 里的 protobuf 经 otlp_proto_schema 解码
  断言 A≡B（json 路不劣化，PRO-11 的前提）、A≡C（双编码等价，PRO-02/03/04 的判据）。

跑法（一条命令自起自收，产物全在 tmp/）：
  python -X utf8 test/observability/otlp_dual_encoding_probe.py \
      --collector observability/otelcol-contrib.exe --keep-dir tmp/debug/otlp-dual-1
退出码 0 = 三信号的 A≡B≡C 全部等价；非 0 = 有差异，打印逐路径差异表。

边界：不碰 observability/backend（该模块的 OtlpV1Receiver / OtlpParserService 正被并行会话
未提交改动占着），不改 upstream/，不写库、不投递到 9090。
"""

from __future__ import annotations

import argparse
import base64
import hashlib
import json
import os
import re
import socket
import subprocess
import sys
import time
import urllib.error
import urllib.request
from pathlib import Path

REPO = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(REPO / "test" / "observability"))

from otlp_proto_schema import (decode_message, diff, drop_defaults,   # noqa: E402
                               json_to_canonical, load_schema_from_jar, to_canonical)

TRACE_T = "opentelemetry.proto.collector.trace.v1.ExportTraceServiceRequest"
LOG_T = "opentelemetry.proto.collector.logs.v1.ExportLogsServiceRequest"
METRIC_T = "opentelemetry.proto.collector.metrics.v1.ExportMetricsServiceRequest"
SIGNAL_TYPE = {"traces": TRACE_T, "logs": LOG_T, "metrics": METRIC_T}

DEFAULT_PROTO_JAR = (Path(os.environ.get("USERPROFILE", "")) /
                     ".m2/repository/io/opentelemetry/proto/opentelemetry-proto/"
                     "1.5.0-alpha/opentelemetry-proto-1.5.0-alpha.jar")

T0 = 1760000000123456789          # 固定纳秒基准，便于逐字段核对（不用"当前时间"）


def _kv(key: str, value: dict) -> dict:
    return {"key": key, "value": value}


def build_traces() -> dict:
    """traces：覆盖 bytes/hex、fixed64 时间、枚举名、负 int64、double、array、bool、
    events、links、status 错误码（P-53 要的正是这一格）、flags、dropped_*、schema_url。"""
    return {
        "resource_spans": [{
            "resource": {
                "attributes": [
                    _kv("service.name", {"string_value": "balance-agent"}),
                    _kv("telemetry.sdk.language", {"string_value": "java"}),
                    _kv("deployment.environment.name", {"string_value": "e2e"}),
                ],
                "dropped_attributes_count": 2,
            },
            "scope_spans": [{
                "scope": {"name": "openjiuwen-agentcore-ext", "version": "0.1.2",
                          "attributes": [_kv("scope.tag", {"bool_value": True})],
                          "dropped_attributes_count": 0},
                "spans": [
                    {
                        "trace_id": "d68f61c0a1b2c3d4e5f60718293a4b5c",
                        "span_id": "0af5fc9f11aa22bb",
                        "trace_state": "congo=t61rcWkgMzE",
                        "parent_span_id": "",
                        "name": "chain.BalanceAgent",
                        "kind": "SPAN_KIND_SERVER",
                        "start_time_unix_nano": str(T0),
                        "end_time_unix_nano": str(T0 + 2_402_000_000),
                        "attributes": [
                            _kv("session.id", {"string_value": "dual-enc-probe-1"}),
                            _kv("openjiuwen.delegate.result_code",
                                {"string_value": "REMOTE_UNAVAILABLE"}),
                            _kv("balance.amount", {"double_value": 12800.5}),
                            _kv("gen_ai.completion", {"int_value": -7}),
                            _kv("gen_ai.usage.total_tokens", {"int_value": 515}),
                            _kv("tool.stream", {"bool_value": True}),
                            _kv("tool.retry", {"bool_value": False}),
                            _kv("tags", {"array_value": {"values": [
                                {"string_value": "balance"}, {"string_value": "cny"}]}}),
                            _kv("opaque", {"bytes_value": "CP6j"}),   # 原始字节 08 f7 a3 的 base64
                            _kv("answer", {"string_value": "您的当前账户余额为 12,800.50 元（CNY）。"}),
                        ],
                        "dropped_attributes_count": 1,
                        "events": [{
                            "time_unix_nano": str(T0 + 1_000_000),
                            "name": "delegate.failed",
                            "attributes": [_kv("attempt", {"int_value": 3})],
                            "dropped_attributes_count": 0,
                        }],
                        "dropped_events_count": 0,
                        "links": [{
                            "trace_id": "827cbba10d0e0f1a2b3c4d5e6f70819a",
                            "span_id": "11aa22bb33cc44dd",
                            "trace_state": "",
                            "attributes": [_kv("link.kind", {"string_value": "a2a"})],
                            "dropped_attributes_count": 0,
                            "flags": 0,
                        }],
                        "dropped_links_count": 0,
                        "status": {"message": "downstream unavailable",
                                   "code": "STATUS_CODE_ERROR"},
                        "flags": 256,
                    },
                    {
                        "trace_id": "d68f61c0a1b2c3d4e5f60718293a4b5c",
                        "span_id": "33cc44dd55ee66f7",
                        "parent_span_id": "0af5fc9f11aa22bb",
                        "name": "tool.query_balance",
                        "kind": "SPAN_KIND_INTERNAL",
                        "start_time_unix_nano": str(T0 + 20_000_000),
                        "end_time_unix_nano": str(T0 + 40_000_000),
                        "status": {"code": "STATUS_CODE_OK"},
                    },
                ],
                "schema_url": "https://opentelemetry.io/schemas/1.21.0",
            }],
        }]
    }


def build_logs() -> dict:
    return {
        "resource_logs": [{
            "resource": {"attributes": [_kv("service.name", {"string_value": "balance-agent"})]},
            "scope_logs": [{
                "scope": {"name": "openjiuwen-agentcore-ext"},
                "log_records": [{
                    "time_unix_nano": str(T0),
                    "observed_time_unix_nano": str(T0 + 1_000),
                    "severity_number": "SEVERITY_NUMBER_INFO",
                    "severity_text": "INFO",
                    "body": {"string_value": "tool.query_balance 返回余额"},
                    "attributes": [
                        _kv("session.id", {"string_value": "dual-enc-probe-1"}),
                        _kv("gen_ai.tool.duration_ms", {"int_value": 42}),
                    ],
                    "dropped_attributes_count": 0,
                    "flags": 0,
                    "trace_id": "d68f61c0a1b2c3d4e5f60718293a4b5c",
                    "span_id": "0af5fc9f11aa22bb",
                    "event_name": "tool.result",
                }],
                "schema_url": "",
            }],
            "schema_url": "",
        }]
    }


def build_metrics() -> dict:
    return {
        "resource_metrics": [{
            "resource": {"attributes": [_kv("service.name", {"string_value": "balance-agent"})]},
            "scope_metrics": [{
                "scope": {"name": "openjiuwen-agentcore-ext"},
                "metrics": [
                    {"name": "gen_ai_client_operation_duration", "description": "LLM 调用时延",
                     "unit": "ms",
                     "histogram": {
                         "data_points": [{
                             "attributes": [_kv("gen_ai.operation.name",
                                                {"string_value": "chat"})],
                             "start_time_unix_nano": str(T0),
                             "time_unix_nano": str(T0 + 5_000_000_000),
                             "count": 3,
                             "sum": 1234.5,
                             "bucket_counts": [0, 1, 2, 0],
                             "explicit_bounds": [100.0, 500.0, 1000.0],
                             "min": 12.25,
                             "max": 900.75,
                             "flags": 0,
                         }],
                         "aggregation_temporality": "AGGREGATION_TEMPORALITY_DELTA"}},
                    {"name": "bank_session_turn_total", "unit": "1",
                     "sum": {
                         "data_points": [
                             {"attributes": [_kv("bank.account.kind",
                                                 {"string_value": "checking"})],
                              "start_time_unix_nano": str(T0),
                              "time_unix_nano": str(T0 + 5_000_000_000),
                              "as_int": 11},
                             {"attributes": [],
                              "time_unix_nano": str(T0 + 5_000_000_000),
                              "as_double": 0.5},
                         ],
                         "aggregation_temporality": "AGGREGATION_TEMPORALITY_CUMULATIVE",
                         "is_monotonic": True}},
                    {"name": "bank_balance_last", "unit": "CNY",
                     "gauge": {"data_points": [
                         {"time_unix_nano": str(T0 + 5_000_000_000),
                          "as_double": 12800.5}]}},
                ],
                "schema_url": "",
            }],
            "schema_url": "",
        }]
    }


# ------------------------------------------------------------------ 进程编排


def free_port() -> int:
    with socket.socket() as s:
        s.bind(("127.0.0.1", 0))
        return s.getsockname()[1]


def wait_port(port: int, budget: float = 30.0) -> bool:
    end = time.time() + budget
    while time.time() < end:
        try:
            with socket.create_connection(("127.0.0.1", port), timeout=0.6):
                return True
        except OSError:
            time.sleep(0.25)
    return False


def post_json(url: str, payload: dict, timeout: float = 15.0):
    data = json.dumps(payload, ensure_ascii=False).encode("utf-8")
    req = urllib.request.Request(url, data=data, method="POST",
                                 headers={"Content-Type": "application/json"})
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            return resp.status, resp.read()[:200].decode("utf-8", "replace")
    except urllib.error.HTTPError as exc:
        return exc.code, exc.read()[:400].decode("utf-8", "replace")


def read_tap(out_dir: Path) -> dict:
    """按信号把 tap 里的 (protobuf body, json body) 取出来。"""
    got = {}
    log_path = out_dir / "requests.jsonl"
    if not log_path.exists():
        return got
    for line in log_path.read_text(encoding="utf-8").splitlines():
        entry = json.loads(line)
        ctype = (entry.get("headers") or {}).get("content-type") or ""
        kind = "proto" if "x-protobuf" in ctype else ("json" if "json" in ctype else "other")
        got.setdefault(entry["signal"], {})[kind] = (out_dir / entry["file"], ctype,
                                                    int(entry["bytes"]))
    return got


def wait_for_tap(out_dir: Path, expect_signals: list[str], budget: float = 40.0) -> dict:
    end = time.time() + budget
    while time.time() < end:
        got = read_tap(out_dir)
        if all(sig in got and "proto" in got[sig] and "json" in got[sig]
               for sig in expect_signals):
            return got
        time.sleep(1.0)
    return read_tap(out_dir)


# ------------------------------------------------------------------ 比对与出表

from otlp_proto_schema import SCALAR_WIRE, camel_to_snake   # noqa: E402


def rename_keys(schema, type_full: str, node, notes: list, path: str = "$"):
    """把 json 的字段名统一成 proto 原名（snake_case），**值原样保留** ——
    这样才能看出"表示层差异"而不是把它提前抹平。"""
    if not isinstance(node, dict):
        return node
    fields = schema.fields(type_full)
    out = {}
    for key, value in node.items():
        used = key if key in fields else camel_to_snake(key)
        if used != key:
            notes.append({"path": "%s.%s" % (path, key), "写成": key, "proto 原名": used})
        if used not in fields:
            out["__无此格__" + key] = value
            continue
        declared = fields[used][1]
        label = fields[used][2]
        if declared in SCALAR_WIRE or declared == "__map_entry__":
            out[used] = value
            continue
        resolved = schema.qualify(type_full, declared)
        if resolved in schema.enums:
            out[used] = value
        elif isinstance(value, list):
            out[used] = [rename_keys(schema, resolved, v, notes, "%s.%s[%d]" % (path, used, i))
                         for i, v in enumerate(value)]
        elif isinstance(value, dict):
            out[used] = rename_keys(schema, resolved, value, notes, "%s.%s" % (path, used))
        else:
            out[used] = value
        _ = label
    return out


def _looks_int_string(value):
    return isinstance(value, str) and re.fullmatch(r"-?\d+", value or "0")


def _same_bytes(a, b):
    """一侧 hex、一侧 base64 且解出同一串字节 —— 这是"写法差异"，不是数据差异。"""
    try:
        raw_a = bytes.fromhex(a)
    except ValueError:
        return False
    try:
        raw_b = base64.b64decode(b + "=" * (-len(b) % 4), validate=True)
    except Exception:
        return False
    return raw_a == raw_b


def rawify(node):
    """把 decode_message 的中间形状（枚举是 {'__enum__': n, ...}）压成纯值，
    这样"表示层差异"才是可比的：json 写名、wire 写号。"""
    if isinstance(node, dict):
        if "__enum__" in node:
            return int(node["__enum__"])
        return {k: rawify(v) for k, v in node.items()}
    if isinstance(node, list):
        return [rawify(v) for v in node]
    return node


def _leaf_row(schema, scope: str, declared: str, x, y):
    """给一对叶子值定类别；归不进任何已声明的归一类别就返回"真差异"。"""
    if x == y:
        return None
    resolved = None
    if declared and declared not in SCALAR_WIRE and declared != "__map_entry__":
        resolved = schema.qualify(scope, declared) if scope else None
    if resolved in schema.enums:
        if isinstance(x, str) and isinstance(y, int) and schema.number_of_enum(resolved, x) == y:
            return "枚举：名 ↔ 编号"
        if isinstance(y, str) and isinstance(x, int) and schema.number_of_enum(resolved, y) == x:
            return "枚举：名 ↔ 编号"
    if declared == "bytes" and isinstance(x, str) and isinstance(y, str):
        if _same_bytes(x, y) or _same_bytes(y, x):
            return "bytes：hex ↔ base64"
    if declared in SCALAR_WIRE and SCALAR_WIRE[declared] in (0, 1):
        if _looks_int_string(x) and isinstance(y, int) and int(x) == y:
            return "uint64/int64/fixed64：字符串 ↔ 数字"
        if _looks_int_string(y) and isinstance(x, int) and int(y) == x:
            return "uint64/int64/fixed64：字符串 ↔ 数字"
    return "真差异（未归类）"


def classify_representation(schema, scope: str, x, y, path, rows, *, x_side, y_side,
                            declared: str = ""):
    """逐格比较两侧"写法"，差异归到已声明的归一类别；归不进去的算真差异。
    `scope` 是"这一层属于哪个 message"，`declared` 是"这一格声明的类型" ——
    不带类型信息就只能看到值不等，分不清枚举名/编号与真的数据不同（上一版就栽在这里）。
    """
    if isinstance(x, list) or isinstance(y, list):
        if not (isinstance(x, list) and isinstance(y, list)):
            rows.append({"类别": "真差异（未归类）：一侧是数组一侧不是", "路径": path,
                         x_side: x, y_side: y})
            return
        if len(x) != len(y):
            rows.append({"类别": "真差异（未归类）：列表长度", "路径": path,
                         x_side: len(x), y_side: len(y)})
            return
        for i, (a, b) in enumerate(zip(x, y)):
            classify_representation(schema, scope, a, b, "%s[%d]" % (path, i), rows,
                                    x_side=x_side, y_side=y_side, declared=declared)
        return
    if isinstance(x, dict) and isinstance(y, dict) and scope in schema.messages:
        fields = schema.fields(scope)
        for key in sorted(set(x) | set(y)):
            sub = "%s.%s" % (path, key)
            if key not in fields:
                rows.append({"类别": "真差异（未归类）：模式里没有这一格", "路径": sub,
                             x_side: x.get(key, "<缺>"), y_side: y.get(key, "<缺>")})
                continue
            if key not in x or key not in y:
                rows.append({"类别": "proto3 默认值不上线（一侧省略）", "路径": sub,
                             x_side: x.get(key, "<省略>"), y_side: y.get(key, "<省略>")})
                continue
            child_declared = fields[key][1]
            resolved = ""
            if child_declared not in SCALAR_WIRE and child_declared != "__map_entry__":
                resolved = schema.qualify(scope, child_declared)
            child_scope = resolved if resolved in schema.messages else scope
            classify_representation(schema, child_scope, x[key], y[key], sub, rows,
                                    x_side=x_side, y_side=y_side, declared=child_declared)
        return
    cat = _leaf_row(schema, scope, declared, x, y)
    if cat is None:
        return
    if isinstance(x, dict) and isinstance(y, dict):
        # 无模式可依的一层（例如手工展开的 oneof 槽位）：逐键递归，类型未知就归未归类
        for key in sorted(set(x) | set(y)):
            sub = "%s.%s" % (path, key)
            if key not in x or key not in y:
                rows.append({"类别": "proto3 默认值不上线（一侧省略）", "路径": sub,
                             x_side: x.get(key, "<省略>"), y_side: y.get(key, "<省略>")})
                continue
            classify_representation(schema, "", x[key], y[key], sub, rows,
                                    x_side=x_side, y_side=y_side, declared="")
        return
    rows.append({"类别": cat, "路径": path, x_side: x, y_side: y})


def compare_signal(schema, signal: str, input_json: dict, proto_path: Path,
                   json_path: Path) -> dict:
    type_full = SIGNAL_TYPE[signal]
    notes_a: list = []
    notes_b: list = []
    # 归一后的等价（枚举取编号、默认值丢弃、bytes 统一 hex、uint64 统一整数）
    a = json_to_canonical(schema, type_full, input_json, notes_a, "$")
    raw = proto_path.read_bytes()
    decoded = decode_message(schema, type_full, raw)
    c = drop_defaults(schema, type_full, to_canonical(schema, type_full, decoded))
    b_json = json.loads(json_path.read_text(encoding="utf-8"))
    b = json_to_canonical(schema, type_full, b_json, notes_b, "$")
    # 表示层（未抹平）对照：只看"写法"差在哪，归类必须有出处
    pre_notes_a: list = []
    pre_notes_b: list = []
    a_pre = rename_keys(schema, type_full, input_json, pre_notes_a)
    b_pre = rename_keys(schema, type_full, b_json, pre_notes_b)
    c_pre = rawify(decoded)
    rep_rows: list = []
    classify_representation(schema, type_full, a_pre, b_pre, "$", rep_rows,
                            x_side="我写的 json", y_side="Collector 出的 json")
    classify_representation(schema, type_full, a_pre, c_pre, "$", rep_rows,
                            x_side="我写的 json", y_side="protobuf 解码")
    counts: dict = {}
    for row in rep_rows:
        counts[row["类别"]] = counts.get(row["类别"], 0) + 1
    return {
        "signal": signal,
        "protobuf_bytes": len(raw),
        "protobuf_sha256": hashlib.sha256(raw).hexdigest()[:16],
        "diff_json_input_vs_collector_json": diff(a, b),
        "diff_json_input_vs_protobuf": diff(a, c),
        "diff_collector_json_vs_protobuf": diff(b, c),
        "representation_differences": rep_rows,
        "representation_counts": counts,
        # 实测：入口收 proto 原名（snake_case），出口发 lowerCamelCase
        "json_field_name_normalizations": {"input": notes_a, "collector_output": notes_b,
                                           "raw_pair_a": pre_notes_a, "raw_pair_b": pre_notes_b},
        "unknown_fields_in_protobuf": decoded.get("__unknown__", []),
        "decoded_protobuf": c,
        "pre_views_raw_bytes": raw,
        "pre_views": {"我写的 json": a_pre, "Collector 出的 json": b_pre, "protobuf 解码": c_pre},
    }


def measured_bytes_rows(traces: dict) -> list[dict]:
    """坑一：bytes 类字段在两种 json 写法下各自长什么样 —— 全部从本次实测里取，不写预言。"""
    a_pre = traces["pre_views"]["我写的 json"]
    b_pre = traces["pre_views"]["Collector 出的 json"]
    c_pre = traces["pre_views"]["protobuf 解码"]
    span_a = a_pre["resource_spans"][0]["scope_spans"][0]["spans"][0]
    span_b = b_pre["resource_spans"][0]["scope_spans"][0]["spans"][0]
    span_c = c_pre["resource_spans"][0]["scope_spans"][0]["spans"][0]
    rows = []
    hex_id = span_c["trace_id"]
    raw = bytes.fromhex(hex_id)
    rows.append({
        "字段": "Span.trace_id",
        "protobuf 上的形状": "16 字节裸二进制（字段号 %d、wire 2）" % 1,
        "我写的 json": span_a["trace_id"],
        "Collector 出的 json": span_b["trace_id"],
        "同一串字节的 base64": base64.b64encode(raw).decode("ascii"),
    })
    def attr(node, name):
        for item in node.get("attributes") or []:
            if item.get("key") == name:
                return item.get("value")
        return None
    opaque_a = attr(span_a, "opaque")
    opaque_b = attr(span_b, "opaque")
    opaque_c = attr(span_c, "opaque")
    opaque_raw = bytes.fromhex(opaque_c["bytes_value"]) if isinstance(opaque_c, dict) else b""
    rows.append({
        "字段": "AnyValue.bytes_value（属性 opaque）",
        "protobuf 上的形状": "3 字节裸二进制（字段号 7、wire 2）",
        "我写的 json": opaque_a,
        "Collector 出的 json": opaque_b,
        "同一串字节的 base64": base64.b64encode(opaque_raw).decode("ascii"),
    })
    return rows


def representation_rows(results: list[dict]) -> list[dict]:
    """坑二：解码端**必须**显式做的归一，逐条给出实测计数与一例路径（类别由探针判定，不是手写）。"""
    merged: dict = {}
    for r in results:
        for row in r["representation_differences"]:
            cat = row["类别"]
            slot = merged.setdefault(cat, {"count": 0, "例子": []})
            slot["count"] += 1
            if len(slot["例子"]) < 2:
                slot["例子"].append({k: v for k, v in row.items() if k != "类别"})
    return [{"类别": cat, "格数": v["count"], "例子": v["例子"]} for cat, v in merged.items()]


def build_sized_trace(span_count: int, filler_len: int) -> dict:
    """按数量与体积造合法 payload（PRO-08「上限加 1」与 PRO-10「超拆分上限」的输入）。
    只造形状，不造业务含义：span 名与 id 都按序号确定性生成，重复跑字节可复现。
    """
    filler = "x" * max(0, filler_len)
    spans = []
    for i in range(span_count):
        spans.append({
            "trace_id": "d68f61c0a1b2c3d4e5f60718293a4b5c",
            "span_id": "%016x" % (i + 1),
            "parent_span_id": "0af5fc9f11aa22bb" if i else "",
            "name": "bench.span.%06d" % i,
            "kind": "SPAN_KIND_INTERNAL",
            "start_time_unix_nano": str(T0 + i),
            "end_time_unix_nano": str(T0 + i + 1),
            "attributes": [_kv("bench.filler", {"string_value": filler})] if filler else [],
        })
    return {"resource_spans": [{
        "resource": {"attributes": [_kv("service.name", {"string_value": "bench-fixture"})]},
        "scope_spans": [{"scope": {"name": "otlp-dual-size-fixture"}, "spans": spans}],
    }]}


def emit_size_fixtures(keep: Path, dest: Path, port: int, tap_out: Path,
                       specs: list[tuple[str, int, int]], seen: set[str],
                       max_track_bytes: int = 2 * 1024 * 1024) -> list[dict]:
    """把两份"超限"合法报文也变成夹具：先投 Collector 拿它编出的 protobuf，再落盘。
    超过 `max_track_bytes` 的样本**只留 tmp**（复跑即可再生），9 MB 级二进制入库会让仓库
    永久背着它，而判据要的只是"有一份真超限报文可投"——留生成命令比留字节更划算。"""
    rows = []
    for label, span_count, filler_len in specs:
        payload = build_sized_trace(span_count, filler_len)
        code, body = post_json("http://127.0.0.1:%d/v1/traces" % port, payload, timeout=60.0)
        entry = {"夹具": label + ".otlp.pb", "span 数": span_count,
                 "填充字节每 span": filler_len, "ingress_http": code}
        if code != 200:
            entry["入库失败原因"] = body[:160]
            rows.append(entry)
            continue
        new_file = None
        deadline = time.time() + 30.0
        while time.time() < deadline and new_file is None:
            for line in (tap_out / "requests.jsonl").read_text(encoding="utf-8").splitlines():
                rec = json.loads(line)
                ctype = (rec.get("headers") or {}).get("content-type") or ""
                if rec["signal"] == "traces" and "x-protobuf" in ctype and rec["file"] not in seen:
                    new_file = rec
                    break
            if new_file is None:
                time.sleep(1.0)
        if new_file is None:
            entry["错误"] = "tap 30s 内没收到这份报文的 protobuf 出口"
            rows.append(entry)
            continue
        seen.add(new_file["file"])
        src = tap_out / new_file["file"]
        dest_bytes = src.read_bytes()
        if len(dest_bytes) > max_track_bytes:
            retained = keep / ("size-" + entry["夹具"])
            retained.write_bytes(dest_bytes)
            entry.update({"入库": "否（超 %d MiB 只留 tmp，复跑 --size-fixtures 即得）"
                                   % (max_track_bytes // 1048576),
                          "tmp 路径": str(retained.relative_to(keep.parent.parent))})
        else:
            (dest / entry["夹具"]).write_bytes(dest_bytes)
            entry["入库"] = "是"
        entry.update({"protobuf_bytes": len(dest_bytes),
                      "protobuf_sha256": hashlib.sha256(dest_bytes).hexdigest()[:16],
                      "MiB": round(len(dest_bytes) / 1048576.0, 3)})
        rows.append(entry)
    return rows


def negative_controls(schema, type_full: str, raw: bytes, keep: Path) -> list[dict]:
    """反控制：探针必须能"咬"住坏数据，否则"三方等价"这个绿灯不值钱
    （方案 §5：断言要能咬；实跑红先怀疑脚本）。三份坏报文同时作为 PRO-06 / PRO-07 的夹具落盘。
    """
    rows = []
    # 1) 截断：切掉尾部 40%
    truncated = raw[:int(len(raw) * 0.6)]
    (keep / "fixture-truncated.bin").write_bytes(truncated)
    baseline = to_canonical(schema, type_full, decode_message(schema, type_full, raw))
    try:
        decoded_trunc = to_canonical(schema, type_full, decode_message(schema, type_full, truncated))
        same = not diff(baseline, decoded_trunc)
        # 10-16 的自我更正：这一格的"实测"以前是我手写的一句"解出来了且与原文相等"，
        # 而真实比较从没做过 —— 变异检查跑下来才发现：不抛错是真的，"与原文相等"是我编的。
        # 现在两个事实分开算、分开报。
        rows.append({"夹具": "截断", "期望": "解码失败，或结果与原文不同（不得半写）",
                     "实测": "没抛错，解成了一段可解析的前缀；与原文%s"
                             % ("完全相等（更危险）" if same else "不同（但接收端仍会当合法报文收下）"),
                     "咬住了": not same})
    except Exception as exc:
        rows.append({"夹具": "截断", "期望": "解码失败，或结果与原文不同（不得半写）",
                     "实测": "解码抛错 %s: %s" % (type(exc).__name__, str(exc)[:80]),
                     "咬住了": True})
    # 2) 改一个字节（落在中间的名字区）
    mutated = bytearray(raw)
    idx = len(raw) // 2
    mutated[idx] = (mutated[idx] + 1) % 256
    (keep / "fixture-corrupted.bin").write_bytes(bytes(mutated))
    good = to_canonical(schema, type_full, decode_message(schema, type_full, raw))
    try:
        bad = to_canonical(schema, type_full, decode_message(schema, type_full, bytes(mutated)))
        differ = bool(diff(good, bad))
        rows.append({"夹具": "单字节损坏", "期望": "解码结果与原文不同",
                     "实测": "不同（差异 %d 项）" % len(diff(good, bad)) if differ else "居然相同",
                     "咬住了": differ})
    except Exception as exc:
        rows.append({"夹具": "单字节损坏", "期望": "解码结果与原文不同",
                     "实测": "解码抛错 %s" % type(exc).__name__, "咬住了": True})
    # 3) 未知字段：尾部追加 field 99（varint 键 + 一个字节负载），规范里没有
    unknown_key = (99 << 3) | 0
    key_bytes = bytearray()
    k = unknown_key
    while True:
        b = k & 0x7F
        k >>= 7
        key_bytes.append(b | (0x80 if k else 0))
        if not k:
            break
    unknown = raw + bytes(key_bytes) + b"\x2a"
    (keep / "fixture-unknown-field.bin").write_bytes(unknown)
    decoded_unknown = decode_message(schema, type_full, unknown)
    hits = decoded_unknown.get("__unknown__", [])
    rows.append({"夹具": "未知字段", "期望": "被单独记为未知格（供 fail-closed 拒收）",
                 "实测": "记到 %d 格：%s" % (len(hits), json.dumps(hits[:1])),
                 "咬住了": len(hits) == 1})
    return rows


def emit_fixtures(keep: Path, results: list[dict], controls: list[dict],
                  provenance: dict, report: dict, dest: Path,
                  size_rows: list[dict] | None = None) -> None:
    """把"同一逻辑 payload 的两份序列化"提升为可入库夹具（方案 §5 的"双编码逻辑 payload 夹具"）：
    json 一份、protobuf 一份，再加 PRO-06 / PRO-07 要用的三份坏报文与一份 manifest。
    同一输入在多次实跑里 protobuf 字节完全一致（sha 见 signals），所以这些夹具是可复现的。
    """
    dest.mkdir(parents=True, exist_ok=True)
    (dest / "input").mkdir(exist_ok=True)
    files: dict = {}
    for src in (keep / "input").glob("*.otlp.json"):
        dst = dest / "input" / src.name
        dst.write_bytes(src.read_bytes())
        files["input/" + src.name] = hashlib.sha256(src.read_bytes()).hexdigest()
    for r in results:
        payload = r["pre_views_raw_bytes"]
        name = "%s.otlp.pb" % r["signal"]
        (dest / name).write_bytes(payload)
        files[name] = hashlib.sha256(payload).hexdigest()
    for src in keep.glob("fixture-*.bin"):
        dst = dest / src.name.replace("fixture-", "bad-")
        dst.write_bytes(src.read_bytes())
        files[dst.name] = hashlib.sha256(dst.read_bytes()).hexdigest()
    manifest = {
        "provenance": provenance,
        "sha256_of_files": files,
        "signals": [{"signal": r["signal"], "protobuf_bytes": r["protobuf_bytes"],
                     "protobuf_sha256": r["protobuf_sha256"],
                     "normalized_diff_counts": {
                         "输入json_vs_Collector出json": len(r["diff_json_input_vs_collector_json"]),
                         "输入json_vs_protobuf解码": len(r["diff_json_input_vs_protobuf"]),
                         "Collector出json_vs_protobuf解码": len(r["diff_collector_json_vs_protobuf"])},
                     "field_name_normalizations": {
                         "input": len(r["json_field_name_normalizations"]["input"]),
                         "collector_output": len(r["json_field_name_normalizations"]["collector_output"])},
                     "unknown_fields_in_protobuf": len(r["unknown_fields_in_protobuf"])}
                    for r in results],
        "required_normalizations": report["required_normalizations"],
        "measured_bytes_rows": report["measured_bytes_rows"],
        "negative_controls": controls,
        "size_fixtures": size_rows or [],
        "how_to_regenerate": "python -X utf8 test/observability/otlp_dual_encoding_probe.py "
                             "--keep-dir tmp/debug/otlp-dual-regen "
                             "--emit-fixtures test/observability/fixtures/otlp-dual",
    }
    (dest / "MANIFEST.json").write_text(json.dumps(manifest, ensure_ascii=False, indent=2),
                                        encoding="utf-8")


def main() -> int:
    ap = argparse.ArgumentParser(description="OTLP 双编码等价探针（json 进，proto+json 出，三方比对）")
    ap.add_argument("--collector", default=str(REPO / "observability" / "otelcol-contrib.exe"))
    ap.add_argument("--proto-jar", default=str(DEFAULT_PROTO_JAR))
    ap.add_argument("--keep-dir", default=str(REPO / "tmp" / "debug" / "otlp-dual-probe"))
    ap.add_argument("--logging-directive", default="",
                    help="otelcol-contrib 的 zap 级别参数（0.156 无 --log-level，实测 unknown flag 直接退出）")
    ap.add_argument("--emit-fixtures", default="",
                    help="把双编码夹具与坏报文提升到该目录（PRO-02/03/04/06/07 的输入）")
    ap.add_argument("--size-fixtures", action="store_true",
                    help="配合 --emit-fixtures：再产两份超限合法报文（PRO-08 体积、PRO-10 条数）")
    args = ap.parse_args()

    keep = Path(args.keep_dir)
    if keep.exists() and list(keep.glob("tap/*.bin")):
        print("ERR: %s 已有上次样本，换一个新的 --keep-dir" % keep)
        return 2
    (keep / "tap").mkdir(parents=True, exist_ok=True)
    (keep / "input").mkdir(parents=True, exist_ok=True)

    jar = Path(args.proto_jar)
    if not jar.exists():
        print("ERR: 找不到官方 .proto 所在 jar：%s（模式表必须有出处，不许凭记忆写字段号）" % jar)
        return 2
    jar_bytes = jar.read_bytes()
    # 入库文件里不写本机绝对路径：只记 Maven 坐标、字节数与 sha256（可核、可复取）
    try:
        rel = jar.resolve().relative_to(Path(os.environ.get("USERPROFILE", "")).resolve())
        coordinates = str(rel).replace("\\", "/").split("/")
    except ValueError:
        coordinates = [jar.name]
    coords = ": ".join(coordinates[-4:]) if len(coordinates) >= 4 else jar.name
    provenance = {
        "proto_schema_source": coords + "（内置官方 .proto；坐标形如 group/artifact/version/file）",
        "proto_jar_bytes": len(jar_bytes),
        "proto_jar_sha256": hashlib.sha256(jar_bytes).hexdigest(),
        "collector_binary": "observability/otelcol-contrib.exe（版本实测 0.156.0）",
        "collector_sha256": hashlib.sha256(Path(args.collector).read_bytes()).hexdigest()
        if Path(args.collector).exists() else None,
        "generated_utc": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime()),
    }
    schema = load_schema_from_jar(jar)

    inputs = {"traces": build_traces(), "logs": build_logs(), "metrics": build_metrics()}
    for signal, payload in inputs.items():
        (keep / "input" / ("%s.otlp.json" % signal)).write_text(
            json.dumps(payload, ensure_ascii=False), encoding="utf-8")

    tap_port, ingress_port = free_port(), free_port()
    env = dict(os.environ)
    env["OBS_DUAL_TAP_PORT"] = str(tap_port)
    env["OBS_DUAL_INGRESS_PORT"] = str(ingress_port)
    env["PYTHONIOENCODING"] = "utf-8"

    tap_proc = subprocess.Popen(
        [sys.executable, "-X", "utf8", str(REPO / "test" / "observability" / "otlp_protobuf_sink.py"),
         "--port", str(tap_port), "--out-dir", str(keep / "tap"), "--timeout-sec", "180"],
        stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, env=env)
    try:
        if not wait_port(tap_port):
            print("ERR: tap 没起来（端口 %d）" % tap_port)
            return 2

        # 采集用的 Collector：json 进，proto+json 两路出到 tap（模板见 fixtures/）
        template = (REPO / "test" / "observability" / "fixtures" /
                    "otlp-dual-encoding-collector.yaml").read_text(encoding="utf-8")
        cfg = keep / "collector.yaml"
        cfg.write_text(template, encoding="utf-8")
        col_log = (keep / "collector.log").open("w", encoding="utf-8")
        # otelcol-contrib 0.156 实测没有 --log-level（unknown flag 直接退出），级别走 --logging-directive
        col_cmd = [args.collector, "--config", str(cfg)]
        if args.logging_directive:
            col_cmd += ["--logging-directive", args.logging_directive]
        col_proc = subprocess.Popen(
            col_cmd, stdout=col_log, stderr=subprocess.STDOUT, env=env)
        try:
            if not wait_port(ingress_port, budget=45.0):
                print("ERR: Collector 没在 %d 上监听，见 %s" % (ingress_port, cfg))
                return 2

            posted = {}
            for signal, payload in inputs.items():
                code, body = post_json("http://127.0.0.1:%d/v1/%s" % (ingress_port, signal),
                                       payload)
                posted[signal] = {"http": code, "body": body}
                if code != 200:
                    print("ERR: %s 被 Collector 的 json 入口拒收（HTTP %d）：%s"
                          % (signal, code, body[:200]))
                    return 2
            print("ingress 200 ×%d，等 Collector 双路导出" % len(posted))

            got = wait_for_tap(keep / "tap", list(inputs))
            missing = [s for s in inputs if s not in got or "proto" not in got[s]]
            if missing:
                print("ERR: tap 没收到 %s 的 protobuf 出口样本" % ",".join(missing))
                return 2

            results = []
            for signal, payload in inputs.items():
                results.append(compare_signal(schema, signal, payload,
                                              got[signal]["proto"][0], got[signal]["json"][0]))

            traces = next(r for r in results if r["signal"] == "traces")
            controls = negative_controls(schema, TRACE_T,
                                         traces["pre_views_raw_bytes"], keep)
            controls_bad = [c for c in controls if not c["咬住了"]]
            rep_rows = representation_rows(results)
            serialisable = [dict(r, pre_views_raw_bytes="<%d bytes 已另存 fixture-*.bin>"
                                 % len(r["pre_views_raw_bytes"])) for r in results]
            report = {
                "provenance": provenance,
                "ports": {"tap": tap_port, "ingress": ingress_port},
                "ingress": posted,
                "tap_files": {s: {k: {"path": str(v[0]), "content_type": v[1], "bytes": v[2]}
                                  for k, v in got[s].items()} for s in got},
                "signals": serialisable,
                "measured_bytes_rows": measured_bytes_rows(traces),
                "required_normalizations": rep_rows,
                "negative_controls": controls,
            }
            # pre_views 体积大且含完整属性，落盘时留一份但只留 traces，便于人工回看
            (keep / "probe-result.json").write_text(
                json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")
            if args.emit_fixtures:
                dest = Path(args.emit_fixtures)
                if not dest.is_absolute():
                    dest = REPO / dest
                size_rows: list = []
                if args.size_fixtures:
                    # 两条"超限"合法报文：一条只破 span 数（守卫 2000），一条只破体积（守卫 8 MiB），
                    # 这样 PRO-08 与 PRO-10 的判据能被分开验证，而不是一个报文同时超两项。
                    seen = {json.loads(line)["file"] for line in
                            (keep / "tap" / "requests.jsonl").read_text(
                                encoding="utf-8").splitlines()}
                    size_rows = emit_size_fixtures(
                        keep, dest, ingress_port, keep / "tap",
                        [("over-span-limit", 2100, 0), ("over-byte-limit", 1500, 6000)], seen)
                    for row in size_rows:
                        print("尺寸夹具：%s" % json.dumps(row, ensure_ascii=False))
                # MANIFEST 只写一次：10-16 实测连着第二次 open 同一路径写会撞
                # OSError [Errno 22]（刚落地 9 MB 报文的目录），一次写完就别追加。
                emit_fixtures(keep, results, controls, provenance, report, dest, size_rows)
                print("夹具已出：%s（%d 份）" % (dest, len(list(dest.rglob("*")))))

            bad = 0
            print("\n== 归一之后的等价（A 我写的 json ｜ B Collector 出的 json ｜ C protobuf 解码） ==")
            for r in results:
                d_ab = r["diff_json_input_vs_collector_json"]
                d_ac = r["diff_json_input_vs_protobuf"]
                d_bc = r["diff_collector_json_vs_protobuf"]
                n_b = len(r["json_field_name_normalizations"]["collector_output"])
                status = "三方等价" if not (d_ab or d_ac or d_bc) else "有差异"
                print("  %-7s protobuf %5dB sha %s | A-B %d | A-C %d | B-C %d | "
                      "B 侧字段名归一 %d 格 | %s"
                      % (r["signal"], r["protobuf_bytes"], r["protobuf_sha256"][:8],
                         len(d_ab), len(d_ac), len(d_bc), n_b, status))
                for line in (d_ab + d_ac + d_bc)[:14]:
                    print("      · %s" % line)
                if d_ab or d_ac or d_bc:
                    bad += 1

            print("\n== 表示层必须显式归一的类别（实测计数） ==")
            unclassified = 0
            for row in rep_rows:
                print("  %-28s %3d 格   例：%s" % (row["类别"], row["格数"],
                                                   json.dumps(row["例子"][0], ensure_ascii=False)[:150]))
                if row["类别"].startswith("真差异"):
                    unclassified += row["格数"]

            print("\n== bytes 字段两种 json 写法（坑一，全部取自本次实测） ==")
            for row in report["measured_bytes_rows"]:
                print("  %s" % json.dumps(row, ensure_ascii=False))

            print("\n未知字段（protobuf 里出现但 .proto 没有的格，PRO-07 的判据材料）：%d 格"
                  % sum(len(r["unknown_fields_in_protobuf"]) for r in results))

            print("\n== 反控制（探针必须咬得住坏数据；夹具同时是 PRO-06 / PRO-07 的输入） ==")
            for c in controls:
                print("  %-8s %s ｜ %s ｜ 咬住了=%s"
                      % (c["夹具"], c["期望"], c["实测"], c["咬住了"]))
            for c in controls_bad:
                print("      · 未咬住：%s" % json.dumps(c, ensure_ascii=False))

            verdict = ("三信号双编码等价、无未归类差异、反控制全部咬住"
                       if bad == 0 and unclassified == 0 and not controls_bad else
                       "不成立（信号差 %d 个、未归类 %d 格、反控制漏 %d 项）"
                       % (bad, unclassified, len(controls_bad)))
            print("\n结果：%s（报告 %s）" % (verdict, keep / "probe-result.json"))
            return 0 if (bad == 0 and unclassified == 0 and not controls_bad) else 1
        finally:
            col_proc.terminate()
            try:
                col_proc.wait(timeout=15)
            except subprocess.TimeoutExpired:
                col_proc.kill()
            col_log.close()
    finally:
        tap_proc.terminate()
        try:
            tap_proc.wait(timeout=10)
        except subprocess.TimeoutExpired:
            tap_proc.kill()


if __name__ == "__main__":
    raise SystemExit(main())
