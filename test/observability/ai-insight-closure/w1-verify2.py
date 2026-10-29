# -*- coding: utf-8 -*-
"""W1 返工查询验证（Q2，82§14.3 / RV24-04/05/06）。

与旧 verify-w1.py 的区别：
  1. 查询窗口 = 本轮唯一已关闭桶 [Tb, Tb+5m)（由 ledger 固定），不再 T±10 分钟宽窗；
  2. oracle = values_exact / latest_value 全量判定（由预固定账本唯一推出），禁止 7/14 任选；
  3. U-AB 显式 A/B 及全集逐 system series；U-A 允许 A 拒 B；U-OP-A 刷新另由 v2-contract 覆盖；
  4. U-N / U-0 全接口矩阵（overview + 七 Tab + cache × 无key/空白/A/B/未知key），
     按合同精确判定：U-N 功能门全 403 且已授权 sessions 仍 200；U-0 不 401/500、
     200 则 appliedSystems 必须为空集且无 B 值。

凭据只走 env（R3_OPA/UAB/UA/UN/U0_PASSWORD），缺失启动前 REFUSED。
"""
from __future__ import annotations

import json
import os
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from http.cookiejar import CookieJar
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
import scope_contract as sc  # noqa: E402

BASE = os.environ.get("R3_BASE", "http://127.0.0.1:19190")
OUT = Path(r"D:\GitHub\mobile-ai-bank-demo\tmp\test\ai-insight-r3\w1\w1run2")
OUT.mkdir(parents=True, exist_ok=True)
RUN_ID = os.environ["R3_RUN_ID"]
TABS = ["diagnosis", "accuracy", "perf", "token", "external", "funnel", "satisfaction"]
SYS_A, SYS_B = "mbank-demo", "credit-mall-lc"


class Client:
    def __init__(self):
        self.jar = CookieJar()
        self.op = urllib.request.build_opener(urllib.request.ProxyHandler({}),
                                              urllib.request.HTTPCookieProcessor(self.jar))

    def xsrf(self):
        for c in self.jar:
            if c.name == "XSRF-TOKEN":
                return c.value
        return ""

    def req(self, method, path, body=None, form=None):
        h, d = {}, None
        if form is not None:
            d = urllib.parse.urlencode(form).encode()
            h["Content-Type"] = "application/x-www-form-urlencoded"
        elif body is not None:
            d = json.dumps(body).encode()
            h["Content-Type"] = "application/json"
        if method != "GET":
            t = self.xsrf()
            if t:
                h["X-XSRF-TOKEN"] = t
        req = urllib.request.Request(BASE + path, data=d, method=method, headers=h)
        try:
            with self.op.open(req, timeout=30) as r:
                return r.status, json.loads(r.read().decode("utf-8", "replace"))
        except urllib.error.HTTPError as e:
            try:
                return e.code, json.loads(e.read().decode("utf-8", "replace"))
            except Exception:
                return e.code, None
        except Exception as e:
            return -1, str(e)

    def login(self, user, password):
        self.req("GET", "/api/v1/auth/csrf")
        c, doc = self.req("POST", "/api/v1/auth/login", form={"username": user, "password": password})
        return c, doc


results: dict = {}


def check(case, violations):
    ok = (violations == [])
    results[case] = {"ok": ok, "violations": violations}
    print(("[PASS] " if ok else "[FAIL] ") + case + ("" if ok else " — " + "; ".join(violations)[:200]))


def login_with_fallback(cl: Client, user: str, pwd: str):
    c, _ = cl.login(user, pwd)
    if c != 200 and os.environ.get("R3_ALLOW_TEMP_FALLBACK", "1") == "1":
        # prepare 复用路径会把密码重置为「约定值+T」；只回退这一次（不循环试密）
        c, _ = cl.login(user, pwd + "T")
    return c


def query_batch(cl: Client, metric_ids, frm, to, system_key=None):
    body = {"metricIds": metric_ids, "from": frm, "to": to, "step": "5m"}
    if system_key is not None:
        body["systemKey"] = system_key
    return cl.req("POST", "/api/v1/metrics/query/batch", body=body)


def metric_oracle(mid: str, system_key: str, led: dict, exact=None, latest=None) -> dict:
    o = {"metric_id": mid, "system_key": system_key,
         "window_from": led["bucket"]["from"], "window_to": led["bucket"]["to"],
         "status": "FRESH"}
    if exact is not None:
        o["values_exact"] = exact
    if latest is not None:
        o["latest_value"] = latest
    return o


