"""Single shared strict checker module for M1.3/M1.4 (used by BOTH live drivers and offline self-tests).

M1.4 upgrades (per 04 review 11 §2 & prompt 13 §二.2):
1. Typed CheckerError hierarchy (all subclasses of ValueError) so negative self-tests assert exact
   failure categories and reasons rather than catching arbitrary exceptions.
2. Post-reload stale-response detection survives deepcopy + JSON round-trip by requiring strictly
   advancing integer millisecond timestamps (post_net['ts'] > pre_net['ts']) while allowing real
   new requests that return identical metric values.
3. Navigation/window/system/locale/tz/source/6-metric-ID consistency checks on UI DOM & network.
4. Explicit fault-marker verification (M13PAUSED / M13BACK) so uninjected runs cannot pose as faults.
5. Prometheus recovery check requires strictly newer post-restart sample timestamp (rejects stale TSDB).
6. Strict B5 rollback & independent read-only cold-read revocation verification.
"""
import hashlib
import json
import re
from pathlib import Path

METRIC_ORDER = ["RUN-011", "RUN-012", "RUN-014", "RUN-024", "REL-016", "REL-001"]
MISSING_STATUSES = {
    "UNAVAILABLE", "WAITING_SOURCE", "WAITING_EVIDENCE",
    "WAITING_EVALUATION", "NO_DATA", "INCOMPLETE", "UNPROVEN",
}
INCOMPLETE_LABELS = {
    "zh-CN": {"用量不完整"},
    "en-US": {"Incomplete usage"},
}
NO_EVIDENCE_LABELS = {
    "zh-CN": {"缺少证据", "待补证", "暂无数据", "--", "—"},
    "en-US": {"No evidence", "Waiting", "No data", "--", "—"},
}
ALL_MISSING_LABELS = set().union(*INCOMPLETE_LABELS.values(), *NO_EVIDENCE_LABELS.values())


class CheckerError(ValueError):
    """Base typed checker error (subclass of ValueError for backward compatibility)."""


class ValueMismatchError(CheckerError):
    """Metric numeric value or missingness does not match expected value."""


class StatusValueInconsistencyError(CheckerError):
    """Metric status contradicts its numeric value or expected status/DOM label."""


class SourceMismatchError(CheckerError):
    """Metric source/generation does not match expected exact source or prefix."""


class ReloadStaleError(CheckerError):
    """Post-reload network response is missing, reused, or has non-advancing timestamp."""


class DuplicateKeyError(CheckerError):
    """Duplicate metric ID, turn ID, or UI view tuple."""


class DfDirectionMismatchError(CheckerError):
    """DF per-turn input/output token direction does not match authoritative source."""


class FaultMarkerMissingError(CheckerError):
    """Required fault injection marker (e.g. M13PAUSED/M13BACK) is missing."""


class PromStaleSampleError(CheckerError):
    """Prometheus check lacks real business series or reuses pre-restart stale timestamp."""


class RollbackEvidenceError(CheckerError):
    """B5 rollback summary lacks real control, UI evidence, or DB set match."""


class RevocationError(CheckerError):
    """Revocation or independent read-only cold-read check is non-zero or missing."""


def parse_df_phase3_md(md_path: Path) -> dict:
    """Parse chat-1..chat-8 main & naming receipts directly from phase3/逐次对账.md."""
    raw_bytes = md_path.read_bytes()
    text = raw_bytes.decode("utf-8")
    turns = []
    receipt_ids = set()
    main_in = main_out = naming_in = naming_out = 0
    for line in text.splitlines():
        if not line.startswith("|chat-"):
            continue
        cols = [c.strip() for c in line.strip().strip("|").split("|")]
        turn_id = cols[0]
        main_receipt = cols[2]
        m_in, m_out = [int(x.strip()) for x in cols[3].split("/")]
        naming_receipt = cols[4]
        n_in, n_out = [int(x.strip()) for x in cols[5].split("/")]
        total = int(cols[6])
        if m_in + m_out + n_in + n_out != total:
            raise ValueMismatchError(f"Row total mismatch for {turn_id}")
        for rid in (main_receipt, naming_receipt):
            if rid in receipt_ids:
                raise DuplicateKeyError(f"Duplicate receipt ID {rid} in {turn_id}")
            receipt_ids.add(rid)
        main_in += m_in
        main_out += m_out
        naming_in += n_in
        naming_out += n_out
        turns.append({
            "turnId": turn_id,
            "mainReceipt": main_receipt,
            "mainInput": m_in,
            "mainOutput": m_out,
            "namingReceipt": naming_receipt,
            "namingInput": n_in,
            "namingOutput": n_out,
            "inputTokens": m_in + n_in,
            "outputTokens": m_out + n_out,
            "totalTokens": total,
        })
    if len(turns) != 8 or len(receipt_ids) != 16:
        raise CheckerError(f"Expected 8 turns / 16 receipts, got {len(turns)} / {len(receipt_ids)}")
    return {
        "sourcePath": str(md_path).replace("\\", "/"),
        "sourceSha256": hashlib.sha256(raw_bytes).hexdigest(),
        "mainInput": main_in,
        "mainOutput": main_out,
        "namingInput": naming_in,
        "namingOutput": naming_out,
        "totalInput": main_in + naming_in,
        "totalOutput": main_out + naming_out,
        "grandTotal": main_in + main_out + naming_in + naming_out,
        "turns": turns,
    }


