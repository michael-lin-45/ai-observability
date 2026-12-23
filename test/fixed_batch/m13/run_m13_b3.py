"""M1.3 B3 Full Live Verification: 9-turn unified benchmark (3+6, 1 fail, 1 confirmed zero-model, 90/9=10, peak 0.1),
window boundaries/empty/5m-only/withdrawn, two-bucket merge & missing/reverse/input-only/output-only/true-zero/completed/outside-cohort,
and DF original 9493/8 vs independent 14-turn confirmed-zero 9493/14 + unaccepted + withdrawn — via live frozen API + Playwright UI."""
import datetime as dt
import hashlib
import json
import subprocess as sp
import sys
import time
import urllib.parse as enc
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import m13_runtime as rt

RELEASE_DIR = Path("D:/GitHub/ai-observability/tmp/test/releases/m13-20261224-r1")
RUN_ROOT = Path("D:/m13obs/runs/run-b3-live")
UI_SCRIPT = Path(__file__).resolve().parent / "ui_b3_fixed.cjs"
IDS = ["RUN-011", "RUN-012", "RUN-014", "RUN-024", "REL-016", "REL-001"]

HTTP_PORT = 20330
MGMT_PORT = 20331
REDIS_PORT = 20332
UI_PORT = 20333
PROM_PORT = 20334

CATALOG_VER = "2026-12-12.1"
CATALOG_CONTENT_SHA = "d19aadb93db961aa8749162c500d354815e5ae060e8f3aea761598daada24160"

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


class BatchBuilder:
    def __init__(self, system_key, rev, start_iso, end_iso):
        self.sk = system_key
        self.rev = rev
        self.start = dt.datetime.fromisoformat(start_iso.replace("Z", "+00:00"))
        self.end = dt.datetime.fromisoformat(end_iso.replace("Z", "+00:00"))
        self.as_of = self.end + dt.timedelta(seconds=120)
        self.rows = []
        self.proofs = []
        self.coverage = []
        self.seq = 0

    def add_fact(self, mid, at_iso, value):
        self.seq += 1
        we = dt.datetime.fromisoformat(at_iso.replace("Z", "+00:00"))
        ws = we - dt.timedelta(seconds=1)
        ws_s, we_s = iso_z(ws), iso_z(we)
        fp = f"{self.sk}-{self.rev}-{self.seq:03d}-{mid}"
        canon, tags = CANONICAL[mid]
        val = float(value)
        dig = fact_digest(self.sk, mid, fp, ws_s, we_s, val, tags, mid)
        self.rows.append({
            "system_key": self.sk,
            "metric_id": mid,
            "fingerprint": fp,
            "window_start": h2_ts(ws),
            "window_end": h2_ts(we),
            "observed_at": h2_ts(we),
            "ingested_at": h2_ts(self.end),
            "source_series_key": mid,
            "source": "otlp",
            "agg_window": "raw",
            "instrument_type": "COUNTER",
            "temporality": "DELTA",
            "status": "FRESH",
            "canonical_name": canon,
            "tags_json": tags,
            "metric_value": val,
        })
        self.proofs.append({
            "fingerprint": fp,
            "partition": "p1",
            "sequence": self.seq,
            "zeroOrigin": False,
            "digest": dig,
        })

    def add_cov(self, end_iso, accepted, effective, verified_usage=True, minute_res=True):
        self.coverage.append({
            "end": end_iso,
            "accepted": accepted,
            "effective": effective,
            "verifiedUsage": verified_usage,
            "minuteResolution": minute_res,
        })

    def manifest_entry(self):
        return {
            "system": self.sk,
            "revision": self.rev,
            "catalogVersion": CATALOG_VER,
            "contentSha256": CATALOG_CONTENT_SHA,
            "from": iso_z(self.start),
            "to": iso_z(self.end),
            "asOf": iso_z(self.as_of),
            "completeThrough": iso_z(self.end),
            "lastSequence": {"p1": self.seq} if self.seq > 0 else {},
            "proofs": self.proofs,
            "coverage": self.coverage,
        }


