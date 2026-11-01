#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""平台 json 入口的**键名方言**实测（PRO-11 的改造前基线）。

为什么单独量这个：详设 79 §7-1 要 protobuf 接收器与 json 入口**共用同一份归一模型**，
而"同一份"能不能成立，取决于 json 入口今天到底按什么键名收。读 HEAD 的 DTO 已知它是
`@JsonProperty("resourceSpans")` 这类 **lowerCamelCase** 绑定 + `@JsonIgnoreProperties(ignoreUnknown=true)`
+ 没有全局 naming strategy ⇒ 推论是"OTLP 规范的 proto 原名（snake_case）会被**静默丢掉**，
还回 200"。推论必须变成数字，因为：一旦成立，它就是 I-4 最坏的一种失真（表面成功、里面全空），
而且直接决定"直投 json"这条路能不能给任何 snake_case 生产者用。

三方交叉（都来自实测，不靠单一实现）：
* 平台侧：`git show HEAD:.../OtlpTracePayload.java` 与 `OtlpMetricPayload.java` 的 @JsonProperty 全是 camelCase；
* Collector 侧：它的 json 出口实测发 lowerCamelCase + **枚举编号** + **int64 十进制字符串**（79 §7 第 7 条）；
* 上游 Python 侧：`openjiuwen/extensions/observability/otlp_codec.py` 用
  `MessageToDict(..., use_integers_for_enums=True)` 再把 `traceId/spanId/parentSpanId` 从 base64 改写成 hex
  ⇒ 上游为了能被 json 入口收下，做的正是这两件事。

安全边界：投递用的 `service.name` 是**未登记**的探针名 ⇒ 按不变式 I-1 落 `UNKNOWN`，不挂在载体系统上，
不参与任何签收；行数增量用 H2 只读 SQL 核（栈在跑也能查，AUTO_SERVER=TRUE）。
正控制（camelCase 那一份）会真的写几行进库，所以要显式 `--allow-write`；不给就不跑正控制并如实标"未测"。

用法：
  python -X utf8 test/observability/otlp_json_naming_probe.py                 # 只投 snake_case（不写正控制）
  python -X utf8 test/observability/otlp_json_naming_probe.py --allow-write   # 加 camelCase 正控制
