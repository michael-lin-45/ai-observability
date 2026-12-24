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
        fb_nets = [n for n in nets if isinstance(n, dict) and len(n.get("items") or []) == len(METRIC_ORDER)]
        pre_net = fb_nets[-1] if fb_nets else nets[-1]
        net_by_id = _validate_network_batch(pre_net, tup, exp)

        if exp.get("requireReload", True):
            if "refreshedMatch" not in rec or rec["refreshedMatch"] is not True:
                raise ReloadStaleError(f"Missing or non-true refreshedMatch for {tup}: {rec.get('refreshedMatch')!r}")
            if exp.get("requirePostReloadNetwork", True):
                post_nets = rec.get("networkAfterReload") or []
                if not post_nets:
                    raise ReloadStaleError(f"Missing post-reload /metrics/query/batch capture for {tup}")
                fb_post = [n for n in post_nets if isinstance(n, dict) and len(n.get("items") or []) == len(METRIC_ORDER)]
                post_net = fb_post[-1] if fb_post else post_nets[-1]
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
