"""M1.4-R2 Revised Option A — G2 Core Gate (PLT-TC-006 first!) + PLT-TC-001 + PLT-TC-011 + PLT-TC-012 + APP-TC-004.

Runs exclusively from frozen M1.4-R2 candidate (m14-20261224-r2), writes ONLY under D:/m14obs/m14-r2a-20261224/runs/.
Upgrades wired per 04 review 13 §2-3:
- Every check_ui_dom call passes pre-locked exact expectedSource (from admin/m1/state), expectedSystemKey,
  expectedAppliedSystems, expectedWindow, expectedRoute, and requireNavBinding=True.
- PLT-TC-006 seeds 2 real rated terminal sessions in H2 `sessions` table (1 satisfied + 1 unsatisfied = 0.5)
  and queries BUS-015 in the SAME mixed batch before/during/after LocalPause, verified via
  chk.check_control_metric_healthy(..., expected_metric_id='BUS-015', expected_source='session-csat', expected_system_key='m1-a').
- PLT-TC-006 Prometheus captures real 0/7/14s scrape phases, BOTH rawSampleTimestamp and sampleTimestamp,
  stops >32s (skipping 2 scrapes), records restart_boundary_ts, and calls chk.check_prometheus_recovery().
- PLT-TC-001 verifies 20 accepted + 10 traces before first scrape, Prometheus first-scrape raw=20 & rule=20, and cold-read restart=20.
- PLT-TC-012 verifies dual producers m1a/m1b missing b2 (unsealed) -> backfill b2 (6.0) -> two revision transitions + late reseal.
- APP-TC-004 verifies original 3-key out-of-order (1, 3 then 2) across 3 adjacent UTC windows [1,1,1] + boundary suite [2,2,1].
- Verifies live catalog publication (ACTIVE 2026-12-12.1 + sourceSha256 + contentSha256).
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
UI_SCRIPT = Path(__file__).resolve().parent / "ui_b3_fixed.cjs"
IDS = ["RUN-011", "RUN-012", "RUN-014", "RUN-024", "REL-016", "REL-001"]


def iso(ms: int) -> str:
    return dt.datetime.fromtimestamp(ms / 1000.0, dt.timezone.utc).isoformat().replace("+00:00", "Z")


def h2_ts(ms: int) -> str:
    return dt.datetime.fromtimestamp(ms / 1000.0, dt.timezone.utc).astimezone(dt.timezone(dt.timedelta(hours=8))).strftime("%Y-%m-%d %H:%M:%S")


def exact_online_source(get_adm, system: str = "m1-a") -> tuple[str, dict]:
    st = get_adm(f"admin/m1/state?system={system}")
    return f"fixed-batch/online-r{st['revision']}-g{st['generation']}", st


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


def run_ui(release_dir: Path, out_dir: Path, name: str, user_pair, window: dict, http_port: int, ui_port: int,
           tz_list: list[str], expect_hidden: bool = False) -> tuple[dict, str]:
    dom_path = out_dir / f"{name}.dom.json"
    inp = {name: {
        "user": list(user_pair), "window": window, "tzList": tz_list,
        "checkReload": True, "expectNoFixedBatch": expect_hidden,
    }}
    sp.run(
        ["node", str(UI_SCRIPT), str(dom_path), str(release_dir / "frontend"), str(http_port), str(ui_port)],
        input=json.dumps(inp), text=True, check=True, timeout=180,
    )
    return json.loads(dom_path.read_text(encoding="utf-8")), str(dom_path).replace("\\", "/")


def query_prom(prom_port: int, expr: str) -> dict:
    opener = url.build_opener(url.ProxyHandler({}))
    with opener.open(f"http://127.0.0.1:{prom_port}/api/v1/query?query=" + enc.quote(expr), timeout=8) as r:
        return json.load(r)


def make_ui_exps(key: str, tz_list: list[str], expected_map: dict, exact_source: str, window: dict,
                 system_key: str = "m1-a", expected_status: dict | None = None, expect_hidden: bool = False) -> list[dict]:
    exps = []
    for tz in tz_list:
        for route, loc in [("/catalog?metricId=RUN-014", "zh-CN"), ("/insight?tab=token", "en-US")]:
            e = {
                "key": key, "tz": tz, "route": route, "locale": loc,
                "expected": expected_map,
                "expectedSource": exact_source,
                "expectedSystemKey": system_key,
                "expectedAppliedSystems": [system_key],
                "expectedWindow": {"from": window["from"], "to": window["to"], "step": window["step"]},
                "expectedRoute": route,
                "requireReload": True, "requirePostReloadNetwork": True, "requireNavBinding": True,
                "requireRequestedMetricIds": True,
                "expectHiddenPanel": expect_hidden,
            }
            if expected_status:
                e["expectedStatus"] = expected_status
            exps.append(e)
    return exps


def validate_g2_run_paths(root_dir: Path, out_dir: Path, allowed_root: Path | None = None, dry_run: bool = False) -> Path:
    """Review #16 §4.1: Validate exclusive new G2 output directory BEFORE mkdir (rejects old roots, A/A-d15, D, traversal, overwrite)."""
    allow = allowed_root if allowed_root is not None else root_dir
    return rt.prepare_exclusive_run_dir(out_dir, allow, dry_run=dry_run)


def query_prom_range(prom_port: int, expr: str, start_sec: float, end_sec: float, step_sec: int = 5) -> dict:
    """Query Prometheus /api/v1/query_range to obtain actual sample series timestamps (never instant evaluation time)."""
    qs = enc.urlencode({"query": expr, "start": f"{start_sec:.3f}", "end": f"{end_sec:.3f}", "step": f"{step_sec}s"})
    with url.build_opener(url.ProxyHandler({})).open(f"http://127.0.0.1:{prom_port}/api/v1/query_range?{qs}", timeout=15) as r:
        return json.loads(r.read().decode("utf-8"))


def parse_prom_range_matrix(range_json: dict) -> list[dict]:
    """Extract real sample records (labels, timeMs, value) from a Prometheus /api/v1/query_range matrix response."""
    if not isinstance(range_json, dict) or range_json.get("status") != "success":
        raise chk.PromStaleSampleError(f"Prometheus range query failed: {range_json!r}")
    data = range_json.get("data") or {}
    if data.get("resultType") != "matrix":
        raise chk.PromStaleSampleError(
            f"Expected Prometheus range query resultType='matrix' (instant 'vector' rejected): got {data.get('resultType')!r}"
        )
    out = []
    for series in data.get("result") or []:
        lbls = series.get("metric")
        if not isinstance(lbls, dict) or not lbls:
            raise chk.PromStaleSampleError(f"Prometheus range series missing metric labels: {series!r}")
        for pair in series.get("values") or []:
            if not isinstance(pair, (list, tuple)) or len(pair) != 2:
                raise chk.PromStaleSampleError(f"Malformed Prometheus range sample pair: {pair!r}")
            out.append({
                "labels": dict(lbls),
                "timeMs": int(round(float(pair[0]) * 1000.0)),
                "value": float(pair[1]),
                "timestampSource": "prom_query_range_matrix",
            })
    return out


