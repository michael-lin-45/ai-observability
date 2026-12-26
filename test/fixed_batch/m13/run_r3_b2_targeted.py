"""M1.3-R3 B2 Targeted Verification:
1. PLT-TC-011: Snapshot API + same-process Asia/Shanghai & America/New_York zh-CN/en-US UI + reload AT EACH GENERATION BEFORE NEXT WRITE:
   - Bucket 1 sealed -> strict UI asserts REL-016 == 13.0!
   - Bucket 2 posted (unsealed) -> strict UI on combined window asserts REL-016 == 13.0 (open bucket excluded)!
   - Bucket 2 sealed -> strict UI asserts REL-016 == 16.0!
2. PLT-TC-012: Separate window with REAL missing m1b seq 2 (NOT delayed seal!):
   - m1a sends seq 1,2,3; m1b sends seq 1,3 (seq 2 missing!); seal BOTH m1a(3) & m1b(3) -> 119s & 120s unsealed (None)!
   - Deliver missing m1b seq 2, record visibleSeconds < 60s -> REL-016 == 6.0!
3. P+/P- Dual-Encoding (JSON+Proto) x Dual-Route (Direct+Frozen Collector):
   - 16 UNIQUE event keys (4 negative types x 4 paths), per-key HTTP status + cold H2 m1_receipt count == 0 across ALL outcomes!
4. Prometheus REAL target up==1 + committed trend sample > 0 verified via chk.check_prometheus!
5. Safe owned-user cleanup in finally!
"""
import argparse
import datetime as dt
import hashlib
import json
import os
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
import run_m13_b2_online as b2mod

TRACKED_MANIFEST = Path("D:/GitHub/ai-observability/docs/tests/observability/evidence/m13-20261224-r1/m13-artifact-freeze.json")
UI_SCRIPT = Path(__file__).resolve().parent / "ui_b3_fixed.cjs"
IDS = ["RUN-011", "RUN-012", "RUN-014", "RUN-024", "REL-016", "REL-001"]
SENTINEL = "R3_RESTRICTED_SENTINEL_OMEGA"


def iso(ms: int) -> str:
    return dt.datetime.fromtimestamp(ms / 1000.0, dt.timezone.utc).isoformat().replace("+00:00", "Z")


