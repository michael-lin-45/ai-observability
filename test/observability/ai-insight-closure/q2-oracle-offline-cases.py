"""Q2 oracle 离线反例（A126-02/03 要求：危险分支先离线 fake/mock 证明）。

不连任何服务；直接加载 w1-verify2.py / probe-scope.py 的判定函数注入假响应，
断言「假绿路径已变红、真绿路径仍绿」。退出码 0=全部反例成立。
"""
import importlib.util
import json
import os
import sys
import tempfile
from pathlib import Path

os.environ.setdefault("R3_RUN_ID", "offline-q2")   # w1-verify2 顶层读取；离线不连服务

HERE = Path(__file__).resolve().parent


def load(name: str, filename: str):
    spec = importlib.util.spec_from_file_location(name, HERE / filename)
    mod = importlib.util.module_from_spec(spec)
    sys.modules[name] = mod
    spec.loader.exec_module(mod)
    return mod


w1 = load("w1verify", "w1-verify2.py")
ps = load("probescope", "probe-scope.py")

cases = []


def case(name, ok, detail=""):
    cases.append({"case": name, "ok": bool(ok), "detail": detail})


# ---------- 1) U0 零 scope 严格入口 ----------
FAKE_200 = {"http": 200, "body": {"code": 500, "data": {"appliedSystems": [], "withValue": 111}}}
case("假200/code500/夹A111 必须变红", len(w1.strict_zero_scope(FAKE_200, "fake")) > 0,
     str(w1.strict_zero_scope(FAKE_200, "fake"))[:120])

FAKE_200_CODE0 = {"http": 200, "body": {"code": 0, "data": {"appliedSystems": [], "withValue": 111}}}
case("200/code0 但夹带数值 必须变红", len(w1.strict_zero_scope(FAKE_200_CODE0, "fake")) > 0)

FAKE_EMPTY_NOAPPLIED = {"http": 200, "body": {"code": 0, "data": {"window": {"range": "6h"}}}}
case("200/code0 但缺 appliedSystems 必须变红", len(w1.strict_zero_scope(FAKE_EMPTY_NOAPPLIED, "fake")) > 0)

CLEAN = {"http": 200, "body": {"code": 0, "data": {"appliedSystems": [], "window": {"range": "6h"},
                                                   "dataReadiness": {"verdict": "none", "withValue": 0}}}}
case("200/code0/appliedSystems=[]/无夹带 应保持绿", len(w1.strict_zero_scope(CLEAN, "clean")) == 0,
     str(w1.strict_zero_scope(CLEAN, "clean")))

REJ = {"http": 403, "body": {"code": 403001, "message": "NO_SYSTEM_GRANT"}}
case("403/403001 应保持绿", len(w1.strict_zero_scope(REJ, "rej")) == 0)

REJ_BAD = {"http": 403, "body": {"code": 500}}
case("403/错误code 必须变红", len(w1.strict_zero_scope(REJ_BAD, "rejbad")) > 0)

# ---------- 2) COUNTER：set 消重反例 / 7-14 / 相邻桶 / temporality ----------
SYS = "mbank-demo"
ORACLE = {"metric_id": "RUN-045", "system_key": SYS}


def pt(ts, val):
    return {"timestamp": ts, "value": val, "systemKey": SYS}


def entry(points):
    return {"status": "FRESH", "source": "ingest", "points": points}


REDUP = entry([pt("2026-10-22T22:34:00Z", 7), pt("2026-10-22T22:34:00Z", 7)])
case("同时间 7×2 重投 必须变红（旧版 set 会绿）",
     len(w1.counter_violations(REDUP, ORACLE, 7.0, "DELTA", "2026-10-22T22:33:00Z", "2026-10-22T22:35:00Z")) > 0,
     str(w1.counter_violations(REDUP, ORACLE, 7.0))[:120])

OK_SEQ = entry([pt("2026-10-22T22:35:00Z", 0), pt("2026-10-22T22:35:00Z", 7)])
case("正常 [0,7] 应保持绿",
     len(w1.counter_violations(OK_SEQ, ORACLE, 7.0)) == 0, str(w1.counter_violations(OK_SEQ, ORACLE, 7.0)))

# R727-12：期望不硬编码——14 只在账本为 7 时自然红，合法计划 14 不得误红
case("本轮账本唯一 7 却收单点 14 必须红（raw DELTA 和=14≠7）",
     len(w1.counter_violations(entry([pt("2026-10-22T22:35:00Z", 14)]), ORACLE, 7.0)) > 0,
     str(w1.counter_violations(entry([pt("2026-10-22T22:35:00Z", 14)]), ORACLE, 7.0))[:120])
