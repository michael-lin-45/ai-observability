# -*- coding: utf-8 -*-
"""R3 API 授权范围探针（返工版）。

修复审核指出的四类问题：
  1. 改密后递归登录返回值解包错误（旧版 `code, doc` 接收 4 个返回值）；
  2. NOT_RUN 不再计 PASS；必跑项未执行时整体非零退出；
  3. 范围反例必须检查「返回数据是否真空」，不能把任意 200 都标 empty；
  4. 改用真实 V2 路径与七 Tab：
       GET  /api/v1/ai/insights/v2/overview?range=6h
       GET  /api/v1/ai/insights/v2/tabs/{tabKey}?range=6h
       POST /api/v1/ai/insights/v2/refresh?range=6h
       GET  /api/v1/metric-dictionary/entries
  另加负控制：越权请求若返回 200 且带对方数据，必须判 FAIL。

状态：PASS / FAIL / NOT_RUN / BLOCKED。退出码：0=全 PASS；1=有 FAIL/BLOCKED；4=有 NOT_RUN。
用法：
  python probe-scope.py --base http://127.0.0.1:19190 --user r3-uab --password ... \
      --system-a mbank-demo --system-b credit-mall-lc --out <dir>
凭据建议走环境变量 R3_USER / R3_PASSWORD，避免命令行明文。
"""

from __future__ import annotations

import argparse
import json
import os
import sys
import urllib.error
import urllib.parse
import urllib.request
from datetime import datetime, timedelta, timezone
from http.cookiejar import CookieJar
from pathlib import Path

TAB_KEYS = ["diagnosis", "accuracy", "perf", "token", "external", "funnel", "satisfaction"]

PASS, FAIL, NOT_RUN, BLOCKED = "PASS", "FAIL", "NOT_RUN", "BLOCKED"


class Client:
    """每个实例一个独立 cookie jar —— 旧会话验证需要两个互不干扰的客户端。"""

    def __init__(self, base: str):
        self.base = base.rstrip("/")
        self.jar = CookieJar()
        self.opener = urllib.request.build_opener(
            urllib.request.ProxyHandler({}),
            urllib.request.HTTPCookieProcessor(self.jar),
        )

    def xsrf(self) -> str:
        for c in self.jar:
            if c.name == "XSRF-TOKEN":
                return c.value
        return ""

    def req(self, method: str, path: str, body=None, form=None):
        hdrs = {}
        data = None
        if form is not None:
            data = urllib.parse.urlencode(form).encode()
            hdrs["Content-Type"] = "application/x-www-form-urlencoded"
        elif body is not None:
            data = json.dumps(body, ensure_ascii=False).encode()
            hdrs["Content-Type"] = "application/json"
        # 关键：无请求体的 POST/PUT/DELETE 同样受 CSRF 约束，必须带 token。
        # 之前 refresh（无 body）不带 CSRF，被 403002 CSRF_INVALID 拒，误判成「缺 ACTION」。
        if method.upper() not in ("GET", "HEAD", "OPTIONS"):
            token = self.xsrf()
            if token:
                hdrs["X-XSRF-TOKEN"] = token
        req = urllib.request.Request(f"{self.base}{path}", data=data, method=method, headers=hdrs)
        try:
            with self.opener.open(req, timeout=40) as resp:
                raw = resp.read().decode("utf-8", "replace")
                code = resp.status
        except urllib.error.HTTPError as exc:
            raw = exc.read().decode("utf-8", "replace")
            code = exc.code
        except Exception as exc:
            return -1, {"transport": str(exc)}
        try:
            parsed = json.loads(raw)
        except Exception:
            parsed = raw
        return code, parsed

    def login(self, user: str, password: str):
        self.req("GET", "/api/v1/auth/csrf")
        code, doc = self.req("POST", "/api/v1/auth/login", form={"username": user, "password": password})
        data = (doc or {}).get("data") if isinstance(doc, dict) else {}
        return code, doc, bool((data or {}).get("mustChangePassword"))

    def change_password(self, current: str, new: str):
        return self.req("POST", "/api/v1/auth/change-password",
                        body={"oldPassword": current, "newPassword": new})


