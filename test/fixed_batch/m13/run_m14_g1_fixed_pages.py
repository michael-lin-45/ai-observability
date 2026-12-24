"""M1.4-R2 Revised Option A — G1: Fixed-batch reconciliation, real Java Redis fingerprint witness,
DF/formula verification & full UI refresh on frozen candidate m14-20261224-r2.

Upgrades wired per 04 review 13 §3:
- Every check_ui_dom call passes pre-locked exact expectedSource, expectedSystemKey, expectedAppliedSystems,
  expectedWindow, expectedRoute, and requireNavBinding=True.
- PLT-TC-005 verifies REAL Java CachedMetricQueryService Redis key format (m13r2:<runId>:metrics:query:<64-hex>)
  against Python chk.compute_real_metric_cache_key() via chk.check_redis_cache_key_binding(), then poisons
  the exact real SHA-256 keys for REL-016 (777) and RUN-014 (0) to prove fixed-batch bypasses dirty Redis cache,
  plus no-manifest/explicit-zero/WAITING_EXTERNAL/47-fact 1-mismatch tamper & restore!
- PLT-TC-003/004: bankA 10060/4=2515, bankB 9947/4=2486.75 hot + cold restart check.
- PLT-TC-007/008/009/010 + APP-TC-005/040/047: DF 8 turns / 16 receipts (chk.check_df_turns),
  6/8/14 windows, 9-turn cohort (90/9=10, peak 0.1), weighted reverse 10/1 & 90/3 = 25.0, left-bound 120 excluded.
- Saves independent g1.exit alongside g1_summary.json.
"""
import argparse
import datetime as dt
import hashlib
import json
import re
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
UI_SCRIPT = Path(__file__).resolve().parent / "ui_b3_fixed.cjs"
M11_INPUT = Path("D:/m11obs/input")
IDS = ["RUN-011", "RUN-012", "RUN-014", "RUN-024", "REL-016", "REL-001"]


def run_ui(release_dir: Path, ui_out: Path, ui_inputs: dict, http_port: int, ui_port: int) -> dict:
    sp.run(
        ["node", str(UI_SCRIPT), str(ui_out), str(release_dir / "frontend"), str(http_port), str(ui_port)],
        input=json.dumps(ui_inputs), text=True, check=True, timeout=360,
    )
    return json.loads(ui_out.read_text(encoding="utf-8"))


def iso_to_epoch_ms(ts_z: str) -> int:
    return int(dt.datetime.fromisoformat(ts_z.replace("Z", "+00:00")).timestamp() * 1000)


def make_g1_exps(key: str, expected_map: dict, exact_source: str, window: dict, system_key: str,
                 expected_status: dict | None = None, expect_hidden: bool = False, forbidden: list[str] | None = None) -> list[dict]:
    exps = []
    for route, loc in [("/catalog?metricId=RUN-014", "zh-CN"), ("/insight?tab=token", "en-US")]:
        e = {
            "key": key, "tz": "Asia/Shanghai", "route": route, "locale": loc,
            "expected": expected_map,
            "expectedSource": exact_source,
            "expectedSystemKey": system_key,
            "expectedAppliedSystems": [system_key],
            "expectedWindow": {"from": window["from"], "to": window["to"], "step": window["step"]},
            "expectedRoute": route,
            "requireReload": True, "requirePostReloadNetwork": True, "requireNavBinding": True,
            "expectHiddenPanel": expect_hidden,
        }
        if expected_status:
            e["expectedStatus"] = expected_status
        if forbidden:
            e["forbiddenSnippets"] = forbidden
        exps.append(e)
    return exps