def check_df_turns(parsed_source: dict, candidate_turns: list[dict]) -> dict:
    """Strictly verify per-turn input & output tokens against parsed DF source."""
    src_by_id = {t["turnId"]: t for t in parsed_source["turns"]}
    seen = set()
    diffs = []
    direction_diff_count = 0
    for ct in candidate_turns:
        tid = ct.get("turnId")
        if tid not in src_by_id:
            continue
        if tid in seen:
            raise DuplicateKeyError(f"Duplicate turn {tid} in candidate DF ledger")
        seen.add(tid)
        st = src_by_id[tid]
        in_ok = ct.get("inputTokens") == st["inputTokens"]
        out_ok = ct.get("outputTokens") == st["outputTokens"]
        if not in_ok:
            direction_diff_count += 1
        if not out_ok:
            direction_diff_count += 1
        if not (in_ok and out_ok):
            diffs.append({
                "turnId": tid,
                "expectedIn": st["inputTokens"],
                "actualIn": ct.get("inputTokens"),
                "expectedOut": st["outputTokens"],
                "actualOut": ct.get("outputTokens"),
            })
    missing = sorted(set(src_by_id.keys()) - seen)
    if missing:
        raise CheckerError(f"Missing DF turns: {missing}")
    if diffs:
        raise DfDirectionMismatchError(
            f"DF per-turn direction mismatch ({len(diffs)} turns / {direction_diff_count} direction diffs): {diffs[:3]}"
        )
    return {"checkedTurns": len(seen), "directionDiffs": 0}


def _parse_dom_number(txt: str):
    s = str(txt).strip().replace(",", "")
    if not s or s in ALL_MISSING_LABELS:
        return None
    m = re.match(r"^-?\d+(?:\.\d+)?$", s)
    if m:
        return float(s)
    raise StatusValueInconsistencyError(f"Unrecognized DOM metric value text: {txt!r}")


def _validate_missing_dom_label(dom_text: str, status: str | None, locale: str, ctx_label: str, metric_id: str = "") -> None:
    s = str(dom_text).strip()
    if not status:
        if s not in ALL_MISSING_LABELS:
            raise StatusValueInconsistencyError(f"Unrecognized missing DOM label on {ctx_label}: {s!r}")
        return
    if status == "INCOMPLETE" or (status == "WAITING_SOURCE" and metric_id.startswith("RUN-")):
        allowed = INCOMPLETE_LABELS.get(locale, INCOMPLETE_LABELS["zh-CN"] | INCOMPLETE_LABELS["en-US"])
        if s not in allowed:
            raise StatusValueInconsistencyError(
                f"DOM label/status mismatch on {ctx_label}: status={status}, locale={locale}, got={s!r}, expected one of {sorted(allowed)}"
            )
    elif status in MISSING_STATUSES:
        allowed = NO_EVIDENCE_LABELS.get(locale, NO_EVIDENCE_LABELS["zh-CN"] | NO_EVIDENCE_LABELS["en-US"])
        if s not in allowed:
            raise StatusValueInconsistencyError(
                f"DOM label/status mismatch on {ctx_label}: status={status}, locale={locale}, got={s!r}, expected one of {sorted(allowed)}"
            )


