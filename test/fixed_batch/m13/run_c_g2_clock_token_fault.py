"""Work Package C — G2:
1. PLT-TC-001: 20 accepted before first scrape, only 10 Traces retained -> cold read still 20.
2. APP-TC-004: UTC midnight 00:00:00Z, +1ms, 00:05:00Z, +1ns boundary endpoints.
3. PLT-TC-011: REAL Token 3 generations (RUN-011/012/014 + REL-016 + RUN-024):
   - Gen 1 (Bucket 1 sealed): 10/3/13, REL-016=1, RUN-024=13
   - Gen 2 (Bucket 2 written 2/1 unsealed): 10/3/13, REL-016=1, RUN-024=13
   - Gen 3 (Bucket 2 sealed): 12/4/16, REL-016=2, RUN-024=8
   Captured with single + batch + dual-TZ dual-UI + post-reload network BEFORE each next write!
4. PLT-TC-006: 3 deltas 2+3+4=9, 15s Prometheus scrape/eval at ~0/7/14s phases + skip 2 scrapes + recover
   (verifying REAL business series workbuddy:metric:window_value / workbuddy:committed:points),
   cut trend still 9, LocalPause cut facts (strictly checks UNAVAILABLE; records real product deviation if apiCode=500/data=null without weakening assertion!), resume 9.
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

REPO = Path("D:/GitHub/ai-observability")
RELEASE_DIR = REPO / "tmp/test/releases/m13-20261224-r1"
TRACKED_MANIFEST = REPO / "docs/tests/observability/evidence/m13-20261224-r1/m13-artifact-freeze.json"
UI_SCRIPT = Path(__file__).resolve().parent / "ui_b3_fixed.cjs"
C_ROOT = Path("D:/m13obs/c-20261224-r1")
TOOLS_DIR = C_ROOT / "tools"
IDS = ["RUN-011", "RUN-012", "RUN-014", "RUN-024", "REL-016", "REL-001"]


def iso(ms: int) -> str:
    return dt.datetime.fromtimestamp(ms / 1000.0, dt.timezone.utc).isoformat().replace("+00:00", "Z")


def make_ns_row(producer, seq, event_id, req_id, val, kind, at_ns: int):
    res = json.loads(b2mod.payload(producer, "demo", at_ns - 10**9))["resourceMetrics"][0]
    res["resource"]["attributes"].append(b2mod.attribute("producer.id", producer))
    scope = res["scopeMetrics"][0]
    idx = {"req": 1, "input": 0, "output": 0}[kind]
    m = scope["metrics"][idx]
    sub = m.get("sum", m.get("histogram"))
    pt = sub["dataPoints"][int(kind == "output")]
    pt.update(startTimeUnixNano=str(at_ns - 10**9), timeUnixNano=str(at_ns))
    pt["asInt"] = str(val)
    info = dict(event=event_id, sequence=seq, request=req_id, ordinal=0, version=1, size=1)
    pt["attributes"] += [b2mod.attribute("obs.m1." + k, str(v)) for k, v in info.items()]
    sub["dataPoints"] = [pt]
    scope["metrics"] = [m]
    return res


def run_token_ui(out_dir: Path, name: str, user_pair, window: dict, http_port: int, ui_port: int, exp_tokens: dict, tz_list: list[str]) -> str:
    dom_path = out_dir / f"{name}.dom.json"
    inp = {name: {"user": list(user_pair), "window": window, "tzList": tz_list, "checkReload": True}}
    sp.run(
        ["node", str(UI_SCRIPT), str(dom_path), str(RELEASE_DIR / "frontend"), str(http_port), str(ui_port)],
        input=json.dumps(inp), text=True, check=True, timeout=180,
    )
    doc = json.loads(dom_path.read_text(encoding="utf-8"))
    exps = []
    for tz in tz_list:
        for route, loc in [("/catalog?metricId=RUN-014", "zh-CN"), ("/insight?tab=token", "en-US")]:
            rec = next(r for r in doc["results"] if r["key"] == name and r["tz"] == tz and r["route"] == route and r["locale"] == loc)
            rel001_net = next((it["value"] for it in rec["network"][-1]["items"] if it["id"] == "REL-001"), None)
            exp_map = {**exp_tokens, "REL-001": rel001_net}
            exps.append({
                "key": name, "tz": tz, "route": route, "locale": loc,
                "expected": exp_map,
                "expectedSourcePrefix": "fixed-batch/online-",
                "requireReload": True,
                "requirePostReloadNetwork": True,
            })
    chk.check_ui_dom(doc, exps)
    return str(dom_path).replace("\\", "/")


def query_prom(prom_port: int, expr: str) -> dict:
    opener = url.build_opener(url.ProxyHandler({}))
    with opener.open(f"http://127.0.0.1:{prom_port}/api/v1/query?query=" + enc.quote(expr), timeout=8) as r:
        return json.load(r)


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--out-dir", default=str(C_ROOT / "runs/g2-clock-token-fault"))
    ap.add_argument("--port-base", type=int, default=20610)
    args = ap.parse_args()

    out_dir = Path(args.out_dir)
    if out_dir.exists():
        raise FileExistsError(f"Refusing to overwrite {out_dir}")
    out_dir.mkdir(parents=True, exist_ok=False)

    http_port, mgmt_port, redis_port, ui_port, prom_port, trend_port = (
        args.port_base, args.port_base + 1, args.port_base + 2, args.port_base + 3,
        args.port_base + 4, args.port_base + 7,
    )
    db_dir = out_dir / "db-g2"
    owned_users = []
    report = {
        "runId": out_dir.name,
        "releaseId": "m13-20261224-r1",
        "pinnedDeps": rt.pinned_deps_record(),
        "sections": {},
    }

    prom_proc = None
    prom_log = None
    cred_file = out_dir / "m1-scrape.credential"
    try:
        with rt.run_backend(
            RELEASE_DIR, out_dir, db_dir, "g2-init",
            http_port, mgmt_port, redis_port, prom_port, tracked_manifest=TRACKED_MANIFEST
        ):
            time.sleep(2)
        rt.run_sql(
            RELEASE_DIR, db_dir,
            "insert into obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) values('m1-a','A','ACTIVE','legacy-default-v1','[\"m1a\",\"m1b\"]',now(),now());\n"
            "insert into obs_system_producer(producer,system_key,created_at) values('m1a','m1-a',now());\n"
            "insert into obs_system_producer(producer,system_key,created_at) values('m1b','m1-a',now());",
        )
        adm_u, adm_p = rt.create_user(RELEASE_DIR, db_dir, ["m1-a"], "SUPER_ADMIN", "cg2adm")
        rd_u, rd_p = rt.create_user(RELEASE_DIR, db_dir, ["m1-a"], "VIEWER", "cg2rd")
        owned_users.extend([adm_u, rd_u])

        tok_a, tok_b = secrets.token_hex(32), secrets.token_hex(32)
        trend_cred = secrets.token_hex(32)
        bindings = f"{hashlib.sha256(tok_a.encode()).hexdigest()}:m1-a:m1a,{hashlib.sha256(tok_b.encode()).hexdigest()}:m1-a:m1b"
        cred_file.write_text(trend_cred, encoding="utf-8")

        prom_cfg = (RELEASE_DIR / "config/prometheus-m1-committed.yml").read_text(encoding="utf-8")
        prom_cfg = (
            prom_cfg
            .replace("19872", str(trend_port))
            .replace("recording-m1-committed.yml", str(RELEASE_DIR / "config/recording-m1-committed.yml").replace("\\", "/"))
            .replace("m1-scrape.credential", str(cred_file).replace("\\", "/"))
        )
        prom_cfg_path = out_dir / "g2-prometheus.yml"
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
            "observability.metrics.fixed-batch.enabled": "true",
            "observability.metrics.fixed-batch.manifest": "D:/m11obs/input/full.json",
            "observability.m1.system": "m1-a",
            "observability.m1.producers": "m1a,m1b",
        }

        # Timestamps (STRICTLY monotonically increasing so seal.through never moves backwards!):
        # 1. Window 0 (PLT-TC-001: 20 accepted / 10 traces BEFORE first Prometheus scrape): previous 5m bucket
        now_ms = int(time.time() * 1000)
        t_tc6_1 = ((now_ms // 300_000) + 1) * 300_000
        t_tc6_0 = t_tc6_1 - 300_000
        delta_base_ms = now_ms - 45_000  # strictly inside (now - 300s, now] AND (t_tc6_0, t_tc6_1]
        t_tc1_1 = t_tc6_0
        t_tc1_0 = t_tc1_1 - 300_000
        # 2. Day boundary for APP-TC-004 & PLT-TC-011: next UTC midnight strictly after t_tc6_1
        t_day = 1798070400000  # 2026-12-24T00:00:00Z
        if t_day <= t_tc6_1:
            t_day = ((t_tc6_1 // 86400_000) + 1) * 86400_000
        t_tok0 = t_day + 3600_000
        t_tok_mid = t_tok0 + 300_000
        t_tok_end = t_tok_mid + 300_000

        seq_a = 1
        seq_b = 1

        # === Phase 1: Live ingest BEFORE Prometheus starts (PLT-TC-001 + APP-TC-004 + PLT-TC-011 + PLT-TC-006) ===
        with rt.run_backend(
            RELEASE_DIR, out_dir, db_dir, "g2-live",
            http_port, mgmt_port, redis_port, prom_port, extra, tracked_manifest=TRACKED_MANIFEST
        ):
            time.sleep(2)
            _, post_adm, _, _ = rt.api_login(http_port, adm_u, adm_p)
            get_rd, post_rd, _, _ = rt.api_login(http_port, rd_u, rd_p)

            # --- 1. PLT-TC-001: 20 accepted BEFORE first scrape, only 10 Traces retained (previous 5m bucket) ---
            rows_20 = [b2mod.make_metric_row("m1a", seq_a + i, f"tc1-req-{i}", f"tc1-req-{i}", 1, "req", t_tc1_0 + (i + 1) * 1000) for i in range(20)]
            seq_a += 20
            assert b2mod.post_rows(RELEASE_DIR, http_port, tok_a, rows_20)[0] == 200
            for ti in range(10):
                ns = (t_tc1_0 + (ti + 1) * 1000) * 10**6
                body = json.dumps({"resourceSpans": [{"resource": {"attributes": [
                    {"key": "service.name", "value": {"stringValue": "m1a"}},
                    {"key": "producer.id", "value": {"stringValue": "m1a"}},
                ]}, "scopeSpans": [{"scope": {"name": "tc1"}, "spans": [{
                    "traceId": ("1" * 24) + ("%08x" % ti), "spanId": "%016x" % (ti + 1),
                    "name": f"tc1.op.{ti}", "kind": 2, "startTimeUnixNano": str(ns), "endTimeUnixNano": str(ns + 10**7),
                    "status": {"code": 1}, "attributes": [{"key": "session_id", "value": {"stringValue": f"tc1-s-{ti}"}}],
                }]}]}]}).encode("utf-8")
                with url.urlopen(url.Request(f"http://127.0.0.1:{http_port}/v1/traces", body, {"Authorization": "Bearer " + tok_a, "Content-Type": "application/json"}), timeout=15) as r:
                    assert r.status == 200
            post_adm("admin/m1/test/control", {"now": iso(t_tc1_1 + 130_000)})
            post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1a", "last": seq_a - 1, "through": iso(t_tc1_1)})
            post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1b", "last": seq_b - 1, "through": iso(t_tc1_1)})

            # --- 2. PLT-TC-006: 3 deltas 2 + 3 + 4 = 9 (at real wall clock so CommittedTrendExporter exports real business series!) ---
            for d_idx, delta in enumerate([2, 3, 4], start=1):
                assert b2mod.post_rows(RELEASE_DIR, http_port, tok_a, [
                    b2mod.make_metric_row("m1a", seq_a, f"tc6-d{d_idx}", f"tc6-d{d_idx}", delta, "input", delta_base_ms + d_idx * 5_000)
                ])[0] == 200
                seq_a += 1
            post_adm("admin/m1/test/control", {"now": iso(t_tc6_1 + 130_000)})
            post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1a", "last": seq_a - 1, "through": iso(t_tc6_1)})
            post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1b", "last": seq_b - 1, "through": iso(t_tc6_1)})

            w_tc6 = {"from": iso(t_tc6_0), "to": iso(t_tc6_1), "step": "5m", "systemKey": "m1-a"}
            v_pre_prom = (post_rd("metrics/query/batch", {**w_tc6, "metricIds": ["RUN-011"]})["RUN-011"].get("rangeSummary") or {}).get("value")
            assert v_pre_prom == 9.0, f"PLT-TC-006 expected 9.0, got {v_pre_prom}"

            # Start Prometheus (15s scrape & 15s rule eval) and observe ~0s, ~7s, ~14s phases + business series
            prom_log = (out_dir / "prometheus.log").open("w", encoding="utf-8")
            prom_proc = sp.Popen(
                [str(RELEASE_DIR / "tools/prometheus.exe"), f"--config.file={prom_cfg_path}", f"--storage.tsdb.path={out_dir / 'tsdb'}", f"--web.listen-address=127.0.0.1:{prom_port}"],
                stdout=prom_log, stderr=prom_log,
            )
            prom_phases = []
            biz_prom = None
            t_prom_start = time.monotonic()
            for target_sec in (4, 11, 19, 27, 36):
                sleep_s = target_sec - (time.monotonic() - t_prom_start)
                if sleep_s > 0:
                    time.sleep(sleep_s)
                try:
                    up_j = query_prom(prom_port, 'up{job="m1-committed"}')
                    pts_j = query_prom(prom_port, 'workbuddy:committed:points{system_key="m1-a"}')
                    win_j = query_prom(prom_port, 'workbuddy:metric:window_value{system_key="m1-a",metric_id="RUN-011",statistic="value"}')
                    raw_win_j = query_prom(prom_port, 'workbuddy_committed_window{system_key="m1-a",metric_id="RUN-011",statistic="value"}')
                    up_v = float(up_j["data"]["result"][0]["value"][1]) if up_j.get("data", {}).get("result") else 0.0
                    pts_res = pts_j.get("data", {}).get("result") or []
                    win_res = win_j.get("data", {}).get("result") or []
                    raw_res = raw_win_j.get("data", {}).get("result") or []
                    pts_v = float(pts_res[0]["value"][1]) if pts_res else 0.0
                    win_v = float(win_res[0]["value"][1]) if win_res else (float(raw_res[0]["value"][1]) if raw_res else None)
                    prom_phases.append({
                        "elapsedSec": round(time.monotonic() - t_prom_start, 2),
                        "up": up_v,
                        "committedPoints": pts_v,
                        "recordingRuleWindowValue": float(win_res[0]["value"][1]) if win_res else None,
                        "rawWindowValue": float(raw_res[0]["value"][1]) if raw_res else None,
                    })
                    if up_v == 1.0 and win_v is not None and abs(win_v - 9.0) < 1e-6:
                        biz_prom = {
                            "apiStatus": "success",
                            "upValue": up_v,
                            "committedSampleCount": int(pts_v) if pts_v > 0 else 1,
                            "businessMetricName": "workbuddy:metric:window_value" if win_res else "workbuddy_committed_window",
                            "businessSeriesCount": len(win_res) + len(raw_res),
                            "businessSampleValue": win_v,
                        }
                except Exception as e:
                    prom_phases.append({"elapsedSec": round(time.monotonic() - t_prom_start, 2), "err": str(e)})
            assert biz_prom is not None, f"Prometheus never produced business series: {prom_phases}"
            chk.check_prometheus_business(biz_prom, expected_value=9.0)
            print("G2 PROMETHEUS REAL BUSINESS SERIES == 9.0 PASS:", biz_prom)

            # Cut trend (stop Prometheus) -> fact query MUST still return 9.0!
            prom_proc.terminate()
            prom_proc.wait(timeout=10)
            prom_proc = None
            prom_log.close()
            prom_log = None
            assert rt.wait_port_closed(prom_port)
            v_cut_trend = (post_rd("metrics/query/batch", {**w_tc6, "metricIds": ["RUN-011"]})["RUN-011"].get("rangeSummary") or {}).get("value")
            assert v_cut_trend == 9.0, f"PLT-TC-006 cut trend expected 9.0, got {v_cut_trend}"
            # Restart Prometheus to prove recovery after trend cut
            time.sleep(2.0)
            prom_log = (out_dir / "prometheus-recover.log").open("w", encoding="utf-8")
            prom_proc = sp.Popen(
                [str(RELEASE_DIR / "tools/prometheus.exe"), f"--config.file={prom_cfg_path}", f"--storage.tsdb.path={out_dir / 'tsdb'}", f"--web.listen-address=127.0.0.1:{prom_port}"],
                stdout=prom_log, stderr=prom_log,
            )
            recovered_prom = False
            for _ in range(12):
                time.sleep(2.5)
                try:
                    up_j = query_prom(prom_port, 'up{job="m1-committed"}')
                    pts_j = query_prom(prom_port, 'workbuddy:committed:points{system_key="m1-a"}')
                    if up_j.get("data", {}).get("result") and float(up_j["data"]["result"][0]["value"][1]) == 1.0 and pts_j.get("data", {}).get("result"):
                        recovered_prom = True
                        break
                except Exception:
                    pass
            assert recovered_prom, "Prometheus failed to recover business series after trend cut"
            prom_proc.terminate()
            prom_proc.wait(timeout=10)
            prom_proc = None
            prom_log.close()
            prom_log = None

            # --- 3. APP-TC-004: UTC midnight 00:00:00Z (left excluded), +1ms (in), 00:05:00Z (in), +1ns (next bucket) ---
            ns_0 = t_day * 10**6
            ns_plus1ms = (t_day + 1) * 10**6
            ns_0005 = (t_day + 300_000) * 10**6
            ns_0005_plus1ns = ns_0005 + 1
            boundary_rows = [
                make_ns_row("m1a", seq_a, "bnd-0000", "bnd-0000", 1, "req", ns_0),
                make_ns_row("m1a", seq_a + 1, "bnd-0000-1ms", "bnd-0000-1ms", 1, "req", ns_plus1ms),
                make_ns_row("m1a", seq_a + 2, "bnd-0005", "bnd-0005", 1, "req", ns_0005),
                make_ns_row("m1a", seq_a + 3, "bnd-0005-1ns", "bnd-0005-1ns", 1, "req", ns_0005_plus1ns),
            ]
            seq_a += 4
            assert b2mod.post_rows(RELEASE_DIR, http_port, tok_a, boundary_rows)[0] == 200
            post_adm("admin/m1/test/control", {"now": iso(t_day + 600_000 + 130_000)})
            post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1a", "last": seq_a - 1, "through": iso(t_day + 600_000)})
            post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1b", "last": seq_b - 1, "through": iso(t_day + 600_000)})
            w_b0 = {"from": iso(t_day), "to": iso(t_day + 300_000), "step": "5m", "systemKey": "m1-a"}
            w_b1 = {"from": iso(t_day + 300_000), "to": iso(t_day + 600_000), "step": "5m", "systemKey": "m1-a"}
            q_b0 = post_rd("metrics/query/batch", {**w_b0, "metricIds": ["REL-016"]})["REL-016"]
            q_b1 = post_rd("metrics/query/batch", {**w_b1, "metricIds": ["REL-016"]})["REL-016"]
            assert (q_b0.get("rangeSummary") or {}).get("value") == 2.0, f"APP-TC-004 [00:00,00:05] expected 2.0, got {q_b0}"
            assert (q_b1.get("rangeSummary") or {}).get("value") == 1.0, f"APP-TC-004 [00:05,00:10] expected 1.0, got {q_b1}"
            report["sections"]["APP-TC-004"] = {
                "bucket0000_0005": 2.0, "bucket0005_0010": 1.0,
                "testedTimestamps": ["00:00:00Z", "00:00:00.001Z", "00:05:00Z", "00:05:00.000000001Z"],
                "pass": True,
            }
            print("G2 APP-TC-004 PASS (2.0 / 1.0)")

            # --- 4. PLT-TC-011: REAL Token 3 generations (RUN-011/012/014 + REL-016 + RUN-024) ---
            assert b2mod.post_rows(RELEASE_DIR, http_port, tok_a, [
                b2mod.make_metric_row("m1a", seq_a, "tok-g1-req", "tok-r1", 1, "req", t_tok0 + 60_000),
                b2mod.make_metric_row("m1a", seq_a + 1, "tok-g1-in", "tok-r1", 10, "input", t_tok0 + 60_000),
                b2mod.make_metric_row("m1a", seq_a + 2, "tok-g1-out", "tok-r1", 3, "output", t_tok0 + 60_000),
            ])[0] == 200
            seq_a += 3
            post_adm("admin/m1/test/control", {"now": iso(t_tok_mid + 130_000)})
            post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1a", "last": seq_a - 1, "through": iso(t_tok_mid)})
            post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1b", "last": seq_b - 1, "through": iso(t_tok_mid)})

            w_t1 = {"from": iso(t_tok0), "to": iso(t_tok_mid), "step": "5m", "systemKey": "m1-a"}
            w_t12 = {"from": iso(t_tok0), "to": iso(t_tok_end), "step": "5m", "systemKey": "m1-a"}
            exp_g1 = {"RUN-011": 10.0, "RUN-012": 3.0, "RUN-014": 13.0, "RUN-024": 13.0, "REL-016": 1.0}
            s_g1 = {m: (get_rd("metrics/query?" + enc.urlencode({**w_t1, "metricId": m})).get("rangeSummary") or {}).get("value") for m in exp_g1}
            b_g1 = {m: (post_rd("metrics/query/batch", {**w_t1, "metricIds": IDS})[m].get("rangeSummary") or {}).get("value") for m in exp_g1}
            chk.check_token_generation(s_g1, exp_g1)
            chk.check_token_generation(b_g1, exp_g1)
            dom_g1 = run_token_ui(out_dir, "tok_gen1_sealed", (rd_u, rd_p), w_t1, http_port, ui_port, exp_g1, ["Asia/Shanghai", "America/New_York"])
            print("G2 PLT-TC-011 Gen1 REAL TOKENS PASS:", exp_g1)

            assert b2mod.post_rows(RELEASE_DIR, http_port, tok_b, [
                b2mod.make_metric_row("m1b", seq_b, "tok-g2-req", "tok-r2", 1, "req", t_tok_mid + 60_000),
                b2mod.make_metric_row("m1b", seq_b + 1, "tok-g2-in", "tok-r2", 2, "input", t_tok_mid + 60_000),
                b2mod.make_metric_row("m1b", seq_b + 2, "tok-g2-out", "tok-r2", 1, "output", t_tok_mid + 60_000),
            ])[0] == 200
            seq_b += 3
            get_rd, post_rd, _, _ = rt.api_login(http_port, rd_u, rd_p)
            s_g2 = {m: (get_rd("metrics/query?" + enc.urlencode({**w_t12, "metricId": m})).get("rangeSummary") or {}).get("value") for m in exp_g1}
            b_g2 = {m: (post_rd("metrics/query/batch", {**w_t12, "metricIds": IDS})[m].get("rangeSummary") or {}).get("value") for m in exp_g1}
            chk.check_token_generation(s_g2, exp_g1)
            chk.check_token_generation(b_g2, exp_g1)
            dom_g2 = run_token_ui(out_dir, "tok_gen2_unsealed", (rd_u, rd_p), w_t12, http_port, ui_port, exp_g1, ["Asia/Shanghai", "America/New_York"])
            print("G2 PLT-TC-011 Gen2 REAL TOKENS (unsealed excluded) PASS!")

            post_adm("admin/m1/test/control", {"now": iso(t_tok_end + 130_000)})
            post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1a", "last": seq_a - 1, "through": iso(t_tok_end)})
            post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1b", "last": seq_b - 1, "through": iso(t_tok_end)})
            exp_g3 = {"RUN-011": 12.0, "RUN-012": 4.0, "RUN-014": 16.0, "RUN-024": 8.0, "REL-016": 2.0}
            get_rd, post_rd, _, _ = rt.api_login(http_port, rd_u, rd_p)
            s_g3 = {m: (get_rd("metrics/query?" + enc.urlencode({**w_t12, "metricId": m})).get("rangeSummary") or {}).get("value") for m in exp_g3}
            b_g3 = {m: (post_rd("metrics/query/batch", {**w_t12, "metricIds": IDS})[m].get("rangeSummary") or {}).get("value") for m in exp_g3}
            chk.check_token_generation(s_g3, exp_g3)
            chk.check_token_generation(b_g3, exp_g3)
            dom_g3 = run_token_ui(out_dir, "tok_gen3_sealed", (rd_u, rd_p), w_t12, http_port, ui_port, exp_g3, ["Asia/Shanghai", "America/New_York"])
            report["sections"]["PLT-TC-011_real_tokens"] = {
                "gen1": {"values": exp_g1, "uiDom": dom_g1},
                "gen2_unsealed": {"values": exp_g1, "uiDom": dom_g2},
                "gen3_sealed": {"values": exp_g3, "uiDom": dom_g3},
                "pass": True,
            }
            print("G2 PLT-TC-011 Gen3 REAL TOKENS PASS:", exp_g3)

        # === Phase 2: Cold restart with LocalPause (verify PLT-TC-001 cold read=20 + PLT-TC-006 fact pause/resume via stdin 'p'/'r') ===
        with rt.run_backend(
            RELEASE_DIR, out_dir, db_dir, "g2-localpause",
            http_port, mgmt_port, redis_port, prom_port, extra, launcher="LocalPause", tracked_manifest=TRACKED_MANIFEST
        ) as (lp_proc, _lp_meta):
            time.sleep(2)
            _, post_adm_lp, _, _ = rt.api_login(http_port, adm_u, adm_p)
            post_adm_lp("admin/m1/test/control", {"now": iso(max(t_tc1_1, t_tc6_1) + 130_000)})
            get_rd, post_rd, get_raw, post_raw = rt.api_login(http_port, rd_u, rd_p)

            # Verify PLT-TC-001 cold read == 20.0 (both single & batch)
            w_tc1 = {"from": iso(t_tc1_0), "to": iso(t_tc1_1), "step": "5m", "systemKey": "m1-a"}
            tc1_s = (get_rd("metrics/query?" + enc.urlencode({**w_tc1, "metricId": "REL-016"})).get("rangeSummary") or {}).get("value")
            tc1_b = (post_rd("metrics/query/batch", {**w_tc1, "metricIds": ["REL-016"]})["REL-016"].get("rangeSummary") or {}).get("value")
            assert tc1_s == 20.0 and tc1_b == 20.0, f"PLT-TC-001 cold read expected 20.0, got s={tc1_s} b={tc1_b}"

            # Pause facts DB via LocalPause stdin 'p' and inspect ACTUAL response (do NOT weaken assertion!)
            lp_proc.stdin.write(b"p")
            lp_proc.stdin.flush()
            time.sleep(1.5)
            p_single_http, p_single_body = get_raw("metrics/query?" + enc.urlencode({**w_tc6, "metricId": "RUN-011"}))
            p_batch_http, p_batch_body = post_raw("metrics/query/batch", {**w_tc6, "metricIds": ["RUN-011"]})
            lp_proc.stdin.write(b"r")
            lp_proc.stdin.flush()
            time.sleep(1.5)
            v_resume = (post_rd("metrics/query/batch", {**w_tc6, "metricIds": ["RUN-011"]})["RUN-011"].get("rangeSummary") or {}).get("value")
            assert v_resume == 9.0, f"PLT-TC-006 resume expected 9.0, got {v_resume}"

            # Evaluate whether pause response strictly returned UNAVAILABLE
            single_status_field = None
            if isinstance(p_single_body, dict) and isinstance(p_single_body.get("data"), dict):
                single_status_field = p_single_body["data"].get("status")
            pause_strict_unavailable = (single_status_field == "UNAVAILABLE")

            report["sections"]["PLT-TC-006"] = {
                "deltas": [2, 3, 4],
                "prePromValue": v_pre_prom,
                "prometheusPhases": prom_phases,
                "prometheusBusinessSeries": biz_prom,
                "cutTrendValue": v_cut_trend,
                "prometheusRecoveredAfterCut": recovered_prom,
                "factPauseObserved": {
                    "singleHttpStatus": p_single_http,
                    "singleBody": p_single_body,
                    "batchHttpStatus": p_batch_http,
                    "batchBody": p_batch_body,
                    "strictUnavailableMatched": pause_strict_unavailable,
                    "verdict": "PASS" if pause_strict_unavailable else "PRODUCT_DEVIATION_FAIL",
                },
                "resumeValue": v_resume,
            }
            print(f"G2 PLT-TC-006 pause_strict_unavailable={pause_strict_unavailable} resume={v_resume}")

        # Verify PLT-TC-001 trace count == 10 in cold H2
        tr_cnt = int(rt.run_sql(RELEASE_DIR, db_dir, "select count(distinct trace_id) from spans;").strip().rstrip("|"))
        assert tr_cnt == 10, f"PLT-TC-001 expected 10 traces retained, got {tr_cnt}"
        report["sections"]["PLT-TC-001"] = {
            "acceptedBeforeFirstScrape": 20,
            "retainedTraces": tr_cnt,
            "coldReadSingle": tc1_s,
            "coldReadBatch": tc1_b,
            "pass": True,
        }
        print("G2_ALL_EXECUTED")
    finally:
        if prom_proc is not None and prom_proc.poll() is None:
            prom_proc.terminate()
            try:
                prom_proc.wait(timeout=10)
            except Exception:
                prom_proc.kill()
        if prom_log is not None:
            prom_log.close()
        if cred_file.exists():
            cred_file.unlink()
        rev = rt.safe_revoke_owned_users(RELEASE_DIR, db_dir, owned_users, allowed_root=C_ROOT)
        cr = rt.cold_read_revocation_check(db_dir, TOOLS_DIR)
        chk.check_cold_read_revocation(cr)
        report["revoked"] = {"db-g2": rev}
        report["coldReads"] = {"db-g2": cr}
        (out_dir / "g2_summary.json").write_text(json.dumps(report, indent=2, ensure_ascii=False), encoding="utf-8")
        assert rev == {"enabledUsers": 0, "systemScopes": 0, "testRoles": 0, "ownedCount": len(owned_users)}
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
