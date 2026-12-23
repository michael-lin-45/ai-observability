"""M1.3-R3 B3 Targeted: Left-bound-only NO_DATA proof + DF per-turn ledger parsed directly from phase3/逐次对账.md."""
import argparse
import datetime as dt
import hashlib
import json
import sys
import time
import urllib.parse as enc
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import m13_checkers as chk
import m13_runtime as rt
import run_m13_b3 as b3mod

TRACKED_MANIFEST = Path("D:/GitHub/ai-observability/docs/tests/observability/evidence/m13-20261224-r1/m13-artifact-freeze.json")
DF_MD = Path("D:/CodexScratch/agent-insight-poc/df/docs/tests/observability/agent-insight-poc-1222/phase3/逐次对账.md")
IDS = ["RUN-011", "RUN-012", "RUN-014", "RUN-024", "REL-016", "REL-001"]


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--release-dir", default="D:/GitHub/ai-observability/tmp/test/releases/m13-20261224-r1")
    ap.add_argument("--out-dir", required=True)
    ap.add_argument("--run-id", default="r3-b3-leftonly")
    ap.add_argument("--port-base", type=int, default=20530)
    args = ap.parse_args()

    release_dir = Path(args.release_dir)
    out_dir = Path(args.out_dir)
    if out_dir.exists():
        raise FileExistsError(f"Refusing to overwrite {out_dir}")
    out_dir.mkdir(parents=True, exist_ok=False)

    http_port, mgmt_port, redis_port, prom_port = args.port_base, args.port_base + 1, args.port_base + 2, args.port_base + 4
    db_dir = out_dir / "db-b3"
    owned_users = []
    report = {"runId": args.run_id, "releaseId": "m13-20261224-r1", "pinnedDeps": rt.pinned_deps_record()}

    try:
        # 1. Parse DF 8 turns / 16 receipts directly from phase3/逐次对账.md (zero hardcoding!)
        parsed_df = chk.parse_df_phase3_md(DF_MD)
        df_turns_8 = [
            b3mod.turn(
                t["turnId"], "2026-12-23T01:05:00Z", "2026-12-23T01:05:00Z",
                inp=t["inputTokens"], out=t["outputTokens"],
            )
            for t in parsed_df["turns"]
        ]
        chk.check_df_turns(parsed_df, df_turns_8)

        # Build left-only scenario: batch spans [23:55, 00:05] with 1 real fact at exact MID=00:00:00Z (120),
        # then query (00:00:00Z, 00:05:00Z] where 00:00:00Z is the exact left bound -> REL-001 MUST be NO_DATA!
        sc_left_only = b3mod.derive_batch_from_turns(
            "b3-left-only", "v1", "2026-12-22T23:55:00Z", "2026-12-23T00:05:00Z",
            [b3mod.turn("lb-only-0", "2026-12-23T00:00:00Z", "2026-12-23T00:00:00Z", inp=0, out=0, receiptIn="MISSING", receiptOut="MISSING")],
            minute_res=True, bucket_ends=["2026-12-23T00:00:00Z", "2026-12-23T00:05:00Z"],
        )
        # Match FixedBatchQueryTest.d95MergesMinuteEndpointsBeforeTakingPeak: accepted=None on left-only batch
        sc_left_only["manifest"]["coverage"] = [
            {"end": "2026-12-23T00:00:00Z", "accepted": None, "effective": [], "verifiedUsage": True, "minuteResolution": True},
            {"end": "2026-12-23T00:05:00Z", "accepted": None, "effective": [], "verifiedUsage": True, "minuteResolution": True},
        ]
        # Set the left-bound row value to 120.0 and recompute its digest so batch proof is 100% valid!
        sc_left_only["rows"][0]["metric_value"] = 120.0
        r0 = sc_left_only["rows"][0]
        we0 = dt.datetime.fromisoformat("2026-12-23T00:00:00+00:00")
        ws0 = we0 - dt.timedelta(seconds=1)
        sc_left_only["manifest"]["proofs"][0]["digest"] = b3mod.fact_digest(
            "b3-left-only", "REL-016", r0["fingerprint"], b3mod.iso_z(ws0), b3mod.iso_z(we0), 120.0, "{}", "REL-016"
        )

        # Build corrected DF orig8 & zero14 from parsed_df
        unacc = b3mod.turn("unaccepted-1", "2026-12-23T01:10:00Z", "2026-12-23T01:10:00Z", accepted=False, in_eff=False, terminal="REJECTED_UNACCEPTED", model_called=False, receiptIn="NONE", receiptOut="NONE")
        extra6_orig = [b3mod.turn(f"mixed-{i}", "2026-12-23T01:10:00Z", "2026-12-23T01:10:00Z", in_eff=False, terminal=("BUSINESS_FAILED" if i == 5 else "COMPLETED_ZERO_MODEL"), model_called=False) for i in range(1, 7)]
        extra6_zero = [b3mod.turn(f"mixed-{i}", "2026-12-23T01:10:00Z", "2026-12-23T01:10:00Z", in_eff=True, terminal=("BUSINESS_FAILED" if i == 5 else "COMPLETED_ZERO_MODEL"), model_called=False) for i in range(1, 7)]
        sc_df_orig = b3mod.derive_batch_from_turns("b3-df-orig8-r3", "v1", "2026-12-23T01:00:00Z", "2026-12-23T01:10:00Z", df_turns_8 + extra6_orig + [unacc], minute_res=False, bucket_ends=["2026-12-23T01:05:00Z", "2026-12-23T01:10:00Z"])
        sc_df_zero = b3mod.derive_batch_from_turns("b3-df-zero14-r3", "v1", "2026-12-23T01:00:00Z", "2026-12-23T01:10:00Z", df_turns_8 + extra6_zero + [unacc], minute_res=False, bucket_ends=["2026-12-23T01:05:00Z", "2026-12-23T01:10:00Z"])

        scenarios = [sc_left_only, sc_df_orig, sc_df_zero]
        (out_dir / "b3-r3-turn-ledger.json").write_text(json.dumps({
            "dfSourcePath": parsed_df["sourcePath"],
            "dfSourceSha256": parsed_df["sourceSha256"],
            "scenarios": {s["sk"]: {"turns": s["turns"], "excludedTurns": s["excludedTurns"]} for s in scenarios},
        }, indent=2, ensure_ascii=False), encoding="utf-8")

        manifest_path = out_dir / "b3-r3-manifest.json"
        manifest_path.write_text(json.dumps([s["manifest"] for s in scenarios], indent=2), encoding="utf-8")

        with rt.run_backend(release_dir, out_dir, db_dir, f"{args.run_id}-init", http_port, mgmt_port, redis_port, prom_port, tracked_manifest=TRACKED_MANIFEST):
            time.sleep(2)

        stmts = []
        for s in scenarios:
            stmts.append(f"insert into obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) values('{s['sk']}','{s['sk']}','ACTIVE','legacy-default-v1','[\"{s['sk']}\"]',now(),now());")
            for r in s["rows"]:
                cols = ",".join(r.keys())
                vals = ",".join(str(v) if isinstance(v, float) else b3mod.q(v) for v in r.values())
                stmts.append(f"insert into metric_fact({cols}) values({vals});")
            if "extraLeftBoundRow" in s:
                we_s, val = s["extraLeftBoundRow"]
                we_dt = dt.datetime.fromisoformat(we_s.replace("Z", "+00:00"))
                ws_dt = we_dt - dt.timedelta(seconds=1)
                ing_dt = dt.datetime.fromisoformat("2026-12-23T00:05:00Z".replace("Z", "+00:00"))
                stmts.append(
                    f"insert into metric_fact(system_key,metric_id,fingerprint,window_start,window_end,observed_at,ingested_at,source_series_key,source,agg_window,instrument_type,temporality,status,canonical_name,tags_json,metric_value) "
                    f"values('{s['sk']}','REL-016','{s['sk']}-leftbound-120','{b3mod.h2_ts(ws_dt)}','{b3mod.h2_ts(we_dt)}','{b3mod.h2_ts(we_dt)}','{b3mod.h2_ts(ing_dt)}','REL-016','otlp','raw','COUNTER','DELTA','FRESH','ai.agent.http.request.count','{{}}',{val});"
                )
        rt.run_sql(release_dir, db_dir, "\n".join(stmts))
        creds = {}
        for s in scenarios:
            u, p = rt.create_user(release_dir, db_dir, [s["sk"]], "VIEWER", "r3b3")
            creds[s["sk"]] = (u, p)
            owned_users.append(u)

        extra = {
            "OBS_METRIC_QUERY_SOURCE": "sql",
            "observability.metrics.fixed-batch.enabled": "true",
            "observability.metrics.fixed-batch.manifest": str(manifest_path),
        }
        res_map = {}
        with rt.run_backend(release_dir, out_dir, db_dir, args.run_id, http_port, mgmt_port, redis_port, prom_port, extra, tracked_manifest=TRACKED_MANIFEST):
            time.sleep(2)
            # Check b3-left-only: REL-001 MUST be NO_DATA (value None), and 120 MUST NOT leak into REL-016!
            get_lo, post_lo, _, _ = rt.api_login(http_port, *creds["b3-left-only"])
            w_lo = {"from": "2026-12-23T00:00:00Z", "to": "2026-12-23T00:05:00Z", "step": "5m", "systemKey": "b3-left-only"}
            q_lo = post_lo("metrics/query/batch", {**w_lo, "metricIds": IDS})
            assert q_lo["REL-001"].get("status") == "NO_DATA" and (q_lo["REL-001"].get("rangeSummary") or {}).get("value") is None, f"Left-only REL-001 expected NO_DATA: {q_lo['REL-001']}"
            assert (q_lo["REL-016"].get("rangeSummary") or {}).get("value") in (None, 0.0), f"Left-bound 120 leaked into REL-016: {q_lo['REL-016']}"
            res_map["b3-left-only"] = {mid: {"status": q_lo[mid].get("status"), "value": (q_lo[mid].get("rangeSummary") or {}).get("value")} for mid in IDS}

            # Check corrected DF orig8 & zero14
            for sk, exp_avg in [("b3-df-orig8-r3", 9493.0 / 8.0), ("b3-df-zero14-r3", 9493.0 / 14.0)]:
                _, post_df, _, _ = rt.api_login(http_port, *creds[sk])
                w_df = {"from": "2026-12-23T01:00:00Z", "to": "2026-12-23T01:10:00Z", "step": "5m", "systemKey": sk}
                q_df = post_df("metrics/query/batch", {**w_df, "metricIds": IDS})
                assert abs((q_df["RUN-024"].get("rangeSummary") or {}).get("value") - exp_avg) < 1e-6
                assert (q_df["RUN-011"].get("rangeSummary") or {}).get("value") == 5860.0
                assert (q_df["RUN-012"].get("rangeSummary") or {}).get("value") == 3633.0
                res_map[sk] = {mid: {"status": q_df[mid].get("status"), "value": (q_df[mid].get("rangeSummary") or {}).get("value")} for mid in IDS}

        report["results"] = res_map
        print("R3_B3_TARGETED_PASS")
    finally:
        rev = rt.safe_revoke_owned_users(release_dir, db_dir, owned_users)
        report["revoked"] = rev
        (out_dir / "b3_r3_summary.json").write_text(json.dumps(report, indent=2, ensure_ascii=False), encoding="utf-8")
        assert rev == {"enabledUsers": 0, "systemScopes": 0, "testRoles": 0, "ownedCount": len(owned_users)}


if __name__ == "__main__":
    main()
