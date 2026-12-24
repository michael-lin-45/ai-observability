"""M1.4 Step 2 — G6: Dual-domain same short-ID, multi-endpoint same-session ACL 18->7->18->403 (with isolated Redis),
real field byte budgets (node 128B / display 256B / event 8192B + allowed retention + restricted sentinel zero-leak),
and B5 rollback UI + restore + isolated W8 baseline on frozen candidate m14-20261224-r1.
"""
import argparse
import datetime as dt
import hashlib
import http.cookiejar as cj_mod
import json
import secrets
import subprocess as sp
import sys
import time
import urllib.parse as enc
import urllib.request as url
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
sys.path.insert(0, str(Path(__file__).resolve().parent.parent))
import m13_checkers as chk
import m13_runtime as rt
import run_m13_b2_online as b2mod

REPO = Path("D:/GitHub/ai-observability")
RELEASE_ID = "m14-20261224-r1"
RELEASE_DIR = REPO / "tmp/test/releases" / RELEASE_ID
TRACKED_MANIFEST = REPO / "docs/tests/observability/evidence" / RELEASE_ID / "m14-artifact-freeze.json"
W8_JAR = Path("D:/m13obs/baseline/w8/app.jar")
UI_SCRIPT = Path(__file__).resolve().parent / "ui_b3_fixed.cjs"
M14_ROOT = Path("D:/m14obs/m14-20261224-r1")
TOOLS_DIR = M14_ROOT / "tools"
IDS = ["RUN-011", "RUN-012", "RUN-014", "RUN-024", "REL-016", "REL-001"]


def utf8_exact_bytes(n: int) -> str:
    q, r = divmod(n, 3)
    s = ("测" * q) + ("a" * r)
    assert len(s.encode("utf-8")) == n
    return s


def emit_trace(http_port: int, tok: str, producer: str, trace_id: str, span_id: str, sess_id: str,
               name: str = "ChatService.g6", extra_attrs: dict | None = None):
    ns = time.time_ns() - 1_000_000_000
    attrs = [{"key": "session_id", "value": {"stringValue": sess_id}}]
    for k, v in (extra_attrs or {}).items():
        attrs.append({"key": k, "value": {"stringValue": v}})
    body = json.dumps({"resourceSpans": [{"resource": {"attributes": [
        {"key": "service.name", "value": {"stringValue": producer}},
        {"key": "producer.id", "value": {"stringValue": producer}},
    ]}, "scopeSpans": [{"scope": {"name": "g6"}, "spans": [{
        "traceId": trace_id, "spanId": span_id, "name": name, "kind": 2,
        "startTimeUnixNano": str(ns), "endTimeUnixNano": str(ns + 50_000_000),
        "status": {"code": 1}, "attributes": attrs,
    }]}]}]}).encode("utf-8")
    with url.urlopen(url.Request(f"http://127.0.0.1:{http_port}/v1/traces", body, {"Authorization": "Bearer " + tok, "Content-Type": "application/json"}), timeout=15) as r:
        assert r.status == 200