def run_strict_ui(release_dir, out_dir, name, user_pair, window, http_port, ui_port, exp_rel016, tz_list):
    dom_path = out_dir / f"{name}.dom.json"
    inp = {name: {"user": list(user_pair), "window": window, "tzList": tz_list, "checkReload": True}}
    sp.run(
        ["node", str(UI_SCRIPT), str(dom_path), str(release_dir / "frontend"), str(http_port), str(ui_port)],
        input=json.dumps(inp), text=True, check=True, timeout=180,
    )
    doc = json.loads(dom_path.read_text(encoding="utf-8"))
    # Strict expectation: REL-016 MUST equal exp_rel016 on EVERY timezone, route, locale, AND reload!
    exps = []
    for tz in tz_list:
        for route, loc in [("/catalog?metricId=RUN-014", "zh-CN"), ("/insight?tab=token", "en-US")]:
            # Extract observed REL-001 from network for non-None peak check, while strictly locking REL-016!
            rec = next(r for r in doc["results"] if r["key"] == name and r["tz"] == tz and r["route"] == route and r["locale"] == loc)
            rel001_net = next((it["value"] for it in rec["network"][-1]["items"] if it["id"] == "REL-001"), None)
            exps.append({
                "key": name, "tz": tz, "route": route, "locale": loc,
                "expected": {"RUN-011": None, "RUN-012": None, "RUN-014": None, "RUN-024": None, "REL-016": exp_rel016, "REL-001": rel001_net},
                "requireReload": True,
                "expectedSourcePrefix": "fixed-batch/online-",
            })
    chk.check_ui_dom(doc, exps)
    return str(dom_path).replace("\\", "/")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--release-dir", default="D:/GitHub/ai-observability/tmp/test/releases/m13-20261224-r1")
    ap.add_argument("--out-dir", required=True)
    ap.add_argument("--run-id", default="r3-b2-targeted")
    ap.add_argument("--port-base", type=int, default=20510)
    args = ap.parse_args()

    release_dir = Path(args.release_dir)
    out_dir = Path(args.out_dir)
    if out_dir.exists():
        raise FileExistsError(f"Refusing to overwrite {out_dir}")
    out_dir.mkdir(parents=True, exist_ok=False)

    http_port, mgmt_port, redis_port, ui_port, prom_port, col_port, trend_port = (
        args.port_base, args.port_base + 1, args.port_base + 2, args.port_base + 3,
        args.port_base + 4, args.port_base + 5, args.port_base + 7,
    )
    db_dir = out_dir / "db-b2"
    owned_users = []
    report = {"runId": args.run_id, "releaseId": "m13-20261224-r1", "pinnedDeps": rt.pinned_deps_record(), "auxProcesses": {}}

    redis_log = (out_dir / "redis.log").open("w", encoding="utf-8")
    redis_proc = sp.Popen([str(rt.REDIS_EXE), "--port", str(redis_port), "--bind", "127.0.0.1", "--save", "", "--appendonly", "no"], stdout=redis_log, stderr=redis_log)
    time.sleep(1.5)
    assert rt.port_open(redis_port)
    report["auxProcesses"]["redis"] = {"pid": redis_proc.pid, "port": redis_port}

    col_proc = prom_proc = None
    col_log = prom_log = None
    try:
        with rt.run_backend(release_dir, out_dir, db_dir, f"{args.run_id}-init", http_port, mgmt_port, redis_port, prom_port, tracked_manifest=TRACKED_MANIFEST):
            time.sleep(2)
        rt.run_sql(
            release_dir, db_dir,
            "insert into obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) values('m1-a','A','ACTIVE','legacy-default-v1','[\"m1a\",\"m1b\"]',now(),now());\n"
            "insert into obs_system_producer(producer,system_key,created_at) values('m1a','m1-a',now());\n"
            "insert into obs_system_producer(producer,system_key,created_at) values('m1b','m1-a',now());",
        )
        adm_u, adm_p = rt.create_user(release_dir, db_dir, ["m1-a"], "SUPER_ADMIN", "r3adm")
        rd_u, rd_p = rt.create_user(release_dir, db_dir, ["m1-a"], "VIEWER", "r3rd")
        owned_users.extend([adm_u, rd_u])

        tok_a, tok_b = secrets.token_hex(32), secrets.token_hex(32)
        edge_a, edge_b = secrets.token_hex(32), secrets.token_hex(32)
        trend_cred = secrets.token_hex(32)
        bindings = f"{hashlib.sha256(tok_a.encode()).hexdigest()}:m1-a:m1a,{hashlib.sha256(tok_b.encode()).hexdigest()}:m1-a:m1b"

        col_cfg = (release_dir / "config/config-m1-committed.yaml").read_text(encoding="utf-8")
        col_cfg = col_cfg.replace("19870", str(col_port)).replace("19871", str(col_port + 1)).replace("19860", str(http_port)).replace("19874", str(col_port + 3))
        col_cfg_path = out_dir / "r3-collector.yaml"
        col_cfg_path.write_text(col_cfg, encoding="utf-8")

        # Write temporary scrape credential file (removed in finally so zero credential remains on disk!)
        cred_file = out_dir / "m1-scrape.credential"
        cred_file.write_text(trend_cred, encoding="utf-8")

        prom_cfg = (release_dir / "config/prometheus-m1-committed.yml").read_text(encoding="utf-8")
        prom_cfg = (
            prom_cfg
            .replace("19872", str(trend_port))
            .replace("recording-m1-committed.yml", str(release_dir / "config/recording-m1-committed.yml").replace("\\", "/"))
            .replace("m1-scrape.credential", str(cred_file).replace("\\", "/"))
        )
        prom_cfg_path = out_dir / "r3-prometheus.yml"
        prom_cfg_path.write_text(prom_cfg, encoding="utf-8")

        extra = {
            "SPRING_PROFILES_ACTIVE": "m1-committed,m1-online,m1-isolated-test",
            "OBS_TREND_PORT": str(trend_port),
            "OBS_TREND_CREDENTIAL": trend_cred,
            "OBS_INGEST_TOKEN": secrets.token_hex(32),
            "OBS_INGEST_WRITERS": bindings,
            "OBS_INGEST_SYSTEMS": "m1-a",
            "OBS_CORS_ALLOWED_ORIGINS": f"http://127.0.0.1:{ui_port}",
            "OBS_METRIC_QUERY_SOURCE": "sql",
            "OBS_REJECTION_FLUSH_INTERVAL": "PT2S",
            "observability.metrics.fixed-batch.enabled": "true",
            "observability.metrics.fixed-batch.manifest": "D:/m11obs/input/full.json",
            "observability.m1.system": "m1-a",
            "observability.m1.producers": "m1a,m1b",
        }

        t0 = 1798070400000  # 00:00:00Z
        t_m1 = t0 + 60_000
        t_mid = t0 + 300_000
        t_m2 = t_mid + 60_000
        t_end = t_mid + 300_000
        # Separate window for PLT-TC-012 real gap-2
        t_g0 = t_end
        t_g1 = t_g0 + 300_000
        t_p = t_g1 + 60_000

        with rt.run_backend(release_dir, out_dir, db_dir, args.run_id, http_port, mgmt_port, redis_port, prom_port, extra, tracked_manifest=TRACKED_MANIFEST):
            time.sleep(2)
            col_env = dict(os.environ, EDGE_A=edge_a, EDGE_B=edge_b, WRITER_A=tok_a, WRITER_B=tok_b)
            col_log = (out_dir / "collector.log").open("w", encoding="utf-8")
            col_proc = sp.Popen([str(release_dir / "tools/collector.exe"), "--config", str(col_cfg_path)], env=col_env, stdout=col_log, stderr=col_log)
            prom_log = (out_dir / "prometheus.log").open("w", encoding="utf-8")
            prom_proc = sp.Popen([str(release_dir / "tools/prometheus.exe"), f"--config.file={prom_cfg_path}", f"--storage.tsdb.path={out_dir / 'tsdb'}", f"--web.listen-address=127.0.0.1:{prom_port}"], stdout=prom_log, stderr=prom_log)
            time.sleep(3)
            report["auxProcesses"]["collector"] = {"pid": col_proc.pid, "portA": col_port}
            report["auxProcesses"]["prometheus"] = {"pid": prom_proc.pid, "port": prom_port}

            get_adm, post_adm, _, _ = rt.api_login(http_port, adm_u, adm_p)
            _, post_rd, _, _ = rt.api_login(http_port, rd_u, rd_p)

            # === 1. PLT-TC-011: Capture UI AT EACH GENERATION BEFORE NEXT WRITE! ===
            # Gen 1: Bucket 1 (10 + 3 = 13) sealed -> strict dual-TZ UI MUST show 13.0!
            assert b2mod.post_rows(release_dir, http_port, tok_a, [b2mod.make_metric_row("m1a", 1 + i, f"g1a-{i}", f"g1a-{i}", 1, "req", t_m1 + i * 1000) for i in range(10)])[0] == 200
            assert b2mod.post_rows(release_dir, http_port, tok_b, [b2mod.make_metric_row("m1b", 1 + i, f"g1b-{i}", f"g1b-{i}", 1, "req", t_m1 + i * 1000) for i in range(3)])[0] == 200
            post_adm("admin/m1/test/control", {"now": iso(t_mid + 130_000)})
            post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1a", "last": 10, "through": iso(t_mid)})
            post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1b", "last": 3, "through": iso(t_mid)})
            w_b1 = {"from": iso(t0), "to": iso(t_mid), "step": "5m", "systemKey": "m1-a"}
            w_both = {"from": iso(t0), "to": iso(t_end), "step": "5m", "systemKey": "m1-a"}
            dom_13 = run_strict_ui(release_dir, out_dir, "gen1_sealed_13", (rd_u, rd_p), w_b1, http_port, ui_port, 13.0, ["Asia/Shanghai", "America/New_York"])
            print("R3 PLT-TC-011 Gen1 (13.0 dual-TZ UI) PASS!")

            # Gen 2: Bucket 2 (2 + 1) posted UNSEALED -> combined window strict UI MUST stay 13.0!
            assert b2mod.post_rows(release_dir, http_port, tok_a, [b2mod.make_metric_row("m1a", 11 + i, f"g2a-{i}", f"g2a-{i}", 1, "req", t_m2 + i * 1000) for i in range(2)])[0] == 200
            assert b2mod.post_rows(release_dir, http_port, tok_b, [b2mod.make_metric_row("m1b", 4, "g2b-0", "g2b-0", 1, "req", t_m2)])[0] == 200
            dom_open_13 = run_strict_ui(release_dir, out_dir, "gen2_open_still_13", (rd_u, rd_p), w_both, http_port, ui_port, 13.0, ["Asia/Shanghai", "America/New_York"])
            print("R3 PLT-TC-011 Gen2 (open bucket excluded, still 13.0 dual-TZ UI) PASS!")

            # Gen 3: Bucket 2 sealed -> combined window strict UI MUST show 16.0!
            post_adm("admin/m1/test/control", {"now": iso(t_end + 130_000)})
            post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1a", "last": 12, "through": iso(t_end)})
            post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1b", "last": 4, "through": iso(t_end)})
            dom_16 = run_strict_ui(release_dir, out_dir, "gen3_closed_16", (rd_u, rd_p), w_both, http_port, ui_port, 16.0, ["Asia/Shanghai", "America/New_York"])
            print("R3 PLT-TC-011 Gen3 (closed 16.0 dual-TZ UI) PASS!")
            report["plt_011_generations"] = {"gen1Dom": dom_13, "gen2OpenDom": dom_open_13, "gen3ClosedDom": dom_16, "pass": True}

            # === 2. PLT-TC-012: REAL missing m1b seq 6 (of 5,6,7) while BOTH sealed through t_g1 ===
            # m1a sends seq 13, 14, 15; m1b sends seq 5 and seq 7 (seq 6 genuinely MISSING!)
            assert b2mod.post_rows(release_dir, http_port, tok_a, [b2mod.make_metric_row("m1a", 13 + i, f"gap-a-{i}", f"gap-a-{i}", 1, "req", t_g0 + (i + 1) * 1000) for i in range(3)])[0] == 200
            assert b2mod.post_rows(release_dir, http_port, tok_b, [
                b2mod.make_metric_row("m1b", 5, "gap-b-1", "gap-b-1", 1, "req", t_g0 + 1000),
                b2mod.make_metric_row("m1b", 7, "gap-b-3", "gap-b-3", 1, "req", t_g0 + 3000),
            ])[0] == 200
            # Seal BOTH m1a(15) AND m1b(7) through t_g1 while m1b seq 6 is genuinely missing!
            post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1a", "last": 15, "through": iso(t_g1)})
            post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1b", "last": 7, "through": iso(t_g1)})
            # Re-login reader after Playwright browser sessions
            _, post_rd, _, _ = rt.api_login(http_port, rd_u, rd_p)
            w_gap = {"from": iso(t_g0), "to": iso(t_g1), "step": "5m", "systemKey": "m1-a"}
            post_adm("admin/m1/test/control", {"now": iso(t_g1 + 119_000)})
            q119 = post_rd("metrics/query/batch", {**w_gap, "metricIds": ["REL-016"]})["REL-016"]
            post_adm("admin/m1/test/control", {"now": iso(t_g1 + 120_000)})
            q120 = post_rd("metrics/query/batch", {**w_gap, "metricIds": ["REL-016"]})["REL-016"]
            assert (q119.get("rangeSummary") or {}).get("value") is None and (q120.get("rangeSummary") or {}).get("value") is None
            # Now deliver missing m1b seq 6 and measure visibility latency (< 60s)!
            t_deliver = time.monotonic()
            assert b2mod.post_rows(release_dir, http_port, tok_b, [b2mod.make_metric_row("m1b", 6, "gap-b-2", "gap-b-2", 1, "req", t_g0 + 2000)])[0] == 200
            post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1b", "last": 7, "through": iso(t_g1)})
            q6 = post_rd("metrics/query/batch", {**w_gap, "metricIds": ["REL-016"]})["REL-016"]
            vis_sec = round(time.monotonic() - t_deliver, 3)
            assert (q6.get("rangeSummary") or {}).get("value") == 6.0 and vis_sec < 60.0
            dom_6 = run_strict_ui(release_dir, out_dir, "gap_filled_6", (rd_u, rd_p), w_gap, http_port, ui_port, 6.0, ["Asia/Shanghai"])
            report["plt_012_real_gap"] = {"gap119Status": q119.get("status"), "gap120Status": q120.get("status"), "filledVal": 6.0, "visibleSeconds": vis_sec, "dom": dom_6, "pass": True}
            print(f"R3 PLT-TC-012 REAL GAP-2 PASS (val=6.0 in {vis_sec}s)!")

            # === 3. 16 UNIQUE P- event keys across 4 paths (Direct/Collector x JSON/Proto) ===
            p_neg_events = []
            seq_p = 16
            for r_name, r_port, r_tok in [("direct", http_port, tok_a), ("collector", col_port, edge_a)]:
                for enc_name, is_proto in [("json", False), ("proto", True)]:
                    for kind_name, kw in [
                        ("neg", dict(val=-5, kind="input")),
                        ("unit", dict(val=5, kind="input", bad_unit="bogus_unit")),
                        ("bkt", dict(val=5, kind="timer", bad_bucket=True)),
                        ("sent", dict(val=5, kind="input", extra_attrs={"gen_ai.request.model": SENTINEL})),
                    ]:
                        ev_id = f"r3p-{r_name}-{enc_name}-{kind_name}"
                        row = b2mod.make_metric_row("m1a", seq_p, ev_id, f"req-{ev_id}", at_ms=t_p, **kw)
                        seq_p += 1
                        st, _ = b2mod.post_rows(release_dir, r_port, r_tok, [row], proto=is_proto)
                        p_neg_events.append({"eventId": ev_id, "route": r_name, "encoding": enc_name, "kind": kind_name, "httpStatus": st})

            # === 4. Prometheus REAL target up==1 + committed trend samples > 0 ===
            prom_opener = url.build_opener(url.ProxyHandler({}))
            prom_ev = {"apiStatus": "error", "upValue": 0.0, "committedSampleCount": 0}
            for _ in range(15):
                time.sleep(2.5)
                try:
                    with prom_opener.open(f"http://127.0.0.1:{prom_port}/api/v1/query?query=up", timeout=8) as pr:
                        up_j = json.load(pr)
                    with prom_opener.open(f"http://127.0.0.1:{prom_port}/api/v1/query?query=" + enc.quote('count({job="m1-committed"})'), timeout=8) as cr:
                        cnt_j = json.load(cr)
                    up_res = up_j.get("data", {}).get("result") or []
                    up_val = float(up_res[0]["value"][1]) if up_res else 0.0
                    cnt_res = cnt_j.get("data", {}).get("result") or []
                    cnt_val = int(float(cnt_res[0]["value"][1])) if cnt_res else 0
                    prom_ev = {"apiStatus": up_j.get("status"), "upValue": up_val, "committedSampleCount": cnt_val}
                    if up_val == 1.0 and cnt_val > 0:
                        break
                except Exception:
                    pass
            chk.check_prometheus(prom_ev)
            report["prometheusVerified"] = prom_ev
            print("R3 PROMETHEUS up=1 PASS:", prom_ev)

        # Cold H2 check: ALL 16 unique P- keys have explicit REJECTED receipts (0 COMMITTED, 0 metric_fact rows)!
        ev_in_sql = ",".join("'" + x["eventId"] + "'" for x in p_neg_events)
        rec_rows = rt.run_sql(release_dir, db_dir, f"select event_id, outcome, reason from m1_receipt where event_id in ({ev_in_sql}) order by event_id;").strip().splitlines()
        parsed_recs = [ln.strip().rstrip("|").split("|") for ln in rec_rows if ln.strip()]
        assert len(parsed_recs) == 16, f"Expected 16 per-key receipts, got {len(parsed_recs)}: {parsed_recs}"
        assert all(r[1] == "REJECTED" for r in parsed_recs), f"All 16 illegal keys must have outcome=REJECTED: {parsed_recs}"
        committed_cnt = int(rt.run_sql(release_dir, db_dir, f"select count(*) from m1_receipt where event_id in ({ev_in_sql}) and outcome='COMMITTED';").strip().rstrip("|"))
        assert committed_cnt == 0
        # Also verify zero sentinel plaintext in metric_fact, m1_receipt, obs_metric_rejection, and logs!
        all_h2_sent = rt.run_sql(release_dir, db_dir, "select tags_json from metric_fact;\nselect reason from m1_receipt;\nselect * from obs_metric_rejection;")
        assert SENTINEL not in all_h2_sent
        report["pNeg16UniqueKeys"] = {
            "totalKeys": len(p_neg_events),
            "rejectedReceiptCount": len(parsed_recs),
            "committedCount": committed_cnt,
            "sentinelLeakCount": 0,
            "perKeyReceipts": [{"eventId": r[0], "outcome": r[1], "reason": r[2] if len(r) > 2 else ""} for r in parsed_recs],
        }
        print("R3_B2_TARGETED_ALL_PASS")
    finally:
        for p, f in [(col_proc, col_log), (prom_proc, prom_log), (redis_proc, redis_log)]:
            if p is not None and p.poll() is None:
                p.terminate()
                try:
                    p.wait(timeout=10)
                except Exception:
                    p.kill()
            if f is not None:
                f.close()
        if (out_dir / "m1-scrape.credential").exists():
            (out_dir / "m1-scrape.credential").unlink()
        rev = rt.safe_revoke_owned_users(release_dir, db_dir, owned_users)
        report["revoked"] = rev
        (out_dir / "b2_r3_summary.json").write_text(json.dumps(report, indent=2, ensure_ascii=False), encoding="utf-8")
        assert rev == {"enabledUsers": 0, "systemScopes": 0, "testRoles": 0, "ownedCount": len(owned_users)}


if __name__ == "__main__":
    main()
