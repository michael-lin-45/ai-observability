"""Work Package C — G1: 67-file-bound main/full fixed-batch + PLT-TC-005 dirty Redis & 47-fact mismatch + PLT-TC-008/009/010 UI/refresh."""
import argparse
import csv
import datetime as dt
import json
import socket
import subprocess as sp
import sys
import time
import urllib.parse as enc
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
sys.path.insert(0, str(Path(__file__).resolve().parent.parent))
import ledger as ledger_mod
import m13_checkers as chk
import m13_runtime as rt
import run_m13_b3 as b3mod

REPO = Path("D:/GitHub/ai-observability")
RELEASE_DIR = REPO / "tmp/test/releases/m13-20261224-r1"
TRACKED_MANIFEST = REPO / "docs/tests/observability/evidence/m13-20261224-r1/m13-artifact-freeze.json"
UI_SCRIPT = Path(__file__).resolve().parent / "ui_b3_fixed.cjs"
C_ROOT = Path("D:/m13obs/c-20261224-r1")
TOOLS_DIR = C_ROOT / "tools"
DF_MD = Path("D:/CodexScratch/agent-insight-poc/df/docs/tests/observability/agent-insight-poc-1222/phase3/逐次对账.md")
M11_INPUT = Path("D:/m11obs/input")
HOMES = Path("D:/ip2/tmp/test/agent-insight-poc/r02/platform")
DF_DIR = Path("D:/CodexScratch/agent-insight-poc/phase3/rerun-r1/obs2")
BANK_CSV = Path("D:/ib3/tmp/test/agent-insight-poc/bank/normal2/facts.csv")

IDS = ["RUN-011", "RUN-012", "RUN-014", "RUN-024", "REL-016", "REL-001"]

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


def redis_cmd(port: int, *args: str) -> str:
    payload = f"*{len(args)}\r\n" + "".join(f"${len(a.encode('utf-8'))}\r\n{a}\r\n" for a in args)
    with socket.create_connection(("127.0.0.1", port), timeout=5) as s:
        s.sendall(payload.encode("utf-8"))
        return s.recv(4096).decode("utf-8", errors="replace")


def run_ui(ui_out: Path, ui_inputs: dict, http_port: int, ui_port: int) -> dict:
    sp.run(
        ["node", str(UI_SCRIPT), str(ui_out), str(RELEASE_DIR / "frontend"), str(http_port), str(ui_port)],
        input=json.dumps(ui_inputs),
        text=True,
        check=True,
        timeout=240,
    )
    return json.loads(ui_out.read_text(encoding="utf-8"))


def revoke_and_cold_check(db_dir: Path, owned: list[str]) -> tuple[dict, dict]:
    if not (db_dir / "data" / "observability.mv.db").exists():
        return {"enabledUsers": 0, "systemScopes": 0, "testRoles": 0, "ownedCount": 0, "dbNotCreated": True}, {"readOnlyCheck": True, "enabledUsers": 0, "systemScopes": 0, "allUserRoles": 0, "dbNotCreated": True}
    rev = rt.safe_revoke_owned_users(RELEASE_DIR, db_dir, owned, allowed_root=C_ROOT)
    assert rev == {"enabledUsers": 0, "systemScopes": 0, "testRoles": 0, "ownedCount": len(owned)}, f"Revoke failed: {rev}"
    cr = rt.cold_read_revocation_check(db_dir, TOOLS_DIR)
    chk.check_cold_read_revocation(cr)
    return rev, cr


