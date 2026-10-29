# -*- coding: utf-8 -*-
"""W2 返工：撤权/旧对象/跨域可见性（Q3，82§14.4 / RV24-07/08/09）。

与旧 w2-revoke-sequence.py（保留作历史证据）的区别：
  1. Session.tab 显式接收 snapshot_id 并把**实际 URL** 存入结果（RV-04：旧 sid 必须真传）；
  2. 越权腿改为「允许范围 A 参数 + B 对象 ID」——越过普通范围门后触及对象可见性门
     （实测合同：他域/撤权旧 sid ⇒ 信封 code=404「Insight snapshot not found」，与不存在同形，
      不泄露存在性；过期 sid ⇒ 安全重建 snapshotIdMatched=false 且只含当前范围）；
  3. 精确拒绝合同：仅 HTTP 200+code 404 或 HTTP 404 算不可见；401/500/200-带 B 内容一律 FAIL；
  4. seeded 必须布尔 True；重登先证登录成功再核空范围；
  5. 全部授权变更限本轮 fixture，恢复置于 finally 并由管理列表 + 新会话 me 双回读；
     恢复失败是独立 FAIL，不被主体异常覆盖；
  6. 撤权后旧 A / 旧 B / 旧全集 sid 覆盖七 Tab + cache 统计端点。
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
OUT = Path(r"D:\GitHub\mobile-ai-bank-demo\tmp\test\ai-insight-r3\w2\w2run2")
OUT.mkdir(parents=True, exist_ok=True)
RUN_ID = os.environ.get("R3_RUN_ID") or ("w2run2-" + os.environ.get("R3_TS", "manual"))
TABS = ["diagnosis", "accuracy", "perf", "token", "external", "funnel", "satisfaction"]
SYS_A, SYS_B = "mbank-demo", "credit-mall-lc"
RANGE = "30m"


def env_credential(name: str) -> str:
    v = os.environ.get(name, "")
    if not v:
        raise SystemExit(f"REFUSED: 缺少 {name}（凭据只走 env/受控 stdin，不落默认字面量）")
    return v


ADMIN = {"user": os.environ.get("R3_ADMIN_USER", "r3-admin"), "pass": env_credential("R3_ADMIN_PASSWORD")}
UA = {"user": os.environ.get("R3_UA_USER", "r3-ua")}
UAB = {"user": os.environ.get("R3_UAB_USER", "r3-uab")}
UA_PWD = env_credential("R3_UA_PASSWORD")
UAB_PWD = env_credential("R3_UAB_PASSWORD")


class Session:
    def __init__(self):
        self.cj = CookieJar()
        self.op = urllib.request.build_opener(
            urllib.request.ProxyHandler({}), urllib.request.HTTPCookieProcessor(self.cj))

    def xsrf(self):
        for c in self.cj:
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
        r = urllib.request.Request(BASE + path, data=d, method=method, headers=h)
        try:
            with self.op.open(r, timeout=30) as resp:
                return resp.status, json.loads(resp.read().decode("utf-8", "replace"))
        except urllib.error.HTTPError as e:
            try:
                return e.code, json.loads(e.read().decode("utf-8", "replace"))
            except Exception:
                return e.code, None
        except Exception as e:
            return -1, str(e)

    def login(self, user, pwd):
        self.req("GET", "/api/v1/auth/csrf")
        return self.req("POST", "/api/v1/auth/login", form={"username": user, "password": pwd})

    def me(self):
        return self.req("GET", "/api/v1/auth/me")

    def overview(self, system_key=None, snapshot_id=None):
        p = f"/api/v1/ai/insights/v2/overview?range={RANGE}"
        if system_key:
            p += f"&systemKey={urllib.parse.quote(system_key)}"
        if snapshot_id:
            p += f"&snapshotId={urllib.parse.quote(str(snapshot_id))}"
        return self.req("GET", p), p

    def tab(self, tab, system_key=None, snapshot_id=None):
        """RV-04 修复：显式接收 snapshot_id；实际 URL 由调用方存入证据。"""
        p = f"/api/v1/ai/insights/v2/tabs/{tab}?range={RANGE}"
        if system_key:
            p += f"&systemKey={urllib.parse.quote(system_key)}"
        if snapshot_id:
            p += f"&snapshotId={urllib.parse.quote(str(snapshot_id))}"
        return self.req("GET", p), p

    def refresh(self, system_key=None):
        p = f"/api/v1/ai/insights/v2/refresh?range={RANGE}"
        if system_key:
            p += f"&systemKey={urllib.parse.quote(system_key)}"
        return self.req("POST", p), p

    def cache_stats(self, system_key=None):
        p = "/api/v1/ai/insights/v2/cache"
        if system_key:
            p += f"?systemKey={urllib.parse.quote(system_key)}"
        return self.req("GET", p), p


results: dict[str, dict] = {}


def check(case, ok, detail="", url=None):
    item = {"ok": bool(ok), "detail": str(detail)[:300]}
    if url:
        item["url"] = url
    results[case] = item
    print(("[PASS] " if ok else "[FAIL] ") + case + ("" if ok else " — " + str(detail)[:200])
          + (f"  url={url}" if url else ""))


def snapshot_of(resp_body) -> dict:
    data = (resp_body or {}).get("data") or {}
    return {"snapshotId": data.get("snapshotId"),
            "scopeFingerprint": data.get("scopeFingerprint"),
            "authorizationVersion": data.get("authorizationVersion"),
            "appliedSystems": data.get("appliedSystems")}


def invisible_violations(http: int, doc, label: str) -> list[str]:
    """精确不可见合同：HTTP 200 + 信封 code 404，或 HTTP 404；401/500/200-带B内容一律 FAIL。"""
    code = (doc or {}).get("code") if isinstance(doc, dict) else None
    body_str = json.dumps(doc, ensure_ascii=False) if doc is not None else ""
    v = []
    if http == 200 and code == 404:
        pass  # 与不存在同形，合同预期
    elif http == 404:
        pass  # 直接 404 亦可
    elif http == 200 and code is not None and code != 0:
        v.append(f"{label}: 200 但业务 code={code}（404 之外的非零码不签不可见）")
    elif http == 200:
        v.append(f"{label}: 200 且 code=0 —— 越权对象被读出（泄漏）")
    else:
        v.append(f"{label}: http={http} code={code} —— 401/500/传输错误不得当作不可见 PASS")
    if SYS_B in body_str and not v:
        v.append(f"{label}: 拒绝体中出现 B 标识（存在性/内容泄漏）")
    return v


def find_user_id(s: Session, username: str) -> int:
    _, d = s.req("GET", f"/api/v1/security/users?page=0&size=50&username={urllib.parse.quote(username)}")
    for u in ((d or {}).get("data") or {}).get("content") or []:
        if u.get("username") == username:
            return u["id"]
    raise SystemExit(f"未找到用户 {username}")


def restore_fixture(admin: Session, uab_id: int, label: str):
    """finally 恢复：授予 A+B 并由管理列表 + 新会话 me 双回读；失败记独立 FAIL。"""
    try:
        g1 = admin.req("POST", "/api/v1/admin/system-scope", body={"userId": uab_id, "systemKey": SYS_A})
        g2 = admin.req("POST", "/api/v1/admin/system-scope", body={"userId": uab_id, "systemKey": SYS_B})
        _, dL = admin.req("GET", f"/api/v1/admin/system-scope?userId={uab_id}")
        keys = ((dL or {}).get("data") or {}).get("systemKeys") or []
        ok_admin = sorted(keys) == sorted([SYS_A, SYS_B]) and g1[0] == 200 and g2[0] == 200
        uab3 = Session()
        lc, _ = uab3.login(UAB["user"], UAB_PWD)
        _, m = uab3.me()
        readable = ((m or {}).get("data") or {}).get("readableSystemKeys") or []
        ok_me = lc == 200 and sorted(readable) == sorted([SYS_A, SYS_B])
        check(f"RESTORE-{label}", ok_admin and ok_me,
              f"admin={keys} login={lc} me={readable}（双回读必须都恢复）")
    except Exception as exc:  # 恢复失败是独立 FAIL，不被主体异常覆盖
        check(f"RESTORE-{label}", False, f"恢复异常: {exc}")


def main() -> int:
    evidence: dict = {}
    admin = Session()
    s1, _ = admin.login(ADMIN["user"], ADMIN["pass"])
    check("S1-00 admin login", s1 == 200, f"http={s1}")
    if s1 != 200:
        return 1
    uab_id = find_user_id(admin, UAB["user"])
    evidence["ids"] = {"uab": uab_id}

    uab = Session()
    lc, _ = uab.login(UAB["user"], UAB_PWD)
    check("S1-01 uab login", lc == 200, f"http={lc}")
    if lc != 200:
        # 登录失败不继续（避免在错误凭据上误判授权腿），尝试恢复并退出
        restore_fixture(admin, uab_id, "on-login-fail")
        return 1

    # ---- S1：三快照（A / B / 全集），保存完整 body/版本/指纹 ----
    (sA, dA), urlA = uab.overview(SYS_A)
    (sB, dB), urlB = uab.overview(SYS_B)
    (sF, dF), urlF = uab.overview(None)
    snapA, snapB, snapFull = snapshot_of(dA), snapshot_of(dB), snapshot_of(dF)
    check("S1-02 U-AB snapshots A/B", sA == 200 and sB == 200 and snapA["snapshotId"] and snapB["snapshotId"],
          f"A={snapA} B={snapB}")
    check("S1-02b full-grant snapshot", sF == 200 and sorted(snapFull.get("appliedSystems") or []) == sorted([SYS_A, SYS_B]),
          f"applied={snapFull.get('appliedSystems')}")
    evidence["snapBefore"] = {"A": snapA, "B": snapB, "FULL": snapFull,
                              "B_body": (dB or {}).get("data"),
                              "urls": {"A": urlA, "B": urlB, "FULL": urlF}}
    old_b_sid = snapB["snapshotId"]
    old_full_sid = snapFull["snapshotId"]
    old_a_sid = snapA["snapshotId"]

    ua = Session()
    lca, _ = ua.login(UA["user"], UA_PWD)
    check("S1-03a ua login", lca == 200, f"http={lca}")
    # (1) 显式 B：普通范围门 403（保留既有腿）
    (sX, dX), urlX = ua.tab("diagnosis", SYS_B)
    check("S1-03b U-A explicit B denied (scope gate)", sX == 403, f"http={sX} code={(dX or {}).get('code')}", url=urlX)
    # (2) RV24-07 核心腿：允许范围 A 参数 + B 对象 ID → 越过范围门后触对象可见性门
    vB = []
    for tab in TABS:
        (sT, dT), urlT = ua.tab(tab, SYS_A, old_b_sid)
        vB.extend(invisible_violations(sT, dT, f"U-A tab/{tab}[A参数+B sid]"))
        if tab == "diagnosis":
            evidence["ua_b_sid_url"] = urlT
    check("S1-04 U-A allowed-scope + B object id invisible (7 tabs)", not vB, "; ".join(vB[:3]))

    try:
        # ---- S2：admin DELETE 撤 B → 三层回读 ----
        sD, dD = admin.req("DELETE",
                           f"/api/v1/admin/system-scope?userId={uab_id}&systemKey={urllib.parse.quote(SYS_B)}")
        check("S2-01 DELETE http/code", sD == 200 and (dD or {}).get("code") == 0,
              f"http={sD} code={(dD or {}).get('code')}")
        _, dL = admin.req("GET", f"/api/v1/admin/system-scope?userId={uab_id}")
        keys_after = ((dL or {}).get("data") or {}).get("systemKeys") or []
        check("S2-02 admin list shows A only", keys_after == [SYS_A], f"systemKeys={keys_after}")
        _, m1 = uab.me()
        readable1 = ((m1 or {}).get("data") or {}).get("readableSystemKeys") or []
        check("S2-03 uab me shows A only", readable1 == [SYS_A], f"readable={readable1}")
        evidence["afterRevoke"] = {"adminList": keys_after, "me": readable1}

        # ---- S3：撤权≠密码失效；A 可读、B 精确拒绝 ----
        _, m2 = uab.me()
        check("S3-01 old session still authenticated", (m2 or {}).get("code") == 0)
        (sA2, dA2), _ = uab.overview(SYS_A)
        check("S3-02 A still readable", sA2 == 200, f"http={sA2}")
        for name, fn in [("overview", lambda: uab.overview(SYS_B)),
                         ("tab", lambda: uab.tab("diagnosis", SYS_B)),
                         ("refresh", lambda: uab.refresh(SYS_B))]:
            (sR, dR), urlR = fn()
            cR = (dR or {}).get("code") if isinstance(dR, dict) else None
            # 范围门 403/403001 为精确预期；401/500 不得混充拒绝
            okR = (sR == 403 and cR == 403001) or (sR == 200 and False)
            check(f"S3-03 B {name} denied precisely", okR, f"http={sR} code={cR}（401/500 不算拒绝）", url=urlR)

        # ---- S4：旧会话重放旧 B/全集/旧 A sid，覆盖七 Tab + cache；401/500 不签无泄漏 ----
        # ★ Q3 互斥分支（A126-04）：cached 拒绝 | expired 安全重建 | missing | 传输错误
        #   重建分支不得沿用 invisible_violations（那是"必须不可见"口径，会把合法 fallback 判死）。
        s4_fails = []
        s4_matched_rebuild = []
        s4_branch = {}
        for label, sid in (("B", old_b_sid), ("FULL", old_full_sid), ("A-old", old_a_sid)):
            for tab in TABS:
                (sT, dT), urlT = uab.tab(tab, None, sid)
                data = (dT or {}).get("data") if isinstance(dT, dict) else None
                code = (dT or {}).get("code") if isinstance(dT, dict) else None
                matched = data.get("snapshotIdMatched") if isinstance(data, dict) else None
                name = f"{label}/{tab}"
                if not isinstance(dT, dict):
                    s4_fails.append((name, f"非 JSON 信封（transport/HTML）http={sT}", urlT))
                    s4_branch[name] = "transport-error"
                    continue
                if sT == 200 and matched is False:
                    # —— expired 安全重建：只含当前授权、版本必变、不得夹 B、sid 必须换新 ——
                    vv = []
                    scope_v = sc.check_scope(data, [SYS_A])
                    ver_changed = data.get("authorizationVersion") != snapA["authorizationVersion"]
                    new_sid = data.get("snapshotId")
                    if scope_v:
                        vv.append(f"scope 不符: {scope_v}")
                    if not ver_changed:
                        vv.append("authorizationVersion 未变（违反重建合同）")
                    if SYS_B in json.dumps(dT, ensure_ascii=False):
                        vv.append("重建体夹带 B 内容")
                    if new_sid == sid:
                        vv.append("重建后 snapshotId 仍为旧值（未重建）")
                    s4_branch[name] = "expired-safe-rebuild"
                    if vv:
                        s4_fails.append((name, "; ".join(vv[:2]), urlT))
                    else:
                        s4_matched_rebuild.append(name)
                elif sT in (403, 404) and code in (403001, 404001, 404):
                    # —— cached 拒绝 / missing：合同 code 精确匹配，且必须确实不含旧对象内容 ——
                    s4_branch[name] = "rejected-cached-or-missing"
                    if sT == 404 and not isinstance(dT, dict):
                        s4_fails.append((name, "404 无 JSON 信封（路由/HTML 误判风险）", urlT))
                    elif SYS_B in json.dumps(dT, ensure_ascii=False) and label != "B":
                        s4_fails.append((name, "拒绝体夹带 B 内容", urlT))
                else:
                    # 200+matched=true（旧对象可见）、401/500、其它 code ⇒ 一律违规
                    s4_fails.append((name, f"未获精确拒绝或合法重建 http={sT} code={code} matched={matched}", urlT))
                    s4_branch[name] = f"violation(http={sT},code={code})"
                if tab == "diagnosis":
                    evidence[f"replay_{label}_url"] = urlT
        check("S4-01 replay old sids across 7 tabs: 互斥分支（拒绝/重建/missing/传输）逐腿判定",
              not s4_fails, "; ".join(f"{c}:{d}" for c, d, _ in s4_fails[:3]))
        evidence["s4_safe_rebuilds"] = s4_matched_rebuild
        evidence["s4_branches"] = s4_branch
        # cache 统计：不得只以「不含 B 字符串」通过——若有条目列表，逐条校验归属
        (sC, dC), urlC = uab.cache_stats(None)
        cache_fail = []
        if sC != 200 or (dC or {}).get("code") != 0:
            cache_fail.append(f"http={sC} code={(dC or {}).get('code')}")
        else:
            body = json.dumps(dC, ensure_ascii=False)
            if SYS_B in body:
                cache_fail.append("响应含 B 字符串")
            entries = None
            dataC = (dC or {}).get("data")
            if isinstance(dataC, dict):
                for k in ("entries", "items", "snapshots", "keys"):
                    if isinstance(dataC.get(k), list):
                        entries = dataC[k]
                        break
            if entries is None:
                cache_fail.append("cache 元数据结构未定义（无法证明原对象无泄漏；需另定 schema，不得签 PASS）")
            else:
                for e in entries:
                    sysk = (e or {}).get("systemKey") if isinstance(e, dict) else None
                    if sysk not in (None, SYS_A):
                        cache_fail.append(f"cache 条目归属越界 systemKey={sysk}")
        check("S4-02 cache stats 精确（结构+归属，不得仅凭不含 B 字符串）", not cache_fail,
              "; ".join(cache_fail[:3]), url=urlC)
        # 撤权后新 A 快照：授权版本必变（不重放旧 sid 的正常读取）
        (sA3, dA3), _ = uab.overview(SYS_A)
        snapA3 = snapshot_of(dA3)
        check("S4-03 authorizationVersion changed",
              snapA3["authorizationVersion"] != snapA["authorizationVersion"],
              f"before={snapA['authorizationVersion']} after={snapA3['authorizationVersion']}")
        (sF3, dF3), _ = uab.overview(None)
        snapFull3 = snapshot_of(dF3)
        check("S4-04 full-grant appliedSystems now A-only + fp changed",
              sorted(snapFull3.get("appliedSystems") or []) == [SYS_A]
              and snapFull3["scopeFingerprint"] != snapFull["scopeFingerprint"],
              f"applied={snapFull3.get('appliedSystems')}")
        evidence["afterRevokeSnapshotA"] = snapA3
        evidence["afterRevokeSnapshotFull"] = snapFull3

        # ---- S5：零 scope；seeded 布尔真；重登成功后才核空范围 ----
        sD2, dD2 = admin.req("DELETE",
                             f"/api/v1/admin/system-scope?userId={uab_id}&systemKey={urllib.parse.quote(SYS_A)}")
        check("S5-00 DELETE A http/code", sD2 == 200 and (dD2 or {}).get("code") == 0,
              f"http={sD2} code={(dD2 or {}).get('code')}")
        _, dL2 = admin.req("GET", f"/api/v1/admin/system-scope?userId={uab_id}")
        keys_zero = ((dL2 or {}).get("data") or {}).get("systemKeys") or []
        seeded = ((dL2 or {}).get("data") or {}).get("seeded")
        check("S5-01 zero scope, seeded is boolean True", keys_zero == [] and seeded is True,
              f"keys={keys_zero} seeded={seeded!r}（is not None 不算证明）")
        (sZ1, _), _ = uab.overview(SYS_B)
        (sZ2, _), _ = uab.overview(SYS_A)
        check("S5-02 zero scope denies both", sZ1 == 403 and sZ2 == 403, f"B={sZ1} A={sZ2}")
        uab2 = Session()
        lc2, _ = uab2.login(UAB["user"], UAB_PWD)
        check("S5-03a relogin succeeds first", lc2 == 200, f"http={lc2}（登录失败不能以空数组代成功）")
        if lc2 == 200:
            _, m3 = uab2.me()
            readable3 = ((m3 or {}).get("data") or {}).get("readableSystemKeys") or []
            check("S5-03b relogin does not restore", readable3 == [], f"readable={readable3}")
    finally:
        restore_fixture(admin, uab_id, "final")

    (OUT / f"evidence-{RUN_ID}.json").write_text(
        json.dumps(evidence, ensure_ascii=False, indent=2), encoding="utf-8")
    (OUT / f"results-{RUN_ID}.json").write_text(
        json.dumps(results, ensure_ascii=False, indent=2), encoding="utf-8")

    fails = [k for k, v in results.items() if not v["ok"]]
    print(f"\n合计 {len(results)} 项，失败 {len(fails)} 项：{fails}")
    return 0 if not fails else 1


if __name__ == "__main__":
    sys.exit(main())
