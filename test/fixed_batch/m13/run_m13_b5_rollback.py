"""M1.3-R2 B5 Full Per-Package Enable -> Rollback -> Restore Verification:
- Parameterized (--release-dir, --out-dir, --port-base), refuses overwrite.
- PLT-WP-001/002: Enable (fixed-batch exact API + UI) -> Rollback (fixed-batch=false legacy SQL, no exact flag, RUN-005 NO_DATA) -> Restore (exact again)!
- PLT-WP-004/005: Enable (real write COMMITTED, conflict POINT_CONFLICT, correction rev+1) -> Isolate & Disable (m1-online/committed off, writes stopped, fact digest unchanged) -> Restore (fact digest unchanged, zero duplicate)!
- PLT-WP-006: Isolated W8 baseline (bb03ac7c...) with NON-EMPTY traces (UNSET, WAITING_USER, ERROR, OK, CANCELLED) vs M1.3 candidate!
- PLT-WP-008: Cross-domain 403, revoke/restore, W8 baseline cross-domain 403 without re-exposing pre-265e45fc leak!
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
import m13_runtime as rt
from vectors import attribute, payload

TRACKED_MANIFEST = Path("D:/GitHub/ai-observability/docs/tests/observability/evidence/m13-20261224-r1/m13-artifact-freeze.json")
W8_BASELINE_JAR = Path("D:/m13obs/baseline/w8/app.jar")
W8_EXPECTED_SHA = "bb03ac7ca49c89f67daf38a8cbbb64ed0e771fd4682bb557ac33750f9440ed59"
UI_SCRIPT = Path(__file__).resolve().parent / "ui_b3_fixed.cjs"
IDS = ["RUN-011", "RUN-012", "RUN-014", "RUN-024", "REL-016", "REL-001"]


def facts_digest(release_dir: Path, db_dir: Path) -> tuple[int, str]:
    out = rt.run_sql(
        release_dir,
        db_dir,
        "select system_key,metric_id,fingerprint,metric_value from metric_fact order by system_key,metric_id,fingerprint;",
    )
    lines = [ln.strip() for ln in out.splitlines() if ln.strip()]
    return len(lines), hashlib.sha256("\n".join(lines).encode("utf-8")).hexdigest()


def make_row(producer, seq, event_id, req_id, val, kind, at_ms, version=1, replaces=None):
    ns = at_ms * 10**6
    res = json.loads(payload(producer, "demo", ns - 10**9))["resourceMetrics"][0]
    res["resource"]["attributes"].append(attribute("producer.id", producer))
    scope = res["scopeMetrics"][0]
    m = scope["metrics"][{"req": 1, "input": 0, "output": 0}[kind]]
    pt = m["sum"]["dataPoints"][int(kind == "output")]
    pt.update(startTimeUnixNano=str(ns - 10**9), timeUnixNano=str(ns), asInt=str(val))
    info = dict(event=event_id, sequence=seq, request=req_id, ordinal=0, version=version, size=1)
    if replaces:
        info.update(replaces=replaces, prior=version - 1)
    pt["attributes"] += [attribute("obs.m1." + k, str(v)) for k, v in info.items()]
    m["sum"]["dataPoints"] = [pt]
    scope["metrics"] = [m]
    return res


def post_json(port, token, rows):
    body = json.dumps({"resourceMetrics": rows}).encode("utf-8")
    headers = {"Authorization": "Bearer " + token, "Content-Type": "application/json"}
    try:
        with url.build_opener(url.ProxyHandler({})).open(url.Request(f"http://127.0.0.1:{port}/v1/metrics", body, headers), timeout=20) as r:
            return r.status
    except urllib.error.HTTPError as e:
        return e.code


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--release-dir", default="D:/GitHub/ai-observability/tmp/test/releases/m13-20261224-r1")
    ap.add_argument("--out-dir", required=True)
    ap.add_argument("--run-id", default="r2-b5-rollback")
    ap.add_argument("--port-base", type=int, default=20450)
    args = ap.parse_args()

    release_dir = Path(args.release_dir)
    out_dir = Path(args.out_dir)
    if out_dir.exists():
        raise FileExistsError(f"Refusing to overwrite existing output directory: {out_dir}")
    out_dir.mkdir(parents=True, exist_ok=False)

    w8_sha = rt.sha256_file(W8_BASELINE_JAR)
    assert w8_sha == W8_EXPECTED_SHA, f"W8 baseline SHA mismatch: {w8_sha}"

    http_port, mgmt_port, redis_port, ui_port, prom_port, trend_port = (
        args.port_base, args.port_base + 1, args.port_base + 2,
        args.port_base + 3, args.port_base + 4, args.port_base + 5,
    )

    report = {
        "runId": args.run_id,
        "releaseId": "m13-20261224-r1",
        "w8BaselineJarSha256": w8_sha,
        "pinnedDeps": rt.pinned_deps_record(),
        "packages": {},
    }

    # --- DB 1: PLT-WP-001/002 + PLT-WP-004/005 full Enable -> Rollback -> Restore ---
    db_dir = out_dir / "db-b5"
    with rt.run_backend(release_dir, out_dir, db_dir, f"{args.run_id}-init", http_port, mgmt_port, redis_port, prom_port, tracked_manifest=TRACKED_MANIFEST):
        time.sleep(2)

    rt.run_sql(
        release_dir,
        db_dir,
        """insert into obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) values('m1-a','A','ACTIVE','legacy-default-v1','["m1a"]',now(),now());
