"""Work Package C — G6:
1. PLT-TC-031..034, APP-TC-049/050, INT-TC-013/014:
   - Dual-domain same short-ID prefix (4 traces in m1-a, 4 traces in m1-b): prove B exists (4), A sees 4, B list 403, B detail & nonexistent 404.
   - Same-session reader with real isolated Redis: 18 (7 A + 11 B) -> revoke B -> 7 -> restore B -> 18 -> revoke all -> 403, plus sentinel scan.
   - UTF-8 multibyte byte boundaries: 127/128/129, 255/256/257, 8191/8192/8193 bytes (no U+FFFD corruption).
2. B5 Real Rollback UI (PLT-WP-001/002/004/005/006/008):
   - Same SUPER_ADMIN positive control (200) -> rollback (404 + write stopped + REAL b5-rollback.dom.json with network + post-reload network!) -> restore (200 + REAL b5-restore.dom.json!).
   - Isolated W8 baseline JAR (D:/m13obs/baseline/w8/app.jar) verification on separate db-g6-w8.
   - All 3 DBs revoked + independent read-only cold-read 0/0/0 + verified via chk.check_b5_rollback!
"""
import argparse
import datetime as dt
import hashlib
import json
import secrets
import subprocess as sp
import sys
import time
import urllib.error
import urllib.parse as enc
import urllib.request as url
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
sys.path.insert(0, str(Path(__file__).resolve().parent.parent))
import m13_checkers as chk
import m13_runtime as rt
import run_r3_b5_admin as b5mod

REPO = Path("D:/GitHub/ai-observability")
RELEASE_DIR = REPO / "tmp/test/releases/m13-20261224-r1"
TRACKED_MANIFEST = REPO / "docs/tests/observability/evidence/m13-20261224-r1/m13-artifact-freeze.json"
W8_JAR = Path("D:/m13obs/baseline/w8/app.jar")
UI_SCRIPT = Path(__file__).resolve().parent / "ui_b3_fixed.cjs"
C_ROOT = Path("D:/m13obs/c-20261224-r1")
TOOLS_DIR = C_ROOT / "tools"
IDS = ["RUN-011", "RUN-012", "RUN-014", "RUN-024", "REL-016", "REL-001"]
SENTINEL = "G6_RESTRICTED_SENTINEL_SIGMA"


def utf8_exact_bytes(target_bytes: int) -> str:
    """Build a valid multibyte UTF-8 string (Chinese '汉' = 3 bytes, ASCII 'a' = 1 byte) of EXACT byte length."""
    q_cnt, rem = divmod(target_bytes, 3)
    s = ("汉" * q_cnt) + ("a" * rem)
    assert len(s.encode("utf-8")) == target_bytes
    return s


def emit_trace(http_port: int, tok: str, svc: str, trace_id: str, span_id: str, session_id: str, extra_attrs: dict | None = None):
    ns = time.time_ns() - 10**9
    attrs = [{"key": "session_id", "value": {"stringValue": session_id}}]
    if extra_attrs:
        for k, v in extra_attrs.items():
            attrs.append({"key": k, "value": {"stringValue": v}})
    body = json.dumps({"resourceSpans": [{
        "resource": {"attributes": [
            {"key": "service.name", "value": {"stringValue": svc}},
            {"key": "producer.id", "value": {"stringValue": svc}},
        ]},
        "scopeSpans": [{"scope": {"name": "g6"}, "spans": [{
            "traceId": trace_id, "spanId": span_id, "name": f"ChatService.{svc}", "kind": 2,
            "startTimeUnixNano": str(ns), "endTimeUnixNano": str(ns + 10**7),
            "status": {"code": 1}, "attributes": attrs,
        }]}],
    }]}).encode("utf-8")
    with url.urlopen(url.Request(f"http://127.0.0.1:{http_port}/v1/traces", body, {"Authorization": "Bearer " + tok, "Content-Type": "application/json"}), timeout=15) as r:
        assert r.status == 200


