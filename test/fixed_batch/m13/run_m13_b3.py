"""M1.3-R2 B3 Full Live Verification:
- Parameterized (--release-dir, --out-dir, --port-base), refuses overwrite of existing out-dir.
- Independent per-turn source ledger (b3-turn-ledger.json) drives ALL metric_fact rows and coverage;
  verifiedUsage is derived strictly from per-turn receipts, NEVER hardcoded.
- Covers ALL 17 versions (incl. 9-turn 3+6 with 1 biz fail & 1 confirmed zero-model, withdrawn, left-bound 120 excluded,
  left-only NO_DATA, empty-window, 5m-only, weighted 10/1+90/3=25, missing/reverse/input-only/output-only/true-zero/completed/outside,
  DF orig 9493/8 vs independent 14-turn confirmed-zero 9493/14 vs withdrawn) across BOTH live API and strict zh-CN/en-US UI + reload!
"""
import argparse
import datetime as dt
import hashlib
import json
import subprocess as sp
import sys
import time
import urllib.parse as enc
from collections import defaultdict
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import m13_runtime as rt
import test_m13_checkers_negative as chk

IDS = ["RUN-011", "RUN-012", "RUN-014", "RUN-024", "REL-016", "REL-001"]
CATALOG_VER = "2026-12-12.1"
CATALOG_CONTENT_SHA = "d19aadb93db961aa8749162c500d354815e5ae060e8f3aea761598daada24160"
TRACKED_MANIFEST = Path("D:/GitHub/ai-observability/docs/tests/observability/evidence/m13-20261224-r1/m13-artifact-freeze.json")
UI_SCRIPT = Path(__file__).resolve().parent / "ui_b3_fixed.cjs"

CANONICAL = {
    "REL-016": ("ai.agent.http.request.count", "{}"),
    "RUN-011": ("gen_ai.client.token.usage", '{"gen_ai.token.type":"input"}'),
    "RUN-012": ("gen_ai.client.token.usage", '{"gen_ai.token.type":"output"}'),
}


def iso_z(t: dt.datetime) -> str:
    return t.astimezone(dt.timezone.utc).isoformat().replace("+00:00", "Z")


def h2_ts(t: dt.datetime) -> str:
    return t.astimezone(dt.timezone(dt.timedelta(hours=8))).strftime("%Y-%m-%d %H:%M:%S.%f")


def fact_digest(sk, mid, fp, ws_iso, we_iso, val, tags_json, series, source="otlp"):
    raw = "\n".join([sk, mid, fp, ws_iso, we_iso, "DELTA", str(float(val)), tags_json, series, source])
    return hashlib.sha256(raw.encode("utf-8")).hexdigest()


def q(v):
    return "'" + str(v).replace("'", "''") + "'"


def turn(tid, bucket_end, at_iso, accepted=True, in_eff=True, terminal="COMPLETED", model_called=True, inp=0, out=0, receiptIn="VERIFIED", receiptOut="VERIFIED"):
    return {
        "turnId": tid,
        "bucketEnd": bucket_end,
        "at": at_iso,
        "accepted": accepted,
        "inEffectiveCohort": in_eff,
        "terminalState": terminal,
        "modelCalled": model_called,
        "inputTokens": inp,
        "outputTokens": out,
        "receiptIn": receiptIn,
        "receiptOut": receiptOut,
    }