def _validate_network_batch(net_obj: dict, tup: tuple, exp: dict) -> dict:
    if not isinstance(net_obj, dict) or net_obj.get("code") != 200:
        raise CheckerError(f"Invalid network response object for {tup}: {net_obj!r}")
    items = net_obj.get("items")
    if not isinstance(items, list):
        raise CheckerError(f"Raw network items is not a list for {tup}: {type(items).__name__}")
    net_by_id = {}
    for it in items:
        if not isinstance(it, dict) or "id" not in it:
            raise CheckerError(f"Malformed network item for {tup}: {it!r}")
        mid = it["id"]
        if mid in net_by_id:
            raise DuplicateKeyError(f"Duplicate metric ID {mid!r} in network batch for {tup}")
        net_by_id[mid] = it
    if len(items) != len(METRIC_ORDER) or set(net_by_id.keys()) != set(METRIC_ORDER):
        raise CheckerError(
            f"Network batch metric set/length mismatch for {tup}: len={len(items)}, keys={sorted(net_by_id.keys())}"
        )

    expected_map = exp["expected"]
    expected_statuses = exp.get("expectedStatus") or {}
    expected_source = exp.get("expectedSource")
    src_prefix = exp.get("expectedSourcePrefix")
    expected_sys = exp.get("expectedSystemKey")
    expected_window = exp.get("expectedWindow")

    if expected_sys is not None and "systemKey" in net_obj and net_obj["systemKey"] != expected_sys:
        raise CheckerError(f"Network systemKey mismatch on {tup}: got {net_obj['systemKey']!r}, expected {expected_sys!r}")
    if expected_window is not None and "window" in net_obj:
        for wk in ("from", "to", "step"):
            if wk in expected_window and net_obj["window"].get(wk) != expected_window[wk]:
                raise CheckerError(
                    f"Network window.{wk} mismatch on {tup}: got {net_obj['window'].get(wk)!r}, expected {expected_window[wk]!r}"
                )

    for mid in METRIC_ORDER:
        it = net_by_id[mid]
        ev = expected_map.get(mid)
        nv = it.get("value")
        st = it.get("status")
        src = str(it.get("source") or "")

        if expected_source is not None:
            allowed_sources = {expected_source} if isinstance(expected_source, str) else set(expected_source)
            if src not in allowed_sources:
                raise SourceMismatchError(
                    f"Exact source mismatch on {tup}/{mid}: got {src!r}, expected one of {sorted(allowed_sources)}"
                )
        elif src_prefix and not src.startswith(src_prefix):
            raise SourceMismatchError(
                f"Source prefix mismatch on {tup}/{mid}: {src!r} does not start with {src_prefix!r}"
            )

        # Status vs value consistency (always enforced)
        if st in MISSING_STATUSES and nv is not None:
            raise StatusValueInconsistencyError(
                f"Status/value inconsistency on {tup}/{mid}: status={st!r} must not carry numeric value {nv!r}"
            )
        if st in ("OK", "FRESH") and nv is None:
            raise StatusValueInconsistencyError(
                f"Status/value inconsistency on {tup}/{mid}: status={st!r} must carry non-null numeric value"
            )

        if mid in expected_statuses:
            exp_st = expected_statuses[mid]
            allowed_st = {exp_st} if isinstance(exp_st, str) else set(exp_st)
            if st not in allowed_st:
                raise StatusValueInconsistencyError(
                    f"Status mismatch on {tup}/{mid}: got {st!r}, expected {sorted(allowed_st)}"
                )

        if ev is None:
            if nv is not None:
                raise ValueMismatchError(f"Network value mismatch on {tup}/{mid}: expected None, got {nv}")
        else:
            if nv is None or abs(float(nv) - float(ev)) > 1e-6:
                raise ValueMismatchError(f"Network value mismatch on {tup}/{mid}: expected {ev}, got {nv}")

    return net_by_id