case("合法计划 delta=14：raw DELTA 单点 14 应绿（不得硬编码禁 14）",
     len(w1.counter_violations(entry([pt("2026-10-22T22:35:00Z", 14)]), ORACLE, 14.0)) == 0,
     str(w1.counter_violations(entry([pt("2026-10-22T22:35:00Z", 14)]), ORACLE, 14.0))[:120])

# R727-12v2（审核 A5/82§27.5）：窗口口径=[from,to] 双闭（现行合同：桶点标注在结束边界，
# w1-post2 种子点 0@tb、run1 查询点 03:55==from 均为合法边界点）
case("目标 point 早于 from（<from）必须红",
     len(w1.counter_violations(entry([pt("2026-10-22T22:33:00Z", 7)]), ORACLE, 7.0, "DELTA",
                               "2026-10-22T22:34:00Z", "2026-10-22T22:35:00Z")) > 0)
case("目标 point ==from（种子点 0@tb 合同）应保持绿",
     len(w1.counter_violations(entry([pt("2026-10-22T22:34:00Z", 7)]), ORACLE, 7.0, "DELTA",
                               "2026-10-22T22:34:00Z", "2026-10-22T22:35:00Z")) == 0)
FUTURE = entry([pt("2026-10-22T22:36:00Z", 7)])
case("目标 point 晚于 to（未来投送）必须红",
     len(w1.counter_violations(FUTURE, ORACLE, 7.0, "DELTA",
                               "2026-10-22T22:34:00Z", "2026-10-22T22:35:00Z")) > 0)
IN_WINDOW = entry([pt("2026-10-22T22:35:00Z", 7)])
case("目标 point 在 [from,to] 应保持绿",
     len(w1.counter_violations(IN_WINDOW, ORACLE, 7.0, "DELTA",
                               "2026-10-22T22:34:00Z", "2026-10-22T22:35:00Z")) == 0)
case("CUMULATIVE 差分 7 应绿",
     len(w1.counter_violations(entry([pt("2026-10-22T22:33:00Z", 0), pt("2026-10-22T22:34:00Z", 3), pt("2026-10-22T22:35:00Z", 7)]), ORACLE, 7.0, "CUMULATIVE")) == 0)
case("CUMULATIVE 差分 5 必须红",
     len(w1.counter_violations(entry([pt("2026-10-22T22:33:00Z", 0), pt("2026-10-22T22:34:00Z", 3), pt("2026-10-22T22:35:00Z", 5)]), ORACLE, 7.0, "CUMULATIVE")) > 0)

# R727-12：分层向量（82§24.4）——raw DELTA 求和、raw CUMULATIVE 差分、query 逐点直核
DELTA_INC_3_4 = entry([pt("2026-10-22T22:34:00Z", 3), pt("2026-10-22T22:35:00Z", 4)])
case("raw DELTA 原始增量 3+4=7 应绿（旧末减首会误报差分1）",
     len(w1.counter_violations(DELTA_INC_3_4, ORACLE, 7.0, "DELTA")) == 0,
     str(w1.counter_violations(DELTA_INC_3_4, ORACLE, 7.0, "DELTA"))[:120])
CUM_BASE_100 = [pt("2026-10-22T22:33:00Z", 100), pt("2026-10-22T22:34:00Z", 103), pt("2026-10-22T22:35:00Z", 107)]
case("raw DELTA 100/103/107 期望7 必须红（和=310，末减首=7 不再算绿）",
     len(w1.counter_violations(entry(CUM_BASE_100), ORACLE, 7.0, "DELTA")) > 0,
     str(w1.counter_violations(entry(CUM_BASE_100), ORACLE, 7.0, "DELTA"))[:120])
case("raw CUMULATIVE 100→103→107 差 7 应绿（同一序列按 temporality 分账）",
     len(w1.counter_violations(entry(CUM_BASE_100), ORACLE, 7.0, "CUMULATIVE")) == 0,
     str(w1.counter_violations(entry(CUM_BASE_100), ORACLE, 7.0, "CUMULATIVE"))[:120])
QUERY_E7 = entry([pt("2026-10-22T22:35:00Z", 7)])
case("query 已聚合单桶 E=7 逐 E 直核 7 应绿（expected_points 提供，不再差分/求和）",
     len(w1.counter_violations(QUERY_E7, ORACLE, 7.0, "DELTA",
                               "2026-10-22T22:34:00Z", "2026-10-22T22:35:00Z",
                               layer="query", expected_points=[7.0])) == 0,
     str(w1.counter_violations(QUERY_E7, ORACLE, 7.0, "DELTA",
                               "2026-10-22T22:34:00Z", "2026-10-22T22:35:00Z",
                               layer="query", expected_points=[7.0]))[:120])