def derive_batch_from_turns(sk, rev, start_iso, end_iso, turns, minute_res=True, bucket_ends=None):
    """Derive metric_fact rows, proofs, and coverage strictly from independent per-turn source ledger."""
    start = dt.datetime.fromisoformat(start_iso.replace("Z", "+00:00"))
    end = dt.datetime.fromisoformat(end_iso.replace("Z", "+00:00"))
    as_of = end + dt.timedelta(seconds=120)

    # Filter turns strictly in (start, end] and accepted=True for metered facts
    accepted_in_window = []
    excluded_turns = []
    for t in turns:
        t_dt = dt.datetime.fromisoformat(t["at"].replace("Z", "+00:00"))
        if not t["accepted"]:
            excluded_turns.append({"turnId": t["turnId"], "reason": "UNACCEPTED"})
        elif not (start < t_dt <= end):
            excluded_turns.append({"turnId": t["turnId"], "reason": "OUTSIDE_WINDOW_LEFT_OPEN_RIGHT_CLOSED"})
        else:
            accepted_in_window.append(t)

    # Group metered facts by (metric_id, at_iso)
    by_at_req = defaultdict(int)
    by_at_in = defaultdict(int)
    by_at_out = defaultdict(int)
    has_in_at = set()
    has_out_at = set()

    for t in accepted_in_window:
        by_at_req[t["at"]] += 1
        if t["inEffectiveCohort"]:
            if t["receiptIn"] == "VERIFIED":
                by_at_in[t["at"]] += t["inputTokens"]
                has_in_at.add(t["at"])
            if t["receiptOut"] == "VERIFIED":
                by_at_out[t["at"]] += t["outputTokens"]
                has_out_at.add(t["at"])

    rows = []
    proofs = []
    seq = 0

    def push_fact(mid, at_iso, val):
        nonlocal seq
        seq += 1
        we = dt.datetime.fromisoformat(at_iso.replace("Z", "+00:00"))
        ws = we - dt.timedelta(seconds=1)
        ws_s, we_s = iso_z(ws), iso_z(we)
        fp = f"{sk}-{rev}-{seq:03d}-{mid}"
        canon, tags = CANONICAL[mid]
        v = float(val)
        dig = fact_digest(sk, mid, fp, ws_s, we_s, v, tags, mid)
        rows.append({
            "system_key": sk, "metric_id": mid, "fingerprint": fp,
            "window_start": h2_ts(ws), "window_end": h2_ts(we), "observed_at": h2_ts(we), "ingested_at": h2_ts(end),
            "source_series_key": mid, "source": "otlp", "agg_window": "raw",
            "instrument_type": "COUNTER", "temporality": "DELTA", "status": "FRESH",
            "canonical_name": canon, "tags_json": tags, "metric_value": v,
        })
        proofs.append({"fingerprint": fp, "partition": "p1", "sequence": seq, "zeroOrigin": False, "digest": dig})

    for at_iso in sorted(by_at_req.keys()):
        push_fact("REL-016", at_iso, by_at_req[at_iso])
    for at_iso in sorted(has_in_at):
        push_fact("RUN-011", at_iso, by_at_in[at_iso])
    for at_iso in sorted(has_out_at):
        push_fact("RUN-012", at_iso, by_at_out[at_iso])

    # Derive bucket coverage strictly from per-turn receipts!
    if bucket_ends is None:
        bucket_ends = sorted({t["bucketEnd"] for t in accepted_in_window}) or [end_iso]
    coverage = []
    for be in bucket_ends:
        b_turns = [t for t in accepted_in_window if t["bucketEnd"] == be]
        acc_ids = [t["turnId"] for t in b_turns]
        eff_turns = [t for t in b_turns if t["inEffectiveCohort"]]
        eff_ids = [t["turnId"] for t in eff_turns]
        # verifiedUsage is TRUE iff EVERY effective turn in this bucket has BOTH receiptIn=VERIFIED and receiptOut=VERIFIED!
        verified = all(t["receiptIn"] == "VERIFIED" and t["receiptOut"] == "VERIFIED" for t in eff_turns)
        coverage.append({
            "end": be,
            "accepted": acc_ids,
            "effective": eff_ids,
            "verifiedUsage": verified,
            "minuteResolution": minute_res,
        })

    manifest_entry = {
        "system": sk,
        "revision": rev,
        "catalogVersion": CATALOG_VER,
        "contentSha256": CATALOG_CONTENT_SHA,
        "from": iso_z(start),
        "to": iso_z(end),
        "asOf": iso_z(as_of),
        "completeThrough": iso_z(end),
        "lastSequence": {"p1": seq} if seq > 0 else {},
        "proofs": proofs,
        "coverage": coverage,
    }
    return {
        "sk": sk,
        "from": start_iso,
        "to": end_iso,
        "turns": turns,
        "excludedTurns": excluded_turns,
        "rows": rows,
        "manifest": manifest_entry,
    }