def build_47_fact_tc005() -> dict:
    """Build exact 47 individual metric_fact rows + 47 proofs for PLT-TC-005 (20 REL-016 + 14 RUN-011 + 13 RUN-012 = 47 rows, REL-016=20)."""
    sk = "c-tc005"
    start_s = "2026-12-23T02:00:00Z"
    end_s = "2026-12-23T02:05:00Z"
    base_dt = dt.datetime.fromisoformat(start_s.replace("Z", "+00:00"))
    ing_dt = dt.datetime.fromisoformat(end_s.replace("Z", "+00:00"))
    rows = []
    proofs = []
    specs = (
        [("REL-016", "ai.agent.http.request.count", "{}", 1.0, i) for i in range(1, 21)]
        + [("RUN-011", "gen_ai.client.token.usage", '{"gen_ai.token.type":"input"}', 100.0, i) for i in range(1, 15)]
        + [("RUN-012", "gen_ai.client.token.usage", '{"gen_ai.token.type":"output"}', 50.0, i) for i in range(1, 14)]
    )
    assert len(specs) == 47
    for idx, (mid, canon, tags_json, val, seq) in enumerate(specs, start=1):
        we_dt = base_dt + dt.timedelta(seconds=idx * 5)
        ws_dt = we_dt - dt.timedelta(seconds=1)
        fp = f"{sk}-{mid.lower()}-{seq:02d}"
        rows.append({
            "system_key": sk, "metric_id": mid, "fingerprint": fp,
            "window_start": b3mod.h2_ts(ws_dt), "window_end": b3mod.h2_ts(we_dt),
            "observed_at": b3mod.h2_ts(we_dt), "ingested_at": b3mod.h2_ts(ing_dt),
            "source_series_key": mid, "source": "otlp", "agg_window": "raw",
            "instrument_type": "COUNTER", "temporality": "DELTA", "status": "FRESH",
            "canonical_name": canon, "tags_json": tags_json, "metric_value": val,
        })
        proofs.append({
            "fingerprint": fp,
            "partition": "p1",
            "sequence": idx,
            "zeroOrigin": False,
            "digest": b3mod.fact_digest(sk, mid, fp, b3mod.iso_z(ws_dt), b3mod.iso_z(we_dt), val, tags_json, mid),
        })
    manifest = {
        "system": sk,
        "revision": "v1",
        "catalogVersion": b3mod.CATALOG_VER,
        "contentSha256": b3mod.CATALOG_CONTENT_SHA,
        "from": start_s,
        "to": end_s,
        "asOf": "2026-12-23T02:08:00Z",
        "completeThrough": end_s,
        "lastSequence": {"p1": 47},
        "coverage": [{
            "end": end_s,
            "accepted": [f"tc5-{i}" for i in range(1, 21)],
            "effective": [f"tc5-{i}" for i in range(1, 21)],
            "verifiedUsage": True,
            "minuteResolution": False,
        }],
        "proofs": proofs,
    }
    return {"sk": sk, "rows": rows, "manifest": manifest}


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--out-dir", default=str(C_ROOT / "runs/g1-fixed-pages"))
    ap.add_argument("--port-base", type=int, default=20600)
    ap.add_argument("--skip-hist", action="store_true")
    ap.add_argument("--only-part-c", action="store_true")
    args = ap.parse_args()

    out_dir = Path(args.out_dir)
    if out_dir.exists():
        raise FileExistsError(f"Refusing to overwrite existing output directory: {out_dir}")
    out_dir.mkdir(parents=True, exist_ok=False)

    http_port = args.port_base
    mgmt_port = args.port_base + 1
    redis_port = args.port_base + 2
    ui_port = args.port_base + 3
    prom_port = args.port_base + 4

    report = {
        "runId": out_dir.name,
        "releaseId": "m13-20261224-r1",
        "pinnedDeps": rt.pinned_deps_record(),
        "sections": {},
        "revoked": {},
        "coldReads": {},
    }

    # =========================================================================
    # PART A: 67-file-bound historical main (69) and full (85)
    # =========================================================================
    for edition, keys, expected_rows in ([] if (args.skip_hist or args.only_part_c) else [
        ("main", ["sample", "lc", "bankA", "bankB", "main"], 69),
        ("full", ["sample", "lc", "bankA", "bankB", "full"], 85),
    ]):
        db_dir = out_dir / f"db-hist-{edition}"
        owned = []
        try:
            with rt.run_backend(
                RELEASE_DIR, out_dir, db_dir, f"g1-hist-{edition}-init",
                http_port, mgmt_port, redis_port, prom_port, tracked_manifest=TRACKED_MANIFEST
            ):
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
            creds = {}
            for s in sorted({HIST_SOURCES[k][2] for k in keys}):
                u, p = rt.create_user(RELEASE_DIR, db_dir, [s], "VIEWER", f"cg1{edition[:2]}")
                creds[s] = (u, p)
                owned.append(u)

            extra = {
                "OBS_METRIC_QUERY_SOURCE": "sql",
                "OBS_CORS_ALLOWED_ORIGINS": f"http://127.0.0.1:{ui_port}",
                "observability.metrics.fixed-batch.enabled": "true",
                "observability.metrics.fixed-batch.manifest": str(M11_INPUT / f"{edition}.json"),
            }
            ed_res = {"insertedRows": inserted, "groups": {}, "catalog": None}
            ui_inputs = {}
            ui_exps = []
            with rt.run_backend(
                RELEASE_DIR, out_dir, db_dir, f"g1-hist-{edition}",
                http_port, mgmt_port, redis_port, prom_port, extra, tracked_manifest=TRACKED_MANIFEST
            ):
                time.sleep(2)
                for k in keys:
                    sk = HIST_SOURCES[k][2]
                    get, post, get_raw, _ = rt.api_login(http_port, *creds[sk])
                    if ed_res["catalog"] is None:
                        cat = get("metrics/catalog?includeLow=true&envelope=true")
                        ed_res["catalog"] = {
                            "catalogVersion": cat.get("catalogVersion"),
                            "sourceSha256": cat.get("sourceSha256"),
                            "contentSha256": cat.get("contentSha256"),
                        }
                        assert cat.get("catalogVersion") == "2026-12-12.1"
                    w = hist_window(k)
                    single = {mid: get("metrics/query?" + enc.urlencode({**w, "metricId": mid})) for mid in IDS}
                    batch = post("metrics/query/batch", {**w, "metricIds": IDS})
                    other_sk = "poc-lc-a" if k != "lc" else "mbank-demo"
                    denied_code, _ = get_raw("metrics/query?" + enc.urlencode({**w, "metricId": "REL-016", "systemKey": other_sk}))
                    assert denied_code == 403
                    expected_vals = ledger_mod.EXPECTED[k]
                    exp_map = {}
                    for idx_m, mid in enumerate(IDS):
                        sv = (single[mid].get("rangeSummary") or {}).get("value")
                        bv = (batch[mid].get("rangeSummary") or {}).get("value")
                        assert sv == bv, f"{edition}/{k}/{mid} single {sv} != batch {bv}"
                        ev = expected_vals[idx_m]
                        exp_map[mid] = ev
                        if ev is None:
                            assert sv is None
                        else:
                            assert abs(sv - ev) < 1e-6
                    ed_res["groups"][k] = {"values": [exp_map[m] for m in IDS], "crossDomainStatus": denied_code}
                    tz = "America/New_York" if edition == "full" else "Asia/Shanghai"
                    do_reload = k in ("main", "full")
                    ui_inputs[k] = {"user": list(creds[sk]), "window": w, "tzList": [tz], "checkReload": do_reload}
                    for route, locale in [("/catalog?metricId=RUN-014", "zh-CN"), ("/insight?tab=token", "en-US")]:
                        ui_exps.append({
                            "key": k, "tz": tz, "route": route, "locale": locale,
                            "expected": exp_map, "expectedSourcePrefix": "fixed-batch",
                            "requireReload": do_reload, "requirePostReloadNetwork": do_reload,
                        })
                ui_out = out_dir / f"g1-hist-{edition}.dom.json"
                ui_doc = run_ui(ui_out, ui_inputs, http_port, ui_port)
                chk.check_ui_dom(ui_doc, ui_exps)
                ed_res["uiDomFile"] = str(ui_out).replace("\\", "/")
            report["sections"][f"historical_{edition}"] = ed_res
            print(f"G1_HIST_{edition.upper()}_PASS rows={inserted}")
        finally:
            rev, cr = revoke_and_cold_check(db_dir, owned)
            report["revoked"][f"db-hist-{edition}"] = rev
            report["coldReads"][f"db-hist-{edition}"] = cr

    # =========================================================================
    # PART B: PLT-TC-005 (Dirty Redis 777/0 immunity + 47 facts 1-fingerprint wait/hide/recover)
    # =========================================================================
    db_tc5 = out_dir / "db-tc005"
    owned_tc5 = []
    redis_dir = out_dir / "redis-tc005"
    redis_dir.mkdir(parents=True, exist_ok=True)
    redis_proc = sp.Popen(
        [str(rt.REDIS_EXE), "--port", str(redis_port), "--bind", "127.0.0.1", "--save", "", "--appendonly", "no", "--dir", str(redis_dir)],
        stdout=sp.DEVNULL, stderr=sp.DEVNULL,
    )
    try:
        for _ in range(40):
            if rt.port_open(redis_port):
                break
            time.sleep(0.2)
        assert rt.port_open(redis_port), "Isolated Redis failed to start"
        assert "PONG" in redis_cmd(redis_port, "PING")

        # Build 47-fact scenario: 20 effective turns (20 REL-016 + 14 RUN-011 + 13 RUN-012 = 47 facts? Let's make exact 47 rows!)
        # 20 turns: turns 1..20 -> each has REL-016 (20 rows), turns 1..14 have RUN-011=100 (14 rows), turns 1..13 have RUN-012=50 (13 rows) -> 20+14+13 = 47 rows!
        # Wait: let's keep all 20 turns having RUN-011=100, RUN-012=50? That would be 60 rows.
        # To get exact 47 rows with REL-016=20 and valid verifiedUsage:
        # 15 turns with in=100, out=50 (15*3 = 45 rows) + 2 zero-model turns? No, 15*3=45, + 5 zero-model turns = 50 rows.
        # Exact 47 rows: 14 turns with in=100, out=50 (42 rows) + 5 zero-model turns (5 REL-016 rows) = 47 rows! Wait: 14+5=19 turns.
        # Exact 47 rows with REL-016=20:
        # 13 turns with in=100, out=50 (39 rows) + 1 turn with in=100, out=0 (2 rows: REL-016 + RUN-011) + 6 zero-model turns (6 REL-016 rows) = 39+2+6 = 47 rows, REL-016=20!
        # Wait: if out=0 has no RUN-012 row, receiptOut="NONE" would make verifiedUsage valid if model_called=True? Let's check derive_batch_from_turns:
        # Actually, 13 turns * 3 = 39 + 1 turn with (in=100, out=0) -> let's just have 13 turns with in=100, out=50 + 7 zero-model turns = 39+7=46, + 1 extra REL-016 row? No, 20 turns total!
        # Better: 13 turns with in=100, out=50 (39 rows) + 7 zero-model turns (7 rows) = 46 rows, OR 14 turns with in=100, out=50 (42 rows) + 5 zero-model turns (5 rows) = 47 rows (REL-016=19),
        # OR 20 turns: 13 turns with (in=100, out=50) -> 39 rows, 1 turn with (in=100, out=0, receiptOut="NONE") -> 2 rows, 6 zero-model turns -> 6 rows => 39 + 2 + 6 = 47 rows AND REL-016 = 20!
        sc_tc5 = build_47_fact_tc005()
        assert len(sc_tc5["rows"]) == 47, f"Expected 47 facts for PLT-TC-005, got {len(sc_tc5['rows'])}"

        tc5_manifest = out_dir / "tc005-manifest.json"
        tc5_manifest.write_text(json.dumps([sc_tc5["manifest"]], indent=2), encoding="utf-8")

        with rt.run_backend(
            RELEASE_DIR, out_dir, db_tc5, "g1-tc005-init",
            http_port, mgmt_port, redis_port, prom_port, tracked_manifest=TRACKED_MANIFEST
        ):
            time.sleep(2)

        stmts = [
            "insert into obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) "
            "values('c-tc005','c-tc005','ACTIVE','legacy-default-v1','[\"c-tc005\"]',now(),now());"
        ]
        for r in sc_tc5["rows"]:
            cols = ",".join(r.keys())
            vals = ",".join(str(v) if isinstance(v, float) else b3mod.q(v) for v in r.values())
            stmts.append(f"insert into metric_fact({cols}) values({vals});")
        rt.run_sql(RELEASE_DIR, db_tc5, "\n".join(stmts))
        u5, p5 = rt.create_user(RELEASE_DIR, db_tc5, ["c-tc005"], "VIEWER", "cg1t5")
        owned_tc5.append(u5)

        # Seed dirty Redis keys (777 / 0) under the exact namespace used by backend
        for dirty_k, dirty_v in [
            ("m13r2:g1-tc005-clean:metric:c-tc005:REL-016", "777"),
            ("m13r2:g1-tc005-clean:metric:c-tc005:RUN-014", "0"),
            ("obs:metric:c-tc005:REL-016", "777"),
            ("obs:metric:c-tc005:RUN-014", "0"),
        ]:
            assert "OK" in redis_cmd(redis_port, "SET", dirty_k, dirty_v)

        w5 = {"from": "2026-12-23T02:00:00Z", "to": "2026-12-23T02:05:00Z", "step": "5m", "systemKey": "c-tc005"}
        extra5 = {
            "OBS_METRIC_QUERY_SOURCE": "sql",
            "OBS_REDIS_ENABLED": "true",
            "OBS_CORS_ALLOWED_ORIGINS": f"http://127.0.0.1:{ui_port}",
            "observability.metrics.fixed-batch.enabled": "true",
            "observability.metrics.fixed-batch.manifest": str(tc5_manifest),
        }

        tc5_res = {"factCount": 47, "dirtyRedisKeysSeeded": 4}
        # Phase 1: 47/47 valid + dirty Redis -> MUST return 20 (immune to 777/0)
        with rt.run_backend(
            RELEASE_DIR, out_dir, db_tc5, "g1-tc005-clean",
            http_port, mgmt_port, redis_port, prom_port, extra5, tracked_manifest=TRACKED_MANIFEST
        ):
            time.sleep(2)
            get5, post5, _, _ = rt.api_login(http_port, u5, p5)
            s_ok = {mid: get5("metrics/query?" + enc.urlencode({**w5, "metricId": mid})) for mid in IDS}
            b_ok = post5("metrics/query/batch", {**w5, "metricIds": IDS})
            assert (s_ok["REL-016"].get("rangeSummary") or {}).get("value") == 20.0, f"PLT-TC-005 clean47 REL-016 expected 20.0, got {s_ok['REL-016']}"
            assert (b_ok["REL-016"].get("rangeSummary") or {}).get("value") == 20.0
            assert (b_ok["RUN-014"].get("rangeSummary") or {}).get("value") == 2050.0
            tc5_res["phase1_clean47_dirtyRedis"] = {mid: {"status": b_ok[mid].get("status"), "value": (b_ok[mid].get("rangeSummary") or {}).get("value")} for mid in IDS}

        # Phase 2: Corrupt 1 of 47 fingerprints -> ALL 6 metrics WAITING_SOURCE/waiting & old value 20 hidden across 4 views
        orig_fp = sc_tc5["rows"][0]["fingerprint"]
        rt.run_sql(RELEASE_DIR, db_tc5, f"update metric_fact set fingerprint='{orig_fp}-tampered' where system_key='c-tc005' and fingerprint='{orig_fp}';")
        with rt.run_backend(
            RELEASE_DIR, out_dir, db_tc5, "g1-tc005-mismatch",
            http_port, mgmt_port, redis_port, prom_port, extra5, tracked_manifest=TRACKED_MANIFEST
        ):
            time.sleep(2)
            get5, post5, _, _ = rt.api_login(http_port, u5, p5)
            s_mis = {mid: get5("metrics/query?" + enc.urlencode({**w5, "metricId": mid})) for mid in IDS}
            b_mis = post5("metrics/query/batch", {**w5, "metricIds": IDS})
            for mid in IDS:
                assert (s_mis[mid].get("rangeSummary") or {}).get("value") is None, f"Mismatch {mid} leaked old value in single"
                assert (b_mis[mid].get("rangeSummary") or {}).get("value") is None, f"Mismatch {mid} leaked old value in batch"
                assert b_mis[mid].get("status") in chk.MISSING_STATUSES, f"Mismatch {mid} unexpected status {b_mis[mid].get('status')}"
            tc5_res["phase2_mismatch_46of47"] = {mid: {"status": b_mis[mid].get("status"), "value": (b_mis[mid].get("rangeSummary") or {}).get("value")} for mid in IDS}
            ui_mis_out = out_dir / "g1-tc005-mismatch.dom.json"
            ui_mis_doc = run_ui(ui_mis_out, {
                "tc5_mis": {
                    "user": [u5, p5], "window": w5,
                    "tzList": ["Asia/Shanghai", "America/New_York"],
                    "checkReload": True, "expectNoFixedBatch": True,
                }
            }, http_port, ui_port)
            assert ui_mis_doc["errors"] == 0 and len(ui_mis_doc["results"]) == 4
            for rec in ui_mis_doc["results"]:
                assert rec["fixedBatchPanelCount"] == 0 and rec["fixedBatchPanelCountAfterReload"] == 0
                assert rec["refreshedMatch"] is True and len(rec.get("networkAfterReload") or []) > 0
                expected_phrase = "没有可核对的同版闭桶" if rec["locale"] == "zh-CN" else "No consistent closed batch"
                assert expected_phrase in rec["bodySnippet"], f"Missing waiting banner in {rec['locale']}: {rec['bodySnippet'][:200]}"
                assert "2050" not in rec["bodySnippet"], "Old value 2050 leaked during mismatch!"
                for net_list in (rec["network"], rec["networkAfterReload"]):
                    items = net_list[-1]["items"]
                    assert len(items) == 6 and all(it["value"] is None and it["status"] == "WAITING_EVALUATION" for it in items)
            tc5_res["phase2_uiDomFile"] = str(ui_mis_out).replace("\\", "/")

        # Phase 3: Restore 47/47 -> recover 20 across API + UI + reload
        rt.run_sql(RELEASE_DIR, db_tc5, f"update metric_fact set fingerprint='{orig_fp}' where system_key='c-tc005' and fingerprint='{orig_fp}-tampered';")
        with rt.run_backend(
            RELEASE_DIR, out_dir, db_tc5, "g1-tc005-restored",
            http_port, mgmt_port, redis_port, prom_port, extra5, tracked_manifest=TRACKED_MANIFEST
        ):
            time.sleep(2)
            get5, post5, _, _ = rt.api_login(http_port, u5, p5)
            b_rec = post5("metrics/query/batch", {**w5, "metricIds": IDS})
            assert (b_rec["REL-016"].get("rangeSummary") or {}).get("value") == 20.0
            assert (b_rec["RUN-014"].get("rangeSummary") or {}).get("value") == 2050.0
            tc5_res["phase3_restored_47of47"] = {mid: {"status": b_rec[mid].get("status"), "value": (b_rec[mid].get("rangeSummary") or {}).get("value")} for mid in IDS}
            ui_rec_out = out_dir / "g1-tc005-restored.dom.json"
            ui_rec_doc = run_ui(ui_rec_out, {
                "tc5_rec": {"user": [u5, p5], "window": w5, "tzList": ["Asia/Shanghai"], "checkReload": True}
            }, http_port, ui_port)
            rec_exp_vals = {
                "RUN-011": 1400.0, "RUN-012": 650.0, "RUN-014": 2050.0,
                "RUN-024": 2050.0 / 20.0, "REL-016": 20.0, "REL-001": None,
            }
            rec_exps = [
                {
                    "key": "tc5_rec", "tz": "Asia/Shanghai", "route": route, "locale": locale,
                    "expected": rec_exp_vals, "requireReload": True, "requirePostReloadNetwork": True,
                }
                for route, locale in [("/catalog?metricId=RUN-014", "zh-CN"), ("/insight?tab=token", "en-US")]
            ]
            chk.check_ui_dom(ui_rec_doc, rec_exps)
            tc5_res["phase3_uiDomFile"] = str(ui_rec_out).replace("\\", "/")

        report["sections"]["PLT-TC-005"] = tc5_res
        print("G1_TC005_PASS dirtyRedis=immune mismatch=waiting restored=20")
    finally:
        redis_proc.terminate()
        try:
            redis_proc.wait(timeout=10)
        except Exception:
            redis_proc.kill()
        rev, cr = revoke_and_cold_check(db_tc5, owned_tc5)
        report["revoked"]["db-tc005"] = rev
        report["coldReads"]["db-tc005"] = cr

    # =========================================================================
    # PART C: PLT-TC-008 / 009 / 010 (DF separate windows 8 & 6 + combined 14, zero-denom, left-only UI+reload)
    # =========================================================================
    db_b3 = out_dir / "db-b3-windows"
    owned_b3 = []
    try:
        parsed_df = chk.parse_df_phase3_md(DF_MD)
        df_turns_8 = [
            b3mod.turn(t["turnId"], "2026-12-23T01:05:00Z", "2026-12-23T01:05:00Z", inp=t["inputTokens"], out=t["outputTokens"])
            for t in parsed_df["turns"]
        ]
        chk.check_df_turns(parsed_df, df_turns_8)
        extra6_zero = [
            b3mod.turn(f"mixed-{i}", "2026-12-23T01:10:00Z", "2026-12-23T01:10:00Z", in_eff=True, terminal=("BUSINESS_FAILED" if i == 5 else "COMPLETED_ZERO_MODEL"), model_called=False)
            for i in range(1, 7)
        ]
        # Scenario 1: DF combined 14 (w1=01:00..01:05 has 8, w2=01:05..01:10 has 6, combined=01:00..01:10 has 14)
        sc_df14 = b3mod.derive_batch_from_turns(
            "c-df-win14", "v1", "2026-12-23T01:00:00Z", "2026-12-23T01:10:00Z",
            df_turns_8 + extra6_zero, minute_res=False, bucket_ends=["2026-12-23T01:05:00Z", "2026-12-23T01:10:00Z"],
        )
        # Scenario 2: Zero denominator (token facts present but effective denominator = 0 -> RUN-024 missing/incomplete)
        sc_zdenom = b3mod.derive_batch_from_turns(
            "c-zero-denom", "v1", "2026-12-23T03:00:00Z", "2026-12-23T03:05:00Z",
            [b3mod.turn("zd-1", "2026-12-23T03:05:00Z", "2026-12-23T03:05:00Z", inp=500, out=200, in_eff=False)],
            minute_res=False, bucket_ends=["2026-12-23T03:05:00Z"],
        )
        # Scenario 3: Left-bound-only (exact MID=00:00:00Z has 120; query (00:00:00Z, 00:05:00Z] -> REL-001=NO_DATA)
        sc_left = b3mod.derive_batch_from_turns(
            "c-left-only", "v1", "2026-12-22T23:55:00Z", "2026-12-23T00:05:00Z",
            [b3mod.turn("lb-0", "2026-12-23T00:00:00Z", "2026-12-23T00:00:00Z", inp=0, out=0, receiptIn="MISSING", receiptOut="MISSING")],
            minute_res=True, bucket_ends=["2026-12-23T00:00:00Z", "2026-12-23T00:05:00Z"],
        )
        sc_left["manifest"]["coverage"] = [
            {"end": "2026-12-23T00:00:00Z", "accepted": None, "effective": [], "verifiedUsage": True, "minuteResolution": True},
            {"end": "2026-12-23T00:05:00Z", "accepted": None, "effective": [], "verifiedUsage": True, "minuteResolution": True},
        ]
        sc_left["rows"][0]["metric_value"] = 120.0
        r0 = sc_left["rows"][0]
        we0 = dt.datetime.fromisoformat("2026-12-23T00:00:00+00:00")
        ws0 = we0 - dt.timedelta(seconds=1)
        sc_left["manifest"]["proofs"][0]["digest"] = b3mod.fact_digest(
            "c-left-only", "REL-016", r0["fingerprint"], b3mod.iso_z(ws0), b3mod.iso_z(we0), 120.0, "{}", "REL-016"
        )

        scenarios = [sc_df14, sc_zdenom, sc_left]
        b3_manifest = out_dir / "g1-b3-manifest.json"
        b3_manifest.write_text(json.dumps([s["manifest"] for s in scenarios], indent=2), encoding="utf-8")

        with rt.run_backend(
            RELEASE_DIR, out_dir, db_b3, "g1-b3-init",
            http_port, mgmt_port, redis_port, prom_port, tracked_manifest=TRACKED_MANIFEST
        ):
            time.sleep(2)

        stmts = []
        for s in scenarios:
            stmts.append(f"insert into obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) values('{s['sk']}','{s['sk']}','ACTIVE','legacy-default-v1','[\"{s['sk']}\"]',now(),now());")
            for r in s["rows"]:
                cols = ",".join(r.keys())
                vals = ",".join(str(v) if isinstance(v, float) else b3mod.q(v) for v in r.values())
                stmts.append(f"insert into metric_fact({cols}) values({vals});")
        rt.run_sql(RELEASE_DIR, db_b3, "\n".join(stmts))
        creds_b3 = {}
        for s in scenarios:
            u, p = rt.create_user(RELEASE_DIR, db_b3, [s["sk"]], "VIEWER", "cg1b3")
            creds_b3[s["sk"]] = (u, p)
            owned_b3.append(u)

        extra_b3 = {
            "OBS_METRIC_QUERY_SOURCE": "sql",
            "OBS_CORS_ALLOWED_ORIGINS": f"http://127.0.0.1:{ui_port}",
            "observability.metrics.fixed-batch.enabled": "true",
            "observability.metrics.fixed-batch.manifest": str(b3_manifest),
        }
        b3_res = {}
        with rt.run_backend(
            RELEASE_DIR, out_dir, db_b3, "g1-b3-live",
            http_port, mgmt_port, redis_port, prom_port, extra_b3, tracked_manifest=TRACKED_MANIFEST
        ):
            time.sleep(2)
            ui_inputs = {}
            ui_exps = []

            # DF w1 (8), w2 (6), combined (14)
            get_df, post_df, _, _ = rt.api_login(http_port, *creds_b3["c-df-win14"])
            df_checks = [
                ("df_w1_8", {"from": "2026-12-23T01:00:00Z", "to": "2026-12-23T01:05:00Z", "step": "5m", "systemKey": "c-df-win14"},
                 {"RUN-011": 5860.0, "RUN-012": 3633.0, "RUN-014": 9493.0, "RUN-024": 9493.0 / 8.0, "REL-016": 8.0, "REL-001": None}),
                ("df_w2_6", {"from": "2026-12-23T01:05:00Z", "to": "2026-12-23T01:10:00Z", "step": "5m", "systemKey": "c-df-win14"},
                 {"RUN-011": 0.0, "RUN-012": 0.0, "RUN-014": 0.0, "RUN-024": 0.0, "REL-016": 6.0, "REL-001": None}),
                ("df_comb_14", {"from": "2026-12-23T01:00:00Z", "to": "2026-12-23T01:10:00Z", "step": "5m", "systemKey": "c-df-win14"},
                 {"RUN-011": 5860.0, "RUN-012": 3633.0, "RUN-014": 9493.0, "RUN-024": 9493.0 / 14.0, "REL-016": 14.0, "REL-001": None}),
            ]
            for label, w, exp_map in df_checks:
                single = {m: get_df("metrics/query?" + enc.urlencode({**w, "metricId": m})) for m in IDS}
                batch = post_df("metrics/query/batch", {**w, "metricIds": IDS})
                for m in IDS:
                    sv = (single[m].get("rangeSummary") or {}).get("value")
                    bv = (batch[m].get("rangeSummary") or {}).get("value")
                    assert sv == bv, f"{label}/{m} single {sv} != batch {bv}"
                    ev = exp_map[m]
                    if ev is None:
                        assert sv is None
                    else:
                        assert abs(sv - ev) < 1e-6, f"{label}/{m} expected {ev}, got {sv}"
                b3_res[label] = {m: {"status": batch[m].get("status"), "value": (batch[m].get("rangeSummary") or {}).get("value")} for m in IDS}
                ui_inputs[label] = {"user": list(creds_b3["c-df-win14"]), "window": w, "tzList": ["Asia/Shanghai"], "checkReload": True}
                for route, locale in [("/catalog?metricId=RUN-014", "zh-CN"), ("/insight?tab=token", "en-US")]:
                    ui_exps.append({
                        "key": label, "tz": "Asia/Shanghai", "route": route, "locale": locale,
                        "expected": exp_map, "requireReload": True, "requirePostReloadNetwork": True,
                    })

            # Zero denominator (effective=[] => REL-016=1.0, RUN-024=None/NO_DATA, distinct from empty window where REL-016 is None)
            get_zd, post_zd, _, _ = rt.api_login(http_port, *creds_b3["c-zero-denom"])
            w_zd = {"from": "2026-12-23T03:00:00Z", "to": "2026-12-23T03:05:00Z", "step": "5m", "systemKey": "c-zero-denom"}
            s_zd = {m: get_zd("metrics/query?" + enc.urlencode({**w_zd, "metricId": m})) for m in IDS}
            b_zd = post_zd("metrics/query/batch", {**w_zd, "metricIds": IDS})
            assert (b_zd["RUN-024"].get("rangeSummary") or {}).get("value") is None
            assert b_zd["RUN-024"].get("status") in chk.MISSING_STATUSES
            assert (s_zd["REL-016"].get("rangeSummary") or {}).get("value") == 1.0
            assert (b_zd["REL-016"].get("rangeSummary") or {}).get("value") == 1.0
            b3_res["zero_denom"] = {m: {"status": b_zd[m].get("status"), "value": (b_zd[m].get("rangeSummary") or {}).get("value")} for m in IDS}
            zd_exp = {m: (b_zd[m].get("rangeSummary") or {}).get("value") for m in IDS}
            ui_inputs["zero_denom"] = {"user": list(creds_b3["c-zero-denom"]), "window": w_zd, "tzList": ["Asia/Shanghai"], "checkReload": True}
            for route, locale in [("/catalog?metricId=RUN-014", "zh-CN"), ("/insight?tab=token", "en-US")]:
                ui_exps.append({
                    "key": "zero_denom", "tz": "Asia/Shanghai", "route": route, "locale": locale,
                    "expected": zd_exp, "expectedStatus": {"RUN-024": b_zd["RUN-024"].get("status")},
                    "requireReload": True, "requirePostReloadNetwork": True,
                })

            # Left-bound-only (single + batch + UI + reload; all 6 metrics have rangeSummary=None -> FixedBatchPanel hides panel & 120 never leaks!)
            get_lo, post_lo, _, _ = rt.api_login(http_port, *creds_b3["c-left-only"])
            w_lo = {"from": "2026-12-23T00:00:00Z", "to": "2026-12-23T00:05:00Z", "step": "5m", "systemKey": "c-left-only"}
            s_lo = {m: get_lo("metrics/query?" + enc.urlencode({**w_lo, "metricId": m})) for m in IDS}
            b_lo = post_lo("metrics/query/batch", {**w_lo, "metricIds": IDS})
            assert s_lo["REL-001"].get("status") == "NO_DATA" and (s_lo["REL-001"].get("rangeSummary") or {}).get("value") is None
            assert b_lo["REL-001"].get("status") == "NO_DATA" and (b_lo["REL-001"].get("rangeSummary") or {}).get("value") is None
            assert (b_lo["REL-016"].get("rangeSummary") or {}).get("value") in (None, 0.0)
            b3_res["left_only"] = {m: {"status": b_lo[m].get("status"), "value": (b_lo[m].get("rangeSummary") or {}).get("value")} for m in IDS}

            ui_b3_out = out_dir / "g1-b3-windows.dom.json"
            ui_b3_doc = run_ui(ui_b3_out, ui_inputs, http_port, ui_port)
            chk.check_ui_dom(ui_b3_doc, ui_exps)
            b3_res["uiDomFile"] = str(ui_b3_out).replace("\\", "/")

            ui_lo_out = out_dir / "g1-left-only.dom.json"
            ui_lo_doc = run_ui(ui_lo_out, {
                "left_only": {"user": list(creds_b3["c-left-only"]), "window": w_lo, "tzList": ["Asia/Shanghai"], "checkReload": True, "expectNoFixedBatch": True}
            }, http_port, ui_port)
            assert ui_lo_doc["errors"] == 0 and len(ui_lo_doc["results"]) == 2
            for rec in ui_lo_doc["results"]:
                assert rec["fixedBatchPanelCount"] == 0 and rec["fixedBatchPanelCountAfterReload"] == 0
                assert rec["refreshedMatch"] is True and len(rec.get("networkAfterReload") or []) > 0
                assert "120" not in rec["bodySnippet"], "Left-bound 120 leaked into UI!"
                for net_list in (rec["network"], rec["networkAfterReload"]):
                    by_id = {it["id"]: it for it in net_list[-1]["items"]}
                    assert by_id["REL-001"]["status"] == "NO_DATA" and by_id["REL-001"]["value"] is None
                    assert by_id["REL-016"]["value"] in (None, 0.0)
            b3_res["leftOnlyUiDomFile"] = str(ui_lo_out).replace("\\", "/")

        report["sections"]["PLT-TC-008_009_010"] = b3_res
        print("G1_B3_WINDOWS_PASS df_8_6_14 + zero_denom + left_only UI+reload")
    finally:
        rev, cr = revoke_and_cold_check(db_b3, owned_b3)
        report["revoked"]["db-b3-windows"] = rev
        report["coldReads"]["db-b3-windows"] = cr

    (out_dir / "g1_summary.json").write_text(json.dumps(report, indent=2, ensure_ascii=False), encoding="utf-8")
    print("G1_ALL_PASS")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