def group_values_by_system(entry: dict) -> dict:
    g: dict[str, list[float]] = {}
    for p in entry.get("points") or []:
        sk = p.get("systemKey") or (p.get("tags") or {}).get("system_key")
        g.setdefault(str(sk), []).append(float(p.get("value")))
    return {k: sorted(v) for k, v in g.items()}


def gauge_latest_violations(entry: dict, oracle: dict, allowed: set[float],
                            latest: float) -> list[str]:
    """GAUGE 桶内语义：值集 ⊆ allowed 且 latest 必须出现（桶内点形态可为单点聚合或原始两点）。"""
    # entry 是单指标条目；check_metric 以 {metricId: entry} 形态取数
    v = sc.check_metric({oracle["metric_id"]: entry}, oracle)
    pts = (entry.get("points") or [])
    vals = sorted({float(p.get("value")) for p in pts if isinstance(p.get("value"), (int, float))})
    if not vals:
        v.append("GAUGE 无可判值")
        return v
    if not set(vals) <= allowed:
        v.append(f"出现计划外值: got={vals} allowed={sorted(allowed)}")
    if latest not in vals:
        v.append(f"窗口最新值缺失: expect latest={latest} got={vals}")
    return v


def counter_violations(entry: dict, oracle: dict, delta: float,
                       temporality: str = "DELTA", query_from: str | None = None,
                       query_to: str | None = None, layer: str = "raw",
                       expected_points: list | None = None) -> list[str]:
    """COUNTER 分层 oracle v2（Q2 R727-12，82§27.5，2026-10-28 返修）。

    窗口口径（现行合同，审核 A5/82§27.5）：[from, to] 双闭 —— 与 check_metric 实测
    合同一致（桶点标注在结束边界；w1-post2 计划种子点 0@tb、run1 实测查询点 03:55==from
    均为边界点且已审计绿）。昨日 (from,to] 口径作废（82§27.5 已记）。

    三层分账，调用点必须显式选层（审核 A5：禁止默认 raw 静默生效）：
      - layer="raw" + DELTA     ：窗口 [from,to] 内各点之和 == delta（逐桶增量求和）。
                                  3+4=7 绿；100/103/107 末减首=7 不绿（和=310，红）。
      - layer="raw" + CUMULATIVE：首点=合法基线（可早于窗口，基线豁免窗口硬门——
                                  check_metric 用去窗口 oracle 调用），末点须落在
                                  [from,to] 且 末点-基线 == delta；序列回退单列违规。
      - layer="query"           ：已聚合评价点逐 E 直核，必须提供 expected_points
                                  （与点按时间排序后一一对齐）；单一 delta 不得套所有 E
                                  （82§27.5：query 每E有独立Oracle）。
    通用硬门：
      - 完整 (时间,值) pair 多重集查重——独立 times.count/vals.count 拼交集已废：
        (t1,1)(t1,2)(t2,1) 无重复 pair 不得误红（审核 A5）；(t,7)×2 仍红；
      - query_from/to 只给其一 → 违规；给定但不可解析 → bad-bounds（不退化字符串比较）；
        点时间非空但不可解析 → bad-time（check_metric 亦拦），绝不抛比较异常；
      - temporality 非 DELTA/CUMULATIVE → 明确拒绝，不静默按 DELTA 处理（审核 A5）。
    """
    layer_n = str(layer).lower()
    if layer_n not in ("raw", "query"):
        return [f"未知 layer: {layer}（只允许 raw/query，调用点必须显式选层）"]
    temp_n = str(temporality).upper()
    if layer_n == "raw" and temp_n not in ("DELTA", "CUMULATIVE"):
        return [f"未知 temporality: {temporality}（raw 层只允许 DELTA/CUMULATIVE，不静默按 DELTA）"]

    # CUMULATIVE 基线点可合法早于窗口：check_metric 用去窗口 oracle，窗口由本函数自核
    cm_oracle = oracle
    if layer_n == "raw" and temp_n == "CUMULATIVE":
        cm_oracle = {k: val for k, val in oracle.items() if k not in ("window_from", "window_to")}
    v = list(sc.check_metric({oracle["metric_id"]: entry}, cm_oracle))

    pts = [p for p in (entry.get("points") or [])
           if isinstance(p, dict) and isinstance(p.get("value"), (int, float))
           and not isinstance(p.get("value"), bool)]
    if not pts:
        v.append("COUNTER 无可判值")
        return v
    vals = [float(p["value"]) for p in pts]          # 保留原序与重复
    times = [str(p.get("timestamp") or p.get("time") or p.get("evaluationTime") or "") for p in pts]

    def _norm(s):
        from datetime import datetime as _dt
        try:
            return _dt.fromisoformat(str(s).replace('Z', '+00:00'))
        except Exception:
            return None

    # bounds：fail closed（审核 A5：不退化字符串比较、不抛异常）
    f_dt = t_dt = None
    if query_from or query_to:
        if not (query_from and query_to):
            v.append(f"窗口参数不完整（须同时给 query_from 与 query_to）: got {query_from!r}/{query_to!r}")
        else:
            f_dt, t_dt = _norm(query_from), _norm(query_to)
            if f_dt is None or t_dt is None:
                v.append(f"bad-bounds: query_from/query_to 不可解析: {query_from!r}/{query_to!r}")
                f_dt = t_dt = None

    # 点时间解析：非空但不可解析 = bad-time 单列（不退化字符串比较、不抛异常）
    p_dts = []
    for i, t in enumerate(times):
        if not t:
            p_dts.append(None)
            continue
        d = _norm(t)
        if d is None:
            v.append(f"bad-time: points[{i}] timestamp 不可解析: {t!r}")
        p_dts.append(d)

    # 完整 (时间,值) pair 多重集查重（审核 A5：废独立 count 拼交集）
    from collections import Counter as _Counter
    pair_counts = _Counter(zip(times, vals))
    dup_pairs = sorted({p for p, c in pair_counts.items() if c > 1})
    if dup_pairs:
        v.append(f"重复/重投污染（完整 pair 多重集）: {dup_pairs}")
        return v

    if layer_n == "query":
        # 已聚合评价点：必须逐 E 期望（expected_points），禁止单一 delta 套所有 E
        if not isinstance(expected_points, (list, tuple)) or len(expected_points) == 0:
            v.append("query 层必须提供逐 E 期望 expected_points（与点按时间对齐；单一 delta 不得套所有 E）")
            return v
        if all(d is not None for d in p_dts):
            order = sorted(range(len(pts)), key=lambda i: (p_dts[i], times[i]))
        else:
            order = sorted(range(len(pts)), key=lambda i: times[i])
        svals = [vals[i] for i in order]
        if len(expected_points) != len(svals):
            v.append(f"query 逐 E 期望数量不符: expect {len(expected_points)} got {len(svals)}")
            return v
        for i, (x, e) in enumerate(zip(svals, expected_points)):
            if abs(x - float(e)) >= 1e-9:
                v.append(f"query 评价点不符: 按时间排序后第{i}点 got={x} expect={float(e)}（逐 E 直核，不得差分/求和）")
        if f_dt is not None:
            for i, d in enumerate(p_dts):
                if d is not None and not (f_dt <= d <= t_dt):
                    v.append(f"query 评价点越界: time={times[i]} 不在 [{query_from}, {query_to}]")
        return v

    # ---- raw 层 ----
    if temp_n == "DELTA":
        in_idx = []
        for i, d in enumerate(p_dts):
            if f_dt is None:
                in_idx.append(i)
            elif d is None:
                pass  # bad-time 已单列；不可归因的点不计入求和
            elif f_dt <= d <= t_dt:
                in_idx.append(i)
            else:
                v.append(f"DELTA 点越界（不计入求和）: time={times[i]} value={vals[i]}"
                         f" 不在 [{query_from}, {query_to}]")
        s = sum(vals[i] for i in in_idx)
        if abs(s - delta) >= 1e-9:
            v.append(f"DELTA 增量和不符: 窗口内值={[vals[i] for i in in_idx]} sum={s} expect {delta}"
                     f"（raw DELTA 逐桶增量求和，禁止末减首）")
        return v

    # raw CUMULATIVE
    if len(vals) < 2:
        v.append("CUMULATIVE 至少需首末两点做差分")
        return v
    for i in range(1, len(vals)):
        if vals[i] < vals[i - 1]:
            v.append(f"CUMULATIVE 序列回退（reset）: {vals[i - 1]}→{vals[i]} at #{i}")
            break
    if abs((vals[-1] - vals[0]) - delta) >= 1e-9:
        v.append(f"CUMULATIVE 差分不符: 末-首={vals[-1] - vals[0]} expect {delta}")
    if f_dt is not None:
        last_d = p_dts[-1]
        if last_d is None:
            v.append("CUMULATIVE 末点时间不可解析（bad-time 已单列）")
        elif not (f_dt <= last_d <= t_dt):
            v.append(f"CUMULATIVE 末点越界: time={times[-1]} 不在 [{query_from}, {query_to}]（基线点豁免窗口）")
    return v


