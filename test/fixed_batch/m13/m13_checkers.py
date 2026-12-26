"""Single shared strict checker module for M1.3/M1.4/M1.4-R2 (used by BOTH live drivers and offline self-tests).

M1.4-R2 upgrades (per 04 review 12 §2-4 & handover §2-3):
1. Strict request-context binding in check_ui_dom: if expectedSystemKey / expectedWindow / expectedRoute
   is specified, missing fields in the captured network record now RAISE MissingRequestContextError
   (never silently skipped!), and mismatched system/window/navigation/version raise exact typed errors.
2. Exact Redis fingerprint key helper mirroring CachedMetricQueryService.fingerprint + ObservabilityRedisKeys
   (rejects hand-assembled fake keys like 'metrics:query:sys:id:5m').
3. Strict response_boundaries.exercise() verifier (rejects empty files, unexecuted fixtures, stale batches,
   empty sender/receiver, wrong keys, 429 < 75000ms, retry budget violations).
4. Strict verifiers for independent non-metric_fact control metrics, dual raw+rule Prometheus recovery
   timestamps, real /api/v1/admin/metric-rejections ACL, target-field byte budgets (not side-field proxy),
   non-empty W8 4-state rollback, and key-sorted fact content digest (not row-count-only).
"""
import datetime as _dt
import hashlib
import json
import re
import struct
from pathlib import Path
from urllib.parse import parse_qs, urlsplit


def _iso_equal(actual: str, expected: str) -> bool:
    if actual == expected:
        return True
    try:
        a = _dt.datetime.fromisoformat(str(actual).replace("Z", "+00:00"))
        e = _dt.datetime.fromisoformat(str(expected).replace("Z", "+00:00"))
        if a.tzinfo is None or e.tzinfo is None:
            return False
        return a == e
    except ValueError:
        return False

METRIC_ORDER = ["RUN-011", "RUN-012", "RUN-014", "RUN-024", "REL-016", "REL-001"]
AUTHORITATIVE_50_CASE_IDS = frozenset({
    "PLT-TC-001", "PLT-TC-002", "PLT-TC-003", "PLT-TC-004", "PLT-TC-005", "PLT-TC-006",
    "PLT-TC-007", "PLT-TC-008", "PLT-TC-009", "PLT-TC-010", "PLT-TC-011", "PLT-TC-012",
    "PLT-TC-016", "PLT-TC-017", "PLT-TC-018", "PLT-TC-019", "PLT-TC-020", "PLT-TC-021",
    "PLT-TC-022", "PLT-TC-023", "PLT-TC-024", "PLT-TC-025", "PLT-TC-026", "PLT-TC-027",
    "PLT-TC-028", "PLT-TC-031", "PLT-TC-032", "PLT-TC-033", "PLT-TC-034",
    "APP-TC-001", "APP-TC-002", "APP-TC-003", "APP-TC-004", "APP-TC-005", "APP-TC-019",
    "APP-TC-040", "APP-TC-045", "APP-TC-047", "APP-TC-049", "APP-TC-050",
    "INT-TC-001", "INT-TC-002", "INT-TC-003", "INT-TC-004", "INT-TC-005", "INT-TC-006",
    "INT-TC-007", "INT-TC-008", "INT-TC-013", "INT-TC-014",
})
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


class MissingRequestContextError(CheckerError):
    """Required request context field (systemKey, window, pageUrl, etc.) is missing from network capture."""


class RequestContextMismatchError(CheckerError):
    """Captured request systemKey, window, or navigation route does not match expected view."""


class DuplicateKeyError(CheckerError):
    """Duplicate metric ID, turn ID, or UI view tuple."""


class DfDirectionMismatchError(CheckerError):
    """DF per-turn input/output token direction does not match authoritative source."""


class FaultMarkerMissingError(CheckerError):
    """Required fault injection marker (e.g. M13PAUSED/M13BACK) is missing."""


class PromStaleSampleError(CheckerError):
    """Prometheus check lacks real business series, raw+rule timestamps, or reuses stale TSDB sample."""


class RollbackEvidenceError(CheckerError):
    """B5/W8 rollback summary lacks real control, non-empty 4-state evidence, digest match, or UI file."""


class RevocationError(CheckerError):
    """Revocation or independent read-only cold-read check is non-zero or missing."""


class ProtocolFixtureError(CheckerError):
    """response_boundaries.exercise() result is missing, empty, uncalled, stale, or violates protocol rules."""


class ControlMetricError(CheckerError):
    """Independent control metric failed or drifted during fault injection (e.g. BUS-001 batch-query failure)."""


class CacheKeyMismatchError(CheckerError):
    """Redis pollution key does not match real CachedMetricQueryService fingerprint key."""


class RejectionEndpointError(CheckerError):
    """Rejection ledger ACL check used wrong route (e.g. 404) or lacked authorized positive control."""


class TargetFieldBudgetError(CheckerError):
    """Byte/character budget check relied on a side field instead of the actual target field or leaked sentinel."""


class PromotionGateError(CheckerError):
    """Data-driven case promotion rejected due to wrong candidate, missing/stale evidence, non-zero exit, or open dependencies."""


class ConcurrencyOutcomeError(CheckerError):
    """Concurrent/conflict/session-event verification lacked explicit outcome classification or substituted wrong source."""


class StreamCausalityError(CheckerError):
    """Stream truncation verification used synthetic/manual disconnect override instead of same-object causality."""


def _window_matches_expected(actual_win: dict | None, expected_win: dict | None) -> bool:
    if not isinstance(actual_win, dict) or not isinstance(expected_win, dict):
        return False
    for wk in ("from", "to", "step"):
        if wk in expected_win:
            av, ev = actual_win.get(wk), expected_win[wk]
            if av is None:
                return False
            matched = _iso_equal(av, ev) if wk in ("from", "to") else (av == ev)
            if not matched:
                return False
    return True


def _is_unrelated_overview_batch(net: dict, expected_window: dict | None) -> bool:
    """Return True ONLY for an unrelated non-fixed-batch overview call (empty METRIC_ORDER items,
    disjoint requestedMetricIds if present, AND different window when expected_window is provided)."""
    if not isinstance(net, dict):
        return False
    if net.get("code") not in (None, 200):
        # Never ignore a non-200 failure response as 'unrelated'
        return False
    items = net.get("items") or []
    if len(items) > 0:
        # Carries fixed-batch metric items -> this IS a target fixed-batch request (even if only 5 items!)
        return False
    req_ids = net.get("requestedMetricIds")
    if isinstance(req_ids, list) and (set(req_ids) & set(METRIC_ORDER)):
        return False
    if expected_window is not None and _window_matches_expected(net.get("window"), expected_window):
        # Targets the exact expected evidence window -> NOT unrelated!
        return False
    return True


def _select_target_batch_response(nets: list, expected_window: dict | None) -> dict:
    """Select the LAST target fixed-batch network response by request identity (NEVER filtering by len(items)==6)."""
    candidates = [n for n in nets if isinstance(n, dict) and not _is_unrelated_overview_batch(n, expected_window)]
    return candidates[-1] if candidates else nets[-1]


def _validate_dom_values(dom_vals: list, net_by_id: dict, expected_map: dict, locale: str, tup: tuple, label: str) -> None:
    if not isinstance(dom_vals, list) or len(dom_vals) != 6 or any(not str(v).strip() for v in dom_vals):
        raise CheckerError(f"Incomplete DOM dd values ({label}) for {tup}: {dom_vals}")
    for idx, mid in enumerate(METRIC_ORDER):
        ev = expected_map.get(mid)
        dv = _parse_dom_number(dom_vals[idx])
        st = net_by_id[mid].get("status")
        if ev is None:
            if dv is not None:
                raise ValueMismatchError(
                    f"DOM value mismatch ({label}) on {tup}/{mid}: expected missing label, got {dv} ({dom_vals[idx]!r})"
                )
            _validate_missing_dom_label(dom_vals[idx], st, locale, f"{tup}/{mid} ({label})", metric_id=mid)
        else:
            if dv is None or abs(float(dv) - float(ev)) > 1e-5:
                raise ValueMismatchError(
                    f"DOM value mismatch ({label}) on {tup}/{mid}: expected {ev}, got {dv} ({dom_vals[idx]!r})"
                )


def compute_real_metric_cache_key(
    catalog_version: str,
    metric_id: str,
    canonical_name: str,
    from_epoch_ms: int,
    to_epoch_ms: int,
    window: str,
    system_key: str | None,
    granted_system_keys: list[str] | None,
    tags: dict[str, str] | None = None,
    namespace: str = "workbuddy:obs:v1:demo",
) -> str:
    """Exact Python mirror of ObservabilityRedisKeys.prefix('metrics') + 'query:' + CachedMetricQueryService.fingerprint."""
    def enc_field(val: str) -> str:
        return f"{len(val)}:{val};"

    parts = [
        enc_field(catalog_version),
        enc_field(metric_id),
        enc_field(canonical_name),
        enc_field(str(from_epoch_ms)),
        enc_field(str(to_epoch_ms)),
        enc_field(window),
        enc_field("*" if system_key is None else system_key),
        enc_field("!unresolved!" if granted_system_keys is None else ",".join(granted_system_keys)),
    ]
    for k, v in sorted((tags or {}).items()):
        parts.append(enc_field(str(k)))
        parts.append(enc_field(str(v)))
    digest = hashlib.sha256("".join(parts).encode("utf-8")).hexdigest()
    ns = namespace.strip().rstrip(":")
    return f"{ns}:metrics:query:{digest}"


