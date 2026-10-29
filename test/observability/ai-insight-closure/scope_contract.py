# -*- coding: utf-8 -*-
"""R3 共享判定合同（详设82 §3.1）。

所有探针（probe-scope.py / post-ab-samples.py / 后续正式 runner）必须调用同一实现，
不允许各脚本自带比较表达式。本模块只做纯判定，不做任何网络请求。

约定：
  * require_envelope：HTTP/信封级硬合同。失败抛 EnvelopeError（调用方不得降级为 NOT_RUN）。
  * check_scope / check_snapshot / check_metric：返回违规原因列表，空列表才是通过。
  * 拒绝（反例）场景由调用方用 expected_response 定义，不走正向 require_envelope 冒失败。
"""

from __future__ import annotations

from typing import Any, Iterable


class EnvelopeError(AssertionError):
    """信封级合同错误：HTTP 或 ApiResponse 结构不满足正向读取前提。"""


def _is_int(v: Any) -> bool:
    return isinstance(v, int) and not isinstance(v, bool)


def require_envelope(http_status: int, body: Any, expected_status: int = 200) -> dict:
    """校验 HTTP 状态与 ApiResponse 信封，返回 body。

    失败条件（全部抛 EnvelopeError）：
      * http_status != expected_status
      * body 不是 dict
      * code 缺失 / 不是整数 / 是布尔 / 非 0
      * message 缺失或非字符串
      * data 键缺失（信封要求必须携带 data，允许为 null 由各 check 自行裁决）
    """
    if not _is_int(http_status):
        raise EnvelopeError(f"http_status 不是整数: {http_status!r}")
    if http_status != expected_status:
        raise EnvelopeError(f"http_status={http_status} 期望 {expected_status}")
    if not isinstance(body, dict):
        raise EnvelopeError(f"body 不是 JSON 对象: {type(body).__name__}")
    if "code" not in body:
        raise EnvelopeError("信封缺 code 字段")
    code = body["code"]
    if not _is_int(code):
        raise EnvelopeError(f"code 不是整数: {code!r}")
    if code != 0:
        raise EnvelopeError(f"业务 code={code}（非 0）: {body.get('message')!r}")
    msg = body.get("message")
    if not isinstance(msg, str):
        raise EnvelopeError(f"message 缺失或非字符串: {msg!r}")
    if "data" not in body:
        raise EnvelopeError("信封缺 data 字段")
    return body


def _as_list(v: Any) -> list[str] | None:
    if not isinstance(v, list):
        return None
    out = []
    for x in v:
        if not isinstance(x, str):
            return None
        out.append(x)
    return out


def check_scope(data: dict, expected_systems: Iterable[str]) -> list[str]:
    """校验 appliedSystems 与期望授权集合精确相等。

    data 形态允许两种：直接是 overview data（含 appliedSystems），或含 appliedSystems 的包装。
    返回违规原因列表；空列表 = 通过。
    """
    violations: list[str] = []
    if not isinstance(data, dict):
        return ["data 不是 JSON 对象"]
    applied = data.get("appliedSystems", data.get("applied_systems"))
    got = _as_list(applied)
    if got is None:
        violations.append(f"appliedSystems 缺失或非字符串列表: {applied!r}")
        return violations
    expected = sorted({str(s) for s in expected_systems})
    got_sorted = sorted(got)
    if got_sorted != expected:
        violations.append(
            f"appliedSystems 与授权集合不相等: expect={expected} got={got_sorted} "
            f"extra={sorted(set(got_sorted) - set(expected))} missing={sorted(set(expected) - set(got_sorted))}")
    return violations


def check_snapshot(data: dict, expected: dict) -> list[str]:
    """校验 V2 响应的快照一致性。

    expected 必须含:
      * snapshot_id: str   （overview 返回的 snapshotId）
    可选:
      * authorization_version: str
      * window: str（如 6h）
      * require_window: bool（默认 False；overview 一定有，tab 未必）
    返回违规原因列表。
    """
    violations: list[str] = []
    if not isinstance(data, dict):
        return ["data 不是 JSON 对象"]
    if not isinstance(expected, dict):
        return ["expected 不是 JSON 对象"]

    snap_id = expected.get("snapshot_id")
    if not isinstance(snap_id, str) or not snap_id:
        return ["expected.snapshot_id 缺失"]
    got_sid = data.get("snapshotId")
    if got_sid != snap_id:
        violations.append(f"snapshotId 不一致: expect={snap_id!r} got={got_sid!r}")

    auth_ver = expected.get("authorization_version")
    if auth_ver is not None:
        got_ver = data.get("authorizationVersion")
        if got_ver != auth_ver:
            violations.append(f"authorizationVersion 不一致: expect={auth_ver!r} got={got_ver!r}")

    if expected.get("require_window", False):
        want_window = expected.get("window")
        got_win = data.get("window") or data.get("range")
        if want_window and got_win != want_window:
            violations.append(f"window 不一致: expect={want_window!r} got={got_win!r}")

    return violations


