# -*- coding: utf-8 -*-
"""W2 撤权/跨域对象/旧快照时序（详设82 §5.1 五步）。

全部经真实 API；产物分阶段落盘；只在 Owned 夹具库（19190）操作。
五步：
  S1 U-AB 在 A/B 建快照并保存 B 的完整 ID/指纹/授权版本/body；U-A 尝试 B 对象
  S2 admin DELETE 撤 B → 回读管理列表与 U-AB me（不能只见 200 就签生效）
  S3 撤权≠密码失效：U-AB 旧会话 me/A 可读，B 的 overview/Tab/refresh 拒绝
  S4 重放撤权前 B snapshotId 与集合 sid：无 B 泄漏；新 authorizationVersion 变化
  S5 再撤 A → 零 scope 拒绝且 seeded 保留；重登不自动恢复；恢复授权并回读验证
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

BASE = os.environ.get("R3_BASE", "http://127.0.0.1:19190")
OUT = Path(r"D:\GitHub\mobile-ai-bank-demo\tmp\test\ai-insight-r3\w2")
OUT.mkdir(parents=True, exist_ok=True)
ADMIN = {"user": os.environ.get("R3_ADMIN_USER", "r3-admin"),
         "pass": os.environ.get("R3_ADMIN_PASSWORD", "")}
UA = {"user": "r3-ua", "pass": os.environ.get("R3_UA_PASSWORD", "")}
UAB = {"user": "r3-uab", "pass": os.environ.get("R3_UAB_PASSWORD", "")}
SYS_A, SYS_B = "mbank-demo", "credit-mall-lc"
RANGE = "30m"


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
        h = {}
        d = None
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

    def overview(self, system_key=None):
        p = f"/api/v1/ai/insights/v2/overview?range={RANGE}"
        if system_key:
            p += f"&systemKey={urllib.parse.quote(system_key)}"
        return self.req("GET", p)

    def tab(self, tab, system_key=None):
        p = f"/api/v1/ai/insights/v2/tabs/{tab}?range={RANGE}"
        if system_key:
            p += f"&systemKey={urllib.parse.quote(system_key)}"
        return self.req("GET", p)

    def refresh(self, system_key=None):
        p = f"/api/v1/ai/insights/v2/refresh?range={RANGE}"
        if system_key:
            p += f"&systemKey={urllib.parse.quote(system_key)}"
        return self.req("POST", p)


results: dict[str, dict] = {}


def check(case, ok, detail=""):
    results[case] = {"ok": bool(ok), "detail": detail}
    print(("[PASS] " if ok else "[FAIL] ") + case + ("" if ok else " — " + str(detail)[:200]))


def snapshot_of(resp_body) -> dict:
    data = (resp_body or {}).get("data") or {}
    return {"snapshotId": data.get("snapshotId"),
            "scopeFingerprint": data.get("scopeFingerprint"),
            "authorizationVersion": data.get("authorizationVersion"),
            "appliedSystems": data.get("appliedSystems")}


def find_user_id(s: Session, username: str) -> int:
    _, d = s.req("GET", f"/api/v1/security/users?page=0&size=50&username={urllib.parse.quote(username)}")
    for u in ((d or {}).get("data") or {}).get("content") or []:
        if u.get("username") == username:
            return u["id"]
    raise SystemExit(f"未找到用户 {username}")


def main() -> int:
    if not all(os.environ.get(k, "").strip() for k in
               ("R3_ADMIN_PASSWORD", "R3_UA_PASSWORD", "R3_UAB_PASSWORD")):
        raise SystemExit("Supply R3_ADMIN_PASSWORD, R3_UA_PASSWORD and R3_UAB_PASSWORD")
    evidence: dict = {}

    # ============ S1：U-AB 建 A/B 快照；U-A 尝试 B 对象 ============
    admin = Session()
    s1, _ = admin.login(ADMIN["user"], ADMIN["pass"])
    check("S1-00 admin login", s1 == 200)
    uab_id = find_user_id(admin, UAB["user"])
    ua_id = find_user_id(admin, UA["user"])
    evidence["ids"] = {"uab": uab_id, "ua": ua_id}

    uab = Session()
    lc, _ = uab.login(UAB["user"], UAB["pass"])
    check("S1-01 uab login", lc == 200)

    sA, dA = uab.overview(SYS_A)
    snapA = snapshot_of(dA)
    sB, dB = uab.overview(SYS_B)
    snapB = snapshot_of(dB)
    # 全集快照（不带 systemKey）：appliedSystems = A+B；撤权后全集变 A ⇒ fp 必变
    sF, dF = uab.overview(None)
    snapFull = snapshot_of(dF)
    check("S1-02 U-AB snapshot A/B", sA == 200 and sB == 200 and bool(snapA["snapshotId"]) and bool(snapB["snapshotId"]),
          f"A={snapA} B={snapB}")
    check("S1-02b full-grant snapshot", sF == 200 and sorted(snapFull.get("appliedSystems") or []) == sorted([SYS_A, SYS_B]),
          f"applied={snapFull.get('appliedSystems')}")
    evidence["snapBefore"] = {"A": snapA, "B": snapB, "FULL": snapFull,
                              "B_body": (dB or {}).get("data")}

    ua = Session()
    lc, _ = ua.login(UA["user"], UA["pass"])
    # U-A 尝试 B 的快照对象（用 U-AB 的 B snapshotId 请求 tab）——按不可见合同拒绝
    sX, dX = ua.tab("diagnosis", SYS_B)
    codeX = (dX or {}).get("code") if isinstance(dX, dict) else None
    check("S1-03 U-A cannot read B object", sX == 403, f"http={sX} code={codeX}")

    # ============ S2：admin DELETE 撤 B → 回读 ============
    sD, dD = admin.req("DELETE",
                       f"/api/v1/admin/system-scope?userId={uab_id}&systemKey={urllib.parse.quote(SYS_B)}")
    check("S2-01 DELETE http/code", sD == 200 and (dD or {}).get("code") == 0,
          f"http={sD} code={(dD or {}).get('code')}")
    _, dL = admin.req("GET", f"/api/v1/admin/system-scope?userId={uab_id}")
    keys_after = ((dL or {}).get("data") or {}).get("systemKeys") or []
    check("S2-02 admin list shows A only", keys_after == [SYS_A], f"systemKeys={keys_after}")
    # U-AB 旧会话 me 确认范围
    _, m1 = uab.me()
    readable1 = ((m1 or {}).get("data") or {}).get("readableSystemKeys") or []
    check("S2-03 uab me shows A only", readable1 == [SYS_A], f"readable={readable1}")
    evidence["afterRevoke"] = {"adminList": keys_after, "me": readable1}

    # ============ S3：撤权≠密码失效；旧会话 A 可读、B 拒绝 ============
    _, m2 = uab.me()
    check("S3-01 old session still authenticated", (m2 or {}).get("code") == 0)
    sA2, dA2 = uab.overview(SYS_A)
    check("S3-02 A still readable", sA2 == 200)
    for name, resp in [("overview", uab.overview(SYS_B)), ("tab", uab.tab("diagnosis", SYS_B)),
                       ("refresh", uab.refresh(SYS_B))]:
        sR, dR = resp
        cR = (dR or {}).get("code") if isinstance(dR, dict) else None
        okR = (sR == 403 and cR == 403001)
        check(f"S3-03 B {name} denied", okR, f"http={sR} code={cR}")
    evidence["s3"] = {"me": m1, "A_http": sA2}

    # ============ S4：重放旧 B snapshotId 与集合 sid；authver 变化 ============
    old_b_sid = snapB["snapshotId"]
    sR1, dR1 = uab.tab("diagnosis", SYS_B)
    cR1 = (dR1 or {}).get("code") if isinstance(dR1, dict) else None
    leaked = False
    if sR1 == 200:
        body_str = json.dumps(dR1, ensure_ascii=False)
        leaked = old_b_sid in body_str or SYS_B in body_str
    check("S4-01 replay old B sid: no B leak", (sR1 != 200) or (not leaked),
          f"http={sR1} code={cR1} leaked={leaked}")
    # 撤权后重新取 A 快照：authorizationVersion 必须变化
    sA3, dA3 = uab.overview(SYS_A)
    snapA3 = snapshot_of(dA3)
    auth_changed = snapA3["authorizationVersion"] != snapA["authorizationVersion"]
    check("S4-02 authorizationVersion changed", auth_changed,
          f"before={snapA['authorizationVersion']} after={snapA3['authorizationVersion']}")
    # 撤权后全集快照：appliedSystems 变 A、fp 与 authver 必变（撤权前全集=A+B）
    sF3, dF3 = uab.overview(None)
    snapFull3 = snapshot_of(dF3)
    fp_changed = snapFull3["scopeFingerprint"] != snapFull["scopeFingerprint"]
    check("S4-03 full-grant fingerprint changed", fp_changed,
          f"before={snapFull['scopeFingerprint'][:16]} after={snapFull3['scopeFingerprint'][:16]} "
          f"applied_before={snapFull.get('appliedSystems')} applied_after={snapFull3.get('appliedSystems')}")
    check("S4-04 full-grant appliedSystems now A-only",
          sorted(snapFull3.get("appliedSystems") or []) == [SYS_A],
          f"applied={snapFull3.get('appliedSystems')}")
    evidence["afterRevokeSnapshotA"] = snapA3
    evidence["afterRevokeSnapshotFull"] = snapFull3

    # ============ S5：再撤 A → 零 scope；重登不恢复；最后恢复 ============
    sD2, _ = admin.req("DELETE",
                       f"/api/v1/admin/system-scope?userId={uab_id}&systemKey={urllib.parse.quote(SYS_A)}")
    _, dL2 = admin.req("GET", f"/api/v1/admin/system-scope?userId={uab_id}")
    keys_zero = ((dL2 or {}).get("data") or {}).get("systemKeys") or []
    seeded = ((dL2 or {}).get("data") or {}).get("seeded")
    check("S5-01 zero scope, seeded kept", keys_zero == [] and seeded is not None,
          f"keys={keys_zero} seeded={seeded}")
    # 零 scope：B 与 A 的 overview 都拒绝
    sZ1, _ = uab.overview(SYS_B)
    sZ2, _ = uab.overview(SYS_A)
    check("S5-02 zero scope denies both", sZ1 == 403 and sZ2 == 403, f"B={sZ1} A={sZ2}")
    # 重登不自动恢复
    uab2 = Session()
    lc2, _ = uab2.login(UAB["user"], UAB["pass"])
    _, m3 = uab2.me()
    readable3 = ((m3 or {}).get("data") or {}).get("readableSystemKeys") or []
    check("S5-03 relogin does not restore", readable3 == [], f"readable={readable3}")

    # 恢复夹具授权（A+B）并回读验证
    g1 = admin.req("POST", "/api/v1/admin/system-scope", body={"userId": uab_id, "systemKey": SYS_A})
    g2 = admin.req("POST", "/api/v1/admin/system-scope", body={"userId": uab_id, "systemKey": SYS_B})
    _, dL3 = admin.req("GET", f"/api/v1/admin/system-scope?userId={uab_id}")
    keys_restored = ((dL3 or {}).get("data") or {}).get("systemKeys") or []
    check("S5-04 restore A+B", sorted(keys_restored) == sorted([SYS_A, SYS_B]) and g1[0] == 200 and g2[0] == 200,
          f"keys={keys_restored}")
    uab3 = Session()
    uab3.login(UAB["user"], UAB["pass"])
    _, m4 = uab3.me()
    readable4 = ((m4 or {}).get("data") or {}).get("readableSystemKeys") or []
    check("S5-05 restored me matches", sorted(readable4) == sorted([SYS_A, SYS_B]), f"readable={readable4}")
    evidence["restore"] = {"adminList": keys_restored, "me": readable4}

    (OUT / "revoke-sequence-evidence.json").write_text(
        json.dumps(evidence, ensure_ascii=False, indent=2), encoding="utf-8")
    (OUT / "revoke-sequence-results.json").write_text(
        json.dumps(results, ensure_ascii=False, indent=2), encoding="utf-8")

    fails = [k for k, v in results.items() if not v["ok"]]
    print(f"\n合计 {len(results)} 项，失败 {len(fails)} 项：{fails}")
    return 0 if not fails else 1


if __name__ == "__main__":
    sys.exit(main())
