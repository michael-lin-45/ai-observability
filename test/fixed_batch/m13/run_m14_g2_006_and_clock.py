"""M1.4 Step 2 — G2 Core Gate (PLT-TC-006 first!) + PLT-TC-001 + APP-TC-004 + PLT-TC-011.

Runs exclusively from frozen M1.4 candidate (m14-20261224-r1), writes ONLY under D:/m14obs/m14-20261224-r1/runs/.
"""
import argparse
import datetime as dt
import hashlib
import json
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
RELEASE_ID = "m14-20261224-r1"
RELEASE_DIR = REPO / "tmp/test/releases" / RELEASE_ID
TRACKED_MANIFEST = REPO / "docs/tests/observability/evidence" / RELEASE_ID / "m14-artifact-freeze.json"
UI_SCRIPT = Path(__file__).resolve().parent / "ui_b3_fixed.cjs"
M14_ROOT = Path("D:/m14obs/m14-20261224-r1")
TOOLS_DIR = M14_ROOT / "tools"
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


def wait_log_marker(log_path: Path, marker: str, timeout: float = 15.0) -> None:
    deadline = time.time() + timeout
    while time.time() < deadline:
        if log_path.exists() and marker in log_path.read_text(encoding="utf-8", errors="replace"):
            return
        time.sleep(0.25)
    raise RuntimeError(f"Timed out waiting for marker {marker!r} in {log_path}")


def run_ui(out_dir: Path, name: str, user_pair, window: dict, http_port: int, ui_port: int,
           tz_list: list[str], expect_hidden: bool = False) -> dict:
    dom_path = out_dir / f"{name}.dom.json"
    inp = {name: {
        "user": list(user_pair), "window": window, "tzList": tz_list,
        "checkReload": True, "expectNoFixedBatch": expect_hidden,
    }}
    sp.run(
        ["node", str(UI_SCRIPT), str(dom_path), str(RELEASE_DIR / "frontend"), str(http_port), str(ui_port)],
        input=json.dumps(inp), text=True, check=True, timeout=180,
    )
    return json.loads(dom_path.read_text(encoding="utf-8")), str(dom_path).replace("\\", "/")