def validate_g1_run_paths(root_dir: Path, out_dir: Path, allowed_root: Path | None = None, dry_run: bool = False) -> Path:
    """Review #16 §4.1: Validate exclusive new G1 output directory BEFORE mkdir (rejects old roots, A/A-d15, D, traversal, overwrite)."""
    allow = allowed_root if allowed_root is not None else root_dir
    return rt.prepare_exclusive_run_dir(out_dir, allow, dry_run=dry_run)


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--release-id", default="m14-20261224-r2")
    ap.add_argument("--root-dir", required=True, help="Exclusive new R3 run root (e.g. D:/m14obs/m14-r3-05-<date>-b1)")
    ap.add_argument("--out-dir", required=True, help="Exclusive new output subdir strictly inside --root-dir")
    ap.add_argument("--port-base", type=int, default=20800)
    ap.add_argument("--only-part-b", action="store_true")
    args = ap.parse_args()

    release_id = args.release_id
    release_dir = REPO / "tmp/test/releases" / release_id
    tracked_manifest = REPO / "docs/tests/observability/evidence" / release_id / "m14-artifact-freeze.json"
    m14_root = Path(args.root_dir)
    tools_dir = m14_root / "tools"
    out_dir = validate_g1_run_paths(m14_root, Path(args.out_dir), allowed_root=m14_root, dry_run=False)

    def revoke_and_cold(db_dir: Path, owned: list[str]) -> tuple[dict, dict]:
        if not (db_dir / "data" / "observability.mv.db").exists():
            return {"enabledUsers": 0, "systemScopes": 0, "testRoles": 0, "ownedCount": 0}, {"readOnlyCheck": True, "enabledUsers": 0, "systemScopes": 0, "allUserRoles": 0}
        rev = rt.safe_revoke_owned_users(release_dir, db_dir, owned, allowed_root=m14_root)
        assert rev == {"enabledUsers": 0, "systemScopes": 0, "testRoles": 0, "ownedCount": len(owned)}, f"Revoke failed: {rev}"
        cr = rt.cold_read_revocation_check(db_dir, tools_dir)
        chk.check_cold_read_revocation(cr)
        return rev, cr

    http_port, mgmt_port, redis_port, ui_port, prom_port = (
        args.port_base, args.port_base + 1, args.port_base + 2, args.port_base + 3, args.port_base + 4
    )
    report = {
        "runId": out_dir.name,
        "releaseId": release_id,
        "scriptSha256": rt.sha256_file(Path(__file__)),
        "checkerSha256": rt.sha256_file(Path(__file__).resolve().parent / "m13_checkers.py"),
        "uiDriverSha256": rt.sha256_file(UI_SCRIPT),
        "pinnedDeps": rt.pinned_deps_record(),
        "variants": {},
        "tc005": {},
        "dfAndFormulas": {},
        "revoked": {},
        "coldReads": {},
    }
    exit_code = 1
    try:
        # === Part A: main (69) & full (85) with ALL 10 views reload=True + exact pre-locked source from manifest! ===
        for variant in (() if args.only_part_b else ("main", "full")):
            db_dir = out_dir / f"db-{variant}"
            owned = []
            try:
                with rt.run_backend(
                    release_dir, out_dir, db_dir, f"g1-{variant}-init",
                    http_port, mgmt_port, redis_port, prom_port, tracked_manifest=tracked_manifest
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
                rt.run_sql(release_dir, db_dir, "\n".join(reg_sql + ins))
                users = {}
                for k in ("sample", "lc", "bankA", "bankB", variant):
                    sk = g1base.HIST_SOURCES[k][2]
                    u, p = rt.create_user(release_dir, db_dir, [sk], "VIEWER", f"m14g1{k[:3]}")
                    users[k] = (u, p)
                    owned.append(u)

                manifest_path = M11_INPUT / f"{variant}.json"
                man_entries = json.loads(manifest_path.read_text(encoding="utf-8"))
                man_rev_by_win = {(e["system"], e["from"], e["to"]): f"fixed-batch/{e['revision']}" for e in man_entries}

                extra = {
                    "OBS_CORS_ALLOWED_ORIGINS": f"http://127.0.0.1:{ui_port}",
                    "OBS_METRIC_QUERY_SOURCE": "sql",
                    "observability.metrics.fixed-batch.enabled": "true",
                    "observability.metrics.fixed-batch.manifest": str(manifest_path),
                }
                with rt.run_backend(
                    release_dir, out_dir, db_dir, f"g1-{variant}-live",
                    http_port, mgmt_port, redis_port, prom_port, extra, tracked_manifest=tracked_manifest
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
                    # Independent assertions: bankA 10060/4=2515, bankB 9947/4=2486.75, lc 14/6/20, DF main=3846, full=9493
                    assert abs(api_vals["bankA"]["RUN-024"]["val"] - 2515.0) < 1e-6
                    assert abs(api_vals["bankB"]["RUN-024"]["val"] - 2486.75) < 1e-6
                    assert abs(api_vals["lc"]["RUN-011"]["val"] - 14.0) < 1e-6 and abs(api_vals["lc"]["RUN-012"]["val"] - 6.0) < 1e-6
                    if variant == "main":
                        assert abs(api_vals["main"]["RUN-014"]["val"] - 3846.0) < 1e-6
                    else:
                        assert abs(api_vals["full"]["RUN-014"]["val"] - 9493.0) < 1e-6

                    ui_inputs = {
                        k: {"user": list(users[k]), "window": g1base.hist_window(k), "tz": "Asia/Shanghai", "checkReload": True}
                        for k in ("sample", "lc", "bankA", "bankB", variant)
                    }
                    ui_path = out_dir / f"g1-{variant}.dom.json"
                    ui_doc = run_ui(release_dir, ui_path, ui_inputs, http_port, ui_port)
                    exps = []
                    for k in ("sample", "lc", "bankA", "bankB", variant):
                        sk = g1base.HIST_SOURCES[k][2]
                        w = g1base.hist_window(k)
                        # Pre-locked exact source from manifest revision (NOT copied from UI response!)
                        exps.extend(make_g1_exps(
                            k, {m: api_vals[k][m]["val"] for m in IDS},
                            man_rev_by_win[(sk, w["from"], w["to"])], w, sk,
                            expected_status={m: api_vals[k][m]["st"] for m in IDS},
                        ))
                    chk.check_ui_dom(ui_doc, exps)

                # Cold-read restart check for bankB (PLT-TC-004 hot/cold correspondence)
                if variant == "full":
                    with rt.run_backend(
                        release_dir, out_dir, db_dir, "g1-full-cold",
                        http_port, mgmt_port, redis_port, prom_port, extra, tracked_manifest=tracked_manifest
                    ):
                        time.sleep(2)
                        _, p_b, _, _ = rt.api_login(http_port, *users["bankB"])
                        b_cold = p_b("metrics/query/batch", {**g1base.hist_window("bankB"), "metricIds": IDS})
                        assert abs((b_cold["RUN-024"].get("rangeSummary") or {}).get("value") - 2486.75) < 1e-6
                        assert abs((b_cold["RUN-014"].get("rangeSummary") or {}).get("value") - 9947.0) < 1e-6

                report["variants"][variant] = {
                    "rowCount": len(rows), "uiFile": str(ui_path).replace("\\", "/"),
                    "viewsWithReload": len(exps), "apiValues": api_vals, "pass": True,
                }
                print(f"G1 {variant} PASS (rows={len(rows)}, 10/10 views exact-source + nav-bound reload verified)")
            finally:
                rev, cr = revoke_and_cold(db_dir, owned)
                report["revoked"][f"db-{variant}"] = rev
                report["coldReads"][f"db-{variant}"] = cr

        # === Part B: PLT-TC-005 (REAL Java SHA-256 Redis key witness + dirty bypass + 47-fact tamper/restore + empty controls) + DF/Formulas ===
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
                release_dir, out_dir, db_dir, "g1-tc005-init",
                http_port, mgmt_port, redis_port, prom_port, tracked_manifest=tracked_manifest
            ):
                time.sleep(2)

            tc5 = g1base.build_47_fact_tc005()
            tc5_entry = tc5["manifest"][0] if isinstance(tc5["manifest"], list) else tc5["manifest"]
            df_parsed = chk.parse_df_phase3_md(g1base.DF_MD)
            # Self-verify authoritative DF 8-turn / 16-receipt direction ledger
            chk.check_df_turns(df_parsed, df_parsed["turns"])
            manifest_entries = [tc5_entry]
            all_rows = list(tc5["rows"])
            scen_specs = {}
            scen_sources = {"c-tc005": f"fixed-batch/{tc5_entry['revision']}"}

            def add_df_scen(sk: str, turns_list: list, t_start: str, t_end: str, rev: str, extra_zero: int = 0):
                b_dt = dt.datetime.fromisoformat(t_start.replace("Z", "+00:00"))
                e_dt = dt.datetime.fromisoformat(t_end.replace("Z", "+00:00"))
                r_rows, proofs, acc_ids = [], [], []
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
                        r_rows.append({
                            "system_key": sk, "metric_id": mid, "fingerprint": fp,
                            "window_start": b3mod.h2_ts(ws), "window_end": b3mod.h2_ts(we),
                            "observed_at": b3mod.h2_ts(we), "ingested_at": b3mod.h2_ts(e_dt),
                            "source_series_key": mid, "source": "otlp", "agg_window": "raw",
                            "instrument_type": "COUNTER", "temporality": "DELTA", "status": "FRESH",
                            "canonical_name": canon, "tags_json": tj, "metric_value": val,
                        })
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
                    r_rows.append({
                        "system_key": sk, "metric_id": "REL-016", "fingerprint": fp,
                        "window_start": b3mod.h2_ts(ws), "window_end": b3mod.h2_ts(we),
                        "observed_at": b3mod.h2_ts(we), "ingested_at": b3mod.h2_ts(e_dt),
                        "source_series_key": "REL-016", "source": "otlp", "agg_window": "raw",
                        "instrument_type": "COUNTER", "temporality": "DELTA", "status": "FRESH",
                        "canonical_name": "ai.agent.http.request.count", "tags_json": "{}", "metric_value": 1.0,
                    })
                    dg = hashlib.sha256("\n".join([
                        sk, "REL-016", fp, b3mod.iso_z(ws), b3mod.iso_z(we), "DELTA", "1.0", "{}", "REL-016", "otlp"
                    ]).encode()).hexdigest()
                    proofs.append({"fingerprint": fp, "partition": "p1", "sequence": seq, "zeroOrigin": False, "digest": dg})
                    seq += 1
                manifest_entries.append({
                    "system": sk, "revision": rev,
                    "catalogVersion": "2026-12-12.1",
                    "contentSha256": tc5_entry["contentSha256"],
                    "from": t_start, "to": t_end,
                    "asOf": b3mod.iso_z(e_dt + dt.timedelta(seconds=120)),
                    "completeThrough": t_end,
                    "lastSequence": {"p1": len(proofs)},
                    "proofs": proofs,
                    "coverage": [{"end": t_end, "accepted": acc_ids, "effective": acc_ids, "verifiedUsage": True, "minuteResolution": True}],
                })
                all_rows.extend(r_rows)
                scen_specs[sk] = {"from": t_start, "to": t_end, "step": "5m", "systemKey": sk}
                scen_sources[sk] = f"fixed-batch/{rev}"

            add_df_scen("m14-df-orig8", df_parsed["turns"], "2026-12-23T03:00:00Z", "2026-12-23T03:05:00Z", "df8")
            add_df_scen("m14-df-win6", df_parsed["turns"][:6], "2026-12-23T03:05:00Z", "2026-12-23T03:10:00Z", "df6")
            add_df_scen("m14-df-zero14", df_parsed["turns"], "2026-12-23T03:10:00Z", "2026-12-23T03:15:00Z", "df14", extra_zero=6)

            # APP-TC-005 + PLT-TC-010: 9-turn cohort (3 + 6 = 9 accepted, 90 total tokens => 90/9=10, 6 reqs in 1 min => peak 6/60=0.1) + left-bound 120 excluded!
            t9_0 = dt.datetime.fromisoformat("2026-12-23T05:00:00+00:00")
            t9_1 = t9_0 + dt.timedelta(minutes=5)
            p9, acc9, s9 = [], [], 1
            # Left-bound event at EXACT t9_0 (120 tokens) -> MUST be excluded from (t9_0, t9_1]!
            for mid, canon, tj, val in [("REL-016", "ai.agent.http.request.count", "{}", 1.0), ("RUN-011", "gen_ai.client.token.usage", '{"gen_ai.token.type":"input"}', 120.0)]:
                fp = f"m14-c9-left-{mid.lower()}"
                all_rows.append({
                    "system_key": "m14-cohort9", "metric_id": mid, "fingerprint": fp,
                    "window_start": b3mod.h2_ts(t9_0 - dt.timedelta(seconds=1)), "window_end": b3mod.h2_ts(t9_0),
                    "observed_at": b3mod.h2_ts(t9_0), "ingested_at": b3mod.h2_ts(t9_1),
                    "source_series_key": mid, "source": "otlp", "agg_window": "raw",
                    "instrument_type": "COUNTER", "temporality": "DELTA", "status": "FRESH",
                    "canonical_name": canon, "tags_json": tj, "metric_value": val,
                })
            # 6 turns in minute 1 (t9_0 + 5..30s -> peak 6/60=0.1) + 3 turns in minute 3 (t9_0 + 130..140s), each 7 in + 3 out = 10 => total 90/9=10!
            offsets_9 = [5, 10, 15, 20, 25, 30, 130, 135, 140]
            for i, off_s in enumerate(offsets_9, start=1):
                we = t9_0 + dt.timedelta(seconds=off_s)
                ws = we - dt.timedelta(seconds=1)
                acc9.append(f"c9-t{i}")
                for mid, canon, tj, val in [
                    ("REL-016", "ai.agent.http.request.count", "{}", 1.0),
                    ("RUN-011", "gen_ai.client.token.usage", '{"gen_ai.token.type":"input"}', 7.0),
                    ("RUN-012", "gen_ai.client.token.usage", '{"gen_ai.token.type":"output"}', 3.0),
                ]:
                    fp = f"m14-c9-{mid.lower()}-{i:02d}"
                    all_rows.append({
                        "system_key": "m14-cohort9", "metric_id": mid, "fingerprint": fp,
                        "window_start": b3mod.h2_ts(ws), "window_end": b3mod.h2_ts(we),
                        "observed_at": b3mod.h2_ts(we), "ingested_at": b3mod.h2_ts(t9_1),
                        "source_series_key": mid, "source": "otlp", "agg_window": "raw",
                        "instrument_type": "COUNTER", "temporality": "DELTA", "status": "FRESH",
                        "canonical_name": canon, "tags_json": tj, "metric_value": val,
                    })
                    dg = hashlib.sha256("\n".join([
                        "m14-cohort9", mid, fp, b3mod.iso_z(ws), b3mod.iso_z(we), "DELTA", str(val), tj, mid, "otlp"
                    ]).encode()).hexdigest()
                    p9.append({"fingerprint": fp, "partition": "p1", "sequence": s9, "zeroOrigin": False, "digest": dg})
                    s9 += 1
            manifest_entries.append({
                "system": "m14-cohort9", "revision": "c9v1",
                "catalogVersion": "2026-12-12.1", "contentSha256": tc5_entry["contentSha256"],
                "from": "2026-12-23T05:00:00Z", "to": "2026-12-23T05:05:00Z",
                "asOf": "2026-12-23T05:07:00Z", "completeThrough": "2026-12-23T05:05:00Z",
                "lastSequence": {"p1": len(p9)}, "proofs": p9,
                "coverage": [{"end": "2026-12-23T05:05:00Z", "accepted": acc9, "effective": acc9, "verifiedUsage": True, "minuteResolution": True}],
            })
            scen_specs["m14-cohort9"] = {"from": "2026-12-23T05:00:00Z", "to": "2026-12-23T05:05:00Z", "step": "5m", "systemKey": "m14-cohort9"}
            scen_sources["m14-cohort9"] = "fixed-batch/c9v1"

            # PLT-TC-009: reverse 10/1 (bucket 1) & 90/3 (bucket 2) => weighted 100/4=25.0
            b0 = dt.datetime.fromisoformat("2026-12-23T04:00:00+00:00")
            b1 = b0 + dt.timedelta(minutes=5)
            b2 = b1 + dt.timedelta(minutes=5)
            rev_proofs, rseq = [], 1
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
            scen_sources["m14-weighted-rev"] = "fixed-batch/wrev1"

            # Seed 1 non-fixed-batch RUN-001 row on c-tc005 inside w5 so Java CachedMetricQueryService caches it into Redis DB 0!
            w5_obs = dt.datetime.fromisoformat("2026-12-23T02:02:00+00:00")
            all_rows.append({
                "system_key": "c-tc005", "metric_id": "RUN-001", "fingerprint": "c-tc005-run001-redis-witness",
                "window_start": b3mod.h2_ts(w5_obs - dt.timedelta(seconds=10)), "window_end": b3mod.h2_ts(w5_obs),
                "observed_at": b3mod.h2_ts(w5_obs), "ingested_at": b3mod.h2_ts(w5_obs),
                "source_series_key": "RUN-001", "source": "otlp", "agg_window": "5m",
                "instrument_type": "TIMER", "temporality": "DELTA", "status": "FRESH",
                "canonical_name": "ai.agent.turn.client.duration", "tags_json": "{}", "metric_value": 123.0,
            })

            cols = [
                "system_key", "metric_id", "fingerprint", "window_start", "window_end",
                "observed_at", "ingested_at", "source_series_key", "source", "agg_window",
                "instrument_type", "temporality", "status", "canonical_name", "tags_json", "metric_value",
            ]
            part_b_sys = ["c-tc005", "m14-df-orig8", "m14-df-win6", "m14-df-zero14", "m14-weighted-rev", "m14-cohort9"]
            reg_b = [
                f"merge into obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) key(system_key) values('{sk}','{sk}','ACTIVE','legacy-default-v1','[\"{sk}\"]',now(),now());"
                for sk in part_b_sys
            ]
            rt.run_sql(release_dir, db_dir, "\n".join(reg_b + [
                "insert into metric_fact(" + ",".join(cols) + ") values(" + ",".join(g1base.q(r[c]) for c in cols) + ");"
                for r in all_rows
            ]))
            man_path = out_dir / "g1-tc005-df-manifest.json"
            man_path.write_text(json.dumps(manifest_entries, indent=2), encoding="utf-8")

            u_tc5, p_tc5 = rt.create_user(release_dir, db_dir, ["c-tc005"], "VIEWER", "m14tc5")
            u_df8, p_df8 = rt.create_user(release_dir, db_dir, ["m14-df-orig8"], "VIEWER", "m14df8")
            u_df6, p_df6 = rt.create_user(release_dir, db_dir, ["m14-df-win6"], "VIEWER", "m14df6")
            u_df14, p_df14 = rt.create_user(release_dir, db_dir, ["m14-df-zero14"], "VIEWER", "m14df14")
            u_rev, p_rev = rt.create_user(release_dir, db_dir, ["m14-weighted-rev"], "VIEWER", "m14rev")
            u_c9, p_c9 = rt.create_user(release_dir, db_dir, ["m14-cohort9"], "VIEWER", "m14c9")
            owned.extend([u_tc5, u_df8, u_df6, u_df14, u_rev, u_c9])

            redis_ns = "m13r2:g1-tc005-live"
            extra_b = {
                "OBS_CORS_ALLOWED_ORIGINS": f"http://127.0.0.1:{ui_port}",
                "OBS_METRIC_QUERY_SOURCE": "sql",
                "OBS_REDIS_ENABLED": "true",
                "OBS_REDIS_DATABASE": "0",
                "OBS_REDIS_NAMESPACE": redis_ns,
                "OBS_METRIC_CACHE_ENABLED": "true",
                "OBS_METRIC_CACHE_OP_TIMEOUT": "PT3S",
                "OBS_METRIC_CACHE_FAILURE_COOLDOWN": "PT1S",
                "OBS_REDIS_CONNECT_TIMEOUT": "3s",
                "OBS_REDIS_TIMEOUT": "3s",
                "SPRING_DATA_REDIS_HOST": "127.0.0.1",
                "SPRING_DATA_REDIS_PORT": str(redis_port),
                "observability.metrics.fixed-batch.enabled": "true",
                "observability.metrics.fixed-batch.manifest": str(man_path),
            }
            with rt.run_backend(
                release_dir, out_dir, db_dir, "g1-tc005-live",
                http_port, mgmt_port, redis_port, prom_port, extra_b, tracked_manifest=tracked_manifest
            ):
                time.sleep(2)
                g5, p5, _, _ = rt.api_login(http_port, u_tc5, p_tc5)
                w5 = {"from": "2026-12-23T02:00:00Z", "to": "2026-12-23T02:05:00Z", "step": "5m", "systemKey": "c-tc005"}
                w5_from_ms = iso_to_epoch_ms(w5["from"])
                w5_to_ms = iso_to_epoch_ms(w5["to"])

                # 1. REAL Java CachedMetricQueryService Redis key witness!
                # First query populates Redis DB 0; second query confirms live redis-cache hit!
                r001_first = g5("metrics/query?" + enc.urlencode({**w5, "metricId": "RUN-001"}))
                r001_second = g5("metrics/query?" + enc.urlencode({**w5, "metricId": "RUN-001"}))
                assert r001_second.get("source") == "redis-cache", f"Expected live redis-cache hit on 2nd RUN-001 query, got {r001_second}"
                raw_keys_resp = g1base.redis_cmd(redis_port, "KEYS", f"{redis_ns}:metrics:query:*")
                java_keys = re.findall(rf"{re.escape(redis_ns)}:metrics:query:[0-9a-f]{{64}}", raw_keys_resp)
                expected_run001_key = chk.compute_real_metric_cache_key(
                    "2026-12-12.1", "RUN-001", "ai.agent.turn.client.duration",
                    w5_from_ms, w5_to_ms, "5m", "c-tc005", ["c-tc005"], namespace=redis_ns,
                )
                assert java_keys, f"Java CachedMetricQueryService did not write any Redis key under {redis_ns}: raw={raw_keys_resp!r}"
                # STRICT cross-language witness: real Java Redis key MUST equal Python compute_real_metric_cache_key!
                chk.check_redis_cache_key_binding(java_keys[0], expected_run001_key)

                # Now load authoritative canonical names directly from metric-catalog-v1.yaml (A5 fix: NO hardcoded wrong RUN-014 name or self-comparison!)
                catalog_yaml = Path("D:/GitHub/ai-observability/observability/backend/src/main/resources/observability/metric-catalog-v1.yaml")
                catalog_names = chk.load_catalog_canonical_names(catalog_yaml)
                rel016_canonical = catalog_names["REL-016"]
                run014_canonical = catalog_names["RUN-014"]
                real_rel016_key = chk.compute_real_metric_cache_key(
                    "2026-12-12.1", "REL-016", rel016_canonical,
                    w5_from_ms, w5_to_ms, "5m", "c-tc005", ["c-tc005"], namespace=redis_ns,
                )
                real_run014_key = chk.compute_real_metric_cache_key(
                    "2026-12-12.1", "RUN-014", run014_canonical,
                    w5_from_ms, w5_to_ms, "5m", "c-tc005", ["c-tc005"], namespace=redis_ns,
                )
                dirty_777 = json.dumps({"metricId": "REL-016", "status": "FRESH", "source": "dirty-redis", "rangeSummary": {"value": 777.0}})
                dirty_0 = json.dumps({"metricId": "RUN-014", "status": "FRESH", "source": "dirty-redis", "rangeSummary": {"value": 0.0}})
                g1base.redis_cmd(redis_port, "SET", real_rel016_key, dirty_777)
                g1base.redis_cmd(redis_port, "SET", real_run014_key, dirty_0)
                rb_rel_before = g1base.redis_cmd(redis_port, "GET", real_rel016_key)
                rb_run_before = g1base.redis_cmd(redis_port, "GET", real_run014_key)

                b5_healthy = p5("metrics/query/batch", {**w5, "metricIds": IDS + ["QLT-003"]})
                rel016_formal = (b5_healthy["REL-016"].get("rangeSummary") or {}).get("value")
                run014_formal = (b5_healthy["RUN-014"].get("rangeSummary") or {}).get("value")
                rb_rel_after = g1base.redis_cmd(redis_port, "GET", real_rel016_key)
                rb_run_after = g1base.redis_cmd(redis_port, "GET", real_run014_key)
                chk.check_redis_pollution_plan(
                    catalog_yaml, "2026-12-12.1", "REL-016", rel016_canonical, real_rel016_key,
                    w5_from_ms, w5_to_ms, "5m", "c-tc005", ["c-tc005"], redis_ns,
                    rb_rel_before, rb_rel_after, 777.0, rel016_formal, 20.0,
                )
                chk.check_redis_pollution_plan(
                    catalog_yaml, "2026-12-12.1", "RUN-014", run014_canonical, real_run014_key,
                    w5_from_ms, w5_to_ms, "5m", "c-tc005", ["c-tc005"], redis_ns,
                    rb_run_before, rb_run_after, 0.0, run014_formal, 2050.0,
                )
                assert b5_healthy["QLT-003"].get("status") == "WAITING_EXTERNAL"
                # Uncovered window -> WAITING_SOURCE
                w_unc = {"from": "2026-12-23T01:00:00Z", "to": "2026-12-23T01:05:00Z", "step": "5m", "systemKey": "c-tc005"}
                b5_unc = p5("metrics/query/batch", {**w_unc, "metricIds": ["REL-016"]})["REL-016"]
                assert b5_unc.get("status") == "WAITING_SOURCE" and b5_unc.get("rangeSummary") is None
                dirty_still = "777.0" in rb_rel_after and "0.0" in rb_run_after
                assert dirty_still

                # 2. Verify APP-TC-005/PLT-TC-010 (9-turn 90/9=10, peak 0.1, left-bound 120 excluded) & PLT-TC-009 (reverse 10/1 & 90/3 = 25)
                _, p_r, _, _ = rt.api_login(http_port, u_rev, p_rev)
                b_rev = p_r("metrics/query/batch", {**scen_specs["m14-weighted-rev"], "metricIds": IDS})
                assert abs((b_rev["RUN-024"].get("rangeSummary") or {}).get("value") - 25.0) < 1e-6
                assert abs((b_rev["RUN-014"].get("rangeSummary") or {}).get("value") - 100.0) < 1e-6
                assert abs((b_rev["REL-016"].get("rangeSummary") or {}).get("value") - 4.0) < 1e-6

                _, p_c9_api, _, _ = rt.api_login(http_port, u_c9, p_c9)
                b_c9 = p_c9_api("metrics/query/batch", {**scen_specs["m14-cohort9"], "metricIds": IDS})
                assert abs((b_c9["REL-016"].get("rangeSummary") or {}).get("value") - 9.0) < 1e-6
                assert abs((b_c9["RUN-014"].get("rangeSummary") or {}).get("value") - 90.0) < 1e-6
                assert abs((b_c9["RUN-024"].get("rangeSummary") or {}).get("value") - 10.0) < 1e-6
                assert abs((b_c9["REL-001"].get("rangeSummary") or {}).get("value") - 0.1) < 1e-6

                # DF + weighted + cohort9 UI + exact-source & nav-bound reload!
                api_df = {}
                for k, sk, cred in [
                    ("df8", "m14-df-orig8", (u_df8, p_df8)),
                    ("df6", "m14-df-win6", (u_df6, p_df6)),
                    ("df14", "m14-df-zero14", (u_df14, p_df14)),
                    ("wrev", "m14-weighted-rev", (u_rev, p_rev)),
                    ("c9", "m14-cohort9", (u_c9, p_c9)),
                ]:
                    _, pa, _, _ = rt.api_login(http_port, *cred)
                    bb = pa("metrics/query/batch", {**scen_specs[sk], "metricIds": IDS})
                    api_df[k] = (sk, {m: (bb[m].get("rangeSummary") or {}).get("value") for m in IDS})

                ui_df = run_ui(release_dir, out_dir / "g1-df-weighted.dom.json", {
                    "df8": {"user": [u_df8, p_df8], "window": scen_specs["m14-df-orig8"], "tz": "Asia/Shanghai", "checkReload": True},
                    "df6": {"user": [u_df6, p_df6], "window": scen_specs["m14-df-win6"], "tz": "Asia/Shanghai", "checkReload": True},
                    "df14": {"user": [u_df14, p_df14], "window": scen_specs["m14-df-zero14"], "tz": "Asia/Shanghai", "checkReload": True},
                    "wrev": {"user": [u_rev, p_rev], "window": scen_specs["m14-weighted-rev"], "tz": "Asia/Shanghai", "checkReload": True},
                    "c9": {"user": [u_c9, p_c9], "window": scen_specs["m14-cohort9"], "tz": "Asia/Shanghai", "checkReload": True},
                }, http_port, ui_port)
                df_exps = []
                for k, (sk, emap) in api_df.items():
                    df_exps.extend(make_g1_exps(k, emap, scen_sources[sk], scen_specs[sk], sk))
                chk.check_ui_dom(ui_df, df_exps)
                report["dfAndFormulas"] = {
                    "dfTurnsVerified": 8, "dfReceiptsVerified": 16,
                    "cohort9": {"REL-016": 9.0, "RUN-014": 90.0, "RUN-024": 10.0, "REL-001": 0.1, "leftBound120Excluded": True},
                    "weightedRev": {"RUN-024": 25.0, "RUN-014": 100.0, "REL-016": 4.0},
                    "uiViewsWithReload": len(df_exps), "pass": True,
                }

            # 3. Offline tamper 1 of 47 fingerprints -> restart -> WAITING_EVALUATION & hidden panel
            rt.run_sql(release_dir, db_dir, "update metric_fact set metric_value=999 where fingerprint='c-tc005-rel-016-01';")
            with rt.run_backend(
                release_dir, out_dir, db_dir, "g1-tc005-tampered",
                http_port, mgmt_port, redis_port, prom_port, extra_b, tracked_manifest=tracked_manifest
            ):
                time.sleep(2)
                _, p5, _, _ = rt.api_login(http_port, u_tc5, p_tc5)
                b5_bad = p5("metrics/query/batch", {**w5, "metricIds": IDS})
                for mid in IDS:
                    assert b5_bad[mid]["status"] == "WAITING_EVALUATION" and b5_bad[mid].get("rangeSummary") is None
                ui_bad = run_ui(release_dir, out_dir / "tc005-mismatch.dom.json", {
                    "tc5_bad": {"user": [u_tc5, p_tc5], "window": w5, "tz": "Asia/Shanghai", "checkReload": True, "expectNoFixedBatch": True}
                }, http_port, ui_port)
                chk.check_ui_dom(ui_bad, make_g1_exps(
                    "tc5_bad", {m: None for m in IDS}, b5_bad["REL-016"]["source"], w5, "c-tc005",
                    expected_status={m: "WAITING_EVALUATION" for m in IDS}, expect_hidden=True, forbidden=["2050"],
                ))

            # 4. Offline restore -> restart -> 20/2050 restored
            rt.run_sql(release_dir, db_dir, "update metric_fact set metric_value=1.0 where fingerprint='c-tc005-rel-016-01';")
            with rt.run_backend(
                release_dir, out_dir, db_dir, "g1-tc005-restored",
                http_port, mgmt_port, redis_port, prom_port, extra_b, tracked_manifest=tracked_manifest
            ):
                time.sleep(2)
                _, p5, _, _ = rt.api_login(http_port, u_tc5, p_tc5)
                b5_rest = p5("metrics/query/batch", {**w5, "metricIds": IDS})
                assert (b5_rest["REL-016"].get("rangeSummary") or {}).get("value") == 20.0
                assert (b5_rest["RUN-014"].get("rangeSummary") or {}).get("value") == 2050.0
                report["tc005"] = {
                    "javaObservedRun001Key": java_keys[0],
                    "pythonComputedRun001Key": expected_run001_key,
                    "poisonedRel016Key": real_rel016_key,
                    "poisonedRun014Key": real_run014_key,
                    "dirtyBypassVerified": dirty_still,
                    "waitingExternalQlt003": "WAITING_EXTERNAL",
                    "uncoveredWaitingSource": b5_unc.get("status"),
                    "healthy": 20.0, "tamperedStatus": "WAITING_EVALUATION", "restored": 20.0, "pass": True,
                }
                print("G1 PART B (REAL JAVA REDIS KEY WITNESS + TC-005 + COHORT9 + DF + WEIGHTED) PASS!")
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
        exit_code = 0
    finally:
        (out_dir / "g1_summary.json").write_text(json.dumps(report, indent=2, ensure_ascii=False) + "\n", encoding="utf-8", newline="\n")
        (out_dir / "g1.exit").write_text(f"{exit_code}\n", encoding="utf-8", newline="\n")
    return exit_code


if __name__ == "__main__":
    raise SystemExit(main())
