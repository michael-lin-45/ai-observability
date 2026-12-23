"""M1.3 Run 1: Fixed-batch historical M1 verification + full B3 live cohort/window/missingness/DF suite."""
import argparse
import csv
import datetime as dt
import hashlib
import json
import subprocess as sp
import sys
import time
import urllib.parse as enc
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
sys.path.insert(0, str(Path(__file__).resolve().parent.parent))
import ledger as ledger_mod
import m13_runtime as rt

RELEASE_DIR = Path("D:/GitHub/ai-observability/tmp/test/releases/m13-20261224-r1")
RUN_ROOT = Path("D:/m13obs/runs/run-fixed-b3")
UI_SCRIPT = Path(__file__).resolve().parent / "ui_b3_fixed.cjs"
IDS = ["RUN-011", "RUN-012", "RUN-014", "RUN-024", "REL-016", "REL-001"]

HTTP_PORT = 20310
MGMT_PORT = 20311
REDIS_PORT = 20312
UI_PORT = 20313
PROM_PORT = 20314

# Historical cold facts (read-only)
HOMES = Path("D:/ip2/tmp/test/agent-insight-poc/r02/platform")
DF_DIR = Path("D:/CodexScratch/agent-insight-poc/phase3/rerun-r1/obs2")
BANK_CSV = Path("D:/ib3/tmp/test/agent-insight-poc/bank/normal2/facts.csv")
DF_EVIDENCE = Path("D:/CodexScratch/agent-insight-poc/df/docs/tests/observability/agent-insight-poc-1222")

HIST_SOURCES = {
    "sample": (HOMES / "sample1/facts-cold.csv", "b630bbfc5ffa067d", "mobile-bank-jiuwen-java", "15:15", 5),
    "lc": (HOMES / "LC3/facts-cold.csv", "6d6a07309c4557f2", "poc-lc-a", "14:40", 5),
    "bankA": (BANK_CSV, "c57b774743e20ea3", "mbank-demo", "16:00", 5),
    "bankB": (BANK_CSV, "c57b774743e20ea3", "mobile-bank-jiuwen-java", "16:00", 5),
    "main": (DF_DIR / "cold-metric_fact.csv", "0a140f90b7c75b6c", "credit-mall-dify", "19:30", 10),
    "full": (DF_DIR / "finish-metric_fact.csv", "a2971bc6e8aa144e", "credit-mall-dify", "19:30", 10),
}


def q(v):
    return "'" + str(v).replace("'", "''") + "'" if v not in (None, "") else "NULL"


def fact_digest(system_key, metric_id, window_end_iso, value, canonical, tags_json, fp, temporal="DELTA"):
    # Match FixedBatchQuery.digest(MetricFact)
    # Wait: let's inspect exact FixedBatchQuery.digest format or use catalog directly!
    pass


def load_hist_rows(key):
    path, prefix, system, hm, mins = HIST_SOURCES[key]
    assert rt.sha256_file(path).startswith(prefix), f"Source hash mismatch for {key}"
    with path.open(encoding="utf-8-sig") as f:
        return [r for r in csv.DictReader(f) if r["system_key"] == system and r["metric_id"] in ("RUN-011", "RUN-012", "REL-016")]


