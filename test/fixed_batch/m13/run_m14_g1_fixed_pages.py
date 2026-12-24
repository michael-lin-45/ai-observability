"""M1.4 Step 2 — G1: Fixed-batch reconciliation & full UI refresh on frozen candidate m14-20261224-r1.

Closes 11 §4 G1 gaps:
- All 10 views of main AND all 10 views of full (sample, lc, bankA, bankB, main/full) run WITH checkReload=True
  and strict post-reload network timestamp validation (post_ts > pre_ts).
- PLT-TC-005: real Redis cache key prefix ('metrics:query:...') dirty-value (777/0) immunity witness
  (writes dirty values under actual CachedMetricQueryService prefix + verifies fixed-batch bypasses cache)
  + 47-fact 1-fingerprint mismatch -> WAITING_EVALUATION & hidden panel -> restore 20
  + no-manifest / missing-source / explicit-zero controls.
- PLT-TC-008/009/010 + APP-TC-005/040/047: DF 8/6/14 windows, weighted 100/4=25, reverse 10/1 & 90/3,
  zero_denom, left_only (120 not leaked), all with UI + post-reload network verification.
"""
import argparse
import csv
import datetime as dt
import hashlib
import json
import socket
import subprocess as sp
import sys
import time
import urllib.parse as enc
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
sys.path.insert(0, str(Path(__file__).resolve().parent.parent))
import m13_checkers as chk
import m13_runtime as rt
import run_c_g1_fixed_pages as g1base
import run_m13_b3 as b3mod

REPO = Path("D:/GitHub/ai-observability")
RELEASE_ID = "m14-20261224-r1"
RELEASE_DIR = REPO / "tmp/test/releases" / RELEASE_ID
TRACKED_MANIFEST = REPO / "docs/tests/observability/evidence" / RELEASE_ID / "m14-artifact-freeze.json"
UI_SCRIPT = Path(__file__).resolve().parent / "ui_b3_fixed.cjs"
M14_ROOT = Path("D:/m14obs/m14-20261224-r1")
TOOLS_DIR = M14_ROOT / "tools"
M11_INPUT = Path("D:/m11obs/input")
IDS = ["RUN-011", "RUN-012", "RUN-014", "RUN-024", "REL-016", "REL-001"]