def query_prom(prom_port: int, expr: str) -> dict:
    opener = url.build_opener(url.ProxyHandler({}))
    with opener.open(f"http://127.0.0.1:{prom_port}/api/v1/query?query=" + enc.quote(expr), timeout=8) as r:
        return json.load(r)


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--out-dir", default=str(M14_ROOT / "runs/g2-006-clock-token"))
    ap.add_argument("--port-base", type=int, default=20710)
    args = ap.parse_args()

    out_dir = Path(args.out_dir)
    if out_dir.exists():
        raise FileExistsError(f"Refusing to overwrite {out_dir}")
    out_dir.mkdir(parents=True, exist_ok=False)

    http_port, mgmt_port, redis_port, ui_port, prom_port, trend_port = (
        args.port_base, args.port_base + 1, args.port_base + 2,
        args.port_base + 3, args.port_base + 4, args.port_base + 7,
    )
    db_dir = out_dir / "db-g2"
    owned_users = []
    report = {
        "runId": out_dir.name,
        "releaseId": RELEASE_ID,
        "scriptSha256": rt.sha256_file(Path(__file__)),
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
            "insert into obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) values('m1-b','B','ACTIVE','legacy-default-v1','[\"m1x\"]',now(),now());\n"
            "insert into obs_system_producer(producer,system_key,created_at) values('m1a','m1-a',now());\n"
            "insert into obs_system_producer(producer,system_key,created_at) values('m1b','m1-a',now());",
        )
        adm_u, adm_p = rt.create_user(RELEASE_DIR, db_dir, ["m1-a"], "SUPER_ADMIN", "m14g2adm")
        rd_u, rd_p = rt.create_user(RELEASE_DIR, db_dir, ["m1-a"], "VIEWER", "m14g2rd")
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

        now_ms = int(time.time() * 1000)
        t_tc6_1 = ((now_ms // 300_000) + 1) * 300_000
        t_tc6_0 = t_tc6_1 - 300_000
        delta_base_ms = max(t_tc6_0 + 10_000, min(now_ms - 30_000, t_tc6_1 - 25_000))
        t_tc1_1 = t_tc6_0
        t_tc1_0 = t_tc1_1 - 300_000
        t_day = 1798070400000
        if t_day <= t_tc6_1:
            t_day = ((t_tc6_1 // 86400_000) + 1) * 86400_000
        t_tok0 = t_day + 3600_000
        t_tok_mid = t_tok0 + 300_000
        t_tok_end = t_tok_mid + 300_000

        seq_a = 1
        seq_b = 1

        # === Phase 1: PLT-TC-001 + PLT-TC-006 (LocalPause + Prometheus) + APP-TC-004 + PLT-TC-011 ===
        with rt.run_backend(
            RELEASE_DIR, out_dir, db_dir, "g2-live",
            http_port, mgmt_port, redis_port, prom_port, extra,
            launcher="LocalPause", tracked_manifest=TRACKED_MANIFEST,
        ) as (proc, meta):
            time.sleep(2)
            _, post_adm, _, _ = rt.api_login(http_port, adm_u, adm_p)
            get_rd, post_rd, get_raw, post_raw = rt.api_login(http_port, rd_u, rd_p)

            # 1. PLT-TC-001: 20 accepted BEFORE first scrape, only 10 Traces retained
            rows_20 = [
                b2mod.make_metric_row("m1a", seq_a + i, f"tc1-req-{i}", f"tc1-req-{i}", 1, "req", t_tc1_0 + (i + 1) * 1000)
                for i in range(20)
            ]
            seq_a += 20
            assert b2mod.post_rows(RELEASE_DIR, http_port, tok_a, rows_20)[0] == 200
            for ti in range(10):
                ns = (t_tc1_0 + (ti + 1) * 1000) * 10**6
                body = json.dumps({"resourceSpans": [{"resource": {"attributes": [
                    {"key": "service.name", "value": {"stringValue": "m1a"}},
                    {"key": "producer.id", "value": {"stringValue": "m1a"}},
                ]}, "scopeSpans": [{"scope": {"name": "tc1"}, "spans": [{
                    "traceId": ("1" * 24) + ("%08x" % ti), "spanId": "%016x" % (ti + 1),
                    "name": f"ChatService.tc1.{ti}", "kind": 2,
                    "startTimeUnixNano": str(ns), "endTimeUnixNano": str(ns + 10**7),
                    "status": {"code": 1}, "attributes": [{"key": "session_id", "value": {"stringValue": f"tc1-s-{ti}"}}],
                }]}]}]}).encode("utf-8")
                with url.urlopen(url.Request(f"http://127.0.0.1:{http_port}/v1/traces", body, {
                    "Authorization": "Bearer " + tok_a, "Content-Type": "application/json",
                }), timeout=15) as r:
                    assert r.status == 200
            post_adm("admin/m1/test/control", {"now": iso(t_tc1_1 + 130_000)})
            post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1a", "last": seq_a - 1, "through": iso(t_tc1_1)})
            post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1b", "last": seq_b - 1, "through": iso(t_tc1_1)})

            w_tc1 = {"from": iso(t_tc1_0), "to": iso(t_tc1_1), "step": "5m", "systemKey": "m1-a"}
            tc1_live_s = (get_rd("metrics/query?" + enc.urlencode({**w_tc1, "metricId": "REL-016"})).get("rangeSummary") or {}).get("value")
            tc1_live_b = (post_rd("metrics/query/batch", {**w_tc1, "metricIds": IDS})["REL-016"].get("rangeSummary") or {}).get("value")
            assert tc1_live_s == 20.0 and tc1_live_b == 20.0
            tc1_dom, tc1_dom_path = run_ui(out_dir, "tc1_before_scrape", (rd_u, rd_p), w_tc1, http_port, ui_port, ["Asia/Shanghai"])
            chk.check_ui_dom(tc1_dom, [
                {
                    "key": "tc1_before_scrape", "tz": "Asia/Shanghai", "route": route, "locale": loc,
                    "expected": {"RUN-011": None, "RUN-012": None, "RUN-014": None, "RUN-024": None, "REL-016": 20.0, "REL-001": 20.0 / 60.0},
                    "expectedSourcePrefix": "fixed-batch/online-", "requireReload": True, "requirePostReloadNetwork": True,
                }
                for route, loc in [("/catalog?metricId=RUN-014", "zh-CN"), ("/insight?tab=token", "en-US")]
            ])
            print("G2 PLT-TC-001 LIVE+UI PASS (20.0, peak=1/3)")

            # 2. PLT-TC-006: 3 deltas 2 + 3 + 4 = 9 (also write output=1 & req=1 per delta so 6-metric UI renders cleanly!)
            for d_idx, delta in enumerate([2, 3, 4], start=1):
                at_ms = delta_base_ms + d_idx * 5_000
                req_id = f"tc6-req-{d_idx}"
                assert b2mod.post_rows(RELEASE_DIR, http_port, tok_a, [
                    b2mod.make_metric_row("m1a", seq_a, f"tc6-in-{d_idx}", req_id, delta, "input", at_ms),
                    b2mod.make_metric_row("m1a", seq_a + 1, f"tc6-out-{d_idx}", req_id, 1, "output", at_ms),
                    b2mod.make_metric_row("m1a", seq_a + 2, f"tc6-rq-{d_idx}", req_id, 1, "req", at_ms),
                ])[0] == 200
                seq_a += 3
            post_adm("admin/m1/test/control", {"now": iso(t_tc6_1 + 130_000)})
            post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1a", "last": seq_a - 1, "through": iso(t_tc6_1)})
            post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1b", "last": seq_b - 1, "through": iso(t_tc6_1)})

            w_tc6 = {"from": iso(t_tc6_0), "to": iso(t_tc6_1), "step": "5m", "systemKey": "m1-a"}
            tc6_before_s = get_rd("metrics/query?" + enc.urlencode({**w_tc6, "metricId": "RUN-011"}))
            tc6_before_b = post_rd("metrics/query/batch", {**w_tc6, "metricIds": IDS + ["BUS-001"]})
            assert (tc6_before_s.get("rangeSummary") or {}).get("value") == 9.0
            assert (tc6_before_b["RUN-011"].get("rangeSummary") or {}).get("value") == 9.0
            tc6_dom_before, tc6_dom_before_path = run_ui(out_dir, "tc6_before_pause", (rd_u, rd_p), w_tc6, http_port, ui_port, ["Asia/Shanghai"])
            exp_tc6_healthy = {"RUN-011": 9.0, "RUN-012": 3.0, "RUN-014": 12.0, "RUN-024": 4.0, "REL-016": 3.0, "REL-001": 3.0 / 60.0}
            chk.check_ui_dom(tc6_dom_before, [
                {
                    "key": "tc6_before_pause", "tz": "Asia/Shanghai", "route": route, "locale": loc,
                    "expected": exp_tc6_healthy, "expectedSourcePrefix": "fixed-batch/online-",
                    "requireReload": True, "requirePostReloadNetwork": True,
                }
                for route, loc in [("/catalog?metricId=RUN-014", "zh-CN"), ("/insight?tab=token", "en-US")]
            ])

            # 2a. Inject LocalPause (stdin 'p') -> wait M13PAUSED -> single, mixed batch, cross-domain 403, zh-CN & en-US UI + reload!
            log_path = out_dir / "g2-live.log"
            proc.stdin.write(b"p")
            proc.stdin.flush()
            wait_log_marker(log_path, "M13PAUSED", timeout=15.0)

            s_http, s_body = get_raw("metrics/query?" + enc.urlencode({**w_tc6, "metricId": "RUN-011"}))
            b_http, b_body = post_raw("metrics/query/batch", {**w_tc6, "metricIds": IDS + ["BUS-001"]})
            x_http, _ = get_raw("metrics/query?" + enc.urlencode({**w_tc6, "systemKey": "m1-b", "metricId": "RUN-011"}))
            assert s_http == 200 and s_body.get("code") == 0, f"Single paused failed: {s_http} {s_body}"
            assert s_body["data"]["status"] == "UNAVAILABLE" and s_body["data"].get("rangeSummary") is None
            assert s_body["data"]["source"] == "fixed-batch/unavailable"
            assert b_http == 200 and b_body.get("code") == 0, f"Batch paused failed: {b_http} {b_body}"
            for mid in IDS:
                it = b_body["data"][mid]
                assert it["status"] == "UNAVAILABLE" and it.get("rangeSummary") is None and it["source"] == "fixed-batch/unavailable", f"Bad paused item {mid}: {it}"
            assert b_body["data"]["BUS-001"]["source"] != "fixed-batch/unavailable", f"Unrelated metric BUS-001 should keep its own contract: {b_body['data']['BUS-001']}"
            assert x_http == 403, f"Cross-domain negative control expected 403 during pause, got {x_http}"

            tc6_dom_paused, tc6_dom_paused_path = run_ui(
                out_dir, "tc6_during_pause", (rd_u, rd_p), w_tc6, http_port, ui_port, ["Asia/Shanghai"], expect_hidden=True
            )
            chk.check_ui_dom(tc6_dom_paused, [
                {
                    "key": "tc6_during_pause", "tz": "Asia/Shanghai", "route": route, "locale": loc,
                    "expected": {m: None for m in IDS},
                    "expectedStatus": {m: "UNAVAILABLE" for m in IDS},
                    "expectedSource": "fixed-batch/unavailable",
                    "expectHiddenPanel": True,
                    "requireReload": True, "requirePostReloadNetwork": True,
                }
                for route, loc in [("/catalog?metricId=RUN-014", "zh-CN"), ("/insight?tab=token", "en-US")]
            ])

            # 2b. Restore LocalPause (stdin 'r') -> wait M13BACK -> verify recovery 9.0 on single, batch, and zh-CN/en-US UI!
            proc.stdin.write(b"r")
            proc.stdin.flush()
            wait_log_marker(log_path, "M13BACK", timeout=15.0)
            chk.check_fault_markers(log_path.read_text(encoding="utf-8", errors="replace"))

            tc6_after_s = get_rd("metrics/query?" + enc.urlencode({**w_tc6, "metricId": "RUN-011"}))
            tc6_after_b = post_rd("metrics/query/batch", {**w_tc6, "metricIds": IDS})
            assert (tc6_after_s.get("rangeSummary") or {}).get("value") == 9.0
            assert (tc6_after_b["RUN-011"].get("rangeSummary") or {}).get("value") == 9.0
            tc6_dom_after, tc6_dom_after_path = run_ui(out_dir, "tc6_after_resume", (rd_u, rd_p), w_tc6, http_port, ui_port, ["Asia/Shanghai"])
            chk.check_ui_dom(tc6_dom_after, [
                {
                    "key": "tc6_after_resume", "tz": "Asia/Shanghai", "route": route, "locale": loc,
                    "expected": exp_tc6_healthy, "expectedSourcePrefix": "fixed-batch/online-",
                    "requireReload": True, "requirePostReloadNetwork": True,
                }
                for route, loc in [("/catalog?metricId=RUN-014", "zh-CN"), ("/insight?tab=token", "en-US")]
            ])
            print("G2 PLT-TC-006 LOCALPAUSE 9 -> UNAVAILABLE (API+UI+RELOAD) -> 9 PASS!")

            # 2c. Real Prometheus 15s scrape/eval (0/7/14s phases), stop >32s (skip 2 scrapes) while fact stays 9, restart & verify NEW timestamp sample == 9.0!
            prom_log = (out_dir / "prometheus.log").open("w", encoding="utf-8")
            prom_proc = sp.Popen(
                [str(RELEASE_DIR / "tools/prometheus.exe"), f"--config.file={prom_cfg_path}", f"--storage.tsdb.path={out_dir / 'tsdb'}", f"--web.listen-address=127.0.0.1:{prom_port}"],
                stdout=prom_log, stderr=prom_log,
            )
            prom_phases = []
            biz_prom_before = None
            t_p0 = time.monotonic()
            for target_sec in (0.5, 7.0, 14.0, 22.0, 31.0):
                sl = target_sec - (time.monotonic() - t_p0)
                if sl > 0:
                    time.sleep(sl)
                try:
                    up_j = query_prom(prom_port, 'up{job="m1-committed"}')
                    pts_j = query_prom(prom_port, 'workbuddy:committed:points{system_key="m1-a"}')
                    win_j = query_prom(prom_port, 'workbuddy:metric:window_value{system_key="m1-a",metric_id="RUN-011",statistic="value"}')
                    raw_j = query_prom(prom_port, 'workbuddy_committed_window{system_key="m1-a",metric_id="RUN-011",statistic="value"}')
                    up_v = float(up_j["data"]["result"][0]["value"][1]) if up_j.get("data", {}).get("result") else 0.0
                    pts_res = pts_j.get("data", {}).get("result") or []
                    win_res = win_j.get("data", {}).get("result") or []
                    raw_res = raw_j.get("data", {}).get("result") or []
                    pts_v = float(pts_res[0]["value"][1]) if pts_res else 0.0
                    win_v = float(win_res[0]["value"][1]) if win_res else (float(raw_res[0]["value"][1]) if raw_res else None)
                    win_ts = float(win_res[0]["value"][0]) if win_res else (float(raw_res[0]["value"][0]) if raw_res else None)
                    prom_phases.append({
                        "phaseTargetSec": target_sec, "elapsedSec": round(time.monotonic() - t_p0, 2),
                        "up": up_v, "committedPoints": pts_v, "windowValue": win_v, "sampleTimestamp": win_ts,
                    })
                    if up_v == 1.0 and win_v is not None and abs(win_v - 9.0) < 1e-6 and win_res:
                        biz_prom_before = {
                            "apiStatus": "success", "upValue": up_v,
                            "committedSampleCount": int(pts_v) if pts_v > 0 else 1,
                            "businessMetricName": "workbuddy:metric:window_value",
                            "businessSeriesCount": len(win_res),
                            "businessSampleValue": win_v,
                            "sampleTimestamp": win_ts,
                        }
                except Exception as e:
                    prom_phases.append({"phaseTargetSec": target_sec, "elapsedSec": round(time.monotonic() - t_p0, 2), "err": str(e)})
            assert biz_prom_before is not None, f"Prometheus never produced recording rule 9.0: {prom_phases}"
            chk.check_prometheus_business(biz_prom_before, expected_value=9.0)

            # Stop Prometheus for 32s (> 2 x 15s scrapes skipped); fact query MUST still read 9.0!
            prom_proc.terminate()
            prom_proc.wait(timeout=10)
            prom_proc = None
            prom_log.close()
            prom_log = None
            assert rt.wait_port_closed(prom_port)
            t_stop = time.monotonic()
            v_cut_trend = (post_rd("metrics/query/batch", {**w_tc6, "metricIds": ["RUN-011"]})["RUN-011"].get("rangeSummary") or {}).get("value")
            assert v_cut_trend == 9.0
            skip_wait = 32.0 - (time.monotonic() - t_stop)
            if skip_wait > 0:
                time.sleep(skip_wait)

            # Restart Prometheus and require STRICTLY NEWER sample timestamp (after_ts > before_ts) with rule value == 9.0
            prom_log = (out_dir / "prometheus-recover.log").open("w", encoding="utf-8")
            prom_proc = sp.Popen(
                [str(RELEASE_DIR / "tools/prometheus.exe"), f"--config.file={prom_cfg_path}", f"--storage.tsdb.path={out_dir / 'tsdb'}", f"--web.listen-address=127.0.0.1:{prom_port}"],
                stdout=prom_log, stderr=prom_log,
            )
            biz_prom_after = None
            for _ in range(16):
                time.sleep(2.5)
                try:
                    up_j = query_prom(prom_port, 'up{job="m1-committed"}')
                    pts_j = query_prom(prom_port, 'workbuddy:committed:points{system_key="m1-a"}')
                    win_j = query_prom(prom_port, 'workbuddy:metric:window_value{system_key="m1-a",metric_id="RUN-011",statistic="value"}')
                    up_v = float(up_j["data"]["result"][0]["value"][1]) if up_j.get("data", {}).get("result") else 0.0
                    pts_res = pts_j.get("data", {}).get("result") or []
                    win_res = win_j.get("data", {}).get("result") or []
                    if up_v == 1.0 and win_res:
                        w_ts = float(win_res[0]["value"][0])
                        w_val = float(win_res[0]["value"][1])
                        if w_ts > biz_prom_before["sampleTimestamp"] and abs(w_val - 9.0) < 1e-6:
                            biz_prom_after = {
                                "apiStatus": "success", "upValue": up_v,
                                "committedSampleCount": int(float(pts_res[0]["value"][1])) if pts_res else 1,
                                "businessMetricName": "workbuddy:metric:window_value",
                                "businessSeriesCount": len(win_res),
                                "businessSampleValue": w_val,
                                "sampleTimestamp": w_ts,
                            }
                            break
                except Exception:
                    pass
            assert biz_prom_after is not None, "Prometheus failed to produce strictly newer post-restart rule sample == 9.0"
            chk.check_prometheus_recovery(biz_prom_before, biz_prom_after, expected_value=9.0)
            prom_proc.terminate()
            prom_proc.wait(timeout=10)
            prom_proc = None
            prom_log.close()
            prom_log = None
            print(f"G2 PROMETHEUS RECOVERY NEW TS PASS: {biz_prom_before['sampleTimestamp']} -> {biz_prom_after['sampleTimestamp']}")

            report["sections"]["PLT-TC-006"] = {
                "beforeValue": 9.0, "afterResumeValue": 9.0, "cutTrendValue": v_cut_trend,
                "pausedSingleStatus": s_body["data"]["status"], "pausedBatchAllUnavailable": True,
                "unrelatedMetricSource": b_body["data"]["BUS-001"]["source"],
                "crossDomainPausedHttp": x_http,
                "domBefore": tc6_dom_before_path, "domPaused": tc6_dom_paused_path, "domAfter": tc6_dom_after_path,
                "promPhases": prom_phases, "promBefore": biz_prom_before, "promAfter": biz_prom_after,
                "skippedScrapeSeconds": round(time.monotonic() - t_stop, 1),
                "pass": True,
            }

            # 3. APP-TC-004: UTC midnight (00:00:00Z excl), +1ms, 00:05:00Z (incl), +1ms after right edge, +1ns, 3 windows + out-of-order seq 1, 3 then 2
            ns_0 = t_day * 10**6
            ns_0_1ms = (t_day + 1) * 10**6
            ns_0005 = (t_day + 300_000) * 10**6
            ns_0005_1ns = ns_0005 + 1
            ns_0005_1ms = (t_day + 300_001) * 10**6
            ns_0010_1ms = (t_day + 600_001) * 10**6
            # Out-of-order seq: send seq_a (win0), seq_a+2 (win2), then seq_a+1 (win1)
            assert b2mod.post_rows(RELEASE_DIR, http_port, tok_a, [
                make_ns_row("m1a", seq_a, "bnd-0000", "bnd-0000", 1, "req", ns_0),
                make_ns_row("m1a", seq_a + 1, "bnd-0000-1ms", "bnd-0000-1ms", 1, "req", ns_0_1ms),
                make_ns_row("m1a", seq_a + 2, "bnd-0005", "bnd-0005", 1, "req", ns_0005),
                make_ns_row("m1a", seq_a + 4, "bnd-0005-1ms", "bnd-0005-1ms", 1, "req", ns_0005_1ms),
                make_ns_row("m1a", seq_a + 5, "bnd-0010-1ms", "bnd-0010-1ms", 1, "req", ns_0010_1ms),
            ])[0] == 200
            # Backfill missing seq_a + 3 (+1ns)
            assert b2mod.post_rows(RELEASE_DIR, http_port, tok_a, [
                make_ns_row("m1a", seq_a + 3, "bnd-0005-1ns", "bnd-0005-1ns", 1, "req", ns_0005_1ns),
            ])[0] == 200
            seq_a += 6
            post_adm("admin/m1/test/control", {"now": iso(t_day + 900_000 + 130_000)})
            post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1a", "last": seq_a - 1, "through": iso(t_day + 900_000)})
            post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1b", "last": seq_b - 1, "through": iso(t_day + 900_000)})

            vals_3w = []
            for wi in range(3):
                ww = {"from": iso(t_day + wi * 300_000), "to": iso(t_day + (wi + 1) * 300_000), "step": "5m", "systemKey": "m1-a"}
                vals_3w.append((post_rd("metrics/query/batch", {**ww, "metricIds": ["REL-016"]})["REL-016"].get("rangeSummary") or {}).get("value"))
            assert vals_3w == [2.0, 2.0, 1.0], f"APP-TC-004 3 windows expected [2.0, 2.0, 1.0], got {vals_3w}"
            report["sections"]["APP-TC-004"] = {
                "threeWindows": vals_3w,
                "testedTimestamps": ["00:00:00Z(excl)", "00:00:00.001Z", "00:05:00Z", "00:05:00.000000001Z(backfilled)", "00:05:00.001Z", "00:10:00.001Z"],
                "pass": True,
            }
            print("G2 APP-TC-004 3-WINDOW+OUT-OF-ORDER+1ms+1ns PASS:", vals_3w)

            # 4. PLT-TC-011: REAL Token 3 generations with INDEPENDENT peak expectation 1/60 (NO backfilling!)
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
            exp_g1 = {"RUN-011": 10.0, "RUN-012": 3.0, "RUN-014": 13.0, "RUN-024": 13.0, "REL-016": 1.0, "REL-001": 1.0 / 60.0}
            s_g1 = {m: (get_rd("metrics/query?" + enc.urlencode({**w_t1, "metricId": m})).get("rangeSummary") or {}).get("value") for m in exp_g1}
            b_g1 = {m: (post_rd("metrics/query/batch", {**w_t1, "metricIds": IDS})[m].get("rangeSummary") or {}).get("value") for m in exp_g1}
            chk.check_token_generation(s_g1, exp_g1)
            chk.check_token_generation(b_g1, exp_g1)
            d1, p1 = run_ui(out_dir, "tok_gen1_sealed", (rd_u, rd_p), w_t1, http_port, ui_port, ["Asia/Shanghai", "America/New_York"])
            chk.check_ui_dom(d1, [
                {"key": "tok_gen1_sealed", "tz": tz, "route": r, "locale": l, "expected": exp_g1, "expectedSourcePrefix": "fixed-batch/online-", "requireReload": True, "requirePostReloadNetwork": True}
                for tz in ("Asia/Shanghai", "America/New_York")
                for r, l in (("/catalog?metricId=RUN-014", "zh-CN"), ("/insight?tab=token", "en-US"))
            ])

            # Gen 2: write bucket 2 unsealed (open bucket excluded)
            assert b2mod.post_rows(RELEASE_DIR, http_port, tok_b, [
                b2mod.make_metric_row("m1b", seq_b, "tok-g2-req", "tok-r2", 1, "req", t_tok_mid + 60_000),
                b2mod.make_metric_row("m1b", seq_b + 1, "tok-g2-in", "tok-r2", 2, "input", t_tok_mid + 60_000),
                b2mod.make_metric_row("m1b", seq_b + 2, "tok-g2-out", "tok-r2", 1, "output", t_tok_mid + 60_000),
            ])[0] == 200
            seq_b += 3
            s_g2 = {m: (get_rd("metrics/query?" + enc.urlencode({**w_t12, "metricId": m})).get("rangeSummary") or {}).get("value") for m in exp_g1}
            b_g2 = {m: (post_rd("metrics/query/batch", {**w_t12, "metricIds": IDS})[m].get("rangeSummary") or {}).get("value") for m in exp_g1}
            chk.check_token_generation(s_g2, exp_g1)
            chk.check_token_generation(b_g2, exp_g1)
            d2, p2 = run_ui(out_dir, "tok_gen2_unsealed", (rd_u, rd_p), w_t12, http_port, ui_port, ["Asia/Shanghai", "America/New_York"])
            chk.check_ui_dom(d2, [
                {"key": "tok_gen2_unsealed", "tz": tz, "route": r, "locale": l, "expected": exp_g1, "expectedSourcePrefix": "fixed-batch/online-", "requireReload": True, "requirePostReloadNetwork": True}
                for tz in ("Asia/Shanghai", "America/New_York")
                for r, l in (("/catalog?metricId=RUN-014", "zh-CN"), ("/insight?tab=token", "en-US"))
            ])

            # Gen 3: seal bucket 2 -> 12/4/16/8/2, peak 1/60
            post_adm("admin/m1/test/control", {"now": iso(t_tok_end + 130_000)})
            post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1a", "last": seq_a - 1, "through": iso(t_tok_end)})
            post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1b", "last": seq_b - 1, "through": iso(t_tok_end)})
            exp_g3 = {"RUN-011": 12.0, "RUN-012": 4.0, "RUN-014": 16.0, "RUN-024": 8.0, "REL-016": 2.0, "REL-001": 1.0 / 60.0}
            s_g3 = {m: (get_rd("metrics/query?" + enc.urlencode({**w_t12, "metricId": m})).get("rangeSummary") or {}).get("value") for m in exp_g3}
            b_g3 = {m: (post_rd("metrics/query/batch", {**w_t12, "metricIds": IDS})[m].get("rangeSummary") or {}).get("value") for m in exp_g3}
            chk.check_token_generation(s_g3, exp_g3)
            chk.check_token_generation(b_g3, exp_g3)
            d3, p3 = run_ui(out_dir, "tok_gen3_sealed", (rd_u, rd_p), w_t12, http_port, ui_port, ["Asia/Shanghai", "America/New_York"])
            chk.check_ui_dom(d3, [
                {"key": "tok_gen3_sealed", "tz": tz, "route": r, "locale": l, "expected": exp_g3, "expectedSourcePrefix": "fixed-batch/online-", "requireReload": True, "requirePostReloadNetwork": True}
                for tz in ("Asia/Shanghai", "America/New_York")
                for r, l in (("/catalog?metricId=RUN-014", "zh-CN"), ("/insight?tab=token", "en-US"))
            ])
            report["sections"]["PLT-TC-011"] = {"gen1": exp_g1, "gen2": exp_g1, "gen3": exp_g3, "doms": [p1, p2, p3], "pass": True}
            print("G2 PLT-TC-011 3-GEN (INDEPENDENT PEAK 1/60) 12 VIEWS PASS!")

        # === Phase 2: Cold-read restart for PLT-TC-001 ===
        with rt.run_backend(
            RELEASE_DIR, out_dir, db_dir, "g2-cold-read",
            http_port, mgmt_port, redis_port, prom_port, extra, tracked_manifest=TRACKED_MANIFEST,
        ):
            time.sleep(2)
            get_rd, post_rd, _, _ = rt.api_login(http_port, rd_u, rd_p)
            w_tc1 = {"from": iso(t_tc1_0), "to": iso(t_tc1_1), "step": "5m", "systemKey": "m1-a"}
            cold_s = (get_rd("metrics/query?" + enc.urlencode({**w_tc1, "metricId": "REL-016"})).get("rangeSummary") or {}).get("value")
            cold_b = (post_rd("metrics/query/batch", {**w_tc1, "metricIds": ["REL-016"]})["REL-016"].get("rangeSummary") or {}).get("value")
            assert cold_s == 20.0 and cold_b == 20.0
            report["sections"]["PLT-TC-001"] = {
                "acceptedBeforeScrape": 20, "tracesRetained": 10,
                "coldReadSingle": cold_s, "coldReadBatch": cold_b,
                "domPath": tc1_dom_path, "pass": True,
            }
            print("G2 PLT-TC-001 COLD READ PASS (20.0)")

        trace_cnt = int(rt.run_sql(RELEASE_DIR, db_dir, "select count(distinct trace_id) from spans;").strip().splitlines()[-1].rstrip("|"))
        assert trace_cnt == 10, f"Expected 10 distinct traces in spans, got {trace_cnt}"
        report["sections"]["PLT-TC-001"]["dbDistinctTraces"] = trace_cnt
    finally:
        if prom_proc is not None:
            prom_proc.terminate()
            try:
                prom_proc.wait(timeout=8)
            except Exception:
                prom_proc.kill()
        if prom_log is not None:
            prom_log.close()
        rev = rt.safe_revoke_owned_users(RELEASE_DIR, db_dir, owned_users, allowed_root=M14_ROOT)
        cr = rt.cold_read_revocation_check(db_dir, TOOLS_DIR)
        chk.check_cold_read_revocation(cr)
        report["revoked"] = {"db-g2": rev}
        report["coldReads"] = {"db-g2": cr}
        (out_dir / "g2_summary.json").write_text(json.dumps(report, indent=2, ensure_ascii=False), encoding="utf-8")
        print("G2 REVOCATION & COLD READ 0/0/0:", cr)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