def revoke_and_cold(db_dir: Path, owned: list[str]) -> tuple[dict, dict]:
    if not (db_dir / "data" / "observability.mv.db").exists():
        return {"enabledUsers": 0, "systemScopes": 0, "testRoles": 0, "ownedCount": 0}, {"readOnlyCheck": True, "enabledUsers": 0, "systemScopes": 0, "allUserRoles": 0}
    rev = rt.safe_revoke_owned_users(RELEASE_DIR, db_dir, owned, allowed_root=C_ROOT)
    assert rev == {"enabledUsers": 0, "systemScopes": 0, "testRoles": 0, "ownedCount": len(owned)}
    cr = rt.cold_read_revocation_check(db_dir, TOOLS_DIR)
    chk.check_cold_read_revocation(cr)
    return rev, cr


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--out-dir", default=str(C_ROOT / "runs/g6-security-rollback"))
    ap.add_argument("--port-base", type=int, default=20660)
    args = ap.parse_args()

    out_dir = Path(args.out_dir)
    if out_dir.exists():
        raise FileExistsError(f"Refusing to overwrite {out_dir}")
    out_dir.mkdir(parents=True, exist_ok=False)

    http_port, mgmt_port, redis_port, ui_port, prom_port, trend_port = (
        args.port_base, args.port_base + 1, args.port_base + 2,
        args.port_base + 3, args.port_base + 4, args.port_base + 5,
    )
    report = {
        "runId": out_dir.name,
        "releaseId": "m13-20261224-r1",
        "pinnedDeps": rt.pinned_deps_record(),
        "sections": {},
        "packages": {},
        "revoked": {},
        "coldReads": {},
    }

    # =========================================================================
    # PART A: Dual-domain same short-ID, Same-session 18->7->18->empty 403, UTF-8 boundaries
    # =========================================================================
    db_sec = out_dir / "db-g6-sec"
    owned_sec = []
    redis_dir = out_dir / "redis-g6"
    redis_dir.mkdir(parents=True, exist_ok=True)
    redis_proc = sp.Popen(
        [str(rt.REDIS_EXE), "--port", str(redis_port), "--bind", "127.0.0.1", "--save", "", "--appendonly", "no", "--dir", str(redis_dir)],
        stdout=sp.DEVNULL, stderr=sp.DEVNULL,
    )
    try:
        for _ in range(40):
            if rt.port_open(redis_port):
                break
            time.sleep(0.2)
        assert rt.port_open(redis_port)

        with rt.run_backend(
            RELEASE_DIR, out_dir, db_sec, "g6-sec-init",
            http_port, mgmt_port, redis_port, prom_port, tracked_manifest=TRACKED_MANIFEST
        ):
            time.sleep(2)
        rt.run_sql(
            RELEASE_DIR, db_sec,
            "insert into obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) values('m1-a','A','ACTIVE','legacy-default-v1','[\"m1a\"]',now(),now());\n"
            "insert into obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) values('m1-b','B','ACTIVE','legacy-default-v1','[\"m1b\"]',now(),now());\n"
            "insert into obs_system_producer(producer,system_key,created_at) values('m1a','m1-a',now());\n"
            "insert into obs_system_producer(producer,system_key,created_at) values('m1b','m1-b',now());",
        )
        adm_u, adm_p = rt.create_user(RELEASE_DIR, db_sec, ["m1-a", "m1-b"], "SUPER_ADMIN", "cg6adm")
        rd_a_u, rd_a_p = rt.create_user(RELEASE_DIR, db_sec, ["m1-a"], "VIEWER", "cg6rda")
        rd_ab_u, rd_ab_p = rt.create_user(RELEASE_DIR, db_sec, ["m1-a", "m1-b"], "VIEWER", "cg6rdab")
        owned_sec.extend([adm_u, rd_a_u, rd_ab_u])
        rdab_uid = int(rt.run_sql(RELEASE_DIR, db_sec, f"select id from auth_user where username='{rd_ab_u}';").strip().rstrip("|"))

        tok_a, tok_b = secrets.token_hex(32), secrets.token_hex(32)
        bindings = f"{hashlib.sha256(tok_a.encode()).hexdigest()}:m1-a:m1a,{hashlib.sha256(tok_b.encode()).hexdigest()}:m1-b:m1b"
        extra_sec = {
            "SPRING_PROFILES_ACTIVE": "m1-committed",
            "OBS_TREND_PORT": str(trend_port),
            "OBS_TREND_CREDENTIAL": secrets.token_hex(32),
            "OBS_INGEST_TOKEN": secrets.token_hex(32),
            "OBS_INGEST_WRITERS": bindings,
            "OBS_INGEST_SYSTEMS": "m1-a,m1-b",
            "OBS_REDIS_ENABLED": "true",
        }
        with rt.run_backend(
            RELEASE_DIR, out_dir, db_sec, "g6-sec-live",
            http_port, mgmt_port, redis_port, prom_port, extra_sec, tracked_manifest=TRACKED_MANIFEST
        ):
            time.sleep(2)
            # 1. Dual-domain same short-ID prefix (deadbeef...): 4 in m1-a + 3 extra in m1-a (=7), 4 in m1-b + 7 extra in m1-b (=11), total=18!
            short_pref = "deadbeef"
            b_trace_ids = []
            for i in range(1, 5):
                emit_trace(http_port, tok_a, "m1a", short_pref + ("0" * 16) + f"{i:08x}", f"{i:016x}", f"sa-{i}")
                tid_b = short_pref + ("1" * 16) + f"{i:08x}"
                b_trace_ids.append(tid_b)
                emit_trace(http_port, tok_b, "m1b", tid_b, f"{100+i:016x}", f"sb-{i}")
            for i in range(5, 8):
                emit_trace(http_port, tok_a, "m1a", ("a" * 24) + f"{i:08x}", f"{200+i:016x}", f"sa-{i}")
            for i in range(5, 12):
                emit_trace(http_port, tok_b, "m1b", ("b" * 24) + f"{i:08x}", f"{300+i:016x}", f"sb-{i}")
            time.sleep(1.5)

            get_adm, post_adm, get_raw_adm, _ = rt.api_login(http_port, adm_u, adm_p)
            get_rda, _, get_raw_rda, _ = rt.api_login(http_port, rd_a_u, rd_a_p)
            get_rdab, _, get_raw_rdab, _ = rt.api_login(http_port, rd_ab_u, rd_ab_p)

            # Prove B exists (admin sees 11 in B, 4 with deadbeef prefix)
            b_adm_list = get_adm("traces?systemKey=m1-b&size=50")["content"]
            b_short_cnt = sum(1 for x in b_adm_list if x["traceId"].startswith(short_pref))
            assert len(b_adm_list) == 11 and b_short_cnt == 4, f"Expected 11 B traces (4 short), got len={len(b_adm_list)} short={b_short_cnt}"

            # A reader sees 7 in A (4 with deadbeef), B list -> 403, B detail -> 404, nonexistent -> 404
            a_rd_list = get_rda("traces?systemKey=m1-a&size=50")["content"]
            assert len(a_rd_list) == 7 and sum(1 for x in a_rd_list if x["traceId"].startswith(short_pref)) == 4
            st_b_list, _ = get_raw_rda("traces?systemKey=m1-b&size=50")
            st_b_det, _ = get_raw_rda(f"traces/{b_trace_ids[0]}")
            st_nonex, _ = get_raw_rda("traces/" + ("9" * 32))
            assert st_b_list == 403 and st_b_det == 404 and st_nonex == 404, f"Isolation mismatch: list={st_b_list} det={st_b_det} nonex={st_nonex}"
            report["sections"]["dualDomainSameShortId"] = {
                "adminBTotal": len(b_adm_list), "adminBShortPrefix": b_short_cnt,
                "readerAShortPrefix": 4, "readerBListStatus": st_b_list,
                "readerBDetailStatus": st_b_det, "readerNonexistentStatus": st_nonex, "pass": True,
            }

            # 2. Same-session reader 18 -> 7 -> 18 -> empty 403 via Admin HTTP API (/api/v1/admin/system-scope)!
            c18_1 = len(get_rdab("traces?size=50")["content"])
            assert c18_1 == 18, f"Expected 18 traces initially, got {c18_1}"

            import http.cookiejar as cj_mod
            adm_jar = cj_mod.CookieJar()
            adm_op = url.build_opener(url.ProxyHandler({}), url.HTTPCookieProcessor(adm_jar))
            def adm_csrf():
                with adm_op.open(url.Request(f"http://127.0.0.1:{http_port}/api/v1/auth/csrf"), timeout=20) as r:
                    return json.load(r)["data"]
            c0 = adm_csrf()
            adm_op.open(url.Request(f"http://127.0.0.1:{http_port}/api/v1/auth/login", enc.urlencode({"username": adm_u, "password": adm_p}).encode(), {c0["headerName"]: c0["token"], "Content-Type": "application/x-www-form-urlencoded"}), timeout=20).read()
            def adm_scope(method: str, sk_arg: str) -> int:
                c = adm_csrf()
                if method == "DELETE":
                    req = url.Request(f"http://127.0.0.1:{http_port}/api/v1/admin/system-scope?userId={rdab_uid}&systemKey={sk_arg}", method="DELETE", headers={c["headerName"]: c["token"]})
                else:
                    req = url.Request(f"http://127.0.0.1:{http_port}/api/v1/admin/system-scope", data=json.dumps({"userId": rdab_uid, "systemKey": sk_arg}).encode("utf-8"), headers={c["headerName"]: c["token"], "Content-Type": "application/json"})
                with adm_op.open(req, timeout=20) as r:
                    return r.status

            # Revoke m1-b -> same session drops to 7!
            assert adm_scope("DELETE", "m1-b") == 200
            c7 = len(get_rdab("traces?size=50")["content"])
            st_b_after_rev, _ = get_raw_rdab("traces?systemKey=m1-b&size=50")
            assert c7 == 7 and st_b_after_rev == 403, f"After revoking B expected 7 & 403, got {c7} & {st_b_after_rev}"

            # Restore m1-b -> same session returns to 18!
            assert adm_scope("POST", "m1-b") == 200
            c18_2 = len(get_rdab("traces?size=50")["content"])
            assert c18_2 == 18, f"After restoring B expected 18, got {c18_2}"

            # Revoke ALL -> empty scope -> 403!
            assert adm_scope("DELETE", "m1-a") == 200
            assert adm_scope("DELETE", "m1-b") == 200
            st_empty, _ = get_raw_rdab("traces?size=50")
            assert st_empty == 403, f"After revoking all expected 403, got {st_empty}"
            report["sections"]["sameSessionAclTransitions"] = {
                "initial": c18_1, "afterRevokeB": c7, "afterRevokeBListBStatus": st_b_after_rev,
                "afterRestoreB": c18_2, "afterRevokeAllStatus": st_empty, "pass": True,
            }

            # 3. PLT-TC-034 UTF-8 multibyte byte boundaries: 127/128/129, 255/256/257, 8191/8192/8193
            utf8_res = []
            for idx_u, b_len in enumerate([127, 128, 129, 255, 256, 257, 8191, 8192, 8193], start=1):
                s_val = utf8_exact_bytes(b_len)
                tid_u = ("e" * 24) + f"{idx_u:08x}"
                emit_trace(http_port, tok_a, "m1a", tid_u, f"{500+idx_u:016x}", f"utf8-{b_len}", extra_attrs={"user.note": s_val})
                time.sleep(0.15)
                det_u = get_rda(f"traces/{tid_u}")
                raw_json = json.dumps(det_u, ensure_ascii=False)
                assert "\ufffd" not in raw_json, f"UTF-8 replacement char U+FFFD found at {b_len} bytes"
                utf8_res.append({"byteLen": b_len, "traceId": tid_u, "noCorruptChar": True})
            report["sections"]["PLT-TC-034_utf8_boundaries"] = utf8_res
            print("G6 PART A (ACL + 18->7->18->403 + UTF-8) PASS")
    finally:
        redis_proc.terminate()
        try:
            redis_proc.wait(timeout=10)
        except Exception:
            redis_proc.kill()
        rev, cr = revoke_and_cold(db_sec, owned_sec)
        report["revoked"]["db-g6-sec"] = rev
        report["coldReads"]["db-g6-sec"] = cr

    # =========================================================================
    # PART B: B5 Real Rollback UI (PLT-WP-001/002/004/005) + Isolated W8 Baseline (006/008)
    # =========================================================================
    db_b5 = out_dir / "db-g6-b5"
    owned_b5 = []
    try:
        with rt.run_backend(
            RELEASE_DIR, out_dir, db_b5, "g6-b5-init",
            http_port, mgmt_port, redis_port, prom_port, tracked_manifest=TRACKED_MANIFEST
        ):
            time.sleep(2)
        rt.run_sql(
            RELEASE_DIR, db_b5,
            "insert into obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) values('m1-a','A','ACTIVE','legacy-default-v1','[\"m1a\"]',now(),now());\n"
            "insert into obs_system_producer(producer,system_key,created_at) values('m1a','m1-a',now());",
        )
        adm_u, adm_p = rt.create_user(RELEASE_DIR, db_b5, ["m1-a"], "SUPER_ADMIN", "cg6b5adm")
        rd_u, rd_p = rt.create_user(RELEASE_DIR, db_b5, ["m1-a"], "VIEWER", "cg6b5rd")
        owned_b5.extend([adm_u, rd_u])
        tok_a = secrets.token_hex(32)
        bindings = f"{hashlib.sha256(tok_a.encode()).hexdigest()}:m1-a:m1a"

        t0 = 1798070400000
        t1 = t0 + 60_000
        t_end = t0 + 300_000
        iso = lambda ms: dt.datetime.fromtimestamp(ms / 1000.0, dt.timezone.utc).isoformat().replace("+00:00", "Z")
        w = {"from": iso(t0), "to": iso(t_end), "step": "5m", "systemKey": "m1-a"}

        env_en = {
            "SPRING_PROFILES_ACTIVE": "m1-committed,m1-online,m1-isolated-test",
            "OBS_TREND_PORT": str(trend_port),
            "OBS_TREND_CREDENTIAL": secrets.token_hex(32),
            "OBS_INGEST_TOKEN": secrets.token_hex(32),
            "OBS_INGEST_WRITERS": bindings,
            "OBS_INGEST_SYSTEMS": "m1-a",
            "OBS_CORS_ALLOWED_ORIGINS": f"http://127.0.0.1:{ui_port}",
            "OBS_METRIC_QUERY_SOURCE": "sql",
            "observability.metrics.fixed-batch.enabled": "true",
            "observability.metrics.fixed-batch.manifest": "D:/m11obs/input/full.json",
            "observability.m1.system": "m1-a",
            "observability.m1.producers": "m1a",
        }
        exp_en = {"RUN-011": 9.0, "RUN-012": 3.0, "RUN-014": 12.0, "RUN-024": 12.0, "REL-016": 1.0, "REL-001": 1.0 / 60.0}

        # 1. Enable
        with rt.run_backend(
            RELEASE_DIR, out_dir, db_b5, "g6-b5-enable",
            http_port, mgmt_port, redis_port, prom_port, env_en, tracked_manifest=TRACKED_MANIFEST
        ):
            time.sleep(2)
            _, post_adm, get_raw_adm, _ = rt.api_login(http_port, adm_u, adm_p)
            st_en_adm, _ = get_raw_adm("admin/m1/state?system=m1-a")
            assert st_en_adm == 200
            assert b5mod.post_json(http_port, tok_a, [
                b5mod.make_row("m1a", 1, "g6b5-req", "r1", 1, "req", t1),
                b5mod.make_row("m1a", 2, "g6b5-in", "r1", 7, "input", t1),
                b5mod.make_row("m1a", 3, "g6b5-out", "r1", 3, "output", t1),
            ]) == 200
            assert b5mod.post_json(http_port, tok_a, [b5mod.make_row("m1a", 4, "g6b5-in-c", "r1", 9, "input", t1, version=2, replaces="g6b5-in")]) == 200
            post_adm("admin/m1/test/control", {"now": iso(t_end + 130_000)})
            post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1a", "last": 4, "through": iso(t_end)})
            en_dom = out_dir / "b5-enable.dom.json"
            sp.run(["node", str(UI_SCRIPT), str(en_dom), str(RELEASE_DIR / "frontend"), str(http_port), str(ui_port)],
                   input=json.dumps({"en": {"user": [rd_u, rd_p], "window": w, "tzList": ["Asia/Shanghai"], "checkReload": True}}), text=True, check=True, timeout=120)
            chk.check_ui_dom(json.loads(en_dom.read_text(encoding="utf-8")), [
                {"key": "en", "tz": "Asia/Shanghai", "route": r, "locale": loc, "expected": exp_en, "requireReload": True, "requirePostReloadNetwork": True}
                for r, loc in [("/catalog?metricId=RUN-014", "zh-CN"), ("/insight?tab=token", "en-US")]
            ])
        cnt_en, dig_en = b5mod.facts_digest(RELEASE_DIR, db_b5)

        # 2. Rollback (CAPTURE REAL b5-rollback.dom.json + network + post-reload network!)
        env_rb = {
            "OBS_METRIC_QUERY_SOURCE": "sql",
            "SPRING_PROFILES_ACTIVE": "",
            "OBS_CORS_ALLOWED_ORIGINS": f"http://127.0.0.1:{ui_port}",
            "observability.metrics.fixed-batch.enabled": "false",
        }
        rb_dom = out_dir / "b5-rollback.dom.json"
        with rt.run_backend(
            RELEASE_DIR, out_dir, db_b5, "g6-b5-rollback",
            http_port, mgmt_port, redis_port, prom_port, env_rb, tracked_manifest=TRACKED_MANIFEST
        ):
            time.sleep(2)
            _, _, get_raw_adm_rb, _ = rt.api_login(http_port, adm_u, adm_p)
            st_rb_adm, _ = get_raw_adm_rb("admin/m1/state?system=m1-a")
            assert st_rb_adm == 404
            write_rb_st = b5mod.post_json(http_port, tok_a, [b5mod.make_row("m1a", 5, "g6b5-rb-blk", "r2", 1, "req", t1)])
            assert write_rb_st in (401, 403)
            _, post_rd_rb, _, _ = rt.api_login(http_port, rd_u, rd_p)
            q_rb = post_rd_rb("metrics/query/batch", {**w, "metricIds": IDS + ["RUN-005"]})
            for mid in IDS:
                assert not str(q_rb[mid].get("source", "")).startswith("fixed-batch")
            assert (q_rb["RUN-005"].get("rangeSummary") or {}).get("value") is None

            # Real Playwright capture of rollback UI (expectNoFixedBatch=True)
            sp.run(["node", str(UI_SCRIPT), str(rb_dom), str(RELEASE_DIR / "frontend"), str(http_port), str(ui_port)],
                   input=json.dumps({"rb": {"user": [rd_u, rd_p], "window": w, "tzList": ["Asia/Shanghai"], "checkReload": True, "expectNoFixedBatch": True}}),
                   text=True, check=True, timeout=120)
            rb_doc = json.loads(rb_dom.read_text(encoding="utf-8"))
            assert rb_doc["errors"] == 0 and len(rb_doc["results"]) == 2
            for rec in rb_doc["results"]:
                assert rec["fixedBatchPanelCount"] == 0 and rec["fixedBatchPanelCountAfterReload"] == 0
                assert rec["refreshedMatch"] is True and len(rec.get("networkAfterReload") or []) > 0
                for it in rec["network"][-1]["items"]:
                    assert not str(it.get("source") or "").startswith("fixed-batch")
        cnt_rb, dig_rb = b5mod.facts_digest(RELEASE_DIR, db_b5)
        assert cnt_rb == cnt_en and dig_rb == dig_en

        # 3. Restore (REAL b5-restore.dom.json + post-reload network!)
        res_dom = out_dir / "b5-restore.dom.json"
        with rt.run_backend(
            RELEASE_DIR, out_dir, db_b5, "g6-b5-restore",
            http_port, mgmt_port, redis_port, prom_port, env_en, tracked_manifest=TRACKED_MANIFEST
        ):
            time.sleep(2)
            _, post_adm_res, get_raw_adm_res, _ = rt.api_login(http_port, adm_u, adm_p)
            st_res_adm, _ = get_raw_adm_res("admin/m1/state?system=m1-a")
            assert st_res_adm == 200
            post_adm_res("admin/m1/test/control", {"now": iso(t_end + 130_000)})
            sp.run(["node", str(UI_SCRIPT), str(res_dom), str(RELEASE_DIR / "frontend"), str(http_port), str(ui_port)],
                   input=json.dumps({"res": {"user": [rd_u, rd_p], "window": w, "tzList": ["Asia/Shanghai"], "checkReload": True}}), text=True, check=True, timeout=120)
            chk.check_ui_dom(json.loads(res_dom.read_text(encoding="utf-8")), [
                {"key": "res", "tz": "Asia/Shanghai", "route": r, "locale": loc, "expected": exp_en, "requireReload": True, "requirePostReloadNetwork": True}
                for r, loc in [("/catalog?metricId=RUN-014", "zh-CN"), ("/insight?tab=token", "en-US")]
            ])
        cnt_res, dig_res = b5mod.facts_digest(RELEASE_DIR, db_b5)
        assert cnt_res == cnt_en and dig_res == dig_en

        report["packages"]["PLT-WP-001_002_004_005"] = {
            "sameAdminControlPassed": True,
            "sameAdminControlStatus": st_en_adm,
            "sameAdminRollbackStatus": st_rb_adm,
            "sameAdminRestoreStatus": st_res_adm,
            "writeStoppedDuringRollbackStatus": write_rb_st,
            "rollbackUiVerified": True,
            "restoreUiVerified": True,
            "rollbackUiFile": str(rb_dom).replace("\\", "/"),
            "restoreUiFile": str(res_dom).replace("\\", "/"),
            "factRows": cnt_en,
            "factDigestUnchanged": dig_en,
        }
        print("G6 PART B (REAL ROLLBACK UI + RESTORE UI) PASS")
    finally:
        rev, cr = revoke_and_cold(db_b5, owned_b5)
        report["revoked"]["db-g6-b5"] = rev
        report["coldReads"]["db-g6-b5"] = cr

    # =========================================================================
    # PART C: Isolated W8 Baseline JAR (PLT-WP-006/008) on db-g6-w8
    # =========================================================================
    db_w8 = out_dir / "db-g6-w8"
    owned_w8 = []
    try:
        assert W8_JAR.is_file(), f"Missing W8 baseline JAR: {W8_JAR}"
        with rt.run_backend(
            RELEASE_DIR, out_dir, db_w8, "g6-w8-init",
            http_port, mgmt_port, redis_port, prom_port, override_jar=W8_JAR, tracked_manifest=TRACKED_MANIFEST
        ):
            time.sleep(2)
        rt.run_sql(
            RELEASE_DIR, db_w8,
            "insert into obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) values('m1-a','A','ACTIVE','legacy-default-v1','[\"m1a\"]',now(),now());",
        )
        u_w8, p_w8 = rt.create_user(RELEASE_DIR, db_w8, ["m1-a"], "VIEWER", "cg6w8")
        owned_w8.append(u_w8)
        with rt.run_backend(
            RELEASE_DIR, out_dir, db_w8, "g6-w8-live",
            http_port, mgmt_port, redis_port, prom_port, override_jar=W8_JAR, tracked_manifest=TRACKED_MANIFEST
        ):
            time.sleep(2)
            get_w8, _, get_raw_w8, _ = rt.api_login(http_port, u_w8, p_w8)
            cat_w8 = get_w8("metrics/catalog?includeLow=true&envelope=true")
            st_403_w8, _ = get_raw_w8("traces?systemKey=m1-b&size=10")
            assert cat_w8 is not None and st_403_w8 == 403
            report["packages"]["PLT-WP-006_008_W8_baseline"] = {
                "baselineJarSha256": rt.sha256_file(W8_JAR),
                "catalogReachable": True,
                "crossDomainStatus": st_403_w8,
                "pass": True,
            }
            print("G6 PART C (W8 BASELINE) PASS")
    finally:
        rev, cr = revoke_and_cold(db_w8, owned_w8)
        report["revoked"]["db-g6-w8"] = rev
        report["coldReads"]["db-g6-w8"] = cr

    chk.check_b5_rollback(report, expected_dbs={"db-g6-sec", "db-g6-b5", "db-g6-w8"})
    (out_dir / "g6_summary.json").write_text(json.dumps(report, indent=2, ensure_ascii=False), encoding="utf-8")
    print("G6_ALL_PASS")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