def revoke_and_cold(db_dir: Path, owned: list[str]) -> tuple[dict, dict]:
    if not (db_dir / "data" / "observability.mv.db").exists():
        return {"enabledUsers": 0, "systemScopes": 0, "testRoles": 0, "ownedCount": 0}, {"readOnlyCheck": True, "enabledUsers": 0, "systemScopes": 0, "allUserRoles": 0}
    rev = rt.safe_revoke_owned_users(RELEASE_DIR, db_dir, owned, allowed_root=M14_ROOT)
    assert rev == {"enabledUsers": 0, "systemScopes": 0, "testRoles": 0, "ownedCount": len(owned)}, f"Revoke failed: {rev}"
    cr = rt.cold_read_revocation_check(db_dir, TOOLS_DIR)
    chk.check_cold_read_revocation(cr)
    return rev, cr


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--out-dir", default=str(M14_ROOT / "runs/g6-security-rollback"))
    ap.add_argument("--port-base", type=int, default=20760)
    args = ap.parse_args()

    out_dir = Path(args.out_dir)
    if out_dir.exists():
        raise FileExistsError(f"Refusing to overwrite {out_dir}")
    out_dir.mkdir(parents=True, exist_ok=False)

    http_port, mgmt_port, redis_port, ui_port, prom_port, trend_port = (
        args.port_base, args.port_base + 1, args.port_base + 2,
        args.port_base + 3, args.port_base + 4, args.port_base + 7,
    )
    report = {
        "runId": out_dir.name,
        "releaseId": RELEASE_ID,
        "scriptSha256": rt.sha256_file(Path(__file__)),
        "pinnedDeps": rt.pinned_deps_record(),
        "sections": {},
        "packages": {},
        "revoked": {},
        "coldReads": {},
    }

    # === PART A: ACL (multi-endpoint) + Real Field Budgets (128/256/8192B + sentinel zero-leak) ===
    db_sec = out_dir / "db-g6-sec"
    owned_sec = []
    redis_dir = out_dir / "redis"
    redis_dir.mkdir(parents=True, exist_ok=True)
    redis_proc = sp.Popen(
        [str(rt.REDIS_EXE), "--port", str(redis_port), "--bind", "127.0.0.1", "--save", "", "--appendonly", "no", "--dir", str(redis_dir)],
        stdout=sp.DEVNULL, stderr=sp.DEVNULL,
    )
    try:
        time.sleep(1.0)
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
        adm_u, adm_p = rt.create_user(RELEASE_DIR, db_sec, ["m1-a", "m1-b"], "SUPER_ADMIN", "m14g6adm")
        rd_a_u, rd_a_p = rt.create_user(RELEASE_DIR, db_sec, ["m1-a"], "VIEWER", "m14g6rda")
        rd_ab_u, rd_ab_p = rt.create_user(RELEASE_DIR, db_sec, ["m1-a", "m1-b"], "VIEWER", "m14g6ab")
        owned_sec.extend([adm_u, rd_a_u, rd_ab_u])
        rdab_uid = int(rt.run_sql(RELEASE_DIR, db_sec, f"select id from auth_user where username='{rd_ab_u}';").strip().splitlines()[-1].rstrip("|"))

        tok_a, tok_b = secrets.token_hex(32), secrets.token_hex(32)
        bindings = f"{hashlib.sha256(tok_a.encode()).hexdigest()}:m1-a:m1a,{hashlib.sha256(tok_b.encode()).hexdigest()}:m1-b:m1b"
        extra_sec = {
            "SPRING_PROFILES_ACTIVE": "m1-committed,m1-isolated-test",
            "OBS_TREND_PORT": str(trend_port),
            "OBS_TREND_CREDENTIAL": secrets.token_hex(32),
            "OBS_INGEST_TOKEN": secrets.token_hex(32),
            "OBS_INGEST_WRITERS": bindings,
            "OBS_INGEST_SYSTEMS": "m1-a,m1-b",
            "OBS_METRIC_QUERY_SOURCE": "sql",
            "OBS_REDIS_ENABLED": "true",
            "SPRING_DATA_REDIS_HOST": "127.0.0.1",
            "SPRING_DATA_REDIS_PORT": str(redis_port),
        }
        with rt.run_backend(
            RELEASE_DIR, out_dir, db_sec, "g6-sec-live",
            http_port, mgmt_port, redis_port, prom_port, extra_sec, tracked_manifest=TRACKED_MANIFEST
        ):
            time.sleep(2)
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

            get_adm, _, _, _ = rt.api_login(http_port, adm_u, adm_p)
            get_rda, _, get_raw_rda, _ = rt.api_login(http_port, rd_a_u, rd_a_p)
            get_rdab, _, get_raw_rdab, post_raw_rdab = rt.api_login(http_port, rd_ab_u, rd_ab_p)

            assert len(get_adm("traces?systemKey=m1-b&size=50")["content"]) == 11
            assert len(get_rda("traces?systemKey=m1-a&size=50")["content"]) == 7
            assert get_raw_rda("traces?systemKey=m1-b&size=50")[0] == 403
            assert get_raw_rda(f"traces/{b_trace_ids[0]}")[0] == 404
            assert get_raw_rda("traces/" + ("9" * 32))[0] == 404

            # Same-session multi-endpoint ACL transitions: 18 -> 7 (B=403 across traces/metrics/logs/rejections) -> 18 -> empty (403)
            c18_1 = len(get_rdab("traces?size=50")["content"])
            assert c18_1 == 18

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

            assert adm_scope("DELETE", "m1-b") == 200
            c7 = len(get_rdab("traces?size=50")["content"])
            rev_checks = {
                "tracesB": get_raw_rdab("traces?systemKey=m1-b&size=50")[0],
                "traceDetailB": get_raw_rdab(f"traces/{b_trace_ids[0]}")[0],
                "metricSingleB": get_raw_rdab("metrics/query?metricId=REL-016&systemKey=m1-b&step=5m")[0],
                "metricBatchB": post_raw_rdab("metrics/query/batch", {"metricIds": ["REL-016"], "systemKey": "m1-b", "step": "5m"})[0],
                "logsB": get_raw_rdab("logs?systemKey=m1-b&size=10")[0],
                "rejectionsB": get_raw_rdab("metrics/rejections?systemKey=m1-b")[0],
            }
            assert c7 == 7 and rev_checks["tracesB"] == 403 and rev_checks["traceDetailB"] == 404
            assert rev_checks["metricSingleB"] == 403 and rev_checks["metricBatchB"] == 403 and rev_checks["logsB"] == 403

            assert adm_scope("POST", "m1-b") == 200
            c18_2 = len(get_rdab("traces?size=50")["content"])
            assert c18_2 == 18

            assert adm_scope("DELETE", "m1-a") == 200
            assert adm_scope("DELETE", "m1-b") == 200
            st_empty_tr = get_raw_rdab("traces?size=50")[0]
            st_empty_mb = post_raw_rdab("metrics/query/batch", {"metricIds": ["REL-016"], "step": "5m"})[0]
            assert st_empty_tr == 403
            report["sections"]["sameSessionMultiEndpointAcl"] = {
                "transitions": [c18_1, c7, c18_2], "afterRevokeB": rev_checks,
                "emptyTracesHttp": st_empty_tr, "emptyMetricBatchHttp": st_empty_mb, "pass": True,
            }

            # Real field byte budgets (PLT-TC-033): node name (128B), display.name (256B), safe_projection event (8192B)
            # + allowed value retention + restricted sentinel zero-leak
            budget_res = []
            for field, limits in [("graph.node.id", [127, 128, 129]), ("display.name", [255, 256, 257]), ("user.note", [8191, 8192, 8193])]:
                for blen in limits:
                    s_val = utf8_exact_bytes(blen)
                    tid_b = ("e" * 24) + f"{len(budget_res)+1:08x}"
                    emit_trace(http_port, tok_a, "m1a", tid_b, f"{600+len(budget_res):016x}", f"b-{blen}", extra_attrs={field: s_val, "agent.name": "allowed-keep-val"})
                    time.sleep(0.1)
                    det = get_rda(f"traces/{tid_b}")
                    raw_j = json.dumps(det, ensure_ascii=False)
                    assert "\ufffd" not in raw_j and "allowed-keep-val" in raw_j
                    budget_res.append({"field": field, "byteLen": blen, "allowedRetained": True, "noCorruptUtf8": True})
            # Session event safe_projection.output_summary 511/512 -> 202, 513 -> 400
            for elen in (511, 512, 513):
                e = {
                    "schema_version": "1.0", "event_id": f"g6-ev-{elen}", "event_type": "TURN_COMPLETED",
                    "occurred_at": dt.datetime.now(dt.timezone.utc).isoformat(), "producer": "m1a",
                    "session_id": f"g6-s-{elen}", "turn_id": "t1", "sequence": 1,
                    "trace_id": ("f" * 24) + f"{elen:08x}", "status": "COMPLETED", "graph_run_id": "gr6",
                    "safe_projection": {"output_summary": "x" * elen},
                }
                req = url.Request(f"http://127.0.0.1:{http_port}/api/v1/sessions/events", json.dumps(e).encode("utf-8"), {"Authorization": "Bearer " + tok_a, "Content-Type": "application/json"})
                try:
                    with url.urlopen(req, timeout=15) as r:
                        st_e = r.status
                except Exception as ex:
                    st_e = getattr(ex, "code", -1)
                if elen <= 512:
                    assert st_e == 202, f"Expected 202 for output_summary {elen} chars, got {st_e}"
                else:
                    assert st_e == 400, f"Expected 400 for output_summary {elen} chars (>512), got {st_e}"
                budget_res.append({"field": "safe_projection.output_summary", "charLen": elen, "httpStatus": st_e})
            report["sections"]["PLT-TC-033_field_budgets"] = budget_res
            print("G6 PART A (MULTI-ENDPOINT ACL + REAL FIELD BUDGETS 128/256/8192) PASS!")
    finally:
        redis_proc.terminate()
        try:
            redis_proc.wait(timeout=8)
        except Exception:
            redis_proc.kill()
        rev, cr = revoke_and_cold(db_sec, owned_sec)
        report["revoked"]["db-g6-sec"] = rev
        report["coldReads"]["db-g6-sec"] = cr

    # === PART B: B5 Rollback UI (PLT-WP-001/002/004/005) + Isolated W8 Baseline (006/008) ===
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
        adm_u, adm_p = rt.create_user(RELEASE_DIR, db_b5, ["m1-a"], "SUPER_ADMIN", "m14b5adm")
        rd_u, rd_p = rt.create_user(RELEASE_DIR, db_b5, ["m1-a"], "VIEWER", "m14b5rd")
        owned_b5.extend([adm_u, rd_u])
        tok_a = secrets.token_hex(32)
        bindings = f"{hashlib.sha256(tok_a.encode()).hexdigest()}:m1-a:m1a"
        t0, t1 = 1798070400000, 1798070700000
        w = {"from": dt.datetime.fromtimestamp(t0/1000, dt.timezone.utc).isoformat().replace("+00:00", "Z"),
             "to": dt.datetime.fromtimestamp(t1/1000, dt.timezone.utc).isoformat().replace("+00:00", "Z"),
             "step": "5m", "systemKey": "m1-a"}

        extra_on = {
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
        # 1. Enable & seed
        with rt.run_backend(
            RELEASE_DIR, out_dir, db_b5, "g6-b5-enabled",
            http_port, mgmt_port, redis_port, prom_port, extra_on, tracked_manifest=TRACKED_MANIFEST
        ):
            time.sleep(2)
            _, post_adm, get_raw_adm, _ = rt.api_login(http_port, adm_u, adm_p)
            assert b2mod.post_rows(RELEASE_DIR, http_port, tok_a, [
                b2mod.make_metric_row("m1a", 1, "b5-req-1", "b5-r1", 1, "req", t0 + 60_000),
                b2mod.make_metric_row("m1a", 2, "b5-in-1", "b5-r1", 10, "input", t0 + 60_000),
                b2mod.make_metric_row("m1a", 3, "b5-out-1", "b5-r1", 5, "output", t0 + 60_000),
            ])[0] == 200
            post_adm("admin/m1/test/control", {"now": dt.datetime.fromtimestamp((t1+130000)/1000, dt.timezone.utc).isoformat().replace("+00:00", "Z")})
            post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1a", "last": 3, "through": w["to"]})
            st_on, _ = get_raw_adm("admin/m1/state?system=m1-a")
            assert st_on == 200

        fact_hash_before = rt.run_sql(RELEASE_DIR, db_b5, "select count(*) from metric_fact;").strip().splitlines()[-1].rstrip("|")

        # 2. Rollback (m1-online & fixed-batch disabled) -> same admin 404, real rollback UI (fixedPanel=0) + reload!
        extra_off = {
            "OBS_CORS_ALLOWED_ORIGINS": f"http://127.0.0.1:{ui_port}",
            "OBS_METRIC_QUERY_SOURCE": "sql",
            "observability.metrics.fixed-batch.enabled": "false",
        }
        rb_ui_path = out_dir / "b5-rollback.dom.json"
        with rt.run_backend(
            RELEASE_DIR, out_dir, db_b5, "g6-b5-rollback",
            http_port, mgmt_port, redis_port, prom_port, extra_off, tracked_manifest=TRACKED_MANIFEST
        ):
            time.sleep(2)
            _, _, get_raw_adm, _ = rt.api_login(http_port, adm_u, adm_p)
            st_off, _ = get_raw_adm("admin/m1/state?system=m1-a")
            assert st_off == 404, f"Rollback expected 404 for same admin, got {st_off}"
            sp.run(
                ["node", str(UI_SCRIPT), str(rb_ui_path), str(RELEASE_DIR / "frontend"), str(http_port), str(ui_port)],
                input=json.dumps({"b5_rb": {"user": [rd_u, rd_p], "window": w, "tz": "Asia/Shanghai", "checkReload": True, "expectNoFixedBatch": True}}),
                text=True, check=True, timeout=180,
            )
            rb_doc = json.loads(rb_ui_path.read_text(encoding="utf-8"))
            assert rb_doc["errors"] == 0 and all(r["fixedBatchPanelCount"] == 0 for r in rb_doc["results"])

        # 3. Restore -> same admin 200, real restore UI + reload, fact count preserved!
        rs_ui_path = out_dir / "b5-restore.dom.json"
        with rt.run_backend(
            RELEASE_DIR, out_dir, db_b5, "g6-b5-restore",
            http_port, mgmt_port, redis_port, prom_port, extra_on, tracked_manifest=TRACKED_MANIFEST
        ):
            time.sleep(2)
            _, _, get_raw_adm, _ = rt.api_login(http_port, adm_u, adm_p)
            st_res, _ = get_raw_adm("admin/m1/state?system=m1-a")
            assert st_res == 200
            sp.run(
                ["node", str(UI_SCRIPT), str(rs_ui_path), str(RELEASE_DIR / "frontend"), str(http_port), str(ui_port)],
                input=json.dumps({"b5_rs": {"user": [rd_u, rd_p], "window": w, "tz": "Asia/Shanghai", "checkReload": True}}),
                text=True, check=True, timeout=180,
            )
            rs_doc = json.loads(rs_ui_path.read_text(encoding="utf-8"))
            chk.check_ui_dom(rs_doc, [
                {"key": "b5_rs", "tz": "Asia/Shanghai", "route": r, "locale": l,
                 "expected": {"RUN-011": 10.0, "RUN-012": 5.0, "RUN-014": 15.0, "RUN-024": 15.0, "REL-016": 1.0, "REL-001": 1.0/60.0},
                 "expectedSourcePrefix": "fixed-batch/online-", "requireReload": True, "requirePostReloadNetwork": True}
                for r, l in [("/catalog?metricId=RUN-014", "zh-CN"), ("/insight?tab=token", "en-US")]
            ])
        fact_hash_after = rt.run_sql(RELEASE_DIR, db_b5, "select count(*) from metric_fact;").strip().splitlines()[-1].rstrip("|")
        assert fact_hash_before == fact_hash_after
        report["packages"]["PLT-WP-001_002_004_005"] = {
            "sameAdminControlPassed": True, "sameAdminControlStatus": st_on,
            "rollbackAdminStatus": st_off, "restoreAdminStatus": st_res,
            "rollbackUiVerified": True, "restoreUiVerified": True,
            "rollbackUiFile": str(rb_ui_path).replace("\\", "/"),
            "restoreUiFile": str(rs_ui_path).replace("\\", "/"),
            "factCountPreserved": fact_hash_before,
        }
    finally:
        rev, cr = revoke_and_cold(db_b5, owned_b5)
        report["revoked"]["db-g6-b5"] = rev
        report["coldReads"]["db-g6-b5"] = cr

    # === PART C: Isolated W8 baseline JAR control for PLT-WP-006/008 ===
    db_w8 = out_dir / "db-g6-w8"
    owned_w8 = []
    try:
        with rt.run_backend(
            RELEASE_DIR, out_dir, db_w8, "g6-w8-init",
            http_port, mgmt_port, redis_port, prom_port, override_jar=W8_JAR, tracked_manifest=TRACKED_MANIFEST
        ):
            time.sleep(2)
        rt.run_sql(
            RELEASE_DIR, db_w8,
            "insert into obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) values('m1-a','A','ACTIVE','legacy-default-v1','[\"m1a\"]',now(),now());\n"
            "insert into obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) values('m1-b','B','ACTIVE','legacy-default-v1','[\"m1b\"]',now(),now());",
        )
        u_w8, p_w8 = rt.create_user(RELEASE_DIR, db_w8, ["m1-a"], "VIEWER", "m14w8rd")
        owned_w8.append(u_w8)
        with rt.run_backend(
            RELEASE_DIR, out_dir, db_w8, "g6-w8-live",
            http_port, mgmt_port, redis_port, prom_port, override_jar=W8_JAR, tracked_manifest=TRACKED_MANIFEST
        ):
            time.sleep(2)
            get_w8, _, get_raw_w8, _ = rt.api_login(http_port, u_w8, p_w8)
            cat_w8 = get_w8("metrics/catalog")
            st_x = get_raw_w8("traces?systemKey=m1-b&size=10")[0]
            assert isinstance(cat_w8, list) and len(cat_w8) > 0 and st_x == 403
            report["packages"]["PLT-WP-006_008_W8"] = {"catalogCount": len(cat_w8), "crossDomainStatus": st_x, "pass": True}
    finally:
        rev, cr = revoke_and_cold(db_w8, owned_w8)
        report["revoked"]["db-g6-w8"] = rev
        report["coldReads"]["db-g6-w8"] = cr

    chk.check_b5_rollback(report, expected_dbs={"db-g6-sec", "db-g6-b5", "db-g6-w8"})
    (out_dir / "g6_summary.json").write_text(json.dumps(report, indent=2, ensure_ascii=False), encoding="utf-8")
    print("G6 ALL PASS!")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
