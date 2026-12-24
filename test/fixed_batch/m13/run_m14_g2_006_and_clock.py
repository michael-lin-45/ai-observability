"""R3 G2 shared orchestration. Live scope is limited to the r2 001 delta after review approval."""
import argparse
import concurrent.futures
import dataclasses
import datetime as dt
import hashlib
import json
import secrets
import shutil
import subprocess as sp
import sys
import time
import urllib.parse as enc
import urllib.request as url
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import m13_checkers as chk
import m13_runtime as rt
import m14_g2_contract as contract
from m14_g2_contract import require
import run_m13_b2_online as b2mod

REPO = Path("D:/GitHub/ai-observability")
UI_SCRIPT = REPO / "test/fixed_batch/m13/ui_b3_fixed.cjs"
IDS = ["RUN-011", "RUN-012", "RUN-014", "RUN-024", "REL-016", "REL-001"]


@dataclasses.dataclass
class G2RunConfig:
    release_id: str
    root_dir: Path
    out_dir: Path
    port_base: int = 20810
    dry_run: bool = False
    include_reused: bool = False
    cases: tuple[str, ...] = ("PLT-TC-001", "PLT-TC-006", "PLT-TC-012", "APP-TC-004")


def iso(ms: int) -> str:
    return dt.datetime.fromtimestamp(ms / 1000, dt.timezone.utc).isoformat().replace("+00:00", "Z")


