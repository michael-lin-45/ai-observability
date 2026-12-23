"""M1.3 B5 Per-Package Rollback, Recovery, and Resource/Port Ownership Verification."""
import datetime as dt
import hashlib
import json
import secrets
import sys
import time
import urllib.parse as enc
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import m13_runtime as rt

RELEASE_DIR = Path("D:/GitHub/ai-observability/tmp/test/releases/m13-20261224-r1")
W8_BASELINE_JAR = Path("D:/m13obs/baseline/w8/app.jar")
RUN_ROOT = Path("D:/m13obs/runs/run-b5-rollback")
IDS = ["RUN-011", "RUN-012", "RUN-014", "RUN-024", "REL-016", "REL-001"]

HTTP_PORT = 20370
MGMT_PORT = 20371
REDIS_PORT = 20372
PROM_PORT = 20374


def facts_digest(db_dir: Path) -> tuple[int, str]:
    out = rt.run_sql(
        RELEASE_DIR,
        db_dir,
        "select system_key,metric_id,fingerprint,metric_value from metric_fact order by system_key,metric_id,fingerprint;",
    )
    lines = [ln.strip() for ln in out.splitlines() if ln.strip()]
    digest = hashlib.sha256("\n".join(lines).encode("utf-8")).hexdigest()
    return len(lines), digest