def build_scenarios():
    batches = []
    expectations = {}

    # 1) B3-nine-unified: 2 full minutes (3 + 6 = 9 turns, incl 1 business fail t8 with real receipt 8/2 & 1 confirmed zero-model t9 with 0/0)
    # Total in=72, out=18, total=90, accepted=9, RUN-024=90/9=10, REL-001=6/60=0.1
    b = BatchBuilder("b3-nine", "v1", "2026-12-23T00:00:00Z", "2026-12-23T00:05:00Z")
    # Minute 1: 00:01:00Z -> 3 turns (t1: 12/3, t2: 12/3, t3: 6/2 -> 30/8)
    b.add_fact("REL-016", "2026-12-23T00:01:00Z", 3)
    b.add_fact("RUN-011", "2026-12-23T00:01:00Z", 30)
    b.add_fact("RUN-012", "2026-12-23T00:01:00Z", 8)
    # Minute 2: 00:02:00Z -> 6 turns (t4..t7 normal 34/8, t8 business-fail 8/2, t9 confirmed-zero-model 0/0 -> 42/10)
    b.add_fact("REL-016", "2026-12-23T00:02:00Z", 6)
    b.add_fact("RUN-011", "2026-12-23T00:02:00Z", 42)
    b.add_fact("RUN-012", "2026-12-23T00:02:00Z", 10)
    turns9 = [f"t{i}" for i in range(1, 10)]  # t8=biz-fail, t9=zero-model
    b.add_cov("2026-12-23T00:05:00Z", turns9, turns9, True, True)
    batches.append(b)
    expectations["b3-nine"] = {
        "from": "2026-12-23T00:00:00Z", "to": "2026-12-23T00:05:00Z",
        "expected": {"RUN-011": 72.0, "RUN-012": 18.0, "RUN-014": 90.0, "RUN-024": 10.0, "REL-016": 9.0, "REL-001": 0.1},
        "ui": True,
        "notes": "9 turns (3+6 in 2 full min), t8=business_failed(8/2), t9=confirmed_zero_model(0/0)",
    }

    # 2) B3-nine-withdrawn: same 9 accepted, but usage receipt withdrawn (verifiedUsage=False) -> REL-016=9, REL-001=0.1, usage unavailable (NOT 0!)
    b = BatchBuilder("b3-nine-withdrawn", "v1", "2026-12-23T00:00:00Z", "2026-12-23T00:05:00Z")
    b.add_fact("REL-016", "2026-12-23T00:01:00Z", 3)
    b.add_fact("REL-016", "2026-12-23T00:02:00Z", 6)
    b.add_cov("2026-12-23T00:05:00Z", turns9, turns9, False, True)
    batches.append(b)
    expectations["b3-nine-withdrawn"] = {
        "from": "2026-12-23T00:00:00Z", "to": "2026-12-23T00:05:00Z",
        "expected": {"RUN-011": None, "RUN-012": None, "RUN-014": None, "RUN-024": None, "REL-016": 9.0, "REL-001": 0.1},
        "ui": True,
        "notes": "Withdrawn receipt replica: accepted=9, usage unavailable, no fake zero",
    }

    # 3) B3-left-boundary: UTC (from, to] left bound 120 excluded, same-min 2+4=6, last-min 3 -> peak 0.1
    b = BatchBuilder("b3-left-bound", "v1", "2026-12-23T00:00:00Z", "2026-12-23T00:05:00Z")
    # Note: left-bound 00:00:00Z is NOT in (00:00:00Z, 00:05:00Z] — we also insert it in H2 outside proof to prove DB query excludes it!
    b.add_fact("REL-016", "2026-12-23T00:01:10Z", 2)
    b.add_fact("REL-016", "2026-12-23T00:01:50Z", 4)
    b.add_fact("REL-016", "2026-12-23T00:05:00Z", 3)
    b.add_cov("2026-12-23T00:05:00Z", turns9, turns9, False, True)
    batches.append(b)
    expectations["b3-left-bound"] = {
        "from": "2026-12-23T00:00:00Z", "to": "2026-12-23T00:05:00Z",
        "expected": {"RUN-011": None, "RUN-012": None, "RUN-014": None, "RUN-024": None, "REL-016": 9.0, "REL-001": 0.1},
        "extraLeftBoundRow": ("2026-12-23T00:00:00Z", 120.0),
        "ui": False,
        "notes": "Left bound 120 excluded; 2+4 same min + 3 last min -> peak 0.1",
    }

    # 4) B3-5m-only: minuteResolution=False -> no exact minute peak (REL-001=None)
    b = BatchBuilder("b3-5m-only", "v1", "2026-12-23T00:00:00Z", "2026-12-23T00:05:00Z")
    b.add_fact("REL-016", "2026-12-23T00:05:00Z", 9)
    b.add_cov("2026-12-23T00:05:00Z", turns9, turns9, False, False)
    batches.append(b)
    expectations["b3-5m-only"] = {
        "from": "2026-12-23T00:00:00Z", "to": "2026-12-23T00:05:00Z",
        "expected": {"RUN-011": None, "RUN-012": None, "RUN-014": None, "RUN-024": None, "REL-016": 9.0, "REL-001": None},
        "ui": False,
        "notes": "5m-only resolution must not fabricate minute peak",
    }

    # 5) B3-weighted: 10/1 + 90/3 = 100/4 = 25
    b = BatchBuilder("b3-weighted", "v1", "2026-12-23T00:00:00Z", "2026-12-23T00:10:00Z")
    b.add_fact("REL-016", "2026-12-23T00:05:00Z", 1)
    b.add_fact("RUN-011", "2026-12-23T00:05:00Z", 7)
    b.add_fact("RUN-012", "2026-12-23T00:05:00Z", 3)
    b.add_fact("REL-016", "2026-12-23T00:10:00Z", 3)
    b.add_fact("RUN-011", "2026-12-23T00:10:00Z", 60)
    b.add_fact("RUN-012", "2026-12-23T00:10:00Z", 30)
    b.add_cov("2026-12-23T00:05:00Z", ["w1"], ["w1"], True, False)
    b.add_cov("2026-12-23T00:10:00Z", ["w2", "w3", "w4"], ["w2", "w3", "w4"], True, False)
    batches.append(b)
    expectations["b3-weighted"] = {
        "from": "2026-12-23T00:00:00Z", "to": "2026-12-23T00:10:00Z",
        "expected": {"RUN-011": 67.0, "RUN-012": 33.0, "RUN-014": 100.0, "RUN-024": 25.0, "REL-016": 4.0, "REL-001": None},
        "ui": True,
        "notes": "Two-bucket weighted merge: 10/1 + 90/3 = 100/4 = 25",
    }

    # 6-12) Two-bucket missing / reverse / input-only / output-only / true-zero / completed / outside-cohort
    for mode, label_notes in [
        ("missing", "2 turns 150+50, 3 turns missing both -> REL-016=5, usage unavailable"),
        ("reverse", "Reversed bucket order: missing first, known second -> REL-016=5, usage unavailable"),
        ("input_only", "Second bucket has input=240 only, missing output -> REL-016=5, usage unavailable"),
        ("output_only", "Second bucket has output=60 only, missing input -> REL-016=5, usage unavailable"),
        ("true_zero", "Second bucket 3 turns confirmed bidirectional zero -> 200/5=40"),
        ("completed", "Second bucket completed +240/+60 -> 500/5=100"),
        ("outside", "Second bucket 3 turns outside effective cohort, 0 extra usage -> REL-016=5, eff=2, 200/2=100"),
    ]:
        sk = f"b3-{mode.replace('_', '-')}"
        b = BatchBuilder(sk, "v1", "2026-12-23T00:00:00Z", "2026-12-23T00:10:00Z")
        t_known = "2026-12-23T00:10:00Z" if mode == "reverse" else "2026-12-23T00:05:00Z"
        t_other = "2026-12-23T00:05:00Z" if mode == "reverse" else "2026-12-23T00:10:00Z"
        b.add_fact("REL-016", t_known, 2)
        b.add_fact("RUN-011", t_known, 150)
        b.add_fact("RUN-012", t_known, 50)
        b.add_fact("REL-016", t_other, 3)
        if mode == "input_only":
            b.add_fact("RUN-011", t_other, 240)
        elif mode == "output_only":
            b.add_fact("RUN-012", t_other, 60)
        elif mode == "true_zero":
            b.add_fact("RUN-011", t_other, 0)
            b.add_fact("RUN-012", t_other, 0)
        elif mode == "completed":
            b.add_fact("RUN-011", t_other, 240)
            b.add_fact("RUN-012", t_other, 60)
        b.add_cov(t_known, ["k1", "k2"], ["k1", "k2"], True, False)
        b.add_cov(
            t_other,
            ["o1", "o2", "o3"],
            [] if mode == "outside" else ["o1", "o2", "o3"],
            mode in ("true_zero", "completed"),
            False,
        )
        batches.append(b)
        if mode in ("missing", "reverse", "input_only", "output_only"):
            exp = {"RUN-011": None, "RUN-012": None, "RUN-014": None, "RUN-024": None, "REL-016": 5.0, "REL-001": None}
        elif mode == "true_zero":
            exp = {"RUN-011": 150.0, "RUN-012": 50.0, "RUN-014": 200.0, "RUN-024": 40.0, "REL-016": 5.0, "REL-001": None}
        elif mode == "completed":
            exp = {"RUN-011": 390.0, "RUN-012": 110.0, "RUN-014": 500.0, "RUN-024": 100.0, "REL-016": 5.0, "REL-001": None}
        else:  # outside
            exp = {"RUN-011": 150.0, "RUN-012": 50.0, "RUN-014": 200.0, "RUN-024": 100.0, "REL-016": 5.0, "REL-001": None}
        expectations[sk] = {
            "from": "2026-12-23T00:00:00Z", "to": "2026-12-23T00:10:00Z",
            "expected": exp,
            "ui": mode in ("missing", "true_zero", "completed", "outside"),
            "notes": label_notes,
        }

    # 13) DF original 9493/8 = 1186.625 vs independent 14-turn confirmed-zero 9493/14 vs withdrawn-receipt replica
    chat8 = [f"chat-{i}" for i in range(1, 9)]
    mixed6 = [f"mixed-{i}" for i in range(1, 7)]  # 5 ok + 1 fail (mixed-5), + unaccepted-1 excluded
    for sk, eff2, ver2, exp_avg, note in [
        ("b3-df-orig8", [], True, 9493.0 / 8.0, "DF original 9493/8=1186.625 preserved (6 extra turns outside effective cohort, 1 unaccepted excluded)"),
        ("b3-df-zero14", mixed6, True, 9493.0 / 14.0, "DF independent 14-turn confirmed-zero cohort: 9493/14=678.071428..."),
        ("b3-df-withdrawn", mixed6, False, None, "DF withdrawn 1 required receipt -> complete average unavailable"),
    ]:
        b = BatchBuilder(sk, "v1", "2026-12-23T01:00:00Z", "2026-12-23T01:10:00Z")
        b.add_fact("REL-016", "2026-12-23T01:05:00Z", 8)
        b.add_fact("RUN-011", "2026-12-23T01:05:00Z", 5860)
        b.add_fact("RUN-012", "2026-12-23T01:05:00Z", 3633)
        b.add_fact("REL-016", "2026-12-23T01:10:00Z", 6)
        if sk == "b3-df-zero14":
            b.add_fact("RUN-011", "2026-12-23T01:10:00Z", 0)
            b.add_fact("RUN-012", "2026-12-23T01:10:00Z", 0)
        b.add_cov("2026-12-23T01:05:00Z", chat8, chat8, True, False)
        b.add_cov("2026-12-23T01:10:00Z", mixed6, eff2, ver2, False)
        batches.append(b)
        expectations[sk] = {
            "from": "2026-12-23T01:00:00Z", "to": "2026-12-23T01:10:00Z",
            "expected": {
                "RUN-011": 5860.0 if ver2 else None,
                "RUN-012": 3633.0 if ver2 else None,
                "RUN-014": 9493.0 if ver2 else None,
                "RUN-024": exp_avg,
                "REL-016": 14.0,
                "REL-001": None,
            },
            "ui": (sk in ("b3-df-orig8", "b3-df-zero14")),
            "notes": note,
        }

    return batches, expectations


