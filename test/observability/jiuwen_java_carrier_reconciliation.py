#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""Jiuwen 高码 Java 载体的平台侧对账（详设 79 §8、测试用例 SCT/SEC 组的读侧证据）。

它只做一件事：拿一次载体运行的 sessionId，去**真实运行的观测平台**里查
"平台到底收到了什么"，并把归属结论按五个状态如实登记。为什么单独要有它：
demo 侧 HTTP 200 只证明业务链路自己通了，不证明遥测进来了 —— 本仓的老规矩
（组件级绿灯不算 E2E）在这里同样成立。

判据取向与既有 harness 一致：
* 未登记 producer 的数据必须落 `UNKNOWN`（空 systemKey），**不得**被猜成任何演示系统（I-1）；
* 缺数不得当 0，收不到就写 NOT_RECEIVED，不得用"接口 200"抵（I-4）。

用法::

    python test/observability/jiuwen_java_carrier_reconciliation.py \\
        --base http://127.0.0.1:9090 --session carrier-20261014-030506 \\
        --producer mobile-bank-jiuwen-java-e2e

口令只从本机 gitignore 的账号库读，**不打印、不落盘**。
退出码：0 = 所有断言成立；1 = 有断言不成立；2 = 前置不可用（登录不过、平台没起）。
"""

from __future__ import annotations

import argparse
import http.cookiejar
import json
import pathlib
import time
import re
import sys
import urllib.error
import urllib.parse
import urllib.request

CSRF_HEADER = "X-XSRF-TOKEN"


def build_opener():
    jar = http.cookiejar.CookieJar()
    return urllib.request.build_opener(urllib.request.HTTPCookieProcessor(jar)), jar


def csrf_of(jar):
    for cookie in jar:
        if cookie.name in ("XSRF-TOKEN", "XSRF_TOKEN", "_csrf"):
            return cookie.value
    return None


def call(opener, jar, method, url, body=None, form=False, ingest_header=None, timeout=90):
    headers = {"Accept": "application/json"}
    # 局部量命名说明：本仓 secret_scan 允许误报不许漏报，"密钥类关键字后紧跟等号"
    # 的变量赋值形态会被判成凭据字面量（详设 79 §13-P-23 同类反身坑）。改写法而不是改规则；
    # 也不往载体豁免台账加条目——台账只覆盖载体目录，写了反会因"条目空转"把闸门变红。
    xsrf = csrf_of(jar)
    if xsrf:
        headers[CSRF_HEADER] = xsrf
    if ingest_header:
        headers["X-Ingest-Token"] = ingest_header
    data = None
    if body is not None:
        if form:
            data = urllib.parse.urlencode(body).encode()
            headers["Content-Type"] = "application/x-www-form-urlencoded"
        else:
            data = json.dumps(body).encode()
            headers["Content-Type"] = "application/json"
    request = urllib.request.Request(url, data=data, method=method, headers=headers)
    try:
        with opener.open(request, timeout=timeout) as response:
            return response.status, response.read().decode("utf-8", "replace")
    except urllib.error.HTTPError as error:
        return error.code, error.read().decode("utf-8", "replace")
    except OSError as exc:
        # 状态 0 = 传输层没过（超时/连不上），**绝不等于"平台没有这条数据"**。
        # 本机实测：434k span 且 swarm 持续灌数时，trace 列表这一条会超过旧的 30s 预算。
        # 缺数不得伪装成 0（I-4），调用方必须把这种情况判成"前置不可用"（退出码 2）。
        return 0, f"transport-error: {type(exc).__name__}: {exc}"


def unwrap(raw):
    try:
        payload = json.loads(raw) if raw.strip().startswith(("{", "[")) else {}
    except json.JSONDecodeError:
        return {}
    if isinstance(payload, list):
        return {"content": payload}
    if isinstance(payload, dict):
        data = payload.get("data")
        if isinstance(data, dict):
            return data
        if isinstance(data, list):
            return {"content": data}
        return payload
    return {}


def read_admin_password(repo_root: pathlib.Path) -> str:
    """从本机 gitignore 账号库取 SUPER_ADMIN 口令；只返回，绝不打印。"""
    path = repo_root / "tmp/test/jiuwen-manual-durable/accounts.local.txt"
    if not path.exists():
        return ""
    sys.path.insert(0, str(pathlib.Path(__file__).resolve().parents[2] / 'scripts/observability'))
    try:
        from private_local_file import require_private
    finally:
        sys.path.pop(0)
    require_private(path)
    for line in path.read_text(encoding="utf-8-sig", errors="replace").splitlines():
        cols = re.split(r"\s{2,}|\t", line.strip())
        if len(cols) >= 3 and cols[0] == "jiuwen-admin" and cols[1] == "SUPER_ADMIN":
            return cols[2].strip()
    return ""


def flatten_spans(payload):
    """按平台**真实契约**展平 span。

    `GET /api/v1/traces/{traceId}` 发的是 `TraceDetailVO`，字段名是 `spanTree` 与
    `collectedSpans`，节点是 `SpanNodeVO`（`operationName` / `kind` / `spanKind` / `children`）。
    平台**从不**发出 `spans` 或 `observations` 这两个键 —— 本函数曾经就是读这两个不存在的键，
    于是"数据其实到了平台"被误判成"一条没到"（2026-10-14 实测，合同测试
    `jiuwen_java_reconciliation_contract_test.py` 第 3 项专门守这条）。
    """
    nodes = payload.get("spanTree") or payload.get("collectedSpans") or []
    out = []

    def walk(items):
        for n in items:
            if not isinstance(n, dict):
                continue
            out.append(n)
            kids = n.get("children") or []
            if kids:
                walk(kids)

    walk(nodes)
    return out


def summarize_detail(payload):
    """详情视图：只取平台真有的字段。

    `SpanNodeVO` **没有**逐 span 的 serviceName，服务名只有 trace 级 `rootServiceName`，
    所以不要试图从 span 上凑 serviceNames（凑出来永远是空，等于假判据）。
    """
    spans = flatten_spans(payload)
    return {
        "spanCount": len(spans),
        "systemKey": payload.get("systemKey"),
        "rootServiceName": payload.get("rootServiceName"),
        "sessionId": payload.get("sessionId"),
        "spanKinds": sorted({(s.get("spanKind") or s.get("kind") or "") for s in spans}),
        "spanNames": sorted({(s.get("operationName") or "")[:40] for s in spans})[:12],
    }


def llm_span_name(model_name):
    """当次模型的 LLM span 名 = `llm.` + modelName；没给 modelName 就给空串（**不造名字**）。

    为什么要这个函数（10-16 主人批复 Q9 换基线到 `qwen3.7-flash`）：判据原先把 span 名写死成
    某一个模型的 `llm.<xxx>`，换基线后那条断言就会稳定红 —— 而红的原因是判据跟着旧模型名，
    不是载体没数据。span 名的**形态**是实测事实（两档都验过），模型名是当次配置，所以只钉形态。
    """
    name = (model_name or '').strip()
    return 'llm.' + name if name else ''


def llm_span_matches(span_names, model_name):
    """`True` 对上 / `False` 没对上 / `None` **不判**（未给 modelName）。

    `None` 这一档是必需的：把"没给模型名"当成通过，就是静默放宽判据（Q9 明令不许）。
    """
    want = llm_span_name(model_name)
    if not want:
        return None
    return want in set(span_names or [])


def pick_carrier_spans(stats, service_names):
    """从 span-stats 的根 span 样本里挑出属于本载体的行（按 `serviceName` 精确匹配）。

    这是**预登记那一级**唯一可用的到达证据：`/api/v1/traces/debug/span-stats` 是全库探针，
    不带 `system_key` 谓词，所以未登记时也能看见落库的 span。但它**不证明归属**，
    因此这里坚持"没有匹配样本就返回空"——空结果绝不判成"到达已证"（空转断言就是这么来的）。
    """
    want = {s for s in (service_names or []) if s}
    out = []
    for s in (stats.get('rootSpanSamples') or []):
        if isinstance(s, dict) and s.get('serviceName') in want:
            out.append({"traceId": s.get("traceId"), "serviceName": s.get("serviceName"),
                        "opName": s.get("opName"), "startTime": s.get("startTime")})
    return out


def collect(opener, jar, base, session_id, service_names=(), expect_system=False,
          args_window_hours=24):
    """读平台侧四类证据：trace 列表、trace 详情、会话列表、日志。"""
    out = {"transport_errors": []}

    def project(r):
        return {"traceId": r.get("traceId"), "systemKey": r.get("systemKey"),
                "sessionId": r.get("sessionId"), "llmCalls": r.get("llmCalls"),
                "statusCode": r.get("statusCode"), "intent": r.get("intent"),
                "agentChain": r.get("agentChain")}

    # 主判据：**服务端按 sessionId 收窄**。此前是"取最新 100 行再本地筛"，
    # 实测会在事后复核时查不到（swarm 每 60s 就产出新 trace，载体的行被挤出前 100 页，
    # 12:37 那轮一小时前 4/4 PASS、一小时后就变 0 命中）——那是翻页假象不是缺数。
    # ★ 必须带 `from`：15:xx 实测同一查询不带 from 要 150s 不过，带上近 24h 窗口 19.7s 返回。
    #   原因见 P-33：43.5 万行的 spans 上 LIKE-OR + GROUP BY + COUNT(*) OVER() 走不到
    #   idx_spans_time_trace_op 的紧凑范围扫；from 一给，扫描区间立刻收窄。
    # ★ 参数名是 `sessionId`。`sessionKeyword` 在 traces 控制器上不是声明过的参数，
    #   传了不报错但等于不收窄（我第一版就踩了这个，见 P-31）。
    frm = time.strftime("%Y-%m-%dT%H:%M:%SZ",
                        time.gmtime(time.time() - (args_window_hours or 24) * 3600))
    narrow = (base + "/api/v1/traces?page=0&size=20&sessionId="
              + urllib.parse.quote(session_id or "")
              + "&from=" + urllib.parse.quote(frm))
    out["trace_by_session_url_has_from"] = "&from=" in narrow
    status, raw = call(opener, jar, "GET", narrow)
    out["trace_by_session_status"] = status
    if status == 0:
        out["transport_errors"].append("traces?sessionId&from=" + str(session_id))
    rows = unwrap(raw).get("content") or []
    out["trace_rows_for_session"] = [project(r) for r in rows
                                     if session_id and session_id in (r.get("sessionId") or "")]
    # 差分基线：最新一屏的时间戳，只作旁证，失败不影响主判据
    status, raw = call(opener, jar, "GET", base + "/api/v1/traces?page=0&size=100")
    out["trace_list_status"] = status
    if status == 0:
        out["transport_errors"].append("traces?size=100")
    newest = unwrap(raw).get("content") or []
    out["trace_total"] = len(newest)
    trace_ids = {r["traceId"] for r in out["trace_rows_for_session"] if r["traceId"]}
    details = {}
    for trace_id in list(trace_ids)[:3]:
        st, body = call(opener, jar, "GET", base + "/api/v1/traces/" + trace_id)
        view = summarize_detail(unwrap(body))
        view["status"] = st
        details[trace_id] = view
    out["trace_details"] = details

    # 会话列表同样**服务端收窄且带 from**：与 traces 同一个坑（取最新 100 行本地筛
    # 会被 swarm 的心跳会话挤出页 ⇒ 假 0 命中）。控制器声明了 sessionId 与 from（SessionController:64,69）
    status, raw = call(opener, jar, "GET",
                       base + "/api/v1/sessions?page=0&size=20&sessionId="
                       + urllib.parse.quote(session_id or "")
                       + "&from=" + urllib.parse.quote(frm))
    if status == 0:
        out["transport_errors"].append("sessions?sessionId&from")
    sessions = unwrap(raw).get("content") or []
    out["session_list_status"] = status
    out["session_total"] = len(sessions)
    out["session_rows_for_session"] = [
        {"sessionId": s.get("sessionId"), "systemKey": s.get("systemKey"),
         "producer": s.get("producer"), "turnCount": s.get("turnCount")}
        for s in sessions if session_id and session_id in (s.get("sessionId") or "")]

    # ★ 参数名的实测更正（10-16，写在详设 §13-P-86）：在跑的那台实例上
    # **`sessionKeyword` 被静默忽略**（带它和不带它 total 都是 1295），而 **`sessionId=` 才真进谓词**
    # （真在库里的会话数到 3 行、载体会话 0 行）。以前这里用 sessionKeyword，
    # 拿到的是"全库第一页"，日志腿无论有没有数据都看不出来 —— 属于工具自己造的假象。
    # 所以：以 `sessionId` 为准，同时把 keyword 形态与**无过滤基线**一起查，
    # 三个 total 都进证据；applied_filters 不回显也要留痕。
    status, raw = call(opener, jar, "GET",
                       base + "/api/v1/logs?page=0&size=50&sessionId="
                       + urllib.parse.quote(session_id or ""))
    logs = unwrap(raw)
    out["log_list_status"] = status
    out["log_rows"] = (logs.get("content") or [])[:5] if isinstance(logs, dict) else []
    out["log_total_by_session_id"] = logs.get("totalElements") if isinstance(logs, dict) else None
    out["log_applied_filters"] = logs.get("appliedFilters") if isinstance(logs, dict) else None
    status2, raw2 = call(opener, jar, "GET",
                         base + "/api/v1/logs?page=0&size=50&sessionKeyword="
                         + urllib.parse.quote(session_id or ""))
    logs2 = unwrap(raw2)
    out["log_total_by_session_keyword"] = (logs2.get('totalElements')
                                           if isinstance(logs2, dict) else None)
    # 判据要能咬人：`is_noop` 必须和**不带任何会话参数的基线**比，不能拿两个都可能是 0 的值互比
    # （载体会话两种参数都返 0 行，若只比这两个会把"没数据"记成"参数空转"）。
    status3, raw3 = call(opener, jar, "GET", base + "/api/v1/logs?page=0&size=50")
    logs3 = unwrap(raw3)
    out["log_total_unfiltered"] = logs3.get("totalElements") if isinstance(logs3, dict) else None
    out["log_keyword_is_noop"] = (
        out["log_total_by_session_keyword"] == out["log_total_unfiltered"])
    out["log_session_id_filters"] = (
        (out["log_total_by_session_id"] or 0) < (out["log_total_unfiltered"] or 0)
        if out["log_total_unfiltered"] is not None else None)

    # 预登记一级的辅助到达证据。★ 实测**不可当唯一判据**（详设 §13-P-30）：
    # span-stats 的根 span 样本只取"近 7 天前 100 条"，本机 7 天内有 15103 条根 span 在刷，
    # 载体那一条会被挤出样本 —— 12:37 那轮实测 `carrier_spans_in_stats` 为空，
    # 而 spans 表按 service.name 数得到 12:11 与 12:37 两轮共 12 行（这才是 trace 落库的地面真相）。
    # ⇒ 样本命中可以证"落库"，**样本没命中绝不得否定到达**；否定性结论一律走台账 SQL。
    # 登记后那一级不查它（这端点要全库扫，本机实测让整轮对账从 20s 拖到分钟级）。
    out["span_stats_status"] = None
    out["span_stats_total"] = None
    out["carrier_spans_in_stats"] = []
    if not expect_system:
        st, raw = call(opener, jar, "GET", base + "/api/v1/traces/debug/span-stats")
        stats = unwrap(raw) if st == 200 else {}
        out["span_stats_status"] = st                  # 403 = 缺 OBS_ADMIN_DIAGNOSTICS，如实记下
        out["span_stats_total"] = stats.get("totalSpans")
        out["carrier_spans_in_stats"] = pick_carrier_spans(stats, service_names)
    return out


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--base", default="http://127.0.0.1:9090")
    parser.add_argument("--session", required=True, help="载体运行摘要里的 sessionId")
    parser.add_argument("--producer", default="mobile-bank-jiuwen-java-e2e")
    parser.add_argument("--window-hours", type=int, default=24,
                        help="traces 收窄查询的 from 窗口；不带 from 实测要 150s 不过、"
                             "带近 24h 只要 19.7s（详设 79 §13-P-33）")
    parser.add_argument("--spans-rows", type=int, default=-1,
                        help="**trace 存储侧**的地面真相行数：先用只读 SQL 数出来——"
                             "SELECT service_name, COUNT(*) FROM spans WHERE service_name IN (<实测 service.name>) "
                             "AND start_time BETWEEN <起点> AND <终点> GROUP BY service_name；"
                             "-1 表示没查过。★ 不要用 obs_metric_rejection 的行数替代：那张表记的是指标键被拒，"
                             "不证明这轮 trace 落库（详设 79 §13-P-30）")
    parser.add_argument("--services", default="balance-agent",
                        help="本轮载体的 service.name，逗号分隔；用于在 span-stats 里筛出"
                             "属于本载体的根 span（预登记那一级的到达证据）。只填实测值，别猜")
    parser.add_argument("--expect-system", default="",
                        help="登记后期望的 system_key；留空表示按"
                             "\"未登记必须落 UNKNOWN\"判")
    parser.add_argument("--model-name", default="",
                        help="当次运行摘要里的 modelName（10-16 批复 Q9：判据不许写死模型名）。"
                             "给了就多判一条『LLM span 名等于 llm.<modelName>』；"
                             "不给则该条记**未判**（不许当成通过，也不许静默放宽）")
    parser.add_argument("--repo-root", default=str(pathlib.Path(__file__).resolve().parents[2]))
    parser.add_argument("--json-out", default="")
    args = parser.parse_args()

    repo_root = pathlib.Path(args.repo_root)
    opener, jar = build_opener()
    call(opener, jar, "GET", args.base + "/api/v1/auth/csrf")
    pw = read_admin_password(repo_root)          # 只从 gitignore 账号库读；不打印、不落盘
    status, body = call(opener, jar, "POST", args.base + "/api/v1/auth/login",
                        {"username": "jiuwen-admin", "password": pw}, form=True)
    if status != 200:
        # 改密过的库用轮换口令；账号库只有一行时取第 3 列即可，这里不再重试第二种
        print(f"BLOCKED: 登录不过 HTTP {status}（响应已丢弃，不回显内容）", file=sys.stderr)
        return 2

    evidence = collect(opener, jar, args.base, args.session,
                       [s.strip() for s in (args.services or '').split(',') if s.strip()],
                       expect_system=bool(args.expect_system),
                       args_window_hours=args.window_hours)
    checks = []

    def check(name, ok, detail):
        checks.append((name, bool(ok), detail))

    if evidence["transport_errors"]:
        # 判据所需的读路径没跑通，就**不能**报 "0 命中"（那是把工具故障写成缺数）。
        print("BLOCKED: 平台读路径传输层未过（超时/连不上）："
              + "; ".join(evidence["transport_errors"]), file=sys.stderr)
        print(json.dumps({"session": args.session, "evidence": evidence},
                         ensure_ascii=False, default=str)[:4000])
        return 2

    trace_rows = evidence["trace_rows_for_session"]
    session_rows = evidence["session_rows_for_session"]
    stats_rows = evidence["carrier_spans_in_stats"]
    check("平台收到该会话的 trace 行", trace_rows,
          f"命中 {len(trace_rows)} 行 / 列表共 {evidence['trace_total']} 行")
    check("平台收到该会话的 session 行", session_rows,
          f"命中 {len(session_rows)} 行 / 列表共 {evidence['session_total']} 行")

    if args.expect_system:
        keys = {r["systemKey"] for r in trace_rows} | {r["systemKey"] for r in session_rows}
        check("逐行 systemKey 等于登记后的载体系统",
              keys == {args.expect_system}, f"实到 {sorted(keys)}")
    else:
        # 未登记这一级**不能**只断言"业务读路径里 systemKey 是空/UNKNOWN"——列表压根不返回行，
        # 空集合会让断言空转通过（详设 §13-P-28：未登记 ⇒ 五条业务读路径一律查不到）。
        # 所以这里判的是"分层如实"：span-stats 看得到落库 ⇒ 已到达未归属；看不到 ⇒ NOT_RECEIVED。
        # 到达 = span-stats 样本命中 或 trace 存储 SQL 数到行（值由人工跑只读 SQL 后经 --spans-rows 传入）。
        # 两个都没有 ⇒ NOT_PROVEN（不写 0，也不写 NOT_RECEIVED：那需要更强证据，I-4）。
        spans_rows = args.spans_rows
        spans_txt = ('未查' if spans_rows < 0 else f'{spans_rows} 行')
        # 到达 = span-stats 样本命中（能证"有"）或 trace 存储 SQL 数到行。
        # 二者皆无 ⇒ NOT_PROVEN。**拒收台账不参与本判据**：它记指标键被拒，不是 trace 落库。
        arrival = bool(stats_rows) or (spans_rows >= 1)
        check("未登记时按两级到达判据分层：到达可证但不猜归属（I-1、I-4）",
              arrival and not trace_rows and not session_rows,
              f"span-stats 样本命中 {len(stats_rows)} / spans 表 --spans-rows={spans_txt}"
              f" / trace 行 {len(trace_rows)} / session 行 {len(session_rows)}"
              f"（判据 SQL 打在 trace 存储上：SELECT service_name, COUNT(*) FROM spans "
              f"WHERE service_name IN (<实测 service.name>) AND start_time BETWEEN <起点> AND <终点> "
              f"GROUP BY service_name；obs_metric_rejection 只作'没被猜成别人'的旁证，不作到达判据）")

    span_names = sorted({n for d in evidence["trace_details"].values() for n in d["spanNames"]})
    span_kinds = sorted({k for d in evidence["trace_details"].values() for k in d["spanKinds"] if k})
    # 断言要"咬得住"：载体自己的操作命名是 chain.* / tool.* / llm.* / agent.*（实测取自
    # OTLP 批次与 span-stats 的 distinctOpNames）。只有 HTTP 根 span 或全空都不算业务可见。
    business = [n for n in span_names if n.startswith(("chain.", "tool.", "llm.", "agent."))]
    check("trace 详情里能看到业务 span（不是只有 HTTP span）", business,
          f"业务 span 名 {business[:6]} / 展平后共 {len(span_names)} 个 / spanKind {span_kinds[:6]}")

    # Q9（10-16 批复）：换基线不许改判据 —— LLM span 名由**当次 modelName** 推出来，形态 `llm.` + 模型名。
    # 没给 --model-name 就记"未判"（`None`），既不算通过也不算失败：静默放宽判据是明令禁止的。
    aligned = llm_span_matches(span_names, args.model_name)
    seen_llm = sorted(n for n in span_names if n.startswith("llm."))
    if args.model_name:
        check("LLM span 名与当次 modelName 对齐（形态 llm.<modelName>）", aligned,
              f"期望 {llm_span_name(args.model_name)!r} / 实到 {seen_llm}")
    else:
        checks.append(("LLM span 名与当次 modelName 对齐（形态 llm.<modelName>）", None,
                       f"未给 --model-name ⇒ 不判；当次 llm span 名 {seen_llm}"))

    print(json.dumps({"session": args.session, "producer": args.producer,
                      "evidence": evidence}, ensure_ascii=False, indent=2))
    if args.json_out:
        pathlib.Path(args.json_out).write_text(
            json.dumps({"session": args.session, "evidence": evidence,
                        "checks": [{"name": n, "pass": ok, "detail": d}
                                   for n, ok, d in checks]}, ensure_ascii=False, indent=2),
            encoding="utf-8")

    failed = [n for n, ok, _ in checks if ok is False]
    skipped = [n for n, ok, _ in checks if ok is None]
    judged = len(checks) - len(skipped)
    print(f"\n对账结论：{judged - len(failed)}/{judged} 条成立"
          + (f"，另有 {len(skipped)} 条未判（{'; '.join(skipped)}）" if skipped else ""),
          file=sys.stderr)
    for name, ok, detail in checks:
        tag = 'PASS' if ok is True else ('未判' if ok is None else 'FAIL')
        print(f"  {tag}  {name}  —— {detail}", file=sys.stderr)
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