def check_ui_dom(doc: dict, expectations: list[dict]) -> None:
    """Strictly validate UI DOM + network batch responses + post-reload network against per-view expectations."""
    if doc.get("errors", 0) != 0:
        raise CheckerError(f"UI errors != 0: {doc.get('errors')}")
    results = doc.get("results") or []
    if len(results) != len(expectations):
        raise CheckerError(f"UI result count mismatch: actual={len(results)} vs expected={len(expectations)}")

    by_tuple = {}
    for rec in results:
        tup = (rec.get("key"), rec.get("tz"), rec.get("route"), rec.get("locale"))
        if tup in by_tuple:
            raise DuplicateKeyError(f"Duplicate UI view record for {tup}")
        by_tuple[tup] = rec

    for exp in expectations:
        tup = (exp["key"], exp["tz"], exp["route"], exp["locale"])
        if tup not in by_tuple:
            raise CheckerError(f"Missing expected UI view record: {tup}")
        rec = by_tuple[tup]

        # 1. Pre-reload network validation
        nets = rec.get("network") or []
        if not nets:
            raise CheckerError(f"Empty network capture for {tup}")
        pre_net = nets[-1]
        net_by_id = _validate_network_batch(pre_net, tup, exp)

        # 2. Reload & post-reload network validation (survives deepcopy + JSON round-trip)
        if exp.get("requireReload", True):
            if "refreshedMatch" not in rec or rec["refreshedMatch"] is not True:
                raise ReloadStaleError(f"Missing or non-true refreshedMatch for {tup}: {rec.get('refreshedMatch')!r}")
            if exp.get("requirePostReloadNetwork", True):
                post_nets = rec.get("networkAfterReload") or []
                if not post_nets:
                    raise ReloadStaleError(f"Missing post-reload /metrics/query/batch capture for {tup}")
                post_net = post_nets[-1]
                if post_net is pre_net:
                    raise ReloadStaleError(f"Post-reload network reused pre-reload object reference for {tup}")
                pre_ts = pre_net.get("ts")
                post_ts = post_net.get("ts")
                if not isinstance(pre_ts, (int, float)) or not isinstance(post_ts, (int, float)):
                    raise ReloadStaleError(
                        f"Missing numeric response timestamp on pre/post reload for {tup}: pre_ts={pre_ts!r}, post_ts={post_ts!r}"
                    )
                if post_ts <= pre_ts:
                    raise ReloadStaleError(
                        f"Post-reload response timestamp did not advance for {tup}: post_ts={post_ts} <= pre_ts={pre_ts}"
                    )
                _validate_network_batch(post_net, tup, exp)

        # 3. DOM values validation (supports hidden-panel mode for UNAVAILABLE/WAITING_EVALUATION/NO_DATA)
        if exp.get("expectHiddenPanel", False):
            if rec.get("fixedBatchPanelCount") != 0:
                raise StatusValueInconsistencyError(
                    f"Expected hidden fixed-batch panel (count=0) on {tup}, got {rec.get('fixedBatchPanelCount')!r}"
                )
            if exp.get("requireReload", True) and rec.get("fixedBatchPanelCountAfterReload") not in (None, 0):
                raise StatusValueInconsistencyError(
                    f"Expected hidden panel after reload on {tup}, got {rec.get('fixedBatchPanelCountAfterReload')!r}"
                )
            snippet = str(rec.get("bodySnippet") or "")
            for forbidden in exp.get("forbiddenSnippets") or []:
                if str(forbidden) in snippet:
                    raise ValueMismatchError(f"Forbidden stale text {forbidden!r} leaked in hidden-panel body on {tup}")
            continue

        dom_vals = rec.get("values") or []
        if len(dom_vals) != 6 or any(not str(v).strip() for v in dom_vals):
            raise CheckerError(f"Incomplete DOM dd values for {tup}: {dom_vals}")

        expected_map = exp["expected"]
        locale = exp["locale"]
        for idx, mid in enumerate(METRIC_ORDER):
            ev = expected_map.get(mid)
            dv = _parse_dom_number(dom_vals[idx])
            st = net_by_id[mid].get("status")
            if ev is None:
                if dv is not None:
                    raise ValueMismatchError(
                        f"DOM value mismatch on {tup}/{mid}: expected missing label, got {dv} ({dom_vals[idx]!r})"
                    )
                _validate_missing_dom_label(dom_vals[idx], st, locale, f"{tup}/{mid}", metric_id=mid)
            else:
                if dv is None or abs(float(dv) - float(ev)) > 1e-5:
                    raise ValueMismatchError(
                        f"DOM value mismatch on {tup}/{mid}: expected {ev}, got {dv} ({dom_vals[idx]!r})"
                    )