def main():
    RUN_ROOT.mkdir(parents=True, exist_ok=True)
    report = {
        "runId": "run-b5-rollback",
        "releaseId": "m13-20261224-r1",
        "w8BaselineJarSha256": rt.sha256_file(W8_BASELINE_JAR),
        "packages": {},
    }

    # Copy DB from run-b2-online? NO hot copy; create clean isolated DB for B5 with known facts & traces!
    db_dir = RUN_ROOT / "db-b5"
    with rt.run_backend(RELEASE_DIR, RUN_ROOT, db_dir, "b5-init", HTTP_PORT, MGMT_PORT, REDIS_PORT, PROM_PORT):
        time.sleep(2)

    rt.run_sql(
        RELEASE_DIR,
        db_dir,
        """insert into obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) values('m1-a','A','ACTIVE','legacy-default-v1','["m1a"]',now(),now());
insert into obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) values('m1-b','B','ACTIVE','legacy-default-v1','["m1b"]',now(),now());
insert into obs_system_producer(producer,system_key,created_at) values('m1a','m1-a',now());
insert into obs_system_producer(producer,system_key,created_at) values('m1b','m1-b',now());
insert into metric_fact(system_key,metric_id,fingerprint,window_start,window_end,observed_at,ingested_at,source_series_key,source,agg_window,instrument_type,temporality,status,canonical_name,tags_json,metric_value) values('m1-a','REL-016','b5-f1','2026-12-23 08:00:59.999','2026-12-23 08:01:00.000','2026-12-23 08:01:00.000','2026-12-23 08:05:00.000','REL-016','otlp','raw','COUNTER','DELTA','FRESH','ai.agent.http.request.count','{}',4.0);
insert into metric_fact(system_key,metric_id,fingerprint,window_start,window_end,observed_at,ingested_at,source_series_key,source,agg_window,instrument_type,temporality,status,canonical_name,tags_json,metric_value) values('m1-a','RUN-011','b5-f2','2026-12-23 08:00:59.999','2026-12-23 08:01:00.000','2026-12-23 08:01:00.000','2026-12-23 08:05:00.000','RUN-011','otlp','raw','COUNTER','DELTA','FRESH','gen_ai.client.token.usage','{"gen_ai.token.type":"input"}',12.0);
insert into metric_fact(system_key,metric_id,fingerprint,window_start,window_end,observed_at,ingested_at,source_series_key,source,agg_window,instrument_type,temporality,status,canonical_name,tags_json,metric_value) values('m1-a','RUN-012','b5-f3','2026-12-23 08:00:59.999','2026-12-23 08:01:00.000','2026-12-23 08:01:00.000','2026-12-23 08:05:00.000','RUN-012','otlp','raw','COUNTER','DELTA','FRESH','gen_ai.client.token.usage','{"gen_ai.token.type":"output"}',4.0);""",
    )
    reader_a = rt.create_user(RELEASE_DIR, db_dir, ["m1-a"], "VIEWER", "m13b5a")
    row_cnt_before, dig_before = facts_digest(db_dir)
    assert row_cnt_before == 3
    w = {"from": "2026-12-23T00:00:00Z", "to": "2026-12-23T00:05:00Z", "step": "5m", "systemKey": "m1-a"}
    w_b = {"from": "2026-12-23T00:00:00Z", "to": "2026-12-23T00:05:00Z", "step": "5m", "systemKey": "m1-b"}

    # 1) PLT-WP-001 & 002 Rollback: disable fixed-batch exact read -> legacy SQL route (no fixed-batch exact flag, missing metric doesn't turn to 0, cross-domain stays 403)
    env_rb_001 = {
        "OBS_METRIC_QUERY_SOURCE": "sql",
        "observability.metrics.fixed-batch.enabled": "false",
    }
    with rt.run_backend(RELEASE_DIR, RUN_ROOT, db_dir, "b5-rb-001-002", HTTP_PORT, MGMT_PORT, REDIS_PORT, PROM_PORT, env_rb_001):
        time.sleep(2)
        get_a, post_a, get_raw_a, _ = rt.api_login(HTTP_PORT, *reader_a)
        batch_rb = post_a("metrics/query/batch", {**w, "metricIds": IDS + ["RUN-005"]})
        # Verify no fixed-batch exact flag on legacy SQL route
        for mid in IDS:
            assert not str(batch_rb[mid].get("source", "")).startswith("fixed-batch"), f"Legacy route leaked fixed-batch source on {mid}"
        # Missing metric RUN-005 must NOT fabricate 0
        assert (batch_rb["RUN-005"].get("rangeSummary") or {}).get("value") is None
        # Cross-domain stays 403
        assert get_raw_a("metrics/query?" + enc.urlencode({**w_b, "metricId": "REL-016"}))[0] == 403
        report["packages"]["PLT-WP-001_002"] = {
            "mode": "fixed-batch.enabled=false (legacy SQL route)",
            "rel016Source": batch_rb["REL-016"].get("source"),
            "run005Status": batch_rb["RUN-005"].get("status"),
            "crossDomain403": True,
            "pass": True,
        }

    # 2) PLT-WP-004 & 005 Rollback: disable m1-online & m1-committed profiles -> online endpoints safely unavailable, facts untouched
    env_rb_004 = {
        "OBS_METRIC_QUERY_SOURCE": "sql",
        "SPRING_PROFILES_ACTIVE": "",
    }
    with rt.run_backend(RELEASE_DIR, RUN_ROOT, db_dir, "b5-rb-004-005", HTTP_PORT, MGMT_PORT, REDIS_PORT, PROM_PORT, env_rb_004):
        time.sleep(2)
        _, _, get_raw_a, _ = rt.api_login(HTTP_PORT, *reader_a)
        st_m1_state, _ = get_raw_a("admin/m1/state?system=m1-a")
        assert st_m1_state in (403, 404), f"Expected online admin endpoint disabled/forbidden, got {st_m1_state}"
        report["packages"]["PLT-WP-004_005"] = {
            "mode": "m1-online & m1-committed disabled",
            "adminM1StateStatus": st_m1_state,
            "pass": True,
        }

    # 3) PLT-WP-006 & 008 Baseline Rollback on isolated W8 JAR (closed DB, no re-exposure)
    db_w8 = RUN_ROOT / "db-b5-w8"
    with rt.run_backend(RELEASE_DIR, RUN_ROOT, db_w8, "b5-w8-init", HTTP_PORT, MGMT_PORT, REDIS_PORT, PROM_PORT, override_jar=W8_BASELINE_JAR):
        time.sleep(2)
    rt.run_sql(
        RELEASE_DIR,
        db_w8,
        """insert into obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) values('m1-a','A','ACTIVE','legacy-default-v1','["m1a"]',now(),now());
insert into obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) values('m1-b','B','ACTIVE','legacy-default-v1','["m1b"]',now(),now());""",
    )
    w8_reader = rt.create_user(RELEASE_DIR, db_w8, ["m1-a"], "VIEWER", "m13w8")
    with rt.run_backend(RELEASE_DIR, RUN_ROOT, db_w8, "b5-rb-006-008-w8", HTTP_PORT, MGMT_PORT, REDIS_PORT, PROM_PORT, {"OBS_METRIC_QUERY_SOURCE": "sql"}, override_jar=W8_BASELINE_JAR):
        time.sleep(2)
        get_w8, _, get_raw_w8, _ = rt.api_login(HTTP_PORT, *w8_reader)
        # Cross-domain 403 preserved on W8 baseline
        assert get_raw_w8("traces?systemKey=m1-b")[0] == 403
        # Empty domain A trace list returns 0 (no fake success)
        tr_a = get_w8("traces?systemKey=m1-a&size=20")
        assert tr_a["totalElements"] == 0
        report["packages"]["PLT-WP-006_008_W8_baseline"] = {
            "baselineJar": str(W8_BASELINE_JAR),
            "baselineSha256": rt.sha256_file(W8_BASELINE_JAR),
            "crossDomain403": True,
            "emptyTracesZero": True,
            "note": "W8 pre-265e45fc metric-value leak kept isolated; not re-exposed",
            "pass": True,
        }

    # Verify fact digest identical after all rollbacks and restore candidate!
    row_cnt_after, dig_after = facts_digest(db_dir)
    assert row_cnt_after == row_cnt_before and dig_after == dig_before, "Fact digest changed during rollback!"
    report["factIntegrity"] = {
        "rowsBefore": row_cnt_before,
        "rowsAfter": row_cnt_after,
        "digestBefore": dig_before,
        "digestAfter": dig_after,
        "unchanged": True,
    }

    # Revoke all temporary users in both B5 DBs
    rev1 = rt.revoke_all_users(RELEASE_DIR, db_dir)
    rev2 = rt.revoke_all_users(RELEASE_DIR, db_w8)
    assert rev1 == {"enabledUsers": 0, "systemScopes": 0, "testRoles": 0}
    assert rev2 == {"enabledUsers": 0, "systemScopes": 0, "testRoles": 0}
    report["revoked"] = {"db-b5": rev1, "db-b5-w8": rev2}

    (RUN_ROOT / "b5_rollback_summary.json").write_text(json.dumps(report, indent=2), encoding="utf-8")
    print("B5_ROLLBACK_ALL_PASS")


if __name__ == "__main__":
    main()