def _scan_dirty(obj, path: str = "data") -> list[str]:
    """零 scope 严格扫描：任何非零数值 / 非空数组 / 敏感系统 key 都算夹带。"""
    dirty: list[str] = []
    if isinstance(obj, dict):
        for k, val in obj.items():
            dirty += _scan_dirty(val, f"{path}.{k}")
    elif isinstance(obj, list):
        if obj:
            dirty.append(f"{path}=非空数组({len(obj)})")
    elif isinstance(obj, bool):
        pass
    elif isinstance(obj, (int, float)):
        if obj != 0:
            dirty.append(f"{path}={obj}")
    elif isinstance(obj, str):
        if obj.strip() and not _ZERO_SCOPE_TEXT_OK(path, obj):
            dirty.append(f"{path}={obj[:40]}")
    return dirty


_ZERO_SCOPE_OK_KEYS = ("window", "range", "from", "to", "step", "generatedAt", "catalog",
                       "catalogVersion", "ruleVersion", "ruleCatalogVersion", "status",
                       "dataReadiness", "verdict", "rangeLabel", "timezone")


def _ZERO_SCOPE_TEXT_OK(path: str, value: str) -> bool:
    tail = path.rsplit(".", 1)[-1]
    if any(k.lower() in tail.lower() for k in _ZERO_SCOPE_OK_KEYS):
        return True
    return value in ("none", "empty", "OK", "UP")