def check_fault_markers(log_text: str, required_markers: tuple[str, ...] = ("M13PAUSED", "M13BACK")) -> None:
    """Require actual fault injection markers in process log so uninjected runs cannot pose as fault tests."""
    positions = []
    for m in required_markers:
        pos = log_text.find(m)
        if pos < 0:
            raise FaultMarkerMissingError(f"Required fault injection marker {m!r} not found in log")
        positions.append((m, pos))
    for i in range(1, len(positions)):
        if positions[i][1] <= positions[i - 1][1]:
            raise FaultMarkerMissingError(
                f"Fault markers out of order: {positions[i-1][0]}@{positions[i-1][1]} vs {positions[i][0]}@{positions[i][1]}"
            )


def check_b4_attribution(rows: list[dict], list_rows_by_id: dict | None = None, expected_recovered_idxs: set[int] | None = None) -> None:
    if not rows:
        raise CheckerError("Empty B4 attribution table")
    for r in rows:
        if not r.get("spanTree") or not r.get("collectedSpans"):
            raise CheckerError(f"Missing spanTree/collectedSpans on trace #{r.get('idx')}")
        if "businessEvents" not in r:
            raise CheckerError(f"Missing businessEvents on trace #{r.get('idx')}")
    if expected_recovered_idxs:
        if not list_rows_by_id:
            raise CheckerError("Missing trace list rows for retryRecovered verification")
        for idx in expected_recovered_idxs:
            row = next((x for x in rows if x.get("idx") == idx), None)
            if row is None:
                raise CheckerError(f"Missing trace #{idx} in attribution")
            lr = list_rows_by_id.get(row["traceId"])
            if not lr or lr.get("retryRecovered") is not True or lr.get("statusCode") != "OK":
                raise StatusValueInconsistencyError(f"Trace #{idx} missing list retryRecovered=true/OK: {lr!r}")


def check_prometheus(prom: dict) -> None:
    if not prom or prom.get("apiStatus") != "success":
        raise PromStaleSampleError(f"Prometheus query failed: {prom!r}")
    if prom.get("upValue") != 1.0:
        raise PromStaleSampleError(f"Prometheus target not up=1: {prom!r}")
    if prom.get("committedSampleCount", 0) <= 0:
        raise PromStaleSampleError(f"Prometheus has no committed trend samples: {prom!r}")


def check_prometheus_business(prom: dict, expected_value: float | None = None) -> None:
    """Strictly verify real business metric series & recording rule values (rejects up-only or generic count)."""
    check_prometheus(prom)
    if prom.get("businessSeriesCount", 0) <= 0:
        raise PromStaleSampleError(f"Prometheus missing real business metric series: {prom!r}")
    if prom.get("businessMetricName") in (None, "", "up") or str(prom.get("businessMetricName")).startswith("count("):
        raise PromStaleSampleError(f"Invalid businessMetricName in Prometheus check: {prom.get('businessMetricName')!r}")
    if expected_value is not None:
        actual = prom.get("businessSampleValue")
        if actual is None or abs(float(actual) - float(expected_value)) > 1e-6:
            raise ValueMismatchError(f"Prometheus business metric value mismatch: expected {expected_value}, got {actual!r}")


def check_prometheus_recovery(before_prom: dict, after_prom: dict, expected_value: float) -> None:
    """Reject stale TSDB samples posing as post-restart Prometheus recovery."""
    check_prometheus_business(before_prom, expected_value=expected_value)
    check_prometheus_business(after_prom, expected_value=expected_value)
    t_before = before_prom.get("sampleTimestamp")
    t_after = after_prom.get("sampleTimestamp")
    if not isinstance(t_before, (int, float)) or not isinstance(t_after, (int, float)):
        raise PromStaleSampleError(f"Missing sampleTimestamp for Prometheus recovery check: before={t_before!r}, after={t_after!r}")
    if t_after <= t_before:
        raise PromStaleSampleError(
            f"Stale Prometheus TSDB sample reused across restart: after_ts={t_after} <= before_ts={t_before}"
        )


def check_precommit_zero_receipts(receipt_summary: dict) -> None:
    """Verify ALL receipt outcomes sum to 0 on pre-commit disconnect."""
    if not isinstance(receipt_summary, dict) or "totalReceipts" not in receipt_summary:
        raise CheckerError(f"Missing totalReceipts in pre-commit receipt summary: {receipt_summary!r}")
    if receipt_summary["totalReceipts"] != 0:
        raise ValueMismatchError(f"Pre-commit disconnect must leave 0 total receipts across all outcomes, got {receipt_summary}")
    if receipt_summary.get("committedReceipts", 0) != 0:
        raise ValueMismatchError(f"Pre-commit disconnect must have 0 committed receipts, got {receipt_summary}")