退出码：0 = 得到预期差分（snake 零入库、camel 有入库）；1 = 与预期不符（要么两种都进了、要么都没进）；2 = 环境不满足。
"""

from __future__ import annotations


import argparse
import json
import os
import re
import subprocess
import sys
import time
import urllib.error
import urllib.request
from pathlib import Path

REPO = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(REPO / "test" / "observability"))
from ingest_token_support import resolve_ingest_token, IngestTokenError  # noqa: E402
from otlp_proto_schema import load_schema_from_jar   # noqa: E402

PROBE_SERVICE = "probe-unregistered-json-naming"
TRACE_T = "opentelemetry.proto.collector.trace.v1.ExportTraceServiceRequest"
FIXTURE = REPO / "test" / "observability" / "fixtures" / "otlp-dual"


def read_bearer(path: Path) -> str:
    # 10-22 token 收口：统一走公共读取；保留参数但只允许共享权威路径
    try:
        return resolve_ingest_token(REPO, token_file=path)
    except IngestTokenError as exc:
        raise SystemExit("ERR: 取不到 bearer（%s），不落明文" % exc.code)


def to_camel(name: str) -> str:
    parts = name.split("_")
    return parts[0] + "".join(p[:1].upper() + p[1:] for p in parts[1:])


ENUM_SCALARS = ("string", "bytes", "bool", "int64", "uint64", "fixed64",
                "fixed32", "double", "uint32", "sint64", "int32", "sint32")


def rename_keys(schema, type_full: str, node):
    """按官方 .proto 生成"平台真收的那种方言"：键名 snake→camel，**枚举名换成编号**。
    两件事都必须做：10-16 实测只换键名会得 **HTTP 400**，因为平台 DTO 里
    `kind`/`status.code` 是 `int`（`OtlpTracePayload.Span`），而 OTLP 规范允许 json 写枚举名 ——
    上游 `MessageToDict(..., use_integers_for_enums=True)` 与 Collector 出口都发编号，正是为此。
    """
    if isinstance(node, list):
        return [rename_keys(schema, type_full, x) for x in node]
    if not isinstance(node, dict):
        return node
    fields = schema.fields(type_full)
    out = {}
    for key, value in node.items():
        declared = fields[key][1]
        out_key = to_camel(key)
        if declared in ENUM_SCALARS or declared == "__map_entry__":
            out[out_key] = value
            continue
        resolved = schema.qualify(type_full, declared)
        if resolved in schema.enums:
            out[out_key] = schema.number_of_enum(resolved, value) if isinstance(value, str) else value
        else:
            out[out_key] = rename_keys(schema, resolved, value)
    return out


def probe_payload() -> dict:
    payload = json.loads((FIXTURE / "input" / "traces.otlp.json").read_text(encoding="utf-8"))
    stamp = time.strftime("%H%M%S", time.gmtime())
    session = "%s-%s" % (PROBE_SERVICE, stamp)
    for rs in payload["resource_spans"]:
        rs["resource"]["attributes"] = [{"key": "service.name",
                                        "value": {"string_value": PROBE_SERVICE}}]
    for rs in payload["resource_spans"]:
        for ss in rs["scope_spans"]:
            for span in ss["spans"]:
                span["attributes"] = [a for a in span.get("attributes", [])
                                      if a["key"] != "session.id"]
                span["attributes"].append({"key": "session.id",
                                           "value": {"string_value": session}})
                span["name"] = "probe.naming.%s" % span["name"]
    payload["__probe_session__"] = session      # 只在内存里带着，不投出去
    return payload


def post(base: str, bearer: str, payload: dict) -> tuple[int, str]:
    body = json.dumps({k: v for k, v in payload.items() if not k.startswith("__probe")},
                      ensure_ascii=False).encode("utf-8")
    req = urllib.request.Request("%s/v1/traces" % base, data=body, method="POST",
                                 headers={"Content-Type": "application/json",
                                          "Authorization": "Bearer " + bearer})
    try:
        with urllib.request.urlopen(req, timeout=25) as resp:
            return resp.status, resp.read().decode("utf-8", "replace")[:200]
    except urllib.error.HTTPError as exc:
        return exc.code, exc.read().decode("utf-8", "replace")[:200]


def h2_count(sql: str, db: str) -> tuple[int | None, str]:
    jars = sorted(glob_jars())
    if not jars:
        return None, "本地 m2 没有 h2 jar"
    url = "jdbc:h2:file:%s;MODE=MySQL;DATABASE_TO_LOWER=TRUE;AUTO_SERVER=TRUE" % db
    proc = subprocess.run(["java", "-cp", jars[-1].replace("\\", "/"), "org.h2.tools.Shell",
                           "-url", url, "-user", "sa", "-sql", sql],
                          capture_output=True, text=True, timeout=240)
    if proc.returncode != 0:
        return None, (proc.stdout + proc.stderr)[-200:]
    rows, header = [], False
    for line in proc.stdout.splitlines():
        s = line.strip()
        if not s:
            continue
        if s.startswith("("):
            break
        if not header:
            header = True
            continue
        rows.append(s)
    return (int(rows[0]) if rows else None), ""


def glob_jars() -> list[str]:
    from pathlib import Path as P
    home = P(os.environ.get("USERPROFILE", str(P.home())))
    return [str(x) for x in sorted((home / ".m2/repository/com/h2database/h2").glob("*/h2-*.jar"))]


def main() -> int:
    ap = argparse.ArgumentParser(description="平台 json 入口键名方言实测")
    ap.add_argument("--base", default="http://127.0.0.1:9090")
    ap.add_argument("--bearer-file",
                    default=str(REPO / "observability/backend/data/obs-ingest-token.txt"))
    ap.add_argument("--h2-db", default=str(REPO / "observability/backend/data/observability"))
    ap.add_argument("--proto-jar", default=os.path.expanduser(
        "~/.m2/repository/io/opentelemetry/proto/opentelemetry-proto/1.5.0-alpha/opentelemetry-proto-1.5.0-alpha.jar"))
    ap.add_argument("--allow-write", action="store_true", help="允许跑 camelCase 正控制（会写几行进库）")
    ap.add_argument("--json-out", default=str(REPO / "tmp/debug/json-naming-probe.json"))
    args = ap.parse_args()

    if not Path(args.proto_jar).exists():
        print("ERR: 没有官方 .proto 的 jar，键名换不了 ⇒ 未跑验")
        return 2
    db_path = args.h2_db.replace("\\", "/")
    probe = probe_payload()
    session = probe.pop("__probe_session__")
    schema = load_schema_from_jar(args.proto_jar)
    bearer = read_bearer(Path(args.bearer_file))

    base_rows, err = h2_count("SELECT COUNT(*) FROM spans WHERE service_name='%s'" % PROBE_SERVICE,
                              db_path)
    if base_rows is None:
        print("ERR: H2 只读查询失败：%s ⇒ 未跑验" % err)
        return 2
    print("基线：探针 service 现有 span 行数 = %d（session=%s）" % (base_rows, session))

    def to_camel_only(node):
        """只换键名、枚举仍写名 —— 10-16 实测这一格直接 400，留着当第三形态对照。"""
        if isinstance(node, list):
            return [to_camel_only(x) for x in node]
        if not isinstance(node, dict):
            return node
        return {to_camel(k): to_camel_only(v) for k, v in node.items()}

    report = {"probe_session": session, "probe_service": PROBE_SERVICE,
              "baseline_rows": base_rows, "cases": []}
    forms = [("snake_case + 枚举名（OTLP 规范的 proto 原名写法）", probe),
             ("camelCase + 枚举名（只换键名）", to_camel_only(json.loads(json.dumps(probe)))),
             ("camelCase + 枚举编号（Collector 出口与上游编码器的实际方言）",
              rename_keys(schema, TRACE_T, json.loads(json.dumps(probe))))]
    for label, payload in forms:
        if label.startswith("camelCase + 枚举编号") and not args.allow_write:
            report["cases"].append({"形态": label, "跳过": "入库正控制需要 --allow-write"})
            print("\n>> %s：跳过（要 --allow-write）⇒ 这一侧本轮未测" % label)
            continue
        code, body = post(args.base, bearer, payload)
        time.sleep(2.0)
        after, err2 = h2_count("SELECT COUNT(*) FROM spans WHERE service_name='%s'" % PROBE_SERVICE,
                               db_path)
        span_named, err3 = h2_count(
            "SELECT COUNT(*) FROM spans WHERE operation_name LIKE 'probe.naming.%%'", db_path)
        case = {"形态": label, "http": code, "响应": body.strip()[:160],
                "探针 service 行数": after, "增量": None if after is None else after - base_rows,
                "按 operation_name 数到的行数": span_named, "err": (err2 + err3)[:160]}
        report["cases"].append(case)
        base_rows = after if after is not None else base_rows
        print("\n>> %s\n   HTTP %s ｜ 响应 %s\n   探针 service 行数 %s（增量 %s）｜ 按 span 名数到 %s"
              % (label, code, case["响应"], case["探针 service 行数"], case["增量"],
                 case["按 operation_name 数到的行数"]))
        if case["err"]:
            print("   查询错误：%s" % case["err"])

    Path(args.json_out).write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")
    snake = next((c for c in report["cases"]
                  if c["形态"].startswith("snake_case") and "跳过" not in c), {})
    camel_c = next((c for c in report["cases"]
                    if c["形态"].startswith("camelCase + 枚举编号") and "跳过" not in c), None)
    verdict = ""
    if snake.get("http") == 200 and (snake.get("增量") or 0) == 0:
        verdict = "snake_case 回 200 但**一行都没进** ⇒ 静默丢弃成立（I-4 最坏形状；只有看 `parsed` 才看得出来）"
        if camel_c is None:
            print("\n判定：%s\n      但入库正控制未跑 ⇒ 本轮只算**半案**（退出码 3）："
                  "还差「camelCase+枚举编号 能进库」这一半，别把结论说成全案" % verdict)
            Path(args.json_out).write_text(
                json.dumps(dict(report, verdict=verdict, complete=False),
                           ensure_ascii=False, indent=2), encoding="utf-8")
            return 3
        ok = (camel_c.get("增量") or 0) > 0
        verdict += "；camelCase+枚举编号 增量 %s 行 ⇒ %s" % (
            camel_c.get("增量"), "正控制成立，差分闭合" if ok else "正控制也没进 ⇒ 得先怀疑探针自己")
    else:
        ok = False
        verdict = "与预期不符：见上面的数（要么两种都进了，要么都没进，要么 http 不是 200）"
    print("\n判定：%s%s" % (verdict, "" if camel_c else "（正控制未跑，camelCase 那一侧本轮未测）"))
    print("报告：%s" % args.json_out)
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())