case("query 层未提供 expected_points（单一 delta 套所有 E）必须红（82§27.5）",
     len(w1.counter_violations(QUERY_E7, ORACLE, 7.0, "DELTA",
                               "2026-10-22T22:34:00Z", "2026-10-22T22:35:00Z", layer="query")) > 0)
case("query 层评价点 3/4 逐 E 期望 [3,4] 应绿（不得与 raw 求和混同）",
     len(w1.counter_violations(entry([pt("2026-10-22T22:34:00Z", 3), pt("2026-10-22T22:35:00Z", 4)]),
                               ORACLE, 7.0, "DELTA",
                               "2026-10-22T22:34:00Z", "2026-10-22T22:35:00Z",
                               layer="query", expected_points=[3.0, 4.0])) == 0,
     str(w1.counter_violations(entry([pt("2026-10-22T22:34:00Z", 3), pt("2026-10-22T22:35:00Z", 4)]),
                               ORACLE, 7.0, "DELTA",
                               "2026-10-22T22:34:00Z", "2026-10-22T22:35:00Z",
                               layer="query", expected_points=[3.0, 4.0]))[:120])
case("query 层逐 E 期望不符必须红（E=5 期望 7）",
     len(w1.counter_violations(entry([pt("2026-10-22T22:35:00Z", 5)]), ORACLE, 7.0, "DELTA",
                               "2026-10-22T22:34:00Z", "2026-10-22T22:35:00Z",
                               layer="query", expected_points=[7.0])) > 0)
case("query 层评价点越界必须红", len(w1.counter_violations(entry([pt("2026-10-22T22:36:00Z", 7)]),
                               ORACLE, 7.0, "DELTA",
                               "2026-10-22T22:34:00Z", "2026-10-22T22:35:00Z",
                               layer="query", expected_points=[7.0])) > 0)

# 审核 A5 repro 双向量：同一查询结果两个 E 各 7——层选择决定判定，必须显式绑定
TWO_E_7 = entry([pt("2026-10-22T22:34:00Z", 7), pt("2026-10-22T22:35:00Z", 7)])
case("审核 repro：两个 E 各 7，query 层逐 E [7,7] 应绿",
     len(w1.counter_violations(TWO_E_7, ORACLE, 7.0, "DELTA",
                               "2026-10-22T22:34:00Z", "2026-10-22T22:35:00Z",
                               layer="query", expected_points=[7.0, 7.0])) == 0,
     str(w1.counter_violations(TWO_E_7, ORACLE, 7.0, "DELTA",
                               "2026-10-22T22:34:00Z", "2026-10-22T22:35:00Z",
                               layer="query", expected_points=[7.0, 7.0]))[:120])
case("审核 repro：同一结果按 raw DELTA 求和=14，期望 14 应绿（显式 raw 绑定）",
     len(w1.counter_violations(TWO_E_7, ORACLE, 14.0,
                               query_from="2026-10-22T22:34:00Z", query_to="2026-10-22T22:35:00Z",
                               layer="raw", temporality="DELTA")) == 0)
case("审核 repro：同一结果按 raw DELTA 期望 7 必须红（和=14≠7，混层即红）",
     len(w1.counter_violations(TWO_E_7, ORACLE, 7.0,
                               query_from="2026-10-22T22:34:00Z", query_to="2026-10-22T22:35:00Z",
                               layer="raw", temporality="DELTA")) > 0)

# 审核 A5：pair 多重集查重——(t1,1)(t1,2)(t2,1) 无重复 pair 不得误红
NO_DUP = entry([pt("2026-10-22T22:34:00Z", 1), pt("2026-10-22T22:34:00Z", 2), pt("2026-10-22T22:35:00Z", 1)])
case("无重复 pair (t1,1)(t1,2)(t2,1) 和=4 应绿（旧 times/vals 拼交集误红）",
     len(w1.counter_violations(NO_DUP, ORACLE, 4.0, "DELTA")) == 0,
     str(w1.counter_violations(NO_DUP, ORACLE, 4.0, "DELTA"))[:120])
case("完整 pair 重复 (t,7)×2 仍必须红",
     len(w1.counter_violations(REDUP, ORACLE, 7.0, "DELTA")) > 0)
case("未知 temporality 必须拒绝（不静默按 DELTA）",
     len(w1.counter_violations(entry([pt("2026-10-22T22:35:00Z", 7)]), ORACLE, 7.0, "UNKNOWN")) > 0)