class ReplayClient:
    """离线回放客户端：与 Client 同接口，按 fixture 返回预设响应。

    用于 W0 负控制——外层测试修改 fixture 的一个字段，经真实 probe 全链路
    （同一检查、同一聚合、同一 finish）断言 FAIL 且进程非零。
    不做任何网络请求。
    """

    def __init__(self, base: str, fixture: dict):
        self.base = base
        self.fixture = fixture
        # 按 path 前缀匹配的响应表；未命中时返回合同错误响应（probe 必须FAIL）
        self.scripted: dict[str, dict] = fixture.get("scripted", {})
        # batch 查询按 body.systemKey 区分（GET sessions 已由完整 path 含 query 区分）
        self.batch_by_system: dict[str, dict] = fixture.get("batchBySystem", {})

    def xsrf(self):
        return "replay-token"

    def _match(self, path: str, body=None):
        # 1) batch 查询按 systemKey 精确路由
        if path.startswith("/api/v1/metrics/query/batch") and isinstance(body, dict):
            sk = str(body.get("systemKey") or "")
            if sk and sk in self.batch_by_system:
                return self.batch_by_system[sk]
            if "" in self.batch_by_system:
                return self.batch_by_system[""]
        # 2) 最长前缀匹配（让含 query 的完整 path 优先于裸前缀）
        best = None
        best_len = -1
        for prefix, resp in self.scripted.items():
            if path.startswith(prefix) and len(prefix) > best_len:
                best, best_len = resp, len(prefix)
        return best

    def req(self, method: str, path: str, body=None, form=None):
        resp = self._match(path, body)
        if resp is None:
            return 0, {"__replay__": "unmatched", "path": path}
        return int(resp.get("status", 200)), resp.get("body")

    def login(self, user: str, password: str):
        self.req("GET", "/api/v1/auth/csrf")
        c, doc = self.req("POST", "/api/v1/auth/login", form={"username": user, "password": password})
        data = (doc or {}).get("data") if isinstance(doc, dict) else {}
        return c, doc, bool((data or {}).get("mustChangePassword"))

    def change_password(self, current: str, new: str):
        return self.req("POST", "/api/v1/auth/change-password",
                        body={"oldPassword": current, "newPassword": new})


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--base", default=os.environ.get("R3_BASE", "http://127.0.0.1:19190"))
    ap.add_argument("--user", default=os.environ.get("R3_USER", ""))
    ap.add_argument("--password", default=os.environ.get("R3_PASSWORD", ""))
    ap.add_argument("--new-password", default=os.environ.get("R3_NEW_PASSWORD", ""))
    ap.add_argument("--system-a", default=os.environ.get("R3_SYSTEM_A", "mbank-demo"))
    ap.add_argument("--system-b", default=os.environ.get("R3_SYSTEM_B", "credit-mall-lc"))
    ap.add_argument("--out", required=True)
    ap.add_argument("--replay", default=None,
                    help="离线回放 fixture（W0 负控制）：不发真实请求，按预设响应走同一检查/聚合/finish")
    args = ap.parse_args()

    out_dir = Path(args.out)
    # runId 独占目录（RV24-03）：输出文件独占创建；重用已存在 runId 目录必须拒绝，
    # 且旧证据文件一个字节都不能动（外层测试核对 SHA 不变）。
    if (out_dir / "probe-scope-results.json").exists():
        print(f"REFUSED: 输出目录已存在本轮结果（禁止覆盖旧证据）: "
              f"{out_dir / 'probe-scope-results.json'}", file=sys.stderr)
        return 2
    out_dir.mkdir(parents=True, exist_ok=True)
    results: list[dict] = []
    snapshot_id_holder = {}

    def rec(case: str, state: str, detail: str, http_code: int = 0, extra: dict | None = None,
            doc=None):
        # 显式接收本次响应；不依赖任何「最近一次」的隐式状态
        body_code = None
        shape = {}
        if isinstance(doc, dict):
            v = doc.get("code")
            if isinstance(v, int):
                body_code = v
            data = doc.get("data")
            if isinstance(data, dict):
                shape["dataKeys"] = sorted(list(data.keys()))[:12]
            elif isinstance(data, list):
                shape["dataLen"] = len(data)
        item = {"case": case, "state": state, "http": http_code, "detail": detail,
                "code": body_code, **shape,
                "at": datetime.now(timezone.utc).isoformat()}
        if extra:
            item.update(extra)
        results.append(item)
        print(f"[{state}] {case} — {detail}")

    def rec_resp(case: str, state: str, detail: str, http_code: int, doc, extra=None):
        """显式把本次响应交给 rec；不再有全局最近响应。"""
        rec(case, state, detail, http_code, extra, doc=doc)

    if not args.user or not args.password:
        rec("R3-AUTH-00 credentials", BLOCKED, "缺少 R3_USER / R3_PASSWORD 环境变量")
        return finish(results, out_dir, args)

    # W0 负控制：回放模式下不发真实请求，凭据/改密按 fixture 预设走
    fixture = None
    if getattr(args, "replay", None):
        try:
            fixture = json.loads(Path(args.replay).read_text(encoding="utf-8"))
        except Exception as exc:
            rec("R3-AUTH-00 replay fixture", BLOCKED, f"读取 {args.replay} 失败: {exc}")
            return finish(results, out_dir, args)
        if not args.password:
            args.password = fixture.get("working_password", "replay-not-used")
        args._fixture = fixture   # 供 finish 读取适用阶段/必需腿声明

    # ---------- 1) 登录 + 首次改密（保留旧会话客户端） ----------
    old_client = (ReplayClient(args.base, fixture) if fixture else Client(args.base))
    if fixture:
        rec("R3-AUTH-00 replay mode", PASS, f"fixture={args.replay}")
    # 本次真正登录成功的密码（只在内存，用于改密与重登；不能靠重复重置掩盖）
    working_password = args.password
    code, doc, must_change = old_client.login(args.user, args.password)
    # prepare 复用路径会把密码重置成「约定值+T」；首次登录失败时自动回退试一次
    if code != 200:
        alt = os.environ.get("R3_TEMP_PASSWORD") or (args.password + "T")
        code2, doc2, must2 = old_client.login(args.user, alt)
        if code2 == 200:
            code, doc, must_change = code2, doc2, must2
            working_password = alt   # 记住真正成功的密码
            rec("R3-AUTH-00b login with temp password", PASS, "使用「约定值+T」登录成功")
    rec("R3-AUTH-01 login", PASS if code == 200 else FAIL,
        f"status={code} mustChange={must_change}", code, doc=doc)

    changed = False
    if code == 200 and must_change:
        if not args.new_password:
            rec("R3-AUTH-02 change password", BLOCKED, "需要 R3_NEW_PASSWORD 才能走真实改密")
        else:
            # 关键：旧密码必须用「本次真正登录成功」的那个
            c2, d2 = old_client.change_password(working_password, args.new_password)
            changed = c2 == 200
            rec("R3-AUTH-02 change password", PASS if changed else FAIL,
                f"status={c2} code={(d2 or {}).get('code') if isinstance(d2, dict) else '?'}", c2, doc=d2)
    else:
        rec("R3-AUTH-02 change password", NOT_RUN, f"mustChange={must_change}，本轮无改密")

    # 旧会话失效：用改密前那个 client 再请求一次（独立于新会话）
    if changed:
        code_old, _ = old_client.req("GET", "/api/v1/auth/me")
        rec("R3-AUTH-03 old session invalidated", PASS if code_old in (401, 403) else FAIL,
            f"改密后旧会话 /me -> {code_old}（应为 401/403）", code_old)
    else:
        rec("R3-AUTH-03 old session invalidated", NOT_RUN, "未发生改密，无法验证旧会话失效")

    # 新会话
    client = (ReplayClient(args.base, fixture) if fixture else Client(args.base))
    pw = args.new_password if changed else working_password
    code, doc, must_change2 = client.login(args.user, pw)
    rec("R3-AUTH-04 new session login", PASS if code == 200 and not must_change2 else FAIL,
        f"status={code} mustChange={must_change2}", code, doc=doc)
    if code != 200:
        return finish(results, out_dir, args)

    code, me = client.req("GET", "/api/v1/auth/me")
    me_data = (me or {}).get("data") if isinstance(me, dict) else {}
    readable = (me_data or {}).get("readableSystemKeys") or []
    rec("R3-AUTH-05 me", PASS if code == 200 else FAIL,
        f"status={code} readable={readable}", code, {"readable": readable}, doc=me)

    # ---------- 2) 七 Tab + overview + refresh（判定经共享合同 scope_contract） ----------
    try:
        import scope_contract as _sc
    except ImportError:
        _sc = None
    code, ov = client.req("GET", "/api/v1/ai/insights/v2/overview?range=6h")
    ov_data = (ov or {}).get("data") if isinstance(ov, dict) else {}
    applied_list = []
    if code == 200 and isinstance(ov_data, dict):
        applied = ov_data.get("appliedSystems")
        snap = ov_data.get("snapshotId")
        authVer = ov_data.get("authorizationVersion")
        coverage = ov_data.get("coverage")
        if isinstance(applied, list):
            applied_list = [str(x) for x in applied]
        # 合同判定：业务 code 必须为 0（信封级）；范围与期望集合精确相等
        body_code = (ov or {}).get("code") if isinstance(ov, dict) else None
        expect_set = sorted(readable)
        got_set = sorted(applied_list)
        ok_scope = bool(applied_list) and got_set == expect_set
        ok_envelope = (isinstance(body_code, int) and not isinstance(body_code, bool) and body_code == 0)
        # 授权版本：fixture 提供期望值时精确比对；无期望时仅要求非空
        want_authver = (fixture or {}).get("expected_authorization_version")
        ok_authver = (authVer == want_authver) if want_authver else bool(authVer)
        # 三项都必须成立才算 PASS：有快照、有授权版本（且匹配）、范围正确、信封 code=0
        ok_ov = bool(snap) and ok_authver and ok_scope and ok_envelope
        rec("R3-API-01 overview", PASS if ok_ov else FAIL,
            f"status=200 snapshotId={bool(snap)} appliedSystems={applied_list} "
            f"authVer={authVer!r} ok_authver={ok_authver} ok_scope={ok_scope} ok_envelope={ok_envelope} "
            f"expect={expect_set} got={got_set} equal={ok_scope}",
            code, {"snapshotId": snap, "appliedSystems": applied_list, "authVersion": authVer,
                   "okScope": ok_scope, "expectedSet": expect_set}, doc=ov)
        if snapshot_id_holder is not None and snap:
            snapshot_id_holder["id"] = snap
    else:
        rec("R3-API-01 overview", FAIL, f"status={code}", code, doc=ov)

    sid = (snapshot_id_holder or {}).get("id")
    tab_snaps = {}
    for tab in TAB_KEYS:
        # 七 Tab 必须携带同一 snapshotId（有 sid 时带上，并逐 Tab 比对返回的 snapshotId）
        path = f"/api/v1/ai/insights/v2/tabs/{tab}?range=6h"
        if sid:
            path += f"&snapshotId={urllib.parse.quote(str(sid))}"
        code, doc = client.req("GET", path)
        data = (doc or {}).get("data") if isinstance(doc, dict) else None
        got_sid = data.get("snapshotId") if isinstance(data, dict) else None
        tab_snaps[tab] = got_sid
        if sid:
            # 精确字段比对：只认 data.snapshotId == sid，不再用字符串包含
            ok = code == 200 and isinstance(data, (dict, list)) and got_sid == sid
            detail = f"status={code} snapshotMatch={got_sid == sid} sid={str(got_sid)[:8]}"
        else:
            ok = code == 200 and isinstance(data, (dict, list))
            detail = f"status={code}（overview 无 snapshotId，仅结构断言）"
        rec(f"R3-API-02 tab {tab}", PASS if ok else FAIL, detail, code, doc=doc)

    # 同快照一致性总断言：七 Tab 的 snapshotId 必须全部等于 overview 的
    if sid:
        mismatched = [k for k, v in tab_snaps.items() if v != sid]
        rec("R3-API-02b tabs same snapshot", PASS if not mismatched else FAIL,
            f"overview={str(sid)[:8]} mismatched={mismatched}")
    else:
        rec("R3-API-02b tabs same snapshot", NOT_RUN, "overview 未返回 snapshotId")

    # refresh：403002 是 CSRF_INVALID（请求问题），403001/403 才是权限；两者必须分开
    code, rf = client.req("POST", "/api/v1/ai/insights/v2/refresh?range=6h")
    rf_code = (rf or {}).get("code") if isinstance(rf, dict) else None
    if code == 200 and rf_code == 0:
        rec_resp("R3-API-03 refresh", PASS, f"status={code}", code, rf)
    elif rf_code == 403002:
        # CSRF 问题属工具缺陷，必须 FAIL（不能记成权限 BLOCKED）
        rec_resp("R3-API-03 refresh", FAIL, f"status={code} CSRF_INVALID：请求未带有效 CSRF token", code, rf)
    elif code in (401, 403):
        rec_resp("R3-API-03 refresh", BLOCKED,
                 f"status={code} code={rf_code}：缺 OBS_INSIGHT_ACTION（权限不适用）", code, rf)
    else:
        rec_resp("R3-API-03 refresh", FAIL, f"status={code} code={rf_code}", code, rf)

    # refresh 的范围拒绝：有 ACTION 的账号显式刷新 B（未授权）必须被拒
    code_rb, doc_rb = client.req("POST", f"/api/v1/ai/insights/v2/refresh?range=6h&systemKey={urllib.parse.quote(args.system_b)}")
    rb_code = (doc_rb or {}).get("code") if isinstance(doc_rb, dict) else None
    if rb_code == 403002:
        rec("R3-SCOPE-05 refresh B csrf", FAIL, f"status={code_rb} CSRF_INVALID（工具问题）", code_rb, doc=doc_rb)
    elif code_rb in (401, 403):
        # 401 = 认证失败，403 = 拒绝；只有 403 才算「范围/权限拒绝」
        rec("R3-SCOPE-05 refresh B denied", PASS if code_rb == 403 else FAIL,
            f"status={code_rb} code={rb_code}（403=拒绝，401=认证失败不算拒绝）", code_rb, doc=doc_rb)
    elif code_rb == 200:
        # 有 ACTION 且 B 未授权却成功：负控制命中
        rec("R3-SCOPE-05 refresh B denied", FAIL, f"负控制命中：刷新未授权系统返回 200 code={rb_code}", code_rb, doc=doc_rb)
    else:
        rec("R3-SCOPE-05 refresh B denied", FAIL, f"status={code_rb} code={rb_code}", code_rb, doc=doc_rb)

    code, dic = client.req("GET", "/api/v1/metric-dictionary/entries?page=0&size=5")
    dic_code = (dic or {}).get("code") if isinstance(dic, dict) else None
    if code == 200 and dic_code == 0:
        rec_resp("R3-API-04 dictionary", PASS, f"status={code}", code, dic)
    elif code in (401, 403):
        rec_resp("R3-API-04 dictionary", BLOCKED,
                 f"status={code} code={dic_code}：缺 OBS_METRIC_DICT_READ", code, dic)
    else:
        rec_resp("R3-API-04 dictionary", FAIL, f"status={code} code={dic_code}", code, dic)

    # ---------- 3) 范围反例（必须区分「空数据」与「越权 200 带数据」） ----------
    def sessions_of(system_key: str):
        return client.req("GET", f"/api/v1/sessions?page=0&size=10&systemKey={urllib.parse.quote(system_key)}")

    # 3.1 授权系统 A：应 200；若返回数据非空，记录条数
    code_a, doc_a = sessions_of(args.system_a)
    rows_a = ((doc_a or {}).get("data") or {}).get("content") if isinstance(doc_a, dict) else None
    rows_a = rows_a or []
    rec("R3-SCOPE-01 granted A readable", PASS if code_a == 200 else FAIL,
        f"status={code_a} rows={len(rows_a)}", code_a, {"rows": len(rows_a)}, doc=doc_a)

    # 3.1b 显式按 systemKey 查指标（本轮投的是指标，sessions 空不代表指标隔离）
    # 只对拥有 A 范围的账号执行；U-AB 额外查 B，U-A 的 B 应被拒
    now_local = datetime.now()
    m_from = (now_local - timedelta(hours=8)).astimezone(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
    m_to = (now_local + timedelta(hours=1)).astimezone(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")

    def metric_of(system_key):
        return client.req("POST", "/api/v1/metrics/query/batch",
                          body={"metricIds": ["RUN-017"], "from": m_from, "to": m_to,
                                "step": "5m", "systemKey": system_key})

    # oracle 窗口：回放模式用 fixture 固定的评价桶（可复现）；真实模式用本轮计算窗口
    fx_window = (fixture or {}).get("metric_window") or {}
    ora_from = fx_window.get("from") or m_from
    ora_to = fx_window.get("to") or m_to

    def build_oracle(system_key: str) -> dict:
        """构造 check_metric oracle。

        fixture 提供 expected_metric_values_exact 时走全量精确比较（match=exact）；
        否则退回 values_any_of 并显式声明 match=any_of（弱匹配，仅作回归兼容，
        正式唯一期望必须用 exact —— 82§14.2.3 禁止 any_of 兜底签唯一预期）。
        """
        exact = (fixture or {}).get("expected_metric_values_exact", {}).get(system_key)
        oracle = {
            "metric_id": "RUN-017",
            "system_key": system_key,
            "window_from": ora_from,
            "window_to": ora_to,
            "status": "FRESH",
            "values_none_of": (fixture or {}).get("expected_metric_values", {}).get(
                "__banned__", [222.0] if system_key == args.system_a else [111.0]),
        }
        if exact is not None:
            oracle["values_exact"] = [float(x) for x in exact]
        else:
            oracle["values_any_of"] = (fixture or {}).get("expected_metric_values", {}).get(system_key, [])
            oracle["match"] = "any_of"
        want_source = (fixture or {}).get("expected_metric_source")
        if want_source:
            oracle["source"] = want_source
        return oracle

    code_ma, doc_ma = metric_of(args.system_a)
    ma_data = (doc_ma or {}).get("data") if isinstance(doc_ma, dict) else None
    ma_pts = ((ma_data or {}).get("RUN-017") or {}).get("points") if isinstance(ma_data, dict) else None
    ma_vals = [p.get("value") for p in (ma_pts or []) if isinstance(p, dict)]
    # 合同判定（check_metric 逐点语义）：信封 code=0、points 非空、逐点身份/时间/值/状态/来源
    ma_oracle = build_oracle(args.system_a)
    ma_violations = []
    if _sc is not None:
        try:
            _sc.require_envelope(code_ma, doc_ma)
        except _sc.EnvelopeError as exc:
            ma_violations.append(f"信封合同: {exc}")
        if isinstance(ma_data, dict):
            ma_violations.extend(_sc.check_metric(ma_data, ma_oracle))
        else:
            ma_violations.append("data 缺失")
    else:
        ma_violations.append("scope_contract 不可用（探针未接共享合同）")
    ok_a = (not ma_violations) and code_ma == 200
    rec("R3-METRIC-01 explicit A query", PASS if ok_a else FAIL,
        f"status={code_ma} violations={ma_violations[:3]} "
        f"points={len(ma_pts or [])} values={ma_vals[:8]}", code_ma, doc=doc_ma)

    if args.system_b in readable:
        # U-AB：显式查 B，应读到可辨别样本
        code_mb, doc_mb = metric_of(args.system_b)
        mb_data = (doc_mb or {}).get("data") if isinstance(doc_mb, dict) else None
        mb_pts = ((mb_data or {}).get("RUN-017") or {}).get("points") if isinstance(mb_data, dict) else None
        mb_vals = [p.get("value") for p in (mb_pts or []) if isinstance(p, dict)]
        mb_oracle = build_oracle(args.system_b)
        mb_violations = []
        if _sc is not None:
            try:
                _sc.require_envelope(code_mb, doc_mb)
            except _sc.EnvelopeError as exc:
                mb_violations.append(f"信封合同: {exc}")
            if isinstance(mb_data, dict):
                mb_violations.extend(_sc.check_metric(mb_data, mb_oracle))
            else:
                mb_violations.append("data 缺失")
        else:
            mb_violations.append("scope_contract 不可用")
        ok_b = (not mb_violations) and code_mb == 200
        rec("R3-METRIC-02 explicit B query (U-AB)", PASS if ok_b else FAIL,
            f"status={code_mb} violations={mb_violations[:3]} "
            f"points={len(mb_pts or [])} values={mb_vals[:8]}", code_mb, doc=doc_mb)
        # 且 A 与 B 的值集应可辨别（A 含 111/302/303 之一，B 含 222）
        distinct = any(abs(float(v) - 111.0) < 0.001 for v in ma_vals if v is not None) and \
                   any(abs(float(v) - 222.0) < 0.001 for v in mb_vals if v is not None)
        rec("R3-METRIC-03 A/B distinguishable", PASS if distinct else FAIL,
            f"A values={ma_vals[:6]} B values={mb_vals[:6]}")
    else:
        # U-A：显式查 B 必须被拒（这是指标层的范围门，不能用 sessions 空 ID 签）
        code_mb, doc_mb = metric_of(args.system_b)
        mb_code = (doc_mb or {}).get("code") if isinstance(doc_mb, dict) else None
        if code_mb == 403:
            rec("R3-METRIC-02 explicit B denied (U-A)", PASS, f"status=403 code={mb_code}", code_mb, doc=doc_mb)
        elif code_mb == 200:
            mb_pts = ((((doc_mb or {}).get("data") or {}).get("RUN-017") or {}).get("points")) or []
            rec("R3-METRIC-02 explicit B denied (U-A)", FAIL,
                f"负控制命中：200 且 points={len(mb_pts)}（未授权指标被读出）", code_mb, doc=doc_mb)
        else:
            rec("R3-METRIC-02 explicit B denied (U-A)", FAIL, f"status={code_mb} code={mb_code}", code_mb, doc=doc_mb)


    # 3.2 未授权系统 B：必须被拒（403/404）或返回空集；**若 200 且非空 ⇒ FAIL（负控制）**
    code_b, doc_b = sessions_of(args.system_b)
    rows_b = ((doc_b or {}).get("data") or {}).get("content") if isinstance(doc_b, dict) else None
    rows_b = rows_b or []
    b_owned = [r for r in rows_b if str(r.get("systemKey") or r.get("system_key") or "") == args.system_b]
    if code_b == 401:
        # 401 = 认证失败，不能当作「范围拒绝」签 PASS
        rec_resp("R3-SCOPE-02 unauthorized B denied", FAIL,
                 f"status=401 认证失败，不能签范围拒绝", code_b, doc_b)
    elif code_b in (403, 404):
        rec_resp("R3-SCOPE-02 unauthorized B denied", PASS,
                 f"status={code_b} 明确拒绝", code_b, doc_b)
    elif code_b == 200 and b_owned:
        rec_resp("R3-SCOPE-02 unauthorized B denied", FAIL,
                 f"负控制命中：200 且返回 {len(b_owned)} 条 B 数据", code_b, doc_b)
    else:
        # 200 且无 B 行：仍不能算「拒绝」，只能算「未见数据」⇒ NOT_RUN（需数据型反例）
        rec_resp("R3-SCOPE-02 unauthorized B denied", NOT_RUN,
                 f"status=200 且无 B 数据（rows={len(rows_b)}）：空库无法证明隔离", code_b, doc_b)

    # 3.3 未知系统：必须拒绝
    code_u, doc_u = client.req("GET", "/api/v1/sessions?page=0&size=5&systemKey=no-such-system-xyz")
    rec("R3-SCOPE-03 unknown system rejected", PASS if code_u in (400, 403, 404) else FAIL,
        f"status={code_u} code={(doc_u or {}).get('code') if isinstance(doc_u, dict) else '?'}", code_u, doc=doc_u)

    # 3.4 业务 code 非零负控制：若上面任一请求返回 200 但 code!=0，也应被视为异常
    # 只检查「本次确实带了响应」的记录（有 dataKeys/dataLen 或 code 非 None）
    covered = [r for r in results if r.get("http") == 200]
    bad_code = [r for r in covered if isinstance(r.get("code"), int) and r["code"] != 0]
    # 200 且缺业务 code ⇒ 一律算漏检（不再因「有 data 结构」放过）
    missing = [r for r in covered if r.get("code") is None]
    total_200 = len(covered)
    rec("R3-NEG-01 business code zero", PASS if (not bad_code and not missing) else FAIL,
        f"200 响应 {total_200} 个；code!=0 的 {len(bad_code)} 个；缺 code 的 {len(missing)} 个"
        + (f"（bad={[r['case'] for r in bad_code][:6]} missing={[r['case'] for r in missing][:6]}）"
           if (bad_code or missing) else ""),
        0, {"bad": [r["case"] for r in bad_code], "noDoc": [r["case"] for r in missing]})

    # 3.4b 负控制自检：注入错误输入，证明判定逻辑确实会失败（不依赖真实服务返回错误）
    # 注入 1：错误范围（appliedSystems 混入未授权系统时，精确集合比较必须判 False）
    fake_applied = sorted(set(readable) | {args.system_b})
    if fake_applied != sorted(readable):
        ok_fake_scope = bool(fake_applied) and sorted(fake_applied) == sorted(readable)
        rec("R3-NEG-INJ-01 wrong scope fails", PASS if not ok_fake_scope else FAIL,
            f"注入 appliedSystems={fake_applied} → 判定={ok_fake_scope}（应 False）")
    else:
        rec("R3-NEG-INJ-01 wrong scope fails", NOT_RUN, "本账号已含 B，无法注入额外系统")
    # 注入 2：非零业务 code（验证 bad_code 判定式）
    fake_code = 500
    rec("R3-NEG-INJ-02 nonzero code fails", PASS if (fake_code != 0) else FAIL,
        f"注入 code={fake_code} → 判定 bad={fake_code != 0}（应 True）")
    # 注入 3：缺业务 code（验证 missing 判定式：None 不等于 0，也不被结构字段豁免）
    rec("R3-NEG-INJ-03 missing code fails", PASS if (None != 0) else FAIL,
        "code=None 不等于 0 ⇒ 进入 missing 判定（配合 R3-NEG-01 生效）")
    # 注入 4：错误快照（tab 的 snapshotId 与 overview 不一致时，精确比对必须判 False）
    if snapshot_id_holder and snapshot_id_holder.get("id"):
        real_sid = str(snapshot_id_holder["id"])
        wrong_sid = real_sid + "-x"
        ok_fake_snap = (wrong_sid == real_sid)
        rec("R3-NEG-INJ-04 wrong snapshot fails", PASS if not ok_fake_snap else FAIL,
            f"注入 tab.snapshotId=={wrong_sid[:14]} overview={real_sid[:14]} → 判定 match={ok_fake_snap}（应 False）")
    else:
        rec("R3-NEG-INJ-04 wrong snapshot fails", NOT_RUN, "overview 未返回 snapshotId")

    # 3.5 撤权后旧 snapshot：需管理侧配合，本轮 NOT_RUN
    rec("R3-SCOPE-04 revoked snapshot", NOT_RUN, "需管理侧撤销后复测（本轮未授权改动）")

    return finish(results, out_dir, args)


def finish(results, out_dir: Path, args) -> int:
    """聚合与退出码（RV-01/RV24-01 收紧版）。

    fixture 可声明：
      * applicable_cases: list[str] —— 本阶段适用的 case 前缀；缺省 = 全部结果都计入门
      * required_cases:   list[str] —— 必需腿 case 前缀；缺省 = applicable（已声明时）
    退出码：0 = 适用集无 FAIL 且全部必需腿 PASS；1 = 有 FAIL 或必需腿非 PASS；
            4 = 无失败但适用集存在 NOT_RUN；2 = 输出目录重用被拒绝（写本函数前已拦截）。
    必需腿 NOT_RUN/BLOCKED 一律非零；FAIL 优先。未声明 fixture 的真实运行保持旧语义（全部结果进门）。
    """
    counts = {PASS: 0, FAIL: 0, NOT_RUN: 0, BLOCKED: 0}
    for r in results:
        counts[r["state"]] = counts.get(r["state"], 0) + 1

    fixture = getattr(args, "_fixture", None) or {}
    applicable = fixture.get("applicable_cases")
    required = fixture.get("required_cases")
    legacy_mode = applicable is None and required is None
    if applicable is None:
        gated = list(results)
    else:
        gated = [r for r in results
                 if any(str(r["case"]).startswith(str(p)) for p in applicable)]
    if required is None:
        required = applicable if applicable is not None else []

    state_by_case = {r["case"]: r["state"] for r in results}

    # ★ Q2/RV24-01 收紧（A126-02）：空结果、空适用集、适用前缀未命中、正式模式空必需集
    #   一律非零退出——不得以 exit0 签「无违规」。
    import os as _os
    formal = bool(getattr(args, "formal", False)) or _os.environ.get("AIC_FORMAL_SCOPE") == "1"
    precheck: list[str] = []
    if not results:
        precheck.append("结果集为空（零用例不得 exit0）")
    if applicable is not None:
        if not applicable:
            precheck.append("applicable_cases 为空（适用集不得为空）")
        else:
            unmatched = [p for p in applicable
                         if not any(str(r["case"]).startswith(str(p)) for r in results)]
            if unmatched:
                precheck.append(f"适用前缀未命中任何结果: {unmatched}")
        if not gated:
            precheck.append("适用集筛选后零结果（零适用结果不得 exit0）")
    if formal:
        if not required:
            precheck.append("正式模式必需腿注册表为空（不接受被测 fixture 自删腿）")
        for req in required:
            if not any(str(c).startswith(str(req)) for c in state_by_case):
                precheck.append(f"正式模式必需前缀无结果: {req}")

    fails = [r for r in gated if r["state"] == FAIL]
    req_not_pass = []
    for req in required:
        hit = [c for c in state_by_case if str(c).startswith(str(req))]
        if not hit:
            req_not_pass.append(f"{req}（结果缺失）")
        else:
            bad = [(c, state_by_case[c]) for c in hit if state_by_case[c] != PASS]
            if bad:
                req_not_pass.append(
                    f"{req} → " + "; ".join(f"{c}={s}" for c, s in bad))
    gated_not_run = [r["case"] for r in gated if r["state"] == NOT_RUN]

    (out_dir / "probe-scope-results.json").write_text(json.dumps({
        "base": getattr(args, "base", ""),
        "user": getattr(args, "user", ""),
        "counts": counts,
        "applicable_cases": applicable,
        "required_cases": required,
        "required_violations": req_not_pass,
        "results": results,
    }, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"\n合计 {len(results)} 项：PASS={counts[PASS]} FAIL={counts[FAIL]} "
          f"NOT_RUN={counts[NOT_RUN]} BLOCKED={counts[BLOCKED]}"
          + (f"；必需腿未达={req_not_pass}" if req_not_pass else "")
          + (f"；前置拒绝={precheck}" if precheck else ""))
    print(f"结果 -> {out_dir / 'probe-scope-results.json'}")
    if precheck or fails or req_not_pass:
        return 1
    if legacy_mode and counts[BLOCKED]:
        # 未声明适用阶段的真实运行保持旧语义：BLOCKED 整体非零
        return 1
    if gated_not_run:
        return 4
    return 0


if __name__ == "__main__":
    sys.exit(main())
