#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""P05 10 条 + P05a 6 条组件用例（注入缝在证据目录，不启动服务、不产生运行态证据）。

判定纪律：
* 正控应 PASS；负控的预期 RED / FAIL / UNDECIDED 由本套件断言判为“用例 PASS”。
* 整套 undecided 只统计“正控应 PASS 却无定论”的用例，负控不混入。
* 未执行的轮次才记 NOT_RUN；已发起且等满期限缺根终态记 FAIL（未闭）。
"""

from __future__ import annotations

import argparse
import json
import shutil
import sys
import tempfile
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

from p05_timeline import evaluate_run  # noqa: E402

PASS, RED, FAIL, UNDECIDED = "PASS", "RED", "FAIL", "UNDECIDED"


def identity(turn="t1", request="r1", trace="tr1", session="s1"):
    return {"session_id": session, "turn_id": turn, "request_id": request, "trace_id": trace}


def attempt(aid="a1", status="completed", model_ms=100, gateway_ms=300, gateway_keys=True,
            turn="t1", request="r1", trace="tr1", model_end=True, gateway_attempt=True,
            gateway_session=None, model_end_keys=None):
    gateway = {"at_ms": gateway_ms, "monotonic_ms": gateway_ms}
    if gateway_attempt:
        gateway["attempt_id"] = aid
    if gateway_keys:
        gateway.update(identity(turn, request, trace))
    if gateway_session:
        gateway["session_id"] = gateway_session
    item = {"attempt_id": aid, "status": status, "gateway_write": gateway}
    if model_end:
        end = {"attempt_id": aid, "at_ms": model_ms, "monotonic_ms": model_ms}
        end.update(identity(turn, request, trace))
        if model_end_keys:
            end.update(model_end_keys)
        item["model_stream_end"] = end
    return item


def root_event(status="completed", at_ms=200, aid="a1", turn="t1", request="r1", trace="tr1"):
    event = identity(turn, request, trace)
    event.update({"attempt_id": aid, "status": status, "at_ms": at_ms, "monotonic_ms": at_ms})
    return event


def ui_event(kind, rendered=True, at_ms=450, text="余额查询已完成", aid="a1", turn="t1",
             request="r1", trace="tr1", paint=True, received_ms=400):
    event = identity(turn, request, trace)
    event.update({"attempt_id": aid})
    if kind == "arrival":
        event.update({"received": True, "sse_received_at_ms": received_ms, "monotonic_ms": 450,
                      "clock_domain": "client"})
    else:
        event.update({"rendered": rendered, "rendered_at_ms": at_ms, "monotonic_ms": at_ms,
                      "text": text, "clock_domain": "client"})
        if paint is not None:
            event["paint_evidence"] = paint
    return event


def ctrl_event(controller=1, scheduler=1, at_ms=200, status=None, turn="t1", request="r1", trace="tr1",
               aid="a1"):
    event = identity(turn, request, trace)
    event.update({"controller": controller, "scheduler": scheduler, "at_ms": at_ms, "attempt_id": aid})
    if status:
        event["status"] = status
    return event


def write_run(root: Path, *, turns, roots, ctrls=(), arrivals=(), renders=(), render_file=True):
    root.mkdir(parents=True, exist_ok=True)
    (root / "timeline.json").write_text(json.dumps({"session_id": "s1", "turns": turns}, ensure_ascii=False), encoding="utf-8")
    (root / "root-terminal.json").write_text(json.dumps({"events": roots}, ensure_ascii=False), encoding="utf-8")
    (root / "ctrl-signal.json").write_text(json.dumps({"events": list(ctrls)}, ensure_ascii=False), encoding="utf-8")
    (root / "ui-arrival.json").write_text(json.dumps({"events": list(arrivals)}, ensure_ascii=False), encoding="utf-8")
    if render_file:
        (root / "ui-render.json").write_text(json.dumps({"events": list(renders)}, ensure_ascii=False), encoding="utf-8")
    return root


def healthy_turn(status="completed", aid="a1", cancel=None, deadline=False):
    turn = {
        "turn_id": "t1", "request_id": "r1", "trace_id": "tr1",
        "attempts": [attempt(aid=aid, status="completed")],
        "cancel": cancel or {},
        "root_deadline_reached": deadline,
    }
    return turn


def turn_with(attempt_obj):
    return {"turn_id": "t1", "request_id": "r1", "trace_id": "tr1",
            "attempts": [attempt_obj], "cancel": {}, "root_deadline_reached": False}


def healthy_evidence():
    return {
        "turns": [healthy_turn()],
        "roots": [root_event()],
        "ctrls": [ctrl_event()],
        "arrivals": [ui_event("arrival")],
        "renders": [ui_event("render")],
    }


def run_case(builder):
    with tempfile.TemporaryDirectory(prefix="p05-case-") as tmp:
        return builder(Path(tmp))


# ---- P05 时间线 ----

def case_a01(tmp):
    return evaluate_run_dict(write_run(tmp, **healthy_evidence()), [0, 0])


def case_a02(tmp):
    ev = healthy_evidence()
    ev["turns"] = [
        healthy_turn(),
        {"turn_id": "t2", "request_id": "r2", "trace_id": "tr2",
         "attempts": [attempt(aid="a2", model_ms=500, gateway_ms=700, turn="t2", request="r2", trace="tr2")],
         "cancel": {}, "root_deadline_reached": False},
    ]
    ev["roots"] = [root_event(), root_event(at_ms=600, aid="a2", turn="t2", request="r2", trace="tr2")]
    ev["ctrls"] = [ctrl_event(), ctrl_event(at_ms=600, turn="t2", request="r2", trace="tr2", aid="a2")]
    ev["arrivals"] = [ui_event("arrival"),
                      ui_event("arrival", aid="a2", turn="t2", request="r2", trace="tr2",
                               received_ms=800)]
    ev["renders"] = [ui_event("render"),
                     ui_event("render", aid="a2", turn="t2", request="r2", trace="tr2", at_ms=850)]
    return evaluate_run_dict(write_run(tmp, **ev), [0, 0])


def case_a03_v1(tmp):
    ev = healthy_evidence()
    return evaluate_run_dict(write_run(tmp, **ev, render_file=False), [0, 0])


def case_a03_v2(tmp):
    ev = healthy_evidence()
    broken = ui_event("arrival")
    broken["received"] = False
    broken.pop("sse_received_at_ms")
    broken.pop("monotonic_ms")
    ev["arrivals"] = [broken]
    return evaluate_run_dict(write_run(tmp, **ev), [0, 0])


def case_a04(tmp):
    ev = healthy_evidence()
    ev["turns"] = [healthy_turn(status="missing", cancel={"kind": "client_disconnect", "at_ms": 180}, deadline=True)]
    ev["roots"] = []
    broken = ui_event("arrival")
    broken["received"] = False
    broken.pop("sse_received_at_ms")
    broken.pop("monotonic_ms")
    ev["arrivals"] = [broken]
    ev["renders"] = [ui_event("render", rendered=False, at_ms=None, text="")]
    return evaluate_run_dict(write_run(tmp, **ev), [0, 0])


def case_a05_v1(tmp):
    ev = healthy_evidence()
    ev["roots"] = [root_event(status="rejected", at_ms=210)]
    ev["turns"] = [healthy_turn(cancel={"kind": "business_rejected", "at_ms": 220})]
    ev["renders"] = [ui_event("render", text="业务已拒绝")]
    return evaluate_run_dict(write_run(tmp, **ev), [0, 0])


def case_a05_v2(tmp):
    ev = healthy_evidence()
    ev["roots"] = [root_event(status="cancelled", at_ms=210)]
    ev["turns"] = [healthy_turn(cancel={"kind": "root_cancelled", "at_ms": 220})]
    ev["renders"] = [ui_event("render", text="已取消")]
    return evaluate_run_dict(write_run(tmp, **ev), [0, 0])


def case_a06(tmp):
    ev = healthy_evidence()
    ev["turns"] = [{
        "turn_id": "t1", "request_id": "r1", "trace_id": "tr1",
        "attempts": [
            attempt(aid="a1", status="failed", model_ms=90, gateway_ms=120),
            attempt(aid="a2", status="completed", model_ms=200, gateway_ms=350),
        ],
        "cancel": {}, "root_deadline_reached": False,
    }]
    ev["roots"] = [root_event(aid="a2", at_ms=260)]
    ev["arrivals"] = [ui_event("arrival", aid="a2")]
    ev["renders"] = [ui_event("render", aid="a2")]
    return evaluate_run_dict(write_run(tmp, **ev), [0, 0])


def case_a07_v1(tmp):
    """负控：偏移区间 [-500,500] 覆盖两端差值（客户端 400 / 服务端 300），跨端顺序不可判定。"""
    return evaluate_run_dict(write_run(tmp, **healthy_evidence()), [-500, 500])


def case_a07_v2(tmp):
    return evaluate_run_dict(write_run(tmp, **healthy_evidence()), [5, 25])


def case_a08(tmp):
    ev = healthy_evidence()
    ev["turns"] = [{
        "turn_id": "t1", "request_id": "r1", "trace_id": "tr1",
        "attempts": [attempt(gateway_keys=False)],
        "cancel": {}, "root_deadline_reached": False,
    }]
    return evaluate_run_dict(write_run(tmp, **ev), [0, 0])


def case_a09(tmp):
    ev = healthy_evidence()
    ev["renders"] = [ui_event("render", rendered=False, at_ms=None)]
    return evaluate_run_dict(write_run(tmp, **ev), [0, 0])


def case_a10(tmp):
    ev = healthy_evidence()
    ev["roots"] = [root_event(status="error")]
    ev["renders"] = [ui_event("render", text="办理已完成")]
    return evaluate_run_dict(write_run(tmp, **ev), [0, 0])


# ---- 外部复核的五种篡改：全部必须红，不得 PASS ----

def case_a11(tmp):
    """篡改 1：UI 记录改成其他 session，父请求键仍相同。"""
    ev = healthy_evidence()
    foreign_arrival = ui_event("arrival")
    foreign_arrival["session_id"] = "s9"
    foreign_render = ui_event("render")
    foreign_render["session_id"] = "s9"
    ev["arrivals"] = [foreign_arrival]
    ev["renders"] = [foreign_render]
    return evaluate_run_dict(write_run(tmp, **ev), [0, 0])


def case_a12(tmp):
    """篡改 2：UI 记录属于其他 attempt，轮次与请求键仍相同。"""
    ev = healthy_evidence()
    ev["arrivals"] = [ui_event("arrival", aid="a9")]
    ev["renders"] = [ui_event("render", aid="a9")]
    return evaluate_run_dict(write_run(tmp, **ev), [0, 0])


def case_a13(tmp):
    """篡改 3：Root 引用不存在的 attempt，不得回退到别的 attempt。"""
    ev = healthy_evidence()
    ev["roots"] = [root_event(aid="a9")]
    return evaluate_run_dict(write_run(tmp, **ev), [0, 0])


def case_a14(tmp):
    """篡改 4：删除 model_stream_end，不得凭后续因果链推断通过。"""
    ev = healthy_evidence()
    ev["turns"] = [{
        "turn_id": "t1", "request_id": "r1", "trace_id": "tr1",
        "attempts": [attempt(model_end=False)],
        "cancel": {}, "root_deadline_reached": False,
    }]
    return evaluate_run_dict(write_run(tmp, **ev), [0, 0])


def case_a15(tmp):
    """篡改 5：不提供跨端时钟偏移界，不得默认按因果成立。"""
    return evaluate_run_dict(write_run(tmp, **healthy_evidence()), None)


# ---- 复核第二轮：模型结束层 / gateway 层 / 渲染证据 ----

def case_a16(tmp):
    """篡改 6：gateway_write 的 session_id 换成别的会话，其余键不变。"""
    ev = healthy_evidence()
    ev["turns"] = [turn_with(attempt(gateway_session="s9"))]
    return evaluate_run_dict(write_run(tmp, **ev), [0, 0])


def case_a17(tmp):
    """篡改 7：model_stream_end 携带别的 request / session。"""
    ev = healthy_evidence()
    ev["turns"] = [turn_with(attempt(model_end_keys={"request_id": "r9", "session_id": "s9"}))]
    return evaluate_run_dict(write_run(tmp, **ev), [0, 0])


def case_a18(tmp):
    """篡改 8：gateway_write 缺 attempt_id，不得补默认值蒙混。"""
    ev = healthy_evidence()
    ev["turns"] = [turn_with(attempt(gateway_attempt=False))]
    return evaluate_run_dict(write_run(tmp, **ev), [0, 0])


def case_a19(tmp):
    """篡改 9：渲染记录 rendered=true 但 paint_evidence=false，必须自相矛盾判红。"""
    ev = healthy_evidence()
    ev["renders"] = [ui_event("render", paint=False)]
    return evaluate_run_dict(write_run(tmp, **ev), [0, 0])


def case_a20(tmp):
    """篡改 10：rendered=true 但缺 paint_evidence 字段，不得 PASS（缺字段即阻断）。"""
    ev = healthy_evidence()
    render = ui_event("render")
    render.pop("paint_evidence", None)
    ev["renders"] = [render]
    return evaluate_run_dict(write_run(tmp, **ev), [0, 0])


def case_a21(tmp):
    """篡改 11：时钟偏移界 start > end（[5,1]）不是合法区间，必须 UNDECIDED。"""
    return evaluate_run_dict(write_run(tmp, **healthy_evidence()), [5, 1])


def case_a22(tmp):
    """篡改 12：模型结束缺源 + 渲染冲突同时存在，两条原因都要在结果里（不得被短路吞掉）。"""
    ev = healthy_evidence()
    ev["turns"] = [turn_with(attempt(model_end=False))]
    ev["renders"] = [ui_event("render", paint=False)]
    return evaluate_run_dict(write_run(tmp, **ev), [0, 0])


def case_a23(tmp):
    """篡改 13：UI 把异 attempt 终态洗回首 attempt，冲突码必须进结果，不得静默 PASS。"""
    ev = healthy_evidence()
    ev["turns"] = [{
        "turn_id": "t1", "request_id": "r1", "trace_id": "tr1",
        "attempts": [attempt(aid="a1"), attempt(aid="a2")],
        "cancel": {}, "root_deadline_reached": False,
    }]
    ev["roots"] = [root_event(aid="a2")]
    ev["renders"] = [dict(ui_event("render", aid="a1"), identity_conflict=True,
                          conflict_keys=["attempt_id"], event_seq=2)]
    return evaluate_run_dict(write_run(tmp, **ev), [0, 0])


def case_a24(tmp):
    """负控：Root 选 a2、UI 只有 a1 渲染且不带冲突标记，求值侧必须独立阻断。"""
    ev = healthy_evidence()
    ev["turns"] = [{
        "turn_id": "t1", "request_id": "r1", "trace_id": "tr1",
        "attempts": [attempt(aid="a1"), attempt(aid="a2", model_ms=200, gateway_ms=350)],
        "cancel": {}, "root_deadline_reached": False,
    }]
    ev["roots"] = [root_event(aid="a2", at_ms=260)]
    ev["arrivals"] = [ui_event("arrival", aid="a1")]
    ev["renders"] = [ui_event("render", aid="a1")]
    return evaluate_run_dict(write_run(tmp, **ev), [0, 0])


def case_a25(tmp):
    """负控：UI 渲染层 event_seq 重复（2,2），不得静默接受。"""
    ev = healthy_evidence()
    ev["renders"] = [dict(ui_event("render"), event_seq=2),
                     dict(ui_event("render"), event_seq=2)]
    return evaluate_run_dict(write_run(tmp, **ev), [0, 0])


def case_a26(tmp):
    """负控：UI 渲染层 event_seq 倒序（3,1），不得静默接受。"""
    ev = healthy_evidence()
    ev["renders"] = [dict(ui_event("render"), event_seq=3),
                     dict(ui_event("render"), event_seq=1)]
    return evaluate_run_dict(write_run(tmp, **ev), [0, 0])


# ---- UI 原生输出 → 求值器的唯一转换入口 ----

def ui_snapshot():
    """UI 原生输出：camelCase 身份 + sse_received_at / rendered_at（毫秒）。"""
    return [
        {"layer": "ui_arrival", "sessionId": "s1", "turnId": "t1", "requestId": "r1",
         "traceId": "tr1", "attemptId": "a1", "received": True,
         "sse_received_at": 400, "monotonicMs": 450, "turnBinding": "server"},
        {"layer": "ui_render", "sessionId": "s1", "turnId": "t1", "requestId": "r1",
         "traceId": "tr1", "attemptId": "a1", "rendered": True,
         "rendered_at": 460, "monotonicMs": 460, "text": "余额查询已完成",
         "turnBinding": "server", "paintEvidence": True},
    ]


def _converted_keys():
    from p05_timeline import ui_snapshot_to_events
    converted = ui_snapshot_to_events(ui_snapshot())
    keys = set()
    for event in converted["arrival"] + converted["render"]:
        keys.update(event.keys())
    return keys


def case_ui01(tmp):
    ev = healthy_evidence()
    ev["arrivals"] = []
    ev["renders"] = []
    root = write_run(tmp, **ev)
    return evaluate_run(root, clock_offset_bound=[0, 0], ui_snapshot=ui_snapshot())


def _snapshot_with_trace(value):
    snapshot = ui_snapshot()
    for record in snapshot:
        record["traceSampled"] = value
    return snapshot


def _converted_ui(snapshot):
    from p05_timeline import ui_snapshot_to_events
    return ui_snapshot_to_events(snapshot)


def _converted_ui_events(snapshot):
    converted = _converted_ui(snapshot)
    return converted["arrival"] + converted["render"]


def case_ui02(tmp):
    """正控：trace_sampled 有值随事件透传，true/false 原样保留，不阻断判定。"""
    ev = healthy_evidence()
    ev["arrivals"] = []
    ev["renders"] = []
    root = write_run(tmp, **ev)
    return evaluate_run(root, clock_offset_bound=[0, 0],
                        ui_snapshot=_snapshot_with_trace(True))


def case_ui03(tmp):
    """负控：trace_sampled 缺值只记 missing_source，不补 false 占位。"""
    ev = healthy_evidence()
    ev["arrivals"] = []
    ev["renders"] = []
    root = write_run(tmp, **ev)
    return evaluate_run(root, clock_offset_bound=[0, 0], ui_snapshot=ui_snapshot())


def _ui_snapshot_with_seqs(arrival_seq, render_seq):
    snapshot = ui_snapshot()
    snapshot[0]["eventSeq"] = arrival_seq
    snapshot[1]["eventSeq"] = render_seq
    return snapshot


def case_a27(tmp):
    """负控：跨层 event_seq 倒序（到达 9 → 渲染 2），单层各一条，分层校验看不到。"""
    ev = healthy_evidence()
    ev["arrivals"] = []
    ev["renders"] = []
    root = write_run(tmp, **ev)
    return evaluate_run(root, clock_offset_bound=[0, 0],
                        ui_snapshot=_ui_snapshot_with_seqs(9, 2))


def case_a28(tmp):
    """正控：到达 1 → 渲染 2，跨层序号单调，不得误报。"""
    ev = healthy_evidence()
    ev["arrivals"] = []
    ev["renders"] = []
    root = write_run(tmp, **ev)
    return evaluate_run(root, clock_offset_bound=[0, 0],
                        ui_snapshot=_ui_snapshot_with_seqs(1, 2))


# ---- 多请求：序号按请求作用域分组，不按全局序列判回退 ----

def _ui_identity(turn="t1", request="r1", trace="tr1", aid="a1"):
    return {"sessionId": "s1", "turnId": turn, "requestId": request, "traceId": trace,
            "attemptId": aid, "turnBinding": "server"}


def _ui_pair(turn="t1", request="r1", trace="tr1", arrival_seq=1, render_seq=2,
             aid="a1", received=400, rendered=460, mono_base=400):
    arrival = {**_ui_identity(turn, request, trace, aid), "layer": "ui_arrival",
               "received": True, "sse_received_at": received,
               "monotonicMs": mono_base + 10, "eventSeq": arrival_seq}
    render = {**_ui_identity(turn, request, trace, aid), "layer": "ui_render",
              "rendered": True, "rendered_at": rendered,
              "monotonicMs": mono_base + 20, "text": "余额查询已完成",
              "paintEvidence": True, "eventSeq": render_seq}
    return [arrival, render]


def _two_request_evidence():
    """两个独立请求：t1/r1 与 t2/r2，各自序号 1→2。"""
    ev = healthy_evidence()
    ev["turns"] = [
        healthy_turn(),
        {"turn_id": "t2", "request_id": "r2", "trace_id": "tr2",
         "attempts": [attempt(aid="a2", model_ms=500, gateway_ms=700,
                              turn="t2", request="r2", trace="tr2")],
         "cancel": {}, "root_deadline_reached": False},
    ]
    ev["roots"] = [root_event(),
                   root_event(at_ms=600, aid="a2", turn="t2", request="r2", trace="tr2")]
    ev["ctrls"] = [ctrl_event(),
                   ctrl_event(at_ms=610, turn="t2", request="r2", trace="tr2", aid="a2")]
    ev["arrivals"] = []
    ev["renders"] = []
    return ev


def _two_request_snapshot(order):
    first = _ui_pair()
    second = _ui_pair("t2", "r2", "tr2", aid="a2", received=800, rendered=850,
                      mono_base=800)
    if order == "consecutive":
        return first + second
    # 交错：r1 到达 → r2 到达 → r2 渲染 → r1 渲染
    return [first[0], second[0], second[1], first[1]]


def case_a29(tmp):
    """连续两个请求：各自 1→2，不得把全局 1→2→1→2 判成回退。"""
    root = write_run(tmp, **_two_request_evidence())
    return evaluate_run(root, clock_offset_bound=[0, 0],
                        ui_snapshot=_two_request_snapshot("consecutive"))


def case_a30(tmp):
    """交错两个请求：按请求分组后各 1→2，两个请求都不得被判红。"""
    root = write_run(tmp, **_two_request_evidence())
    return evaluate_run(root, clock_offset_bound=[0, 0],
                        ui_snapshot=_two_request_snapshot("interleaved"))


def case_a31(tmp):
    """同一请求跨 attempt：a1 到达 1、a2 到达 2、a2 渲染 3，按请求计数仍单调。"""
    ev = healthy_evidence()
    ev["turns"] = [{
        "turn_id": "t1", "request_id": "r1", "trace_id": "tr1",
        "attempts": [attempt(aid="a1", status="failed", gateway_ms=400),
                     attempt(aid="a2", model_ms=600, gateway_ms=700)],
        "cancel": {}, "root_deadline_reached": False,
    }]
    ev["roots"] = [root_event(at_ms=650, aid="a2")]
    ev["ctrls"] = [ctrl_event(at_ms=660, aid="a2")]
    ev["arrivals"] = []
    ev["renders"] = []
    root = write_run(tmp, **ev)
    snapshot = [
        {**_ui_identity(aid="a1"), "layer": "ui_arrival", "received": True,
         "sse_received_at": 400, "monotonicMs": 410, "eventSeq": 1},
        {**_ui_identity(aid="a2"), "layer": "ui_arrival", "received": True,
         "sse_received_at": 800, "monotonicMs": 820, "eventSeq": 2},
        {**_ui_identity(aid="a2"), "layer": "ui_render", "rendered": True,
         "rendered_at": 900, "monotonicMs": 910, "text": "余额查询已完成",
         "paintEvidence": True, "eventSeq": 3},
    ]
    return evaluate_run(root, clock_offset_bound=[0, 0], ui_snapshot=snapshot)


def case_clock_boundary(tmp, bound):
    return evaluate_run_dict(write_run(tmp, **healthy_evidence()), bound)


def case_clock_invalid_time(tmp, received_ms=float("inf")):
    ev = healthy_evidence()
    ev["arrivals"][0]["sse_received_at_ms"] = received_ms
    ev["turns"][0]["attempts"][0]["gateway_write"]["at_ms"] = 300.5
    return evaluate_run_dict(write_run(tmp, **ev), [0, 0])


def case_clock_missing_gateway(tmp):
    ev = healthy_evidence()
    ev["turns"][0]["attempts"][0].pop("gateway_write")
    return evaluate_run_dict(write_run(tmp, **ev), [0, 0])


def case_clock_local_violation(tmp):
    ev = healthy_evidence()
    ev["turns"][0]["attempts"][0]["model_stream_end"]["monotonic_ms"] = 250
    return evaluate_run_dict(write_run(tmp, **ev), [0, 0])


def case_missing_monotonic(tmp, layer, *, inverted_gateway=False):
    ev = healthy_evidence()
    selected = ev["turns"][0]["attempts"][0]
    event = {
        "ui_render": ev["renders"][0],
        "root_decision": ev["roots"][0],
        "model_stream_end": selected["model_stream_end"],
    }[layer]
    event.pop("monotonic_ms")
    if inverted_gateway:
        selected["gateway_write"]["monotonic_ms"] = 50 if layer == "root_decision" else 150
    return evaluate_run_dict(write_run(tmp, **ev), [0, 0])


def case_invalid_render_time(tmp, value):
    ev = healthy_evidence()
    ev["renders"][0]["rendered_at_ms"] = value
    return evaluate_run_dict(write_run(tmp, **ev), [0, 0])


def case_purchase_failure_text(tmp, text):
    ev = healthy_evidence()
    ev["roots"] = [root_event(status="rejected", at_ms=210)]
    ev["turns"] = [healthy_turn(cancel={"kind": "business_rejected", "at_ms": 220})]
    ev["renders"] = [ui_event("render", text=text)]
    return evaluate_run_dict(write_run(tmp, **ev), [0, 0])


def case_duplicate_attempt_id(tmp):
    ev = healthy_evidence()
    ev["turns"][0]["attempts"].append(attempt(aid="a1", status="failed"))
    return evaluate_run_dict(write_run(tmp, **ev), [0, 0])


def case_duplicate_root_with_unknown_attempt(tmp):
    ev = healthy_evidence()
    ev["roots"] = [root_event(aid="unknown"), root_event()]
    return evaluate_run_dict(write_run(tmp, **ev), [0, 0])


# ---- P05a 辅助完成信号 ----

def case_p05a_a01(tmp):
    ev = healthy_evidence()
    ev["ctrls"] = []
    return evaluate_run_dict(write_run(tmp, **ev), [0, 0])


def case_p05a_a02(tmp):
    ev = healthy_evidence()
    ev["roots"] = []
    ev["turns"] = [healthy_turn(status="missing", deadline=True)]
    return evaluate_run_dict(write_run(tmp, **ev), [0, 0])


def case_p05a_a03(tmp):
    ev = healthy_evidence()
    ev["ctrls"] = [ctrl_event(status="failed")]
    return evaluate_run_dict(write_run(tmp, **ev), [0, 0])


def case_p05a_later_ctrl_conflict(tmp):
    ev = healthy_evidence()
    ev["ctrls"] = [ctrl_event(status="completed"), ctrl_event(status="failed")]
    return evaluate_run_dict(write_run(tmp, **ev), [0, 0])


def case_p05a_a04(tmp):
    ev = healthy_evidence()
    ev["ctrls"] = [ctrl_event(), ctrl_event()]
    return evaluate_run_dict(write_run(tmp, **ev), [0, 0])


def case_p05a_a05(tmp):
    ev = healthy_evidence()
    ev["ctrls"] = [ctrl_event(at_ms=150)]
    return evaluate_run_dict(write_run(tmp, **ev), [0, 0])


def case_p05a_a06(tmp):
    ev = healthy_evidence()
    ev["ctrls"] = [ctrl_event(controller=1, scheduler=0)]
    return evaluate_run_dict(write_run(tmp, **ev), [0, 0])


def case_p05a_prior_attempt(tmp, *, include_selected=False):
    ev = healthy_evidence()
    ev["turns"][0]["attempts"] = [attempt(aid="a1", status="failed"), attempt(aid="a2")]
    ev["roots"] = [root_event(aid="a2")]
    ev["arrivals"] = [ui_event("arrival", aid="a2")]
    ev["renders"] = [ui_event("render", aid="a2")]
    ev["ctrls"] = [ctrl_event(status="failed", aid="a1")]
    if include_selected:
        ev["ctrls"].append(ctrl_event(status="completed", aid="a2"))
    return evaluate_run_dict(write_run(tmp, **ev), [0, 0])


def case_p05a_unknown_attempt(tmp):
    ev = healthy_evidence()
    ev["ctrls"] = [ctrl_event(aid=None)]
    return evaluate_run_dict(write_run(tmp, **ev), [0, 0])


def evaluate_run_dict(run_dir, bound, ui_snapshot=None):
    if ui_snapshot is None:
        return evaluate_run(run_dir, clock_offset_bound=bound)
    return evaluate_run(run_dir, clock_offset_bound=bound, ui_snapshot=ui_snapshot)


def _reasons(report):
    return set(report.get("reasons") or [])


def _turn(report):
    return (report.get("turns") or [{}])[0]


CASES = [
    # (id, kind, expected verdict, expected reason(s), builder, extra invariant)
    ("P05-A01", "positive", PASS, set(), case_a01,
     lambda r: len(r["turns"]) == 1 and _turn(r)["success"] is True),
    ("P05-A02", "positive", PASS, set(), case_a02,
     lambda r: len(r["turns"]) == 2 and r["turns"][0]["turn_id"] != r["turns"][1]["turn_id"] and all(t["verdict"] == PASS for t in r["turns"])),
    ("P05-A03-v1", "negative", UNDECIDED, {"missing_source"}, case_a03_v1,
     lambda r: _turn(r)["window"]["layers"].get("ui_render") is None),
    ("P05-A03-v2", "negative", UNDECIDED, {"missing_arrival"}, case_a03_v2,
     lambda r: _turn(r)["window"]["layers"].get("ui_arrival", {}).get("sse_received_at_ms") is None),
    ("P05-A04", "negative", FAIL, {"client_disconnect", "root_terminal_missing"}, case_a04,
     lambda r: _turn(r)["success"] is False and any(m["layer"] == "root_decision" for m in _turn(r)["window"]["missing"])),
    ("P05-A05-v1", "negative", PASS, {"business_rejected"}, case_a05_v1,
     lambda r: _turn(r)["success"] is False),
    ("P05-A05-v2", "negative", PASS, {"root_cancelled"}, case_a05_v2,
     lambda r: _turn(r)["success"] is False),
    ("P05-A06", "positive", PASS, {"fallback_success"}, case_a06,
     lambda r: len(_turn(r)["window"]["attempts"]) == 2),
    ("P05-A07-v1", "negative", UNDECIDED, {"clock_offset_undetermined"}, case_a07_v1,
     lambda r: _turn(r)["window"]["ordering"] == "UNDETERMINED"
     and any(o.get("cross_order") == "undetermined" for o in _turn(r)["window"]["observations"])),
    ("P05-A07-v2", "positive", PASS, set(), case_a07_v2,
     lambda r: _turn(r)["window"]["ordering"] == "CAUSAL"),
    ("P05-A08", "negative", UNDECIDED, {"missing_key"}, case_a08,
     lambda r: any(m["layer"] == "gateway_write" for m in _turn(r)["window"]["missing"])),
    ("P05-A09", "negative", FAIL, {"missing_render"}, case_a09,
     lambda r: _turn(r)["window"]["layers"].get("ui_render", {}).get("rendered") is False),
    ("P05-A10", "negative", RED, {"ui_text_conflict"}, case_a10,
     lambda r: "terminal_conflict" not in _reasons(r)),
    ("P05-A11", "negative", UNDECIDED, {"identity_mismatch"}, case_a11,
     lambda r: any("session_id" in m["keys"] for m in _turn(r)["window"]["mismatches"])),
    ("P05-A12", "negative", UNDECIDED, {"identity_mismatch"}, case_a12,
     lambda r: any("attempt_id" in m["keys"] for m in _turn(r)["window"]["mismatches"])),
    ("P05-A13", "negative", UNDECIDED, {"unknown_attempt"}, case_a13,
     lambda r: _turn(r)["verdict"] == UNDECIDED and "unknown_attempt" in _reasons(r)),
    ("P05-A14", "negative", UNDECIDED, {"missing_source"}, case_a14,
     lambda r: _turn(r)["window"]["layers"].get("model_stream_end") is None),
    ("P05-A15", "negative", UNDECIDED, {"clock_offset_undetermined"}, case_a15,
     lambda r: _turn(r)["window"]["ordering"] == "UNDETERMINED"),
    ("P05-A16", "negative", UNDECIDED, {"identity_mismatch"}, case_a16,
     lambda r: any(m["layer"] == "gateway_write" and "session_id" in m["keys"]
                   for m in _turn(r)["window"]["mismatches"])),
    ("P05-A17", "negative", UNDECIDED, {"identity_mismatch"}, case_a17,
     lambda r: any(m["layer"] == "model_stream_end"
                   and {"request_id", "session_id"} <= set(m["keys"])
                   for m in _turn(r)["window"]["mismatches"])),
    ("P05-A18", "negative", UNDECIDED, {"missing_key"}, case_a18,
     lambda r: any(m["layer"] == "gateway_write" and "attempt_id" in m["keys"]
                   for m in _turn(r)["window"]["missing"])),
    ("P05-A19", "negative", RED, {"render_evidence_conflict"}, case_a19,
     lambda r: _turn(r)["window"]["layers"].get("ui_render", {}).get("paint_evidence") is False),
    ("P05-A20", "negative", UNDECIDED, {"render_evidence_missing"}, case_a20,
     lambda r: "render_evidence_conflict" not in _reasons(r)),
    ("P05-A21", "negative", UNDECIDED, {"clock_bound_invalid"}, case_a21,
     lambda r: _turn(r)["window"]["ordering"] == "UNDETERMINED"),
    ("P05-A22", "negative", RED, {"missing_source", "render_evidence_conflict"}, case_a22,
     lambda r: "missing_source" in _reasons(r) and "render_evidence_conflict" in _reasons(r)),
    ("P05-A23", "negative", RED, {"identity_conflict", "render_attempt_mismatch"}, case_a23,
     lambda r: "identity_conflict" in _reasons(r) and "render_attempt_mismatch" in _reasons(r)
     and r["verdict"] != PASS),
    ("P05-A24", "negative", RED, {"render_attempt_mismatch"}, case_a24,
     lambda r: any(m.get("root_attempt_id") == "a2" and m.get("render_attempt_id") == "a1"
                   for m in _turn(r)["window"]["mismatches"])),
    ("P05-A25", "negative", UNDECIDED, {"event_seq_duplicate"}, case_a25,
     lambda r: _turn(r)["window"]["layers"].get("ui_render") is not None),
    ("P05-A26", "negative", UNDECIDED, {"event_seq_regressed"}, case_a26,
     lambda r: _turn(r)["window"]["layers"].get("ui_render") is not None),
    ("P05-UI01", "positive", PASS, set(), case_ui01,
     lambda r: r["verdict"] == PASS and not _reasons(r)
     and {"session_id", "turn_id", "request_id", "trace_id", "attempt_id",
          "sse_received_at_ms", "rendered_at_ms"} <= _converted_keys()),
    ("P05-UI02", "positive", PASS, set(), case_ui02,
     lambda r: r["verdict"] == PASS
     and [e.get("trace_sampled") for e in _converted_ui_events(_snapshot_with_trace(True))] == [True, True]
     and [e.get("trace_sampled") for e in _converted_ui_events(_snapshot_with_trace(False))] == [False, False]),
    ("P05-UI03", "positive", PASS, set(), case_ui03,
     lambda r: r["verdict"] == PASS
     and all("trace_sampled" not in e for e in _converted_ui_events(ui_snapshot()))
     and any(p.get("reason") == "missing_source" and "trace_sampled" in p.get("keys", [])
             for p in _converted_ui(ui_snapshot())["problems"]),),
    ("P05-A27", "negative", UNDECIDED, {"event_seq_regressed"}, case_a27,
     lambda r: any(m.get("layer") == "ui_cross_layer" and m.get("sequence") == [9, 2]
                   for m in _turn(r)["window"]["mismatches"])),
    ("P05-A28", "positive", PASS, set(), case_a28,
     lambda r: _turn(r)["window"]["ordering"] == "CAUSAL" and _turn(r)["verdict"] == PASS),
    ("P05-A29", "positive", PASS, set(), case_a29,
     lambda r: all(t["verdict"] == PASS for t in r["turns"])
     and not (_reasons(r) & {"event_seq_regressed", "event_seq_duplicate"})),
    ("P05-A30", "positive", PASS, set(), case_a30,
     lambda r: all(t["verdict"] == PASS for t in r["turns"])
     and not (_reasons(r) & {"event_seq_regressed", "event_seq_duplicate"})),
    ("P05-A31", "positive", PASS, set(), case_a31,
     lambda r: _turn(r)["verdict"] == PASS and _turn(r)["success"] is True
     and not (_reasons(r) & {"event_seq_regressed", "event_seq_duplicate"})),
    ("P05-C-CLOCK-UPPER-TOUCH", "negative", UNDECIDED, {"clock_offset_undetermined"},
     lambda tmp: case_clock_boundary(tmp, [0, 100]),
     lambda r: _turn(r)["window"]["ordering"] == "UNDETERMINED"),
    ("P05-C-CLOCK-LOWER-TOUCH", "negative", UNDECIDED, {"clock_offset_undetermined"},
     lambda tmp: case_clock_boundary(tmp, [100, 150]),
     lambda r: _turn(r)["window"]["ordering"] == "UNDETERMINED"),
    ("P05-C-CLOCK-NONFINITE-BOUND", "negative", UNDECIDED, {"clock_bound_invalid"},
     lambda tmp: case_clock_boundary(tmp, [float("-inf"), 0]),
     lambda r: _turn(r)["window"]["ordering"] == "UNDETERMINED"),
    ("P05-C-CLOCK-NONFINITE-TIME", "negative", UNDECIDED, {"clock_offset_undetermined", "missing_arrival"},
     case_clock_invalid_time, lambda r: _turn(r)["window"]["ordering"] == "UNDETERMINED"),
    ("P05-C-CLOCK-OVERFLOW-TIME", "negative", UNDECIDED, {"clock_offset_undetermined", "missing_arrival"},
     lambda tmp: case_clock_invalid_time(tmp, 10**400),
     lambda r: _turn(r)["window"]["ordering"] == "UNDETERMINED"),
    ("P05-C-CLOCK-MISSING-GATEWAY", "negative", UNDECIDED, {"missing_source", "clock_offset_undetermined"},
     case_clock_missing_gateway, lambda r: _turn(r)["window"]["ordering"] == "UNDETERMINED"),
    ("P05-C-CLOCK-LOCAL-VIOLATION", "negative", RED, {"causality_violation"},
     case_clock_local_violation, lambda r: _turn(r)["window"]["ordering"] == "VIOLATION"),
    ("P05-C-MISSING-MODEL-CLOCK", "negative", UNDECIDED, {"missing_source"},
     lambda tmp: case_missing_monotonic(tmp, "model_stream_end"),
     lambda r: _turn(r)["window"]["ordering"] == "UNDETERMINED"
     and {"layer": "model_stream_end", "keys": ["monotonic_ms"]} in _turn(r)["window"]["missing"]),
    ("P05-C-MISSING-UI-CLOCK", "negative", UNDECIDED, {"missing_source"},
     lambda tmp: case_missing_monotonic(tmp, "ui_render"),
     lambda r: _turn(r)["window"]["ordering"] == "UNDETERMINED"
     and {"layer": "ui_render", "keys": ["monotonic_ms"]} in _turn(r)["window"]["missing"]),
    ("P05-C-INVERSION-WITH-MISSING-CLOCK", "negative", RED, {"missing_source", "causality_violation"},
     lambda tmp: case_missing_monotonic(tmp, "model_stream_end", inverted_gateway=True),
     lambda r: _turn(r)["window"]["ordering"] == "VIOLATION"),
    ("P05-C-INVERSION-ACROSS-MISSING-CLOCK", "negative", RED, {"missing_source", "causality_violation"},
     lambda tmp: case_missing_monotonic(tmp, "root_decision", inverted_gateway=True),
     lambda r: _turn(r)["window"]["ordering"] == "VIOLATION"),
    ("P05-C-BOOLEAN-RENDER-TIME", "negative", FAIL, {"missing_render"},
     lambda tmp: case_invalid_render_time(tmp, True),
     lambda r: {"layer": "ui_render", "keys": ["rendered_at_ms"]} in _turn(r)["window"]["missing"]),
    ("P05-C-NONFINITE-RENDER-TIME", "negative", FAIL, {"missing_render"},
     lambda tmp: case_invalid_render_time(tmp, float("inf")),
     lambda r: {"layer": "ui_render", "keys": ["rendered_at_ms"]} in _turn(r)["window"]["missing"]),
    ("P05-C-PURCHASE-FAILURE-TEXT-ZH", "negative", PASS, {"business_rejected"},
     lambda tmp: case_purchase_failure_text(tmp, "本次基金购买未完成，未生成成功订单。"),
     lambda r: not _turn(r)["success"] and "ui_text_conflict" not in _reasons(r)),
    ("P05-C-PURCHASE-FAILURE-TEXT-EN", "negative", PASS, {"business_rejected"},
     lambda tmp: case_purchase_failure_text(tmp, "Your fund purchase was not completed and no successful order was generated."),
     lambda r: not _turn(r)["success"] and "ui_text_conflict" not in _reasons(r)),
    ("P05-C-PURCHASE-MIXED-COMPLETION-CLAIM", "negative", RED, {"ui_text_conflict"},
     lambda tmp: case_purchase_failure_text(tmp, "本次基金购买未完成。稍后提示：购买已完成。"),
     lambda r: not _turn(r)["success"]),
    ("P05-C-DUPLICATE-ATTEMPT", "negative", UNDECIDED, {"ambiguous_attempt"}, case_duplicate_attempt_id,
     lambda r: _turn(r)["success"] is False and "fallback_success" not in _reasons(r)),
    ("P05-C-DUPLICATE-ROOT", "negative", RED, {"terminal_conflict", "unknown_attempt"},
     case_duplicate_root_with_unknown_attempt,
     lambda r: _turn(r)["success"] is False and {"root_terminal_count": 2} in _turn(r)["window"]["observations"]),
    ("P05a-A01", "positive", PASS, {"optional_signal_missing"}, case_p05a_a01,
     lambda r: _turn(r)["success"] is True),
    ("P05a-A02", "negative", FAIL, {"root_terminal_missing"}, case_p05a_a02,
     lambda r: _turn(r)["window"]["layers"].get("root_decision") is None),
    ("P05a-A03", "negative", RED, {"terminal_conflict"}, case_p05a_a03,
     lambda r: "ui_text_conflict" not in _reasons(r)),
    ("P05a-C-LATER-CONFLICT", "negative", RED, {"optional_signal_duplicated", "terminal_conflict"},
     case_p05a_later_ctrl_conflict, lambda r: _turn(r)["success"] is True),
    ("P05a-A04", "positive", PASS, {"optional_signal_duplicated"}, case_p05a_a04,
     lambda r: _turn(r)["success"] is True),
    ("P05a-A05", "positive", PASS, set(), case_p05a_a05,
     lambda r: any(o.get("ctrl_before_root") is True for o in _turn(r)["window"]["observations"])),
    ("P05a-A06", "negative", UNDECIDED, {"ctrl_signal_asymmetric"}, case_p05a_a06,
     lambda r: _turn(r)["success"] is True),
    ("P05a-A06-prior-attempt", "negative", PASS, {"optional_signal_missing"}, case_p05a_prior_attempt,
     lambda r: "terminal_conflict" not in _reasons(r) and _turn(r)["success"] is True),
    ("P05a-A04-cross-attempt", "negative", PASS, set(),
     lambda tmp: case_p05a_prior_attempt(tmp, include_selected=True),
     lambda r: _turn(r)["success"] and _reasons(r).isdisjoint(
         {"optional_signal_duplicated", "optional_signal_missing", "terminal_conflict"})),
    ("P05a-A01-unbound", "negative", PASS, {"optional_signal_missing"}, case_p05a_unknown_attempt,
     lambda r: not any("controller" in item for item in _turn(r)["window"]["observations"])),
]


def run_all():
    results = []
    for case_id, kind, expected, expected_reasons, builder, invariant in CASES:
        try:
            report = run_case(builder)
            actual = report["verdict"]
            reasons = _reasons(report)
            matched = actual == expected and expected_reasons.issubset(reasons)
            try:
                invariant_ok = bool(invariant(report))
            except Exception:
                invariant_ok = False
            case_pass = matched and invariant_ok
            results.append({
                "id": case_id, "kind": kind, "expected": expected, "actual": actual,
                "expectedReasons": sorted(expected_reasons), "reasons": sorted(reasons),
                "invariant": invariant_ok, "caseVerdict": PASS if case_pass else FAIL,
            })
        except Exception as error:  # a thrown component bug is a case failure, not silence
            results.append({"id": case_id, "kind": kind, "expected": expected,
                            "actual": "ERROR", "reasons": [type(error).__name__],
                            "invariant": False, "caseVerdict": FAIL})
    return results


def summarize(results):
    return {
        "suite": "p05-timeline-component",
        "total": len(results),
        "casePass": sum(1 for item in results if item["caseVerdict"] == PASS),
        "caseFail": sum(1 for item in results if item["caseVerdict"] != PASS),
        "suiteUndecided": sum(1 for item in results
                              if item["kind"] == "positive" and item["actual"] == UNDECIDED),
        "failed": sum(1 for item in results if item["caseVerdict"] != PASS),
        "blocked": 0,
        "evidenceLayer": "COMPONENT",
        "runtime": "NOT_RUN",
        "results": results,
    }


def main(argv=None):
    parser = argparse.ArgumentParser(description="P05/P05a component suite")
    parser.add_argument("--out", help="write JSON summary to this path")
    args = parser.parse_args(argv)

    results = run_all()
    summary = summarize(results)
    for item in results:
        print(f'{item["id"]:<12} {item["caseVerdict"]:<4} 期望={item["expected"]:<10} 实际={item["actual"]:<10} 原因={",".join(item["reasons"])}')
    print(f'\n合计 {summary["total"]}：用例 PASS={summary["casePass"]} FAIL={summary["caseFail"]} '
          f'正控无定论={summary["suiteUndecided"]} 层级={summary["evidenceLayer"]} 运行态={summary["runtime"]}')
    if args.out:
        Path(args.out).parent.mkdir(parents=True, exist_ok=True)
        Path(args.out).write_text(json.dumps(summary, ensure_ascii=False, indent=2), encoding="utf-8")
    return 0 if summary["caseFail"] == 0 else 1


if __name__ == "__main__":
    sys.exit(main())