def strict_zero_scope(entry: dict, label: str) -> list[str]:
    """U0/U-N 零 scope 唯一入口判定（同一 verify 入口，A126-03）。

    合法仅两条：
      A) http=403 且信封 code=403001（范围门拒绝）；
      B) http=200 且 **code=0**、**appliedSystems 严格为 []**、且 data 内无任何夹带
         （非零数值/非空数组/敏感 key/正文）；code500、缺 code、appliedSystems 缺失、
         夹带 A 数据（如 value=111）一律违规——离线假响应必须在此变红。
    """
    http = entry.get("http")
    body = entry.get("body") or {}
    code = body.get("code")
    if http == 403:
        if code != 403001:
            return [f"{label}: 403 但 code={code}（应为 403001）"]
        # ★ 1026 复核修正：拒绝体也不得夹带数据（此前只查 code ⇒ 「403001 夹 B」可误绿）
        extra: list[str] = []
        data = body.get("data")
        if data not in (None, {}, []):
            extra.append(f"{label}: 403 携带 data 字段")
            extra += _scan_dirty(data, f"{label}.data")
        for k, val in body.items():
            if k in ("code", "message", "error", "timestamp", "traceId", "path", "status", "reason"):
                continue
            if isinstance(val, (list, dict)) and val:
                extra.append(f"{label}: 403 夹带字段 {k}")
            elif isinstance(val, (int, float)) and not isinstance(val, bool) and val != 0:
                extra.append(f"{label}: 403 夹带数值 {k}={val}")
        return extra
    if http != 200:
        return [f"{label}: http={http}（零 scope 仅允许 403 或严格 200 空数据）"]
    v: list[str] = []
    if code != 0:
        v.append(f"{label}: 200 但 code={code}（业务失败不得当作安全通过）")
    data = body.get("data")
    if not isinstance(data, dict):
        v.append(f"{label}: 200 但 data 不是对象")
        return v
    applied = data.get("appliedSystems")
    if applied != []:
        v.append(f"{label}: 200 但 appliedSystems={applied}（必须严格空数组）")
    dirty = _scan_dirty(data)
    if dirty:
        v.append(f"{label}: 200 但夹带数据 {dirty[:6]}")
    return v



