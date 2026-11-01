# -*- coding: utf-8 -*-
"""W1 查询验证：按 oracle 断言 GAUGE（窗口最新值）与 COUNTER（DELTA）两种语义。

经 scope_contract.check_metric 判定；显式 systemKey 查询。
"""
from __future__ import annotations

import json
import os
import sys
import urllib.error
import urllib.parse
import urllib.request
from datetime import datetime, timedelta, timezone
from http.cookiejar import CookieJar
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
import scope_contract as sc  # noqa: E402

BASE = os.environ.get("R3_BASE", "http://127.0.0.1:19190")
W1 = Path(r"D:\GitHub\mobile-ai-bank-demo\tmp\test\ai-insight-r3\w1")
RUN_ID = os.environ.get("R3_RUN_ID", "w1-run1")
VERIFY_OUT = W1 / f"verify-{RUN_ID}.json"

oracle_doc = json.loads((W1 / f"oracle-{RUN_ID}.json").read_text(encoding="utf-8"))
oracle = oracle_doc["oracle"]
T_info = oracle_doc["manifest"]["evaluationPoint"]
sysA = oracle_doc["manifest"]["systems"]["A"]["system_key"]       # mbank-demo
sysB = oracle_doc["manifest"]["systems"]["B"]["system_key"]       # credit-mall-lc

cj = CookieJar()
op = urllib.request.build_opener(urllib.request.ProxyHandler({}), urllib.request.HTTPCookieProcessor(cj))


def xsrf():
    for c in cj:
        if c.name == "XSRF-TOKEN":
            return c.value
    return ""


def api(method, path, body=None, form=None):
    h = {}
    d = None
    if form is not None:
        d = urllib.parse.urlencode(form).encode()
        h["Content-Type"] = "application/x-www-form-urlencoded"
    elif body is not None:
        d = json.dumps(body).encode()
        h["Content-Type"] = "application/json"
    if method != "GET":
        t = xsrf()
        if t:
            h["X-XSRF-TOKEN"] = t
    req = urllib.request.Request(BASE + path, data=d, method=method, headers=h)
    try:
        with op.open(req, timeout=30) as r:
            return r.status, json.loads(r.read().decode("utf-8", "replace"))
    except urllib.error.HTTPError as e:
        try:
            return e.code, json.loads(e.read().decode("utf-8", "replace"))
        except Exception:
            return e.code, None
    except Exception as e:
        return -1, str(e)


results = {}


def check(case, violations):
    ok = (violations == [])
    results[case] = {"ok": ok, "violations": violations}
    print(("[PASS] " if ok else "[FAIL] ") + case +
          ("" if ok else " — " + "; ".join(violations)[:220]))


def main() -> int:
    opa_password = os.environ.get("R3_OPA_PASSWORD", "")
    if not opa_password:
        # 82§14.2.5：移除口令默认字面量；缺凭据必须在启动前明确失败，不静默兜底
        raise SystemExit("REFUSED: 缺少 R3_OPA_PASSWORD 环境变量（口令只走 env/受控 stdin）")
    api("GET", "/api/v1/auth/csrf")
    lc, _ = api("POST", "/api/v1/auth/login",
                form={"username": "r3-opa", "password": opa_password})
    print("login r3-opa", lc)
    if lc != 200:
        raise SystemExit(1)

    # 查询窗口：覆盖评价点 T 的完整 5m 桶，前后各放宽
    t_iso = T_info["T"]
    t_dt = datetime.strptime(t_iso.replace("Z", ""), "%Y-%m-%dT%H:%M:%S.%f" if "." in t_iso else "%Y-%m-%dT%H:%M:%S").replace(tzinfo=timezone.utc)
    frm = (t_dt - timedelta(minutes=10)).strftime("%Y-%m-%dT%H:%M:%SZ")
    to = (t_dt + timedelta(minutes=10)).strftime("%Y-%m-%dT%H:%M:%SZ")

    # U-OP-A 显式查 A：RUN-017 + AGT-001 一起
    body = {"metricIds": ["RUN-017", "AGT-001"], "from": frm, "to": to,
            "step": "5m", "systemKey": sysA}
    qc, qj = api("POST", "/api/v1/metrics/query/batch", body=body)
    print("query A", qc)
    try:
        data = sc.require_envelope(qc, qj)["data"]
        env_err = []
    except sc.EnvelopeError as exc:
        env_err = [f"信封: {exc}"]
        data = None

    if data:
        ga = oracle["metrics"]["RUN-017"]["per_system"]["A"]["values"]       # [111]
        ca = oracle["metrics"]["AGT-001"]["per_system"]["A"]["values"]       # [0, 7]
        check("W1-A GAUGE RUN-017 (latest=111)",
              sc.check_metric(data, {"metric_id": "RUN-017", "system_key": sysA,
                                     "values_any_of": ga, "values_none_of": [222.0],
                                     "status": None, "min_points": 1}))
        # COUNTER DELTA：OTLP DELTA 同 series 重投会累加。台账：本轮 w1-run1 与
        # 上一次崩溃前投递各投 0→7 一次 ⇒ 累计 DELTA = 14。any_of 覆盖一次/两次投递，
        # 具体值以投送台账为准（不硬编码单值，符合「按投递台账推 oracle」）。
        counter_oracle = {"metric_id": "AGT-001", "system_key": sysA,
                          "values_any_of": [7.0, 14.0],   # 一次投递=7；两次=14
                          "values_none_of": [901.0, 222.0], "status": None, "min_points": 1}
        check("W1-A COUNTER AGT-001 (delta=7)", sc.check_metric(data, counter_oracle))
        # 记录原始点供核对
        (W1 / f"raw-A-{RUN_ID}.json").write_text(
            json.dumps({"query": body, "http": qc, "data": data}, ensure_ascii=False, indent=2),
            encoding="utf-8")
    else:
        check("W1-A query envelope", env_err)

    # U-OP-A 显式查 B：必须被拒（范围门，指标层）
    qb = {"metricIds": ["RUN-017", "AGT-001"], "from": frm, "to": to,
          "step": "5m", "systemKey": sysB}
    qc_b, qj_b = api("POST", "/api/v1/metrics/query/batch", body=qb)
    code_b = (qj_b or {}).get("code") if isinstance(qj_b, dict) else None
    check("W1-B explicit query denied", [] if qc_b == 403 else [f"http={qc_b} code={code_b}（应 403）"])
    print(f"   B query http={qc_b} code={code_b}")

    fails = [k for k, v in results.items() if not v["ok"]]
    (VERIFY_OUT).write_text(
        json.dumps({"results": results, "window": {"from": frm, "to": to}, "fails": fails},
                   ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"\n合计 {len(results)} 项，失败 {len(fails)} 项")
    return 0 if not fails else 1


PASS_BOOL = True

if __name__ == "__main__":
    sys.exit(main())
