#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""P05 / P05a 五层响应时间线与辅助完成信号的证据求值组件。

本组件只读取一轮证据目录并判定，不启动任何服务、不产生轮次：
* 五层：model_stream_end / root_decision / gateway_write / ui_arrival / ui_render。
* 同轮父请求键：session_id、turn_id、request_id、trace_id；attempt_id 表达归属。
* gateway 写出与客户端收到分开取证；写出成功不得反推 sse_received_at。
* 取消三分：business_rejected / root_cancelled / client_disconnect。
* 辅助完成信号不是根终态；两腿次数不对称按观察项判，根腿 PASS 不关闭 OPEN 问题。
* 顺序按事件因果 + 时钟误差；跨机偏移区间跨零时顺序 UNDETERMINED，不按墙钟重排。

证据文件（同一 run 目录）：
  timeline.json       本轮时间线与 attempt
  root-terminal.json  Root 终态事件
  ctrl-signal.json    controller / scheduler 两腿次数
  ui-arrival.json     sse_received_at（客户端到达）
  ui-render.json      rendered_at / rendered（客户端渲染）
  console.txt         可选，原样保留

判定值：PASS / RED / FAIL / UNDECIDED / WAITING_SOURCE；未执行（无 timeline 轮次）才是 NOT_RUN。
"""

from __future__ import annotations

import json
import math
from pathlib import Path

PASS, RED, FAIL, UNDECIDED, WAITING_SOURCE, NOT_RUN = (
    "PASS", "RED", "FAIL", "UNDECIDED", "WAITING_SOURCE", "NOT_RUN"
)

PARENT_KEYS = ("session_id", "turn_id", "request_id", "trace_id")
# 附属观察键：随事件透传，缺值按 missing_key 记缺；不参与父键作用域与身份严格匹配。
# trace_sampled 与 attempt_id 分开记账：前者是“服务端有值、UI 未采集”的采集缺口，
# 后者是“两侧一致缺失”（适配器恒传 null），原因码与类别不合并。
AUX_KEYS = ("trace_sampled",)
LAYERS = ("model_stream_end", "root_decision", "gateway_write", "ui_arrival", "ui_render")
COMPLETION_WORDS = ("已完成", "完成", "成功", "success", "completed")
# Deterministic purchase failure messages contain these negated completion phrases.
NEGATED_COMPLETION = ("未完成", "未成功", "未生成成功订单", "not completed", "no successful order")
SEVERITY = {PASS: 0, WAITING_SOURCE: 1, UNDECIDED: 2, FAIL: 3, RED: 4}

# 身份不符与 attempt 解析失败的固定原因码（用例按这些码断言，不靠自然语言）。
IDENTITY_MISMATCH = "identity_mismatch"
# UI 侧逐事件核身份发现与本请求首事件不一致：保留冲突，不得被首身份洗成一次成功。
IDENTITY_CONFLICT = "identity_conflict"
UNKNOWN_ATTEMPT = "unknown_attempt"
AMBIGUOUS_ATTEMPT = "ambiguous_attempt"
# 渲染层自相矛盾：声称已渲染但没有绘制证据。出布尔值不等于证据成立。
RENDER_EVIDENCE_CONFLICT = "render_evidence_conflict"
# 声称已渲染却缺 paint_evidence 字段：缺证据不得当成功渲染。
RENDER_EVIDENCE_MISSING = "render_evidence_missing"
# 时钟偏移界必须是有限数值区间，且 start <= end。
CLOCK_BOUND_INVALID = "clock_bound_invalid"
# Root 选择了别的 attempt，UI 却把另一 attempt 记成完成渲染：由求值侧独立阻断，
# 不依赖 UI 自报 identityConflict。
RENDER_ATTEMPT_MISMATCH = "render_attempt_mismatch"
# 到达记录挂在别的 attempt：不得拿非所选 attempt 的到达时间当本轮到达。
ARRIVAL_ATTEMPT_MISMATCH = "arrival_attempt_mismatch"
# UI 事件序号重复或倒序：不得静默接受。
EVENT_SEQ_DUPLICATE = "event_seq_duplicate"
EVENT_SEQ_REGRESSED = "event_seq_regressed"


def _finite_ms(value) -> bool:
    if not isinstance(value, (int, float)) or isinstance(value, bool):
        return False
    try:
        return math.isfinite(value)
    except OverflowError:
        return False


def _cross_order(client_ms, server_ms, low, high) -> str:
    """按「事件时间 + 偏移区间」判跨端先后：client 时钟 = server 时钟 + offset，offset ∈ [low, high]。

    只有区间内所有 offset 都给出同一结论才算判得出来；区间覆盖两端差值时 UNDETERMINED。
    """
    if not _finite_ms(client_ms) or not _finite_ms(server_ms):
        return "missing"
    difference = client_ms - server_ms
    if difference > high:
        return "after"
    if difference < low:
        return "before"
    return "undetermined"


def _check_event_seq(layer: str, events: list[dict], reasons: list, window: dict, verdict: str) -> str:
    """同层 event_seq 重复/倒序检测：有值才校验，缺值不补。"""
    seqs = [event.get("event_seq") for event in events
            if isinstance(event, dict) and isinstance(event.get("event_seq"), int)
            and not isinstance(event.get("event_seq"), bool)]
    if len(seqs) != len(set(seqs)):
        reasons.append(EVENT_SEQ_DUPLICATE)
        window["mismatches"].append({"layer": layer, "keys": ["event_seq"],
                                     "sequence": seqs})
        verdict = _worst(verdict, UNDECIDED)
    elif seqs != sorted(seqs):
        reasons.append(EVENT_SEQ_REGRESSED)
        window["mismatches"].append({"layer": layer, "keys": ["event_seq"],
                                     "sequence": seqs})
        verdict = _worst(verdict, UNDECIDED)
    return verdict


def _attempt_ids(events: list[dict]) -> list[str]:
    return sorted({str(event.get("attempt_id")) for event in events
                   if isinstance(event, dict) and event.get("attempt_id") not in (None, "")})


def _pick_attempt_event(events: list[dict], attempt_id) -> dict | None:
    """按 Root 所选 attempt 关联取该层记录，不取列表首项。

    真实 fallback 会同时留下 a1（早期到达）与 a2（重试后到达/渲染）的记录；
    取首项会把 a1 的到达时间拿去和 a2 的写出时间比较，把正常重试误判成因果违例。
    缺 attempt 的记录留作候选，由调用方按 ``missing_key`` 点出，不静默跳过。
    """
    for event in events:
        if event.get("attempt_id") == attempt_id:
            return event
    for event in events:
        if event.get("attempt_id") in (None, ""):
            return event
    return None


def _request_scope(event: dict) -> tuple:
    """event_seq 的计数作用域：一个请求一份计数器，attempt 不是作用域边界。"""
    return tuple(event.get(key) for key in PARENT_KEYS)


def _check_cross_layer_seq(sequence: list[dict], reasons: list, window: dict,
                           verdict: str) -> str:
    """跨层 event_seq 校验：UI 去重/收敛会丢掉中间事件，分层校验看不到跨层倒序。

    先按请求身份（session/turn/request/trace）分组再校验，不拿全局序列 ``1→2→1→2``
    当成回退：两个独立请求各自 1→2 是正常形态。同一请求内只查倒序；同一个 SSE 事件
    会同时产出到达与渲染两条记录，跨层同号是正常采集形态。
    """
    groups: dict[tuple, list[int]] = {}
    for event in sequence:
        if not isinstance(event, dict):
            continue
        seq = event.get("event_seq")
        if not isinstance(seq, int) or isinstance(seq, bool):
            continue
        groups.setdefault(_request_scope(event), []).append(seq)
    for scope, seqs in groups.items():
        if len(seqs) < 2:
            continue
        if seqs != sorted(seqs):
            reasons.append(EVENT_SEQ_REGRESSED)
            window["mismatches"].append({
                "layer": "ui_cross_layer", "keys": ["event_seq"],
                "request": dict(zip(PARENT_KEYS, scope)), "sequence": seqs,
            })
            verdict = _worst(verdict, UNDECIDED)
    return verdict


def _load(run_dir: Path, name: str):
    path = run_dir / name
    if not path.exists():
        return None
    return json.loads(path.read_text(encoding="utf-8"))


def _events(document) -> list[dict]:
    if document is None:
        return []
    if isinstance(document, list):
        return document
    events = document.get("events")
    return events if isinstance(events, list) else []


def _match_events(events: list[dict], turn: dict, session, attempt_id=None,
                  allowed_attempts=None, foreign_identities=None) -> tuple[list[dict], list[dict]]:
    """逐事件严格比对身份；任何不符都记 ``identity_mismatch``，不得借别的轮次或 attempt。

    返回 ``(matched, mismatches)``。mismatches 保留冒犯的键，供报告点名；
    ``attempt_id`` 给定时该层事件必须带同一个 attempt，缺 attempt 也视为不符。
    精确属于**别的轮次**的事件（四键全等于另一轮）直接跳过：那不是本轮的篡改，
    而是别的轮的证据，不应污染本轮判定。
    """
    matched: list[dict] = []
    mismatches: list[dict] = []
    for event in events:
        if foreign_identities and any(
                all(event.get(key) == other.get(key) for key in PARENT_KEYS)
                for other in foreign_identities):
            continue
        diff: list[str] = []
        if session is not None and event.get("session_id") != session:
            diff.append("session_id")
        if event.get("turn_id") != turn.get("turn_id"):
            diff.append("turn_id")
        if event.get("request_id") != turn.get("request_id"):
            diff.append("request_id")
        if event.get("trace_id") != turn.get("trace_id"):
            diff.append("trace_id")
        event_attempt = event.get("attempt_id")
        if attempt_id is not None and event_attempt != attempt_id:
            diff.append("attempt_id")
        elif attempt_id is None and allowed_attempts is not None \
                and event_attempt not in (None, *allowed_attempts):
            diff.append("attempt_id")
        if diff:
            mismatches.append({"layer": event.get("layer"), "keys": sorted(set(diff)),
                               "attempt_id": event_attempt, "session_id": event.get("session_id")})
        else:
            matched.append(event)
    return matched, mismatches


def _missing_keys(record: dict) -> list[str]:
    return [key for key in PARENT_KEYS if not record.get(key)]


def _bind_layer(record: dict, turn: dict, session, attempt_id,
                require_attempt: bool = True) -> tuple[list[str], list[str]]:
    """五层共用的身份绑定规则：父键逐一同值，attempt 必须精确。

    返回 ``(diffs, missing)``。缺键记 ``missing``，值不符记 ``diffs``；
    调用方分别给 ``missing_key`` / ``identity_mismatch``。缺 ``attempt_id`` 不得补
    默认值（本地 controller 没有 attempt 循环，真实 attempt 由重试方下发）。
    """
    diffs: list[str] = []
    missing: list[str] = []
    expected = {
        "session_id": session,
        "turn_id": turn.get("turn_id"),
        "request_id": turn.get("request_id"),
        "trace_id": turn.get("trace_id"),
    }
    for key in PARENT_KEYS:
        value = record.get(key)
        if value in (None, ""):
            missing.append(key)
        elif expected[key] is not None and value != expected[key]:
            diffs.append(key)
    attempt = record.get("attempt_id")
    if require_attempt:
        if attempt in (None, ""):
            missing.append("attempt_id")
        elif attempt != attempt_id:
            diffs.append("attempt_id")
    elif attempt not in (None, attempt_id):
        diffs.append("attempt_id")
    return diffs, missing


def _is_completion_text(text) -> bool:
    if not isinstance(text, str):
        return False
    claim = text.casefold()
    for phrase in NEGATED_COMPLETION:
        claim = claim.replace(phrase, " ")
    return any(word in claim for word in COMPLETION_WORDS)


def _monotonic(record: dict):
    if not isinstance(record, dict):
        return None
    value = record.get("monotonic_ms")
    return value if _finite_ms(value) else None


def _resolve_attempt(turn: dict, root_event: dict | None) -> tuple[dict | None, str | None]:
    """Attempt 只做精确解析：Root 点了谁就是谁，找不到不回退到别的 attempt。

    * Root 带 attempt_id 且不存在于本轮 attempts ⇒ ``unknown_attempt``，不 PASS。
    * Root 带 attempt_id 但为空 ⇒ ``missing_key``。
    * 无 Root 且只有唯一 attempt ⇒ 唯一解，不算回退。
    * 同一父请求重复 attempt_id，或无 Root 且多 attempt ⇒ ``ambiguous_attempt``。
    """
    attempts = turn.get("attempts") or []
    identified = [attempt for attempt in attempts if attempt.get("attempt_id") not in (None, "")]
    if len(identified) != len(_attempt_ids(identified)):
        return None, AMBIGUOUS_ATTEMPT
    if root_event is not None:
        wanted = root_event.get("attempt_id")
        if not wanted:
            return None, "missing_key"
        for attempt in attempts:
            if attempt.get("attempt_id") == wanted:
                return attempt, None
        return None, UNKNOWN_ATTEMPT
    if len(attempts) == 1:
        return attempts[0], None
    if not attempts:
        return None, "missing_source"
    return None, AMBIGUOUS_ATTEMPT


def _worst(current: str, candidate: str) -> str:
    return candidate if SEVERITY.get(candidate, 0) > SEVERITY.get(current, 0) else current


def _evaluate_turn(turn: dict, root_events: list[dict], ctrl_events: list[dict],
                   arrival_events: list[dict], render_events: list[dict],
                   clock_offset_bound, render_file_present: bool,
                   run_session=None, foreign_identities=None,
                   ui_sequence=None) -> dict:
    reasons: list[str] = []
    verdict = PASS
    success = False
    window = {"missing": [], "layers": {}, "attempts": [], "observations": [], "mismatches": []}

    # ---- 绑定键：session 必须可比；缺会话即缺键，不得拿别的会话顶上 ----
    session = turn.get("session_id") or run_session
    if session is None:
        reasons.append("missing_key")
        window["missing"].append({"layer": "timeline", "keys": ["session_id"]})
        verdict = _worst(verdict, UNDECIDED)

    # Root 先按父请求键匹配；会话、轮次、请求、trace 任一不符都记 identity_mismatch。
    roots, root_mismatch = _match_events(root_events, turn, session,
                                         foreign_identities=foreign_identities)
    window["mismatches"].extend(root_mismatch)
    if root_mismatch:
        reasons.append(IDENTITY_MISMATCH)
        verdict = _worst(verdict, UNDECIDED)

    if len(roots) > 1:
        reasons.append("terminal_conflict")
        window["observations"].append({"root_terminal_count": len(roots)})
        verdict = _worst(verdict, RED)
    root_event = roots[0] if roots else None
    attempt, attempt_problem = _resolve_attempt(turn, root_event)
    if attempt is None:
        # 找不到就是缺源/未知 attempt；不回退选取别的 attempt，也不凭因果链推断通过。
        reasons.append(attempt_problem or "missing_source")
        window["missing"].append({"layer": "attempt", "keys": ["attempt_id"],
                                  "reason": attempt_problem})
        return {"turn_id": turn.get("turn_id"), "verdict": _worst(verdict, UNDECIDED),
                "reasons": sorted(set(reasons)), "success": False, "window": window}

    attempt_id = attempt.get("attempt_id")
    allowed = [item.get("attempt_id") for item in (turn.get("attempts") or [])]
    arrivals, arrival_mismatch = _match_events(arrival_events, turn, session,
                                               allowed_attempts=allowed,
                                               foreign_identities=foreign_identities)
    renders, render_mismatch = _match_events(render_events, turn, session,
                                             allowed_attempts=allowed,
                                             foreign_identities=foreign_identities)
    ctrls, ctrl_mismatch = _match_events(ctrl_events, turn, session, allowed_attempts=allowed,
                                         foreign_identities=foreign_identities)
    window["mismatches"].extend(arrival_mismatch + render_mismatch + ctrl_mismatch)
    if arrival_mismatch or render_mismatch or ctrl_mismatch:
        reasons.append(IDENTITY_MISMATCH)
        verdict = _worst(verdict, UNDECIDED)

    # UI 自己标出的身份冲突逐条保留：即使键还能匹配上某个 attempt，
    # 也不许把“异身份终态”当成本请求的成功渲染。
    conflicts = [event for event in (*arrival_events, *render_events)
                 if isinstance(event, dict) and event.get("identity_conflict") is True
                 and event.get("turn_id") == turn.get("turn_id")
                 and event.get("request_id") == turn.get("request_id")
                 and event.get("trace_id") == turn.get("trace_id")]
    if conflicts:
        reasons.append(IDENTITY_CONFLICT)
        for event in conflicts:
            window["mismatches"].append({"layer": event.get("layer"),
                                         "keys": list(event.get("conflict_keys") or []),
                                         "attempt_id": event.get("attempt_id"),
                                         "identity_conflict": True})
        verdict = _worst(verdict, UNDECIDED)

    def note_key_missing(records, label):
        nonlocal verdict
        for record in records:
            missing = _missing_keys(record)
            if missing:
                reasons.append("missing_key")
                window["missing"].append({"layer": label, "keys": missing})
                verdict = _worst(verdict, UNDECIDED)

    note_key_missing(roots, "root_decision")
    note_key_missing(arrivals, "ui_arrival")
    note_key_missing(renders, "ui_render")

    def bind_layer(record, layer, require_attempt=True):
        """五层同一条规则：身份不符/缺键都在审，不因“字段能取到”就放行。"""
        nonlocal verdict
        diffs, missing = _bind_layer(record, turn, session, attempt_id, require_attempt)
        if missing:
            reasons.append("missing_key")
            window["missing"].append({"layer": layer, "keys": missing})
            verdict = _worst(verdict, UNDECIDED)
        if diffs:
            reasons.append(IDENTITY_MISMATCH)
            window["mismatches"].append({"layer": layer, "keys": sorted(set(diffs)),
                                         "attempt_id": record.get("attempt_id"),
                                         "session_id": record.get("session_id")})
            verdict = _worst(verdict, UNDECIDED)

    window["attempts"].append({"attempt_id": attempt_id, "status": attempt.get("status")})
    for extra in (turn.get("attempts") or []):
        if extra is not attempt:
            window["attempts"].append({"attempt_id": extra.get("attempt_id"), "status": extra.get("status")})
    if len(turn.get("attempts") or []) > 1 and attempt.get("status") in ("completed", "success"):
        reasons.append("fallback_success")

    model_end = attempt.get("model_stream_end")
    gateway = attempt.get("gateway_write")
    window["layers"]["model_stream_end"] = model_end
    window["layers"]["root_decision"] = root_event
    window["layers"]["gateway_write"] = gateway

    # 模型结束层是五层起点：缺失必须阻断，不得用后面的因果链推断“应该结束过”。
    # 但缺源不是短路：同一轮里已存在的渲染冲突等故障仍要逐条报出。
    if model_end is None:
        reasons.append("missing_source")
        window["missing"].append({"layer": "model_stream_end", "keys": ["model_stream_end"]})
        verdict = _worst(verdict, UNDECIDED)
    else:
        # 模型结束层与 Root / gateway 用同一套五键绑定；缺父键或串到别的轮次都要点出来。
        bind_layer(model_end, "model_stream_end")

    if gateway is None:
        reasons.append("missing_source")
        window["missing"].append({"layer": "gateway_write", "keys": []})
        verdict = _worst(verdict, UNDECIDED)
    else:
        # gateway 写出与其它四层同规则：父键逐一同值、attempt 必须给出且精确。
        # 缺 attempt_id 记 missing_key（不得补默认值），不因“有写出时间”就认。
        bind_layer(gateway, "gateway_write")

    # ---- UI 到达：只认客户端到达字段，gateway 写出不得顶替 ----
    # 到达记录必须与 Root 所选 attempt 关联：真实 fallback 同时留有 a1（早期到达）与
    # a2（重试后到达）的记录，取列表首项会拿 a1 的到达时间去比 a2 的写出时间。
    arrival = _pick_attempt_event(arrivals, attempt_id)
    window["layers"]["ui_arrival"] = arrival
    if arrival is None:
        if arrivals:
            reasons.append(ARRIVAL_ATTEMPT_MISMATCH)
            window["mismatches"].append({"layer": "ui_arrival", "keys": ["attempt_id"],
                                         "root_attempt_id": attempt_id,
                                         "arrival_attempt_ids": _attempt_ids(arrivals)})
            verdict = _worst(verdict, RED)
        elif not arrival_mismatch:
            # 有事件但属于别的会话/attempt 时只记身份不符，不写成“缺源”
            reasons.append("missing_source")
            window["missing"].append({"layer": "ui_arrival", "keys": []})
            verdict = _worst(verdict, UNDECIDED)
    elif arrival.get("attempt_id") in (None, ""):
        reasons.append("missing_key")
        window["missing"].append({"layer": "ui_arrival", "keys": ["attempt_id"]})
        verdict = _worst(verdict, UNDECIDED)
    elif arrival.get("received") is not True or not _finite_ms(arrival.get("sse_received_at_ms")):
        reasons.append("missing_arrival")
        window["missing"].append({"layer": "ui_arrival", "keys": ["sse_received_at_ms"]})
        verdict = _worst(verdict, UNDECIDED)

    # ---- UI 渲染：只有到达没有渲染时，不得把到达写成完成 ----
    # 与到达同一条规则：按 Root 所选 attempt 关联取渲染记录，不取列表首项。
    render = _pick_attempt_event(renders, attempt_id)
    window["layers"]["ui_render"] = render
    if not render_file_present:
        reasons.append("missing_source")
        window["missing"].append({"layer": "ui_render", "keys": []})
        verdict = _worst(verdict, UNDECIDED)
    elif render is None:
        if renders:
            # Root 点了 a2，渲染却只挂在 a1：即使 UI 不报冲突也必须阻断。
            reasons.append(RENDER_ATTEMPT_MISMATCH)
            window["mismatches"].append({"layer": "ui_render", "keys": ["attempt_id"],
                                         "root_attempt_id": attempt_id,
                                         "render_attempt_id": (renders[0] or {}).get("attempt_id")})
            verdict = _worst(verdict, RED)
        elif not render_mismatch:
            reasons.append("missing_source")
            window["missing"].append({"layer": "ui_render", "keys": []})
            verdict = _worst(verdict, UNDECIDED)
    elif render.get("rendered") is not True or not _finite_ms(render.get("rendered_at_ms")):
        reasons.append("missing_render")
        window["missing"].append({"layer": "ui_render", "keys": ["rendered_at_ms"]})
        verdict = _worst(verdict, FAIL)

    # rendered=true 必须有明确的绘制证据：显式 false 是自相矛盾（RED），
    # 字段整个缺失是证据不足（UNDECIDED），两者都不能记成成功渲染。
    if isinstance(render, dict) and render.get("rendered") is True:
        paint = render.get("paint_evidence")
        if paint is False:
            reasons.append(RENDER_EVIDENCE_CONFLICT)
            window["mismatches"].append({"layer": "ui_render", "keys": ["paint_evidence"],
                                         "rendered": True, "paint_evidence": False})
            verdict = _worst(verdict, RED)
        elif paint is not True:
            reasons.append(RENDER_EVIDENCE_MISSING)
            window["missing"].append({"layer": "ui_render", "keys": ["paint_evidence"]})
            verdict = _worst(verdict, UNDECIDED)

    # ---- UI 渲染归属：记录已按 Root 所选 attempt 选取 ----
    # 跨 attempt 的渲染在上面的选取处已判 ``render_attempt_mismatch``；
    # 这里只剩“记录本身没有 attempt”的情况：缺 attempt 不得默认归属成功。
    if isinstance(render, dict) and render.get("attempt_id") in (None, ""):
        reasons.append("missing_key")
        window["missing"].append({"layer": "ui_render", "keys": ["attempt_id"]})
        verdict = _worst(verdict, UNDECIDED)

    # ---- event_seq：同层重复/倒序不得静默接受 ----
    verdict = _check_event_seq("ui_arrival", arrivals, reasons, window, verdict)
    verdict = _check_event_seq("ui_render", renders, reasons, window, verdict)
    # ---- event_seq 跨层：去重把中间事件丢掉后，分层校验看不到跨层倒序 ----
    if ui_sequence is not None:
        verdict = _check_cross_layer_seq(ui_sequence, reasons, window, verdict)

    # ---- Root 终态 ----
    root_status = (root_event or {}).get("status")
    root_missing = root_event is None or root_status in (None, "missing")
    if root_missing:
        reasons.append("root_terminal_missing")
        window["missing"].append({"layer": "root_decision", "keys": []})
        if roots or turn.get("root_deadline_reached") or turn.get("request_initiated"):
            # 已发起且等满期限仍无结算 => FAIL（未闭），不是 NOT_RUN
            verdict = _worst(verdict, FAIL)
        else:
            verdict = _worst(verdict, UNDECIDED)
    else:
        success = len(roots) == 1 and root_status in ("completed", "success")

    # ---- 取消三分：各自独立终态，任一都不写 success ----
    cancel = turn.get("cancel") or {}
    cancel_kind = cancel.get("kind")
    if cancel_kind:
        success = False
        window["observations"].append({"cancel_kind": cancel_kind,
                                       "at_ms": cancel.get("at_ms")})
        if cancel_kind == "business_rejected":
            reasons.append("business_rejected")
            if root_status not in ("rejected", "completed"):
                verdict = _worst(verdict, RED)
        elif cancel_kind == "root_cancelled":
            reasons.append("root_cancelled")
            if root_status != "cancelled":
                verdict = _worst(verdict, RED)
        elif cancel_kind == "client_disconnect":
            reasons.append("client_disconnect")
            if root_missing:
                # 客户端腿只证明客户端不再接收；根腿缺失已按 FAIL 记，不用断连替根
                verdict = _worst(verdict, FAIL)
        else:
            reasons.append("cancel_unknown")
            verdict = _worst(verdict, RED)

    # ---- 辅助完成信号：不是根终态 ----
    selected_ctrls = [event for event in ctrls if attempt_id and event.get("attempt_id") == attempt_id]
    if len(selected_ctrls) > 1:
        reasons.append("optional_signal_duplicated")
        window["observations"].append({"ctrl_signals": len(selected_ctrls),
                                       "controller": [c.get("controller") for c in selected_ctrls],
                                       "scheduler": [c.get("scheduler") for c in selected_ctrls]})
    unbound_ctrls = [event for event in ctrls if event not in selected_ctrls]
    if unbound_ctrls:
        window["observations"].append({"ctrl_unbound_attempt_ids": _attempt_ids(unbound_ctrls),
                                       "ctrl_unbound_count": len(unbound_ctrls),
                                       "root_attempt_id": attempt_id})
    if not selected_ctrls:
        reasons.append("optional_signal_missing")

    for ctrl_signal in selected_ctrls:
        controller, scheduler = ctrl_signal.get("controller"), ctrl_signal.get("scheduler")
        window["observations"].append({"controller": controller, "scheduler": scheduler})
        if controller != scheduler:
            reasons.append("ctrl_signal_asymmetric")
            verdict = _worst(verdict, UNDECIDED)
        ctrl_status = ctrl_signal.get("status")
        if ctrl_status and root_status and ctrl_status != root_status:
            reasons.append("terminal_conflict")
            verdict = _worst(verdict, RED)
        ctrl_at = ctrl_signal.get("at_ms")
        root_at = (root_event or {}).get("at_ms")
        if isinstance(ctrl_at, (int, float)) and isinstance(root_at, (int, float)):
            window["observations"].append({"ctrl_before_root": ctrl_at < root_at})

    # ---- UI 文案与根字段冲突：单列 ui_text_conflict ----
    if len(roots) == 1 and root_status not in (None, "missing") and render is not None:
        if _is_completion_text(render.get("text")) and not success:
            reasons.append("ui_text_conflict")
            verdict = _worst(verdict, RED)

    # ---- 顺序：事件因果 + 时钟误差，不按墙钟重排 ----
    local_chains = (
        ("model_stream_end", "root_decision", "gateway_write"),
        ("ui_arrival", "ui_render"),
    )
    local_times = {layer: _monotonic(window["layers"][layer])
                   for chain in local_chains for layer in chain}
    missing_clock = [layer for layer, value in local_times.items()
                     if value is None and window["layers"][layer] is not None]
    if missing_clock:
        reasons.append("missing_source")
        for layer in missing_clock:
            window["missing"].append({"layer": layer, "keys": ["monotonic_ms"]})
        verdict = _worst(verdict, UNDECIDED)

    ordering = "UNDETERMINED" if None in local_times.values() else "CAUSAL"
    for chain in local_chains:
        known_times = [local_times[layer] for layer in chain if local_times[layer] is not None]
        if known_times != sorted(known_times):
            ordering = "VIOLATION"
            reasons.append("causality_violation")
            verdict = _worst(verdict, RED)

    cross_machine = any((record or {}).get("clock_domain") == "client"
                        for record in (arrival, render))
    bound_valid = isinstance(clock_offset_bound, (list, tuple)) and len(clock_offset_bound) == 2 \
        and all(_finite_ms(value) for value in clock_offset_bound) \
        and clock_offset_bound[0] <= clock_offset_bound[1]
    cross_ordering = "CAUSAL"
    if cross_machine and clock_offset_bound is None:
        cross_ordering = "UNDETERMINED"
        reasons.append("clock_offset_undetermined")
        window["observations"].append({"clock_offset_bound": "missing"})
        verdict = _worst(verdict, UNDECIDED)
    elif cross_machine and not bound_valid:
        cross_ordering = "UNDETERMINED"
        reasons.append(CLOCK_BOUND_INVALID)
        window["observations"].append({"clock_offset_bound": clock_offset_bound,
                                       "clock_bound_valid": False})
        verdict = _worst(verdict, UNDECIDED)
    elif cross_machine:
        low, high = clock_offset_bound
        # 跨端先后必须用「事件自带时间 + 偏移区间」求证：客户端到达 vs 服务端 gateway 写出。
        client_wall = (arrival or {}).get("sse_received_at_ms")
        server_wall = (gateway or {}).get("at_ms")
        order = _cross_order(client_wall, server_wall, low, high)
        window["observations"].append({"clock_offset_bound": [low, high],
                                       "client_wall_ms": client_wall,
                                       "server_wall_ms": server_wall,
                                       "cross_order": order})
        if order == "before":
            ordering = "VIOLATION"
            reasons.append("causality_violation")
            verdict = _worst(verdict, RED)
        elif order != "after":
            # 区间覆盖两端差值（含端点）或缺时间：顺序不可判定。
            cross_ordering = "UNDETERMINED"
            reasons.append("clock_offset_undetermined")
            if order == "missing":
                window["missing"].append({"layer": "cross_clock", "keys": ["event_time"]})
            verdict = _worst(verdict, UNDECIDED)

    window["ordering"] = cross_ordering if ordering == "CAUSAL" else ordering
    return {"turn_id": turn.get("turn_id"), "verdict": verdict,
            "reasons": sorted(set(reasons)), "success": success, "window": window}


UI_KEY_MAP = {
    "sessionId": "session_id",
    "turnId": "turn_id",
    "requestId": "request_id",
    "traceId": "trace_id",
    "attemptId": "attempt_id",
    "locatorId": "locator_id",
    "monotonicMs": "monotonic_ms",
}
UI_TIME_MAP = {"sse_received_at": "sse_received_at_ms", "rendered_at": "rendered_at_ms"}
UI_FLAG_MAP = {
    "received": "received",
    "rendered": "rendered",
    "text": "text",
    "uiTextConflict": "ui_text_conflict",
    "turnBinding": "turn_binding",
    "paintEvidence": "paint_evidence",
    "unrenderedReason": "unrendered_reason",
    "identityConflict": "identity_conflict",
    "conflictKeys": "conflict_keys",
    "eventSeq": "event_seq",
    "traceSampled": "trace_sampled",
}


def ui_snapshot_to_events(snapshot) -> dict:
    """UI 原生记录 → 求值器证据事件的**唯一转换入口**（一处实现，不在别处复制映射）。

    UI 侧输出 camelCase 身份与 ``sse_received_at`` / ``rendered_at``；
    求值器读 snake_case 身份与 ``*_at_ms``。本函数负责这一次转换，
    并把 UI 记录标记为客户端时钟域。缺身份键不伪造，原样留给求值器判 ``missing_key``。
    """
    arrival: list[dict] = []
    render: list[dict] = []
    # 原始采集顺序（未按层拆分）：跨层 event_seq 校验需要它，层内列表会丢掉跨层先后。
    sequence: list[dict] = []
    problems: list[dict] = []
    for record in snapshot or []:
        layer = record.get("layer")
        target = arrival if layer == "ui_arrival" else render if layer == "ui_render" else None
        if target is None:
            problems.append({"reason": "unknown_layer", "layer": layer})
            continue
        event: dict = {}
        for source_key, target_key in UI_KEY_MAP.items():
            if record.get(source_key) is not None:
                event[target_key] = record[source_key]
        for source_key, target_key in UI_TIME_MAP.items():
            if record.get(source_key) is not None:
                event[target_key] = record[source_key]
        for source_key, target_key in UI_FLAG_MAP.items():
            if record.get(source_key) is not None:
                event[target_key] = record[source_key]
        event["layer"] = layer
        event["clock_domain"] = record.get("clock_domain") or "client"
        missing = [key for key in PARENT_KEYS if not event.get(key)]
        if missing:
            problems.append({"reason": "missing_key", "layer": layer, "keys": missing})
        # 附属键按“键是否存在”判缺：false 是有效值，不得当缺失。
        # 原因码按最小字段契约：trace_sampled 缺值记 missing_source，不并成身份键的 missing_key。
        missing_aux = [key for key in AUX_KEYS if key not in event]
        if missing_aux:
            problems.append({"reason": "missing_source", "layer": layer, "keys": missing_aux})
        target.append(event)
        sequence.append(event)
    return {"arrival": arrival, "render": render, "sequence": sequence,
            "problems": problems}


def evaluate_run(run_dir, clock_offset_bound=None, ui_snapshot=None) -> dict:
    """Evaluate one evidence directory. No service is started, no clock is invented.

    ``ui_snapshot`` 传入 UI 原生记录时走唯一转换入口，避免 camelCase / ``*_at``
    直接喂进来被判成 ``missing_arrival`` / ``missing_render``。
    """
    root = Path(run_dir)
    timeline = _load(root, "timeline.json")
    if not timeline or not timeline.get("turns"):
        return {"verdict": NOT_RUN, "reasons": [], "turns": [],
                "note": "没有 timeline 轮次：未执行，不是 FAIL"}

    root_events = _events(_load(root, "root-terminal.json"))
    ctrl_events = _events(_load(root, "ctrl-signal.json"))
    ui_sequence = None
    if ui_snapshot is not None:
        converted = ui_snapshot_to_events(ui_snapshot)
        arrival_events = converted["arrival"]
        render_events = converted["render"]
        ui_sequence = converted["sequence"]
        render_file_present = True
    else:
        arrival_events = _events(_load(root, "ui-arrival.json"))
        render_events = _events(_load(root, "ui-render.json"))
        render_file_present = (root / "ui-render.json").exists()

    run_session = timeline.get("session_id")
    turns = []
    overall = PASS
    all_turns = timeline.get("turns") or []
    for turn in all_turns:
        foreign = []
        for other in all_turns:
            if other is turn:
                continue
            identity = {key: other.get(key) for key in PARENT_KEYS}
            identity["session_id"] = other.get("session_id") or run_session
            foreign.append(identity)
        result = _evaluate_turn(turn, root_events, ctrl_events, arrival_events,
                                render_events, clock_offset_bound, render_file_present,
                                run_session, foreign, ui_sequence=ui_sequence)
        turns.append(result)
        overall = _worst(overall, result["verdict"])

    return {"verdict": overall, "turns": turns,
            "reasons": sorted({reason for turn in turns for reason in turn["reasons"]})}