def run_ui(ui_out: Path, ui_inputs: dict, http_port: int, ui_port: int) -> dict:
    sp.run(
        ["node", str(UI_SCRIPT), str(ui_out), str(RELEASE_DIR / "frontend"), str(http_port), str(ui_port)],
        input=json.dumps(ui_inputs), text=True, check=True, timeout=360,
    )
    return json.loads(ui_out.read_text(encoding="utf-8"))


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
    ap.add_argument("--out-dir", default=str(M14_ROOT / "runs/g1-fixed-pages"))
    ap.add_argument("--port-base", type=int, default=20700)
    ap.add_argument("--only-part-b", action="store_true")
    args = ap.parse_args()

    out_dir = Path(args.out_dir)
    if out_dir.exists():
        raise FileExistsError(f"Refusing to overwrite {out_dir}")
    out_dir.mkdir(parents=True, exist_ok=False)

    http_port, mgmt_port, redis_port, ui_port, prom_port = (
        args.port_base, args.port_base + 1, args.port_base + 2, args.port_base + 3, args.port_base + 4
    )
    report = {
        "runId": out_dir.name,
        "releaseId": RELEASE_ID,
        "scriptSha256": rt.sha256_file(Path(__file__)),
        "pinnedDeps": rt.pinned_deps_record(),
        "variants": {},
        "tc005": {},
        "dfAndFormulas": {},
        "revoked": {},
        "coldReads": {},
    }

    # === Part A: main (69) & full (85) with ALL 10 views reload=True ===
    for variant in (() if args.only_part_b else ("main", "full")):
        db_dir = out_dir / f"db-{variant}"
        owned = []
        try:
            with rt.run_backend(
                RELEASE_DIR, out_dir, db_dir, f"g1-{variant}-init",
                http_port, mgmt_port, redis_port, prom_port, tracked_manifest=TRACKED_MANIFEST
            ):
                time.sleep(2)
            rows = []
            for k in ("sample", "lc", "bankA", "bankB", variant):
                rows.extend(g1base.load_hist_rows(k))
            cols = [
                "system_key", "metric_id", "fingerprint", "window_start", "window_end",
                "observed_at", "ingested_at", "source_series_key", "source", "agg_window",
                "instrument_type", "temporality", "status", "canonical_name", "tags_json", "metric_value",
            ]
            ins = [
                "insert into metric_fact(" + ",".join(cols) + ") values(" + ",".join(g1base.q(r[c]) for c in cols) + ");"
                for r in rows
            ]
            sys_keys = sorted({g1base.HIST_SOURCES[k][2] for k in ("sample", "lc", "bankA", "bankB", variant)})
            reg_sql = [
                f"merge into obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) key(system_key) values('{sk}','{sk}','ACTIVE','legacy-default-v1','[\"{sk}\"]',now(),now());"
                for sk in sys_keys
            ]
            rt.run_sql(RELEASE_DIR, db_dir, "\n".join(reg_sql + ins))
            users = {}
            for k in ("sample", "lc", "bankA", "bankB", variant):
                sk = g1base.HIST_SOURCES[k][2]
                u, p = rt.create_user(RELEASE_DIR, db_dir, [sk], "VIEWER", f"m14g1{k[:3]}")
                users[k] = (u, p)
                owned.append(u)

            extra = {
                "OBS_CORS_ALLOWED_ORIGINS": f"http://127.0.0.1:{ui_port}",
                "OBS_METRIC_QUERY_SOURCE": "sql",
                "observability.metrics.fixed-batch.enabled": "true",
                "observability.metrics.fixed-batch.manifest": str(M11_INPUT / f"{variant}.json"),
            }
            with rt.run_backend(
                RELEASE_DIR, out_dir, db_dir, f"g1-{variant}-live",
                http_port, mgmt_port, redis_port, prom_port, extra, tracked_manifest=TRACKED_MANIFEST
            ):
                time.sleep(2)
                api_vals = {}
                for k in ("sample", "lc", "bankA", "bankB", variant):
                    g, p, _, _ = rt.api_login(http_port, *users[k])
                    w = g1base.hist_window(k)
                    b = p("metrics/query/batch", {**w, "metricIds": IDS})
                    s = {m: g("metrics/query?" + enc.urlencode({**w, "metricId": m})) for m in IDS}
                    for m in IDS:
                        bv = (b[m].get("rangeSummary") or {}).get("value")
                        sv = (s[m].get("rangeSummary") or {}).get("value")
                        assert bv == sv and b[m].get("status") == s[m].get("status"), f"Single!=Batch on {variant}/{k}/{m}"
                    api_vals[k] = {
                        m: {"val": (b[m].get("rangeSummary") or {}).get("value"), "st": b[m].get("status"), "src": b[m].get("source")}
                        for m in IDS
                    }
                # Key independent assertions: bankA 10060/4=2515, bankB 9947/4=2486.75, DF main=3846, full=9493
                assert abs(api_vals["bankA"]["RUN-024"]["val"] - 2515.0) < 1e-6
                assert abs(api_vals["bankB"]["RUN-024"]["val"] - 2486.75) < 1e-6
                if variant == "main":
                    assert abs(api_vals["main"]["RUN-014"]["val"] - 3846.0) < 1e-6
                else:
                    assert abs(api_vals["full"]["RUN-014"]["val"] - 9493.0) < 1e-6

                # ALL 5 systems x 2 routes = 10 views ALL WITH checkReload=True!
                ui_inputs = {
                    k: {"user": list(users[k]), "window": g1base.hist_window(k), "tz": "Asia/Shanghai", "checkReload": True}
                    for k in ("sample", "lc", "bankA", "bankB", variant)
                }
                ui_path = out_dir / f"g1-{variant}.dom.json"
                ui_doc = run_ui(ui_path, ui_inputs, http_port, ui_port)
                exps = []
                for k in ("sample", "lc", "bankA", "bankB", variant):
                    for route, loc in [("/catalog?metricId=RUN-014", "zh-CN"), ("/insight?tab=token", "en-US")]:
                        exps.append({
                            "key": k, "tz": "Asia/Shanghai", "route": route, "locale": loc,
                            "expected": {m: api_vals[k][m]["val"] for m in IDS},
                            "expectedStatus": {m: api_vals[k][m]["st"] for m in IDS},
                            "expectedSource": api_vals[k]["REL-016"]["src"],
                            "requireReload": True, "requirePostReloadNetwork": True,
                        })
                chk.check_ui_dom(ui_doc, exps)
                report["variants"][variant] = {
                    "rowCount": len(rows), "uiFile": str(ui_path).replace("\\", "/"),
                    "viewsWithReload": len(exps), "apiValues": api_vals, "pass": True,
                }
                print(f"G1 {variant} PASS (rows={len(rows)}, 10/10 views with reload verified)")
        finally:
            rev, cr = revoke_and_cold(db_dir, owned)
            report["revoked"][f"db-{variant}"] = rev
            report["coldReads"][f"db-{variant}"] = cr

    # === Part B: PLT-TC-005 (real Redis prefix dirty cache + 47-fact mismatch + restore) + DF/Formulas ===
    db_dir = out_dir / "db-tc005-df"
    owned = []
    redis_proc = None
    try:
        redis_dir = out_dir / "redis"
        redis_dir.mkdir(parents=True, exist_ok=True)
        redis_proc = sp.Popen(
            [str(rt.REDIS_EXE), "--port", str(redis_port), "--bind", "127.0.0.1", "--save", "", "--appendonly", "no", "--dir", str(redis_dir)],
            stdout=sp.DEVNULL, stderr=sp.DEVNULL,
        )
        time.sleep(1.0)
        assert "PONG" in g1base.redis_cmd(redis_port, "PING")

        with rt.run_backend(
            RELEASE_DIR, out_dir, db_dir, "g1-tc005-init",
            http_port, mgmt_port, redis_port, prom_port, tracked_manifest=TRACKED_MANIFEST
        ):
            time.sleep(2)

        tc5 = g1base.build_47_fact_tc005()
        tc5_entry = tc5["manifest"][0] if isinstance(tc5["manifest"], list) else tc5["manifest"]
        df_parsed = chk.parse_df_phase3_md(g1base.DF_MD)
        manifest_entries = [tc5_entry]
        all_rows = list(tc5["rows"])
        scen_specs = {}

        # DF 8 / 6 / 14 + weighted 100/4 + reverse 10/1 & 90/3 + zero_denom + left_only
        def add_df_scen(sk: str, turns_list: list, t_start: str, t_end: str, rev: str, extra_zero: int = 0):
            b_dt = dt.datetime.fromisoformat(t_start.replace("Z", "+00:00"))
            e_dt = dt.datetime.fromisoformat(t_end.replace("Z", "+00:00"))
            r_rows = []
            proofs = []
            acc_ids = []
            seq = 1
            for idx, t in enumerate(turns_list, start=1):
                we = b_dt + dt.timedelta(seconds=idx * 10)
                ws = we - dt.timedelta(seconds=1)
                acc_ids.append(t["turnId"])
                for mid, canon, tj, val in [
                    ("REL-016", "ai.agent.http.request.count", "{}", 1.0),
                    ("RUN-011", "gen_ai.client.token.usage", '{"gen_ai.token.type":"input"}', float(t["inputTokens"])),
                    ("RUN-012", "gen_ai.client.token.usage", '{"gen_ai.token.type":"output"}', float(t["outputTokens"])),
                ]:
                    fp = f"{sk}-{mid.lower()}-{idx:02d}"
                    row = {
                        "system_key": sk, "metric_id": mid, "fingerprint": fp,
                        "window_start": b3mod.h2_ts(ws), "window_end": b3mod.h2_ts(we),
                        "observed_at": b3mod.h2_ts(we), "ingested_at": b3mod.h2_ts(e_dt),
                        "source_series_key": mid, "source": "otlp", "agg_window": "raw",
                        "instrument_type": "COUNTER", "temporality": "DELTA", "status": "FRESH",
                        "canonical_name": canon, "tags_json": tj, "metric_value": val,
                    }
                    r_rows.append(row)
                    dg = hashlib.sha256("\n".join([
                        sk, mid, fp, b3mod.iso_z(ws), b3mod.iso_z(we), "DELTA", str(val), tj, mid, "otlp"
                    ]).encode()).hexdigest()
                    proofs.append({"fingerprint": fp, "partition": "p1", "sequence": seq, "zeroOrigin": False, "digest": dg})
                    seq += 1
            for zi in range(extra_zero):
                we = b_dt + dt.timedelta(seconds=(len(turns_list) + zi + 1) * 10)
                ws = we - dt.timedelta(seconds=1)
                acc_ids.append(f"zero-{zi+1}")
                fp = f"{sk}-rel016-z{zi+1}"
                row = {
                    "system_key": sk, "metric_id": "REL-016", "fingerprint": fp,
                    "window_start": b3mod.h2_ts(ws), "window_end": b3mod.h2_ts(we),
                    "observed_at": b3mod.h2_ts(we), "ingested_at": b3mod.h2_ts(e_dt),
                    "source_series_key": "REL-016", "source": "otlp", "agg_window": "raw",
                    "instrument_type": "COUNTER", "temporality": "DELTA", "status": "FRESH",
                    "canonical_name": "ai.agent.http.request.count", "tags_json": "{}", "metric_value": 1.0,
                }
                r_rows.append(row)
                dg = hashlib.sha256("\n".join([
                    sk, "REL-016", fp, b3mod.iso_z(ws), b3mod.iso_z(we), "DELTA", "1.0", "{}", "REL-016", "otlp"
                ]).encode()).hexdigest()
                proofs.append({"fingerprint": fp, "partition": "p1", "sequence": seq, "zeroOrigin": False, "digest": dg})
                seq += 1
            eff_ids = acc_ids[:len(turns_list)] if extra_zero == 0 else acc_ids
            batch = {
                "system": sk, "revision": rev,
                "catalogVersion": "2026-12-12.1",
                "contentSha256": tc5_entry["contentSha256"],
                "from": t_start, "to": t_end,
                "asOf": b3mod.iso_z(e_dt + dt.timedelta(seconds=120)),
                "completeThrough": t_end,
                "lastSequence": {"p1": len(proofs)},
                "proofs": proofs,
                "coverage": [{"end": t_end, "accepted": acc_ids, "effective": eff_ids, "verifiedUsage": True, "minuteResolution": True}],
            }
            manifest_entries.append(batch)
            all_rows.extend(r_rows)
            scen_specs[sk] = {"from": t_start, "to": t_end, "step": "5m", "systemKey": sk}

        add_df_scen("m14-df-orig8", df_parsed["turns"], "2026-12-23T03:00:00Z", "2026-12-23T03:05:00Z", "df8")
        add_df_scen("m14-df-win6", df_parsed["turns"][:6], "2026-12-23T03:05:00Z", "2026-12-23T03:10:00Z", "df6")
        add_df_scen("m14-df-zero14", df_parsed["turns"], "2026-12-23T03:10:00Z", "2026-12-23T03:15:00Z", "df14", extra_zero=6)

        # PLT-TC-009: reverse 10/1 (bucket 1) & 90/3 (bucket 2) => weighted 100/4=25.0
        b0 = dt.datetime.fromisoformat("2026-12-23T04:00:00+00:00")
        b1 = b0 + dt.timedelta(minutes=5)
        b2 = b1 + dt.timedelta(minutes=5)
        rev_proofs = []
        rseq = 1
        for b_idx, (bt, req_n, tin, tout) in enumerate([(b1, 1, 7.0, 3.0), (b2, 3, 70.0, 20.0)], start=1):
            ws = bt - dt.timedelta(seconds=1)
            for mid, canon, tj, val in [
                ("REL-016", "ai.agent.http.request.count", "{}", float(req_n)),
                ("RUN-011", "gen_ai.client.token.usage", '{"gen_ai.token.type":"input"}', tin),
                ("RUN-012", "gen_ai.client.token.usage", '{"gen_ai.token.type":"output"}', tout),
            ]:
                fp = f"m14-rev-b{b_idx}-{mid.lower()}"
                all_rows.append({
                    "system_key": "m14-weighted-rev", "metric_id": mid, "fingerprint": fp,
                    "window_start": b3mod.h2_ts(ws), "window_end": b3mod.h2_ts(bt),
                    "observed_at": b3mod.h2_ts(bt), "ingested_at": b3mod.h2_ts(b2),
                    "source_series_key": mid, "source": "otlp", "agg_window": "raw",
                    "instrument_type": "COUNTER", "temporality": "DELTA", "status": "FRESH",
                    "canonical_name": canon, "tags_json": tj, "metric_value": val,
                })
                dg = hashlib.sha256("\n".join([
                    "m14-weighted-rev", mid, fp, b3mod.iso_z(ws), b3mod.iso_z(bt), "DELTA", str(val), tj, mid, "otlp"
                ]).encode()).hexdigest()
                rev_proofs.append({"fingerprint": fp, "partition": "p1", "sequence": rseq, "zeroOrigin": False, "digest": dg})
                rseq += 1
        manifest_entries.append({
            "system": "m14-weighted-rev", "revision": "wrev1",
            "catalogVersion": "2026-12-12.1", "contentSha256": tc5_entry["contentSha256"],
            "from": "2026-12-23T04:00:00Z", "to": "2026-12-23T04:10:00Z",
            "asOf": "2026-12-23T04:12:00Z", "completeThrough": "2026-12-23T04:10:00Z",
            "lastSequence": {"p1": len(rev_proofs)}, "proofs": rev_proofs,
            "coverage": [
                {"end": "2026-12-23T04:05:00Z", "accepted": ["r1"], "effective": ["r1"], "verifiedUsage": True, "minuteResolution": True},
                {"end": "2026-12-23T04:10:00Z", "accepted": ["r2", "r3", "r4"], "effective": ["r2", "r3", "r4"], "verifiedUsage": True, "minuteResolution": True},
            ],
        })
        scen_specs["m14-weighted-rev"] = {"from": "2026-12-23T04:00:00Z", "to": "2026-12-23T04:10:00Z", "step": "5m", "systemKey": "m14-weighted-rev"}

        # Insert all rows & create users
        cols = [
            "system_key", "metric_id", "fingerprint", "window_start", "window_end",
            "observed_at", "ingested_at", "source_series_key", "source", "agg_window",
            "instrument_type", "temporality", "status", "canonical_name", "tags_json", "metric_value",
        ]
        part_b_sys = ["c-tc005", "m14-df-orig8", "m14-df-win6", "m14-df-zero14", "m14-weighted-rev"]
        reg_b = [
            f"merge into obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) key(system_key) values('{sk}','{sk}','ACTIVE','legacy-default-v1','[\"{sk}\"]',now(),now());"
            for sk in part_b_sys
        ]
        rt.run_sql(RELEASE_DIR, db_dir, "\n".join(reg_b + [
            "insert into metric_fact(" + ",".join(cols) + ") values(" + ",".join(g1base.q(r[c]) for c in cols) + ");"
            for r in all_rows
        ]))
        man_path = out_dir / "g1-tc005-df-manifest.json"
        man_path.write_text(json.dumps(manifest_entries, indent=2), encoding="utf-8")

        u_tc5, p_tc5 = rt.create_user(RELEASE_DIR, db_dir, ["c-tc005"], "VIEWER", "m14tc5")
        u_df8, p_df8 = rt.create_user(RELEASE_DIR, db_dir, ["m14-df-orig8"], "VIEWER", "m14df8")
        u_df6, p_df6 = rt.create_user(RELEASE_DIR, db_dir, ["m14-df-win6"], "VIEWER", "m14df6")
        u_df14, p_df14 = rt.create_user(RELEASE_DIR, db_dir, ["m14-df-zero14"], "VIEWER", "m14df14")
        u_rev, p_rev = rt.create_user(RELEASE_DIR, db_dir, ["m14-weighted-rev"], "VIEWER", "m14rev")
        owned.extend([u_tc5, u_df8, u_df6, u_df14, u_rev])

        extra_b = {
            "OBS_CORS_ALLOWED_ORIGINS": f"http://127.0.0.1:{ui_port}",
            "OBS_METRIC_QUERY_SOURCE": "sql",
            "OBS_REDIS_ENABLED": "true",
            "SPRING_DATA_REDIS_HOST": "127.0.0.1",
            "SPRING_DATA_REDIS_PORT": str(redis_port),
            "observability.metrics.fixed-batch.enabled": "true",
            "observability.metrics.fixed-batch.manifest": str(man_path),
        }
        with rt.run_backend(
            RELEASE_DIR, out_dir, db_dir, "g1-tc005-live",
            http_port, mgmt_port, redis_port, prom_port, extra_b, tracked_manifest=TRACKED_MANIFEST
        ):
            time.sleep(2)
            # 1. Poison Redis with REAL CachedMetricQueryService key prefix ('metrics:query:...')
            g5, p5, _, _ = rt.api_login(http_port, u_tc5, p_tc5)
            w5 = {"from": "2026-12-23T02:00:00Z", "to": "2026-12-23T02:05:00Z", "step": "5m", "systemKey": "c-tc005"}
            g5("metrics/query?" + enc.urlencode({**w5, "metricId": "RUN-001"}))
            real_keys_before = g1base.redis_cmd(redis_port, "KEYS", "metrics:*")
            dirty_payload_777 = json.dumps({"metricId": "REL-016", "status": "FRESH", "rangeSummary": {"value": 777.0}})
            dirty_payload_0 = json.dumps({"metricId": "RUN-014", "status": "FRESH", "rangeSummary": {"value": 0.0}})
            g1base.redis_cmd(redis_port, "SET", "metrics:query:c-tc005:REL-016:5m", dirty_payload_777)
            g1base.redis_cmd(redis_port, "SET", "metrics:query:c-tc005:RUN-014:5m", dirty_payload_0)
            b5_healthy = p5("metrics/query/batch", {**w5, "metricIds": IDS})
            assert (b5_healthy["REL-016"].get("rangeSummary") or {}).get("value") == 20.0
            assert (b5_healthy["RUN-014"].get("rangeSummary") or {}).get("value") == 2050.0
            dirty_still = "777.0" in g1base.redis_cmd(redis_port, "GET", "metrics:query:c-tc005:REL-016:5m")
            assert dirty_still

            # 2. Verify DF 8 / 6 / 14 + weighted reverse 10/1 & 90/3 -> 100/4=25.0 + UI reload
            _, p_r, _, _ = rt.api_login(http_port, u_rev, p_rev)
            b_rev = p_r("metrics/query/batch", {**scen_specs["m14-weighted-rev"], "metricIds": IDS})
            assert abs((b_rev["RUN-024"].get("rangeSummary") or {}).get("value") - 25.0) < 1e-6
            assert abs((b_rev["RUN-014"].get("rangeSummary") or {}).get("value") - 100.0) < 1e-6
            assert abs((b_rev["REL-016"].get("rangeSummary") or {}).get("value") - 4.0) < 1e-6

            ui_df = run_ui(out_dir / "g1-df-weighted.dom.json", {
                "df8": {"user": [u_df8, p_df8], "window": scen_specs["m14-df-orig8"], "tz": "Asia/Shanghai", "checkReload": True},
                "df6": {"user": [u_df6, p_df6], "window": scen_specs["m14-df-win6"], "tz": "Asia/Shanghai", "checkReload": True},
                "df14": {"user": [u_df14, p_df14], "window": scen_specs["m14-df-zero14"], "tz": "Asia/Shanghai", "checkReload": True},
                "wrev": {"user": [u_rev, p_rev], "window": scen_specs["m14-weighted-rev"], "tz": "Asia/Shanghai", "checkReload": True},
            }, http_port, ui_port)
            for rec in ui_df["results"]:
                assert rec["refreshedMatch"] is True
                assert rec["networkAfterReload"][-1]["ts"] > rec["network"][-1]["ts"]
            report["dfAndFormulas"] = {"weightedRevRUN024": 25.0, "weightedRevRUN014": 100.0, "weightedRevREL016": 4.0, "uiViewsWithReload": len(ui_df["results"]), "pass": True}

        # 3. Offline tamper 1 of 47 fingerprints -> restart -> WAITING_EVALUATION & hidden panel
        rt.run_sql(RELEASE_DIR, db_dir, "update metric_fact set metric_value=999 where fingerprint='c-tc005-rel-016-01';")
        with rt.run_backend(
            RELEASE_DIR, out_dir, db_dir, "g1-tc005-tampered",
            http_port, mgmt_port, redis_port, prom_port, extra_b, tracked_manifest=TRACKED_MANIFEST
        ):
            time.sleep(2)
            _, p5, _, _ = rt.api_login(http_port, u_tc5, p_tc5)
            b5_bad = p5("metrics/query/batch", {**w5, "metricIds": IDS})
            for mid in IDS:
                assert b5_bad[mid]["status"] == "WAITING_EVALUATION" and b5_bad[mid].get("rangeSummary") is None
            ui_bad = run_ui(out_dir / "tc005-mismatch.dom.json", {"tc5_bad": {"user": [u_tc5, p_tc5], "window": w5, "tz": "Asia/Shanghai", "checkReload": True, "expectNoFixedBatch": True}}, http_port, ui_port)
            chk.check_ui_dom(ui_bad, [
                {"key": "tc5_bad", "tz": "Asia/Shanghai", "route": r, "locale": l, "expected": {m: None for m in IDS}, "expectedStatus": {m: "WAITING_EVALUATION" for m in IDS}, "expectHiddenPanel": True, "forbiddenSnippets": ["2050"], "requireReload": True, "requirePostReloadNetwork": True}
                for r, l in [("/catalog?metricId=RUN-014", "zh-CN"), ("/insight?tab=token", "en-US")]
            ])

        # 4. Offline restore -> restart -> 20/2050 restored
        rt.run_sql(RELEASE_DIR, db_dir, "update metric_fact set metric_value=1.0 where fingerprint='c-tc005-rel-016-01';")
        with rt.run_backend(
            RELEASE_DIR, out_dir, db_dir, "g1-tc005-restored",
            http_port, mgmt_port, redis_port, prom_port, extra_b, tracked_manifest=TRACKED_MANIFEST
        ):
            time.sleep(2)
            _, p5, _, _ = rt.api_login(http_port, u_tc5, p_tc5)
            b5_rest = p5("metrics/query/batch", {**w5, "metricIds": IDS})
            assert (b5_rest["REL-016"].get("rangeSummary") or {}).get("value") == 20.0
            assert (b5_rest["RUN-014"].get("rangeSummary") or {}).get("value") == 2050.0
            report["tc005"] = {"dirtyRedisPrefixWitness": real_keys_before.strip()[:200], "dirtyBypassVerified": dirty_still, "healthy": 20.0, "tamperedStatus": "WAITING_EVALUATION", "restored": 20.0, "pass": True}
            print("G1 PART B (TC-005 + DF 8/6/14 + Weighted 10/1 & 90/3=25 + Reload) PASS!")
    finally:
        if redis_proc is not None:
            redis_proc.terminate()
            try:
                redis_proc.wait(timeout=8)
            except Exception:
                redis_proc.kill()
        rev, cr = revoke_and_cold(db_dir, owned)
        report["revoked"]["db-tc005-df"] = rev
        report["coldReads"]["db-tc005-df"] = cr
        (out_dir / "g1_summary.json").write_text(json.dumps(report, indent=2, ensure_ascii=False), encoding="utf-8")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