def check_redis_cache_key_binding(actual_key: str, expected_real_key: str) -> None:
    """Reject hand-assembled fake Redis keys (e.g. 'metrics:query:c-tc005:REL-016:5m')."""
    if not actual_key or actual_key != expected_real_key:
        raise CacheKeyMismatchError(
            f"Redis cache key mismatch: actual={actual_key!r} != real fingerprint key {expected_real_key!r}"
        )
    suffix = actual_key.rsplit(":", 1)[-1]
    if not re.fullmatch(r"[0-9a-f]{64}", suffix):
        raise CacheKeyMismatchError(f"Redis cache key does not end with 64-hex SHA-256 fingerprint: {actual_key!r}")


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
    require_exact_source = exp.get("requireExactSource", True)
    expected_sys = exp.get("expectedSystemKey")
    expected_applied = exp.get("expectedAppliedSystems")
    expected_window = exp.get("expectedWindow")
    expected_route = exp.get("expectedRoute")
    if "expectedCatalogVersion" in exp and net_obj.get("catalogVersion") != exp["expectedCatalogVersion"]:
        raise SourceMismatchError(f"Catalog version mismatch for {tup}")

    if require_exact_source and expected_source is None:
        raise SourceMismatchError(
            f"Missing pre-locked exact expectedSource on {tup} (prefix-only check {src_prefix!r} is rejected)"
        )

    # Blind spot #1: Validate BOTH systemKey AND appliedSystems against authorized expected scope!
    if expected_sys is not None or expected_applied is not None:
        actual_sys = net_obj.get("systemKey")
        applied = net_obj.get("appliedSystems")
        if actual_sys is None and not applied:
            raise MissingRequestContextError(f"Missing systemKey/appliedSystems in network capture for {tup}")
        if expected_sys is not None:
            if actual_sys is not None and actual_sys != expected_sys:
                raise RequestContextMismatchError(
                    f"Network systemKey mismatch on {tup}: got {actual_sys!r}, expected {expected_sys!r}"
                )
            exp_scope = list(expected_applied) if expected_applied is not None else [expected_sys]
            if applied is None:
                raise MissingRequestContextError(f"Missing appliedSystems in network capture for {tup}")
            if list(applied) != exp_scope:
                raise RequestContextMismatchError(
                    f"Network appliedSystems mismatch on {tup}: got {applied!r}, expected {exp_scope!r}"
                )
        elif expected_applied is not None:
            if applied is None:
                raise MissingRequestContextError(f"Missing appliedSystems in network capture for {tup}")
            if list(applied) != list(expected_applied):
                raise RequestContextMismatchError(
                    f"Network appliedSystems mismatch on {tup}: got {applied!r}, expected {list(expected_applied)!r}"
                )

    if expected_window is not None:
        actual_win = net_obj.get("window")
        if not isinstance(actual_win, dict):
            raise MissingRequestContextError(f"Missing request window in network capture for {tup}")
        for wk in ("from", "to", "step"):
            if wk in expected_window:
                if wk not in actual_win or actual_win.get(wk) is None:
                    raise MissingRequestContextError(f"Missing window.{wk} in network capture for {tup}")
                av, ev = actual_win.get(wk), expected_window[wk]
                matched = _iso_equal(av, ev) if wk in ("from", "to") else (av == ev)
                if not matched:
                    raise RequestContextMismatchError(
                        f"Network window.{wk} mismatch on {tup}: got {av!r}, expected {ev!r}"
                    )

    # Blind spot #2: Exact URL path + query param comparison (rejects RUN-0140 when expecting RUN-014!)
    if expected_route is not None:
        page_url = net_obj.get("pageUrl")
        if not page_url:
            raise MissingRequestContextError(f"Missing pageUrl in network capture for {tup}")
        exp_parts = urlsplit(str(expected_route))
        act_parts = urlsplit(str(page_url))
        if act_parts.path != exp_parts.path:
            raise RequestContextMismatchError(
                f"Navigation pageUrl path mismatch on {tup}: {act_parts.path!r} != {exp_parts.path!r} ({page_url!r})"
            )
        exp_qs = parse_qs(exp_parts.query, keep_blank_values=True)
        act_qs = parse_qs(act_parts.query, keep_blank_values=True)
        for qk, qvals in exp_qs.items():
            if qk not in act_qs or act_qs[qk] != qvals:
                raise RequestContextMismatchError(
                    f"Navigation pageUrl query param {qk!r} mismatch on {tup}: got {act_qs.get(qk)!r}, expected {qvals!r} ({page_url!r})"
                )

    # Review #16 A3 fix: validate requestedMetricIds on the request itself whenever present (or required)!
    # Rejects a request asking only for ['RUN-011'] or ['QLT-003'] even if response contains 6 items.
    req_metric_ids = net_obj.get("requestedMetricIds")
    if exp.get("requireRequestedMetricIds", False) and not isinstance(req_metric_ids, list):
        raise MissingRequestContextError(f"Missing requestedMetricIds in network capture for {tup}")
    if req_metric_ids is not None:
        if not isinstance(req_metric_ids, list) or not set(METRIC_ORDER).issubset(set(req_metric_ids)):
            raise RequestContextMismatchError(
                f"Request requestedMetricIds mismatch on {tup}: got {req_metric_ids!r}, must cover all 6 fixed-batch metrics {METRIC_ORDER}"
            )

    observed_sources = set()
    for mid in METRIC_ORDER:
        it = net_by_id[mid]
        ev = expected_map.get(mid)
        nv = it.get("value")
        st = it.get("status")
        src = str(it.get("source") or "")
        observed_sources.add(src)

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

    if exp.get("requireConsistentBatchSource", True) and len(observed_sources) > 1:
        raise SourceMismatchError(f"Mixed source versions within single batch on {tup}: {sorted(observed_sources)}")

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

        nets = rec.get("network") or []
        if not nets:
            raise CheckerError(f"Empty network capture for {tup}")
        pre_net = _select_target_batch_response(nets, exp.get("expectedWindow"))
        net_by_id = _validate_network_batch(pre_net, tup, exp)
        post_by_id = None

        if exp.get("requireReload", True):
            if "refreshedMatch" not in rec or rec["refreshedMatch"] is not True:
                raise ReloadStaleError(f"Missing or non-true refreshedMatch for {tup}: {rec.get('refreshedMatch')!r}")
            if exp.get("requirePostReloadNetwork", True):
                post_nets = rec.get("networkAfterReload") or []
                if not post_nets:
                    raise ReloadStaleError(f"Missing post-reload /metrics/query/batch capture for {tup}")
                post_net = _select_target_batch_response(post_nets, exp.get("expectedWindow"))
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
                # A3 fix: enforce request-initiation timestamp monotonicity (reject reload request predating initial request!)
                pre_req_ts = pre_net.get("requestTs")
                post_req_ts = post_net.get("requestTs")
                if exp.get("requireRequestTs", True):
                    if not isinstance(pre_req_ts, (int, float)) or not isinstance(post_req_ts, (int, float)):
                        raise ReloadStaleError(
                            f"Missing numeric requestTs on pre/post reload for {tup}: pre_req_ts={pre_req_ts!r}, post_req_ts={post_req_ts!r}"
                        )
                if isinstance(pre_req_ts, (int, float)) and pre_ts < pre_req_ts:
                    raise ReloadStaleError(
                        f"Pre-reload response ts precedes requestTs for {tup}: ts={pre_ts} < requestTs={pre_req_ts}"
                    )
                if isinstance(post_req_ts, (int, float)) and post_ts < post_req_ts:
                    raise ReloadStaleError(
                        f"Post-reload response ts precedes requestTs for {tup}: ts={post_ts} < requestTs={post_req_ts}"
                    )
                if isinstance(pre_req_ts, (int, float)) and isinstance(post_req_ts, (int, float)):
                    if post_req_ts <= pre_req_ts:
                        raise ReloadStaleError(
                            f"Post-reload requestTs predates pre-reload requestTs for {tup}: post_req_ts={post_req_ts} <= pre_req_ts={pre_req_ts}"
                        )
                    if post_req_ts < pre_ts:
                        raise ReloadStaleError(
                            f"Post-reload requestTs predates pre-reload response ts for {tup}: post_req_ts={post_req_ts} < pre_ts={pre_ts}"
                        )
                pre_nav = pre_net.get("navId")
                post_nav = post_net.get("navId")
                if exp.get("requireNavBinding", False):
                    if not isinstance(pre_nav, int) or not isinstance(post_nav, int):
                        raise MissingRequestContextError(f"Missing navId binding on pre/post reload for {tup}")
                    if not pre_net.get("requestId") or not post_net.get("requestId"):
                        raise MissingRequestContextError(f"Missing requestId binding on pre/post reload for {tup}")
                if isinstance(pre_nav, int) and isinstance(post_nav, int) and post_nav <= pre_nav:
                    raise ReloadStaleError(
                        f"Post-reload navId did not advance (stale pre-reload response leaked into reload bucket) for {tup}: post_nav={post_nav} <= pre_nav={pre_nav}"
                    )
                if pre_net.get("requestId") and post_net.get("requestId") and pre_net.get("requestId") == post_net.get("requestId"):
                    raise ReloadStaleError(
                        f"Post-reload reused identical requestId {post_net.get('requestId')!r} for {tup}"
                    )
                post_by_id = _validate_network_batch(post_net, tup, exp)
                # Ensure reload did not drift to another source/revision unless explicitly allowed
                if exp.get("requireSameSourceAcrossReload", True):
                    pre_srcs = {m: net_by_id[m].get("source") for m in METRIC_ORDER}
                    post_srcs = {m: post_by_id[m].get("source") for m in METRIC_ORDER}
                    if pre_srcs != post_srcs:
                        raise SourceMismatchError(
                            f"Source drifted across reload on {tup}: pre={pre_srcs} vs post={post_srcs}"
                        )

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

        expected_map = exp["expected"]
        locale = exp["locale"]
        dom_vals = rec.get("values") or []
        _validate_dom_values(dom_vals, net_by_id, expected_map, locale, tup, label="initial")

        # A3 fix: independently validate valuesAfterReload (NEVER trust refreshedMatch=True alone!)
        if exp.get("requireReload", True):
            reload_vals = rec.get("valuesAfterReload")
            if reload_vals is None:
                if exp.get("requireReloadValues", True):
                    raise ReloadStaleError(f"Missing valuesAfterReload array for {tup} (cannot trust refreshedMatch flag alone)")
            else:
                _validate_dom_values(reload_vals, post_by_id or net_by_id, expected_map, locale, tup, label="afterReload")
                if [str(x).strip() for x in reload_vals] != [str(x).strip() for x in dom_vals]:
                    raise ValueMismatchError(
                        f"DOM values drifted across reload on {tup}: initial={dom_vals!r} vs afterReload={reload_vals!r}"
                    )


def check_response_boundaries(
    rb_doc: dict | None,
    expected_batch_sha: str | None = None,
    min_429_ms: int = 75000,
    expected_forward_keys: int | None = None,
) -> None:
    """Strictly verify real response_boundaries.exercise() output; checks ALL 10 case classifications,
    HTTP statuses, attempt counts, adjacent 429 retry delta, monotonic timestamps, and optional forwarded keys."""
    if not isinstance(rb_doc, dict) or not rb_doc:
        raise ProtocolFixtureError(f"Empty or non-dict response_boundaries output: {rb_doc!r}")
    if rb_doc.get("exit") == 0 and "sender" not in rb_doc:
        raise ProtocolFixtureError("Placeholder exit=0 without real exercise() sender/receiver timeline")
    sender = rb_doc.get("sender")
    receiver = rb_doc.get("receiver")
    if not isinstance(sender, list) or not isinstance(receiver, list) or not sender or not receiver:
        raise ProtocolFixtureError("Missing or empty sender/receiver timeline in response_boundaries result")
    if [list(v[:2]) for v in sender] != [list(r) for r in receiver]:
        raise ProtocolFixtureError("Sender/receiver timeline mismatch in response_boundaries")

    by_case: dict[str, list] = {}
    for ev in sender:
        if not isinstance(ev, (list, tuple)) or len(ev) < 4:
            raise ProtocolFixtureError(f"Malformed sender event in response_boundaries: {ev!r}")
        by_case.setdefault(ev[0], []).append(ev)

    required_cases = {
        "recover", "permanent", "conflict", "business_error",
        "partial", "warning", "warning_proto", "partial_proto", "unkeyed", "exhausted",
    }
    missing = sorted(required_cases - set(by_case.keys()))
    if missing:
        raise ProtocolFixtureError(f"Missing required protocol cases in response_boundaries: {missing}")

    # Blind spot #4: Validate EVERY single case's exact status, action, and attempt count!
    single_case_contracts = {
        "permanent": (400, "permanent"),
        "conflict": (409, "conflict"),
        "business_error": (200, "business_error"),
        "partial": (200, "partial"),
        "warning": (200, "warning"),
        "warning_proto": (200, "warning"),
        "partial_proto": (200, "partial"),
        "unkeyed": (200, "unkeyed"),
    }
    for cname, (exp_status, exp_action) in single_case_contracts.items():
        evs = by_case[cname]
        if len(evs) != 1:
            raise ProtocolFixtureError(f"Case {cname!r} expected exactly 1 attempt (no retry), got {len(evs)}: {evs}")
        if int(evs[0][2]) != exp_status or str(evs[0][3]) != exp_action:
            raise ProtocolFixtureError(
                f"Case {cname!r} contract violation: expected status={exp_status}, action={exp_action!r}, got {evs[0]!r}"
            )

    # Blind spot #5: Adjacent 429 retry delta (t[1] - t[0] >= min_429_ms) and strict timestamp monotonicity!
    rec_events = by_case["recover"]
    if (
        len(rec_events) != 3
        or [int(e[2]) for e in rec_events] != [429, 503, 200]
        or [str(e[3]) for e in rec_events] != ["backoff", "backoff", "unkeyed"]
    ):
        raise ProtocolFixtureError(f"Invalid recover sequence (expected 429/backoff->503/backoff->200/unkeyed): {rec_events}")
    t0, t1, t2 = int(rec_events[0][1]), int(rec_events[1][1]), int(rec_events[2][1])
    if t1 - t0 < min_429_ms:
        raise ProtocolFixtureError(
            f"429 Retry-After adjacent backoff violated: delta={t1 - t0}ms (t0={t0}, t1={t1}) < {min_429_ms}ms"
        )
    if t2 <= t1:
        raise ProtocolFixtureError(f"Non-monotonic recover timestamps after 503: t2={t2} <= t1={t1}")

    exh_events = by_case["exhausted"]
    if len(exh_events) != 7 or any(int(e[2]) != 503 or str(e[3]) != "backoff" for e in exh_events):
        raise ProtocolFixtureError(f"Exhausted retry budget mismatch (expected 1 initial + 6 retries = 7 of 503/backoff): {exh_events}")
    for i in range(1, len(exh_events)):
        if int(exh_events[i][1]) <= int(exh_events[i - 1][1]):
            raise ProtocolFixtureError(
                f"Non-monotonic exhausted retry timestamps at index {i}: {exh_events[i][1]} <= {exh_events[i - 1][1]}"
            )

    if expected_batch_sha is not None and rb_doc.get("batchSha256") != expected_batch_sha:
        raise ProtocolFixtureError(
            f"Stale or wrong batchSha256 in response_boundaries: got {rb_doc.get('batchSha256')!r}, expected {expected_batch_sha!r}"
        )
    if expected_forward_keys is not None:
        fwd = rb_doc.get("forwardedKeys")
        if fwd != expected_forward_keys:
            raise ProtocolFixtureError(
                f"Forwarded key count mismatch in response_boundaries: got {fwd!r}, expected {expected_forward_keys}"
            )