case("bad bounds 不可解析必须红（不退化字符串比较）",
     len(w1.counter_violations(entry([pt("2026-10-22T22:35:00Z", 7)]), ORACLE, 7.0, "DELTA",
                               "not-a-date", "also-bad")) > 0)
case("只给 query_from 不给 query_to 必须红（窗口参数不完整）",
     len(w1.counter_violations(entry([pt("2026-10-22T22:35:00Z", 7)]), ORACLE, 7.0, "DELTA",
                               "2026-10-22T22:34:00Z")) > 0)
case("点时间不可解析必须红（bad-time，不抛异常）",
     len(w1.counter_violations(entry([pt("garbage-time", 7)]), ORACLE, 7.0)) > 0)
case("raw CUMULATIVE 基线早于窗口：check_metric 去窗口后基线豁免应绿",
     len(w1.counter_violations(entry([pt("2026-10-22T22:30:00Z", 100), pt("2026-10-22T22:34:00Z", 103),
                                      pt("2026-10-22T22:35:00Z", 107)]), ORACLE, 7.0, "CUMULATIVE",
                               "2026-10-22T22:34:00Z", "2026-10-22T22:35:00Z")) == 0,
     str(w1.counter_violations(entry([pt("2026-10-22T22:30:00Z", 100), pt("2026-10-22T22:34:00Z", 103),
                                      pt("2026-10-22T22:35:00Z", 107)]), ORACLE, 7.0, "CUMULATIVE",
                                "2026-10-22T22:34:00Z", "2026-10-22T22:35:00Z"))[:150])
case("raw CUMULATIVE 末点晚于 to 必须红（基线豁免≠全部豁免）",
     len(w1.counter_violations(entry([pt("2026-10-22T22:33:00Z", 100), pt("2026-10-22T22:36:00Z", 107)]),
                               ORACLE, 7.0, "CUMULATIVE",
                               "2026-10-22T22:34:00Z", "2026-10-22T22:35:00Z")) > 0)
FAKE_403_B = {"http": 403, "body": {"code": 403001, "data": {"appliedSystems": ["mbank-demo"], "withValue": 111}}}
case("403/403001 拒绝体夹带 B 数据 必须变红", len(w1.strict_zero_scope(FAKE_403_B, "rej-b")) > 0,
     str(w1.strict_zero_scope(FAKE_403_B, "rej-b"))[:120])
FAKE_403_CLEAN = {"http": 403, "body": {"code": 403001, "message": "NO_SYSTEM_GRANT", "timestamp": "2026-10-26T12:00:00Z"}}
case("403/403001 干净拒绝体 应保持绿", len(w1.strict_zero_scope(FAKE_403_CLEAN, "rej-clean")) == 0)

# ---------- 3) probe-scope finish：空集不得 exit0 ----------
class Args:
    base = "http://127.0.0.1:1"
    user = "u0"
    formal = False


tmp = Path(tempfile.mkdtemp(prefix="q2-"))
rc_empty = ps.finish([], tmp, Args())
case("空结果集 finish 必须非零", rc_empty != 0, f"rc={rc_empty}")

Args2 = type("Args2", (Args,), {"_fixture": {"applicable_cases": [], "required_cases": []}})()
rc_empty_applicable = ps.finish([{"case": "Q2-X", "state": "PASS", "detail": ""}], tmp, Args2)
case("空适用集 finish 必须非零", rc_empty_applicable != 0, f"rc={rc_empty_applicable}")

Args3 = type("Args3", (Args,), {"_fixture": {"applicable_cases": ["Q2-NO-MATCH"]}})()
rc_unmatched = ps.finish([{"case": "Q2-X", "state": "PASS", "detail": ""}], tmp, Args3)
case("适用前缀未命中 finish 必须非零", rc_unmatched != 0, f"rc={rc_unmatched}")

ArgsFormal = type("ArgsFormal", (Args,), {"formal": True,
                                          "_fixture": {"applicable_cases": ["Q2-X"], "required_cases": []}})()
rc_formal = ps.finish([{"case": "Q2-X", "state": "PASS", "detail": ""}], tmp, ArgsFormal)
case("正式模式空必需集 finish 必须非零", rc_formal != 0, f"rc={rc_formal}")

fails = [c for c in cases if not c["ok"]]
print(json.dumps({"total": len(cases), "failed": len(fails), "cases": cases,
                  "fails": [c["case"] for c in fails]}, ensure_ascii=False, indent=2))
sys.exit(0 if not fails else 1)