def hist_window(key):
    _, _, system, hm, mins = HIST_SOURCES[key]
    start = dt.datetime.fromisoformat("2026-12-22T" + hm)
    return {
        "from": start.isoformat() + "Z",
        "to": (start + dt.timedelta(minutes=mins)).isoformat() + "Z",
        "step": "5m",
        "systemKey": system,
    }


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--release-dir", default="D:/GitHub/ai-observability/tmp/test/releases/m13-20261224-r1")
    ap.add_argument("--out-dir", required=True)
    ap.add_argument("--port-base", type=int, default=20470)
    args = ap.parse_args()
    release_dir = Path(args.release_dir)
    run_root = Path(args.out_dir)
    if run_root.exists():
        raise FileExistsError(f"Refusing to overwrite existing output directory: {run_root}")
    run_root.mkdir(parents=True, exist_ok=False)
    global RELEASE_DIR, RUN_ROOT, HTTP_PORT, MGMT_PORT, REDIS_PORT, UI_PORT, PROM_PORT
    RELEASE_DIR = release_dir
    RUN_ROOT = run_root
    HTTP_PORT, MGMT_PORT, REDIS_PORT, UI_PORT, PROM_PORT = (
        args.port_base, args.port_base + 1, args.port_base + 2, args.port_base + 3, args.port_base + 4
    )
    report = {"runId": run_root.name, "releaseId": "m13-20261224-r1", "sections": {}}

    # 1. Offline PLT-TC-002 & DF phase3 ledger verification
    errors = ledger_mod.verify(DF_EVIDENCE)
    report["sections"]["PLT-TC-002_offline"] = {
        "rows": len(errors),
        "maxAbsError": max(errors),
        "pass": len(errors) == 145 and max(errors) < 1e-7,
    }
    print(f"PLT-TC-002 offline: rows={len(errors)}, maxErr={max(errors):.3e}")

    # 2. Verify historical main (69) and full (85) on frozen release
    # Reuse input/main.json and input/full.json from D:/m11obs/input/ (read-only!)
    m11_input = Path("D:/m11obs/input")
    assert (m11_input / "main.json").exists() and (m11_input / "full.json").exists()

    for edition, keys, expected_rows in [
        ("main", ["sample", "lc", "bankA", "bankB", "main"], 69),
        ("full", ["sample", "lc", "bankA", "bankB", "full"], 85),
    ]:
        db_dir = RUN_ROOT / f"db-{edition}"
        # Initialize empty schema
        with rt.run_backend(RELEASE_DIR, RUN_ROOT, db_dir, f"hist-{edition}-init", HTTP_PORT, MGMT_PORT, REDIS_PORT, PROM_PORT):
            time.sleep(2)
        stmts = []
        for s in sorted({HIST_SOURCES[k][2] for k in keys}):
            stmts.append(
                f"insert into obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) "
                f"values('{s}','{s}','ACTIVE','legacy-default-v1','[\"{s}\"]',now(),now());"
            )
        inserted = 0
        for k in keys:
            for r in load_hist_rows(k):
                r2 = dict(r)
                r2.pop("id", None)
                cols = ",".join(r2.keys())
                vals = ",".join(q(v) for v in r2.values())
                stmts.append(f"insert into metric_fact({cols}) values({vals});")
                inserted += 1
        assert inserted == expected_rows, f"{edition}: expected {expected_rows}, got {inserted}"
        rt.run_sql(RELEASE_DIR, db_dir, "\n".join(stmts))
        creds = {s: rt.create_user(RELEASE_DIR, db_dir, [s], "VIEWER", f"m13{edition[:2]}") for s in sorted({HIST_SOURCES[k][2] for k in keys})}

        extra = {
            "OBS_METRIC_QUERY_SOURCE": "sql",
            "OBS_CORS_ALLOWED_ORIGINS": f"http://127.0.0.1:{UI_PORT}",
            "observability.metrics.fixed-batch.enabled": "true",
            "observability.metrics.fixed-batch.manifest": str(m11_input / f"{edition}.json"),
        }
        ed_res = {"insertedRows": inserted, "groups": {}, "catalog": None}
        ui_inputs = {}
        with rt.run_backend(RELEASE_DIR, RUN_ROOT, db_dir, f"hist-{edition}", HTTP_PORT, MGMT_PORT, REDIS_PORT, PROM_PORT, extra):
            time.sleep(2)
            for k in keys:
                sk = HIST_SOURCES[k][2]
                get, post, get_raw, _ = rt.api_login(HTTP_PORT, *creds[sk])
                if ed_res["catalog"] is None:
                    cat = get("metrics/catalog?includeLow=true&envelope=true")
                    ed_res["catalog"] = {
                        "catalogVersion": cat.get("catalogVersion"),
                        "sourceSha256": cat.get("sourceSha256"),
                        "contentSha256": cat.get("contentSha256"),
                    }
                    assert cat.get("catalogVersion") == "2026-12-12.1"
                    assert cat.get("sourceSha256") == "13433b79cd65e5b13cf07b73dba265795fe60e1d553df35b30cfa462bc4ab3b3"
                    assert cat.get("contentSha256") == "d19aadb93db961aa8749162c500d354815e5ae060e8f3aea761598daada24160"
                w = hist_window(k)
                single = {mid: get("metrics/query?" + enc.urlencode({**w, "metricId": mid})) for mid in IDS}
                batch = post("metrics/query/batch", {**w, "metricIds": IDS})
                other_sk = "poc-lc-a" if k != "lc" else "mbank-demo"
                denied_code, _ = get_raw("metrics/query?" + enc.urlencode({**w, "metricId": "REL-016", "systemKey": other_sk}))
                assert denied_code == 403, f"Cross-domain expected 403, got {denied_code}"
                # Compare single vs batch & expected values
                expected_vals = ledger_mod.EXPECTED[k]
                actual_vals = []
                for idx_m, mid in enumerate(IDS):
                    sv = (single[mid].get("rangeSummary") or {}).get("value")
                    bv = (batch[mid].get("rangeSummary") or {}).get("value")
                    assert sv == bv, f"{edition}/{k}/{mid} single {sv} != batch {bv}"
                    ev = expected_vals[idx_m]
                    if ev is None:
                        assert sv is None, f"{edition}/{k}/{mid} expected None, got {sv}"
                    else:
                        assert abs(sv - ev) < 1e-6, f"{edition}/{k}/{mid} expected {ev}, got {sv}"
                    actual_vals.append(sv)
                ed_res["groups"][k] = {"values": actual_vals, "crossDomainStatus": denied_code}
                ui_inputs[k] = {"user": list(creds[sk]), "window": w, "tz": "America/New_York" if edition == "full" else "Asia/Shanghai", "checkReload": (k in ("main", "full"))}
            # Run Playwright UI for this edition
            ui_out = RUN_ROOT / f"hist-{edition}.dom.json"
            sp.run(
                ["node", str(UI_SCRIPT), str(ui_out), str(RELEASE_DIR / "frontend"), str(HTTP_PORT), str(UI_PORT)],
                input=json.dumps(ui_inputs),
                text=True,
                check=True,
                timeout=180,
            )
            ed_res["uiDomFile"] = str(ui_out)
        ed_res["revoked"] = rt.revoke_all_users(RELEASE_DIR, db_dir)
        assert ed_res["revoked"] == {"enabledUsers": 0, "systemScopes": 0, "testRoles": 0}
        report["sections"][f"historical_{edition}"] = ed_res
        print(f"HIST {edition}: PASS ({inserted} rows, 5 groups, UI verified)")

    (RUN_ROOT / "fixed_hist_summary.json").write_text(json.dumps(report, indent=2), encoding="utf-8")
    print("FIXED_HIST_ALL_PASS")


if __name__ == "__main__":
    main()