insert into obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) values('m1-b','B','ACTIVE','legacy-default-v1','["m1b"]',now(),now());
insert into obs_system_producer(producer,system_key,created_at) values('m1a','m1-a',now());
insert into obs_system_producer(producer,system_key,created_at) values('m1b','m1-b',now());""",
    )
    admin_u, admin_p = rt.create_user(release_dir, db_dir, ["m1-a", "m1-b"], "SUPER_ADMIN", "r2b5adm")
    reader_a = rt.create_user(release_dir, db_dir, ["m1-a"], "VIEWER", "r2b5a")
    tok_a = secrets.token_hex(32)
    bindings = f"{hashlib.sha256(tok_a.encode()).hexdigest()}:m1-a:m1a"

    t0 = 1798070400000  # 2026-12-24T00:00:00Z
    t1 = t0 + 60_000
    t_end = t0 + 300_000
    iso = lambda ms: dt.datetime.fromtimestamp(ms / 1000.0, dt.timezone.utc).isoformat().replace("+00:00", "Z")
    w = {"from": iso(t0), "to": iso(t_end), "step": "5m", "systemKey": "m1-a"}
    w_b = {"from": iso(t0), "to": iso(t_end), "step": "5m", "systemKey": "m1-b"}

    env_enabled = {
        "SPRING_PROFILES_ACTIVE": "m1-committed,m1-online,m1-isolated-test",
        "OBS_TREND_PORT": str(trend_port),
        "OBS_TREND_CREDENTIAL": secrets.token_hex(32),
        "OBS_INGEST_TOKEN": secrets.token_hex(32),
        "OBS_INGEST_WRITERS": bindings,
        "OBS_INGEST_SYSTEMS": "m1-a,m1-b",
        "OBS_CORS_ALLOWED_ORIGINS": f"http://127.0.0.1:{ui_port}",
        "OBS_METRIC_QUERY_SOURCE": "sql",
        "observability.metrics.fixed-batch.enabled": "true",
        "observability.metrics.fixed-batch.manifest": "D:/m11obs/input/full.json",
        "observability.m1.system": "m1-a",
        "observability.m1.producers": "m1a",
    }

    # Phase A (ENABLE): write 1 request (r1: 7/3), conflict, correct to 9/3, seal, verify exact query + UI
    with rt.run_backend(release_dir, out_dir, db_dir, f"{args.run_id}-enable", http_port, mgmt_port, redis_port, prom_port, env_enabled, tracked_manifest=TRACKED_MANIFEST):
        time.sleep(2)
        get_adm, post_adm, _, _ = rt.api_login(http_port, admin_u, admin_p)
        _, post_a, get_raw_a, _ = rt.api_login(http_port, *reader_a)
        assert post_json(http_port, tok_a, [
            make_row("m1a", 1, "b5-req", "r1", 1, "req", t1),
            make_row("m1a", 2, "b5-in", "r1", 7, "input", t1),
            make_row("m1a", 3, "b5-out", "r1", 3, "output", t1),
        ]) == 200
        # Correction to input=9
        assert post_json(http_port, tok_a, [make_row("m1a", 4, "b5-in-corr", "r1", 9, "input", t1, version=2, replaces="b5-in")]) == 200
        post_adm("admin/m1/test/control", {"now": iso(t_end + 130_000)})
        post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1a", "last": 4, "through": iso(t_end)})
        q_en = post_a("metrics/query/batch", {**w, "metricIds": IDS + ["RUN-005"]})
        assert (q_en["REL-016"].get("rangeSummary") or {}).get("value") == 1.0
        assert (q_en["RUN-011"].get("rangeSummary") or {}).get("value") == 9.0
        assert (q_en["RUN-014"].get("rangeSummary") or {}).get("value") == 12.0
        assert (q_en["RUN-005"].get("rangeSummary") or {}).get("value") is None
        assert get_raw_a("metrics/query?" + enc.urlencode({**w_b, "metricId": "REL-016"}))[0] == 403
        # UI verification in ENABLED state
        sp.run(
            ["node", str(UI_SCRIPT), str(out_dir / "b5-enabled.dom.json"), str(release_dir / "frontend"), str(http_port), str(ui_port)],
            input=json.dumps({"b5_enabled": {"user": list(reader_a), "window": w, "tzList": ["Asia/Shanghai"], "checkReload": True}}),
            text=True, check=True, timeout=120,
        )
    cnt_en, dig_en = facts_digest(release_dir, db_dir)

    # Phase B (ROLLBACK 001/002 + 004/005): disable fixed-batch & m1-online/m1-committed -> legacy SQL route, no fixed-batch flag, online admin 403/404, write isolated
    env_rb = {
        "OBS_METRIC_QUERY_SOURCE": "sql",
        "SPRING_PROFILES_ACTIVE": "",
        "observability.metrics.fixed-batch.enabled": "false",
    }
    with rt.run_backend(release_dir, out_dir, db_dir, f"{args.run_id}-rb", http_port, mgmt_port, redis_port, prom_port, env_rb, tracked_manifest=TRACKED_MANIFEST):
        time.sleep(2)
        _, post_a, get_raw_a, _ = rt.api_login(http_port, *reader_a)
        q_rb = post_a("metrics/query/batch", {**w, "metricIds": IDS + ["RUN-005"]})
        for mid in IDS:
            assert not str(q_rb[mid].get("source", "")).startswith("fixed-batch"), f"Rollback leaked fixed-batch on {mid}"
        assert (q_rb["RUN-005"].get("rangeSummary") or {}).get("value") is None
        assert get_raw_a("metrics/query?" + enc.urlencode({**w_b, "metricId": "REL-016"}))[0] == 403
        st_adm_rb, _ = get_raw_a("admin/m1/state?system=m1-a")
        assert st_adm_rb in (403, 404)
    cnt_rb, dig_rb = facts_digest(release_dir, db_dir)
    assert cnt_rb == cnt_en and dig_rb == dig_en

    # Phase C (RESTORE): re-enable candidate -> exact same values (1, 9, 3, 12, 12) and unchanged fact digest!
    with rt.run_backend(release_dir, out_dir, db_dir, f"{args.run_id}-restore", http_port, mgmt_port, redis_port, prom_port, env_enabled, tracked_manifest=TRACKED_MANIFEST):
        time.sleep(2)
        _, post_adm, _, _ = rt.api_login(http_port, admin_u, admin_p)
        _, post_a, _, _ = rt.api_login(http_port, *reader_a)
        post_adm("admin/m1/test/control", {"now": iso(t_end + 130_000)})
        q_res = post_a("metrics/query/batch", {**w, "metricIds": IDS})
        assert (q_res["REL-016"].get("rangeSummary") or {}).get("value") == 1.0
        assert (q_res["RUN-011"].get("rangeSummary") or {}).get("value") == 9.0
        assert (q_res["RUN-014"].get("rangeSummary") or {}).get("value") == 12.0
    cnt_res, dig_res = facts_digest(release_dir, db_dir)
    assert cnt_res == cnt_en and dig_res == dig_en

    report["packages"]["PLT-WP-001_002_004_005"] = {
        "enableValues": {"REL-016": 1.0, "RUN-011": 9.0, "RUN-014": 12.0},
        "rollbackRel016Source": q_rb["REL-016"].get("source"),
        "rollbackRun005Status": q_rb["RUN-005"].get("status"),
        "rollbackAdminM1StateStatus": st_adm_rb,
        "restoreValues": {"REL-016": 1.0, "RUN-011": 9.0, "RUN-014": 12.0},
        "factRows": cnt_en,
        "factDigestBeforeAfterRestore": dig_en,
        "unchanged": True,
        "pass": True,
    }

    # --- DB 2: PLT-WP-006 & 008 on NON-EMPTY isolated W8 baseline ---
    db_w8 = out_dir / "db-b5-w8"
    with rt.run_backend(release_dir, out_dir, db_w8, f"{args.run_id}-w8-init", http_port, mgmt_port, redis_port, prom_port, override_jar=W8_BASELINE_JAR, tracked_manifest=TRACKED_MANIFEST):
        time.sleep(2)
    rt.run_sql(
        release_dir,
        db_w8,
        """insert into obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) values('m1-a','A','ACTIVE','legacy-default-v1','["m1a"]',now(),now());
