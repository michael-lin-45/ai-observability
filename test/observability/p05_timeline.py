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
from pathlib import Path

PASS, RED, FAIL, UNDECIDED, WAITING_SOURCE, NOT_RUN = (
    "PASS", "RED", "FAIL", "UNDECIDED", "WAITING_SOURCE", "NOT_RUN"
)

PARENT_KEYS = ("session_id", "turn_id", "request_id", "trace_id")
LAYERS = ("model_stream_end", "root_decision", "gateway_write", "ui_arrival", "ui_render")
COMPLETION_WORDS = ("已完成", "完成", "成功", "success", "completed")
SEVERITY = {PASS: 0, WAITING_SOURCE: 1, UNDECIDED: 2, FAIL: 3, RED: 4}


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


def _event_for(events: list[dict], turn: dict) -> list[dict]:
    """Exact turn identity only; never match by adjacent time or array index."""
    return [event for event in events
            if event.get("turn_id") == turn.get("turn_id")
            and event.get("request_id") == turn.get("request_id")
            and event.get("trace_id") == turn.get("trace_id")]


def _missing_keys(record: dict) -> list[str]:
    return [key for key in PARENT_KEYS if not record.get(key)]


def _is_completion_text(text) -> bool:
    if not isinstance(text, str):
        return False
    return any(word in text for word in COMPLETION_WORDS)


def _monotonic(record: dict):
    if not isinstance(record, dict):
        return None
    value = record.get("monotonic_ms")
    return value if isinstance(value, (int, float)) else None


def _attempt_for(turn: dict, root_event: dict | None) -> dict | None:
    attempts = turn.get("attempts") or []
    wanted = (root_event or {}).get("attempt_id")
    if wanted:
        for attempt in attempts:
            if attempt.get("attempt_id") == wanted:
                return attempt
    for attempt in reversed(attempts):
        if attempt.get("status") in ("completed", "success"):
            return attempt
    return attempts[-1] if attempts else None


def _worst(current: str, candidate: str) -> str:
    return candidate if SEVERITY.get(candidate, 0) > SEVERITY.get(current, 0) else current