def check_token_generation(actual: dict, expected: dict) -> None:
    """Verify real Token metrics (RUN-011/012/014/024 + REL-016) — rejects REL-016 posing as token metrics."""
    required = ("RUN-011", "RUN-012", "RUN-014", "RUN-024", "REL-016")
    for mid in required:
        if mid not in actual:
            raise ValueMismatchError(f"Missing required token generation metric {mid} (cannot substitute REL-016 alone)")
        ev = expected[mid]
        av = actual[mid]
        if ev is None:
            if av is not None:
                raise ValueMismatchError(f"Token generation {mid}: expected None, got {av!r}")
        else:
            if av is None or abs(float(av) - float(ev)) > 1e-6:
                raise ValueMismatchError(f"Token generation {mid}: expected {ev}, got {av!r}")
    if expected["RUN-011"] is not None and expected["RUN-012"] is not None:
        if abs(float(actual["RUN-011"]) + float(actual["RUN-012"]) - float(actual["RUN-014"])) > 1e-6:
            raise ValueMismatchError(
                f"Token sum inconsistency: RUN-011({actual['RUN-011']}) + RUN-012({actual['RUN-012']}) != RUN-014({actual['RUN-014']})"
            )


def check_write_stop_distinct_from_reader_403(record: dict) -> None:
    """Ensure write-stop/drain assertion is NOT satisfied merely by a reader 403."""
    if not record.get("writeStopVerified"):
        raise RollbackEvidenceError(f"Write-stop not verified (reader 403 alone is insufficient): {record!r}")
    if record.get("writeStopEvidenceType") == "reader_403":
        raise RollbackEvidenceError("Invalid write-stop evidence: reader_403 cannot substitute for write-stop verification")


def check_cold_read_revocation(cold_read: dict) -> None:
    """Verify independent read-only cold-read re-open shows 0/0/0."""
    if not isinstance(cold_read, dict) or cold_read.get("readOnlyCheck") is not True:
        raise RevocationError(f"Missing independent read-only cold-read verification: {cold_read!r}")
    if (
        cold_read.get("enabledUsers") != 0
        or cold_read.get("systemScopes") != 0
        or cold_read.get("allUserRoles") != 0
    ):
        raise RevocationError(f"Independent cold-read revocation non-zero: {cold_read}")


def check_b5_rollback(summary: dict, expected_dbs: set[str] | None = None) -> None:
    """Strictly validate B5 rollback summary including expected DB set, cold-read 0/0/0, real status codes, and actual UI files."""
    p = summary.get("packages", {}).get("PLT-WP-001_002_004_005") or {}
    if not p.get("sameAdminControlPassed") or p.get("sameAdminControlStatus") != 200:
        raise RollbackEvidenceError(f"B5 missing real HTTP 200 same-admin positive control before rollback: {p!r}")
    if not p.get("rollbackUiVerified") or not p.get("restoreUiVerified"):
        raise RollbackEvidenceError("B5 missing rollback/restore UI verification flags")

    for key in ("rollbackUiFile", "restoreUiFile"):
        fpath = p.get(key)
        if not fpath or not Path(fpath).is_file():
            raise RollbackEvidenceError(f"B5 missing actual UI evidence file for {key}: {fpath!r}")
        ui_doc = json.loads(Path(fpath).read_text(encoding="utf-8"))
        if ui_doc.get("errors", 0) != 0 or not ui_doc.get("results"):
            raise RollbackEvidenceError(f"B5 UI evidence file {fpath} has errors or empty results")

    revoked = summary.get("revoked")
    if not isinstance(revoked, dict) or not revoked:
        raise RevocationError("B5 summary missing non-empty 'revoked' DB map")
    if expected_dbs is not None and set(revoked.keys()) != set(expected_dbs):
        raise RevocationError(f"B5 revoked DB set mismatch: actual={sorted(revoked.keys())} vs expected={sorted(expected_dbs)}")

    cold_reads = summary.get("coldReads") or {}
    for db_name, rev in revoked.items():
        if rev.get("enabledUsers") != 0 or rev.get("systemScopes") != 0 or rev.get("testRoles") != 0:
            raise RevocationError(f"B5 unrevoked temp users in {db_name}: {rev}")
        if db_name not in cold_reads:
            raise RevocationError(f"B5 missing independent cold-read verification for {db_name}")
        check_cold_read_revocation(cold_reads[db_name])