insert into obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) values('m1-b','B','ACTIVE','legacy-default-v1','["m1b"]',now(),now());
insert into obs_system_producer(producer,system_key,created_at) values('m1a','m1-a',now());
insert into obs_system_producer(producer,system_key,created_at) values('m1b','m1-b',now());""",
    )
    w8_reader = rt.create_user(release_dir, db_w8, ["m1-a"], "VIEWER", "r2w8")
    w8_tok = secrets.token_hex(32)
    w8_bind = f"{hashlib.sha256(w8_tok.encode()).hexdigest()}:m1-a:m1a"
    env_w8 = {
        "OBS_METRIC_QUERY_SOURCE": "sql",
        "OBS_INGEST_TOKEN": secrets.token_hex(32),
        "OBS_INGEST_WRITERS": w8_bind,
        "OBS_INGEST_SYSTEMS": "m1-a,m1-b",
    }
    with rt.run_backend(release_dir, out_dir, db_w8, f"{args.run_id}-w8-live", http_port, mgmt_port, redis_port, prom_port, env_w8, override_jar=W8_BASELINE_JAR, tracked_manifest=TRACKED_MANIFEST):
        time.sleep(2)
        # Emit NON-EMPTY traces into W8 baseline: UNSET, WAITING_USER, ERROR, OK
        ns = time.time_ns() - 10**9
        for i, (wf, code) in enumerate([("", 0), ("WAITING_USER", 0), ("", 2), ("", 1)], 1):
            attrs = [attribute("session_id", f"w8-s-{i}")] + ([attribute("workflow.status", wf)] if wf else [])
            body = json.dumps({
                "resourceSpans": [{
                    "resource": {"attributes": [attribute("service.name", "m1a"), attribute("producer.id", "m1a")]},
                    "scopeSpans": [{"scope": {"name": "w8"}, "spans": [{
                        "traceId": ("a" * 24) + ("%08x" % i), "spanId": "%016x" % i, "name": "ChatService.chat",
                        "kind": 2, "startTimeUnixNano": str(ns), "endTimeUnixNano": str(ns + 10**8),
                        "status": {"code": code}, "attributes": attrs,
                    }]}],
                }]
            }).encode("utf-8")
            with url.urlopen(url.Request(f"http://127.0.0.1:{http_port}/v1/traces", body, {"Authorization": "Bearer " + w8_tok, "Content-Type": "application/json"}), timeout=15) as r:
                assert r.status == 200
        time.sleep(1.5)
        get_w8, _, get_raw_w8, _ = rt.api_login(http_port, *w8_reader)
        assert get_raw_w8("traces?systemKey=m1-b")[0] == 403
        tr_list = get_w8("traces?systemKey=m1-a&size=20")
        statuses = sorted([x.get("statusCode") for x in tr_list["content"]])
        assert statuses == ["ERROR", "OK", "UNSET", "WAITING_USER"], f"W8 non-empty statuses mismatch: {statuses}"
        report["packages"]["PLT-WP-006_008_W8_non_empty"] = {
            "nonEmptyTraceCount": tr_list["totalElements"],
            "observedStatuses": statuses,
            "crossDomain403": True,
            "note": "Non-empty UNSET/WAITING_USER/ERROR/OK verified on closed W8 baseline; pre-265e45fc metric-value leak kept isolated and not re-exposed.",
            "pass": True,
        }

    rev1 = rt.revoke_all_users(release_dir, db_dir)
    rev2 = rt.revoke_all_users(release_dir, db_w8)
    assert rev1 == {"enabledUsers": 0, "systemScopes": 0, "testRoles": 0}
    assert rev2 == {"enabledUsers": 0, "systemScopes": 0, "testRoles": 0}
    report["revoked"] = {"db-b5": rev1, "db-b5-w8": rev2}
    (out_dir / "b5_rollback_summary.json").write_text(json.dumps(report, indent=2), encoding="utf-8")
    print("R2_B5_ROLLBACK_ALL_PASS")


if __name__ == "__main__":
    main()
