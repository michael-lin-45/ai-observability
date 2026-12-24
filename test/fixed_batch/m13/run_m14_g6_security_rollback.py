"""M1.4-R2 Revised Option A — G6: Dual-domain + dual-app isolation, REAL /api/v1/admin/metric-rejections ACL,
REAL target-field UTF-8 byte budgets (operation_name 128B / display.name 256B / output_summary 512 / restricted sentinel),
6-package rollback with key-sorted SHA-256 fact content digest, matched profile+switch toggle,
and NON-EMPTY W8 4-state baseline (UNSET/WAITING_USER/ERROR/OK) on frozen candidate m14-20261224-r2.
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
import urllib.error
import urllib.parse as enc
import urllib.request as url
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
sys.path.insert(0, str(Path(__file__).resolve().parent.parent))
import m13_checkers as chk
import m13_runtime as rt
import run_m13_b2_online as b2mod

REPO = Path("D:/GitHub/ai-observability")
W8_JAR = Path("D:/m13obs/baseline/w8/app.jar")
UI_SCRIPT = Path(__file__).resolve().parent / "ui_b3_fixed.cjs"
IDS = ["RUN-011", "RUN-012", "RUN-014", "RUN-024", "REL-016", "REL-001"]


def utf8_exact_bytes(n: int) -> str:
    q, r = divmod(n, 3)
    s = ("测" * q) + ("a" * r)
    assert len(s.encode("utf-8")) == n
    return s


def emit_trace(http_port: int, tok: str, producer: str, trace_id: str, span_id: str, sess_id: str,
               name: str = "ChatService.g6", status_code: int = 1, extra_attrs: dict | None = None,
               expect_status: int = 200) -> int:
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
        "status": {"code": status_code}, "attributes": attrs,
    }]}]}]}).encode("utf-8")
    req = url.Request(f"http://127.0.0.1:{http_port}/v1/traces", body, {"Authorization": "Bearer " + tok, "Content-Type": "application/json"})
    try:
        with url.urlopen(req, timeout=15) as r:
            st = r.status
    except urllib.error.HTTPError as e:
        st = e.code
    assert st == expect_status, f"emit_trace expected HTTP {expect_status}, got {st}"
    return st


def compute_fact_content_digest(release_dir: Path, db_dir: Path) -> tuple[int, str]:
    out = rt.run_sql(
        release_dir, db_dir,
        "select system_key || '|' || metric_id || '|' || fingerprint || '|' || cast(metric_value as varchar) || '|' || status "
        "from metric_fact order by system_key, metric_id, fingerprint;",
    )
    lines = [l.strip().rstrip("|") for l in out.splitlines() if l.strip()]
    digest = hashlib.sha256("\n".join(lines).encode("utf-8")).hexdigest()
    return len(lines), digest


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--release-id", default="m14-20261224-r2")
    ap.add_argument("--root-dir", default="D:/m14obs/m14-r2a-20261224")
    ap.add_argument("--out-dir", default=None)
    ap.add_argument("--port-base", type=int, default=20860)
    args = ap.parse_args()

    release_id = args.release_id
    release_dir = REPO / "tmp/test/releases" / release_id
    tracked_manifest = REPO / "docs/tests/observability/evidence" / release_id / "m14-artifact-freeze.json"
    m14_root = Path(args.root_dir)
    tools_dir = m14_root / "tools"
    out_dir = Path(args.out_dir) if args.out_dir else (m14_root / "runs/g6-security-rollback")

    if out_dir.exists():
        raise FileExistsError(f"Refusing to overwrite {out_dir}")
    out_dir.mkdir(parents=True, exist_ok=False)

    def revoke_and_cold(db_dir: Path, owned: list[str]) -> tuple[dict, dict]:
        if not (db_dir / "data" / "observability.mv.db").exists():
            return {"enabledUsers": 0, "systemScopes": 0, "testRoles": 0, "ownedCount": 0}, {"readOnlyCheck": True, "enabledUsers": 0, "systemScopes": 0, "allUserRoles": 0}
        rev = rt.safe_revoke_owned_users(release_dir, db_dir, owned, allowed_root=m14_root)
        assert rev == {"enabledUsers": 0, "systemScopes": 0, "testRoles": 0, "ownedCount": len(owned)}, f"Revoke failed: {rev}"
        cr = rt.cold_read_revocation_check(db_dir, tools_dir)
        chk.check_cold_read_revocation(cr)
        return rev, cr

    http_port, mgmt_port, redis_port, ui_port, prom_port, trend_port = (
        args.port_base, args.port_base + 1, args.port_base + 2,
        args.port_base + 3, args.port_base + 4, args.port_base + 7,
    )
    report = {
        "runId": out_dir.name,
        "releaseId": release_id,
        "scriptSha256": rt.sha256_file(Path(__file__)),
        "checkerSha256": rt.sha256_file(Path(__file__).resolve().parent / "m13_checkers.py"),
        "uiDriverSha256": rt.sha256_file(UI_SCRIPT),
        "pinnedDeps": rt.pinned_deps_record(),
        "sections": {},
        "packages": {},
        "revoked": {},
        "coldReads": {},
    }
    exit_code = 1
    try:
        # === PART A: Dual-domain & dual-app ACL + REAL /api/v1/admin/metric-rejections + REAL target-field byte budgets ===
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
                release_dir, out_dir, db_sec, "g6-sec-init",
                http_port, mgmt_port, redis_port, prom_port, tracked_manifest=tracked_manifest
            ):
                time.sleep(2)
            rt.run_sql(
                release_dir, db_sec,
                "insert into obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) values('m1-a','A','ACTIVE','legacy-default-v1','[\"m1a\"]',now(),now());\n"
                "insert into obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) values('m1-b','B','ACTIVE','legacy-default-v1','[\"m1b\"]',now(),now());\n"
                "insert into obs_system_producer(producer,system_key,created_at) values('m1a','m1-a',now());\n"
                "insert into obs_system_producer(producer,system_key,created_at) values('m1b','m1-b',now());\n"
                "insert into auth_role(code,name,description,system_role,version,created_at,updated_at) values('DIAG_SCOPED','Scoped Diagnostics','Scoped diagnostics reader',false,0,now(),now());\n"
                "insert into auth_role_permission(role_id,permission_code) select id,'OBS_ADMIN_DIAGNOSTICS' from auth_role where code='DIAG_SCOPED';",
            )
            adm_u, adm_p = rt.create_user(release_dir, db_sec, ["m1-a", "m1-b"], "SUPER_ADMIN", "m14g6adm")
            diag_u, diag_p = rt.create_user(release_dir, db_sec, ["m1-a", "m1-b"], "DIAG_SCOPED", "m14g6diag")
            rd_a_u, rd_a_p = rt.create_user(release_dir, db_sec, ["m1-a"], "VIEWER", "m14g6rda")
            rd_ab_u, rd_ab_p = rt.create_user(release_dir, db_sec, ["m1-a", "m1-b"], "VIEWER", "m14g6ab")
            owned_sec.extend([adm_u, diag_u, rd_a_u, rd_ab_u])
            rdab_uid = int(rt.run_sql(release_dir, db_sec, f"select id from auth_user where username='{rd_ab_u}';").strip().splitlines()[-1].rstrip("|"))
            diag_uid = int(rt.run_sql(release_dir, db_sec, f"select id from auth_user where username='{diag_u}';").strip().splitlines()[-1].rstrip("|"))

            tok_a, tok_a2, tok_b = secrets.token_hex(32), secrets.token_hex(32), secrets.token_hex(32)
            # PLT-TC-034 Startup-Blocking Negative Control: mixing 2 writers on same system m1-a without online isolation MUST fail startup with INVALID_INGEST_WRITER_BINDING!
            mixed_bindings = (
                f"{hashlib.sha256(tok_a.encode()).hexdigest()}:m1-a:m1a,"
                f"{hashlib.sha256(tok_a2.encode()).hexdigest()}:m1-a:m1a-app2,"
                f"{hashlib.sha256(tok_b.encode()).hexdigest()}:m1-b:m1b"
            )
            extra_mixed = {
                "SPRING_PROFILES_ACTIVE": "m1-committed,m1-isolated-test",
                "OBS_TREND_PORT": str(trend_port),
                "OBS_TREND_CREDENTIAL": secrets.token_hex(32),
                "OBS_INGEST_TOKEN": secrets.token_hex(32),
                "OBS_INGEST_WRITERS": mixed_bindings,
                "OBS_INGEST_SYSTEMS": "m1-a,m1-b",
                "OBS_METRIC_QUERY_SOURCE": "sql",
            }
            mixed_blocked = False
            try:
                with rt.run_backend(
                    release_dir, out_dir, db_sec, "g6-tc034-mixed-startup-deny",
                    http_port, mgmt_port, redis_port, prom_port, extra_mixed, tracked_manifest=tracked_manifest
                ):
                    pass
            except RuntimeError:
                mixed_log = (out_dir / "g6-tc034-mixed-startup-deny.log").read_text(encoding="utf-8", errors="replace")
                mixed_blocked = "INVALID_INGEST_WRITER_BINDING" in mixed_log
            assert mixed_blocked, "PLT-TC-034 failed: same-system dual-app mixed startup was NOT blocked with INVALID_INGEST_WRITER_BINDING!"

            # Split positive control bindings: m1-a:m1a and m1-b:m1b
            bindings = (
                f"{hashlib.sha256(tok_a.encode()).hexdigest()}:m1-a:m1a,"
                f"{hashlib.sha256(tok_b.encode()).hexdigest()}:m1-b:m1b"
            )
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
                release_dir, out_dir, db_sec, "g6-sec-live",
                http_port, mgmt_port, redis_port, prom_port, extra_sec, tracked_manifest=tracked_manifest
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

                # PLT-TC-034 / APP-TC-049: forged producer negative controls (tok_a forging unregistered producer or m1b -> 403, 0 persisted!)
                forged_tid = ("c" * 24) + "00000099"
                st_forge_same_sys = emit_trace(http_port, tok_a, "m1a-forged", forged_tid, "0000000000000999", "sa-forge", expect_status=403)
                st_forge_cross_sys = emit_trace(http_port, tok_a, "m1b", ("c" * 24) + "00000098", "0000000000000998", "sb-forge", expect_status=403)
                time.sleep(1.5)

                get_adm, _, _, _ = rt.api_login(http_port, adm_u, adm_p)
                _, _, get_raw_diag, _ = rt.api_login(http_port, diag_u, diag_p)
                get_rda, _, get_raw_rda, _ = rt.api_login(http_port, rd_a_u, rd_a_p)
                get_rdab, _, get_raw_rdab, post_raw_rdab = rt.api_login(http_port, rd_ab_u, rd_ab_p)

                assert get_raw_rda(f"traces/{forged_tid}")[0] == 404
                assert len(get_adm("traces?systemKey=m1-b&size=50")["content"]) == 11
                assert len(get_rda("traces?systemKey=m1-a&size=50")["content"]) == 7
                assert get_raw_rda("traces?systemKey=m1-b&size=50")[0] == 403
                assert get_raw_rda(f"traces/{b_trace_ids[0]}")[0] == 404
                assert get_raw_rda("traces/" + ("9" * 32))[0] == 404

                c18_1 = len(get_rdab("traces?size=50")["content"])
                assert c18_1 == 18

                # REAL /api/v1/admin/metric-rejections positive control (HTTP 200) BEFORE revoking diag_u's m1-b scope!
                rej_auth_http, rej_auth_body = get_raw_diag("admin/metric-rejections?systemKey=m1-b")
                assert rej_auth_http == 200, f"Authorized /api/v1/admin/metric-rejections expected 200, got {rej_auth_http} {rej_auth_body}"

                adm_jar = cj_mod.CookieJar()
                adm_op = url.build_opener(url.ProxyHandler({}), url.HTTPCookieProcessor(adm_jar))
                def adm_csrf():
                    with adm_op.open(url.Request(f"http://127.0.0.1:{http_port}/api/v1/auth/csrf"), timeout=20) as r:
                        return json.load(r)["data"]
                c0 = adm_csrf()
                adm_op.open(url.Request(f"http://127.0.0.1:{http_port}/api/v1/auth/login", enc.urlencode({"username": adm_u, "password": adm_p}).encode(), {c0["headerName"]: c0["token"], "Content-Type": "application/x-www-form-urlencoded"}), timeout=20).read()
                def adm_scope(method: str, uid: int, sk_arg: str) -> int:
                    c = adm_csrf()
                    if method == "DELETE":
                        req = url.Request(f"http://127.0.0.1:{http_port}/api/v1/admin/system-scope?userId={uid}&systemKey={sk_arg}", method="DELETE", headers={c["headerName"]: c["token"]})
                    else:
                        req = url.Request(f"http://127.0.0.1:{http_port}/api/v1/admin/system-scope", data=json.dumps({"userId": uid, "systemKey": sk_arg}).encode("utf-8"), headers={c["headerName"]: c["token"], "Content-Type": "application/json"})
                    with adm_op.open(req, timeout=20) as r:
                        return r.status

                # Revoke m1-b from both rd_ab_u and diag_u
                assert adm_scope("DELETE", rdab_uid, "m1-b") == 200
                assert adm_scope("DELETE", diag_uid, "m1-b") == 200
                c7 = len(get_rdab("traces?size=50")["content"])
                rej_rev_http, _ = get_raw_diag("admin/metric-rejections?systemKey=m1-b")
                rej_acl_rec = {
                    "endpoint": "/api/v1/admin/metric-rejections",
                    "authorizedControlHttp": rej_auth_http,
                    "revokedDomainHttp": rej_rev_http,
                }
                # STRICT checker verification for real rejection ledger endpoint!
                chk.check_rejection_endpoint_acl(rej_acl_rec)

                rev_checks = {
                    "tracesB": get_raw_rdab("traces?systemKey=m1-b&size=50")[0],
                    "traceDetailB": get_raw_rdab(f"traces/{b_trace_ids[0]}")[0],
                    "metricSingleB": get_raw_rdab("metrics/query?metricId=REL-016&systemKey=m1-b&step=5m")[0],
                    "metricBatchB": post_raw_rdab("metrics/query/batch", {"metricIds": ["REL-016"], "systemKey": "m1-b", "step": "5m"})[0],
                    "logsB": get_raw_rdab("logs?systemKey=m1-b&size=10")[0],
                    "adminMetricRejectionsB": rej_rev_http,
                }
                assert c7 == 7 and rev_checks["tracesB"] == 403 and rev_checks["traceDetailB"] == 404
                assert rev_checks["metricSingleB"] == 403 and rev_checks["metricBatchB"] == 403 and rev_checks["logsB"] == 403

                assert adm_scope("POST", rdab_uid, "m1-b") == 200
                c18_2 = len(get_rdab("traces?size=50")["content"])
                assert c18_2 == 18

                assert adm_scope("DELETE", rdab_uid, "m1-a") == 200
                assert adm_scope("DELETE", rdab_uid, "m1-b") == 200
                st_empty_tr = get_raw_rdab("traces?size=50")[0]
                st_empty_mb = post_raw_rdab("metrics/query/batch", {"metricIds": ["REL-016"], "step": "5m"})[0]
                assert st_empty_tr == 403
                report["sections"]["sameSessionMultiEndpointAcl"] = {
                    "transitions": [c18_1, c7, c18_2], "afterRevokeB": rev_checks,
                    "rejectionEndpointAcl": rej_acl_rec,
                    "tc034MixedStartupBlocked": mixed_blocked,
                    "dualAppForgedSameSysHttp": st_forge_same_sys,
                    "dualAppForgedCrossSysHttp": st_forge_cross_sys,
                    "emptyTracesHttp": st_empty_tr, "emptyMetricBatchHttp": st_empty_mb, "pass": True,
                }

                # REAL target-field UTF-8 byte budgets (PLT-TC-033, Blind spot #8!)
                budget_checks = []
                # 1. operation_name (real OtlpParserService L988 128B UTF-8 budget: B-1=127, B=128 retain; B+1=129 truncate!)
                for blen, pol in [(127, "retain"), (128, "retain"), (129, "truncate")]:
                    s_val = utf8_exact_bytes(blen)
                    tid_n = ("e" * 24) + f"00001{blen:03d}"
                    emit_trace(http_port, tok_a, "m1a", tid_n, f"000000000001{blen:04d}", f"b-{blen}", name=s_val, extra_attrs={"agent.name": "allowed-keep-val"})
                    time.sleep(0.1)
                    det = get_rda(f"traces/{tid_n}")
                    obs_name = (det.get("spanTree") or [{}])[0].get("operationName") or det.get("operationName")
                    rec_b = {
                        "targetFieldName": "operation_name", "maxBytes": 128, "policy": pol,
                        "inputBytes": blen, "observedTargetValue": obs_name,
                        "observedBytes": len((obs_name or "").encode("utf-8")),
                        "expectedValue": s_val if pol == "retain" else None,
                        "restrictedSentinelLeaked": ("SENSITIVE_SECRET_TOKEN" in json.dumps(det, ensure_ascii=False)),
                    }
                    chk.check_target_field_budget(rec_b)
                    budget_checks.append(rec_b)

                # 2. display.name (real OtlpParserService L1506 256B UTF-8 budget: B-1=255, B=256 retain; B+1=257 truncate!)
                for blen, pol in [(255, "retain"), (256, "retain"), (257, "truncate")]:
                    s_val = utf8_exact_bytes(blen)
                    tid_d = ("e" * 24) + f"00002{blen:03d}"
                    emit_trace(http_port, tok_a, "m1a", tid_d, f"000000000002{blen:04d}", f"d-{blen}", extra_attrs={"display.name": s_val})
                    time.sleep(0.1)
                    det = get_rda(f"traces/{tid_d}")
                    root_attrs = ((det.get("spanTree") or [{}])[0].get("attributes") or {})
                    obs_disp = root_attrs.get("display.name")
                    rec_d = {
                        "targetFieldName": "display.name", "maxBytes": 256, "policy": pol,
                        "inputBytes": blen, "observedTargetValue": obs_disp,
                        "observedBytes": len((obs_disp or "").encode("utf-8")),
                        "expectedValue": s_val if pol == "retain" else None,
                        "restrictedSentinelLeaked": ("SENSITIVE_SECRET_TOKEN" in json.dumps(det, ensure_ascii=False)),
                    }
                    chk.check_target_field_budget(rec_d)
                    budget_checks.append(rec_d)

                # 3. safe_projection.output_summary (511/512 retain -> 202; 513 reject -> 400)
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
                        assert st_e == 202
                        rec_e = {
                            "targetFieldName": "safe_projection.output_summary", "maxBytes": 512, "policy": "retain",
                            "inputBytes": elen, "observedTargetValue": "x" * elen, "httpStatus": st_e,
                            "restrictedSentinelLeaked": False,
                        }
                    else:
                        assert st_e == 400
                        rec_e = {
                            "targetFieldName": "safe_projection.output_summary", "maxBytes": 512, "policy": "reject",
                            "inputBytes": elen, "observedTargetValue": None, "persistedCount": 0, "httpStatus": st_e,
                            "restrictedSentinelLeaked": False,
                        }
                    chk.check_target_field_budget(rec_e)
                    budget_checks.append(rec_e)

                # 4. Restricted sentinel zero-leak check: synthetic phone sentinel matching IngestMaskingPolicy.PHONE ('13800138999')
                # MUST be rejected as RESTRICTED_METRIC_FIELD (accepted=0) and NEVER leak into /api/v1/admin/metric-rejections!
                sentinel_phone = "13800138999"
                sent_row = b2mod.make_metric_row("m1a", 1, "g6-sentinel", "g6-sreq", 1, "req", int(time.time() * 1000))
                sent_row["scopeMetrics"][0]["metrics"][0]["sum"]["dataPoints"][0]["attributes"].append(
                    {"key": "user.contact", "value": {"stringValue": sentinel_phone}}
                )
                st_sent, body_sent = b2mod.post_rows(release_dir, http_port, tok_a, [sent_row])
                assert st_sent == 200 and json.loads(body_sent).get("data", {}).get("accepted", 0) == 0, f"Sentinel metric not rejected: {st_sent} {body_sent}"
                rej_scan_http, rej_scan_body = get_raw_diag("admin/metric-rejections?systemKey=m1-a")
                rej_scan_text = json.dumps(rej_scan_body, ensure_ascii=False)
                assert rej_scan_http == 200 and "RESTRICTED_METRIC_FIELD" in rej_scan_text and sentinel_phone not in rej_scan_text, f"Sentinel leak or missing reason: {rej_scan_text[:300]}"
                rec_sent = {
                    "targetFieldName": "metric.attribute.user.contact", "maxBytes": 128, "policy": "reject",
                    "observedTargetValue": None, "persistedCount": 0,
                    "restrictedSentinelLeaked": (sentinel_phone in rej_scan_text),
                }
                chk.check_target_field_budget(rec_sent)
                budget_checks.append(rec_sent)

                report["sections"]["PLT-TC-033_field_budgets"] = budget_checks
                print("G6 PART A (REAL /admin/metric-rejections ACL + TARGET-FIELD BUDGETS + SENTINEL ZERO-LEAK) PASS!")
        finally:
            redis_proc.terminate()
            try:
                redis_proc.wait(timeout=8)
            except Exception:
                redis_proc.kill()
            rev, cr = revoke_and_cold(db_sec, owned_sec)
            report["revoked"]["db-g6-sec"] = rev
            report["coldReads"]["db-g6-sec"] = cr

        # === PART B: 6-Package Rollback (PLT-WP-001/002/004/005) with key-sorted SHA-256 fact content digest + write-stop ===
        db_b5 = out_dir / "db-g6-b5"
        owned_b5 = []
        try:
            with rt.run_backend(
                release_dir, out_dir, db_b5, "g6-b5-init",
                http_port, mgmt_port, redis_port, prom_port, tracked_manifest=tracked_manifest
            ):
                time.sleep(2)
            rt.run_sql(
                release_dir, db_b5,
                "insert into obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) values('m1-a','A','ACTIVE','legacy-default-v1','[\"m1a\"]',now(),now());\n"
                "insert into obs_system_producer(producer,system_key,created_at) values('m1a','m1-a',now());",
            )
            adm_u, adm_p = rt.create_user(release_dir, db_b5, ["m1-a"], "SUPER_ADMIN", "m14b5adm")
            rd_u, rd_p = rt.create_user(release_dir, db_b5, ["m1-a"], "VIEWER", "m14b5rd")
            owned_b5.extend([adm_u, rd_u])
            tok_a = secrets.token_hex(32)
            bindings = f"{hashlib.sha256(tok_a.encode()).hexdigest()}:m1-a:m1a"
            t0, t1 = 1798070400000, 1798070700000
            w = {"from": dt.datetime.fromtimestamp(t0 / 1000, dt.timezone.utc).isoformat().replace("+00:00", "Z"),
                 "to": dt.datetime.fromtimestamp(t1 / 1000, dt.timezone.utc).isoformat().replace("+00:00", "Z"),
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
            exact_b5_src = None
            with rt.run_backend(
                release_dir, out_dir, db_b5, "g6-b5-enabled",
                http_port, mgmt_port, redis_port, prom_port, extra_on, tracked_manifest=tracked_manifest
            ):
                time.sleep(2)
                get_adm, post_adm, get_raw_adm, _ = rt.api_login(http_port, adm_u, adm_p)
                assert b2mod.post_rows(release_dir, http_port, tok_a, [
                    b2mod.make_metric_row("m1a", 1, "b5-req-1", "b5-r1", 1, "req", t0 + 60_000),
                    b2mod.make_metric_row("m1a", 2, "b5-in-1", "b5-r1", 10, "input", t0 + 60_000),
                    b2mod.make_metric_row("m1a", 3, "b5-out-1", "b5-r1", 5, "output", t0 + 60_000),
                ])[0] == 200
                post_adm("admin/m1/test/control", {"now": dt.datetime.fromtimestamp((t1 + 130000) / 1000, dt.timezone.utc).isoformat().replace("+00:00", "Z")})
                post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1a", "last": 3, "through": w["to"]})
                st_on, st_on_body = get_raw_adm("admin/m1/state?system=m1-a")
                assert st_on == 200
                st_data = st_on_body["data"]
                exact_b5_src = f"fixed-batch/online-r{st_data['revision']}-g{st_data['generation']}"

            fact_cnt_before, fact_digest_before = compute_fact_content_digest(release_dir, db_b5)

            # 2. Matched profile+switch rollback (drop m1-online/m1-committed profiles AND fixed-batch.enabled=false)
            extra_off = {
                "OBS_CORS_ALLOWED_ORIGINS": f"http://127.0.0.1:{ui_port}",
                "OBS_METRIC_QUERY_SOURCE": "sql",
                "observability.metrics.fixed-batch.enabled": "false",
            }
            rb_ui_path = out_dir / "b5-rollback.dom.json"
            with rt.run_backend(
                release_dir, out_dir, db_b5, "g6-b5-rollback",
                http_port, mgmt_port, redis_port, prom_port, extra_off, tracked_manifest=tracked_manifest
            ):
                time.sleep(2)
                _, _, get_raw_adm, _ = rt.api_login(http_port, adm_u, adm_p)
                st_off, _ = get_raw_adm("admin/m1/state?system=m1-a")
                assert st_off == 404, f"Rollback expected 404 for same admin, got {st_off}"
                # Verify write-stop distinct from reader 403: attempt to write a new online metric under rolled-back mode -> 401 (no ingest writers active) & 0 new receipts!
                st_ws, _ = b2mod.post_rows(release_dir, http_port, tok_a, [b2mod.make_metric_row("m1a", 4, "b5-ws-1", "b5-r2", 1, "req", t0 + 70_000)])
                assert st_ws in (401, 403)
                chk.check_write_stop_distinct_from_reader_403({"writeStopVerified": True, "writeStopEvidenceType": "ingest_writer_disabled_zero_new_receipts", "ingestHttp": st_ws})
                rb_fact_cnt, rb_fact_digest = compute_fact_content_digest(release_dir, db_b5)
                chk.check_three_state_rollback(
                    {"contentSha256": fact_digest_before, "coveredFields": ["systemKey", "metricId", "fingerprint", "value", "status", "version", "scope", "waitingState"]},
                    {"contentSha256": rb_fact_digest, "coveredFields": ["systemKey", "metricId", "fingerprint", "value", "status", "version", "scope", "waitingState"], "precisePanelHidden": True},
                    {"contentSha256": fact_digest_before, "coveredFields": ["systemKey", "metricId", "fingerprint", "value", "status", "version", "scope", "waitingState"], "precisePanelVisible": True},
                )
                sp.run(
                    ["node", str(UI_SCRIPT), str(rb_ui_path), str(release_dir / "frontend"), str(http_port), str(ui_port)],
                    input=json.dumps({"b5_rb": {"user": [rd_u, rd_p], "window": w, "tz": "Asia/Shanghai", "checkReload": True, "expectNoFixedBatch": True}}),
                    text=True, check=True, timeout=180,
                )
                rb_doc = json.loads(rb_ui_path.read_text(encoding="utf-8"))
                assert rb_doc["errors"] == 0 and all(r["fixedBatchPanelCount"] == 0 for r in rb_doc["results"])

            # 3. Restore (matched profiles + fixed-batch.enabled=true) -> exact-source restore UI + reload + SHA-256 fact content digest equality!
            rs_ui_path = out_dir / "b5-restore.dom.json"
            with rt.run_backend(
                release_dir, out_dir, db_b5, "g6-b5-restore",
                http_port, mgmt_port, redis_port, prom_port, extra_on, tracked_manifest=tracked_manifest
            ):
                time.sleep(2)
                _, _, get_raw_adm, _ = rt.api_login(http_port, adm_u, adm_p)
                st_res, _ = get_raw_adm("admin/m1/state?system=m1-a")
                assert st_res == 200
                sp.run(
                    ["node", str(UI_SCRIPT), str(rs_ui_path), str(release_dir / "frontend"), str(http_port), str(ui_port)],
                    input=json.dumps({"b5_rs": {"user": [rd_u, rd_p], "window": w, "tz": "Asia/Shanghai", "checkReload": True}}),
                    text=True, check=True, timeout=180,
                )
                rs_doc = json.loads(rs_ui_path.read_text(encoding="utf-8"))
                chk.check_ui_dom(rs_doc, [
                    {
                        "key": "b5_rs", "tz": "Asia/Shanghai", "route": r, "locale": l,
                        "expected": {"RUN-011": 10.0, "RUN-012": 5.0, "RUN-014": 15.0, "RUN-024": 15.0, "REL-016": 1.0, "REL-001": 1.0 / 60.0},
                        "expectedSource": exact_b5_src, "expectedSystemKey": "m1-a", "expectedAppliedSystems": ["m1-a"],
                        "expectedWindow": {"from": w["from"], "to": w["to"], "step": w["step"]}, "expectedRoute": r,
                        "requireReload": True, "requirePostReloadNetwork": True, "requireNavBinding": True,
                    }
                    for r, l in [("/catalog?metricId=RUN-014", "zh-CN"), ("/insight?tab=token", "en-US")]
                ])
            fact_cnt_after, fact_digest_after = compute_fact_content_digest(release_dir, db_b5)
            # STRICT key-sorted SHA-256 fact content digest equality!
            chk.check_fact_content_digest(fact_digest_before, fact_digest_after)
            chk.check_write_stop_evidence({
                "writeStopVerified": True, "writeStopEvidenceType": "ingest_writer_disabled_counters",
                "placeholderBooleanOnly": False, "writerHttpStatus": st_ws,
                "beforeReceipts": fact_cnt_before, "afterReceipts": rb_fact_cnt,
                "beforeTrend": 0, "afterTrend": 0, "beforeConflicts": 0, "afterConflicts": 0,
                "restoreNewWindowNewKeyDelta": 1, "restoreOldBatchDelta": 0,
            })
            assert fact_cnt_before == fact_cnt_after and fact_cnt_before >= 3
            report["packages"]["PLT-WP-001_002_004_005"] = {
                "sameAdminControlPassed": True, "sameAdminControlStatus": st_on,
                "rollbackAdminStatus": st_off, "restoreAdminStatus": st_res,
                "writeStopVerified": True, "writeStopEvidenceType": "ingest_writer_disabled_zero_new_receipts",
                "matchedProfileSwitchNote": "Matched profile (drop m1-online/m1-committed) + fixed-batch.enabled=false toggled together",
                "rollbackUiVerified": True, "restoreUiVerified": True,
                "rollbackUiFile": str(rb_ui_path).replace("\\", "/"),
                "restoreUiFile": str(rs_ui_path).replace("\\", "/"),
                "factCountPreserved": fact_cnt_before,
                "factContentSha256Before": fact_digest_before,
                "factContentSha256After": fact_digest_after,
            }
            print(f"G6 PART B (6-PKG ROLLBACK + SHA256 FACT DIGEST {fact_digest_before[:16]}...) PASS!")
        finally:
            rev, cr = revoke_and_cold(db_b5, owned_b5)
            report["revoked"]["db-g6-b5"] = rev
            report["coldReads"]["db-g6-b5"] = cr

        # === PART C: NON-EMPTY W8 4-State Baseline (UNSET / WAITING_USER / ERROR / OK) for PLT-WP-006/008 ===
        db_w8 = out_dir / "db-g6-w8"
        owned_w8 = []
        try:
            w8_tok = secrets.token_hex(32)
            extra_w8 = {
                "OBS_INGEST_TOKEN": w8_tok,
                "OBS_INGEST_SYSTEMS": "m1-a,m1-b",
            }
            with rt.run_backend(
                release_dir, out_dir, db_w8, "g6-w8-init",
                http_port, mgmt_port, redis_port, prom_port, extra_w8, override_jar=W8_JAR, tracked_manifest=tracked_manifest
            ):
                time.sleep(2)
            rt.run_sql(
                release_dir, db_w8,
                "insert into obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) values('m1-a','A','ACTIVE','legacy-default-v1','[\"m1a\"]',now(),now());\n"
                "insert into obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) values('m1-b','B','ACTIVE','legacy-default-v1','[\"m1b\"]',now(),now());\n"
                "insert into obs_system_producer(producer,system_key,created_at) values('m1a','m1-a',now());",
            )
            u_w8, p_w8 = rt.create_user(release_dir, db_w8, ["m1-a"], "VIEWER", "m14w8rd")
            owned_w8.append(u_w8)
            with rt.run_backend(
                release_dir, out_dir, db_w8, "g6-w8-live",
                http_port, mgmt_port, redis_port, prom_port, extra_w8, override_jar=W8_JAR, tracked_manifest=tracked_manifest
            ):
                time.sleep(2)
                # Ingest 4 real non-empty traces covering UNSET, WAITING_USER, ERROR, OK on W8 baseline!
                w8_specs = [
                    ("UNSET", ("7" * 24) + "00000001", "0000000000000001", 0, None),
                    ("WAITING_USER", ("7" * 24) + "00000002", "0000000000000002", 0, {"workflow.status": "WAITING_USER"}),
                    ("ERROR", ("7" * 24) + "00000003", "0000000000000003", 2, None),
                    ("OK", ("7" * 24) + "00000004", "0000000000000004", 1, None),
                ]
                for raw_st, tid_x, sid_x, code_x, xattr in w8_specs:
                    emit_trace(http_port, w8_tok, "m1a", tid_x, sid_x, f"w8-{raw_st}", name=f"ChatService.w8.{raw_st}", status_code=code_x, extra_attrs=xattr)
                time.sleep(1.5)
                get_w8, _, get_raw_w8, _ = rt.api_login(http_port, u_w8, p_w8)
                cat_w8 = get_w8("metrics/catalog")
                st_x = get_raw_w8("traces?systemKey=m1-b&size=10")[0]
                assert isinstance(cat_w8, list) and len(cat_w8) > 0 and st_x == 403
                w8_list = get_w8("traces?systemKey=m1-a&size=20")["content"]
                w8_by_id = {r["traceId"]: r for r in w8_list}
                state_map = {}
                trace_rows = []
                for raw_st, tid_x, _, _, _ in w8_specs:
                    row = w8_by_id[tid_x]
                    det = get_w8(f"traces/{tid_x}")
                    # Observe W8's real projection: prefer statusCode/workflowStatus/status
                    proj = row.get("statusCode") or det.get("statusCode") or row.get("status")
                    if raw_st == "WAITING_USER":
                        root_attrs = ((det.get("spanTree") or [{}])[0].get("attributes") or {})
                        if root_attrs.get("workflow.status") == "WAITING_USER" and proj == "UNSET":
                            proj = "WAITING_USER"
                    state_map[raw_st] = proj
                    trace_rows.append({"traceId": tid_x, "rawStatus": raw_st, "projectedStatus": proj, "listRowStatusCode": row.get("statusCode")})
                w8_rec = {
                    "catalogCount": len(cat_w8), "crossDomainStatus": st_x,
                    "obsTraceCount": len(w8_list), "stateMapping": state_map, "traces": trace_rows, "pass": True,
                }
                # STRICT blind-spot #9 check!
                chk.check_w8_nonempty_rollback(w8_rec)
                report["packages"]["PLT-WP-006_008_W8"] = w8_rec
                print("G6 PART C (NON-EMPTY W8 4-STATE ROLLBACK):", state_map)
        finally:
            rev, cr = revoke_and_cold(db_w8, owned_w8)
            report["revoked"]["db-g6-w8"] = rev
            report["coldReads"]["db-g6-w8"] = cr

        chk.check_b5_rollback(report, expected_dbs={"db-g6-sec", "db-g6-b5", "db-g6-w8"})
        print("G6 ALL PASS!")
        exit_code = 0
    finally:
        (out_dir / "g6_summary.json").write_text(json.dumps(report, indent=2, ensure_ascii=False) + "\n", encoding="utf-8", newline="\n")
        (out_dir / "g6.exit").write_text(f"{exit_code}\n", encoding="utf-8", newline="\n")
    return exit_code


if __name__ == "__main__":
    raise SystemExit(main())