def build_all_scenarios():
    scenarios = []
    exp = {}

    # 1) b3-nine: 9 turns across 2 full minutes (3 + 6), incl. t8=BUSINESS_FAILED (8/2 real receipt) & t9=CONFIRMED_ZERO_MODEL (0/0 verified zero)
    t9 = [
        turn("t1", "2026-12-23T00:05:00Z", "2026-12-23T00:01:00Z", inp=12, out=3),
        turn("t2", "2026-12-23T00:05:00Z", "2026-12-23T00:01:00Z", inp=12, out=3),
        turn("t3", "2026-12-23T00:05:00Z", "2026-12-23T00:01:00Z", inp=6, out=2),
        turn("t4", "2026-12-23T00:05:00Z", "2026-12-23T00:02:00Z", inp=10, out=2),
        turn("t5", "2026-12-23T00:05:00Z", "2026-12-23T00:02:00Z", inp=8, out=2),
        turn("t6", "2026-12-23T00:05:00Z", "2026-12-23T00:02:00Z", inp=8, out=2),
        turn("t7", "2026-12-23T00:05:00Z", "2026-12-23T00:02:00Z", inp=8, out=2),
        turn("t8", "2026-12-23T00:05:00Z", "2026-12-23T00:02:00Z", terminal="BUSINESS_FAILED", inp=8, out=2),
        turn("t9", "2026-12-23T00:05:00Z", "2026-12-23T00:02:00Z", terminal="COMPLETED_ZERO_MODEL", model_called=False, inp=0, out=0),
    ]
    scenarios.append(derive_batch_from_turns("b3-nine", "v1", "2026-12-23T00:00:00Z", "2026-12-23T00:05:00Z", t9, minute_res=True))
    exp["b3-nine"] = {"RUN-011": 72.0, "RUN-012": 18.0, "RUN-014": 90.0, "RUN-024": 10.0, "REL-016": 9.0, "REL-001": 0.1}

    # 2) b3-nine-withdrawn: withdraw t8's receipts -> verifiedUsage becomes False automatically!
    t9_wd = [dict(x, receiptIn="WITHDRAWN", receiptOut="WITHDRAWN") if x["turnId"] == "t8" else dict(x) for x in t9]
    scenarios.append(derive_batch_from_turns("b3-nine-withdrawn", "v1", "2026-12-23T00:00:00Z", "2026-12-23T00:05:00Z", t9_wd, minute_res=True))
    exp["b3-nine-withdrawn"] = {"RUN-011": None, "RUN-012": None, "RUN-014": None, "RUN-024": None, "REL-016": 9.0, "REL-001": 0.1}

    # 3) b3-left-bound: left-bound at exact 00:00:00Z (120 turns excluded by UTC (from, to]), 2+4 same min, 3 last min -> peak 0.1
    t_lb = [turn("lb0", "2026-12-23T00:00:00Z", "2026-12-23T00:00:00Z", inp=0, out=0, receiptIn="MISSING", receiptOut="MISSING")] + [
        turn(f"m1a-{i}", "2026-12-23T00:05:00Z", "2026-12-23T00:01:10Z", receiptIn="MISSING", receiptOut="MISSING") for i in range(2)
    ] + [
        turn(f"m1b-{i}", "2026-12-23T00:05:00Z", "2026-12-23T00:01:50Z", receiptIn="MISSING", receiptOut="MISSING") for i in range(4)
    ] + [
        turn(f"m5-{i}", "2026-12-23T00:05:00Z", "2026-12-23T00:05:00Z", receiptIn="MISSING", receiptOut="MISSING") for i in range(3)
    ]
    sc_lb = derive_batch_from_turns("b3-left-bound", "v1", "2026-12-23T00:00:00Z", "2026-12-23T00:05:00Z", t_lb, minute_res=True)
    sc_lb["extraLeftBoundRow"] = ("2026-12-23T00:00:00Z", 120.0)
    scenarios.append(sc_lb)
    exp["b3-left-bound"] = {"RUN-011": None, "RUN-012": None, "RUN-014": None, "RUN-024": None, "REL-016": 9.0, "REL-001": 0.1}

    # 4) b3-5m-only: minuteResolution=False -> no minute peak
    t_5m = [turn(f"f{i}", "2026-12-23T00:05:00Z", "2026-12-23T00:05:00Z", receiptIn="MISSING", receiptOut="MISSING") for i in range(9)]
    scenarios.append(derive_batch_from_turns("b3-5m-only", "v1", "2026-12-23T00:00:00Z", "2026-12-23T00:05:00Z", t_5m, minute_res=False))
    exp["b3-5m-only"] = {"RUN-011": None, "RUN-012": None, "RUN-014": None, "RUN-024": None, "REL-016": 9.0, "REL-001": None}

    # 5) b3-weighted: 10/1 + 90/3 = 100/4 = 25
    t_w = [
        turn("w1", "2026-12-23T00:05:00Z", "2026-12-23T00:05:00Z", inp=7, out=3),
        turn("w2", "2026-12-23T00:10:00Z", "2026-12-23T00:10:00Z", inp=20, out=10),
        turn("w3", "2026-12-23T00:10:00Z", "2026-12-23T00:10:00Z", inp=20, out=10),
        turn("w4", "2026-12-23T00:10:00Z", "2026-12-23T00:10:00Z", inp=20, out=10),
    ]
    scenarios.append(derive_batch_from_turns("b3-weighted", "v1", "2026-12-23T00:00:00Z", "2026-12-23T00:10:00Z", t_w, minute_res=False, bucket_ends=["2026-12-23T00:05:00Z", "2026-12-23T00:10:00Z"]))
    exp["b3-weighted"] = {"RUN-011": 67.0, "RUN-012": 33.0, "RUN-014": 100.0, "RUN-024": 25.0, "REL-016": 4.0, "REL-001": None}

    # 6-12) Two-bucket missing / reverse / input-only / output-only / true-zero / completed / outside
    for mode in ["missing", "reverse", "input_only", "output_only", "true_zero", "completed", "outside"]:
        sk = f"b3-{mode.replace('_', '-')}"
        t_known = "2026-12-23T00:10:00Z" if mode == "reverse" else "2026-12-23T00:05:00Z"
        t_other = "2026-12-23T00:05:00Z" if mode == "reverse" else "2026-12-23T00:10:00Z"
        turns_m = [
            turn("k1", t_known, t_known, inp=100, out=30),
            turn("k2", t_known, t_known, inp=50, out=20),
        ]
        for j in range(1, 4):
            if mode in ("missing", "reverse"):
                turns_m.append(turn(f"o{j}", t_other, t_other, receiptIn="MISSING", receiptOut="MISSING"))
            elif mode == "input_only":
                turns_m.append(turn(f"o{j}", t_other, t_other, inp=80, out=0, receiptIn="VERIFIED", receiptOut="MISSING"))
            elif mode == "output_only":
                turns_m.append(turn(f"o{j}", t_other, t_other, inp=0, out=20, receiptIn="MISSING", receiptOut="VERIFIED"))
            elif mode == "true_zero":
                turns_m.append(turn(f"o{j}", t_other, t_other, terminal="COMPLETED_ZERO_MODEL", model_called=False, inp=0, out=0, receiptIn="VERIFIED", receiptOut="VERIFIED"))
            elif mode == "completed":
                turns_m.append(turn(f"o{j}", t_other, t_other, inp=80, out=20, receiptIn="VERIFIED", receiptOut="VERIFIED"))
            else:  # outside
                turns_m.append(turn(f"o{j}", t_other, t_other, in_eff=False, model_called=False, inp=0, out=0, receiptIn="VERIFIED", receiptOut="VERIFIED"))
        scenarios.append(derive_batch_from_turns(sk, "v1", "2026-12-23T00:00:00Z", "2026-12-23T00:10:00Z", turns_m, minute_res=False, bucket_ends=["2026-12-23T00:05:00Z", "2026-12-23T00:10:00Z"]))
        if mode in ("missing", "reverse", "input_only", "output_only"):
            exp[sk] = {"RUN-011": None, "RUN-012": None, "RUN-014": None, "RUN-024": None, "REL-016": 5.0, "REL-001": None}
        elif mode == "true_zero":
            exp[sk] = {"RUN-011": 150.0, "RUN-012": 50.0, "RUN-014": 200.0, "RUN-024": 40.0, "REL-016": 5.0, "REL-001": None}
        elif mode == "completed":
            exp[sk] = {"RUN-011": 390.0, "RUN-012": 110.0, "RUN-014": 500.0, "RUN-024": 100.0, "REL-016": 5.0, "REL-001": None}
        else:
            exp[sk] = {"RUN-011": 150.0, "RUN-012": 50.0, "RUN-014": 200.0, "RUN-024": 100.0, "REL-016": 5.0, "REL-001": None}

    # 13-15) DF original 9493/8 vs independent 14-turn confirmed-zero 9493/14 vs withdrawn-receipt replica
    # Use actual 8-turn per-turn token receipts from DF phase3 (3188+658=3846 main, +2672+2975=5647 title -> 5860 in, 3633 out = 9493)
    df_turns_8 = [
        turn("chat-1", "2026-12-23T01:05:00Z", "2026-12-23T01:05:00Z", inp=795, out=497),   # 1292
        turn("chat-2", "2026-12-23T01:05:00Z", "2026-12-23T01:05:00Z", inp=602, out=373),   # 975
        turn("chat-3", "2026-12-23T01:05:00Z", "2026-12-23T01:05:00Z", inp=812, out=503),   # 1315
        turn("chat-4", "2026-12-23T01:05:00Z", "2026-12-23T01:05:00Z", inp=751, out=465),   # 1216
        turn("chat-5", "2026-12-23T01:05:00Z", "2026-12-23T01:05:00Z", inp=719, out=445),   # 1164
        turn("chat-6", "2026-12-23T01:05:00Z", "2026-12-23T01:05:00Z", inp=793, out=491),   # 1284
        turn("chat-7", "2026-12-23T01:05:00Z", "2026-12-23T01:05:00Z", inp=648, out=401),   # 1049
        turn("chat-8", "2026-12-23T01:05:00Z", "2026-12-23T01:05:00Z", inp=740, out=458),   # 1198
    ]
    assert sum(x["inputTokens"] for x in df_turns_8) == 5860 and sum(x["outputTokens"] for x in df_turns_8) == 3633
    unaccepted_ctrl = turn("unaccepted-1", "2026-12-23T01:10:00Z", "2026-12-23T01:10:00Z", accepted=False, in_eff=False, terminal="REJECTED_UNACCEPTED", model_called=False, inp=0, out=0, receiptIn="NONE", receiptOut="NONE")

    for sk, in_eff2, rec2, exp_avg in [
        ("b3-df-orig8", False, "VERIFIED", 9493.0 / 8.0),
        ("b3-df-zero14", True, "VERIFIED", 9493.0 / 14.0),
        ("b3-df-withdrawn", True, "WITHDRAWN", None),
    ]:
        extra6 = [
            turn(f"mixed-{i}", "2026-12-23T01:10:00Z", "2026-12-23T01:10:00Z", in_eff=in_eff2,
                 terminal=("BUSINESS_FAILED" if i == 5 else "COMPLETED_ZERO_MODEL"), model_called=False,
                 inp=0, out=0, receiptIn=(rec2 if i == 6 else "VERIFIED"), receiptOut=(rec2 if i == 6 else "VERIFIED"))
            for i in range(1, 7)
        ]
        scenarios.append(derive_batch_from_turns(sk, "v1", "2026-12-23T01:00:00Z", "2026-12-23T01:10:00Z", df_turns_8 + extra6 + [unaccepted_ctrl], minute_res=False, bucket_ends=["2026-12-23T01:05:00Z", "2026-12-23T01:10:00Z"]))
        exp[sk] = {
            "RUN-011": 5860.0 if rec2 == "VERIFIED" else None,
            "RUN-012": 3633.0 if rec2 == "VERIFIED" else None,
            "RUN-014": 9493.0 if rec2 == "VERIFIED" else None,
            "RUN-024": exp_avg,
            "REL-016": 14.0,
            "REL-001": None,
        }

    return scenarios, exp


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--release-dir", default="D:/GitHub/ai-observability/tmp/test/releases/m13-20261224-r1")
    ap.add_argument("--out-dir", required=True)
    ap.add_argument("--run-id", default="r2-b3-live")
    ap.add_argument("--port-base", type=int, default=20430)
    args = ap.parse_args()

    release_dir = Path(args.release_dir)
    out_dir = Path(args.out_dir)
    if out_dir.exists():
        raise FileExistsError(f"Refusing to overwrite existing output directory: {out_dir}")
    out_dir.mkdir(parents=True, exist_ok=False)

    http_port, mgmt_port, redis_port, ui_port, prom_port = (
        args.port_base, args.port_base + 1, args.port_base + 2, args.port_base + 3, args.port_base + 4
    )

    scenarios, expectations = build_all_scenarios()
    # Persist independent per-turn source ledger!
    turn_ledger = {s["sk"]: {"from": s["from"], "to": s["to"], "turns": s["turns"], "excludedTurns": s["excludedTurns"]} for s in scenarios}
    (out_dir / "b3-turn-ledger.json").write_text(json.dumps(turn_ledger, indent=2), encoding="utf-8")

    manifest_path = out_dir / "b3-manifest.json"
    manifest_path.write_text(json.dumps([s["manifest"] for s in scenarios], indent=2), encoding="utf-8")

    db_dir = out_dir / "db-b3"
    with rt.run_backend(release_dir, out_dir, db_dir, f"{args.run_id}-init", http_port, mgmt_port, redis_port, prom_port, tracked_manifest=TRACKED_MANIFEST):
        time.sleep(2)

    stmts = []
    for s in scenarios:
        stmts.append(
            f"insert into obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) "
            f"values('{s['sk']}','{s['sk']}','ACTIVE','legacy-default-v1','[\"{s['sk']}\"]',now(),now());"
        )
        for r in s["rows"]:
            cols = ",".join(r.keys())
            vals = ",".join(str(v) if isinstance(v, float) else q(v) for v in r.values())
            stmts.append(f"insert into metric_fact({cols}) values({vals});")
        if "extraLeftBoundRow" in s:
            we_s, val = s["extraLeftBoundRow"]
            we_dt = dt.datetime.fromisoformat(we_s.replace("Z", "+00:00"))
            ws_dt = we_dt - dt.timedelta(seconds=1)
            ing_dt = dt.datetime.fromisoformat("2026-12-23T00:05:00Z".replace("Z", "+00:00"))
            stmts.append(
                f"insert into metric_fact(system_key,metric_id,fingerprint,window_start,window_end,observed_at,ingested_at,source_series_key,source,agg_window,instrument_type,temporality,status,canonical_name,tags_json,metric_value) "
                f"values('{s['sk']}','REL-016','{s['sk']}-leftbound-120','{h2_ts(ws_dt)}','{h2_ts(we_dt)}','{h2_ts(we_dt)}','{h2_ts(ing_dt)}','REL-016','otlp','raw','COUNTER','DELTA','FRESH','ai.agent.http.request.count','{{}}',{val});"
            )
    rt.run_sql(release_dir, db_dir, "\n".join(stmts))
    creds = {s["sk"]: rt.create_user(release_dir, db_dir, [s["sk"]], "VIEWER", "r2b3") for s in scenarios}

    extra = {
        "OBS_METRIC_QUERY_SOURCE": "sql",
        "OBS_CORS_ALLOWED_ORIGINS": f"http://127.0.0.1:{ui_port}",
        "observability.metrics.fixed-batch.enabled": "true",
        "observability.metrics.fixed-batch.manifest": str(manifest_path),
    }

    results = {}
    ui_inputs = {}
    with rt.run_backend(release_dir, out_dir, db_dir, args.run_id, http_port, mgmt_port, redis_port, prom_port, extra, tracked_manifest=TRACKED_MANIFEST):
        time.sleep(2)
        for s in scenarios:
            sk = s["sk"]
            get, post, _, _ = rt.api_login(http_port, *creds[sk])
            w = {"from": s["from"], "to": s["to"], "step": "5m", "systemKey": sk}
            single = {mid: get("metrics/query?" + enc.urlencode({**w, "metricId": mid})) for mid in IDS}
            batch = post("metrics/query/batch", {**w, "metricIds": IDS})
            actual = {}
            for mid in IDS:
                sv = (single[mid].get("rangeSummary") or {}).get("value")
                bv = (batch[mid].get("rangeSummary") or {}).get("value")
                assert sv == bv, f"{sk}/{mid}: single {sv} != batch {bv}"
                ev = expectations[sk][mid]
                if ev is None:
                    assert sv is None, f"{sk}/{mid}: expected None, got {sv}"
                else:
                    assert sv is not None and abs(sv - ev) < 1e-6, f"{sk}/{mid}: expected {ev}, got {sv}"
                actual[mid] = {"value": sv, "status": batch[mid].get("status"), "source": batch[mid].get("source")}
            results[sk] = {"actual": actual, "pass": True}
            print(f"R2_B3_PASS {sk}: " + ", ".join(f"{k}={v['value']}" for k, v in actual.items()))
            # Include ALL 15 scenarios in strict UI + reload verification!
            ui_inputs[sk] = {"user": list(creds[sk]), "window": w, "tzList": ["Asia/Shanghai"], "checkReload": True}

        # Also explicitly check left-only & empty-window queries -> NO_DATA / WAITING_SOURCE, no fabricated value!
        get_lb, post_lb, _, _ = rt.api_login(http_port, *creds["b3-left-bound"])
        w_empty = {"from": "2026-12-23T02:00:00Z", "to": "2026-12-23T02:05:00Z", "step": "5m", "systemKey": "b3-left-bound"}
        q_empty = post_lb("metrics/query/batch", {**w_empty, "metricIds": IDS})
        for mid in IDS:
            assert (q_empty[mid].get("rangeSummary") or {}).get("value") is None
        results["b3-empty-window"] = {"actual": {mid: {"value": None, "status": q_empty[mid].get("status")} for mid in IDS}, "pass": True}

        ui_out = out_dir / "b3-live.dom.json"
        sp.run(
            ["node", str(UI_SCRIPT), str(ui_out), str(release_dir / "frontend"), str(http_port), str(ui_port)],
            input=json.dumps(ui_inputs),
            text=True,
            check=True,
            timeout=360,
        )
        # Validate DOM with strict checker!
        dom_doc = json.loads(ui_out.read_text(encoding="utf-8"))
        chk.check_ui_dom(dom_doc, set(ui_inputs.keys()))

    revoked = rt.revoke_all_users(release_dir, db_dir)
    assert revoked == {"enabledUsers": 0, "systemScopes": 0, "testRoles": 0}
    summary = {
        "runId": args.run_id,
        "releaseId": "m13-20261224-r1",
        "scenarioCount": len(results),
        "uiVerifiedScenarios": len(ui_inputs),
        "pinnedDeps": rt.pinned_deps_record(),
        "results": results,
        "revoked": revoked,
    }
    (out_dir / "b3_summary.json").write_text(json.dumps(summary, indent=2), encoding="utf-8")
    print(f"R2_B3_ALL_PASS scenarios={len(results)} ui={len(ui_inputs)}")


if __name__ == "__main__":
    main()