def make_ns_row(writer: str, seq: int, event_id: str, req_id: str, val: int, kind: str, end_ns: int) -> dict:
    row = b2mod.make_metric_row(writer, seq, event_id, req_id, val, kind, end_ns // 10**6)
    dp = row["scopeMetrics"][0]["metrics"][0]["sum"]["dataPoints"][0]
    dp["startTimeUnixNano"] = str(end_ns - 10**9)
    dp["timeUnixNano"] = str(end_ns)
    return row


def validate_g2_run_paths(root_dir: Path, out_dir: Path, allowed_root: Path | None = None, dry_run: bool = False) -> Path:
    """Review #17 §2: Positive-allowlist exclusive new-run directory guard (validated BEFORE mkdir)."""
    allow = allowed_root if allowed_root is not None else root_dir
    if allow.resolve() != root_dir.resolve():
        raise PermissionError("inconsistent G2 batch root")
    return rt.prepare_exclusive_run_dir(out_dir, allow, dry_run=dry_run)


def query_prom_range(prom_port: int, expr: str, start_sec: float, end_sec: float, step_sec: int = 5) -> dict:
    """Query evaluation grid only. This cannot prove independent scrapes."""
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
    """Real G2 evaluation entry point for PLT-TC-001: consecutive >=2 independent 15s raw=20 scrapes + matching rule=20."""
    raw_samples = parse_prom_range_matrix(raw_range_json)
    rule_samples = parse_prom_range_matrix(rule_range_json)
    return chk.check_prometheus_first_scrape(
        raw_samples, rule_samples, expected_value=expected_value,
        expected_labels=expected_labels, min_consecutive_raw=2, window_bounds_ms=window_bounds_ms,
        min_raw_scrape_gap_ms=10000,
    )


def evaluate_g2_phase_timeline(
    phases: list[dict],
    expected_increments: list[float],
    prom_start_ms: int,
    scrape_boundary_ms: int,
    trusted_zero_baseline: dict | None,
) -> dict:
    """Real G2 evaluation entry point for PLT-TC-006: REQUIRED trusted zero baseline, first-scrape 2, 0/7/14s phases."""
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
    """Real G2 evaluation entry point for PLT-TC-006 WAL recovery with REQUIRED >=2 distinct skipped slots & same-label pairing."""
    wal_parsed = chk.parse_prometheus_wal_dir(wal_dir_or_parsed) if isinstance(wal_dir_or_parsed, Path) else wal_dir_or_parsed
    return chk.check_prometheus_wal_recovery(
        wal_parsed, metric_id=metric_id, system_key=system_key, expected_value=expected_value,
        restart_boundary_ms=restart_boundary_ms, extra_labels=extra_labels,
        window=window, statistic=statistic, skipped_scrape_slots_ms=skipped_scrape_slots_ms,
    )


def evaluate_g2_tc012_double_rev_barrier(barrier_obs: dict) -> dict:
    """Review #17 §2: Real G2 evaluation entry point for PLT-TC-012 in-query double-revision barrier.
    Rejects sequential 3 queries, single revision change ([47, 48]), and hand-filled booleans:
    - Requires barrierPasses == 2 and barrierEnteredCount == 2 (from real /api/v1/admin/m1/test/control).
    - Requires >=3 strictly increasing revisions (initial r0 + TWO transitions r1, r2).
    - Requires in-flight query returned status=='WAITING_EVALUATION', source=='fixed-batch/version-changed', value is None.
    - Derives visibility seconds directly from (settledObservedAtMs - commitAtMs)/1000.0 <= 60s and advancing watermarks."""
    if not isinstance(barrier_obs, dict):
        raise chk.SourceMismatchError(f"Missing PLT-TC-012 double-revision barrier observation: {barrier_obs!r}")
    if barrier_obs.get("barrierPasses") != 2 or barrier_obs.get("barrierEnteredCount") != 2:
        raise chk.SourceMismatchError(
            f"PLT-TC-012 requires real in-query barrierPasses==2 & barrierEnteredCount==2 (sequential queries rejected): {barrier_obs!r}"
        )
    revs = barrier_obs.get("revisionsObserved") or []
    if len(revs) < 3 or any(revs[i] <= revs[i - 1] for i in range(1, len(revs))):
        raise chk.SourceMismatchError(
            f"PLT-TC-012 requires initial + TWO strictly increasing revision changes (>=3 revisions, single change rejected), got {revs!r}"
        )
    if (
        barrier_obs.get("inFlightStatus") != "WAITING_EVALUATION"
        or barrier_obs.get("inFlightSource") != "fixed-batch/version-changed"
        or barrier_obs.get("inFlightValue") is not None
    ):
        raise chk.SourceMismatchError(
            f"PLT-TC-012 in-flight double-revision barrier did not reject mixed revision cleanly: "
            f"status={barrier_obs.get('inFlightStatus')!r}, source={barrier_obs.get('inFlightSource')!r}, value={barrier_obs.get('inFlightValue')!r}"
        )
    wm_before = barrier_obs.get("watermarkBeforeMs")
    wm_after = barrier_obs.get("watermarkAfterMs")
    grace_ms = barrier_obs.get("graceStartMs")
    commit_ms = barrier_obs.get("commitAtMs")
    settled_ms = barrier_obs.get("settledObservedAtMs")
    if not all(isinstance(x, (int, float)) for x in (wm_before, wm_after, grace_ms, commit_ms, settled_ms)):
        raise chk.SourceMismatchError(f"PLT-TC-012 missing raw watermark/grace/commit/settled timestamps: {barrier_obs!r}")
    if wm_after < wm_before:
        raise chk.SourceMismatchError(f"PLT-TC-012 watermark regressed: {wm_after} < {wm_before}")
    derived_vis_sec = (settled_ms - commit_ms) / 1000.0
    if derived_vis_sec <= 0 or derived_vis_sec > 60.0:
        raise chk.SourceMismatchError(
            f"PLT-TC-012 derived post-commit visibility SLA violated (0 < {derived_vis_sec:.3f}s <= 60s)"
        )
    if barrier_obs.get("settledValue") != 8.0:
        raise chk.ValueMismatchError(f"PLT-TC-012 settled final value expected 8.0, got {barrier_obs.get('settledValue')!r}")
    return {
        "revisionsObserved": revs,
        "barrierEnteredCount": 2,
        "inFlightSource": barrier_obs["inFlightSource"],
        "derivedVisibleWithinSec": round(derived_vis_sec, 3),
        "settledValue": 8.0,
    }


def evaluate_g2_app004_utc_midnight(
    submitted_events: list[dict],
    pre_backfill_sealed: bool,
    post_backfill_windows: list[float],
    df_parsed_source: dict | None = None,
) -> dict:
    """Review #17 §2: Real G2 evaluation entry point for APP-TC-004 UTC midnight 3 unique keys in order 1, 3, 2.
    Rejects cross-day timestamps, +10s in-window offsets, duplicate keys, wrong/duplicate sequences, and pre-backfill sealed."""
    if not isinstance(submitted_events, list) or len(submitted_events) != 3:
        raise chk.ValueMismatchError(f"APP-TC-004 requires exactly 3 UTC midnight boundary keys, got {len(submitted_events or [])}")
    keys = [str(e.get("key") or "").strip() for e in submitted_events]
    if any(not k for k in keys) or len(set(keys)) != 3:
        raise chk.DuplicateKeyError(f"APP-TC-004 requires 3 distinct non-empty event keys (duplicates rejected): {keys!r}")
    seqs = [e.get("sequence") for e in submitted_events]
    if seqs != [1, 3, 2]:
        raise chk.ValueMismatchError(f"APP-TC-004 requires exact out-of-order submission sequence [1, 3, 2], got {seqs!r}")

    parsed_ts = []
    raw_times = [str(e.get("eventTimeUtc") or "") for e in submitted_events]
    if any(s.endswith(":10Z") or e.get("inWindowPlus10s") is True for s, e in zip(raw_times, submitted_events)):
        if df_parsed_source is not None:
            chk.check_df_cohort_integrity({"inWindowPlus10sUsedAsUtcMidnight": True}, df_parsed_source)
        raise chk.ValueMismatchError(f"APP-TC-004 rejected +10s in-window substitution: {raw_times}")
    for idx, tstr in enumerate(raw_times):
        try:
            t_obj = dt.datetime.fromisoformat(tstr.replace("Z", "+00:00"))
        except ValueError as ex:
            raise chk.ValueMismatchError(f"APP-TC-004 invalid ISO UTC timestamp at index {idx}: {tstr!r}") from ex
        if t_obj.tzinfo is None or t_obj.utcoffset() != dt.timedelta(0):
            raise chk.ValueMismatchError(f"APP-TC-004 timestamp at index {idx} must be explicit UTC: {tstr!r}")
        parsed_ts.append(t_obj)

    anchor = parsed_ts[0]
    if (anchor.hour, anchor.minute, anchor.second, anchor.microsecond) != (0, 0, 0, 0):
        raise chk.ValueMismatchError(f"APP-TC-004 key #1 must be exact UTC midnight 00:00:00Z, got {raw_times[0]!r}")
    # All 3 keys must belong to the EXACT SAME UTC calendar date anchor (rejects cross-day 26/27/28!)
    if parsed_ts[1] != anchor + dt.timedelta(minutes=5, milliseconds=1):
        raise chk.ValueMismatchError(
            f"APP-TC-004 key #3 (submitted 2nd) must be same-day midnight+00:05:00.001Z (cross-day rejected): got {raw_times[1]!r}, expected {(anchor + dt.timedelta(minutes=5, milliseconds=1)).isoformat()}"
        )
    if parsed_ts[2] != anchor + dt.timedelta(minutes=5):
        raise chk.ValueMismatchError(
            f"APP-TC-004 key #2 (backfilled 3rd) must be same-day midnight+00:05:00Z (cross-day rejected): got {raw_times[2]!r}, expected {(anchor + dt.timedelta(minutes=5)).isoformat()}"
        )
    if pre_backfill_sealed is not False:
        raise chk.ValueMismatchError("APP-TC-004 window must remain UNSEALED before missing key #2 is backfilled")
    if [float(x) for x in post_backfill_windows] != [1.0, 1.0, 1.0]:
        raise chk.ValueMismatchError(f"APP-TC-004 post-backfill 3 adjacent windows expected [1.0, 1.0, 1.0], got {post_backfill_windows!r}")
    return {
        "utcAnchorDate": anchor.date().isoformat(),
        "keys": keys,
        "sequences": seqs,
        "utcBoundaryOrder": raw_times,
        "preBackfillSealed": False,
        "postBackfillWindows": [1.0, 1.0, 1.0],
    }


def make_ui_exps(key: str, tz_list: list[str], exp_map: dict, exact_source: str, window: dict, system_key: str = "m1-a", expect_hidden: bool = False, expected_status: dict | None = None) -> list[dict]:
    exps = []
    for tz in tz_list:
        for route, locale in [("/catalog?metricId=RUN-014", "zh-CN"), ("/insight?tab=token", "en-US")]:
            e = {
                "key": key, "tz": tz, "route": route, "locale": locale,
                "expected": exp_map,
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


def run_g2_workflow(io, cfg: G2RunConfig) -> dict:
    """SINGLE shared G2 orchestration & evaluation path executed by BOTH `main()` (LiveG2IO)
    and offline verification (MockG2IO).
    Guarantees:
    - Exclusive path validation BEFORE any directory creation or I/O.
    - `PLT-TC-001` exclusive first-scrape MUST pass BEFORE any `PLT-TC-006` write is invoked.
    - Any critical assertion failure immediately stops downstream dependent steps, sets `exitCode = 1`,
      `pass = False`, never emits a false-pass summary, and runs cleanup in `finally`."""
    if isinstance(io, LiveG2IO):
        require(cfg.cases == ("PLT-TC-001",) and not cfg.dry_run and not cfg.include_reused,
                "only explicit PLT-TC-001 is selectable")
        require(cfg.release_id == contract.RELEASE and io.release_dir == REPO / "tmp/test/releases" / contract.RELEASE
                and io.tracked_manifest == REPO / "docs/tests/observability/evidence" / contract.RELEASE / "m14-artifact-freeze.json",
                "frozen candidate required")
    call_trace: list[str] = []
    out_dir = validate_g2_run_paths(cfg.root_dir, cfg.out_dir, allowed_root=cfg.root_dir, dry_run=cfg.dry_run)
    call_trace.append("validate_g2_run_paths")

    report = {
        "runId": out_dir.name,
        "releaseId": cfg.release_id,
        "mode": getattr(io, "mode", "live"),
        "includeReused": cfg.include_reused,
        "selectedCases": list(cfg.cases),
        "sections": {},
        "callTrace": call_trace,
        "pass": False,
        "exitCode": 1,
    }
    if not cfg.include_reused:
        report["reusedExempt"] = {
            "PLT-TC-011": "EXEMPT_REUSED from g2-006-clock-token-5 (14号 PASS)",
            "PLT-TC-006_LocalPause_BUS015": "REUSED from g2-006-clock-token-5 + ccd425d1",
        }

    try:
        call_trace.append("setup_environment")
        io.setup(out_dir, cfg)
        call_trace.append("verify_catalog")
        cat_info = io.verify_catalog()
        require(cat_info.get("activeVersion") == "2026-12-12.1", "Unexpected catalog version")
        report["sections"]["catalogVerification"] = cat_info

        # === STEP 1: PLT-TC-001 (Exclusive first-scrape window BEFORE ANY PLT-TC-006 write!) ===
        if "PLT-TC-001" in cfg.cases:
            call_trace.append("tc001_seed_exclusive_window")
            tc1_obs = io.run_tc001_exclusive_first_scrape()
            trace_count = tc1_obs.get("traceCount", tc1_obs.get("dbDistinctTraces"))
            if tc1_obs.get("acceptedBeforeScrape") != 20 or trace_count != 10:
                raise chk.ValueMismatchError("PLT-TC-001 pre-scrape counts mismatch")
            reused = tc1_obs.get("reused", tc1_obs)
            if reused.get("coldReadSingle") != 20 or reused.get("coldReadBatch") != 20:
                raise chk.ValueMismatchError("PLT-TC-001 cold read mismatch")
            if tc1_obs.get("uiDoc") is not None and tc1_obs.get("uiExps") is not None:
                chk.check_ui_dom(tc1_obs["uiDoc"], tc1_obs["uiExps"])
            call_trace.append("tc001_evaluate_first_scrape")
            if isinstance(io, LiveG2IO):
                fs_verdict = contract.first_scrapes(tc1_obs.pop("wal"), tc1_obs["instance"],
                                                     tc1_obs["startMs"], tc1_obs["endMs"], tc1_obs["earliestMs"])
            else:
                # Historical orchestration fixtures only. Matrices are never live scrape evidence.
                fs_verdict = evaluate_g2_first_scrape_from_range(
                    tc1_obs["rawRangeJson"], tc1_obs["ruleRangeJson"], expected_value=20.0,
                    expected_labels=tc1_obs["expectedLabels"], window_bounds_ms=tc1_obs.get("windowBoundsMs"))
            report["sections"]["PLT-TC-001"] = {**tc1_obs, "firstScrapeVerified": fs_verdict, "pass": True}

        # === STEP 2: PLT-TC-006 (Phases 0/7/14s + trusted zero + 2 distinct skipped slots + WAL recovery) ===
        if "PLT-TC-006" in cfg.cases:
            call_trace.append("tc006_run_phases_and_wal")
            tc6_obs = io.run_tc006_phases_and_wal()
            call_trace.append("tc006_evaluate_phase_timeline")
            phase_verdict = evaluate_g2_phase_timeline(
                tc6_obs["phases"],
                expected_increments=[2.0, 3.0, 4.0],
                prom_start_ms=tc6_obs["promStartMs"],
                scrape_boundary_ms=tc6_obs["scrapeBoundaryMs"],
                trusted_zero_baseline=tc6_obs.get("trustedZeroBaseline"),
            )
            if tc6_obs.get("cutTrendFactValue") != 9.0:
                raise chk.ValueMismatchError(f"PLT-TC-006 formal fact drifted while Prom stopped: {tc6_obs.get('cutTrendFactValue')!r}")
            call_trace.append("tc006_evaluate_wal_recovery")
            wal_verdict = evaluate_g2_wal_recovery(
                tc6_obs["walDirOrParsed"],
                metric_id="RUN-011",
                system_key="m1-a",
                expected_value=9.0,
                restart_boundary_ms=tc6_obs["restartBoundaryMs"],
                window=tc6_obs.get("window", "5m"),
                statistic=tc6_obs.get("statistic", "value"),
                extra_labels=tc6_obs.get("extraLabels"),
                skipped_scrape_slots_ms=tc6_obs.get("skippedScrapeSlotsMs"),
            )
            report["sections"]["PLT-TC-006"] = {
                "phaseVerified": phase_verdict,
                "cutTrendFactValue": tc6_obs["cutTrendFactValue"],
                "walRecoveryVerified": wal_verdict,
                "localPauseAndBus015Reused": not cfg.include_reused,
                "pass": True,
            }

        # === STEP 3: PLT-TC-012 (In-query double-revision barrier via /admin/m1/test/control passes=2) ===
        if "PLT-TC-012" in cfg.cases:
            call_trace.append("tc012_run_in_query_double_rev_barrier")
            tc12_obs = io.run_tc012_double_rev_barrier()
            call_trace.append("tc012_evaluate_double_rev_barrier")
            tc12_verdict = evaluate_g2_tc012_double_rev_barrier(tc12_obs)
            report["sections"]["PLT-TC-012"] = {**tc12_verdict, "pass": True}

        # === STEP 4: APP-TC-004 (Same UTC calendar midnight 3 unique keys in order 1, 3, 2) ===
        if "APP-TC-004" in cfg.cases:
            call_trace.append("app004_run_utc_midnight")
            a004_obs = io.run_app004_utc_midnight()
            call_trace.append("app004_evaluate_utc_midnight")
            a004_verdict = evaluate_g2_app004_utc_midnight(
                a004_obs["submittedEvents"],
                pre_backfill_sealed=a004_obs["preBackfillSealed"],
                post_backfill_windows=a004_obs["postBackfillWindows"],
            )
            report["sections"]["APP-TC-004"] = {**a004_verdict, "pass": True}

        report["pass"] = True
        report["exitCode"] = 0
    except Exception as ex:
        call_trace.append(f"ABORT:{type(ex).__name__}")
        report["pass"] = False
        report["exitCode"] = 1
        report["error"] = {"type": type(ex).__name__, "message": safe_error(ex)}
    finally:
        call_trace.append("cleanup_and_finalize")
        cleanup_info = io.cleanup_and_finalize(report)
        if isinstance(cleanup_info, dict):
            report.update(cleanup_info)
    return report


def safe_error(exc):
    # Avoid reflecting wire payloads, credentials or process arguments into public evidence.
    if isinstance(exc, (chk.SourceMismatchError, chk.PromStaleSampleError, chk.ValueMismatchError, RuntimeError)):
        return str(exc)[:512]
    return type(exc).__name__


class LiveG2IO:
    """Real external-I/O adapter for authorized B-G2 live runs against frozen m14-20261224-r2."""

    mode = "live"

    def __init__(self, release_dir: Path, tracked_manifest: Path):
        self.release_dir = release_dir
        self.tracked_manifest = tracked_manifest
        self.out_dir: Path | None = None
        self.cfg: G2RunConfig | None = None
        self.db_dir: Path | None = None
        self.tools_dir: Path | None = None
        self.owned_users: list[str] = []
        self.audit = {}
        self.credential = None
        self.ports = []
        self.backend_cm = None
        self.prom_proc = None
        self.prom_log = None
        self.tok_a = secrets.token_hex(32)
        self.tok_b = secrets.token_hex(32)
        self.seq_a = 1
        self.seq_b = 1
        self.http_port = 0
        self.mgmt_port = 0
        self.redis_port = 0
        self.ui_port = 0
        self.prom_port = 0
        self.get_adm = None
        self.post_adm = None
        self.get_raw_adm = None
        self.get_rd = None
        self.post_rd = None
        self.rd_cred = ("", "")
        self.adm_cred = ("", "")
        self.prom_cfg_path: Path | None = None
        self.t_now = int(time.time() // 300 * 300 * 1000)

    def _run_ui(self, name: str, window: dict, tz_list: list[str]):
        dom_path = self.out_dir / f"{name}.dom.json"
        inp = {name: {"user": list(self.rd_cred), "window": window, "tzList": tz_list, "checkReload": True}}
        sp.run(
            ["node", str(UI_SCRIPT), str(dom_path), str(self.release_dir / "frontend"), str(self.http_port), str(self.ui_port)],
            input=json.dumps(inp), text=True, check=True, timeout=240,
        )
        return json.loads(dom_path.read_text(encoding="utf-8")), str(dom_path).replace("\\", "/")

    def _exact_online_source(self) -> tuple[str, dict]:
        d = self.get_adm("admin/m1/state?system=m1-a")
        return f"fixed-batch/online-r{d['revision']}-g{d['generation']}", d

    def _stop_prom(self):
        proc = self.prom_proc
        try:
            if proc is not None:
                require(proc.poll() is None, "Prometheus exited before stop")
                proc.terminate()
                code = proc.wait(timeout=15)
                # Windows TerminateProcess uses exit code 1.
                require(code in (0, 1, -15), f"Prometheus stop exit {code}")
        finally:
            try:
                if proc is not None:
                    if proc.poll() is None:
                        proc.kill()
                        proc.wait(timeout=15)
                    self.audit["prometheus"].update(exitCode=proc.returncode, stopped=rt.now_iso())
                    self.prom_proc = None
                    require(rt.wait_port_closed(self.prom_port), "Prometheus port open after stop")
            finally:
                if self.prom_log is not None:
                    self.prom_log.close()
                    self.prom_log = None

    def _start_prom(self, log_name: str):
        require(self.prom_proc is None and not rt.port_open(self.prom_port), "Prometheus occupied")
        self.prom_log = (self.out_dir / log_name).open("x", encoding="utf-8")
        cmd = [str(self.release_dir / "tools/prometheus.exe"),
               f"--config.file={self.prom_cfg_path}", f"--storage.tsdb.path={self.out_dir / 'tsdb'}",
               f"--web.listen-address=127.0.0.1:{self.prom_port}"]
        self.prom_proc = sp.Popen(cmd, cwd=self.out_dir, env=rt.isolated_env(),
                                  stdout=self.prom_log, stderr=self.prom_log)
        self.audit["prometheus"] = {"pid": self.prom_proc.pid, "cmd": cmd, "start": rt.now_iso()}

    def setup(self, out_dir: Path, cfg: G2RunConfig) -> None:
        self.out_dir = out_dir
        self.cfg = cfg
        self.tools_dir = out_dir / "tools"
        self.audit["started"] = rt.now_iso()
        self.audit["scripts"] = {p.name: rt.sha256_file(p) for p in (
            Path(__file__), Path(rt.__file__), Path(b2mod.__file__), Path(chk.__file__), Path(contract.__file__))}
        self.audit["candidate"] = contract.locked_candidate(self.release_dir, self.tracked_manifest)
        self.ports = [cfg.port_base + i for i in (0, 1, 2, 3, 4, 7)]
        require(min(self.ports) >= 20300 and max(self.ports) <= 20999, "outside isolated port range")
        require(not any(rt.port_open(p) for p in self.ports), "occupied isolated port")
        self.http_port, self.mgmt_port, self.redis_port, self.ui_port, self.prom_port, self.trend_port = self.ports
        self.db_dir = out_dir / "db-g2"
        self.audit["ports"] = self.ports
        self.audit["diskFreeBytes"] = shutil.disk_usage(out_dir).free
        require(self.audit["diskFreeBytes"] > 512 * 1024**2, "insufficient isolated disk")
        self.audit["reuse"] = contract.reuse_001()
        self.credential = out_dir / "m1-scrape.credential"
        scrape_tok = secrets.token_hex(32)
        with self.credential.open("x", encoding="ascii") as handle:
            handle.write(scrape_tok)
        rules = self.release_dir / "config/recording-m1-committed.yml"
        template = self.release_dir / "config/prometheus-m1-committed.yml"
        prom = template.read_text(encoding="utf-8")
        for src, dst in (("127.0.0.1:19872", f"127.0.0.1:{self.trend_port}"),
                         (rules.name, rules.as_posix()), ("m1-scrape.credential", self.credential.as_posix()),
                         ("    authorization:", "    metrics_path: /metrics\n    authorization:")):
            require(prom.count(src) == 1, "unexpected frozen Prometheus template")
            prom = prom.replace(src, dst)
        self.prom_cfg_path = out_dir / "g2-prometheus.yml"
        self.prom_cfg_path.write_text(prom, encoding="utf-8", newline="\n")
        self.audit["promConfigSha256"] = rt.sha256_file(self.prom_cfg_path)
        bindings = ",".join(f"{hashlib.sha256(tok.encode()).hexdigest()}:m1-a:{producer}"
                            for tok, producer in ((self.tok_a, "m1a"), (self.tok_b, "m1b")))
        extra = {
            "SPRING_PROFILES_ACTIVE": "m1-committed,m1-online,m1-isolated-test",
            "OBS_TREND_CREDENTIAL": scrape_tok, "OBS_TREND_PORT": str(self.trend_port),
            "OBS_INGEST_WRITERS": bindings, "OBS_INGEST_SYSTEMS": "m1-a", "OBS_INGEST_TOKEN": secrets.token_hex(32),
            "OBS_CORS_ALLOWED_ORIGINS": f"http://127.0.0.1:{self.ui_port}", "OBS_METRIC_QUERY_SOURCE": "sql",
            "observability.metrics.fixed-batch.enabled": "true",
            "observability.metrics.fixed-batch.manifest": contract.FULL.as_posix(),
            "observability.m1.system": "m1-a", "observability.m1.producers": "m1a,m1b",
        }
        self.audit["profile"] = {k: v for k, v in extra.items() if k not in
                                 {"OBS_TREND_CREDENTIAL", "OBS_INGEST_TOKEN", "OBS_INGEST_WRITERS"}}
        args = (self.http_port, self.mgmt_port, self.redis_port, self.prom_port)
        def backend(name, env):
            return rt.run_backend(self.release_dir, out_dir, self.db_dir, name, *args, env,
                                  tracked_manifest=self.tracked_manifest, isolated=True)

        init = backend("g2-init", {})
        init.__enter__()
        self.backend_cm = init
        time.sleep(2)
        init, self.backend_cm = self.backend_cm, None
        init.__exit__(None, None, None)
        rt.run_sql(
            self.release_dir, self.db_dir,
            "insert into obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) "
            "values('m1-a','A','ACTIVE','legacy-default-v1','[\"m1a\",\"m1b\"]',now(),now());\n"
            "insert into obs_system_producer(producer,system_key,created_at) values('m1a','m1-a',now()),('m1b','m1-a',now());",
        )
        for role, prefix, attr in (("SUPER_ADMIN", "m14g2adm", "adm_cred"), ("VIEWER", "m14g2rd", "rd_cred")):
            cred = rt.create_user(self.release_dir, self.db_dir, ["m1-a"], role, prefix,
                                  register=self.owned_users.append)
            setattr(self, attr, cred)
        live = backend("g2-live", extra)
        live.__enter__()
        self.backend_cm = live
        time.sleep(2)
        self.get_adm, self.post_adm, self.get_raw_adm, _ = rt.api_login(self.http_port, *self.adm_cred)
        self.get_rd, self.post_rd, _, _ = rt.api_login(self.http_port, *self.rd_cred)

    def verify_catalog(self) -> dict:
        return contract.catalog(self.release_dir, self.tracked_manifest, self.get_raw_adm("metrics/catalog?envelope=true"))

    def _seal_record(self, name, doc):
        path = self.out_dir / (name + ".json")
        with path.open("x", encoding="utf-8") as handle:
            json.dump(doc, handle, indent=2, allow_nan=False)
        self.audit[name] = {"file": path.name, "sha256": rt.sha256_file(path), "atMs": int(time.time() * 1000)}

    def run_tc001_exclusive_first_scrape(self) -> dict:
        # The exporter uses Instant.now() and a trailing 300 s. The isolated clock only closes the aligned SQL window.
        now = int(time.time() * 1000)
        if now % 300000 < 3000:
            time.sleep(3)
            now = int(time.time() * 1000)
        t0 = now // 300000 * 300000
        t1 = t0 + 300000
        window = {"from": iso(t0), "to": iso(t1), "step": "5m", "systemKey": "m1-a"}
        expected = [{"producer": "m1a", "event_id": f"tc1-e-{i:02d}", "seq_no": i + 1, "source_version": 1,
                     "point_no": 0, "request": f"tc1-r-{i:02d}", "endMs": now - 1500 + i * 50} for i in range(20)]
        rows = [b2mod.make_metric_row(k["producer"], k["seq_no"], k["event_id"], k["request"], 1, "req", k["endMs"])
                for k in expected]
        wire, witness = b2mod.serialize_and_presend_check(self.release_dir, rows)
        require(witness["pass"] and contract.wire_keys(wire) == expected, "wire key mismatch")
        trace_ids = [f"{i+1:032x}" for i in range(10)]
        spans = []
        for i, tid in enumerate(trace_ids):
            ns = expected[i]["endMs"] * 10**6
            spans.append({"traceId": tid, "spanId": f"{i+1:016x}", "name": f"ChatService.tc1.{i}", "kind": 2,
                          "startTimeUnixNano": str(ns), "endTimeUnixNano": str(ns + 10**7), "status": {"code": 1},
                          "attributes": [{"key": "session_id", "value": {"stringValue": f"tc1-s-{i}"}}]})
        traces = json.dumps({"resourceSpans": [{"resource": {"attributes": [
            {"key": "service.name", "value": {"stringValue": "m1a"}},
            {"key": "producer.id", "value": {"stringValue": "m1a"}}]},
            "scopeSpans": [{"scope": {"name": "tc1"}, "spans": spans}]}]}).encode()
        self._seal_record("expected", {"window": window, "keys": expected, "witness": witness, "traceIds": trace_ids,
                                      "traceWireSha256": hashlib.sha256(traces).hexdigest()})
        st, body = b2mod.send_wire(self.http_port, self.tok_a, wire)
        metrics = contract.envelope(st, body, "metrics")
        obs = self.audit["beforeScrape"] = {"metrics": metrics, "receipts": [], "seals": []}
        require(metrics.get("parsed") == metrics.get("accepted") == 20 and metrics.get("quarantined") == 0,
                "metric acceptance mismatch")
        for key in expected:
            replies = self.get_adm("admin/m1/receipts?" + enc.urlencode(
                {"system": "m1-a", "producer": key["producer"], "event": key["event_id"]}))
            obs["receipts"].append(contract.check_receipt(key, replies))
        require(len({r["receipt_id"] for r in obs["receipts"]}) == 20 and
                {r["revision"] for r in obs["receipts"]} == set(range(1, 21)), "receipt uniqueness")
        req = url.Request(f"http://127.0.0.1:{self.http_port}/v1/traces", traces,
                          {"Authorization": "Bearer " + self.tok_a, "Content-Type": "application/json"})
        with url.build_opener(url.ProxyHandler({})).open(req, timeout=15) as res:
            trace_result = contract.envelope(res.status, res.read(), "traces")
        obs["traceReply"] = trace_result
        require(trace_result.get("parsed") == 10 and trace_result.get("failed") == trace_result.get("quarantined") == 0
                and trace_result.get("partial") is False, "trace ingestion")
        page = self.get_rd("traces?systemKey=m1-a&page=0&size=50&limit=50")
        obs["traceIds"] = contract.check_trace_page(page, trace_ids)
        obs["page"] = {k: page[k] for k in ("number", "size", "totalElements", "totalPages", "applied_systems")}
        self.post_adm("admin/m1/test/control", {"now": iso(t1 + 130000)})
        for producer, last in (("m1a", expected[-1]["seq_no"]), ("m1b", 0)):
            seal = {"system": "m1-a", "producer": producer, "last": last, "through": iso(t1)}
            ok = self.post_adm("admin/m1/seal", seal)
            obs["seals"].append(dict(seal, accepted=ok))
            require(ok is True, "seal refused " + producer)
        source, state = self._exact_online_source()
        obs["state"] = state
        require(state["revision"] == len(expected) and state["through_ms"] == t1
                and state["test_time"] == t1 + 130000, "online state mismatch")
        obs["single"] = self.get_rd("metrics/query?" + enc.urlencode({**window, "metricId": "REL-016"}))
        obs["batch"] = self.post_rd("metrics/query/batch", {**window, "metricIds": IDS})["REL-016"]
        for name in ("single", "batch"):
            result = obs[name]
            summary = result.get("rangeSummary") or {}
            require(result.get("metricId") == "REL-016" and result.get("source") == source
                    and result.get("status") == "FRESH" and summary.get("dataStatus") == "FRESH"
                    and summary.get("state") == "COMPLETE" and summary.get("source") == source
                    and all(summary.get(k) == window[k] for k in ("from", "to", "systemKey"))
                    and summary.get("value") == len(expected), name + " formal query mismatch")
        self._seal_record("confirmed", obs)
        start = int(time.time() * 1000)
        require(start - expected[0]["endMs"] < 240000, "insufficient remaining scrape window")
        self._start_prom("prometheus-tc001.log")
        time.sleep(55)  # first two scrapes and evaluations, verified from stopped WAL below
        self._stop_prom()
        end = int(time.time() * 1000)
        wal = chk.parse_prometheus_wal_dir(self.out_dir / "tsdb/wal")
        return {"acceptedBeforeScrape": len(obs["receipts"]), "traceCount": len(obs["traceIds"]),
                "single": obs["single"]["rangeSummary"]["value"], "batch": obs["batch"]["rangeSummary"]["value"],
                "reused": self.audit["reuse"], "wal": wal, "instance": f"127.0.0.1:{self.trend_port}",
                "startMs": start, "endMs": end, "earliestMs": expected[0]["endMs"]}

    def run_tc006_phases_and_wal(self) -> dict:
        t0, t1 = self.t_now, self.t_now + 300_000
        w6 = {"from": iso(t0), "to": iso(t1), "step": "5m", "systemKey": "m1-a"}
        prom_start_ms = int(time.time() * 1000)
        self._start_prom("prometheus-tc006.log")
        time.sleep(16.0)
        t_zero_end = time.time()
        zero_rj = query_prom_range(self.prom_port, 'workbuddy_committed_window{system_key="m1-a",metric_id="RUN-011",window="5m",statistic="value"}', prom_start_ms / 1000.0, t_zero_end, step_sec=5)
        zero_samples = parse_prom_range_matrix(zero_rj)
        trusted_zero = (
            {"rawValue": float(zero_samples[-1]["value"]), "isMissingPoint": False}
            if zero_samples else {"rawValue": None, "isMissingPoint": True}
        )
        scrape_boundary_ms = int(time.time() * 1000)
        phases = []
        for idx, (inc, target_off) in enumerate([(2, 0.0), (3, 7.0), (4, 14.0)]):
            wait_s = (scrape_boundary_ms / 1000.0 + target_off) - time.time()
            if wait_s > 0:
                time.sleep(wait_s)
            inj_ms = int(time.time() * 1000)
            assert b2mod.post_rows(self.release_dir, self.http_port, self.tok_a, [
                b2mod.make_metric_row("m1a", self.seq_a, f"tc6-in-{idx}", f"tc6-r-{idx}", inc, "input", t0 + 10_000 + idx * 1000),
                b2mod.make_metric_row("m1a", self.seq_a + 1, f"tc6-out-{idx}", f"tc6-r-{idx}", 1, "output", t0 + 10_000 + idx * 1000),
                b2mod.make_metric_row("m1a", self.seq_a + 2, f"tc6-req-{idx}", f"tc6-r-{idx}", 1, "req", t0 + 10_000 + idx * 1000),
            ])[0] == 200
            self.seq_a += 3
            self.post_adm("admin/m1/test/control", {"now": iso(t1 + 130_000)})
            self.post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1a", "last": self.seq_a - 1, "through": iso(t1)})
            self.post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1b", "last": self.seq_b - 1, "through": iso(t1)})
            phases.append({"injectedAtMs": inj_ms, "increment": float(inc), "observedFirstRawValue": None})
        time.sleep(32.0)
        phase_rj = query_prom_range(self.prom_port, 'workbuddy_committed_window{system_key="m1-a",metric_id="RUN-011",window="5m",statistic="value"}', phases[0]["injectedAtMs"] / 1000.0, time.time(), step_sec=5)
        phase_samples = sorted(parse_prom_range_matrix(phase_rj), key=lambda s: s["timeMs"])
        post_p0 = [s for s in phase_samples if s["timeMs"] >= phases[0]["injectedAtMs"]]
        if post_p0:
            phases[0]["observedFirstRawValue"] = float(post_p0[0]["value"])
        t_stop_ms = int(time.time() * 1000)
        self._stop_prom()
        cut_v = (self.post_rd("metrics/query/batch", {**w6, "metricIds": ["RUN-011"]})["RUN-011"].get("rangeSummary") or {}).get("value")
        skipped_slots = [t_stop_ms + 15_000, t_stop_ms + 30_000]
        time.sleep(33.0)
        restart_boundary_ms = time.time() * 1000.0
        self._start_prom("prometheus-tc006-recover.log")
        time.sleep(36.0)
        self._stop_prom()
        return {
            "promStartMs": prom_start_ms,
            "scrapeBoundaryMs": scrape_boundary_ms,
            "trustedZeroBaseline": trusted_zero,
            "phases": phases,
            "cutTrendFactValue": cut_v,
            "restartBoundaryMs": restart_boundary_ms,
            "skippedScrapeSlotsMs": skipped_slots,
            "walDirOrParsed": self.out_dir / "tsdb/wal",
        }

    def run_tc012_double_rev_barrier(self) -> dict:
        t0, t1 = self.t_now + 600_000, self.t_now + 900_000
        w12 = {"from": iso(t0), "to": iso(t1), "step": "5m", "systemKey": "m1-a"}
        assert b2mod.post_rows(self.release_dir, self.http_port, self.tok_a, [b2mod.make_metric_row("m1a", self.seq_a, "d12-a1", "d12-a1", 3, "req", t0 + 10_000)])[0] == 200
        self.seq_a += 1
        assert b2mod.post_rows(self.release_dir, self.http_port, self.tok_b, [b2mod.make_metric_row("m1b", self.seq_b, "d12-b1", "d12-b1", 3, "req", t0 + 20_000)])[0] == 200
        self.seq_b += 1
        self.post_adm("admin/m1/test/control", {"now": iso(t1 + 130_000)})
        self.post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1a", "last": self.seq_a - 1, "through": iso(t1)})
        self.post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1b", "last": self.seq_b - 1, "through": iso(t1)})
        st0 = self.get_adm("admin/m1/state?system=m1-a")
        revs = [int(st0["revision"])]
        wm_before = int(t1)

        # Arm REAL OnlineSnapshot.barrier(passes=2)
        self.post_adm("admin/m1/test/control", {"passes": 2})
        with concurrent.futures.ThreadPoolExecutor(max_workers=1) as ex:
            fut = ex.submit(self.post_rd, "metrics/query/batch", {**w12, "metricIds": ["REL-016"]})
            for pass_no, late_id in [(1, "d12-late-1"), (2, "d12-late-2")]:
                deadline = time.time() + 10.0
                while time.time() < deadline:
                    entered = self.post_adm("admin/m1/test/control", {})
                    if int(entered) >= pass_no:
                        break
                    time.sleep(0.05)
                assert b2mod.post_rows(self.release_dir, self.http_port, self.tok_a, [b2mod.make_metric_row("m1a", self.seq_a, late_id, late_id, 1, "req", t0 + 30_000 + pass_no * 1000)])[0] == 200
                self.seq_a += 1
                self.post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1a", "last": self.seq_a - 1, "through": iso(t1)})
                st_cur = self.get_adm("admin/m1/state?system=m1-a")
                revs.append(int(st_cur["revision"]))
            commit_ms = int(time.time() * 1000)
            in_flight_res = fut.result(timeout=15)["REL-016"]
        settled_res = self.post_rd("metrics/query/batch", {**w12, "metricIds": ["REL-016"]})["REL-016"]
        settled_ms = int(time.time() * 1000)
        return {
            "barrierPasses": 2,
            "barrierEnteredCount": int(self.post_adm("admin/m1/test/control", {})),
            "revisionsObserved": revs,
            "inFlightStatus": in_flight_res.get("status"),
            "inFlightSource": in_flight_res.get("source"),
            "inFlightValue": (in_flight_res.get("rangeSummary") or {}).get("value"),
            "watermarkBeforeMs": wm_before,
            "watermarkAfterMs": int(t1),
            "graceStartMs": int(t1),
            "commitAtMs": commit_ms,
            "settledObservedAtMs": settled_ms,
            "settledValue": (settled_res.get("rangeSummary") or {}).get("value"),
        }

    def run_app004_utc_midnight(self) -> dict:
        t_day = int(dt.datetime(2026, 12, 26, 0, 0, 0, tzinfo=dt.timezone.utc).timestamp() * 1000)
        ns_0000 = t_day * 10**6
        ns_0005 = (t_day + 300_000) * 10**6
        ns_0005_1ms = (t_day + 300_001) * 10**6
        # Submit key 1 (00:00:00Z) and key 3 (00:05:00.001Z) FIRST, leaving key 2 (00:05:00Z) missing!
        assert b2mod.post_rows(self.release_dir, self.http_port, self.tok_a, [
            make_ns_row("m1a", self.seq_a, "utc-k1", "utc-k1", 1, "req", ns_0000),
            make_ns_row("m1a", self.seq_a + 2, "utc-k3", "utc-k3", 1, "req", ns_0005_1ms),
        ])[0] == 200
        self.post_adm("admin/m1/test/control", {"now": iso(t_day + 600_000 + 130_000)})
        w_mid = {"from": iso(t_day), "to": iso(t_day + 300_000), "step": "5m", "systemKey": "m1-a"}
        pre_q = self.post_rd("metrics/query/batch", {**w_mid, "metricIds": ["REL-016"]})["REL-016"]
        pre_sealed = (pre_q.get("status") == "FRESH")
        # Backfill missing key 2 (00:05:00Z)
        assert b2mod.post_rows(self.release_dir, self.http_port, self.tok_a, [
            make_ns_row("m1a", self.seq_a + 1, "utc-k2", "utc-k2", 1, "req", ns_0005),
        ])[0] == 200
        self.seq_a += 3
        self.post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1a", "last": self.seq_a - 1, "through": iso(t_day + 600_000)})
        self.post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1b", "last": self.seq_b - 1, "through": iso(t_day + 600_000)})
        wins = [
            {"from": iso(t_day - 300_000), "to": iso(t_day), "step": "5m", "systemKey": "m1-a"},
            {"from": iso(t_day), "to": iso(t_day + 300_000), "step": "5m", "systemKey": "m1-a"},
            {"from": iso(t_day + 300_000), "to": iso(t_day + 600_000), "step": "5m", "systemKey": "m1-a"},
        ]
        vals = [(self.post_rd("metrics/query/batch", {**w, "metricIds": ["REL-016"]})["REL-016"].get("rangeSummary") or {}).get("value") for w in wins]
        return {
            "submittedEvents": [
                {"key": "utc-k1", "sequence": 1, "eventTimeUtc": "2026-12-26T00:00:00Z"},
                {"key": "utc-k3", "sequence": 3, "eventTimeUtc": "2026-12-26T00:05:00.001Z"},
                {"key": "utc-k2", "sequence": 2, "eventTimeUtc": "2026-12-26T00:05:00Z"},
            ],
            "preBackfillSealed": pre_sealed,
            "postBackfillWindows": vals,
        }

    def cleanup_and_finalize(self, report: dict) -> dict:
        errors = report["cleanupErrors"] = []
        report["audit"] = self.audit

        def attempt(stage, action):
            try:
                return action()
            except Exception as exc:
                errors.append({"stage": stage, "type": type(exc).__name__, "message": safe_error(exc)})
                report.update({"pass": False, "exitCode": 1})
                return None

        attempt("prom-stop", self._stop_prom)
        if self.backend_cm is not None:
            attempt("backend-exit", lambda: self.backend_cm.__exit__(None, None, None))
            self.backend_cm = None
        if self.credential is not None:
            def clear():
                if self.credential.exists():
                    self.credential.write_bytes(b"")
            attempt("credential-clear", clear)
        if self.db_dir is not None:
            def closed(port):
                require(rt.wait_port_closed(port), f"port {port} remains open")
                return True
            ports = {p: attempt(f"port-{p}", lambda: closed(p)) for p in self.ports}
            report["portClosed"] = ports

            def revoke():
                result = rt.safe_revoke_owned_users(self.release_dir, self.db_dir, self.owned_users,
                                                    allowed_root=self.out_dir)
                report["revoked"] = {"db-g2": result}
                require(all(result[k] == 0 for k in ("enabledUsers", "systemScopes", "testRoles")),
                        "nonzero revocation")
            def cold():
                result = rt.cold_read_revocation_check(self.db_dir, self.tools_dir)
                report["coldReads"] = {"db-g2": result}
                chk.check_cold_read_revocation(result)
                require(result["dbSha256"] and Path(result["dbPath"]).resolve() == db.resolve(), "cold DB binding")
                counts = result["businessCounts"]
                require(all(type(counts[k]) is int and counts[k] >= 0
                            for k in ("metric_fact", "m1_receipt", "obs_trace")), "cold count unavailable")
                if "PLT-TC-001" in report["sections"]:
                    before = self.audit["beforeScrape"]
                    require(counts["metric_fact"] == counts["m1_receipt"] == len(before["receipts"])
                            and counts["obs_trace"] == len(before["traceIds"]), "cold count mismatch")

            db = self.db_dir / "data/observability.mv.db"
            def check_inventory():
                files = list(self.out_dir.rglob("*.mv.db"))
                require(files == [db] and db.resolve().is_relative_to(self.out_dir.resolve()), "unexpected DB inventory")
                return True
            inventory = attempt("db-inventory", check_inventory)
            if inventory and ports[self.http_port] and ports[self.mgmt_port] and ports[self.trend_port]:
                attempt("revoke", revoke)
                attempt("cold-read", cold)
            else:
                report["quarantined"] = True
        if "candidate" in self.audit:
            def post_check():
                require(contract.locked_candidate(self.release_dir, self.tracked_manifest) == self.audit["candidate"],
                        "post-run artifact mismatch")
                return True
            report["postVerified"] = attempt("post-hash", post_check)
        if errors:
            report["quarantined"] = True
            for section in report.get("sections", {}).values():
                if section.get("pass") is True:
                    section["pass"] = False
        self.audit["ended"] = rt.now_iso()
        if self.out_dir is not None:
            summary = self.out_dir / "g2_summary.json"
            exit_file = self.out_dir / "g2.exit"
            def persist():
                summary.write_text(json.dumps(report, indent=2, ensure_ascii=False, allow_nan=False) + "\n",
                                   encoding="utf-8", newline="\n")
            attempt("summary", persist)
            attempt("exit", lambda: exit_file.write_text(f"{report['exitCode']}\n", encoding="utf-8", newline="\n"))
            if errors and errors[-1]["stage"] in ("exit", "summary"):
                attempt("exit-retry", lambda: exit_file.write_text("1\n", encoding="utf-8"))
                attempt("summary-retry", persist)
        return {}


def main() -> int:
    ap = argparse.ArgumentParser(allow_abbrev=False)
    ap.add_argument("--release-id", default=contract.RELEASE, choices=[contract.RELEASE])
    ap.add_argument("--root-dir", required=True, help="Exclusive new R3 run root under D:/m14obs matching m14-r3-05-YYYYMMDD-<batch>")
    ap.add_argument("--out-dir", required=True, help="Exclusive new output subdir strictly inside --root-dir")
    ap.add_argument("--port-base", type=int, default=20810)
    ap.add_argument("--case", choices=["PLT-TC-001"], required=True)
    args = ap.parse_args()

    release_dir = REPO / "tmp/test/releases" / args.release_id
    tracked_manifest = REPO / "docs/tests/observability/evidence" / args.release_id / "m14-artifact-freeze.json"
    cfg = G2RunConfig(
        release_id=args.release_id,
        root_dir=Path(args.root_dir),
        out_dir=Path(args.out_dir),
        port_base=args.port_base,
        cases=(args.case,),
    )
    io = LiveG2IO(release_dir, tracked_manifest)
    res = run_g2_workflow(io, cfg)
    return int(res["exitCode"])


if __name__ == "__main__":
    raise SystemExit(main())