def _parse_ts(v: Any) -> Any:
    """解析 ISO-8601 时间戳；失败返回 None。返回 datetime（带时区）。"""
    if not isinstance(v, str) or not v:
        return None
    try:
        from datetime import datetime
        s = v.strip()
        if s.endswith("Z"):
            s = s[:-1] + "+00:00"
        dt = datetime.fromisoformat(s)
        if dt.tzinfo is None:
            from datetime import timezone
            dt = dt.replace(tzinfo=timezone.utc)
        return dt
    except Exception:
        return None


def _finite_number(v: Any) -> bool:
    """有限数值且非布尔（bool 是 int 子类，必须显式排除）。"""
    if isinstance(v, bool) or v is None:
        return False
    if isinstance(v, (int, float)):
        import math
        return math.isfinite(float(v))
    return False


def check_metric(body_data: dict, oracle: dict) -> list[str]:
    """校验 metrics/query/batch 的 data 部分与 oracle 一致（RV-02 逐点判定版）。

    oracle 约定（由调用方按投送台账构造，不是硬编码单值）：
      * metric_id: str（必填）
      * system_key: str（必填）             # 该账号显式查询/授权归属
      * window_from / window_to: ISO-8601   # 评价桶边界；提供时逐点时间必须落入 [from, to)
      * expect_points_nonempty: bool = True
      * min_points: int = 1
      * values_exact: list[number] 可选     # 全量精确比较：所有点的值多重集合必须完全相等
                                            # （RV-02：禁止 any_of 兜底冒充唯一期望）
      * latest_value: number 可选           # GAUGE 语义：按 timestamp 排序后的最新点值必须等于它
      * values_any_of: list[number] 可选    # 仅当调用方明确声明 match=any_of 时才允许使用；
                                            # 它只证明「存在一个点命中」，不能证明全部点符合预期
      * match: str = "exact"                # "exact"（默认，要求 values_exact/latest_value 全量判定）
                                            # 或 "any_of"（显式声明弱匹配；仅限 GAUGE 多样本回归腿）
      * source: str 可选（entry.source 精确比对；声明即必查）
      * status: str 可选（如 FRESH；UNKNOWN 视为违规）

    逐点硬检查（任一点违规即整组违规，一个合法点不能掩盖其它点）：
      1. point 必须是对象；
      2. 身份字段（systemKey 或 tags.system_key）必须存在 —— 缺身份即「不可归因」，不得通过；
      3. 身份必须等于 oracle.system_key；
      4. timestamp 必须存在且可解析；oracle 给出窗口时必须落入桶内；
      5. value 必须是有限数值且非布尔/None/字符串。
    返回违规原因列表，空列表才是通过。
    """
    violations: list[str] = []
    if not isinstance(body_data, dict):
        return ["data 不是 JSON 对象"]
    if not isinstance(oracle, dict):
        return ["oracle 不是 JSON 对象"]

    metric_id = oracle.get("metric_id")
    if not metric_id:
        return ["oracle.metric_id 缺失"]
    entry = body_data.get(metric_id)
    if not isinstance(entry, dict):
        violations.append(f"{metric_id} 缺失或非对象")
        return violations

    # ---- entry 级：status / source ----
    status = entry.get("status")
    want_status = oracle.get("status")
    if want_status is not None:
        if status != want_status:
            violations.append(f"status={status!r} 期望 {want_status!r}")
    else:
        if status in (None, "", "UNKNOWN"):
            violations.append(f"status 缺失或不可信: {status!r}")
    if oracle.get("source") is not None:
        got_source = entry.get("source")
        if got_source != oracle["source"]:
            violations.append(f"source={got_source!r} 期望 {oracle['source']!r}")
    elif entry.get("source") in (None, ""):
        violations.append("source 缺失（合同要求可核来源）")

    points = entry.get("points")
    if not isinstance(points, list):
        violations.append("points 缺失或非列表")
        return violations

    if oracle.get("expect_points_nonempty", True) and not points:
        violations.append("points 为空（正向读取必须有评价点）")
        return violations

    min_points = oracle.get("min_points", 1)
    if len(points) < min_points:
        violations.append(f"points 数量 {len(points)} < min_points {min_points}")

    # ---- 逐点硬检查 ----
    sys_key = oracle.get("system_key")
    win_from = _parse_ts(oracle.get("window_from")) if oracle.get("window_from") else None
    win_to = _parse_ts(oracle.get("window_to")) if oracle.get("window_to") else None
    if oracle.get("window_from") and win_from is None:
        violations.append(f"oracle.window_from 不可解析: {oracle['window_from']!r}")
    if oracle.get("window_to") and win_to is None:
        violations.append(f"oracle.window_to 不可解析: {oracle['window_to']!r}")

    parsed_points: list[tuple[Any, Any]] = []   # (timestamp_dt_or_None, value)
    for idx, p in enumerate(points):
        tag = f"points[{idx}]"
        if not isinstance(p, dict):
            violations.append(f"{tag} 不是对象")
            continue
        # 1) 身份必须存在：缺身份 = 不可归因，不得跳过（RV-02 修复点）
        sk = p.get("systemKey")
        if sk is None:
            sk = (p.get("tags") or {}).get("system_key") if isinstance(p.get("tags"), dict) else None
        if sk is None or (isinstance(sk, str) and not sk.strip()):
            violations.append(f"{tag} 缺身份（systemKey/tags.system_key 均缺失，不可归因）")
        elif sys_key and str(sk) != str(sys_key):
            violations.append(f"{tag} 归属系统不符: expect={sys_key} got={sk!r}")
        # 2) 时间必须存在、可解析、落入桶内
        ts_raw = p.get("timestamp")
        ts = _parse_ts(ts_raw)
        if ts is None:
            violations.append(f"{tag} timestamp 缺失或不可解析: {ts_raw!r}")
        else:
            if win_from is not None and ts < win_from:
                violations.append(f"{tag} 时间早于评价桶: ts={ts_raw!r} < from={oracle['window_from']!r}（旧桶）")
            # 桶结束边界（to）允许：查询聚合把桶点标注在结束边界（实测合同）
            if win_to is not None and ts > win_to:
                violations.append(f"{tag} 时间晚于评价桶: ts={ts_raw!r} > to={oracle['window_to']!r}")
        # 3) 值必须有限数值且非布尔
        v = p.get("value")
        if not _finite_number(v):
            violations.append(f"{tag} value 非有限数值: {v!r}")
        else:
            parsed_points.append((ts, float(v)))

    # ---- 禁值检查（values_none_of）：任一点命中即泄漏，与匹配模式无关 ----
    none_of = oracle.get("values_none_of") or []
    for i, (_, v) in enumerate(parsed_points):
        for banned in none_of:
            if abs(v - float(banned)) < 1e-9:
                violations.append(f"points[{i}] 出现禁止值 {banned}（未授权系统样本泄漏）")

    # ---- 值集判定：exact 全量 > latest_value > 显式声明的 any_of ----
    match_mode = oracle.get("match", "exact")
    values_exact = oracle.get("values_exact")
    if values_exact is not None:
        want = sorted(float(x) for x in values_exact)
        got = sorted(v for _, v in parsed_points)
        if len(parsed_points) != len(points):
            violations.append("存在结构违规点，值集比较不完整（以逐点违规为准）")
        elif want != got:
            violations.append(
                f"values 全量精确比较失败: expect={want} got={got}（禁止 any_of 兜底）")
    if oracle.get("latest_value") is not None:
        with_ts = [(t, v) for t, v in parsed_points if t is not None]
        if not with_ts:
            violations.append("latest_value 判定失败：没有可解析时间戳的点")
        else:
            newest = max(with_ts, key=lambda x: x[0])
            want_lv = float(oracle["latest_value"])
            if abs(newest[1] - want_lv) >= 1e-9:
                violations.append(
                    f"窗口最新值不符: expect={want_lv} got={newest[1]}（GAUGE 语义）")
    any_of = oracle.get("values_any_of")
    if any_of and values_exact is None and oracle.get("latest_value") is None:
        if match_mode != "any_of":
            violations.append(
                "oracle 使用 values_any_of 但未显式声明 match=any_of（弱匹配不允许默认生效）")
        else:
            vals = [v for _, v in parsed_points]
            hit = any(
                any(abs(v - float(w)) < 1e-9 for w in any_of) for v in vals)
            if not hit:
                violations.append(f"values 未命中 any_of: values={vals[:8]} any_of={any_of}")

    return violations


def summarize(violations_by_case: dict[str, list[str]]) -> tuple[int, int, int]:
    """把 {case: violations} 汇总为 (总检查数, 通过数, 失败数)。空 checks 不计入通过。"""
    total = len(violations_by_case)
    passed = sum(1 for v in violations_by_case.values() if v == [])
    failed = total - passed
    return total, passed, failed