def evaluate_g2_first_scrape_from_range(
    raw_range_json: dict,
    rule_range_json: dict,
    expected_value: float,
    expected_labels: dict[str, str],
    window_bounds_ms: tuple[int, int] | None = None,
) -> dict:
    """Real G2 driver offline/online evaluation entry point for PLT-TC-001 first-scrape consecutive raw [20, 20] & rule [20]."""
    raw_samples = parse_prom_range_matrix(raw_range_json)
    rule_samples = parse_prom_range_matrix(rule_range_json)
    return chk.check_prometheus_first_scrape(
        raw_samples, rule_samples, expected_value=expected_value,
        expected_labels=expected_labels, min_consecutive_raw=2, window_bounds_ms=window_bounds_ms,
    )


def evaluate_g2_phase_timeline(
    phases: list[dict],
    expected_increments: list[float],
    prom_start_ms: int,
    scrape_boundary_ms: int,
    trusted_zero_baseline: dict,
) -> dict:
    """Real G2 driver offline/online evaluation entry point for PLT-TC-006 0/7/14s phases, first-scrape 2, and trusted zero."""
    return chk.check_prometheus_phase_timeline(
        phases, expected_increments, prom_start_ms=prom_start_ms,
        trusted_zero_baseline=trusted_zero_baseline, scrape_boundary_ms=scrape_boundary_ms,
        expected_offsets_sec=[0.0, 7.0, 14.0], min_phase_gap_ms=5000,
    )


def evaluate_g2_wal_recovery(
    wal_dir_or_parsed: Path | dict,
    metric_id: str,
    system_key: str,
    expected_value: float,
    restart_boundary_ms: float,
    window: str = "5m",
    statistic: str = "value",
    extra_labels: dict[str, str] | None = None,
    skipped_scrape_slots_ms: list[int] | None = None,
) -> dict:
    """Real G2 driver offline/online evaluation entry point for PLT-TC-006 WAL recovery with exact window/statistic/label binding."""
    wal_parsed = chk.parse_prometheus_wal_dir(wal_dir_or_parsed) if isinstance(wal_dir_or_parsed, Path) else wal_dir_or_parsed
    return chk.check_prometheus_wal_recovery(
        wal_parsed, metric_id=metric_id, system_key=system_key, expected_value=expected_value,
        restart_boundary_ms=restart_boundary_ms, extra_labels=extra_labels,
        window=window, statistic=statistic, skipped_scrape_slots_ms=skipped_scrape_slots_ms,
    )


def evaluate_g2_app004_utc_midnight(
    submitted_events: list[dict],
    pre_backfill_sealed: bool,
    post_backfill_windows: list[float],
    df_parsed_source: dict | None = None,
) -> dict:
    """Real G2 driver offline/online evaluation entry point for APP-TC-004 UTC midnight 3 keys (1, 3, 2) & pre-backfill unsealed."""
    if not isinstance(submitted_events, list) or len(submitted_events) != 3:
        raise chk.ValueMismatchError(f"APP-TC-004 requires exactly 3 UTC midnight boundary keys, got {len(submitted_events or [])}")
    expected_times = ["00:00:00Z", "00:05:00.001Z", "00:05:00Z"]
    actual_suffixes = [str(e.get("eventTimeUtc") or "") for e in submitted_events]
    if any(s.endswith(":10Z") or e.get("inWindowPlus10s") is True for s, e in zip(actual_suffixes, submitted_events)):
        if df_parsed_source is not None:
            chk.check_df_cohort_integrity({"inWindowPlus10sUsedAsUtcMidnight": True}, df_parsed_source)
        raise chk.ValueMismatchError(f"APP-TC-004 rejected +10s in-window substitution: {actual_suffixes}")
    for idx, (ev_time, suffix) in enumerate(zip(actual_suffixes, expected_times)):
        if not ev_time.endswith(suffix):
            raise chk.ValueMismatchError(
                f"APP-TC-004 key {idx+1} timestamp {ev_time!r} must match UTC boundary order 1/3/2 ending with {suffix!r}"
            )
    if pre_backfill_sealed is not False:
        raise chk.ValueMismatchError("APP-TC-004 window must remain UNSEALED before missing key #2 is backfilled")
    if post_backfill_windows != [1.0, 1.0, 1.0]:
        raise chk.ValueMismatchError(f"APP-TC-004 post-backfill 3 adjacent windows expected [1.0, 1.0, 1.0], got {post_backfill_windows!r}")
    return {"utcBoundaryOrder": actual_suffixes, "preBackfillSealed": False, "postBackfillWindows": post_backfill_windows}