def check_control_metric_healthy(
    before: dict,
    during: dict,
    after: dict,
    expected_value: float,
    expected_metric_id: str | None = None,
    expected_source: str | None = None,
    expected_system_key: str | None = None,
) -> None:
    """Blind spot #6: Verify independent control metric stayed healthy, constant, and bound to
    expected metricId, exact source (e.g. 'session-csat'), and authorized system scope across all 3 phases."""
    for phase, obj in (("before", before), ("during", during), ("after", after)):
        if not isinstance(obj, dict):
            raise ControlMetricError(f"Control metric missing in phase {phase}: {obj!r}")
        if expected_metric_id is not None and obj.get("metricId") != expected_metric_id:
            raise ControlMetricError(
                f"Control metric ID mismatch in phase {phase}: got {obj.get('metricId')!r}, expected {expected_metric_id!r}"
            )
        st = obj.get("status")
        if st != "FRESH":
            raise ControlMetricError(
                f"Control metric degraded in phase {phase}: status={st!r}, source={obj.get('source')!r}"
            )
        src = obj.get("source")
        if expected_source is not None and src != expected_source:
            raise ControlMetricError(
                f"Control metric source mismatch in phase {phase}: got {src!r}, expected {expected_source!r}"
            )
        if expected_system_key is not None:
            sys_val = obj.get("systemKey")
            applied = obj.get("appliedSystems")
            if sys_val is None and applied is None:
                raise ControlMetricError(f"Control metric missing system scope in phase {phase}: {obj!r}")
            if sys_val is not None and sys_val != expected_system_key:
                raise ControlMetricError(
                    f"Control metric systemKey mismatch in phase {phase}: got {sys_val!r}, expected {expected_system_key!r}"
                )
            if applied is not None and list(applied) != [expected_system_key]:
                raise ControlMetricError(
                    f"Control metric appliedSystems mismatch in phase {phase}: got {applied!r}, expected {[expected_system_key]!r}"
                )
        val = (obj.get("rangeSummary") or {}).get("value")
        if val is None and obj.get("points"):
            val = obj["points"][-1].get("value")
        if val is None or abs(float(val) - float(expected_value)) > 1e-6:
            raise ControlMetricError(
                f"Control metric drifted in phase {phase}: got {val!r}, expected {expected_value}"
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


def check_prometheus_recovery(
    before_prom: dict,
    after_prom: dict,
    expected_value: float,
    restart_boundary_ts: float,
    expected_labels: dict[str, str] | None = None,
) -> None:
    """Blind spot #7: Strictly require BOTH rawSampleTimestamp AND sampleTimestamp AND restart_boundary_ts,
    plus real labels and numeric values (never skip missing rawSampleTimestamp!)."""
    if not isinstance(restart_boundary_ts, (int, float)):
        raise PromStaleSampleError(f"Missing numeric restart_boundary_ts for Prometheus recovery check: {restart_boundary_ts!r}")
    check_prometheus_business(before_prom, expected_value=expected_value)
    check_prometheus_business(after_prom, expected_value=expected_value)
    for field_name in ("sampleTimestamp", "rawSampleTimestamp"):
        t_before = before_prom.get(field_name)
        t_after = after_prom.get(field_name)
        if not isinstance(t_before, (int, float)) or not isinstance(t_after, (int, float)):
            raise PromStaleSampleError(f"Missing required {field_name} for Prometheus recovery check: before={t_before!r}, after={t_after!r}")
        if t_after <= t_before:
            raise PromStaleSampleError(
                f"Stale Prometheus TSDB {field_name} reused across restart: after={t_after} <= before={t_before}"
            )
        if t_after <= restart_boundary_ts:
            raise PromStaleSampleError(
                f"Prometheus {field_name} ({t_after}) is not strictly newer than restart boundary ({restart_boundary_ts})"
            )
    if expected_labels:
        for phase, prom_obj in (("before", before_prom), ("after", after_prom)):
            lbls = prom_obj.get("businessLabels")
            if not isinstance(lbls, dict):
                raise PromStaleSampleError(f"Missing businessLabels in Prometheus {phase} sample")
            for k, v in expected_labels.items():
                if lbls.get(k) != v:
                    raise PromStaleSampleError(
                        f"Prometheus label {k!r} mismatch in {phase}: got {lbls.get(k)!r}, expected {v!r}"
                    )


def check_rejection_endpoint_acl(record: dict) -> None:
    """Verify real /api/v1/admin/metric-rejections endpoint with authorized 200 control before revocation."""
    path = str(record.get("endpoint") or "")
    if path != "/api/v1/admin/metric-rejections":
        raise RejectionEndpointError(f"Invalid rejection ledger endpoint {path!r} (expected '/api/v1/admin/metric-rejections')")
    if record.get("authorizedControlHttp") != 200:
        raise RejectionEndpointError(
            f"Rejection ledger missing HTTP 200 authorized positive control: got {record.get('authorizedControlHttp')!r}"
        )
    if record.get("revokedDomainHttp") != 403:
        raise RejectionEndpointError(
            f"Rejection ledger revoked-domain expected HTTP 403 (not 404): got {record.get('revokedDomainHttp')!r}"
        )


def check_target_field_budget(record: dict) -> None:
    """Blind spot #8: Independently compute UTF-8 byte length on the actual target field, enforce maxBytes,
    distinguish retain/truncate/reject policies, and require explicit boolean restrictedSentinelLeaked=False."""
    if not isinstance(record, dict) or not record.get("targetFieldName") or "observedTargetValue" not in record:
        raise TargetFieldBudgetError(f"Budget check missing targetFieldName/observedTargetValue (side-field check insufficient): {record!r}")
    if "restrictedSentinelLeaked" not in record or not isinstance(record.get("restrictedSentinelLeaked"), bool):
        raise TargetFieldBudgetError(f"Budget check missing explicit boolean restrictedSentinelLeaked on {record.get('targetFieldName')!r}")
    if record["restrictedSentinelLeaked"] is True:
        raise TargetFieldBudgetError(f"Restricted sentinel leaked in {record.get('targetFieldName')!r}")
    if record.get("valueSource") == "input_echo":
        raise TargetFieldBudgetError(
            f"Target field {record.get('targetFieldName')!r} used input_echo instead of actual storage readback"
        )
    if record.get("persistedCountHardcoded") is True:
        raise TargetFieldBudgetError(
            f"Target field {record.get('targetFieldName')!r} hardcoded persistedCount instead of querying storage"
        )
    max_bytes = record.get("maxBytes")
    if not isinstance(max_bytes, int) or max_bytes <= 0:
        raise TargetFieldBudgetError(f"Budget check missing positive integer maxBytes on {record.get('targetFieldName')!r}")
    policy = record.get("policy")
    if policy not in ("retain", "truncate", "reject"):
        raise TargetFieldBudgetError(f"Budget check missing valid policy ('retain'|'truncate'|'reject') on {record.get('targetFieldName')!r}: {policy!r}")
    val = record.get("observedTargetValue")
    if policy == "reject":
        if val is not None or record.get("persistedCount", 0) != 0:
            raise TargetFieldBudgetError(
                f"Rejected field {record.get('targetFieldName')!r} must have observedTargetValue=None and persistedCount=0: {record!r}"
            )
        return
    if not isinstance(val, str) or not val:
        raise TargetFieldBudgetError(f"Expected non-empty target field {record.get('targetFieldName')!r} for policy={policy!r}, got {val!r}")
    if "\ufffd" in val:
        raise TargetFieldBudgetError(f"Corrupt UTF-8 U+FFFD found in target field {record.get('targetFieldName')!r}")
    actual_bytes = len(val.encode("utf-8"))
    if actual_bytes > max_bytes:
        raise TargetFieldBudgetError(
            f"Target field {record.get('targetFieldName')!r} exceeded UTF-8 byte budget: {actual_bytes}B > maxBytes={max_bytes}B"
        )
    if policy == "truncate":
        in_bytes = record.get("inputBytes")
        if not isinstance(in_bytes, int) or in_bytes <= max_bytes:
            raise TargetFieldBudgetError(
                f"Truncate policy requires inputBytes > maxBytes on {record.get('targetFieldName')!r}: inputBytes={in_bytes!r}, maxBytes={max_bytes}"
            )
    if "expectedValue" in record and record["expectedValue"] is not None and val != record["expectedValue"]:
        raise TargetFieldBudgetError(
            f"Target field {record.get('targetFieldName')!r} value mismatch: actual len={actual_bytes}B != expected"
        )


def check_w8_nonempty_rollback(w8_rec: dict) -> None:
    """Blind spot #9: Verify W8 rollback baseline has >=4 non-empty traces and distinct faithful
    projections for UNSET, WAITING_USER, ERROR, OK (rejects all-4-mapped-to-OK or conflating UNSET/WAITING_USER with OK)."""
    if not isinstance(w8_rec, dict) or w8_rec.get("obsTraceCount", 0) < 4:
        raise RollbackEvidenceError(f"W8 baseline must contain >=4 non-empty traces (got {w8_rec!r})")
    states = w8_rec.get("stateMapping") or {}
    for req_st in ("UNSET", "WAITING_USER", "ERROR", "OK"):
        if req_st not in states or not str(states[req_st]).strip():
            raise RollbackEvidenceError(f"W8 baseline missing explicit state mapping for {req_st}: {states!r}")
    ok_like = {"OK", "SUCCESS", "NORMAL", "正常", "成功"}
    err_like = {"ERROR", "FAILED", "FAILURE", "错误", "失败"}
    if str(states["OK"]).strip().upper() not in ok_like and str(states["OK"]).strip() not in ok_like:
        raise RollbackEvidenceError(f"W8 OK state must map to OK/normal, got {states['OK']!r}")
    if str(states["ERROR"]).strip().upper() not in err_like and str(states["ERROR"]).strip() not in err_like:
        raise RollbackEvidenceError(f"W8 ERROR state must map to ERROR/failed (not OK), got {states['ERROR']!r}")
    for non_ok in ("UNSET", "WAITING_USER"):
        mapped = str(states[non_ok]).strip()
        if mapped.upper() in ok_like or mapped in ok_like:
            raise RollbackEvidenceError(
                f"W8 {non_ok} state illegally collapsed to OK/normal ({mapped!r}): {states!r}"
            )
    if len({str(states[k]).strip().upper() for k in ("UNSET", "WAITING_USER", "ERROR", "OK")}) < 3:
        raise RollbackEvidenceError(f"W8 state mappings collapsed too many distinct states: {states!r}")
    traces = w8_rec.get("traces")
    if traces is not None:
        if not isinstance(traces, list) or len(traces) < 4:
            raise RollbackEvidenceError(f"W8 traces list must have >=4 entries: {traces!r}")
        seen_raw = set()
        for t in traces:
            if not t.get("traceId") or not t.get("rawStatus") or not t.get("projectedStatus"):
                raise RollbackEvidenceError(f"Malformed W8 trace row: {t!r}")
            seen_raw.add(t["rawStatus"])
            if t["rawStatus"] in states and str(t["projectedStatus"]).strip() != str(states[t["rawStatus"]]).strip():
                raise RollbackEvidenceError(f"W8 trace {t['traceId']} projectedStatus disagrees with stateMapping: {t!r}")
        if not {"UNSET", "WAITING_USER", "ERROR", "OK"}.issubset(seen_raw):
            raise RollbackEvidenceError(f"W8 traces missing required raw states: {seen_raw}")


def check_fact_content_digest(before_digest: str | None, after_digest: str | None) -> None:
    """Require key-sorted SHA-256 content digest equality (rejects row-count-only comparison)."""
    if not before_digest or not after_digest:
        raise RollbackEvidenceError("Missing key-sorted fact content digest (count-only comparison is rejected)")
    if not (re.fullmatch(r"[0-9a-f]{64}", before_digest) and re.fullmatch(r"[0-9a-f]{64}", after_digest)):
        raise RollbackEvidenceError(f"Invalid SHA-256 fact content digest: before={before_digest!r}, after={after_digest!r}")
    if before_digest != after_digest:
        raise RollbackEvidenceError(f"Fact content digest drifted across rollback/restore: {before_digest} != {after_digest}")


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


# ============================================================================
# M1.4-R3 Work Package A upgrades (A1 / A4 / A5 / A6)
# ============================================================================

def _crc32c(data: bytes) -> int:
    poly = 0x82F63B78
    crc = 0xFFFFFFFF
    for b in data:
        crc ^= b
        for _ in range(8):
            crc = (crc >> 1) ^ poly if (crc & 1) else (crc >> 1)
    return crc ^ 0xFFFFFFFF


def _snappy_decompress(src: bytes) -> bytes:
    i, n = 0, len(src)
    ulen, shift = 0, 0
    while True:
        b = src[i]
        i += 1
        ulen |= (b & 0x7F) << shift
        if not (b & 0x80):
            break
        shift += 7
    out = bytearray()
    while i < n:
        tag = src[i]
        i += 1
        t = tag & 0x03
        if t == 0:
            ln = tag >> 2
            if ln < 60:
                ln += 1
            else:
                extra = ln - 59
                ln = int.from_bytes(src[i:i + extra], "little") + 1
                i += extra
            out.extend(src[i:i + ln])
            i += ln
        else:
            if t == 1:
                ln = ((tag >> 2) & 0x07) + 4
                off = ((tag & 0xE0) << 3) | src[i]
                i += 1
            elif t == 2:
                ln = (tag >> 2) + 1
                off = int.from_bytes(src[i:i + 2], "little")
                i += 2
            else:
                ln = (tag >> 2) + 1
                off = int.from_bytes(src[i:i + 4], "little")
                i += 4
            for _ in range(ln):
                out.append(out[-off])
    if len(out) != ulen:
        raise PromStaleSampleError(f"WAL snappy uncompressed length mismatch: {len(out)} != {ulen}")
    return bytes(out)


def _uvarint(buf: bytes, pos: int) -> tuple[int, int]:
    v, s = 0, 0
    while True:
        b = buf[pos]
        pos += 1
        v |= (b & 0x7F) << s
        if not (b & 0x80):
            return v, pos
        s += 7


def _varint(buf: bytes, pos: int) -> tuple[int, int]:
    u, pos = _uvarint(buf, pos)
    return (u >> 1) ^ -(u & 1), pos


def parse_prometheus_wal_dir(wal_dir: Path) -> dict:
    """Read-only pure-Python Prometheus TSDB WAL v2 decoder with CRC32C and Snappy verification."""
    series: dict[str, dict[str, str]] = {}
    samples: list[dict] = []
    files: dict[str, dict] = {}
    for seg in sorted(Path(wal_dir).iterdir()):
        if not seg.is_file() or not seg.name.isdigit():
            continue
        raw = seg.read_bytes()
        pos, n, rec_count = 0, len(raw), 0
        frag = bytearray()
        while pos < n:
            if pos % 32768 + 7 > 32768:
                pos = ((pos // 32768) + 1) * 32768
                continue
            rtype_byte = raw[pos]
            if rtype_byte == 0:
                pos = ((pos // 32768) + 1) * 32768
                continue
            compressed = bool(rtype_byte & 0x08)
            ftype = rtype_byte & 0x07
            length = struct.unpack(">H", raw[pos + 1:pos + 3])[0]
            crc = struct.unpack(">I", raw[pos + 3:pos + 7])[0]
            payload = raw[pos + 7:pos + 7 + length]
            pos += 7 + length
            if _crc32c(payload) != crc:
                raise PromStaleSampleError(f"WAL CRC32C mismatch in segment {seg.name}")
            if ftype == 1:
                rec = _snappy_decompress(payload) if compressed else payload
                rec_count += 1
            elif ftype == 2:
                frag = bytearray(payload)
                continue
            elif ftype == 3:
                frag.extend(payload)
                continue
            elif ftype == 4:
                frag.extend(payload)
                rec = _snappy_decompress(bytes(frag)) if compressed else bytes(frag)
                frag.clear()
                rec_count += 1
            else:
                raise PromStaleSampleError(f"Unknown WAL fragment type {ftype} in {seg.name}")
            kind = rec[0]
            p = 1
            if kind == 1:
                while p < len(rec):
                    ref = struct.unpack(">Q", rec[p:p + 8])[0]
                    p += 8
                    lcnt, p = _uvarint(rec, p)
                    lbls = {}
                    for _ in range(lcnt):
                        kl, p = _uvarint(rec, p)
                        k = rec[p:p + kl].decode("utf-8")
                        p += kl
                        vl, p = _uvarint(rec, p)
                        v = rec[p:p + vl].decode("utf-8")
                        p += vl
                        lbls[k] = v
                    series[str(ref)] = lbls
            elif kind == 2:
                if p + 16 <= len(rec):
                    base_ref = struct.unpack(">Q", rec[p:p + 8])[0]
                    p += 8
                    base_ts = struct.unpack(">q", rec[p:p + 8])[0]
                    p += 8
                    while p < len(rec):
                        dref, p = _varint(rec, p)
                        dts, p = _varint(rec, p)
                        val = struct.unpack(">d", rec[p:p + 8])[0]
                        p += 8
                        samples.append({"segment": seg.name, "ref": base_ref + dref, "timeMs": base_ts + dts, "value": val})
        files[seg.name] = {"bytes": len(raw), "sha256": hashlib.sha256(raw).hexdigest(), "records": rec_count}
    return {"files": files, "series": series, "samples": samples}


def _extract_wal_series_samples(wal_parsed: dict, metric_name: str, required_labels: dict[str, str]) -> list[dict]:
    matched_refs = set()
    for ref_str, lbls in (wal_parsed.get("series") or {}).items():
        if lbls.get("__name__") != metric_name:
            continue
        if all(lbls.get(k) == v for k, v in required_labels.items()):
            matched_refs.add(int(ref_str))
    return [s for s in (wal_parsed.get("samples") or []) if int(s["ref"]) in matched_refs]


def check_prometheus_first_scrape(
    raw_samples: list[dict],
    rule_samples: list[dict],
    expected_value: float,
    expected_labels: dict[str, str],
    min_consecutive_raw: int = 2,
    window_bounds_ms: tuple[int, int] | None = None,
    min_raw_scrape_gap_ms: int = 10000,
    expected_raw_metric_name: str = "workbuddy_committed_window",
    expected_rule_metric_name: str = "workbuddy:metric:window_value",
) -> dict:
    """A4 + Review #17 fix: Verify P001 first-scrape consecutive raw [20, 20] and matching rule [20]:
    - Distinguishes raw (__name__==workbuddy_committed_window) vs rule (__name__==workbuddy:metric:window_value)
      so passing the same raw matrix for both raw & rule is rejected.
    - Enforces >=min_raw_scrape_gap_ms (default 10s for 15s scrape cadence) between consecutive raw scrapes
      so two 1-second-apart synthetic matrix rows cannot pose as two independent scrapes.
    - Enforces identical identifying labels between raw and rule and rule timestamp >= first raw timestamp."""
    if not raw_samples or len(raw_samples) < min_consecutive_raw:
        raise PromStaleSampleError(
            f"First-scrape raw sample count insufficient: got {len(raw_samples or [])}, need >= {min_consecutive_raw}"
        )
    if not rule_samples:
        raise PromStaleSampleError("First-scrape rule samples missing")
    if not isinstance(expected_labels, dict) or not expected_labels:
        raise PromStaleSampleError("First-scrape expected_labels must be a non-empty dict")
    raw_ts_list = []
    rule_ts_list = []
    raw_id_labels = set()
    rule_id_labels = set()
    for kind, slist, exp_name in (
        ("raw", raw_samples, expected_raw_metric_name),
        ("rule", rule_samples, expected_rule_metric_name),
    ):
        prev_ts = None
        for s in slist:
            ts = s.get("timeMs")
            val = s.get("value")
            lbls = s.get("labels")
            if not isinstance(ts, (int, float)):
                raise PromStaleSampleError(f"Missing real sample timeMs in {kind} sample: {s!r}")
            if s.get("timestampSource") == "instant_query_time":
                raise PromStaleSampleError(f"Instant query evaluation time cannot substitute for real {kind} sample timestamp: {s!r}")
            if s.get("syntheticFill") is True:
                raise PromStaleSampleError(f"Synthetic missing-point fill forbidden in {kind} sample: {s!r}")
            if not isinstance(lbls, dict) or not lbls:
                raise PromStaleSampleError(f"Missing required labels dict on {kind} sample (unlabeled samples rejected): {s!r}")
            if lbls.get("__name__") != exp_name:
                raise PromStaleSampleError(
                    f"First-scrape {kind} series __name__ mismatch: got {lbls.get('__name__')!r}, expected {exp_name!r} (same raw cannot spoof rule)"
                )
            for lk, lv in expected_labels.items():
                if lbls.get(lk) != lv:
                    raise PromStaleSampleError(f"{kind} label {lk!r} mismatch: got {lbls.get(lk)!r}, expected {lv!r}")
            id_tuple = tuple(sorted((k, v) for k, v in lbls.items() if k != "__name__"))
            (raw_id_labels if kind == "raw" else rule_id_labels).add(id_tuple)
            if prev_ts is not None:
                if ts <= prev_ts:
                    raise PromStaleSampleError(f"Non-increasing {kind} sample timestamps: {ts} <= {prev_ts}")
                if kind == "raw" and (ts - prev_ts) < min_raw_scrape_gap_ms:
                    raise PromStaleSampleError(
                        f"Consecutive raw scrapes too close ({ts - prev_ts}ms < {min_raw_scrape_gap_ms}ms): cannot substitute 1s matrix rows for two 15s scrapes"
                    )
            prev_ts = ts
            if window_bounds_ms is not None and not (window_bounds_ms[0] <= ts <= window_bounds_ms[1]):
                raise PromStaleSampleError(f"{kind} sample timeMs {ts} outside expected window {window_bounds_ms}")
            if val is None or abs(float(val) - float(expected_value)) > 1e-6:
                raise ValueMismatchError(
                    f"First-scrape {kind} sample value mismatch: expected {expected_value}, got {val!r} (firstDiff)"
                )
            (raw_ts_list if kind == "raw" else rule_ts_list).append(ts)
    if not (raw_id_labels & rule_id_labels):
        raise PromStaleSampleError(f"First-scrape raw and rule identifying labels do not match: raw={raw_id_labels} vs rule={rule_id_labels}")
    if min(rule_ts_list) < min(raw_ts_list):
        raise PromStaleSampleError(
            f"First-scrape rule sample ({min(rule_ts_list)}) precedes first raw sample ({min(raw_ts_list)})"
        )
    return {"rawCount": len(raw_samples), "ruleCount": len(rule_samples), "value": expected_value, "firstRawMs": min(raw_ts_list), "firstRuleMs": min(rule_ts_list)}


def check_prometheus_phase_timeline(
    phases: list[dict],
    expected_increments: list[float],
    prom_start_ms: int,
    trusted_zero_baseline: dict | None = None,
    scrape_boundary_ms: int | None = None,
    expected_offsets_sec: list[float] | None = None,
    min_phase_gap_ms: int = 5000,
    max_offset_jitter_sec: float = 3.0,
) -> dict:
    """A4 + Review #17 fix: Verify P006 0/7/14s injection phases relative to real scrape_boundary_ms,
    REQUIRED trusted_zero_baseline (rejecting None), strictly separated phase timestamps, non-zero first scrape (2),
    and no missing-point fill-with-1."""
    if not isinstance(phases, list) or len(phases) != len(expected_increments):
        raise PromStaleSampleError(f"Phase count mismatch: got {len(phases or [])}, expected {len(expected_increments)}")
    if not isinstance(scrape_boundary_ms, (int, float)) or scrape_boundary_ms < prom_start_ms:
        raise PromStaleSampleError(
            f"Missing or invalid real scrape_boundary_ms ({scrape_boundary_ms!r}) relative to prom_start_ms ({prom_start_ms})"
        )
    if not isinstance(trusted_zero_baseline, dict):
        raise PromStaleSampleError(f"Missing required trusted_zero_baseline (None rejected): {trusted_zero_baseline!r}")
    if trusted_zero_baseline.get("rawValue") != 0.0 or trusted_zero_baseline.get("isMissingPoint") is True:
        raise PromStaleSampleError(f"Invalid trusted zero baseline: {trusted_zero_baseline!r}")
    exp_offsets = expected_offsets_sec if expected_offsets_sec is not None else [0.0, 7.0, 14.0]
    if len(exp_offsets) != len(expected_increments):
        raise PromStaleSampleError(f"expected_offsets_sec length mismatch: {len(exp_offsets)} != {len(expected_increments)}")
    prev_inj = None
    for idx, (ph, exp_inc, exp_off) in enumerate(zip(phases, expected_increments, exp_offsets)):
        inj_ms = ph.get("injectedAtMs")
        if not isinstance(inj_ms, (int, float)) or inj_ms <= prom_start_ms:
            raise PromStaleSampleError(
                f"Phase {idx} increment injected before Prometheus started (injectedAtMs={inj_ms!r} <= prom_start_ms={prom_start_ms}); query-offset-only is rejected"
            )
        if prev_inj is not None:
            if inj_ms <= prev_inj:
                raise PromStaleSampleError(
                    f"Phase {idx} injectedAtMs not strictly increasing (same-ms/out-of-order rejected): {inj_ms} <= {prev_inj}"
                )
            if (inj_ms - prev_inj) < min_phase_gap_ms:
                raise PromStaleSampleError(
                    f"Phase {idx} separation too small ({inj_ms - prev_inj}ms < {min_phase_gap_ms}ms): not distinct 0/7/14s phases"
                )
        prev_inj = inj_ms
        actual_off_sec = (inj_ms - scrape_boundary_ms) / 1000.0
        if abs(actual_off_sec - float(exp_off)) > max_offset_jitter_sec:
            raise PromStaleSampleError(
                f"Phase {idx} offset relative to scrape_boundary_ms out of tolerance: actual={actual_off_sec:.2f}s vs target={exp_off}s"
            )
        if ph.get("missingPointFilledWithOne") is True or ph.get("committedPointsSynthesized") is True:
            raise PromStaleSampleError(f"Phase {idx} illegally filled missing point with 1: {ph!r}")
        if ph.get("timestampSource") == "instant_query_time":
            raise PromStaleSampleError(f"Phase {idx} used instant query time instead of actual sample timestamp")
        if abs(float(ph.get("increment", -1)) - float(exp_inc)) > 1e-6:
            raise ValueMismatchError(f"Phase {idx} increment mismatch: expected {exp_inc}, got {ph.get('increment')!r}")
    first_raw = phases[0].get("observedFirstRawValue")
    if first_raw is None or abs(float(first_raw) - float(expected_increments[0])) > 1e-6:
        raise ValueMismatchError(
            f"First-scrape non-zero increment mismatch: expected {expected_increments[0]}, got {first_raw!r}"
        )
    return {"checkedPhases": len(phases), "scrapeBoundaryMs": scrape_boundary_ms, "trustedZeroVerified": True}


def check_prometheus_wal_recovery(
    wal_parsed: dict,
    metric_id: str,
    system_key: str,
    expected_value: float,
    restart_boundary_ms: float,
    extra_labels: dict[str, str] | None = None,
    window: str = "5m",
    statistic: str = "value",
    skipped_scrape_slots_ms: list[int] | None = None,
    min_slot_gap_ms: int = 10000,
) -> dict:
    """A4 + Review #17 fix:
    - REQUIRES skipped_scrape_slots_ms with >=2 DISTINCT planned slots separated by >=min_slot_gap_ms
      strictly between preRawMaxMs and restart_boundary_ms (rejects None and duplicate [t, t]!).
    - Pairs pre-restart raw, pre-restart rule, post-restart raw, and post-restart rule on ONE SINGLE
      identical identifying label set (all labels except __name__, e.g. same instance/job/window/statistic),
      immediately rejecting post-restart raw from A mixed with post-restart rule from B!"""
    if not isinstance(skipped_scrape_slots_ms, list) or len(skipped_scrape_slots_ms) < 2:
        raise PromStaleSampleError(
            f"Missing required >=2 planned skipped_scrape_slots_ms (None or <2 rejected): {skipped_scrape_slots_ms!r}"
        )
    req_labels = {"metric_id": metric_id, "system_key": system_key, "window": window, "statistic": statistic, **(extra_labels or {})}
    raw_samples = _extract_wal_series_samples(wal_parsed, "workbuddy_committed_window", req_labels)
    rule_samples = _extract_wal_series_samples(wal_parsed, "workbuddy:metric:window_value", req_labels)
    if not raw_samples:
        raise PromStaleSampleError(f"No raw workbuddy_committed_window samples in WAL matching exact labels {req_labels}")
    if not rule_samples:
        raise PromStaleSampleError(f"No rule workbuddy:metric:window_value samples in WAL matching exact labels {req_labels}")

    series_map = wal_parsed.get("series") or {}

    def _lbl_key(sample: dict) -> tuple[tuple[str, str], ...]:
        lbls = series_map.get(str(sample["ref"])) or {}
        return tuple(sorted((k, v) for k, v in lbls.items() if k != "__name__"))

    raw_by_lbl: dict[tuple, list[dict]] = {}
    rule_by_lbl: dict[tuple, list[dict]] = {}
    for s in raw_samples:
        raw_by_lbl.setdefault(_lbl_key(s), []).append(s)
    for s in rule_samples:
        rule_by_lbl.setdefault(_lbl_key(s), []).append(s)

    common_lbls = sorted(set(raw_by_lbl.keys()) & set(rule_by_lbl.keys()))
    if not common_lbls:
        raise PromStaleSampleError(f"Raw and rule WAL series share no identical label set for {req_labels}")

    best_match = None
    last_reason = ""
    for lk in common_lbls:
        r_pre = [s for s in raw_by_lbl[lk] if s["timeMs"] < restart_boundary_ms]
        r_post = [s for s in raw_by_lbl[lk] if s["timeMs"] > restart_boundary_ms]
        u_pre = [s for s in rule_by_lbl[lk] if s["timeMs"] < restart_boundary_ms]
        u_post = [s for s in rule_by_lbl[lk] if s["timeMs"] > restart_boundary_ms]
        if not r_pre or not u_pre:
            last_reason = f"Missing pre-restart WAL samples for identical label set {dict(lk)}"
            continue
        if not r_post:
            last_reason = f"No post-restart raw sample in WAL for label set {dict(lk)}: latest raw timeMs={max(s['timeMs'] for s in raw_by_lbl[lk])} <= restart_boundary_ms={restart_boundary_ms}"
            continue
        if not u_post:
            last_reason = f"No post-restart rule sample in WAL for SAME label set {dict(lk)} (cross-source raw/rule mixing rejected)"
            continue
        newest_raw = max(r_post, key=lambda s: s["timeMs"])
        newest_rule = max(u_post, key=lambda s: s["timeMs"])
        if abs(float(newest_raw["value"]) - float(expected_value)) > 1e-6:
            raise ValueMismatchError(f"Post-restart WAL raw value mismatch: {newest_raw['value']} != {expected_value}")
        if abs(float(newest_rule["value"]) - float(expected_value)) > 1e-6:
            raise ValueMismatchError(f"Post-restart WAL rule value mismatch: {newest_rule['value']} != {expected_value}")
        if newest_rule["timeMs"] < newest_raw["timeMs"]:
            last_reason = f"Post-restart rule sample ({newest_rule['timeMs']}) predates post-restart raw sample ({newest_raw['timeMs']})"
            continue
        pre_raw_max = max(s["timeMs"] for s in r_pre)
        valid_slots = sorted({int(t) for t in skipped_scrape_slots_ms if pre_raw_max < int(t) < restart_boundary_ms})
        if len(valid_slots) < 2:
            raise PromStaleSampleError(
                f"Expected >=2 DISTINCT planned skipped scrape slots strictly between preRawMaxMs ({pre_raw_max}) and restart_boundary_ms ({restart_boundary_ms}), got {skipped_scrape_slots_ms!r}"
            )
        if (valid_slots[-1] - valid_slots[0]) < min_slot_gap_ms:
            raise PromStaleSampleError(
                f"Skipped scrape slots not separated by >=15s cadence ({valid_slots[-1] - valid_slots[0]}ms < {min_slot_gap_ms}ms): {valid_slots}"
            )
        # Ensure NO actual raw sample landed on any skipped slot (within 2s)
        for sl in valid_slots:
            if any(abs(s["timeMs"] - sl) < 2000 for s in raw_by_lbl[lk]):
                raise PromStaleSampleError(f"Skipped scrape slot {sl} actually has a raw WAL sample present!")
        best_match = {
            "preRawMaxMs": pre_raw_max,
            "postRawMaxMs": newest_raw["timeMs"],
            "preRuleMaxMs": max(s["timeMs"] for s in u_pre),
            "postRuleMaxMs": newest_rule["timeMs"],
            "skippedSlotsVerified": valid_slots,
            "window": window,
            "statistic": statistic,
            "matchedLabels": dict(lk),
        }
        break
    if best_match is None:
        raise PromStaleSampleError(last_reason or f"WAL recovery failed for {req_labels}")
    return best_match


def load_catalog_canonical_names(catalog_yaml_path: Path) -> dict[str, str]:
    """A5: Load authoritative metric_id -> canonical_name mappings directly from metric-catalog-v1.yaml."""
    text = Path(catalog_yaml_path).read_text(encoding="utf-8")
    mapping: dict[str, str] = {}
    cur_id = None
    for line in text.splitlines():
        m_id = re.match(r'^\s*-\s+id:\s*"([^"]+)"\s*$', line)
        if m_id:
            cur_id = m_id.group(1)
            continue
        if cur_id is not None:
            m_cn = re.match(r'^\s*canonical_name:\s*"([^"]+)"\s*$', line)
            if m_cn:
                mapping[cur_id] = m_cn.group(1)
                cur_id = None
    if not mapping:
        raise CheckerError(f"Failed to load any canonical_name entries from {catalog_yaml_path}")
    return mapping


def check_redis_pollution_plan(
    catalog_yaml_path: Path,
    catalog_version: str,
    metric_id: str,
    driver_canonical_name: str,
    actual_key: str,
    from_epoch_ms: int,
    to_epoch_ms: int,
    window: str,
    system_key: str | None,
    granted_system_keys: list[str] | None,
    namespace: str,
    readback_before: str | None,
    readback_after: str | None,
    expected_poison_value: float,
    formal_value: float,
    expected_formal_value: float,
    java_witness_key: str | None = None,
    tags: dict[str, str] | None = None,
) -> dict:
    """A5: Independently validate canonical_name against catalog YAML, recompute SHA-256 Redis key
    (forbidding self-comparison), verify granted_system_keys scope, decode BOTH before/after Redis JSON
    payloads (e.g. 777 and 0), and verify formal query value stayed unpolluted."""
    catalog_map = load_catalog_canonical_names(catalog_yaml_path)
    if metric_id not in catalog_map:
        raise CacheKeyMismatchError(f"Metric {metric_id!r} not found in catalog {catalog_yaml_path}")
    catalog_canonical = catalog_map[metric_id]
    if driver_canonical_name != catalog_canonical:
        raise CacheKeyMismatchError(
            f"Canonical name mismatch for {metric_id}: driver used {driver_canonical_name!r}, catalog defines {catalog_canonical!r}"
        )
    expected_key = compute_real_metric_cache_key(
        catalog_version=catalog_version,
        metric_id=metric_id,
        canonical_name=catalog_canonical,
        from_epoch_ms=from_epoch_ms,
        to_epoch_ms=to_epoch_ms,
        window=window,
        system_key=system_key,
        granted_system_keys=granted_system_keys,
        tags=tags,
        namespace=namespace,
    )
    check_redis_cache_key_binding(actual_key, expected_key)
    if not java_witness_key:
        raise CacheKeyMismatchError(f"Missing target Java witness for {metric_id}")
    check_redis_cache_key_binding(java_witness_key, expected_key)
    if granted_system_keys != [system_key]:
        raise CacheKeyMismatchError(f"Missing granted_system_keys authorization scope for {metric_id}")

    for phase, raw_payload in (("before", readback_before), ("after", readback_after)):
        if not isinstance(raw_payload, str) or not raw_payload.strip():
            raise CacheKeyMismatchError(f"Missing Redis readback payload ({phase}) for {metric_id} (substring grep alone is rejected)")
        try:
            decoded = json.loads(raw_payload)
        except Exception as ex:
            raise CacheKeyMismatchError(f"Undecodable Redis readback JSON ({phase}) for {metric_id}: {ex}") from ex
        if not isinstance(decoded, dict) or decoded.get("metricId") != metric_id:
            raise CacheKeyMismatchError(f"Decoded Redis payload ({phase}) metricId mismatch for {metric_id}: {decoded!r}")
        points = decoded.get("points")
        if (decoded.get("canonicalName") != catalog_canonical or decoded.get("window") != window
                or decoded.get("status") != "FRESH" or not decoded.get("sourceUpdatedAt")
                or not isinstance(points, list) or len(points) != 1 or not isinstance(points[0], dict)
                or not _iso_equal(points[0].get("timestamp"),
                                  _dt.datetime.fromtimestamp(to_epoch_ms/1000, _dt.timezone.utc).isoformat())
                or points[0].get("systemKey") != system_key or points[0].get("tags") != (tags or {})):
            raise CacheKeyMismatchError(f"Invalid target cache object ({phase}) for {metric_id}")
        obs_val = points[0].get("value")
        if type(obs_val) not in (int, float) or obs_val != expected_poison_value:
            raise CacheKeyMismatchError(
                f"Decoded Redis poison value mismatch ({phase}) for {metric_id}: expected {expected_poison_value}, got {obs_val!r}"
            )

    if readback_before != readback_after:
        raise CacheKeyMismatchError(f"Redis readback changed for {metric_id}")
    if type(formal_value) not in (int, float) or formal_value != expected_formal_value:
        raise ValueMismatchError(
            f"Formal query value polluted for {metric_id}: expected {expected_formal_value}, got {formal_value!r}"
        )
    return {
        "metricId": metric_id,
        "canonicalName": catalog_canonical,
        "expectedKey": expected_key,
        "poisonValue": expected_poison_value,
        "formalValue": formal_value,
    }


def check_logical_key_mapping(
    expected_logical_keys: list[str],
    observed_mappings: list[dict],
    expected_total: int | None = None,
) -> dict:
    """A6: Verify exact 1-to-1 logical key set mapping (rejects wrong-key same-total!)."""
    exp_set = set(expected_logical_keys)
    if len(exp_set) != len(expected_logical_keys):
        raise DuplicateKeyError("Duplicate keys in expected_logical_keys")
    if expected_total is not None and len(exp_set) != expected_total:
        raise ValueMismatchError(f"Expected total {expected_total} != unique expected keys {len(exp_set)}")
    obs_set = set()
    for row in observed_mappings or []:
        lk = row.get("logicalKey")
        if not lk:
            raise CheckerError(f"Missing logicalKey in observed mapping row: {row!r}")
        if lk in obs_set:
            raise DuplicateKeyError(f"Duplicate observed logicalKey: {lk!r}")
        if not row.get("transportKey") or not row.get("receiptOutcome"):
            raise CheckerError(f"Incomplete per-key mapping/receipt for {lk!r}: {row!r}")
        obs_set.add(lk)
    if obs_set != exp_set:
        missing = sorted(exp_set - obs_set)[:5]
        extra = sorted(obs_set - exp_set)[:5]
        raise ValueMismatchError(
            f"Logical key set mismatch (same total does not prove same keys): missing={missing}, extra={extra}"
        )
    return {"verifiedKeys": len(obs_set)}


def check_concurrent_duplicate_outcomes(
    outcomes: list[dict],
    expected_total: int = 20,
    expected_committed: int = 1,
    expected_duplicate: int = 19,
) -> dict:
    """A6: Verify explicit 1 COMMITTED + 19 DUPLICATE classification across 20 concurrent attempts
    (rejects inferring 19 duplicates solely from 1 COMMITTED + HTTP 200!)."""
    if not isinstance(outcomes, list) or len(outcomes) != expected_total:
        raise ConcurrencyOutcomeError(f"Expected {expected_total} explicit attempt outcomes, got {len(outcomes or [])}")
    committed = sum(1 for o in outcomes if o.get("outcome") == "COMMITTED")
    duplicate = sum(1 for o in outcomes if o.get("outcome") == "DUPLICATE")
    unclassified = sum(1 for o in outcomes if o.get("outcome") not in ("COMMITTED", "DUPLICATE"))
    if unclassified > 0:
        raise ConcurrencyOutcomeError(f"Unclassified concurrent attempt outcomes found ({unclassified}): cannot infer DUPLICATE from HTTP 200")
    if committed != expected_committed or duplicate != expected_duplicate:
        raise ConcurrencyOutcomeError(
            f"Concurrent outcome counts mismatch: committed={committed} (exp {expected_committed}), duplicate={duplicate} (exp {expected_duplicate})"
        )
    return {"total": expected_total, "committed": committed, "duplicate": duplicate}


def check_conflict_single_variable(
    value_conflict: dict,
    version_conflict: dict,
    correction_revision_delta: int,
    preserved_value: float,
    expected_preserved: float,
    corrected_value: float,
    expected_corrected: float,
) -> dict:
    """A6: Verify single-variable value conflict, single-variable version conflict, and correction delta == 1."""
    for label, rec, exp_var in (
        ("valueConflict", value_conflict, "value"),
        ("versionConflict", version_conflict, "version"),
    ):
        if not isinstance(rec, dict) or rec.get("changedVariable") != exp_var:
            raise ConcurrencyOutcomeError(f"{label} missing single-variable changedVariable={exp_var!r}: {rec!r}")
        if not rec.get("conflictReason") or rec.get("conflictReason") in ("ACCEPTED_ZERO", "UNKNOWN", ""):
            raise ConcurrencyOutcomeError(f"{label} missing explicit conflict classification (accepted=0 alone is insufficient): {rec!r}")
        if rec.get("accepted", 0) != 0:
            raise ConcurrencyOutcomeError(f"{label} must reject conflicted write (accepted=0): {rec!r}")
    if correction_revision_delta != 1:
        raise ConcurrencyOutcomeError(f"Correction revision delta must be exactly +1 relative to initial, got {correction_revision_delta!r}")
    if abs(float(preserved_value) - float(expected_preserved)) > 1e-6:
        raise ValueMismatchError(f"Preserved value drifted after conflicts: {preserved_value} != {expected_preserved}")
    if abs(float(corrected_value) - float(expected_corrected)) > 1e-6:
        raise ValueMismatchError(f"Corrected value mismatch: {corrected_value} != {expected_corrected}")
    return {"correctionRevisionDelta": correction_revision_delta}


def check_session_conflict_outcomes(record: dict) -> dict:
    """A6: Verify PLT-TC-022 out-of-order / event-swap / conflict tests use REAL session events
    (/api/v1/sessions/events), NEVER OTLP metric rows."""
    if not isinstance(record, dict):
        raise ConcurrencyOutcomeError(f"Invalid session conflict record: {record!r}")
    if record.get("sourceType") != "session_event" or record.get("endpoint") != "/api/v1/sessions/events":
        raise ConcurrencyOutcomeError(
            f"Session conflict test substituted non-session source (sourceType={record.get('sourceType')!r}, endpoint={record.get('endpoint')!r})"
        )
    required_checks = ("outOfOrderRejected", "swappedEventRejected", "sameTextDuplicate200", "diffTextConflict409", "terminalBeforeStartRejected")
    for k in required_checks:
        if record.get(k) is not True:
            raise ConcurrencyOutcomeError(f"Session conflict missing required verification {k}=True: {record!r}")
    if record.get("coldReadDelta") != 0:
        raise ConcurrencyOutcomeError(f"Cold read mutated span/session count: coldReadDelta={record.get('coldReadDelta')!r}")
    return {"verified": True}


def check_stream_truncation_causality(record: dict) -> dict:
    """A6: Verify PLT-TC-028 same-stream-object truncation causality (forbids manual state override or synthetic same-ID UNSET)."""
    if not isinstance(record, dict):
        raise StreamCausalityError(f"Invalid stream truncation record: {record!r}")
    if record.get("manualStateOverride") is True:
        raise StreamCausalityError("Stream truncation used manual state override (e.g. setting disconnected/UNSET manually)")
    if record.get("truncationSource") != "loopback_sse_drop":
        raise StreamCausalityError(f"Invalid truncationSource: {record.get('truncationSource')!r}")
    if not record.get("streamId") or record.get("streamId") != record.get("observedHandlerStreamId"):
        raise StreamCausalityError(
            f"Stream causality broken: emitted streamId={record.get('streamId')!r} != observedHandlerStreamId={record.get('observedHandlerStreamId')!r}"
        )
    if record.get("fakeCode2") is True or str(record.get("observedStatusCode") or "").upper() == "OK":
        raise StreamCausalityError(f"Truncated stream illegally projected as OK or fake code=2: {record!r}")
    if record.get("incompleteSuccessCount", 0) != 0:
        raise StreamCausalityError(f"Incomplete/truncated stream contributed non-zero success count: {record!r}")
    return {"streamId": record["streamId"], "observedStatusCode": record.get("observedStatusCode")}


def check_event_8192_budget(records: list[dict], require_sanitized_control_contract: bool = False) -> dict:
    """A6 + Review #15 §3: Verify actual 8192-byte single sanitized SpanEvent JSON object budget
    (OtlpParserService.java L1526-1555: objectMapper.writeValueAsBytes(one).length <= 8192 -> otel.events,
    > 8192 -> rejectionLedger 'otel.events' / 'EVENT_BYTE_LIMIT'). Rejects side-field proxies, session summary
    512/8192 char limits, whole-batch request limits, and input-echoed/hardcoded values."""
    if not isinstance(records, list) or len(records) < 3:
        raise TargetFieldBudgetError(f"Event 8192B check requires B-1/B/B+1 records, got {len(records or [])}")
    allowed_targets = {"otel.events", "event", "event.payload", "span.event", "span.events", "session.event.payload"}
    forbidden_proxies = {
        "safe_projection.output_summary", "session_summary_512", "session_summary_8192_chars",
        "whole_batch_request_limit", "http_response_limit",
    }
    seen_sizes = set()
    has_multibyte = False
    saw_event_byte_limit = False
    for rec in records:
        tf = rec.get("targetFieldName")
        if tf in forbidden_proxies or tf not in allowed_targets:
            raise TargetFieldBudgetError(
                f"Side-field proxy {tf!r} cannot substitute for 8192-byte event target field (OtlpParserService L1526-1555 otel.events)"
            )
        if require_sanitized_control_contract:
            if tf != "otel.events":
                raise TargetFieldBudgetError(f"Expected real control point targetFieldName='otel.events', got {tf!r}")
            if rec.get("byteBasis") != "sanitized_single_span_event_json":
                raise TargetFieldBudgetError(
                    f"Expected byteBasis='sanitized_single_span_event_json' (distinguish raw wire vs sanitized event), got {rec.get('byteBasis')!r}"
                )
        if rec.get("maxBytes") != 8192:
            raise TargetFieldBudgetError(f"Expected maxBytes=8192 for event budget, got {rec.get('maxBytes')!r}")
        check_target_field_budget(rec)
        in_b = rec.get("inputBytes")
        if isinstance(in_b, int):
            seen_sizes.add(in_b)
            if in_b > 8192 and rec.get("rejectionReason") == "EVENT_BYTE_LIMIT":
                saw_event_byte_limit = True
        if rec.get("multiByteUtf8") is True:
            has_multibyte = True
    missing = {8191, 8192, 8193} - seen_sizes
    if missing:
        raise TargetFieldBudgetError(f"Event 8192B budget missing required boundary sizes {sorted(missing)} (seen {sorted(seen_sizes)})")
    if not has_multibyte:
        raise TargetFieldBudgetError("Event 8192B budget missing multi-byte UTF-8 boundary test")
    if require_sanitized_control_contract and not saw_event_byte_limit:
        raise TargetFieldBudgetError("Event >8192B record missing required rejectionReason='EVENT_BYTE_LIMIT' on otel.events")
    return {"checkedSizes": sorted(seen_sizes), "multiByteUtf8": True, "eventByteLimitVerified": saw_event_byte_limit}


def check_sentinel_rejection_envelope(
    http_status: int,
    body_text: str,
    sentinel_value: str,
    rejection_ledger_http: int,
    rejection_ledger_text: str,
    expected_reason: str = "RESTRICTED_METRIC_FIELD",
    persisted_delta: int | None = None,
) -> dict:
    """Review #15 §3 (A, C04/C05): Reject defaulting missing 'accepted' to 0 (G66S L378 bug).
    Requires valid HTTP 200, explicit JSON business envelope with integer 'accepted' == 0,
    explicit persisted_delta == 0, rejection ledger HTTP 200 with expected_reason, and zero sentinel plaintext."""
    if http_status != 200:
        raise TargetFieldBudgetError(f"Sentinel ingest expected HTTP 200, got {http_status!r}")
    try:
        parsed = json.loads(body_text)
    except Exception as ex:
        raise TargetFieldBudgetError(f"Sentinel response is not valid JSON envelope: {ex}") from ex
    if not isinstance(parsed, dict) or not isinstance(parsed.get("data"), dict):
        raise TargetFieldBudgetError(f"Sentinel response missing business envelope 'data' dict: {parsed!r}")
    data = parsed["data"]
    if "accepted" not in data or type(data["accepted"]) is not int:
        raise TargetFieldBudgetError(
            f"Sentinel response missing explicit integer 'accepted' key (cannot default missing key to 0): {data!r}"
        )
    if data["accepted"] != 0:
        raise TargetFieldBudgetError(f"Sentinel metric was accepted (accepted={data['accepted']} != 0): {data!r}")
    if persisted_delta is None or type(persisted_delta) is not int or persisted_delta != 0:
        raise TargetFieldBudgetError(f"Sentinel check requires explicit persisted_delta == 0, got {persisted_delta!r}")
    if rejection_ledger_http != 200:
        raise RejectionEndpointError(f"Rejection ledger query failed: HTTP {rejection_ledger_http!r}")
    if expected_reason not in (rejection_ledger_text or ""):
        raise TargetFieldBudgetError(f"Rejection ledger missing expected reason {expected_reason!r}")
    if sentinel_value and sentinel_value in (rejection_ledger_text or ""):
        raise TargetFieldBudgetError(f"Sentinel plaintext leaked into rejection ledger!")
    return {"accepted": 0, "persistedDelta": 0, "reason": expected_reason, "leaked": False}


def check_presend_witness(record: dict) -> dict:
    """Review #15 §3 (A/C, H02/TS): Separate positive pre-send protection from intentional receiver negative control.
    Rejects discarding witness (TS L132-134), sending when check failed, missing witness, or promoting app-side status
    from wire digest alone."""
    if not isinstance(record, dict):
        raise TargetFieldBudgetError(f"Invalid pre-send witness record: {record!r}")
    mode = record.get("mode")
    if mode not in ("positive_presend_guard", "receiver_negative_control"):
        raise TargetFieldBudgetError(f"Pre-send check must declare mode ('positive_presend_guard'|'receiver_negative_control'), got {mode!r}")
    if mode == "receiver_negative_control":
        if record.get("claimAppPresendPass") is True:
            raise TargetFieldBudgetError("Receiver negative-control fault injection cannot claim application-side pre-send PASS")
        return {"mode": mode, "appPresendClaimed": False}
    if record.get("witnessDiscarded") is True or record.get("witnessPresent") is not True:
        raise TargetFieldBudgetError("Positive pre-send guard rejected: witness missing or discarded (TS L132-134 pattern)")
    if record.get("checkedBeforeSend") is not True:
        raise TargetFieldBudgetError("Positive pre-send guard rejected: payload not checked before send")
    if record.get("sentWhenCheckFailed") is True or record.get("witnessPassed") is not True:
        raise TargetFieldBudgetError("Positive pre-send guard rejected: payload sent despite failed pre-send check")
    if record.get("wireDigestOnly") is True or not record.get("firstDiskMappingPresent"):
        raise TargetFieldBudgetError("Positive pre-send guard rejected: wire digest alone cannot promote app-side status without first-disk mapping")
    return {"mode": mode, "witnessVerified": True}


def check_df_cohort_integrity(record: dict, parsed_df_source: dict) -> dict:
    """Review #15 §3 (B, L11-L18/L40-L45/B01/B02): Validate historical DF 8-turn direction ledger totals
    and reject invalid test-fixture substitutions (chat 1..6 slice as mixed, synthetic zero14 cross-cohort /14,
    minute-1(6)+minute-3(3) as original 3+6+fail1+nomodel1, or +10s window points as UTC midnight 3 keys)."""
    if (
        parsed_df_source.get("mainInput") != 3188
        or parsed_df_source.get("mainOutput") != 658
        or parsed_df_source.get("namingInput") != 2672
        or parsed_df_source.get("namingOutput") != 2975
        or parsed_df_source.get("totalInput") != 5860
        or parsed_df_source.get("totalOutput") != 3633
        or parsed_df_source.get("grandTotal") != 9493
    ):
        raise DfDirectionMismatchError(f"DF historical direction ledger totals mismatch: {parsed_df_source!r}")
    turn_totals = [t["totalTokens"] for t in parsed_df_source.get("turns") or []]
    if turn_totals != [1292, 975, 1315, 1216, 1164, 1284, 1049, 1198]:
        raise DfDirectionMismatchError(f"DF per-turn totals mismatch: {turn_totals}")
    if record.get("chat1To6SliceUsedAsMixed") is True:
        raise DfDirectionMismatchError("G1S L327 chat-1..6 slice (df-win6) cannot substitute for historical mixed 6-turn cohort")
    if record.get("syntheticZeroRowsDividedAcrossCohorts") is True:
        raise DfDirectionMismatchError("G1S L328 synthetic zero14 rows cannot be divided across cohorts (9493/14 forbidden without same-cohort proven zero)")
    if record.get("uniformMinute6And3UsedAsOriginal3And6") is True:
        raise ValueMismatchError("G1S L346-355 minute-1(6)+minute-3(3) fixture cannot substitute for original 3+6 + fail1 + proven-no-model1")
    if record.get("inWindowPlus10sUsedAsUtcMidnight") is True:
        raise ValueMismatchError("G2S L683-704 +10s in-window points cannot substitute for UTC midnight 00:00/00:05/00:05+1ms with pre-backfill unsealed check")
    return {"grandTotal": 9493, "mean8": 9493 / 8.0, "turns": 8}


def check_three_state_rollback(enabled_state: dict, rollback_state: dict, restore_state: dict) -> dict:
    """A6: Verify 3-state (enabled / rollback / restore) stable business-key SHA-256 digests covering
    value, status, fingerprint, version, scope, and waiting state (rejects row-count-only or missing rollback digest)."""
    required_fields = {"systemKey", "metricId", "fingerprint", "value", "status", "version", "scope", "waitingState"}
    for phase, st in (("enabled", enabled_state), ("rollback", rollback_state), ("restore", restore_state)):
        if not isinstance(st, dict):
            raise RollbackEvidenceError(f"Missing {phase} state in 3-state rollback check")
        digest = st.get("contentSha256")
        if not digest or not re.fullmatch(r"[0-9a-f]{64}", str(digest)):
            raise RollbackEvidenceError(f"Missing or non-SHA256 contentSha256 in {phase} state (row-count-only rejected): {st!r}")
        covered = set(st.get("coveredFields") or [])
        missing_f = sorted(required_fields - covered)
        if missing_f:
            raise RollbackEvidenceError(f"{phase} digest missing required projection fields {missing_f}: {st!r}")
    check_fact_content_digest(enabled_state["contentSha256"], rollback_state["contentSha256"])
    check_fact_content_digest(enabled_state["contentSha256"], restore_state["contentSha256"])
    if rollback_state.get("precisePanelHidden") is not True or restore_state.get("precisePanelVisible") is not True:
        raise RollbackEvidenceError("3-state rollback missing precisePanelHidden/precisePanelVisible confirmation")
    return {"digest": enabled_state["contentSha256"]}


def check_write_stop_evidence(record: dict) -> dict:
    """A6: Verify real write-stop evidence (forbids hardcoded zeroNewReceipts boolean placeholder and reader_403)."""
    check_write_stop_distinct_from_reader_403(record)
    if record.get("placeholderBooleanOnly") is True:
        raise RollbackEvidenceError("Hardcoded boolean placeholder zeroNewReceipts=True is rejected without real before/after counters")
    if record.get("writerHttpStatus") not in (401, 403):
        raise RollbackEvidenceError(f"Expected registered writer stop HTTP 401/403, got {record.get('writerHttpStatus')!r}")
    for counter in ("beforeReceipts", "afterReceipts", "beforeTrend", "afterTrend", "beforeConflicts", "afterConflicts"):
        if not isinstance(record.get(counter), int):
            raise RollbackEvidenceError(f"Missing integer counter {counter!r} in write-stop evidence: {record!r}")
    if record["afterReceipts"] != record["beforeReceipts"]:
        raise RollbackEvidenceError(f"Receipts grew while writes stopped: {record['beforeReceipts']} -> {record['afterReceipts']}")
    if record["afterTrend"] != record["beforeTrend"]:
        raise RollbackEvidenceError(f"Trend grew while writes stopped: {record['beforeTrend']} -> {record['afterTrend']}")
    if record["afterConflicts"] != record["beforeConflicts"]:
        raise RollbackEvidenceError(f"Conflicts grew while writes stopped: {record['beforeConflicts']} -> {record['afterConflicts']}")
    if record.get("restoreNewWindowNewKeyDelta") != 1 or record.get("restoreOldBatchDelta") != 0:
        raise RollbackEvidenceError(
            f"Post-restore write verification failed: newKeyDelta={record.get('restoreNewWindowNewKeyDelta')!r}, oldBatchDelta={record.get('restoreOldBatchDelta')!r}"
        )
    return {"verified": True}


def _resolve_json_locator(doc: dict, key_path: str):
    cur = doc
    for part in key_path.split("."):
        if not part:
            continue
        if isinstance(cur, dict) and part in cur:
            cur = cur[part]
        else:
            raise PromotionGateError(f"Evidence locator path {key_path!r} not found at segment {part!r}")
    return cur


def _assert_resolved_evidence_passed(node, locator: str) -> None:
    if node is True:
        return
    if isinstance(node, dict):
        if node.get("pass") is True or node.get("passed") is True or node.get("status") == "PASS":
            return
    raise PromotionGateError(f"Resolved evidence at {locator!r} did not pass: {node!r}")


def evaluate_case_promotion(
    case_spec: dict,
    evidence_bundle: dict,
    expected_release_id: str = "m14-20261224-r2",
    all_case_ids: list[str] | None = None,
    case_statuses: dict[str, str] | None = None,
    authoritative_ids: frozenset[str] | set[str] | None = None,
    require_structured_records: bool = False,
    evidence_resolver=None,
) -> str:
    """A1 + Review #17 fix: Strictly data-driven promotion gate that ACTUALLY RESOLVES evidence files,
    recomputes SHA-256 against real bytes (rejecting missing files & all-zero/forged hashes!),
    traverses the JSON locator path, verifies the referenced assertion passed, and checks batchId & exitCode == 0."""
    auth_set = frozenset(authoritative_ids) if authoritative_ids is not None else AUTHORITATIVE_50_CASE_IDS
    if all_case_ids is not None:
        if len(all_case_ids) != 50 or len(set(all_case_ids)) != 50:
            raise PromotionGateError(f"Invalid 50-case denominator: total={len(all_case_ids)}, unique={len(set(all_case_ids))}")
        if frozenset(all_case_ids) != auth_set:
            unknown = sorted(frozenset(all_case_ids) - auth_set)
            missing_auth = sorted(auth_set - frozenset(all_case_ids))
            raise PromotionGateError(
                f"Denominator case IDs do not match authoritative 50-case set: unknown={unknown}, missing={missing_auth}"
            )
    cid = case_spec.get("id")
    if not cid or cid not in auth_set:
        raise PromotionGateError(f"Unknown or non-authoritative case id {cid!r} (not in authoritative 50-case set)")
    if evidence_bundle.get("releaseId") != expected_release_id:
        raise PromotionGateError(
            f"Candidate releaseId mismatch for {cid}: got {evidence_bundle.get('releaseId')!r}, expected {expected_release_id!r}"
        )
    if evidence_bundle.get("staleOutput") is True:
        raise PromotionGateError(f"Stale evidence output rejected for {cid}")
    if evidence_bundle.get("primaryEvidenceConflict") is True:
        raise PromotionGateError(f"Conflicting primary evidence rejected for {cid}")
    batch_exit = evidence_bundle.get("batchExit")
    if batch_exit != 0 and not evidence_bundle.get("isolatedFrontSegmentVerified"):
        raise PromotionGateError(f"Non-zero batch exit ({batch_exit!r}) cannot promote {cid} to PASS")
    if batch_exit != 0 and evidence_bundle.get("claimWholeBatchPass") is True:
        raise PromotionGateError(f"Non-zero batch exit ({batch_exit!r}) cannot claim whole-batch PASS for {cid}")

    req_keys = case_spec.get("requiredEvidenceKeys")
    if not isinstance(req_keys, (list, tuple, set)) or len(req_keys) == 0:
        raise PromotionGateError(f"Case {cid} missing non-empty requiredEvidenceKeys declaration (empty spec cannot pass)")
    present_keys = set(evidence_bundle.get("evidenceKeys") or [])
    missing_keys = sorted(set(req_keys) - present_keys)
    if missing_keys:
        raise PromotionGateError(f"Missing required evidence keys for {cid}: {missing_keys}")

    subassertions = case_spec.get("requiredSubassertions")
    if not isinstance(subassertions, (list, tuple, set)) or len(subassertions) == 0:
        raise PromotionGateError(f"Case {cid} missing non-empty requiredSubassertions declaration")
    passed_subs = set(evidence_bundle.get("passedSubassertions") or [])
    missing_subs = sorted(set(subassertions) - passed_subs)
    if missing_subs:
        raise PromotionGateError(f"Incomplete required sub-assertions for {cid}: {missing_subs}")

    ev_records = evidence_bundle.get("evidenceRecords")
    if require_structured_records or ev_records is not None:
        if not isinstance(ev_records, dict):
            raise PromotionGateError(f"Case {cid} missing structured evidenceRecords dict")
        expected_batch = evidence_bundle.get("batchId")
        for rk in req_keys:
            rec = ev_records.get(rk)
            if not isinstance(rec, dict):
                raise PromotionGateError(f"Case {cid} missing structured evidenceRecord for key {rk!r}")
            loc = str(rec.get("locator") or "")
            claimed_sha = str(rec.get("sha256") or "")
            if "#" not in loc or not re.fullmatch(r"[0-9a-f]{64}", claimed_sha) or claimed_sha == "0" * 64:
                raise PromotionGateError(
                    f"Case {cid} evidenceRecord {rk!r} invalid locator (<file>#<key>) or forged/all-zero sha256: {rec!r}"
                )
            if rec.get("exitCode") != 0:
                raise PromotionGateError(f"Case {cid} evidenceRecord {rk!r} has non-zero exitCode: {rec.get('exitCode')!r}")
            if expected_batch and rec.get("batchId") != expected_batch:
                raise PromotionGateError(
                    f"Case {cid} cross-batch evidence splicing rejected on {rk!r}: {rec.get('batchId')!r} != {expected_batch!r}"
                )
            file_part, key_part = loc.split("#", 1)
            if not file_part.strip() or not key_part.strip():
                raise PromotionGateError(f"Case {cid} evidenceRecord {rk!r} has empty file or key in locator {loc!r}")
            if evidence_resolver is not None:
                raw_bytes = evidence_resolver(file_part)
                if raw_bytes is None:
                    raise PromotionGateError(f"Case {cid} evidence file not found via resolver: {file_part!r}")
            else:
                fpath = Path(file_part)
                if not fpath.is_file():
                    raise PromotionGateError(f"Case {cid} evidence file does not exist on disk: {file_part!r}")
                raw_bytes = fpath.read_bytes()
            actual_sha = hashlib.sha256(raw_bytes).hexdigest()
            if actual_sha != claimed_sha:
                raise PromotionGateError(
                    f"Case {cid} evidence SHA-256 mismatch on {file_part!r}: actual={actual_sha} != claimed={claimed_sha}"
                )
            try:
                parsed_doc = json.loads(raw_bytes.decode("utf-8"))
            except Exception as ex:
                raise PromotionGateError(f"Case {cid} evidence file {file_part!r} is not valid JSON: {ex}") from ex
            if parsed_doc.get("releaseId") and parsed_doc.get("releaseId") != expected_release_id:
                raise PromotionGateError(f"Case {cid} evidence file releaseId mismatch: {parsed_doc.get('releaseId')!r}")
            if "exitCode" in parsed_doc and parsed_doc.get("exitCode") != 0:
                raise PromotionGateError(f"Case {cid} evidence file has non-zero exitCode: {parsed_doc.get('exitCode')!r}")
            resolved_node = _resolve_json_locator(parsed_doc, key_part)
            _assert_resolved_evidence_passed(resolved_node, loc)

    if cid.startswith("INT-TC-"):
        deps = case_spec.get("jointDependencies") or []
        if not deps:
            raise PromotionGateError(f"Joint case {cid} missing declared jointDependencies")
        status_map = case_statuses or {}
        unclosed = [d for d in deps if status_map.get(d) != "PASS"]
        if unclosed:
            raise PromotionGateError(f"Joint case {cid} has unclosed dependencies: {unclosed}")
    return "PASS"


def apply_verified_promotions(
    ledger: dict,
    candidate_promotions: dict[str, dict] | None = None,
    expected_release_id: str = "m14-20261224-r2",
    require_structured_records: bool = True,
    evidence_resolver=None,
) -> dict:
    """Real ledger generation entry point: validates denominator against AUTHORITATIVE_50_CASE_IDS,
    evaluates any candidate promotion strictly via evaluate_case_promotion (resolving real files/hashes/locators!),
    and returns structured verification results."""
    rows = ledger.get("rows") or []
    all_ids = [r.get("id") for r in rows]
    if len(all_ids) != 50 or len(set(all_ids)) != 50 or frozenset(all_ids) != AUTHORITATIVE_50_CASE_IDS:
        raise PromotionGateError(f"Ledger denominator failed authoritative 50-case check (len={len(all_ids)})")
    for r in rows:
        if not r.get("requiredEvidenceKeys") or not r.get("requiredSubassertions"):
            raise PromotionGateError(f"Ledger row {r.get('id')!r} missing requiredEvidenceKeys/requiredSubassertions")
    status_map = {r["id"]: r["r3PkgA_05Suggestion"] for r in rows}
    evaluated = {}
    for cid, bundle in (candidate_promotions or {}).items():
        row = next((r for r in rows if r["id"] == cid), None)
        if row is None:
            raise PromotionGateError(f"Candidate promotion references non-existent case id {cid!r}")
        verdict = evaluate_case_promotion(
            row,
            bundle,
            expected_release_id=expected_release_id,
            all_case_ids=all_ids,
            case_statuses=status_map,
            require_structured_records=require_structured_records,
            evidence_resolver=evidence_resolver,
        )
        evaluated[cid] = verdict
        status_map[cid] = verdict
    return {"checkedRows": len(rows), "evaluatedPromotions": evaluated, "resultingStatusMap": status_map}