def _evaluate_turn(turn: dict, root_events: list[dict], ctrl_events: list[dict],
                   arrival_events: list[dict], render_events: list[dict],
                   clock_offset_bound, render_file_present: bool) -> dict:
    reasons: list[str] = []
    verdict = PASS
    success = False
    window = {"missing": [], "layers": {}, "attempts": [], "observations": []}

    # ---- 绑定键：每层必须带齐父请求键；缺键即缺源，不做邻近匹配 ----
    roots = _event_for(root_events, turn)
    arrivals = _event_for(arrival_events, turn)
    renders = _event_for(render_events, turn)
    ctrls = _event_for(ctrl_events, turn)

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

    root_event = roots[0] if roots else None
    attempt = _attempt_for(turn, root_event)
    if attempt is None:
        reasons.append("missing_source")
        window["missing"].append({"layer": "model_stream_end", "keys": ["attempt_id"]})
        return {"turn_id": turn.get("turn_id"), "verdict": UNDECIDED,
                "reasons": reasons, "success": False, "window": window}

    window["attempts"].append({"attempt_id": attempt.get("attempt_id"), "status": attempt.get("status")})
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

    if gateway is None:
        reasons.append("missing_source")
        window["missing"].append({"layer": "gateway_write", "keys": []})
        verdict = _worst(verdict, UNDECIDED)
        window["layers"]["ui_arrival"] = arrivals[0] if arrivals else None
        window["layers"]["ui_render"] = renders[0] if renders else None
        return {"turn_id": turn.get("turn_id"), "verdict": verdict,
                "reasons": reasons, "success": False, "window": window}

    missing = _missing_keys(gateway)
    if missing:
        reasons.append("missing_key")
        window["missing"].append({"layer": "gateway_write", "keys": missing})
        verdict = _worst(verdict, UNDECIDED)

    # ---- UI 到达：只认客户端到达字段，gateway 写出不得顶替 ----
    arrival = arrivals[0] if arrivals else None
    window["layers"]["ui_arrival"] = arrival
    if arrival is None:
        reasons.append("missing_source")
        window["missing"].append({"layer": "ui_arrival", "keys": []})
        verdict = _worst(verdict, UNDECIDED)
    elif arrival.get("received") is not True or arrival.get("sse_received_at_ms") is None:
        reasons.append("missing_arrival")
        window["missing"].append({"layer": "ui_arrival", "keys": ["sse_received_at_ms"]})
        verdict = _worst(verdict, UNDECIDED)

    # ---- UI 渲染：只有到达没有渲染时，不得把到达写成完成 ----
    render = renders[0] if renders else None
    window["layers"]["ui_render"] = render
    if not render_file_present:
        reasons.append("missing_source")
        window["missing"].append({"layer": "ui_render", "keys": []})
        verdict = _worst(verdict, UNDECIDED)
    elif render is None:
        reasons.append("missing_source")
        window["missing"].append({"layer": "ui_render", "keys": []})
        verdict = _worst(verdict, UNDECIDED)
    elif render.get("rendered") is not True or render.get("rendered_at_ms") is None:
        reasons.append("missing_render")
        window["missing"].append({"layer": "ui_render", "keys": ["rendered_at_ms"]})
        verdict = _worst(verdict, FAIL)

    # ---- Root 终态 ----
    if len(roots) > 1:
        reasons.append("terminal_conflict")
        verdict = _worst(verdict, RED)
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
        success = root_status in ("completed", "success")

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
    ctrl_signal = None
    if len(ctrls) > 1:
        ctrl_signal = ctrls[0]
        reasons.append("optional_signal_duplicated")
        window["observations"].append({"ctrl_signals": len(ctrls),
                                       "controller": [c.get("controller") for c in ctrls],
                                       "scheduler": [c.get("scheduler") for c in ctrls]})
    elif ctrls:
        ctrl_signal = ctrls[0]
    else:
        reasons.append("optional_signal_missing")

    if ctrl_signal:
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
    if root_status not in (None, "missing") and render is not None:
        if _is_completion_text(render.get("text")) and not success:
            reasons.append("ui_text_conflict")
            verdict = _worst(verdict, RED)

    # ---- 顺序：事件因果 + 时钟误差，不按墙钟重排 ----
    ordering = "CAUSAL"
    server_times = [_monotonic(model_end), _monotonic(root_event), _monotonic(gateway)]
    if all(value is not None for value in server_times) and server_times != sorted(server_times):
        ordering = "VIOLATION"
        reasons.append("causality_violation")
        verdict = _worst(verdict, RED)
    client_times = [_monotonic(arrival), _monotonic(render)]
    if all(value is not None for value in client_times) and client_times != sorted(client_times):
        ordering = "VIOLATION"
        reasons.append("causality_violation")
        verdict = _worst(verdict, RED)

    if clock_offset_bound is not None and isinstance(clock_offset_bound, (list, tuple)) and len(clock_offset_bound) == 2:
        low, high = clock_offset_bound
        cross_machine = any((record or {}).get("clock_domain") == "client"
                            for record in (arrival, render))
        if not cross_machine or (low == 0 and high == 0):
            # 同一时钟域或偏差区间退化为确定零：按单调字段判因果
            ordering = "CAUSAL"
        else:
            window["observations"].append({"clock_offset_bound": [low, high]})
            if low <= 0 <= high:
                # 偏移区间跨零：跨机先后顺序 UNDETERMINED，原始乱序字段保留
                ordering = "UNDETERMINED"
                reasons.append("clock_offset_undetermined")
                verdict = _worst(verdict, UNDECIDED)
            elif low > 0:
                ordering = "CAUSAL"
            else:
                ordering = "UNDETERMINED"
                reasons.append("clock_offset_undetermined")
                verdict = _worst(verdict, UNDECIDED)

    window["ordering"] = ordering
    return {"turn_id": turn.get("turn_id"), "verdict": verdict,
            "reasons": sorted(set(reasons)), "success": success, "window": window}


def evaluate_run(run_dir, clock_offset_bound=None) -> dict:
    """Evaluate one evidence directory. No service is started, no clock is invented."""
    root = Path(run_dir)
    timeline = _load(root, "timeline.json")
    if not timeline or not timeline.get("turns"):
        return {"verdict": NOT_RUN, "reasons": [], "turns": [],
                "note": "没有 timeline 轮次：未执行，不是 FAIL"}

    root_events = _events(_load(root, "root-terminal.json"))
    ctrl_events = _events(_load(root, "ctrl-signal.json"))
    arrival_events = _events(_load(root, "ui-arrival.json"))
    render_events = _events(_load(root, "ui-render.json"))
    render_file_present = (root / "ui-render.json").exists()

    turns = []
    overall = PASS
    for turn in timeline.get("turns") or []:
        result = _evaluate_turn(turn, root_events, ctrl_events, arrival_events,
                                render_events, clock_offset_bound, render_file_present)
        turns.append(result)
        overall = _worst(overall, result["verdict"])

    return {"verdict": overall, "turns": turns,
            "reasons": sorted({reason for turn in turns for reason in turn["reasons"]})}
