#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""`otlp_proto_schema.py` 的回归测试（阶段③ 参照件的自证，不联网、不起栈）。

为什么单独一份而不是靠探针：探针 `otlp_dual_encoding_probe.py` 只在**有 Collector 的那一轮**
顺带验到解码器；而这个模块将来是 Java 接收器的**字段形状参照**，必须能离线单独跑、能在 CI 里跑。

断言的来源都是 10-16 真实踩过或实测纠正过的点（不是想象出来的边界）：
* `Status` 的字段号是 `message=2 / code=3`，我一开始凭印象写成 `1/2` —— 字段号写错会得到
  "两边错得一样"的假等价（详设 79 §7 第 6 条）。
* `Metric` 的 oneof 是 `gauge=5 / sum=7 / histogram=9`（我原以为 histogram=10）。
* 用切片读长度前缀区会**静默截断**：511B 的截断样本当时"解出来了且与原文完全相等"，
  补边界检查后才抛（79 §7 第 9 条）⇒ 这条是这里最重要的一次回归看守。

跑法：
  python -X utf8 test/observability/otlp_proto_schema_test.py
  python -X utf8 test/observability/otlp_proto_schema_test.py --proto-jar <opentelemetry-proto.jar>
退出码：0 全绿；1 有失败；2 环境缺依赖（离线 m2 里没有那枚 jar，**不算通过**，如实报未跑验）。
"""

from __future__ import annotations

import argparse
import json
import os
import struct
import sys
from pathlib import Path

REPO = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(REPO / "test" / "observability"))

from otlp_proto_schema import (   # noqa: E402
    Schema, decode_message, diff, drop_defaults, json_to_canonical,
    load_schema_from_jar, to_canonical)

FIXTURES = REPO / "test" / "observability" / "fixtures" / "otlp-dual"
TRACE_T = "opentelemetry.proto.collector.trace.v1.ExportTraceServiceRequest"
METRIC_T = "opentelemetry.proto.collector.metrics.v1.ExportMetricsServiceRequest"

FAILS: list[str] = []
PASSED = 0


def check(label: str, ok: bool, detail: str = "") -> None:
    global PASSED
    if ok:
        PASSED += 1
    else:
        FAILS.append("%s ｜ %s" % (label, detail))
        print("FAIL %s ｜ %s" % (label, detail))


def _varint(n: int) -> bytes:
    out = bytearray()
    while True:
        b = n & 0x7F
        n >>= 7
        out.append(b | (0x80 if n else 0))
        if not n:
            return bytes(out)


def _key(number: int, wire: int) -> bytes:
    return _varint((number << 3) | wire)


def _field_str(number: int, text: str) -> bytes:
    raw = text.encode("utf-8")
    return _key(number, 2) + _varint(len(raw)) + raw


# ------------------------------------------------------------------ 1. 模式表


def test_schema_field_numbers(schema: Schema) -> None:
    span = schema.qualify("opentelemetry.proto.trace.v1.ResourceSpans", "Span")
    check("Span 全名解析", span == "opentelemetry.proto.trace.v1.Span", span)
    fields = schema.messages["opentelemetry.proto.trace.v1.Span"]
    check("Span.trace_id=1/wire2", fields["trace_id"] == (1, "bytes", ""), str(fields["trace_id"]))
    check("Span.kind=6 且指向 SpanKind 枚举", fields["kind"][1] == "SpanKind", str(fields["kind"]))
    check("Span.start_time_unix_nano=7 fixed64",
          fields["start_time_unix_nano"] == (7, "fixed64", ""), str(fields["start_time_unix_nano"]))
    check("Span.flags=16 fixed32（不是 15）", fields["flags"] == (16, "fixed32", ""),
          str(fields["flags"]))
    status = schema.messages["opentelemetry.proto.trace.v1.Status"]
    # 这条是"凭印象"的直接看守：曾经写成 1/2
    check("Status.message=2 而不是 1", status["message"] == (2, "string", ""), str(status["message"]))
    check("Status.code=3 而不是 2", status["code"] == (3, "StatusCode", ""), str(status["code"]))
    metric = schema.messages["opentelemetry.proto.metrics.v1.Metric"]
    check("Metric.histogram=9（不是 10）", metric["histogram"] == (9, "Histogram", ""),
          str(metric["histogram"]))
    check("Metric.sum=7", metric["sum"] == (7, "Sum", ""), str(metric["sum"]))
    hdp = schema.messages["opentelemetry.proto.metrics.v1.HistogramDataPoint"]
    check("bucket_counts 是 repeated fixed64（packed 风险点）",
          hdp["bucket_counts"] == (6, "fixed64", "repeated"), str(hdp["bucket_counts"]))
    check("explicit_bounds 是 repeated double",
          hdp["explicit_bounds"] == (7, "double", "repeated"), str(hdp["explicit_bounds"]))
    check("SpanKind 枚举值能取名",
          schema.enum_name("opentelemetry.proto.trace.v1.Span.SpanKind", 2) == "SPAN_KIND_SERVER",
          str(schema.enums.get("opentelemetry.proto.trace.v1.Span.SpanKind")))
    check("SeverityNumber 是文件作用域枚举（曾被漏登记）",
          9 in schema.enums.get("opentelemetry.proto.logs.v1.SeverityNumber", {}),
          str(sorted(schema.enums.get("opentelemetry.proto.logs.v1.SeverityNumber", {}))[:5]))


# ------------------------------------------------------------------ 2. wire 解码


def test_wire_decode(schema: Schema) -> None:
    any_value = "opentelemetry.proto.common.v1.AnyValue"
    check("bool true 解成 True",
          decode_message(schema, any_value, _key(2, 0) + b"\x01") == {"bool_value": True},
          repr(decode_message(schema, any_value, _key(2, 0) + b"\x01")))
    check("bool false 上线也要保留（不能被丢成缺省）",
          decode_message(schema, any_value, _key(2, 0) + b"\x00") == {"bool_value": False},
          repr(decode_message(schema, any_value, _key(2, 0) + b"\x00")))
    check("int64 负值 -7 走 10 字节 varint",
          decode_message(schema, any_value, _key(3, 0) + _varint((1 << 64) - 7))
          == {"int_value": -7},
          repr(decode_message(schema, any_value, _key(3, 0) + _varint((1 << 64) - 7))))
    dbl = _key(4, 1) + struct.pack("<d", 12800.5)
    check("double 精度保持", decode_message(schema, any_value, dbl) == {"double_value": 12800.5},
          repr(decode_message(schema, any_value, dbl)))
    bts = decode_message(schema, any_value, _key(7, 2) + _varint(3) + b"\x08\xfe\xa3")
    check("bytes 出小写 hex", bts == {"bytes_value": "08fea3"}, repr(bts))
    check("string 走 UTF-8",
          decode_message(schema, any_value, _field_str(1, "余额 12,800.50 元（CNY）"))
          == {"string_value": "余额 12,800.50 元（CNY）"},
          repr(decode_message(schema, any_value, _field_str(1, "x"))))


def test_truncation_is_not_silent(schema: Schema) -> None:
    """这条是整个测试里最重要的一次看守：曾经"截断样本解出来且与原文相等"。"""
    good = (FIXTURES / "traces.otlp.pb").read_bytes()
    truncated = good[:int(len(good) * 0.6)]
    raised = False
    try:
        decode_message(schema, TRACE_T, truncated)
    except ValueError as exc:
        raised = "截断" in str(exc) or "长度" in str(exc)
    check("截断必须抛错而不是静默解出", raised, "没抛或抛的不是长度边界错")
    bad = bytearray(good)
    bad[len(good) // 2] = (bad[len(good) // 2] + 1) % 256
    base = to_canonical(schema, TRACE_T, decode_message(schema, TRACE_T, good))
    mutated = to_canonical(schema, TRACE_T, decode_message(schema, TRACE_T, bytes(bad)))
    check("单字节损坏必须与原文不等", bool(diff(base, mutated)), "居然完全相同")
    unknown = good + _key(99, 0) + b"\x2a"
    dec = decode_message(schema, TRACE_T, unknown)
    check("未知字段单独记一格、不静默吞",
          len(dec.get("__unknown__", [])) == 1 and dec["__unknown__"][0]["number"] == 99,
          repr(dec.get("__unknown__")))
    group = good + _key(5, 3) + b"\x00"
    try:
        decode_message(schema, TRACE_T, group)
        check("group wire 类型必须拒", False, "解出来了")
    except ValueError:
        check("group wire 类型必须拒", True)


# ------------------------------------------------------------------ 3. json 归一


def test_json_normalization(schema: Schema) -> None:
    kv = "opentelemetry.proto.common.v1.KeyValue"
    node = {"Key": "tool.retry", "Value": {"boolValue": False}}
    notes: list = []
    got = json_to_canonical(schema, kv, node, notes, "$")
    check("camelCase 字段名归到 proto 原名", got.get("key") == "tool.retry", repr(got))
    check("camelCase 归一要记进 notes（不能咽掉）", len(notes) >= 1, repr(notes))
    av = "opentelemetry.proto.common.v1.AnyValue"
    check("枚举名→编号（span kind）",
          json_to_canonical(schema, "opentelemetry.proto.trace.v1.Span",
                            {"kind": "SPAN_KIND_SERVER"}) == {"kind": 2},
          repr(json_to_canonical(schema, "opentelemetry.proto.trace.v1.Span",
                                 {"kind": "SPAN_KIND_SERVER"})))
    check("枚举编号原样也收（Collector 出口实测发编号）",
          json_to_canonical(schema, "opentelemetry.proto.trace.v1.Span", {"kind": 2})
          == {"kind": 2}, "编号形态被拒")
    check("int64 字符串转整数",
          json_to_canonical(schema, "opentelemetry.proto.trace.v1.Span",
                            {"start_time_unix_nano": "1760000000123456789"})
          == {"start_time_unix_nano": 1760000000123456789}, "uint64 字符串没转")
    check("bytes_value 按 base64 收（proto3 JSON 规矩）",
          json_to_canonical(schema, av, {"bytes_value": "CP6j"})
          == {"bytes_value": "08fea3"},
          repr(json_to_canonical(schema, av, {"bytes_value": "CP6j"})))
    span_hex = json_to_canonical(
        schema, "opentelemetry.proto.trace.v1.Span",
        {"traceId": "5eed000000000000000000000000abcd"})
    check("链路 id 按小写 hex 收，不当 base64",
          span_hex == {"trace_id": "5eed000000000000000000000000abcd"}, repr(span_hex))
    check("显式默认值与缺失同形（drop_defaults 两侧一致）",
          json_to_canonical(schema, "opentelemetry.proto.trace.v1.Span",
                            {"name": "chain.BalanceAgent", "trace_state": "",
                             "dropped_attributes_count": 0})
          == {"name": "chain.BalanceAgent"},
          repr(json_to_canonical(schema, "opentelemetry.proto.trace.v1.Span",
                                 {"name": "chain.BalanceAgent", "trace_state": "",
                                  "dropped_attributes_count": 0})))
    check("模式里没有的格要留痕而不是丢掉",
          "__json_only__what" in json_to_canonical(
              schema, "opentelemetry.proto.trace.v1.Span", {"what": 1}),
          repr(json_to_canonical(schema, "opentelemetry.proto.trace.v1.Span", {"what": 1})))


# ------------------------------------------------------------------ 4. 入库夹具的整体回归


def test_fixture_equivalence(schema: Schema) -> None:
    j = json.loads((FIXTURES / "input" / "traces.otlp.json").read_text(encoding="utf-8"))
    pb = (FIXTURES / "traces.otlp.pb").read_bytes()
    a = json_to_canonical(schema, TRACE_T, j, [], "$")
    c = to_canonical(schema, TRACE_T, decode_message(schema, TRACE_T, pb))
    d = diff(a, c)
    check("入库夹具 A≡C（json 与 protobuf 两份序列化等价）", not d, "; ".join(d[:3]))
    mj = json.loads((FIXTURES / "input" / "metrics.otlp.json").read_text(encoding="utf-8"))
    mpb = (FIXTURES / "metrics.otlp.pb").read_bytes()
    dm = diff(json_to_canonical(schema, METRIC_T, mj, [], "$"),
              to_canonical(schema, METRIC_T, decode_message(schema, METRIC_T, mpb)))
    check("metrics 夹具 A≡C（packed bucket_counts/explicit_bounds 也读得出）", not dm,
          "; ".join(dm[:3]))
    # 反向自证：改掉一个值，等价必须破——不然上面两条是空转
    broken = json.loads(json.dumps(mj))
    broken["resource_metrics"][0]["scope_metrics"][0]["metrics"][0]["histogram"]["data_points"][0][
        "count"] = 4
    check("反向自证：篡改 count 必须破等价",
          bool(diff(json_to_canonical(schema, METRIC_T, broken, [], "$"),
                    to_canonical(schema, METRIC_T, decode_message(schema, METRIC_T, mpb)))),
          "改了数还判等价 ⇒ 断言空转")


def main() -> int:
    ap = argparse.ArgumentParser(description="otlp_proto_schema 回归测试")
    ap.add_argument("--proto-jar", default=os.path.expanduser(
        "~/.m2/repository/io/opentelemetry/proto/opentelemetry-proto/"
        "1.5.0-alpha/opentelemetry-proto-1.5.0-alpha.jar"))
    args = ap.parse_args()
    jar = Path(args.proto_jar)
    if not jar.exists():
        print("SKIP-NOT-PASS: 找不到官方 .proto 所在 jar（%s）⇒ 本轮未跑验，不算通过" % jar)
        return 2
    schema = load_schema_from_jar(jar)
    for fn in (test_schema_field_numbers, test_wire_decode, test_truncation_is_not_silent,
               test_json_normalization, test_fixture_equivalence):
        try:
            fn(schema)
        except Exception as exc:      # 异常也算失败，不能悄悄溜过去
            FAILS.append("%s 抛异常 %s: %s" % (fn.__name__, type(exc).__name__, str(exc)[:120]))
            print("FAIL %s 抛异常 %s: %s" % (fn.__name__, type(exc).__name__, str(exc)[:120]))
    print("\n%s（通过 %d 项，失败 %d 项）"
          % ("OK  otlp_proto_schema 回归成立" if not FAILS else "FAILED", PASSED, len(FAILS)))
    return 0 if not FAILS else 1


if __name__ == "__main__":
    sys.exit(main())
