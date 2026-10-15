#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""OTLP/.proto 模式表解析 + protobuf wire 解码（阶段③ 双编码等价取证用）。

为什么手写而不是用现成库：本机离线，Python 侧既没有 `protobuf` 也没有
`opentelemetry-proto`（实测 `ModuleNotFoundError: No module named 'google'`），而阶段③
开工前必须先量清"protobuf 里每个字段到底是什么形状"（详设 79 §13-P-39 的坑二）。

两条纪律写死在这里：
* **字段号不靠记忆**：模式表从 m2 里 `opentelemetry-proto` jar 自带的官方 `.proto` 文本解析
  （实测 1.5.0-alpha 的 jar 内含 10 份 .proto）。凭印象写字段号就是猜 —— 实测教训：
  `Status` 的字段是 `message = 2 / code = 3`，而不是常见的 `1 / 2`；猜错会得到
  "两边错得一样"的假等价（方案 §5 差分断言明确防的就是这个）。
* **编解码来自不同实现**：protobuf 字节由 otelcol-contrib（Go 规范实现）产出，本模块只读不写。

对外三个函数：load_schema_from_jar / decode_message / to_otlp_json。
"""

from __future__ import annotations

import base64
import re
import struct
import zipfile
from pathlib import Path

_COMMENT = re.compile(r"//[^\n]*|/\*.*?\*/")
_PACKAGE = re.compile(r"^\s*package\s+([\w.]+)\s*;", re.M)
_MESSAGE_HEAD = re.compile(r"\bmessage\s+([A-Za-z_]\w*)\s*\{")
_ENUM_HEAD = re.compile(r"\benum\s+([A-Za-z_]\w*)\s*\{")
_ONEOF_HEAD = re.compile(r"\boneof\s+([A-Za-z_]\w*)\s*\{")
_FIELD = re.compile(
    r"(?:(?P<label>repeated|optional|required)\s+)?"
    r"(?:map<(?P<mapk>[^,>]+),\s*(?P<mapv>[^>]+)>|(?P<type>[.\w]+))\s+"
    r"(?P<name>[A-Za-z_]\w*)\s*=\s*(?P<number>\d+)\s*(?:\[[^\]]*\])?\s*;")
_ENUM_VALUE = re.compile(r"(?P<name>[A-Za-z_]\w*)\s*=\s*(-?\d+)\s*;")
_SERVICE_BLOCK = re.compile(r"\bservice\s+[A-Za-z_]\w*\s*\{[^{}]*(?:\{[^{}]*\}[^{}]*)*\}")
_OPTION_LINE = re.compile(r"^\s*option\s+[^;]+;", re.M)

# 标量类型 -> wire type（0 varint / 1 定长 8 / 2 长度前缀 / 5 定长 4）
SCALAR_WIRE = {
    "double": 1, "fixed64": 1, "sfixed64": 1,
    "float": 5, "fixed32": 5, "sfixed32": 5,
    "int32": 0, "int64": 0, "uint32": 0, "uint64": 0, "sint32": 0, "sint64": 0,
    "bool": 0, "string": 2, "bytes": 2,
}
PACKABLE = {"double", "fixed64", "sfixed64", "float", "fixed32", "sfixed32",
            "int32", "int64", "uint32", "uint64", "sint32", "sint64", "bool", "enum"}


def _strip_comments(text: str) -> str:
    return _COMMENT.sub(" ", text)


def _match_brace(text: str, open_idx: int) -> int:
    """返回与 text[open_idx]=='{' 配对的 '}' 下标。"""
    depth = 0
    for i in range(open_idx, len(text)):
        if text[i] == "{":
            depth += 1
        elif text[i] == "}":
            depth -= 1
            if depth == 0:
                return i
    raise ValueError("花括号不配对")


class Schema:
    def __init__(self) -> None:
        # 消息全名 -> {字段名: (字段号, 类型名, label)}
        self.messages: dict[str, dict[str, tuple[int, str, str]]] = {}
        # 枚举全名 -> {编号: 值名}
        self.enums: dict[str, dict[int, str]] = {}
        self._by_simple: dict[str, list[str]] = {}

    # ---------------------------------------------------------- 解析

    def add_proto(self, text: str) -> None:
        text = _OPTION_LINE.sub(" ", _strip_comments(text))
        text = _SERVICE_BLOCK.sub(" ", text)
        package = ""
        pm = _PACKAGE.search(text)
        if pm:
            package = pm.group(1)
        # 文件作用域的 enum（SpanKind / StatusCode / AggregationTemporality / SeverityNumber）
        # 与 message 里的字段是同一层证据，先登记再解析 message，否则枚举名解不出来。
        self._parse_enums(text, package)
        self._parse_messages(text, package)

    def _parse_messages(self, text: str, scope: str) -> None:
        for m in list(_MESSAGE_HEAD.finditer(text)):
            # 只处理"本层"的消息：嵌套 message 在递归里登记，这里靠深度过滤
            open_idx = m.end() - 1
            close_idx = _match_brace(text, open_idx)
            head_start = m.start()
            if self._nested_in(text[:head_start]) > 0:
                continue
            full = f"{scope}.{m.group(1)}" if scope else m.group(1)
            body = text[open_idx + 1:close_idx]
            self.messages.setdefault(full, {})
            self._parse_messages(body, full)
            self._parse_enums(body, full)
            own_body = self._drop_nested_blocks(body)
            for f in _FIELD.finditer(own_body):
                if f.group("mapk"):
                    self.messages[full][f.group("name")] = (
                        int(f.group("number")), "__map_entry__", "repeated")
                    continue
                self.messages[full][f.group("name")] = (
                    int(f.group("number")), f.group("type"), f.group("label") or "")

    def _parse_enums(self, body: str, scope: str) -> None:
        for m in _ENUM_HEAD.finditer(body):
            if self._nested_in(body[:m.start()]) > 0:
                continue
            open_idx = m.end() - 1
            close_idx = _match_brace(body, open_idx)
            full = f"{scope}.{m.group(1)}"
            values = {}
            for v in _ENUM_VALUE.finditer(body[open_idx + 1:close_idx]):
                values[int(v.group(2) if v.group(2) else v.group("number"))] = v.group("name")
            self.enums.setdefault(full, values)

    @staticmethod
    def _drop_nested_blocks(body: str) -> str:
        out = []
        i = 0
        pattern = re.compile(r"\b(?:message|enum)\s+[A-Za-z_]\w*\s*\{|\boneof\s+[A-Za-z_]\w*\s*\{")
        while i < len(body):
            m = pattern.search(body, i)
            if not m:
                out.append(body[i:])
                break
            out.append(body[i:m.start()])
            close = _match_brace(body, m.end() - 1)
            if m.group(0).startswith("oneof"):
                # oneof 里的字段仍是普通字段，保留其内部文本
                out.append(body[m.end():close])
            i = close + 1
        return "".join(out)

    @staticmethod
    def _nested_in(prefix: str) -> int:
        return prefix.count("{") - prefix.count("}")

    def finalize(self) -> "Schema":
        for full in list(self.messages) + list(self.enums):
            self._by_simple.setdefault(full.split(".")[-1], []).append(full)
        return self

    # ---------------------------------------------------------- 查询

    def qualify(self, scope: str, type_name: str) -> str:
        if type_name in self.messages or type_name in self.enums:
            return type_name
        cur = scope
        while cur:
            cand = cur + "." + type_name
            if cand in self.messages or cand in self.enums:
                return cand
            cur = cur.rsplit(".", 1)[0] if "." in cur else ""
        hits = self._by_simple.get(type_name, [])
        if len(hits) == 1:
            return hits[0]
        raise KeyError("类型 %s 在 %s 下无法唯一解析（候选 %s）" % (type_name, scope, hits))

    def enum_name(self, enum_full: str, number: int) -> str:
        return self.enums.get(enum_full, {}).get(number, "UNKNOWN_%d" % number)

    def number_of_enum(self, enum_full: str, name: str) -> int:
        for num, val in self.enums.get(enum_full, {}).items():
            if val == name:
                return num
        raise KeyError("枚举 %s 没有值名 %s" % (enum_full, name))

    def fields(self, type_full: str) -> dict[str, tuple[int, str, str]]:
        return self.messages[type_full]


_DEFAULT_MEMBERS = (
    "opentelemetry/proto/common/v1/common.proto",
    "opentelemetry/proto/resource/v1/resource.proto",
    "opentelemetry/proto/trace/v1/trace.proto",
    "opentelemetry/proto/logs/v1/logs.proto",
    "opentelemetry/proto/metrics/v1/metrics.proto",
    "opentelemetry/proto/collector/trace/v1/trace_service.proto",
    "opentelemetry/proto/collector/logs/v1/logs_service.proto",
    "opentelemetry/proto/collector/metrics/v1/metrics_service.proto",
)


def load_schema_from_jar(jar_path: str | Path, members=_DEFAULT_MEMBERS) -> Schema:
    schema = Schema()
    with zipfile.ZipFile(str(jar_path)) as zf:
        for member in members:
            schema.add_proto(zf.read(member).decode("utf-8"))
    return schema.finalize()


# ---------------------------------------------------------------- wire 解码


def _read_varint(buf: bytes, pos: int) -> tuple[int, int]:
    result = shift = 0
    while True:
        b = buf[pos]
        pos += 1
        result |= (b & 0x7F) << shift
        if not b & 0x80:
            return result, pos
        shift += 7
        if shift > 63:
            raise ValueError("varint 超过 64 位，报文判为损坏")


def _decode_scalar(raw: bytes, typ: str):
    if typ == "string":
        return raw.decode("utf-8")
    if typ == "bytes":
        return raw.hex()
    raise ValueError("%s 不是长度前缀类型" % typ)


def _read_len_delimited(buf: bytes, pos: int) -> tuple[bytes, int]:
    """长度前缀区必须完整落在报文内。Python 切片会**静默截断**，
    那会让"半条 span"看着像正常数据 —— PRO-06 要求半写与静默丢弃都判失败。"""
    ln, pos = _read_varint(buf, pos)
    if pos + ln > len(buf):
        raise ValueError("报文截断：声明长度 %d，剩余只有 %d 字节" % (ln, len(buf) - pos))
    return buf[pos:pos + ln], pos + ln


def _read_one(buf: bytes, pos: int, typ: str, wire: int):
    """返回 (值, 新位置)。typ 为标量名、'enum' 或消息全名。"""
    if typ == "message":
        if wire != 2:
            raise ValueError("消息字段期望 wire 2，实得 %d" % wire)
        body, pos = _read_len_delimited(buf, pos)
        return ("__msg__", body), pos
    if wire == 2 and typ in PACKABLE:          # packed 区
        body, pos = _read_len_delimited(buf, pos)
        values = []
        inner = 0
        while inner < len(body):
            v, inner = _read_wire_scalar(body, inner, typ, SCALAR_WIRE[typ])
            values.append(v)
        if inner != len(body):
            raise ValueError("packed 区未被整除读完，报文判为损坏")
        return ("__packed__", values), pos
    if typ in ("string", "bytes"):
        if wire != 2:
            raise ValueError("%s 期望 wire 2，实得 %d" % (typ, wire))
        chunk, pos = _read_len_delimited(buf, pos)
        return _decode_scalar(chunk, typ), pos
    return _read_wire_scalar(buf, pos, typ, wire)


def _read_wire_scalar(buf: bytes, pos: int, typ: str, wire: int):
    if wire == 0:
        raw, pos = _read_varint(buf, pos)
        if typ == "bool":
            return bool(raw), pos
        if typ in ("int32", "int64") and raw >= 1 << 63:
            raw -= 1 << 64
        return raw, pos
    if wire == 1:
        chunk = buf[pos:pos + 8]
        pos += 8
        if typ in ("fixed64", "sfixed64"):
            return int.from_bytes(chunk, "little"), pos
        return struct.unpack("<d", chunk)[0], pos
    if wire == 5:
        chunk = buf[pos:pos + 4]
        pos += 4
        if typ in ("fixed32", "sfixed32"):
            return int.from_bytes(chunk, "little"), pos
        return struct.unpack("<f", chunk)[0], pos
    raise ValueError("不支持的 wire type %d（groups 已废弃，出现即拒绝）" % wire)


def decode_message(schema: Schema, type_full: str, buf: bytes) -> dict:
    """解码为规范化 dict：bytes->小写 hex；枚举->整数；子消息->递归 dict。

    未知字段与 packed 列表都如实保留，供 PRO-07（fail-closed）与 PRO-06（损坏报文）取证。
    """
    if type_full not in schema.messages:
        raise KeyError("模式里没有 %s" % type_full)
    by_number = {num: (name, typ, label)
                 for name, (num, typ, label) in schema.messages[type_full].items()}
    out: dict = {}
    pos = 0
    n = len(buf)
    while pos < n:
        key, pos = _read_varint(buf, pos)
        number, wire = key >> 3, key & 7
        if number == 0:
            raise ValueError("字段号 0 非法")
        if wire in (3, 4):
            raise ValueError("OTLP 不使用 group；出现即视为报文异常")
        spec = by_number.get(number)
        if spec is None:
            start = pos
            pos = _skip(buf, pos, wire)
            out.setdefault("__unknown__", []).append(
                {"number": number, "wire": wire, "hex": buf[start:pos].hex() if wire == 2 else None})
            continue
        name, declared, label = spec
        if declared in SCALAR_WIRE:
            value, pos = _read_one(buf, pos, declared, wire)
            if isinstance(value, tuple) and value[0] == "__packed__":
                _append(out, name, value[1], label)
                continue
            if isinstance(value, tuple):
                raise ValueError("解码内部错误")
        elif declared == "__map_entry__":
            entry, pos = _read_len_delimited(buf, pos)
            out[name] = {"__raw_entry_hex__": entry.hex()}
            continue
        else:
            resolved = schema.qualify(type_full, declared)
            if resolved in schema.enums:
                raw, pos = _read_varint(buf, pos)
                value = {"__enum__": raw, "__enum_type__": resolved,
                         "__enum_name__": schema.enum_name(resolved, raw)}
            else:
                body, pos = _read_len_delimited(buf, pos)
                value = decode_message(schema, resolved, body)
        _append(out, name, value, label)
    return out


def _append(out: dict, name: str, value, label: str) -> None:
    if label != "repeated":
        out[name] = value
        return
    if isinstance(value, list):
        out.setdefault(name, []).extend(value)
    else:
        out.setdefault(name, []).append(value)


def _skip(buf: bytes, pos: int, wire: int) -> int:
    if wire == 0:
        return _read_varint(buf, pos)[1]
    if wire == 1:
        if pos + 8 > len(buf):
            raise ValueError("报文截断：定长 8 字节区不足")
        return pos + 8
    if wire == 5:
        if pos + 4 > len(buf):
            raise ValueError("报文截断：定长 4 字节区不足")
        return pos + 4
    if wire == 2:
        chunk, pos = _read_len_delimited(buf, pos)
        return pos + len(chunk)
    raise ValueError("无法跳 wire %d" % wire)


# ---------------------------------------------------------------- 与 OTLP/JSON 对齐

def to_canonical(schema: Schema, type_full: str, decoded: dict) -> dict:
    """把 decode_message 的结果整理成"与 OTLP/JSON 同形"的纯值结构：
    枚举换成编号、bytes 保持 hex、每一层都按 proto3 规矩丢掉默认值
    （否则会留下"json 侧丢了、wire 侧还挂着空消息"的假差异）。
    """
    fields = schema.fields(type_full)
    out = {}
    for name, value in decoded.items():
        if name == "__unknown__":
            out[name] = value
            continue
        number, declared, label = fields[name]
        if declared in SCALAR_WIRE or declared == "__map_entry__":
            out[name] = _canon_scalar(value)
            continue
        resolved = schema.qualify(type_full, declared)
        if resolved in schema.enums:
            out[name] = _canon_enum(value, label)
            continue
        out[name] = _canon_msg(value, resolved, schema, label)
    return drop_defaults(schema, type_full, out)


def _canon_scalar(value):
    if isinstance(value, tuple):
        return list(value[1]) if value[0] == "__packed__" else value
    if isinstance(value, list):
        return [_canon_scalar(v) for v in value]
    return value


def _canon_enum(value, label: str):
    """规范空间里枚举一律取**编号**（wire 上的真相）；枚举名留给"表示差异"表去记。"""
    if label == "repeated" and isinstance(value, list):
        return [_canon_enum(v, "") for v in value]
    if isinstance(value, dict) and "__enum__" in value:
        return int(value["__enum__"])
    return value


def _canon_msg(value, type_full: str, schema: Schema, label: str):
    if label == "repeated" and isinstance(value, list):
        return [to_canonical(schema, type_full, v) for v in value]
    return to_canonical(schema, type_full, value)


def camel_to_snake(name: str) -> str:
    # 大写首字母也要能归（"Key" 不能变成 "_key"）：10-16 的回归测试抓到过这个形状
    return re.sub(r"([A-Z])", r"_\1", name).lower().lstrip("_")


def json_to_canonical(schema: Schema, type_full: str, node, notes: list | None = None,
                      path: str = "") -> dict:
    """把 OTLP/JSON 转成与 to_canonical 同一套值形状：
    枚举名原样、uint64 字符串转整数、bytes 按字段种类转 hex、缺省字段与 proto3 的
    "默认不上线"对齐。

    字段名两种写法都收（实测：Collector 的 json **入口**收 proto 原名 snake_case，
    而它的 json **出口**发 lowerCamelCase —— 归一时必须记账，别把大小写差异咽下去）。
    """
    if not isinstance(node, dict):
        return node
    fields = schema.fields(type_full)
    out = {}
    for key, value in node.items():
        used = key
        if key not in fields:
            alt = camel_to_snake(key)
            if alt in fields:
                used = alt
                if notes is not None:
                    notes.append({"path": "%s.%s" % (path, key), "json 写法": key,
                                  "proto 原名": alt})
            else:
                out["__json_only__" + key] = value
                continue
        number, declared, label = fields[used]
        out[used] = _json_value(schema, type_full, declared, label, value, used, notes,
                                "%s.%s" % (path, used))
    return drop_defaults(schema, type_full, out)


def _json_value(schema: Schema, scope: str, declared: str, label: str, value, name: str = "",
                notes: list | None = None, path: str = ""):
    if label == "repeated" and isinstance(value, list):
        return [_json_value(schema, scope, declared, "", v, name, notes,
                            "%s[%d]" % (path, i)) for i, v in enumerate(value)]
    if declared in SCALAR_WIRE:
        if declared == "bytes":
            return _json_bytes_to_hex(value, name)
        if declared in ("fixed64", "sfixed64", "uint64", "int64", "fixed32", "uint32", "int32"):
            return int(value) if isinstance(value, str) else value
        return value
    if declared == "__map_entry__":
        return value
    resolved = schema.qualify(scope, declared)
    if resolved in schema.enums:
        # OTLP/JSON 规范允许"枚举名"， Collector 的 json 出口实测发"编号"（见探针的分类表），
        # 我方 Python SDK 也发名 —— 两种都得收，统一归到编号。
        if isinstance(value, str):
            return schema.number_of_enum(resolved, value)
        return value
    if isinstance(value, dict):
        return json_to_canonical(schema, resolved, value, notes, "%s.%s" % (path, name))
    return value


# OTLP/JSON 对 bytes 有**两套写法**（本表就是要把它钉成代码，别留给下一位猜）：
# 链路 id 类字段按 OTLP 规范用"32/16 位小写 hex"，其它 bytes 按 proto3 JSON 规范用 base64。
# 哪套是真的，由探针里"A 输入 json vs B Collector 出的 json"这条差分当场判定 —— 写错会红。
HEX_ID_FIELDS = {"trace_id", "span_id", "parent_span_id", "trace_id_bytes"}


def _json_bytes_to_hex(value, name: str):
    if isinstance(value, (bytes, bytearray)):
        return value.hex()
    text = value or ""
    if name in HEX_ID_FIELDS:
        if re.fullmatch(r"[0-9a-fA-F]*", text):
            return text.lower()
        return "__bad_hex__:%s" % text
    try:
        return base64.b64decode(text + "=" * (-len(text) % 4), validate=True).hex()
    except Exception:
        if re.fullmatch(r"[0-9a-fA-F]*", text) and len(text) % 2 == 0:
            return text.lower()           # 上游给了 hex 就按 hex 收，同时留着让 A/B 差分去判
        return "__bad_base64__:%s" % text


def drop_defaults(schema: Schema, type_full: str, node: dict) -> dict:
    """proto3：与默认值相同的字段不上线。json 侧显式写了默认值时要一并丢掉，
    否则两侧"看着不一样但其实等价"。"""
    fields = schema.fields(type_full)
    out = {}
    for key, value in node.items():
        if key.startswith("__") :
            out[key] = value
            continue
        declared = fields[key][1]
        if _is_default(schema, type_full, declared, value):
            continue
        out[key] = value
    return out


def _is_default(schema: Schema, scope: str, declared: str, value) -> bool:
    if declared in ("string", "bytes"):
        return value == ""
    if declared == "bool":
        return value is False
    if declared in SCALAR_WIRE:
        return value == 0
    if declared == "__map_entry__":
        return not value
    resolved = schema.qualify(scope, declared)
    if resolved in schema.enums:
        return value in (0, schema.enum_name(resolved, 0))
    if isinstance(value, dict):
        return not drop_defaults(schema, resolved, value)
    return not value


def diff(a, b, path="") -> list[str]:
    """两侧差异，逐项带路径 —— 阶段③ 契约测试的断言形状就是它。"""
    out = []
    if isinstance(a, dict) and isinstance(b, dict):
        for key in sorted(set(a) | set(b)):
            if key.startswith("__json_only__"):
                out.append("%s 模式里没有这一格：%s=%r"
                           % (path, key[len("__json_only__"):], a.get(key)))
                continue
            out += diff(a.get(key, "<缺>"), b.get(key, "<缺>"), "%s.%s" % (path, key))
        return out
    if isinstance(a, list) and isinstance(b, list):
        if len(a) != len(b):
            return ["%s 列表长度 %d != %d" % (path, len(a), len(b))]
        for i, (x, y) in enumerate(zip(a, b)):
            out += diff(x, y, "%s[%d]" % (path, i))
        return out
    if a != b:
        out.append("%s json=%r protobuf=%r" % (path, a, b))
    return out