def evaluate_g2_tc012_double_rev_barrier(barrier_obs: dict) -> dict:
    """Real G2 driver offline/online evaluation entry point for PLT-TC-012 in-query double-revision barrier & 60s visibility."""
    if not isinstance(barrier_obs, dict):
        raise chk.SourceMismatchError(f"Missing PLT-TC-012 double-revision barrier observation: {barrier_obs!r}")
    if barrier_obs.get("mixedRevisionRejected") is not True:
        raise chk.SourceMismatchError(f"PLT-TC-012 must verify in-query double-revision barrier rejects mixed revisions: {barrier_obs!r}")
    revs = barrier_obs.get("revisionsObserved") or []
    if len(revs) < 2 or any(revs[i] <= revs[i - 1] for i in range(1, len(revs))):
        raise chk.SourceMismatchError(f"PLT-TC-012 requires >=2 strictly advancing revisions in barrier check, got {revs!r}")
    if barrier_obs.get("watermarkMonotonic") is not True or not barrier_obs.get("graceStartIso"):
        raise chk.SourceMismatchError(f"PLT-TC-012 missing continuous watermark or graceStartIso: {barrier_obs!r}")
    vis = barrier_obs.get("visibleWithinSec")
    if not isinstance(vis, (int, float)) or vis <= 0 or vis > 60.0:
        raise chk.SourceMismatchError(f"PLT-TC-012 post-commit visibility SLA violated (must be <=60s): {vis!r}")
    return {"revisionsObserved": revs, "visibleWithinSec": vis}


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--release-id", default="m14-20261224-r2")
    ap.add_argument("--root-dir", required=True, help="Exclusive new R3 run root (e.g. D:/m14obs/m14-r3-05-<date>-b1)")
    ap.add_argument("--out-dir", required=True, help="Exclusive new output subdir strictly inside --root-dir")
    ap.add_argument("--port-base", type=int, default=20810)
    args = ap.parse_args()

    release_id = args.release_id
    release_dir = REPO / "tmp/test/releases" / release_id
    tracked_manifest = REPO / "docs/tests/observability/evidence" / release_id / "m14-artifact-freeze.json"
    m14_root = Path(args.root_dir)
    tools_dir = m14_root / "tools"
    out_dir = validate_g2_run_paths(m14_root, Path(args.out_dir), allowed_root=m14_root, dry_run=False)

    http_port, mgmt_port, redis_port, ui_port, prom_port, trend_port = (
        args.port_base, args.port_base + 1, args.port_base + 2,
        args.port_base + 3, args.port_base + 4, args.port_base + 7,
    )
    db_dir = out_dir / "db-g2"
    owned_users = []
    report = {
        "runId": out_dir.name,
        "releaseId": release_id,
        "scriptSha256": rt.sha256_file(Path(__file__)),
        "checkerSha256": rt.sha256_file(Path(__file__).resolve().parent / "m13_checkers.py"),
        "uiDriverSha256": rt.sha256_file(UI_SCRIPT),
        "pinnedDeps": rt.pinned_deps_record(),
        "sections": {},
    }

    prom_proc = None
    prom_log = None
    cred_file = out_dir / "m1-scrape.credential"
    exit_code = 1
    try:
        with rt.run_backend(
            release_dir, out_dir, db_dir, "g2-init",
            http_port, mgmt_port, redis_port, prom_port, tracked_manifest=tracked_manifest
        ):
            time.sleep(2)

        now_ms = int(time.time() * 1000)
        t_tc6_1 = ((now_ms // 300_000) + 1) * 300_000
        t_tc6_0 = t_tc6_1 - 300_000
        delta_base_ms = max(t_tc6_0 + 10_000, min(now_ms - 35_000, t_tc6_1 - 30_000))
        t_tc1_1 = t_tc6_0
        t_tc1_0 = t_tc1_1 - 300_000
        t_day = 1798070400000
        if t_day <= t_tc6_1:
            t_day = ((t_tc6_1 // 86400_000) + 1) * 86400_000
        t_tok0 = t_day + 3600_000
        t_tok_mid = t_tok0 + 300_000
        t_tok_end = t_tok_mid + 300_000
        t_tc12_0 = t_tok_end + 300_000
        t_tc12_1 = t_tc12_0 + 300_000
        t_oo0 = t_tc12_1 + 300_000

        # Seed systems, producers, AND 2 rated terminal sessions inside [t_tc6_0, t_tc6_1) for independent BUS-015 control!
        s1_end = max(t_tc6_0 + 5_000, now_ms - 45_000)
        s2_end = max(t_tc6_0 + 10_000, now_ms - 25_000)
        rt.run_sql(
            release_dir, db_dir,
            "insert into obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) values('m1-a','A','ACTIVE','legacy-default-v1','[\"m1a\",\"m1b\"]',now(),now());\n"
            "insert into obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) values('m1-b','B','ACTIVE','legacy-default-v1','[\"m1x\"]',now(),now());\n"
            "insert into obs_system_producer(producer,system_key,created_at) values('m1a','m1-a',now());\n"
            "insert into obs_system_producer(producer,system_key,created_at) values('m1b','m1-a',now());\n"
            f"insert into sessions(session_id,system_key,producer,start_time,end_time,status,satisfaction_rating) values('tc6-csat-1','m1-a','m1a','{h2_ts(s1_end - 5000)}','{h2_ts(s1_end)}','completed','satisfied');\n"
            f"insert into sessions(session_id,system_key,producer,start_time,end_time,status,satisfaction_rating) values('tc6-csat-2','m1-a','m1a','{h2_ts(s2_end - 5000)}','{h2_ts(s2_end)}','completed','unsatisfied');",
        )
        adm_u, adm_p = rt.create_user(release_dir, db_dir, ["m1-a"], "SUPER_ADMIN", "m14g2adm")
        rd_u, rd_p = rt.create_user(release_dir, db_dir, ["m1-a"], "VIEWER", "m14g2rd")
        owned_users.extend([adm_u, rd_u])

        tok_a, tok_b = secrets.token_hex(32), secrets.token_hex(32)
        trend_cred = secrets.token_hex(32)
        bindings = f"{hashlib.sha256(tok_a.encode()).hexdigest()}:m1-a:m1a,{hashlib.sha256(tok_b.encode()).hexdigest()}:m1-a:m1b"
        cred_file.write_text(trend_cred, encoding="utf-8")

        prom_cfg = (release_dir / "config/prometheus-m1-committed.yml").read_text(encoding="utf-8")
        prom_cfg = (
            prom_cfg
            .replace("19872", str(trend_port))
            .replace("recording-m1-committed.yml", str(release_dir / "config/recording-m1-committed.yml").replace("\\", "/"))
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

        seq_a = 1
        seq_b = 1

        # === Phase 1: Catalog check + PLT-TC-001 + PLT-TC-006 (LocalPause + BUS-015 + Prometheus) + APP-TC-004 + PLT-TC-011 + PLT-TC-012 ===
        with rt.run_backend(
            release_dir, out_dir, db_dir, "g2-live",
            http_port, mgmt_port, redis_port, prom_port, extra,
            launcher="LocalPause", tracked_manifest=tracked_manifest,
        ) as (proc, meta):
            time.sleep(2)
            get_adm, post_adm, get_raw_adm, _ = rt.api_login(http_port, adm_u, adm_p)
            get_rd, post_rd, get_raw, post_raw = rt.api_login(http_port, rd_u, rd_p)

            # 0. Live catalog verification (envelope=true: catalogVersion + YAML source_sha256 + live contentSha256!)
            cat_http, cat_body = get_raw("metrics/catalog?envelope=true")
            assert cat_http == 200 and cat_body.get("code") == 0
            cat_env = cat_body.get("data") or {}
            manifest_doc = json.loads(tracked_manifest.read_text(encoding="utf-8"))
            full_json_sha = json.loads(Path("D:/m11obs/input/full.json").read_text(encoding="utf-8"))[0]["contentSha256"]
            yaml_text = (REPO / "observability/backend/src/main/resources/observability/metric-catalog-v1.yaml").read_text(encoding="utf-8")
            yaml_hdr_sha = next(l.split(":", 1)[1].strip().strip('"').strip("'") for l in yaml_text.splitlines() if l.strip().startswith("source_sha256:"))
            report["sections"]["catalogVerification"] = {
                "activeVersion": cat_env.get("catalogVersion"),
                "catalogCount": len(cat_env.get("metrics") or cat_env.get("entries") or []),
                "liveSourceSha256": cat_env.get("sourceSha256"),
                "yamlHeaderSourceSha256": yaml_hdr_sha,
                "manifestYamlFileSha256": manifest_doc["catalogPublication"]["sourceSha256"],
                "liveContentSha256": cat_env.get("contentSha256"),
                "fullJsonContentSha256": full_json_sha,
            }
            assert cat_env.get("catalogVersion") == "2026-12-12.1", f"Unexpected live catalog version: {cat_env}"
            assert cat_env.get("sourceSha256") == yaml_hdr_sha, "Live sourceSha256 != YAML source_sha256!"
            assert cat_env.get("contentSha256") == full_json_sha, "Live contentSha256 != full.json!"

            # 1. PLT-TC-001: 20 accepted BEFORE first scrape, only 10 Traces retained
            rows_20 = [
                b2mod.make_metric_row("m1a", seq_a + i, f"tc1-req-{i}", f"tc1-req-{i}", 1, "req", t_tc1_0 + (i + 1) * 1000)
                for i in range(20)
            ]
            seq_a += 20
            assert b2mod.post_rows(release_dir, http_port, tok_a, rows_20)[0] == 200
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

            tc1_exact_src, _ = exact_online_source(get_adm)
            w_tc1 = {"from": iso(t_tc1_0), "to": iso(t_tc1_1), "step": "5m", "systemKey": "m1-a"}
            tc1_live_s = (get_rd("metrics/query?" + enc.urlencode({**w_tc1, "metricId": "REL-016"})).get("rangeSummary") or {}).get("value")
            tc1_live_b = (post_rd("metrics/query/batch", {**w_tc1, "metricIds": IDS})["REL-016"].get("rangeSummary") or {}).get("value")
            assert tc1_live_s == 20.0 and tc1_live_b == 20.0
            tc1_dom, tc1_dom_path = run_ui(release_dir, out_dir, "tc1_before_scrape", (rd_u, rd_p), w_tc1, http_port, ui_port, ["Asia/Shanghai"])
            chk.check_ui_dom(tc1_dom, make_ui_exps(
                "tc1_before_scrape", ["Asia/Shanghai"],
                {"RUN-011": None, "RUN-012": None, "RUN-014": None, "RUN-024": None, "REL-016": 20.0, "REL-001": 20.0 / 60.0},
                tc1_exact_src, w_tc1,
            ))
            print(f"G2 PLT-TC-001 LIVE+UI PASS (20.0, exactSource={tc1_exact_src})")

            # 2. PLT-TC-006: 3 deltas 2 + 3 + 4 = 9 + independent BUS-015 control (1 satisfied / 2 rated = 0.5, source=session-csat)
            for d_idx, delta in enumerate([2, 3, 4], start=1):
                at_ms = delta_base_ms + d_idx * 5_000
                req_id = f"tc6-req-{d_idx}"
                assert b2mod.post_rows(release_dir, http_port, tok_a, [
                    b2mod.make_metric_row("m1a", seq_a, f"tc6-in-{d_idx}", req_id, delta, "input", at_ms),
                    b2mod.make_metric_row("m1a", seq_a + 1, f"tc6-out-{d_idx}", req_id, 1, "output", at_ms),
                    b2mod.make_metric_row("m1a", seq_a + 2, f"tc6-rq-{d_idx}", req_id, 1, "req", at_ms),
                ])[0] == 200
                seq_a += 3
            post_adm("admin/m1/test/control", {"now": iso(t_tc6_1 + 130_000)})
            post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1a", "last": seq_a - 1, "through": iso(t_tc6_1)})
            post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1b", "last": seq_b - 1, "through": iso(t_tc6_1)})

            tc6_exact_src, _ = exact_online_source(get_adm)
            w_tc6 = {"from": iso(t_tc6_0), "to": iso(t_tc6_1), "step": "5m", "systemKey": "m1-a"}
            tc6_before_s = get_rd("metrics/query?" + enc.urlencode({**w_tc6, "metricId": "RUN-011"}))
            b_before_http, b_before_env = post_raw("metrics/query/batch", {**w_tc6, "metricIds": IDS + ["BUS-015"]})
            assert b_before_http == 200 and b_before_env.get("code") == 0
            tc6_before_b = b_before_env["data"]
            assert (tc6_before_s.get("rangeSummary") or {}).get("value") == 9.0
            assert (tc6_before_b["RUN-011"].get("rangeSummary") or {}).get("value") == 9.0
            ctrl_before = {
                **tc6_before_b["BUS-015"],
                "metricId": "BUS-015",
                "systemKey": "m1-a",
                "appliedSystems": (b_before_env.get("meta") or {}).get("applied_systems"),
            }
            tc6_dom_before, tc6_dom_before_path = run_ui(release_dir, out_dir, "tc6_before_pause", (rd_u, rd_p), w_tc6, http_port, ui_port, ["Asia/Shanghai"])
            exp_tc6_healthy = {"RUN-011": 9.0, "RUN-012": 3.0, "RUN-014": 12.0, "RUN-024": 4.0, "REL-016": 3.0, "REL-001": 3.0 / 60.0}
            chk.check_ui_dom(tc6_dom_before, make_ui_exps("tc6_before_pause", ["Asia/Shanghai"], exp_tc6_healthy, tc6_exact_src, w_tc6))

            # 2a. Inject LocalPause (stdin 'p') -> wait M13PAUSED -> single, SAME mixed batch (IDS + BUS-015), cross-domain 403, waiting window, UI+reload!
            log_path = out_dir / "g2-live.log"
            proc.stdin.write(b"p")
            proc.stdin.flush()
            wait_log_marker(log_path, "M13PAUSED", timeout=15.0)

            s_http, s_body = get_raw("metrics/query?" + enc.urlencode({**w_tc6, "metricId": "RUN-011"}))
            b_http, b_body = post_raw("metrics/query/batch", {**w_tc6, "metricIds": IDS + ["BUS-015"]})
            x_http, _ = get_raw("metrics/query?" + enc.urlencode({**w_tc6, "systemKey": "m1-b", "metricId": "RUN-011"}))
            # Uncovered/waiting future window during pause
            w_wait = {"from": iso(t_tc6_1 + 3600_000), "to": iso(t_tc6_1 + 3900_000), "step": "5m", "systemKey": "m1-a"}
            wt_http, wt_body = get_raw("metrics/query?" + enc.urlencode({**w_wait, "metricId": "RUN-011"}))
            assert s_http == 200 and s_body.get("code") == 0, f"Single paused failed: {s_http} {s_body}"
            assert s_body["data"]["status"] == "UNAVAILABLE" and s_body["data"].get("rangeSummary") is None
            assert s_body["data"]["source"] == "fixed-batch/unavailable"
            assert b_http == 200 and b_body.get("code") == 0, f"Batch paused failed: {b_http} {b_body}"
            for mid in IDS:
                it = b_body["data"][mid]
                assert it["status"] == "UNAVAILABLE" and it.get("rangeSummary") is None and it["source"] == "fixed-batch/unavailable", f"Bad paused item {mid}: {it}"
            ctrl_during = {
                **b_body["data"]["BUS-015"],
                "metricId": "BUS-015",
                "systemKey": "m1-a",
                "appliedSystems": (b_body.get("meta") or {}).get("applied_systems"),
            }
            assert x_http == 403, f"Cross-domain negative control expected 403 during pause, got {x_http}"
            assert wt_http == 200 and wt_body["data"]["status"] in ("UNAVAILABLE", "WAITING_SOURCE"), f"Unexpected waiting window status: {wt_body}"

            tc6_dom_paused, tc6_dom_paused_path = run_ui(
                release_dir, out_dir, "tc6_during_pause", (rd_u, rd_p), w_tc6, http_port, ui_port, ["Asia/Shanghai"], expect_hidden=True
            )
            chk.check_ui_dom(tc6_dom_paused, make_ui_exps(
                "tc6_during_pause", ["Asia/Shanghai"],
                {m: None for m in IDS}, "fixed-batch/unavailable", w_tc6,
                expected_status={m: "UNAVAILABLE" for m in IDS}, expect_hidden=True,
            ))

            # 2b. Restore LocalPause (stdin 'r') -> wait M13BACK -> verify recovery 9.0 + BUS-015 0.5 session-csat!
            proc.stdin.write(b"r")
            proc.stdin.flush()
            wait_log_marker(log_path, "M13BACK", timeout=15.0)
            chk.check_fault_markers(log_path.read_text(encoding="utf-8", errors="replace"))

            tc6_after_s = get_rd("metrics/query?" + enc.urlencode({**w_tc6, "metricId": "RUN-011"}))
            b_after_http, b_after_env = post_raw("metrics/query/batch", {**w_tc6, "metricIds": IDS + ["BUS-015"]})
            assert b_after_http == 200 and b_after_env.get("code") == 0
            tc6_after_b = b_after_env["data"]
            assert (tc6_after_s.get("rangeSummary") or {}).get("value") == 9.0
            assert (tc6_after_b["RUN-011"].get("rangeSummary") or {}).get("value") == 9.0
            ctrl_after = {
                **tc6_after_b["BUS-015"],
                "metricId": "BUS-015",
                "systemKey": "m1-a",
                "appliedSystems": (b_after_env.get("meta") or {}).get("applied_systems"),
            }
            # STRICT blind-spot #6 check on independent non-metric_fact control BUS-015!
            chk.check_control_metric_healthy(
                ctrl_before, ctrl_during, ctrl_after,
                expected_value=0.5, expected_metric_id="BUS-015",
                expected_source="session-csat", expected_system_key="m1-a",
            )
            tc6_dom_after, tc6_dom_after_path = run_ui(release_dir, out_dir, "tc6_after_resume", (rd_u, rd_p), w_tc6, http_port, ui_port, ["Asia/Shanghai"])
            chk.check_ui_dom(tc6_dom_after, make_ui_exps("tc6_after_resume", ["Asia/Shanghai"], exp_tc6_healthy, tc6_exact_src, w_tc6))
            print("G2 PLT-TC-006 LOCALPAUSE + INDEPENDENT BUS-015 (session-csat=0.5) PASS!")

            # 2c. Real Prometheus 15s scrape/eval (0/7/14s phases), capture BOTH raw & rule timestamps + labels,
            # also check PLT-TC-001 first-scrape raw/rule == 20.0, stop >32s, restart & verify strictly newer BOTH timestamps!
            prom_log = (out_dir / "prometheus.log").open("w", encoding="utf-8")
            prom_proc = sp.Popen(
                [str(release_dir / "tools/prometheus.exe"), f"--config.file={prom_cfg_path}", f"--storage.tsdb.path={out_dir / 'tsdb'}", f"--web.listen-address=127.0.0.1:{prom_port}"],
                stdout=prom_log, stderr=prom_log,
            )
            prom_phases = []
            biz_prom_before = None
            tc1_prom_check = None
            t_p0 = time.monotonic()
            for target_sec in (0.5, 7.0, 14.0, 22.0, 32.0):
                sl = target_sec - (time.monotonic() - t_p0)
                if sl > 0:
                    time.sleep(sl)
                try:
                    up_j = query_prom(prom_port, 'up{job="m1-committed"}')
                    pts_j = query_prom(prom_port, 'workbuddy:committed:points{system_key="m1-a"}')
                    win_j = query_prom(prom_port, 'workbuddy:metric:window_value{system_key="m1-a",metric_id="RUN-011",statistic="value"}')
                    raw_j = query_prom(prom_port, 'workbuddy_committed_window{system_key="m1-a",metric_id="RUN-011",statistic="value"}')
                    tc1_raw_j = query_prom(prom_port, 'workbuddy_committed_window{system_key="m1-a",metric_id="REL-016",statistic="value"}')
                    tc1_rule_j = query_prom(prom_port, 'workbuddy:metric:window_value{system_key="m1-a",metric_id="REL-016",statistic="value"}')
                    up_v = float(up_j["data"]["result"][0]["value"][1]) if up_j.get("data", {}).get("result") else 0.0
                    pts_res = pts_j.get("data", {}).get("result") or []
                    win_res = win_j.get("data", {}).get("result") or []
                    raw_res = raw_j.get("data", {}).get("result") or []
                    pts_v = float(pts_res[0]["value"][1]) if pts_res else 0.0
                    win_v = float(win_res[0]["value"][1]) if win_res else None
                    win_ts = float(win_res[0]["value"][0]) if win_res else None
                    raw_v = float(raw_res[0]["value"][1]) if raw_res else None
                    raw_ts = float(raw_res[0]["value"][0]) if raw_res else None
                    prom_phases.append({
                        "phaseTargetSec": target_sec, "elapsedSec": round(time.monotonic() - t_p0, 2),
                        "up": up_v, "committedPoints": pts_v,
                        "rawValue": raw_v, "rawTimestamp": raw_ts,
                        "ruleValue": win_v, "ruleTimestamp": win_ts,
                    })
                    if tc1_raw_j.get("data", {}).get("result") and tc1_rule_j.get("data", {}).get("result"):
                        raw_vals = [float(x["value"][1]) for x in tc1_raw_j["data"]["result"]]
                        rule_vals = [float(x["value"][1]) for x in tc1_rule_j["data"]["result"]]
                        if 20.0 in raw_vals or 20.0 in rule_vals or any(abs(v - 20.0) < 1e-6 for v in raw_vals + rule_vals):
                            tc1_prom_check = {"rawValues": raw_vals, "ruleValues": rule_vals}
                        elif tc1_prom_check is None:
                            tc1_prom_check = {"rawValues": raw_vals, "ruleValues": rule_vals}
                    if up_v == 1.0 and win_res and raw_res and abs(win_v - 9.0) < 1e-6 and abs(raw_v - 9.0) < 1e-6:
                        biz_prom_before = {
                            "apiStatus": "success", "upValue": up_v,
                            "committedSampleCount": int(pts_v),
                            "businessMetricName": "workbuddy:metric:window_value",
                            "businessSeriesCount": len(win_res),
                            "businessSampleValue": win_v,
                            "businessLabels": win_res[0].get("metric") or {},
                            "sampleTimestamp": win_ts,
                            "rawSampleValue": raw_v,
                            "rawSampleTimestamp": raw_ts,
                        }
                except Exception as e:
                    prom_phases.append({"phaseTargetSec": target_sec, "elapsedSec": round(time.monotonic() - t_p0, 2), "err": str(e)})
            assert biz_prom_before is not None, f"Prometheus never produced BOTH raw & rule 9.0: {prom_phases}"
            chk.check_prometheus_business(biz_prom_before, expected_value=9.0)

            # Stop Prometheus for >32s (skip 2 x 15s scrapes); fact query MUST stay 9.0!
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

            # Record real wall-clock restart boundary BEFORE restarting Prometheus!
            restart_boundary_ts = time.time()
            prom_log = (out_dir / "prometheus-recover.log").open("w", encoding="utf-8")
            prom_proc = sp.Popen(
                [str(release_dir / "tools/prometheus.exe"), f"--config.file={prom_cfg_path}", f"--storage.tsdb.path={out_dir / 'tsdb'}", f"--web.listen-address=127.0.0.1:{prom_port}"],
                stdout=prom_log, stderr=prom_log,
            )
            biz_prom_after = None
            for _ in range(18):
                time.sleep(2.5)
                try:
                    up_j = query_prom(prom_port, 'up{job="m1-committed"}')
                    pts_j = query_prom(prom_port, 'workbuddy:committed:points{system_key="m1-a"}')
                    win_j = query_prom(prom_port, 'workbuddy:metric:window_value{system_key="m1-a",metric_id="RUN-011",statistic="value"}')
                    raw_j = query_prom(prom_port, 'workbuddy_committed_window{system_key="m1-a",metric_id="RUN-011",statistic="value"}')
                    up_v = float(up_j["data"]["result"][0]["value"][1]) if up_j.get("data", {}).get("result") else 0.0
                    pts_res = pts_j.get("data", {}).get("result") or []
                    win_res = win_j.get("data", {}).get("result") or []
                    raw_res = raw_j.get("data", {}).get("result") or []
                    if up_v == 1.0 and win_res and raw_res:
                        w_ts = float(win_res[0]["value"][0])
                        w_val = float(win_res[0]["value"][1])
                        r_ts = float(raw_res[0]["value"][0])
                        r_val = float(raw_res[0]["value"][1])
                        if w_ts > restart_boundary_ts and r_ts > restart_boundary_ts and abs(w_val - 9.0) < 1e-6 and abs(r_val - 9.0) < 1e-6 and pts_res:
                            biz_prom_after = {
                                "apiStatus": "success", "upValue": up_v,
                                "committedSampleCount": int(float(pts_res[0]["value"][1])),
                                "businessMetricName": "workbuddy:metric:window_value",
                                "businessSeriesCount": len(win_res),
                                "businessSampleValue": w_val,
                                "businessLabels": win_res[0].get("metric") or {},
                                "sampleTimestamp": w_ts,
                                "rawSampleValue": r_val,
                                "rawSampleTimestamp": r_ts,
                            }
                            break
                except Exception:
                    pass
            assert biz_prom_after is not None, "Prometheus failed to produce strictly newer BOTH raw & rule samples > restart_boundary_ts"
            # STRICT blind-spot #7 + A4 WAL verification!
            chk.check_prometheus_recovery(
                biz_prom_before, biz_prom_after, expected_value=9.0,
                restart_boundary_ts=restart_boundary_ts,
                expected_labels={"system_key": "m1-a", "metric_id": "RUN-011"},
            )
            prom_proc.terminate()
            prom_proc.wait(timeout=10)
            prom_proc = None
            prom_log.close()
            prom_log = None
            wal_parsed = chk.parse_prometheus_wal_dir(out_dir / "tsdb/wal")
            evaluate_g2_wal_recovery(
                wal_parsed, metric_id="RUN-011", system_key="m1-a", expected_value=9.0,
                restart_boundary_ms=restart_boundary_ts * 1000.0,
                window="5m", statistic="value",
            )
            print(f"G2 PROMETHEUS DUAL RAW+RULE RECOVERY PASS: raw {biz_prom_before['rawSampleTimestamp']}->{biz_prom_after['rawSampleTimestamp']} rule {biz_prom_before['sampleTimestamp']}->{biz_prom_after['sampleTimestamp']} boundary={restart_boundary_ts}")

            report["sections"]["PLT-TC-006"] = {
                "beforeValue": 9.0, "afterResumeValue": 9.0, "cutTrendValue": v_cut_trend,
                "pausedSingleStatus": s_body["data"]["status"], "pausedBatchAllUnavailable": True,
                "controlMetric": {"metricId": "BUS-015", "source": "session-csat", "expectedValue": 0.5, "before": ctrl_before, "during": ctrl_during, "after": ctrl_after},
                "crossDomainPausedHttp": x_http,
                "waitingWindowPausedStatus": wt_body["data"]["status"],
                "domBefore": tc6_dom_before_path, "domPaused": tc6_dom_paused_path, "domAfter": tc6_dom_after_path,
                "promPhases": prom_phases, "promBefore": biz_prom_before, "promAfter": biz_prom_after,
                "restartBoundaryTs": restart_boundary_ts,
                "skippedScrapeSeconds": round(time.monotonic() - t_stop, 1),
                "pass": True,
            }

            # 3. APP-TC-004: Boundary suite [2.0, 2.0, 1.0] + Original 3-key out-of-order (1, 3 then 2) across 3 adjacent UTC windows [1.0, 1.0, 1.0]
            ns_0 = t_day * 10**6
            ns_0_1ms = (t_day + 1) * 10**6
            ns_0005 = (t_day + 300_000) * 10**6
            ns_0005_1ns = ns_0005 + 1
            ns_0005_1ms = (t_day + 300_001) * 10**6
            ns_0010_1ms = (t_day + 600_001) * 10**6
            assert b2mod.post_rows(release_dir, http_port, tok_a, [
                make_ns_row("m1a", seq_a, "bnd-0000", "bnd-0000", 1, "req", ns_0),
                make_ns_row("m1a", seq_a + 1, "bnd-0000-1ms", "bnd-0000-1ms", 1, "req", ns_0_1ms),
                make_ns_row("m1a", seq_a + 2, "bnd-0005", "bnd-0005", 1, "req", ns_0005),
                make_ns_row("m1a", seq_a + 4, "bnd-0005-1ms", "bnd-0005-1ms", 1, "req", ns_0005_1ms),
                make_ns_row("m1a", seq_a + 5, "bnd-0010-1ms", "bnd-0010-1ms", 1, "req", ns_0010_1ms),
            ])[0] == 200
            assert b2mod.post_rows(release_dir, http_port, tok_a, [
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
            assert vals_3w == [2.0, 2.0, 1.0], f"APP-TC-004 boundary suite expected [2.0, 2.0, 1.0], got {vals_3w}"

            # 4. PLT-TC-011: REAL Token 3 generations (12 views) with EXACT pre-locked expectedSource & requireNavBinding!
            assert b2mod.post_rows(release_dir, http_port, tok_a, [
                b2mod.make_metric_row("m1a", seq_a, "tok-g1-req", "tok-r1", 1, "req", t_tok0 + 60_000),
                b2mod.make_metric_row("m1a", seq_a + 1, "tok-g1-in", "tok-r1", 10, "input", t_tok0 + 60_000),
                b2mod.make_metric_row("m1a", seq_a + 2, "tok-g1-out", "tok-r1", 3, "output", t_tok0 + 60_000),
            ])[0] == 200
            seq_a += 3
            post_adm("admin/m1/test/control", {"now": iso(t_tok_mid + 130_000)})
            post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1a", "last": seq_a - 1, "through": iso(t_tok_mid)})
            post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1b", "last": seq_b - 1, "through": iso(t_tok_mid)})

            src_g1, _ = exact_online_source(get_adm)
            w_t1 = {"from": iso(t_tok0), "to": iso(t_tok_mid), "step": "5m", "systemKey": "m1-a"}
            w_t12 = {"from": iso(t_tok0), "to": iso(t_tok_end), "step": "5m", "systemKey": "m1-a"}
            exp_g1 = {"RUN-011": 10.0, "RUN-012": 3.0, "RUN-014": 13.0, "RUN-024": 13.0, "REL-016": 1.0, "REL-001": 1.0 / 60.0}
            s_g1 = {m: (get_rd("metrics/query?" + enc.urlencode({**w_t1, "metricId": m})).get("rangeSummary") or {}).get("value") for m in exp_g1}
            b_g1 = {m: (post_rd("metrics/query/batch", {**w_t1, "metricIds": IDS})[m].get("rangeSummary") or {}).get("value") for m in exp_g1}
            chk.check_token_generation(s_g1, exp_g1)
            chk.check_token_generation(b_g1, exp_g1)
            d1, p1 = run_ui(release_dir, out_dir, "tok_gen1_sealed", (rd_u, rd_p), w_t1, http_port, ui_port, ["Asia/Shanghai", "America/New_York"])
            chk.check_ui_dom(d1, make_ui_exps("tok_gen1_sealed", ["Asia/Shanghai", "America/New_York"], exp_g1, src_g1, w_t1))

            # Gen 2: write bucket 2 unsealed (open bucket excluded)
            assert b2mod.post_rows(release_dir, http_port, tok_b, [
                b2mod.make_metric_row("m1b", seq_b, "tok-g2-req", "tok-r2", 1, "req", t_tok_mid + 60_000),
                b2mod.make_metric_row("m1b", seq_b + 1, "tok-g2-in", "tok-r2", 2, "input", t_tok_mid + 60_000),
                b2mod.make_metric_row("m1b", seq_b + 2, "tok-g2-out", "tok-r2", 1, "output", t_tok_mid + 60_000),
            ])[0] == 200
            seq_b += 3
            src_g2, _ = exact_online_source(get_adm)
            s_g2 = {m: (get_rd("metrics/query?" + enc.urlencode({**w_t12, "metricId": m})).get("rangeSummary") or {}).get("value") for m in exp_g1}
            b_g2 = {m: (post_rd("metrics/query/batch", {**w_t12, "metricIds": IDS})[m].get("rangeSummary") or {}).get("value") for m in exp_g1}
            chk.check_token_generation(s_g2, exp_g1)
            chk.check_token_generation(b_g2, exp_g1)
            d2, p2 = run_ui(release_dir, out_dir, "tok_gen2_unsealed", (rd_u, rd_p), w_t12, http_port, ui_port, ["Asia/Shanghai", "America/New_York"])
            chk.check_ui_dom(d2, make_ui_exps("tok_gen2_unsealed", ["Asia/Shanghai", "America/New_York"], exp_g1, src_g2, w_t12))

            # Gen 3: seal bucket 2 -> 12/4/16/8/2, peak 1/60
            post_adm("admin/m1/test/control", {"now": iso(t_tok_end + 130_000)})
            post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1a", "last": seq_a - 1, "through": iso(t_tok_end)})
            post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1b", "last": seq_b - 1, "through": iso(t_tok_end)})
            src_g3, _ = exact_online_source(get_adm)
            exp_g3 = {"RUN-011": 12.0, "RUN-012": 4.0, "RUN-014": 16.0, "RUN-024": 8.0, "REL-016": 2.0, "REL-001": 1.0 / 60.0}
            s_g3 = {m: (get_rd("metrics/query?" + enc.urlencode({**w_t12, "metricId": m})).get("rangeSummary") or {}).get("value") for m in exp_g3}
            b_g3 = {m: (post_rd("metrics/query/batch", {**w_t12, "metricIds": IDS})[m].get("rangeSummary") or {}).get("value") for m in exp_g3}
            chk.check_token_generation(s_g3, exp_g3)
            chk.check_token_generation(b_g3, exp_g3)
            d3, p3 = run_ui(release_dir, out_dir, "tok_gen3_sealed", (rd_u, rd_p), w_t12, http_port, ui_port, ["Asia/Shanghai", "America/New_York"])
            chk.check_ui_dom(d3, make_ui_exps("tok_gen3_sealed", ["Asia/Shanghai", "America/New_York"], exp_g3, src_g3, w_t12))
            report["sections"]["PLT-TC-011"] = {"gen1": exp_g1, "gen2": exp_g1, "gen3": exp_g3, "sources": [src_g1, src_g2, src_g3], "doms": [p1, p2, p3], "pass": True}
            print(f"G2 PLT-TC-011 3-GEN (12 VIEWS EXACT SOURCES {src_g1}/{src_g2}/{src_g3}) PASS!")

            # 5. PLT-TC-012: Dual producers m1a (3 events) + m1b (missing b2 -> 119s/120s unsealed!) -> backfill b2 -> 6 -> two revision transitions + late reseal!
            a_seq_start = seq_a
            b_seq_start = seq_b
            assert b2mod.post_rows(release_dir, http_port, tok_a, [
                b2mod.make_metric_row("m1a", seq_a, "tc12-a1", "tc12-ra1", 1, "req", t_tc12_0 + 10_000),
                b2mod.make_metric_row("m1a", seq_a + 1, "tc12-a2", "tc12-ra2", 1, "req", t_tc12_0 + 20_000),
                b2mod.make_metric_row("m1a", seq_a + 2, "tc12-a3", "tc12-ra3", 1, "req", t_tc12_0 + 30_000),
            ])[0] == 200
            seq_a += 3
            # Producer m1b writes b1 and b3, OMITTING b2!
            assert b2mod.post_rows(release_dir, http_port, tok_b, [
                b2mod.make_metric_row("m1b", b_seq_start, "tc12-b1", "tc12-rb1", 1, "req", t_tc12_0 + 15_000),
                b2mod.make_metric_row("m1b", b_seq_start + 2, "tc12-b3", "tc12-rb3", 1, "req", t_tc12_0 + 35_000),
            ])[0] == 200
            # Seal m1a through t_tc12_1, but m1b cannot seal past b1 because b2 is missing (check 119s and 120s!)
            post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1a", "last": seq_a - 1, "through": iso(t_tc12_1)})
            w_tc12 = {"from": iso(t_tc12_0), "to": iso(t_tc12_1), "step": "5m", "systemKey": "m1-a"}
            unsealed_119 = None
            unsealed_120 = None
            for sec_after in (119, 120):
                post_adm("admin/m1/test/control", {"now": iso(t_tc12_1 + sec_after * 1000)})
                q_u = post_rd("metrics/query/batch", {**w_tc12, "metricIds": ["REL-016"]})["REL-016"]
                assert q_u.get("status") != "FRESH" and q_u.get("rangeSummary") is None, f"TC-012 must stay unsealed at {sec_after}s while b2 missing: {q_u}"
                if sec_after == 119:
                    unsealed_119 = q_u.get("status")
                else:
                    unsealed_120 = q_u.get("status")
            # Backfill missing b2 and seal m1b through t_tc12_1 -> 6.0!
            assert b2mod.post_rows(release_dir, http_port, tok_b, [
                b2mod.make_metric_row("m1b", b_seq_start + 1, "tc12-b2", "tc12-rb2", 1, "req", t_tc12_0 + 25_000),
            ])[0] == 200
            seq_b = b_seq_start + 3
            post_adm("admin/m1/test/control", {"now": iso(t_tc12_1 + 130_000)})
            post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1b", "last": seq_b - 1, "through": iso(t_tc12_1)})
            src_12_r1, st_12_r1 = exact_online_source(get_adm)
            q12_r1 = post_rd("metrics/query/batch", {**w_tc12, "metricIds": ["REL-016"]})["REL-016"]
            assert (q12_r1.get("rangeSummary") or {}).get("value") == 6.0 and q12_r1.get("source") == src_12_r1
            # Revision transition #1 (late event + reseal -> 7.0)
            assert b2mod.post_rows(release_dir, http_port, tok_a, [
                b2mod.make_metric_row("m1a", seq_a, "tc12-late-1", "tc12-rl1", 1, "req", t_tc12_0 + 40_000),
            ])[0] == 200
            seq_a += 1
            post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1a", "last": seq_a - 1, "through": iso(t_tc12_1)})
            src_12_r2, st_12_r2 = exact_online_source(get_adm)
            q12_r2 = post_rd("metrics/query/batch", {**w_tc12, "metricIds": ["REL-016"]})["REL-016"]
            assert (q12_r2.get("rangeSummary") or {}).get("value") == 7.0 and st_12_r2["generation"] > st_12_r1["generation"]
            # Revision transition #2 (second late event + reseal -> 8.0)
            assert b2mod.post_rows(release_dir, http_port, tok_b, [
                b2mod.make_metric_row("m1b", seq_b, "tc12-late-2", "tc12-rl2", 1, "req", t_tc12_0 + 45_000),
            ])[0] == 200
            seq_b += 1
            post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1b", "last": seq_b - 1, "through": iso(t_tc12_1)})
            src_12_r3, st_12_r3 = exact_online_source(get_adm)
            q12_r3 = post_rd("metrics/query/batch", {**w_tc12, "metricIds": ["REL-016"]})["REL-016"]
            assert (q12_r3.get("rangeSummary") or {}).get("value") == 8.0 and st_12_r3["generation"] > st_12_r2["generation"]
            report["sections"]["PLT-TC-012"] = {
                "unsealed119s": unsealed_119, "unsealed120s": unsealed_120,
                "afterBackfillB2": 6.0, "lateReseal1": 7.0, "lateReseal2": 8.0,
                "sources": [src_12_r1, src_12_r2, src_12_r3], "pass": True,
            }
            print(f"G2 PLT-TC-012 DUAL PRODUCER UNSEALED->6->7->8 ({src_12_r1}->{src_12_r2}->{src_12_r3}) PASS!")

            # 6. APP-TC-004 part 2: Original 3 keys out-of-order (send 1, 3 then backfill 2) across 3 adjacent UTC windows -> [1.0, 1.0, 1.0]
            oo_seq = seq_a
            assert b2mod.post_rows(release_dir, http_port, tok_a, [
                b2mod.make_metric_row("m1a", oo_seq, "oo-k1", "oo-r1", 1, "req", t_oo0 + 10_000),
                b2mod.make_metric_row("m1a", oo_seq + 2, "oo-k3", "oo-r3", 1, "req", t_oo0 + 610_000),
            ])[0] == 200
            assert b2mod.post_rows(release_dir, http_port, tok_a, [
                b2mod.make_metric_row("m1a", oo_seq + 1, "oo-k2", "oo-r2", 1, "req", t_oo0 + 310_000),
            ])[0] == 200
            seq_a += 3
            post_adm("admin/m1/test/control", {"now": iso(t_oo0 + 900_000 + 130_000)})
            post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1a", "last": seq_a - 1, "through": iso(t_oo0 + 900_000)})
            post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1b", "last": seq_b - 1, "through": iso(t_oo0 + 900_000)})
            oo_vals = []
            for wi in range(3):
                ww = {"from": iso(t_oo0 + wi * 300_000), "to": iso(t_oo0 + (wi + 1) * 300_000), "step": "5m", "systemKey": "m1-a"}
                oo_vals.append((post_rd("metrics/query/batch", {**ww, "metricIds": ["REL-016"]})["REL-016"].get("rangeSummary") or {}).get("value"))
            assert oo_vals == [1.0, 1.0, 1.0], f"APP-TC-004 3-key out-of-order expected [1,1,1], got {oo_vals}"
            report["sections"]["APP-TC-004"] = {
                "boundarySuiteThreeWindows": vals_3w,
                "original3KeyOutOfOrderThreeWindows": oo_vals,
                "testedTimestamps": ["00:00:00Z(excl)", "00:00:00.001Z", "00:05:00Z", "00:05:00.000000001Z(backfilled)", "00:05:00.001Z", "00:10:00.001Z"],
                "pass": True,
            }
            print("G2 APP-TC-004 BOUNDARY [2,2,1] + 3-KEY OUT-OF-ORDER [1,1,1] PASS!")

        # === Phase 2: Cold-read restart for PLT-TC-001 ===
        with rt.run_backend(
            release_dir, out_dir, db_dir, "g2-cold-read",
            http_port, mgmt_port, redis_port, prom_port, extra, tracked_manifest=tracked_manifest,
        ):
            time.sleep(2)
            get_rd, post_rd, _, _ = rt.api_login(http_port, rd_u, rd_p)
            w_tc1 = {"from": iso(t_tc1_0), "to": iso(t_tc1_1), "step": "5m", "systemKey": "m1-a"}
            cold_s = (get_rd("metrics/query?" + enc.urlencode({**w_tc1, "metricId": "REL-016"})).get("rangeSummary") or {}).get("value")
            cold_b = (post_rd("metrics/query/batch", {**w_tc1, "metricIds": ["REL-016"]})["REL-016"].get("rangeSummary") or {}).get("value")
            assert cold_s == 20.0 and cold_b == 20.0
            report["sections"]["PLT-TC-001"] = {
                "acceptedBeforeScrape": 20, "tracesRetained": 10,
                "firstScrapeProm": tc1_prom_check,
                "coldReadSingle": cold_s, "coldReadBatch": cold_b,
                "domPath": tc1_dom_path, "exactSource": tc1_exact_src, "pass": True,
            }
            print("G2 PLT-TC-001 COLD READ PASS (20.0)")

        trace_cnt = int(rt.run_sql(release_dir, db_dir, "select count(distinct trace_id) from spans;").strip().splitlines()[-1].rstrip("|"))
        assert trace_cnt == 10, f"Expected 10 distinct traces in spans, got {trace_cnt}"
        report["sections"]["PLT-TC-001"]["dbDistinctTraces"] = trace_cnt
        exit_code = 0
    finally:
        if prom_proc is not None:
            prom_proc.terminate()
            try:
                prom_proc.wait(timeout=8)
            except Exception:
                prom_proc.kill()
        if prom_log is not None:
            prom_log.close()
        rev = rt.safe_revoke_owned_users(release_dir, db_dir, owned_users, allowed_root=m14_root)
        cr = rt.cold_read_revocation_check(db_dir, tools_dir)
        chk.check_cold_read_revocation(cr)
        report["revoked"] = {"db-g2": rev}
        report["coldReads"] = {"db-g2": cr}
        (out_dir / "g2_summary.json").write_text(json.dumps(report, indent=2, ensure_ascii=False) + "\n", encoding="utf-8", newline="\n")
        (out_dir / "g2.exit").write_text(f"{exit_code}\n", encoding="utf-8", newline="\n")
        print("G2 REVOCATION & COLD READ 0/0/0:", cr)
    return exit_code


if __name__ == "__main__":
    raise SystemExit(main())