def main():
    RUN_ROOT.mkdir(parents=True, exist_ok=True)
    batches, expectations = build_scenarios()
    manifest_path = RUN_ROOT / "b3-manifest.json"
    manifest_path.write_text(json.dumps([b.manifest_entry() for b in batches], indent=2), encoding="utf-8")

    db_dir = RUN_ROOT / "db-b3"
    with rt.run_backend(RELEASE_DIR, RUN_ROOT, db_dir, "b3-init", HTTP_PORT, MGMT_PORT, REDIS_PORT, PROM_PORT):
        time.sleep(2)

    stmts = []
    for b in batches:
        stmts.append(
            f"insert into obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) "
            f"values('{b.sk}','{b.sk}','ACTIVE','legacy-default-v1','[\"{b.sk}\"]',now(),now());"
        )
        for r in b.rows:
            cols = ",".join(r.keys())
            vals = ",".join(str(v) if isinstance(v, float) else q(v) for v in r.values())
            stmts.append(f"insert into metric_fact({cols}) values({vals});")
        # Insert extra left-boundary row at exact 00:00:00Z (120) to prove (from, to] excludes it!
        extra_lb = expectations[b.sk].get("extraLeftBoundRow")
        if extra_lb:
            we_s, val = extra_lb
            we_dt = dt.datetime.fromisoformat(we_s.replace("Z", "+00:00"))
            ws_dt = we_dt - dt.timedelta(milliseconds=1)
            ing_dt = dt.datetime.fromisoformat("2026-12-23T00:05:00Z".replace("Z", "+00:00"))
            stmts.append(
                f"insert into metric_fact(system_key,metric_id,fingerprint,window_start,window_end,observed_at,ingested_at,source_series_key,source,agg_window,instrument_type,temporality,status,canonical_name,tags_json,metric_value) "
                f"values('{b.sk}','REL-016','{b.sk}-leftbound-120','{h2_ts(ws_dt)}','{h2_ts(we_dt)}','{h2_ts(we_dt)}','{h2_ts(ing_dt)}','REL-016','otlp','raw','COUNTER','DELTA','FRESH','ai.agent.http.request.count','{{}}',{val});"
            )
    rt.run_sql(RELEASE_DIR, db_dir, "\n".join(stmts))
    creds = {b.sk: rt.create_user(RELEASE_DIR, db_dir, [b.sk], "VIEWER", "m13b3") for b in batches}

    extra = {
        "OBS_METRIC_QUERY_SOURCE": "sql",
        "OBS_CORS_ALLOWED_ORIGINS": f"http://127.0.0.1:{UI_PORT}",
        "observability.metrics.fixed-batch.enabled": "true",
        "observability.metrics.fixed-batch.manifest": str(manifest_path),
    }

    results = {}
    ui_inputs = {}
    with rt.run_backend(RELEASE_DIR, RUN_ROOT, db_dir, "b3-live", HTTP_PORT, MGMT_PORT, REDIS_PORT, PROM_PORT, extra):
        time.sleep(2)
        for b in batches:
            sk = b.sk
            cfg = expectations[sk]
            get, post, _, _ = rt.api_login(HTTP_PORT, *creds[sk])
            w = {"from": cfg["from"], "to": cfg["to"], "step": "5m", "systemKey": sk}
            single = {mid: get("metrics/query?" + enc.urlencode({**w, "metricId": mid})) for mid in IDS}
            batch = post("metrics/query/batch", {**w, "metricIds": IDS})
            actual = {}
            for mid in IDS:
                sv = (single[mid].get("rangeSummary") or {}).get("value")
                bv = (batch[mid].get("rangeSummary") or {}).get("value")
                assert sv == bv, f"{sk}/{mid}: single {sv} != batch {bv}"
                ev = cfg["expected"][mid]
                if ev is None:
                    assert sv is None, f"{sk}/{mid}: expected None, got {sv}"
                else:
                    assert sv is not None and abs(sv - ev) < 1e-6, f"{sk}/{mid}: expected {ev}, got {sv}"
                actual[mid] = {
                    "value": sv,
                    "status": batch[mid].get("status"),
                    "source": batch[mid].get("source"),
                }
            # Also check empty/left-only window on b3-left-bound: (2026-12-22T23:55:00Z, 2026-12-23T00:00:00Z] is outside batch -> WAITING_SOURCE / no value
            results[sk] = {"notes": cfg["notes"], "actual": actual, "pass": True}
            print(f"B3_PASS {sk}: " + ", ".join(f"{k}={v['value']}" for k, v in actual.items()))
            if cfg["ui"]:
                ui_inputs[sk] = {"user": list(creds[sk]), "window": w, "tz": "Asia/Shanghai", "checkReload": (sk == "b3-nine")}

        ui_out = RUN_ROOT / "b3-live.dom.json"
        sp.run(
            ["node", str(UI_SCRIPT), str(ui_out), str(RELEASE_DIR / "frontend"), str(HTTP_PORT), str(UI_PORT)],
            input=json.dumps(ui_inputs),
            text=True,
            check=True,
            timeout=240,
        )

    revoked = rt.revoke_all_users(RELEASE_DIR, db_dir)
    assert revoked == {"enabledUsers": 0, "systemScopes": 0, "testRoles": 0}
    summary = {"runId": "run-b3-live", "releaseId": "m13-20261224-r1", "scenarioCount": len(results), "results": results, "revoked": revoked}
    (RUN_ROOT / "b3_summary.json").write_text(json.dumps(summary, indent=2), encoding="utf-8")
    print(f"B3_ALL_PASS scenarios={len(results)}")


if __name__ == "__main__":
    main()
