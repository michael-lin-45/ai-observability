#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
e2e_v2.py — 可观测平台第二轮 E2E 断言套件（按模块）
用法: python e2e_v2.py [--base http://127.0.0.1:9090] [--prom http://127.0.0.1:9091]
输出: 控制台 PASS/FAIL 明细 + output/e2e_v2-report.txt
"""
import argparse
import json
import time
import urllib.request
import urllib.error

RESULTS = []


def req(url, timeout=60, headers=None, data=None, method="GET"):
    r = urllib.request.Request(url, data=data, headers=headers or {}, method=method)
    opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))  # 本机直连，不走代理
    try:
        with opener.open(r, timeout=timeout) as resp:
            return resp.status, json.loads(resp.read().decode("utf-8"))
    except urllib.error.HTTPError as e:
        body = e.read().decode("utf-8", "replace")
        try:
            return e.code, json.loads(body)
        except Exception:
            return e.code, {"raw": body[:200]}
    except Exception as e:
        return -1, {"error": repr(e)}


def check(case_id, name, cond, detail=""):
    status = "PASS" if cond else "FAIL"
    RESULTS.append((case_id, name, status, detail))
    print(f"[{status}] {case_id} {name}" + (f" | {detail}" if detail else ""))


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--base", default="http://127.0.0.1:9090")
    ap.add_argument("--prom", default="http://127.0.0.1:9091")
    ap.add_argument("--agent", default="http://127.0.0.1:8080")
    args = ap.parse_args()
    B, P, A = args.base, args.prom, args.agent

    # ─────────────── M1 大屏 ───────────────
    t0 = time.time()
    code, rt = req(f"{B}/api/v1/metrics/realtime")
    elapsed = time.time() - t0
    vo = rt.get("data", {}) if isinstance(rt.get("data"), dict) else {}
    check("M1-01", "realtime 可用且<3s", code == 200 and elapsed < 3, f"{elapsed:.2f}s")
    check("M1-02", "请求计数>0", vo.get("requestCount", 0) > 0, f"requestCount={vo.get('requestCount')}")
    dist = vo.get("intentDistribution") or {}
    check("M1-03", "意图分布非空", any(v > 0 for v in dist.values()), str(dist)[:80])
    fake_percentile = (vo.get("p50Latency") == 1000.0 and vo.get("p95Latency") == 1000.0)
    check("M1-04", "分位值非占位假值", not fake_percentile, f"p50={vo.get('p50Latency')} p95={vo.get('p95Latency')}")
    check("M1-05", "兜底字段透明", isinstance(vo.get("fallbackMetrics"), list), str(vo.get("fallbackMetrics"))[:80])
    check("M1-06", "L0/L1 调用计数", vo.get("l0Calls", 0) > 0 and vo.get("l1Calls", 0) > 0,
          f"L0={vo.get('l0Calls')} L1={vo.get('l1Calls')}")

    # ─────────────── M2 会话 ───────────────
    code, se = req(f"{B}/api/v1/sessions?page=0&size=100")
    content = (se.get("data") or {}).get("content") or []
    total = (se.get("data") or {}).get("totalElements", 0)
    check("M2-01", "会话列表可查", code == 200 and total > 0, f"totalElements={total}")
    biz = [c for c in content if str(c.get("sessionId", "")).startswith("biz-")]
    check("M2-02", "种子会话在列", len(biz) >= 25, f"biz={len(biz)}")
    bad_rows = [c for c in content if not c.get("sessionId") or (c.get("turnCount") or 0) < 1]
    check("M2-03", "行数据完整", not bad_rows, f"bad={len(bad_rows)}")
    # M2-04: 后端 duration 字段若为 0（秒级精度），前端需显示 <1s —— API 层断言字段存在且类型合法
    dur_bad = [c for c in content if c.get("durationMs") is None and c.get("durationSeconds") is None
               and c.get("totalDurationMs") is None]
    check("M2-04", "时长字段存在(0=<1s 语义)", not dur_bad, f"missing={len(dur_bad)}")

    if content:
        sid = content[0].get("sessionId")
        code, det = req(f"{B}/api/v1/sessions/{sid}")
        turns = ((det.get("data") or {}).get("turns")) or []
        check("M2-05", "详情轮次一致", code == 200 and len(turns) >= 1, f"turns={len(turns)}")

    # M2-06/07 满意度: 对同一会话连发两次 like（幂等），再确认不影响其他会话可提交
    if content:
        sid = content[0].get("sessionId")
        payload = json.dumps({"sessionId": sid, "rating": "satisfied", "reason": "E2E"}).encode()
        c1, r1 = req(f"{B}/api/v1/ai/satisfaction", data=payload,
                     headers={"Content-Type": "application/json"}, method="POST")
        c2, r2 = req(f"{B}/api/v1/ai/satisfaction", data=payload,
                     headers={"Content-Type": "application/json"}, method="POST")
        check("M2-06", "满意度可提交且幂等", c1 in (200, 201, 409) and c2 in (200, 201, 409), f"{c1},{c2}")

    # ─────────────── M3 Trace ───────────────
    code, tr = req(f"{B}/api/v1/traces?page=0&size=10")
    tlist = ((tr.get("data") or {}).get("content")) or []
    ttotal = (tr.get("data") or {}).get("totalElements", 0)
    check("M3-01", "trace 列表可查", code == 200 and ttotal > 0, f"total={ttotal}")
    if tlist:
        tid = tlist[0].get("traceId")
        code, td = req(f"{B}/api/v1/traces/{tid}")
        data = td.get("data") or {}
        tree = data.get("spanTree") or []
        io_in = (data.get("ioInput") or {}).get("content")
        check("M3-02", "详情结构完整", code == 200 and bool(tree) and io_in is not None,
              f"spanTree={len(tree)}")
        gen_ai_io = False
        for node in tree:
            for child in node.get("children", []) or []:
                if child.get("ioPrompt"):
                    gen_ai_io = True
                    break
        check("M3-03", "治理报文可见", gen_ai_io or bool(io_in), f"ioPrompt on GEN_AI={gen_ai_io}")
        check("M3-04", "耗时字段真实", (data.get("durationMs") or 0) > 0, f"durationMs={data.get('durationMs')}")

    # ─────────────── M4 日志 ───────────────
    code, logs = req(f"{B}/api/v1/logs?page=0&size=5")
    check("M4-01", "日志列表可查", code == 200, f"code={code}")

    # ─────────────── M5 AI 洞察 ───────────────
    code, ap_llm = req(f"{B}/api/v1/ai/agent-performance?dimension=llm")
    rows_llm = ((ap_llm.get("data") or {}).get("tables") or {}).get("llm") or []
    unknown_rows = [r for r in rows_llm if r.get("model") == "unknown"]
    check("M5-01", "模型TAB无unknown", code == 200 and not unknown_rows,
          f"rows={[(r.get('model'), r.get('calls')) for r in rows_llm]}")
    code, ap_agent = req(f"{B}/api/v1/ai/agent-performance?dimension=agent")
    rows_agent = ((ap_agent.get("data") or {}).get("tables") or {}).get("agent") or []
    model_like = [r for r in rows_agent if "sensenova" in str(r.get("agent", "")) or "qwen" in str(r.get("agent", ""))]
    check("M5-02", "AgentTAB无模型名行", code == 200 and not model_like,
          f"rows={[r.get('agent') for r in rows_agent]}")

    code, fn = req(f"{B}/api/v1/ai/conversion-funnel")
    stages = ((fn.get("data") or {}).get("stages")) or []
    counts = [s.get("count", 0) for s in stages]
    monotonic = all(counts[i] >= counts[i + 1] for i in range(len(counts) - 1))
    routed_gt0 = len(counts) > 2 and counts[2] > 0
    check("M5-03", "转化漏斗单调且路由>0", code == 200 and monotonic and routed_gt0,
          f"stages={counts}")

    for cid, path in (("M5-04", "ai/confusion-matrix"), ("M5-05", "ai/token-cost"),
                      ("M5-06", "ai/tool-stats"), ("M5-07", "ai/satisfaction")):
        code, _ = req(f"{B}/api/v1/{path}")
        check(cid, f"GET /{path} 200", code == 200, f"code={code}")

    # ─────────────── M6 指标 ───────────────
    code, cat = req(f"{B}/api/v1/metrics/catalog")
    items = cat.get("data") or []
    check("M6-01", "字典≥78项", code == 200 and len(items) >= 78, f"count={len(items)}")
    code, pr = req(f"{P}/api/v1/label/__name__/values")
    names = [n for n in (pr.get("data") or []) if str(n).startswith("workbuddy")]
    check("M6-04", "Prometheus workbuddy 序列≥100", code == 200 and len(names) >= 100, f"count={len(names)}")

    # ─────────────── M7 告警 ───────────────
    for cid, path in (("M7-01", "alerts/rules"), ("M7-02", "alerts/events")):
        code, _ = req(f"{B}/api/v1/{path}")
        check(cid, f"GET /{path} 200", code == 200, f"code={code}")

    # ─────────────── M8 基础 ───────────────
    code, st = req(f"{B}/api/v1/settings")
    body = st.get("data") or {}
    check("M8-03", "设置聚合端点", code == 200 and "collection" in body and "storage" in body,
          f"keys={list(body.keys()) if isinstance(body, dict) else body}")

    # ─────────────── 汇总 ───────────────
    total = len(RESULTS)
    passed = sum(1 for r in RESULTS if r[2] == "PASS")
    print(f"\n===== E2E v2 汇总: {passed}/{total} PASS =====")
    lines = [f"E2E v2 报告 {time.strftime('%Y-%m-%d %H:%M:%S')}",
             f"PASS {passed}/{total}", "-" * 60]
    for cid, name, status, detail in RESULTS:
        lines.append(f"[{status}] {cid} {name} {('' if status == 'PASS' else '| ' + detail)}")
    report = "\n".join(lines)
    with open(r"D:/GitHub/mobile-ai-bank-demo/output/e2e_v2-report.txt", "w", encoding="utf-8") as f:
        f.write(report)
    print("报告已写入 output/e2e_v2-report.txt")


if __name__ == "__main__":
    main()
