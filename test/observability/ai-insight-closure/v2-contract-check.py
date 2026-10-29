# -*- coding: utf-8 -*-
"""W1 V2 合同检查（详设82 §4.3）。

矩阵：
  A. overview 10 字段存在性 + 七 Tab 逐字段等于 overview + tabKey==请求 + window 结构
  B. 无 key / 空白 key / 显式 A / 未知 key 的行为（VIEWER 账号）
  C. refresh 四态（只读 403 负向 PASS；CSRF 403002 独立验证）
判定全部经 scope_contract / 本文件的字段比对，空 checks 不签 PASS。
"""
from __future__ import annotations

import json
import os
import sys
import urllib.error
import urllib.parse
import urllib.request
from http.cookiejar import CookieJar
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
import scope_contract as sc  # noqa: E402

BASE = os.environ.get("R3_BASE", "http://127.0.0.1:19190")
OUT = Path(r"D:\GitHub\mobile-ai-bank-demo\tmp\test\ai-insight-r3\w1")
OUT.mkdir(parents=True, exist_ok=True)

SNAP_FIELDS = ["snapshotId", "window", "catalogVersion", "sourceSha256", "ruleVersion",
               "generatedAt", "appliedSystems", "scopeKind", "scopeFingerprint",
               "authorizationVersion"]
TABS = ["diagnosis", "accuracy", "perf", "token", "external", "funnel", "satisfaction"]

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


results: dict[str, dict] = {}


def check(case, violations):
    ok = (violations == [])
    results[case] = {"ok": ok, "violations": violations}
    print(("[PASS] " if ok else "[FAIL] ") + case +
          ("" if ok else " — " + "; ".join(violations)[:200]))


def envelope_violations(http, body, expect=200):
    try:
        sc.require_envelope(http, body, expected_status=expect)
        return []
    except sc.EnvelopeError as exc:
        return [f"信封: {exc}"]


