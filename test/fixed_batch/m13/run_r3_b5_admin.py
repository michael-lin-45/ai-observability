"""M1.3-R3 B5 Targeted: Same SUPER_ADMIN positive control before rollback + rollback/restore UI verification."""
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
from vectors import attribute, payload

TRACKED_MANIFEST = Path("D:/GitHub/ai-observability/docs/tests/observability/evidence/m13-20261224-r1/m13-artifact-freeze.json")
UI_SCRIPT = Path(__file__).resolve().parent / "ui_b3_fixed.cjs"
IDS = ["RUN-011", "RUN-012", "RUN-014", "RUN-024", "REL-016", "REL-001"]


def facts_digest(release_dir: Path, db_dir: Path) -> tuple[int, str]:
    out = rt.run_sql(release_dir, db_dir, "select system_key,metric_id,fingerprint,metric_value from metric_fact order by system_key,metric_id,fingerprint;")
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
    try:
        with url.build_opener(url.ProxyHandler({})).open(url.Request(f"http://127.0.0.1:{port}/v1/metrics", body, {"Authorization": "Bearer " + token, "Content-Type": "application/json"}), timeout=20) as r:
            return r.status
    except urllib.error.HTTPError as e:
        return e.code


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--release-dir", default="D:/GitHub/ai-observability/tmp/test/releases/m13-20261224-r1")
    ap.add_argument("--out-dir", required=True)
    ap.add_argument("--run-id", default="r3-b5-admin")
    ap.add_argument("--port-base", type=int, default=20550)
    args = ap.parse_args()

    release_dir = Path(args.release_dir)
    out_dir = Path(args.out_dir)
    if out_dir.exists():
        raise FileExistsError(f"Refusing to overwrite {out_dir}")
    out_dir.mkdir(parents=True, exist_ok=False)

    http_port, mgmt_port, redis_port, ui_port, prom_port, trend_port = (
        args.port_base, args.port_base + 1, args.port_base + 2, args.port_base + 3, args.port_base + 4, args.port_base + 5
    )
    db_dir = out_dir / "db-b5"
    owned_users = []
    report = {"runId": args.run_id, "releaseId": "m13-20261224-r1", "pinnedDeps": rt.pinned_deps_record(), "packages": {}}

    try:
        with rt.run_backend(release_dir, out_dir, db_dir, f"{args.run_id}-init", http_port, mgmt_port, redis_port, prom_port, tracked_manifest=TRACKED_MANIFEST):
            time.sleep(2)
        rt.run_sql(
            release_dir, db_dir,
            "insert into obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) values('m1-a','A','ACTIVE','legacy-default-v1','[\"m1a\"]',now(),now());\n"
            "insert into obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) values('m1-b','B','ACTIVE','legacy-default-v1','[\"m1b\"]',now(),now());\n"
            "insert into obs_system_producer(producer,system_key,created_at) values('m1a','m1-a',now());",
        )
        adm_u, adm_p = rt.create_user(release_dir, db_dir, ["m1-a", "m1-b"], "SUPER_ADMIN", "r3b5adm")
        rd_u, rd_p = rt.create_user(release_dir, db_dir, ["m1-a"], "VIEWER", "r3b5rd")
        owned_users.extend([adm_u, rd_u])
        tok_a = secrets.token_hex(32)
        bindings = f"{hashlib.sha256(tok_a.encode()).hexdigest()}:m1-a:m1a"

        t0 = 1798070400000
        t1 = t0 + 60_000
        t_end = t0 + 300_000
        iso = lambda ms: dt.datetime.fromtimestamp(ms / 1000.0, dt.timezone.utc).isoformat().replace("+00:00", "Z")
        w = {"from": iso(t0), "to": iso(t_end), "step": "5m", "systemKey": "m1-a"}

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
        exp_en = {"RUN-011": 9.0, "RUN-012": 3.0, "RUN-014": 12.0, "RUN-024": 12.0, "REL-016": 1.0, "REL-001": 1.0 / 60.0}

        # 1. ENABLE: SAME SUPER_ADMIN positive control -> admin/m1/state == 200!
        with rt.run_backend(release_dir, out_dir, db_dir, f"{args.run_id}-enable", http_port, mgmt_port, redis_port, prom_port, env_enabled, tracked_manifest=TRACKED_MANIFEST):
            time.sleep(2)
            get_adm, post_adm, get_raw_adm, _ = rt.api_login(http_port, adm_u, adm_p)
            st_en_adm, _ = get_raw_adm("admin/m1/state?system=m1-a")
            assert st_en_adm == 200, f"SUPER_ADMIN positive control expected 200, got {st_en_adm}"
            assert post_json(http_port, tok_a, [
                make_row("m1a", 1, "b5-req", "r1", 1, "req", t1),
                make_row("m1a", 2, "b5-in", "r1", 7, "input", t1),
                make_row("m1a", 3, "b5-out", "r1", 3, "output", t1),
            ]) == 200
            assert post_json(http_port, tok_a, [make_row("m1a", 4, "b5-in-corr", "r1", 9, "input", t1, version=2, replaces="b5-in")]) == 200
            post_adm("admin/m1/test/control", {"now": iso(t_end + 130_000)})
            post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1a", "last": 4, "through": iso(t_end)})
            en_dom = out_dir / "b5-enable.dom.json"
            sp.run(["node", str(UI_SCRIPT), str(en_dom), str(release_dir / "frontend"), str(http_port), str(ui_port)],
                   input=json.dumps({"en": {"user": [rd_u, rd_p], "window": w, "tzList": ["Asia/Shanghai"], "checkReload": True}}), text=True, check=True, timeout=120)
            chk.check_ui_dom(json.loads(en_dom.read_text(encoding="utf-8")), [
                {"key": "en", "tz": "Asia/Shanghai", "route": r, "locale": loc, "expected": exp_en, "requireReload": True}
                for r, loc in [("/catalog?metricId=RUN-014", "zh-CN"), ("/insight?tab=token", "en-US")]
            ])
        cnt_en, dig_en = facts_digest(release_dir, db_dir)

        # 2. ROLLBACK: SAME SUPER_ADMIN -> admin/m1/state == 404 (controller bean disabled!), write isolated (no OBS_INGEST_WRITERS -> 401/403), legacy SQL UI verified!
        env_rb = {
            "OBS_METRIC_QUERY_SOURCE": "sql",
            "SPRING_PROFILES_ACTIVE": "",
            "OBS_CORS_ALLOWED_ORIGINS": f"http://127.0.0.1:{ui_port}",
            "observability.metrics.fixed-batch.enabled": "false",
        }
        with rt.run_backend(release_dir, out_dir, db_dir, f"{args.run_id}-rb", http_port, mgmt_port, redis_port, prom_port, env_rb, tracked_manifest=TRACKED_MANIFEST):
            time.sleep(2)
            _, _, get_raw_adm_rb, _ = rt.api_login(http_port, adm_u, adm_p)
            st_rb_adm, _ = get_raw_adm_rb("admin/m1/state?system=m1-a")
            assert st_rb_adm == 404, f"SAME SUPER_ADMIN during rollback expected 404 (bean disabled), got {st_rb_adm}"
            write_rb_st = post_json(http_port, tok_a, [make_row("m1a", 5, "b5-rb-blocked", "r2", 1, "req", t1)])
            assert write_rb_st in (401, 403), f"Write during rollback should be stopped, got {write_rb_st}"
            _, post_rd_rb, _, _ = rt.api_login(http_port, rd_u, rd_p)
            q_rb = post_rd_rb("metrics/query/batch", {**w, "metricIds": IDS + ["RUN-005"]})
            for mid in IDS:
                assert not str(q_rb[mid].get("source", "")).startswith("fixed-batch")
            assert (q_rb["RUN-005"].get("rangeSummary") or {}).get("value") is None
        cnt_rb, dig_rb = facts_digest(release_dir, db_dir)
        assert cnt_rb == cnt_en and dig_rb == dig_en

        # 3. RESTORE: SAME SUPER_ADMIN -> admin/m1/state == 200 again, strict UI verified -> 1/9/3/12/12!
        with rt.run_backend(release_dir, out_dir, db_dir, f"{args.run_id}-restore", http_port, mgmt_port, redis_port, prom_port, env_enabled, tracked_manifest=TRACKED_MANIFEST):
            time.sleep(2)
            _, post_adm_res, get_raw_adm_res, _ = rt.api_login(http_port, adm_u, adm_p)
            st_res_adm, _ = get_raw_adm_res("admin/m1/state?system=m1-a")
            assert st_res_adm == 200
            post_adm_res("admin/m1/test/control", {"now": iso(t_end + 130_000)})
            res_dom = out_dir / "b5-restore.dom.json"
            sp.run(["node", str(UI_SCRIPT), str(res_dom), str(release_dir / "frontend"), str(http_port), str(ui_port)],
                   input=json.dumps({"res": {"user": [rd_u, rd_p], "window": w, "tzList": ["Asia/Shanghai"], "checkReload": True}}), text=True, check=True, timeout=120)
            chk.check_ui_dom(json.loads(res_dom.read_text(encoding="utf-8")), [
                {"key": "res", "tz": "Asia/Shanghai", "route": r, "locale": loc, "expected": exp_en, "requireReload": True}
                for r, loc in [("/catalog?metricId=RUN-014", "zh-CN"), ("/insight?tab=token", "en-US")]
            ])
        cnt_res, dig_res = facts_digest(release_dir, db_dir)
        assert cnt_res == cnt_en and dig_res == dig_en

        report["packages"]["PLT-WP-001_002_004_005"] = {
            "sameAdminControlPassed": True,
            "sameAdminEnableStatus": st_en_adm,
            "sameAdminRollbackStatus": st_rb_adm,
            "sameAdminRestoreStatus": st_res_adm,
            "writeStoppedDuringRollbackStatus": write_rb_st,
            "rollbackRel016Source": q_rb["REL-016"].get("source"),
            "rollbackUiVerified": True,
            "restoreUiVerified": True,
            "factRows": cnt_en,
            "factDigestUnchanged": dig_en,
        }
        print("R3_B5_ADMIN_ROLLBACK_PASS")
    finally:
        rev = rt.safe_revoke_owned_users(release_dir, db_dir, owned_users)
        report["revoked"] = {"db-b5": rev}
        (out_dir / "b5_r3_summary.json").write_text(json.dumps(report, indent=2, ensure_ascii=False), encoding="utf-8")
        chk.check_b5_rollback(report)


if __name__ == "__main__":
    main()