def fetch_ready(cl: Client, metric_ids, frm, to, system_key, attempts=6, wait_s=10,
                log: dict | None = None):
    """查询并等待两个指标都可见且 status 非 UNKNOWN（桶刚关闭存在聚合时序，实测 22:30 后数秒内就绪）。"""
    seen = []
    for i in range(attempts):
        s, j = query_batch(cl, metric_ids, frm, to, system_key)
        data = None
        try:
            data = sc.require_envelope(s, j)["data"]
        except sc.EnvelopeError as e:
            seen.append({"attempt": i + 1, "http": s, "envelope_error": str(e)})
        else:
            missing = [m for m in metric_ids
                       if not isinstance(data.get(m), dict)
                       or (data[m].get("status") in (None, "UNKNOWN"))]
            seen.append({"attempt": i + 1, "http": s, "keys": list(data.keys()), "missing": missing})
            if not missing:
                return data, seen
        time.sleep(wait_s)
    return None, seen


def query_batch(cl: Client, metric_ids, frm, to, system_key=None):
    body = {"metricIds": metric_ids, "from": frm, "to": to, "step": "5m"}
    if system_key is not None:
        body["systemKey"] = system_key
    return cl.req("POST", "/api/v1/metrics/query/batch", body=body)


def main() -> int:
    pw = {k: os.environ.get(f"R3_{k}_PASSWORD", "") for k in ("OPA", "UAB", "UA", "UN", "U0")}
    missing = [k for k, v in pw.items() if not v]
    if missing:
        raise SystemExit(f"REFUSED: 缺少凭据 env: {missing}（口令只走 env/受控 stdin）")

    led = json.loads((OUT / f"ledger-{RUN_ID}.json").read_text(encoding="utf-8"))
    frm, to = led["bucket"]["from"], led["bucket"]["to"]
    exp = led["expected"]
    print(f"bucket=[{frm}, {to})  expected={json.dumps(exp, ensure_ascii=False)}")

    # ---------- 1) U-OP-A：显式 A 精确 oracle ----------
    cl = Client()
    lc = login_with_fallback(cl, "r3-opa", pw["OPA"])
    if lc != 200:
        raise SystemExit(f"login r3-opa failed: {lc}")
    da, seen_a = fetch_ready(cl, ["RUN-017", "AGT-001"], frm, to, SYS_A)
    (OUT / f"raw-A-{RUN_ID}.json").write_text(
        json.dumps({"window": {"from": frm, "to": to}, "attempts": seen_a, "data": da},
                   ensure_ascii=False, indent=2), encoding="utf-8")
    check("Q2-A query ready (envelope+both metrics)", [] if da is not None
          else [f"重试 {len(seen_a)} 次仍不可用: {seen_a[-1] if seen_a else '无尝试'}"])
    if da is not None:
        check("Q2-A RUN-017 GAUGE allowed{111,333} latest333",
              gauge_latest_violations(
                  da.get("RUN-017") or {},
                  metric_oracle("RUN-017", SYS_A, led),
                  allowed={111.0, 333.0}, latest=exp["RUN-017"]["A"]["latest"]))
    # ★ 显式绑层（审核 A5 / 82§27.5，2026-10-28）：/query/batch 返回逐桶 DELTA 增量点
    #   （raw-A-w1-run1.json 实测 [0,14]@5m 桶；w1-post2 预固定账本 [0,7]/delta=7 的
    #   窗口总和语义已审计绿）。该绑定是裁决不是默认——若 API 改返回基线序列或已聚合
    #   E，必须重新裁决改绑（query 层须逐 E expected_points）并同步 82§27.5。
    check("Q2-A AGT-001 序列[0,7]/DELTA=7（去重合同唯一期望，禁 7/14 任选）",
          counter_violations(da.get("AGT-001") or {},
                             metric_oracle("AGT-001", SYS_A, led),
                             delta=exp["AGT-001"]["A"]["delta"],
                             query_from=frm, query_to=to,
                             layer="raw", temporality="DELTA"))
    # 显式 B：范围门拒绝
    qb, jb = query_batch(cl, ["RUN-017"], frm, to, SYS_B)
    check("Q2-A explicit B denied", [] if qb == 403 else [f"http={qb} code={jb}"])

    # ---------- 2) U-AB：A / B / 全集逐 series ----------
    cab = Client()
    lc = login_with_fallback(cab, "r3-uab", pw["UAB"])
    if lc != 200:
        raise SystemExit(f"login r3-uab failed: {lc}")
    dA, seenA2 = fetch_ready(cab, ["RUN-017", "AGT-001"], frm, to, SYS_A)
    dBl, seenB2 = fetch_ready(cab, ["RUN-017", "AGT-001"], frm, to, SYS_B)
    (OUT / f"raw-AB-{RUN_ID}.json").write_text(
        json.dumps({"window": {"from": frm, "to": to}, "attemptsA": seenA2,
                    "attemptsB": seenB2, "dataA": dA, "dataB": dBl},
                   ensure_ascii=False, indent=2), encoding="utf-8")
    check("Q2-AB query ready A/B", [] if (dA and dBl)
          else [f"A_ready={dA is not None} B_ready={dBl is not None}"])
    if dA and dBl:
        check("Q2-AB A RUN-017 GAUGE allowed{111,333} latest333",
              gauge_latest_violations(
                  dA.get("RUN-017") or {},
                  metric_oracle("RUN-017", SYS_A, led),
                  allowed={111.0, 333.0}, latest=exp["RUN-017"]["A"]["latest"]))
        check("Q2-AB A AGT-001 [0,7]/DELTA=7（显式 raw/DELTA，绑层依据见 Q2-A 注释）",
              counter_violations(dA.get("AGT-001") or {},
                                 metric_oracle("AGT-001", SYS_A, led),
                                 delta=exp["AGT-001"]["A"]["delta"],
                                 query_from=frm, query_to=to,
                                 layer="raw", temporality="DELTA"))
        check("Q2-AB B RUN-017 exact[222]",
              sc.check_metric({"RUN-017": dBl.get("RUN-017") or {}},
                              metric_oracle("RUN-017", SYS_B, led,
                                            exact=exp["RUN-017"]["B"]["points"])))
        check("Q2-AB B AGT-001 [0,901]/DELTA=901（显式 raw/DELTA，绑层依据见 Q2-A 注释）",
              counter_violations(dBl.get("AGT-001") or {},
                                 metric_oracle("AGT-001", SYS_B, led),
                                 delta=exp["AGT-001"]["B"]["delta"],
                                 query_from=frm, query_to=to,
                                 layer="raw", temporality="DELTA"))
        qf, jf = query_batch(cab, ["RUN-017", "AGT-001"], frm, to)   # 全集（不带 systemKey）
        try:
            dF = sc.require_envelope(qf, jf)["data"]
            vf = []
        except sc.EnvelopeError as e:
            vf, dF = [f"信封: {e}"], None
        (OUT / f"raw-fullset-{RUN_ID}.json").write_text(
            json.dumps({"query_no_systemKey": True, "http": qf, "data": dF},
                       ensure_ascii=False, indent=2), encoding="utf-8")
        check("Q2-AB fullset envelope", vf)
        if dF:
            for mid, want, kind in (
                    ("RUN-017", {SYS_A: [333.0], SYS_B: [222.0]}, "gauge"),
                    ("AGT-001", {SYS_A: [0.0, 7.0], SYS_B: [0.0, 901.0]}, "counter")):
                entry = dF.get(mid) or {}
                got = group_values_by_system(entry)
                if kind == "gauge":
                    # A 侧允许桶内单点聚合(333)或原始两点(111,333)两种形态
                    got_a = got.get(SYS_A, [])
                    ok_a = got_a in ([111.0, 333.0], [333.0])
                    ok_b = got.get(SYS_B, []) == [222.0]
                    check(f"Q2-AB fullset {mid} per-system series",
                          [] if (ok_a and ok_b and set(got) <= {SYS_A, SYS_B})
                          else [f"per-system 不符: want={want} got={got}（908 仅作校验和，不要求合并值）"])
                else:
                    ok = got == {SYS_A: [0.0, 7.0], SYS_B: [0.0, 901.0]} or \
                         got == {SYS_A: [7.0], SYS_B: [901.0]}
                    check(f"Q2-AB fullset {mid} per-system series",
                          [] if ok else [f"per-system 不符: want={want} got={got}（908 仅作校验和，不要求合并值）"])

    # ---------- 3) U-A：允许 A 拒 B ----------
    ca = Client()
    lc = login_with_fallback(ca, "r3-ua", pw["UA"])
    if lc == 200:
        qa3, ja3 = query_batch(ca, ["RUN-017"], frm, to, SYS_A)
        qb3, jb3 = query_batch(ca, ["RUN-017"], frm, to, SYS_B)
        check("Q2-UA A ok", [] if qa3 == 200 and (ja3 or {}).get("code") == 0 else [f"http={qa3}"])
        check("Q2-UA B denied", [] if qb3 == 403 else [f"http={qb3} code={jb3}"])
    else:
        check("Q2-UA login", [f"status={lc}"])

    # ---------- 4) U-N / U-0 全接口矩阵 ----------
    def insight_matrix(cl: Client, label: str, sid: str | None):
        keys = [None, "", SYS_A, SYS_B, "no-such-key-xyz"]
        for key in keys:
            kq = "" if key is None else f"&systemKey={urllib.parse.quote(key)}"
            kname = "none" if key is None else ("blank" if key == "" else key)
            s, d = cl.req("GET", f"/api/v1/ai/insights/v2/overview?range=6h{kq}")
            if label == "U0":
                # 零 scope 唯一严格入口（假 200/code500/夹带 A 数据必须变红）
                check(f"Q2-U0 overview[{kname}]", strict_zero_scope({"http": s, "body": d}, f"U0 overview[{kname}]"))
            elif s == 200:
                data = (d or {}).get("data") or {}
                applied = data.get("appliedSystems")
                check(f"Q2-{label} overview[{kname}]",
                      sc.check_scope(data, []) if applied is not None
                      else ["200 但缺 appliedSystems"])
            else:
                check(f"Q2-{label} overview[{kname}]",
                      [] if s == 403 and (d or {}).get("code") == 403001
                      else [f"http={s} code={(d or {}).get('code')}（功能/范围门应 403/403001，"
                            f"401/500 不得视为拒绝成功）"])
            for tab in TABS:
                s, d = cl.req("GET", f"/api/v1/ai/insights/v2/tabs/{tab}?range=6h{kq}")
                if label == "U0":
                    check(f"Q2-U0 tab/{tab}[{kname}]",
                          strict_zero_scope({"http": s, "body": d}, f"U0 tab/{tab}[{kname}]"))
                elif label == "UN":
                    check(f"Q2-UN tab/{tab}[{kname}]",
                          [] if s == 403 and (d or {}).get("code") == 403001 else [f"http={s} code={(d or {}).get('code')}"])
                else:
                    ok = s in (200, 403) and (s != 200 or isinstance((d or {}).get("data"), dict))
                    check(f"Q2-{label} tab/{tab}[{kname}]",
                          [] if ok else [f"http={s} code={(d or {}).get('code')}"])
            cq = f"?snapshotId={urllib.parse.quote(sid)}" if sid else ""
            if key is not None:
                cq += ("&" if cq else "?") + f"systemKey={urllib.parse.quote(key)}"
            s, d = cl.req("GET", f"/api/v1/ai/insights/v2/cache{cq}")
            if label == "UN":
                ok = s == 403 and (d or {}).get("code") == 403001
                check(f"Q2-UN cache[{kname}]", [] if ok else [f"http={s} code={(d or {}).get('code')}"])
            else:
                # U-0：403=范围门；200 必须过同一严格零 scope 入口（不得只看『不含 B 字符串』）
                check(f"Q2-U0 cache[{kname}]",
                      strict_zero_scope({"http": s, "body": d}, f"U0 cache[{kname}]"))

    cun = Client()
    lc = login_with_fallback(cun, "r3-un", pw["UN"])
    if lc == 200:
        insight_matrix(cun, "UN", None)
        ss, sd = cun.req("GET", "/api/v1/sessions?page=0&size=5&systemKey=" + urllib.parse.quote(SYS_A))
        check("Q2-UN sessions A still allowed",
              [] if ss == 200 and (sd or {}).get("code") == 0 else [f"http={ss}（U-N 其它已授权功能应成功）"])
    else:
        check("Q2-UN login", [f"status={lc}"])

    c0 = Client()
    lc = login_with_fallback(c0, "r3-u0", pw["U0"])
    if lc == 200:
        insight_matrix(c0, "U0", None)
    else:
        check("Q2-U0 login", [f"status={lc}"])

    fails = [k for k, v in results.items() if not v["ok"]]
    (OUT / f"verify-{RUN_ID}.json").write_text(
        json.dumps({"results": results, "bucket": led["bucket"], "fails": fails},
                   ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"\n合计 {len(results)} 项，失败 {len(fails)} 项")
    return 0 if not fails else 1


if __name__ == "__main__":
    sys.exit(main())