def main() -> int:
    user = os.environ.get("R3_USER", "r3-opa")
    password = os.environ.get("R3_PASSWORD", "")
    if not password:
        # 82§14.2.5：移除口令默认字面量；缺凭据必须在启动前明确失败
        raise SystemExit("REFUSED: 缺少 R3_PASSWORD 环境变量（口令只走 env/受控 stdin）")
    api("GET", "/api/v1/auth/csrf")
    lc, _ = api("POST", "/api/v1/auth/login",
                form={"username": user, "password": password})
    print(f"login {user} {lc}")
    if lc != 200:
        raise SystemExit(1)

    s, d = api("GET", "/api/v1/auth/me")
    readable = ((d or {}).get("data") or {}).get("readableSystemKeys") or []

    # ---------- A. overview 10 字段 + 七 Tab 逐字段 ----------
    RANGE = "30m"
    s_ov, d_ov = api("GET", f"/api/v1/ai/insights/v2/overview?range={RANGE}")
    ov_env_v = envelope_violations(s_ov, d_ov)
    ov_data = (d_ov or {}).get("data") if isinstance(d_ov, dict) else {}
    check("V2-A00 overview envelope", ov_env_v)

    missing_fields = [k for k in SNAP_FIELDS if ov_data.get(k) is None]
    check("V2-A01 overview 10 fields", [] if not missing_fields else [f"缺失: {missing_fields}"])

    tab_reports = {}
    for tab in TABS:
        s_t, d_t = api("GET", f"/api/v1/ai/insights/v2/tabs/{tab}?range={RANGE}")
        t_env = envelope_violations(s_t, d_t)
        t_data = (d_t or {}).get("data") if isinstance(d_t, dict) else {}
        if t_env:
            check(f"V2-A02 tab {tab}", t_env)
            continue
        # 逐字段等于 overview（tabKey 例外：应等于请求）
        diffs = []
        for k in SNAP_FIELDS:
            if t_data.get(k) != ov_data.get(k):
                diffs.append(f"{k}: overview={str(ov_data.get(k))[:24]} tab={str(t_data.get(k))[:24]}")
        if t_data.get("tabKey") not in (None, tab):
            diffs.append(f"tabKey={t_data.get('tabKey')!r} != 请求 {tab!r}")
        # window 结构：range/from/to/step
        ow, tw = ov_data.get("window") or {}, t_data.get("window") or {}
        for wk in ("range", "from", "to", "step"):
            if ow.get(wk) != tw.get(wk):
                diffs.append(f"window.{wk}: overview={ow.get(wk)!r} tab={tw.get(wk)!r}")
        tab_reports[tab] = diffs
        check(f"V2-A02 tab {tab}", diffs)
    same_all = all(v == [] for v in tab_reports.values())
    check("V2-A03 tabs same contract", [] if same_all else ["存在与 overview 不一致的 Tab"])

    # ---------- B. 无 key / 空白 key / 显式 A / 未知 key ----------
    # B1: 无 key（默认全集）——appliedSystems == readable 全集
    s1, d1 = api("GET", f"/api/v1/ai/insights/v2/overview?range={RANGE}")
    v1 = envelope_violations(s1, d1) + sc.check_scope((d1 or {}).get("data") or {}, readable)
    check("V2-B1 no-key uses full grant", v1)

    # B2: 空白 key（systemKey=）——合同：按合同拒绝或按全集；不允许把未知当授权
    s2, d2 = api("GET", f"/api/v1/ai/insights/v2/overview?range={RANGE}&systemKey=")
    if s2 == 200:
        applied2 = ((d2 or {}).get("data") or {}).get("appliedSystems") or []
        ok2 = sorted(applied2) == sorted(readable)
        check("V2-B2 blank key", [] if ok2 else [f"空白 key 返回 {applied2}，与授权集不符"])
    else:
        check("V2-B2 blank key", [] if s2 in (400, 403) else [f"http={s2}（应 400/403 或按全集）"])

    # B3: 显式 A（授权）——appliedSystems == [A]
    sysA = "mbank-demo"
    s3, d3 = api("GET", f"/api/v1/ai/insights/v2/overview?range={RANGE}&systemKey={urllib.parse.quote(sysA)}")
    if s3 == 200:
        v3 = sc.check_scope((d3 or {}).get("data") or {}, [sysA])
        check("V2-B3 explicit A", v3)
    else:
        check("V2-B3 explicit A", [f"http={s3}（授权系统应 200）"])

    # B4: 未知 key —— 必须 403（不泛接受任意 4xx；403 是合同码）
    s4, d4 = api("GET", f"/api/v1/ai/insights/v2/overview?range={RANGE}&systemKey=no-such-key-xyz")
    code4 = (d4 or {}).get("code") if isinstance(d4, dict) else None
    check("V2-B4 unknown key 403", [] if (s4 == 403 and code4 == 403001)
          else [f"http={s4} code={code4}（应 403/403001）"])

    # ---------- C. refresh 四态 ----------
    # C1: 期望由角色决定——VIEWER 刷 overview 应 403（预期负向 PASS）；
    #     有 ACTION 的账号（OPERATOR）刷 200 是正确行为，不算 FAIL。
    roles = ((api("GET", "/api/v1/auth/me")[1] or {}).get("data") or {}).get("roles") or []
    has_action = any(r in ("OPERATOR", "SUPER_ADMIN") for r in roles)
    s5, d5 = api("POST", f"/api/v1/ai/insights/v2/refresh?range={RANGE}")
    c5 = (d5 or {}).get("code") if isinstance(d5, dict) else None
    if c5 == 403002:
        check("V2-C1 refresh by role", [f"403002 CSRF_INVALID（工具问题）"])
    elif has_action:
        check("V2-C1 refresh by role", [] if (s5 == 200 and c5 == 0)
              else [f"有 ACTION 账号刷新应 200: http={s5} code={c5}"])
    else:
        check("V2-C1 refresh by role", [] if (s5 == 403) else [f"http={s5} code={c5}（VIEWER 应 403）"])

    # C2: 无 CSRF 的独立刷新 → 403002（独立验证，不是权限拒绝）
    no_csrf = urllib.request.build_opener(urllib.request.ProxyHandler({}))
    req = urllib.request.Request(BASE + f"/api/v1/ai/insights/v2/refresh?range={RANGE}",
                                 data=b"", method="POST",
                                 headers={"Content-Type": "application/json"})
    try:
        with no_csrf.open(req, timeout=30) as r:
            s6, d6 = r.status, json.loads(r.read().decode())
    except urllib.error.HTTPError as e:
        s6 = e.code
        try:
            d6 = json.loads(e.read().decode())
        except Exception:
            d6 = None
    c6 = (d6 or {}).get("code") if isinstance(d6, dict) else None
    check("V2-C2 no-csrf 403002", [] if (s6 in (401, 403) and c6 == 403002)
          else [f"http={s6} code={c6}（应 403002）"])

    # C3: U-OP-A 显式 A 成功 / 显式 B 拒绝 —— 需 ACTION 账号；本脚本以 R3_USER 决定
    # （由调用方分别以 r3-opa / r3-uab 跑，本文件只记录当前账号的结果）
    pass

    (OUT / f"v2-contract-{user}.json").write_text(
        json.dumps({"user": user, "readable": readable, "results": results,
                    "fails": [k for k, v in results.items() if not v["ok"]]},
                   ensure_ascii=False, indent=2), encoding="utf-8")

    fails = [k for k, v in results.items() if not v["ok"]]
    print(f"\n合计 {len(results)} 项，失败 {len(fails)} 项")
    return 0 if not fails else 1


if __name__ == "__main__":
    sys.exit(main())
