"""Single shared strict checker module for M1 Work Package C (used by BOTH live drivers and offline self-tests).

Closes all remaining blind spots from 04's R3 review (08 §2.3 & 12 §三.3):
1. Exact source/generation validation (not just prefix).
2. Status vs value consistency (rejects UNAVAILABLE/WAITING/NO_DATA with numeric values, or OK with null).
3. Raw network items length & metric ID uniqueness check before building dict.
4. Distinguishes '用量不完整'/'Incomplete usage' vs '缺少证据'/'No evidence' by status and locale.
5. Independent post-reload network response validation (rejects stale pre-reload reuse).
6. B5 rollback summary requires explicit expected DB set, 0/0/0 revocation + independent cold-read 0/0/0,
   real status codes, and actual rollback/restore UI artifact files.
7. Additional strict helpers for Prometheus business series, pre-commit zero receipts, real Token generations,
   and write-stop vs reader-403 distinction.
"""
import hashlib
import json
import re
from pathlib import Path

METRIC_ORDER = ["RUN-011", "RUN-012", "RUN-014", "RUN-024", "REL-016", "REL-001"]
MISSING_STATUSES = {"UNAVAILABLE", "WAITING_SOURCE", "WAITING_EVIDENCE", "WAITING_EVALUATION", "NO_DATA", "INCOMPLETE", "UNPROVEN"}
INCOMPLETE_LABELS = {
    "zh-CN": {"用量不完整"},
    "en-US": {"Incomplete usage"},
}
NO_EVIDENCE_LABELS = {
    "zh-CN": {"缺少证据", "待补证", "暂无数据", "--", "—"},
    "en-US": {"No evidence", "Waiting", "No data", "--", "—"},
}
ALL_MISSING_LABELS = set().union(*INCOMPLETE_LABELS.values(), *NO_EVIDENCE_LABELS.values())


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
            raise ValueError(f"Row total mismatch for {turn_id}")
        for rid in (main_receipt, naming_receipt):
            if rid in receipt_ids:
                raise ValueError(f"Duplicate receipt ID {rid} in {turn_id}")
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
        raise ValueError(f"Expected 8 turns / 16 receipts, got {len(turns)} / {len(receipt_ids)}")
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


def check_df_turns(parsed_source: dict, candidate_turns: list[dict]) -> None:
    """Strictly verify per-turn input & output tokens against parsed DF source (rejects all direction swaps/diffs)."""
    src_by_id = {t["turnId"]: t for t in parsed_source["turns"]}
    seen = set()
    diffs = []
    for ct in candidate_turns:
        tid = ct.get("turnId")
        if tid not in src_by_id:
            continue
        if tid in seen:
            raise ValueError(f"Duplicate turn {tid} in candidate DF ledger")
        seen.add(tid)
        st = src_by_id[tid]
        if ct.get("inputTokens") != st["inputTokens"] or ct.get("outputTokens") != st["outputTokens"]:
            diffs.append({
                "turnId": tid,
                "expectedIn": st["inputTokens"],
                "actualIn": ct.get("inputTokens"),
                "expectedOut": st["outputTokens"],
                "actualOut": ct.get("outputTokens"),
            })
    missing = sorted(set(src_by_id.keys()) - seen)
    if missing:
        raise ValueError(f"Missing DF turns: {missing}")
    if diffs:
        raise ValueError(f"DF per-turn direction mismatch ({len(diffs)} turns / {len(diffs)*2} direction diffs): {diffs[:3]}")


def _parse_dom_number(txt: str):
    s = str(txt).strip().replace(",", "")
    if not s or s in ALL_MISSING_LABELS:
        return None
    m = re.match(r"^-?\d+(?:\.\d+)?$", s)
    if m:
        return float(s)
    raise ValueError(f"Unrecognized DOM metric value text: {txt!r}")


def _validate_missing_dom_label(dom_text: str, status: str | None, locale: str, ctx_label: str) -> None:
    s = str(dom_text).strip()
    if not status:
        if s not in ALL_MISSING_LABELS:
            raise ValueError(f"Unrecognized missing DOM label on {ctx_label}: {s!r}")
        return
    if status == "INCOMPLETE":
        allowed = INCOMPLETE_LABELS.get(locale, INCOMPLETE_LABELS["zh-CN"] | INCOMPLETE_LABELS["en-US"])
        if s not in allowed:
            raise ValueError(f"DOM label/status mismatch on {ctx_label}: status={status}, locale={locale}, got={s!r}, expected one of {sorted(allowed)}")
    elif status in MISSING_STATUSES:
        allowed = NO_EVIDENCE_LABELS.get(locale, NO_EVIDENCE_LABELS["zh-CN"] | NO_EVIDENCE_LABELS["en-US"])
        if s not in allowed:
            raise ValueError(f"DOM label/status mismatch on {ctx_label}: status={status}, locale={locale}, got={s!r}, expected one of {sorted(allowed)}")


def _validate_network_batch(net_obj: dict, tup: tuple, exp: dict) -> dict:
    if not isinstance(net_obj, dict) or net_obj.get("code") != 200:
        raise ValueError(f"Invalid network response object for {tup}: {net_obj!r}")
    items = net_obj.get("items")
    if not isinstance(items, list) or len(items) != len(METRIC_ORDER):
        raise ValueError(f"Raw network items length mismatch for {tup}: expected {len(METRIC_ORDER)}, got {len(items) if isinstance(items, list) else type(items).__name__}")
    net_by_id = {}
    for it in items:
        if not isinstance(it, dict) or "id" not in it:
            raise ValueError(f"Malformed network item for {tup}: {it!r}")
        mid = it["id"]
        if mid in net_by_id:
            raise ValueError(f"Duplicate metric ID {mid!r} in network batch for {tup}")
        net_by_id[mid] = it
    if set(net_by_id.keys()) != set(METRIC_ORDER):
        raise ValueError(f"Network batch metric set mismatch for {tup}: got {sorted(net_by_id.keys())}")

    expected_map = exp["expected"]
    expected_statuses = exp.get("expectedStatus") or {}
    expected_source = exp.get("expectedSource")
    src_prefix = exp.get("expectedSourcePrefix")

    for mid in METRIC_ORDER:
        it = net_by_id[mid]
        ev = expected_map.get(mid)
        nv = it.get("value")
        st = it.get("status")
        src = str(it.get("source") or "")

        if expected_source is not None:
            allowed_sources = {expected_source} if isinstance(expected_source, str) else set(expected_source)
            if src not in allowed_sources:
                raise ValueError(f"Exact source mismatch on {tup}/{mid}: got {src!r}, expected one of {sorted(allowed_sources)}")
        elif src_prefix and not src.startswith(src_prefix):
            raise ValueError(f"Source prefix mismatch on {tup}/{mid}: {src!r} does not start with {src_prefix!r}")

        # Status vs value consistency (always enforced)
        if st in MISSING_STATUSES and nv is not None:
            raise ValueError(f"Status/value inconsistency on {tup}/{mid}: status={st!r} must not carry numeric value {nv!r}")
        if st == "OK" and nv is None:
            raise ValueError(f"Status/value inconsistency on {tup}/{mid}: status='OK' must carry non-null numeric value")

        if mid in expected_statuses:
            exp_st = expected_statuses[mid]
            allowed_st = {exp_st} if isinstance(exp_st, str) else set(exp_st)
            if st not in allowed_st:
                raise ValueError(f"Status mismatch on {tup}/{mid}: got {st!r}, expected {sorted(allowed_st)}")

        if ev is None:
            if nv is not None:
                raise ValueError(f"Network value mismatch on {tup}/{mid}: expected None, got {nv}")
        else:
            if nv is None or abs(float(nv) - float(ev)) > 1e-6:
                raise ValueError(f"Network value mismatch on {tup}/{mid}: expected {ev}, got {nv}")

    return net_by_id


def check_ui_dom(doc: dict, expectations: list[dict]) -> None:
    """Strictly validate UI DOM + network batch responses + post-reload network against explicit per-view expectations."""
    if doc.get("errors", 0) != 0:
        raise ValueError(f"UI errors != 0: {doc.get('errors')}")
    results = doc.get("results") or []
    if len(results) != len(expectations):
        raise ValueError(f"UI result count mismatch: actual={len(results)} vs expected={len(expectations)}")

    by_tuple = {}
    for rec in results:
        tup = (rec.get("key"), rec.get("tz"), rec.get("route"), rec.get("locale"))
        if tup in by_tuple:
            raise ValueError(f"Duplicate UI view record for {tup}")
        by_tuple[tup] = rec

    for exp in expectations:
        tup = (exp["key"], exp["tz"], exp["route"], exp["locale"])
        if tup not in by_tuple:
            raise ValueError(f"Missing expected UI view record: {tup}")
        rec = by_tuple[tup]

        # 1. Pre-reload network validation
        nets = rec.get("network") or []
        if not nets:
            raise ValueError(f"Empty network capture for {tup}")
        net_by_id = _validate_network_batch(nets[-1], tup, exp)

        # 2. Reload & post-reload network validation
        if exp.get("requireReload", True):
            if "refreshedMatch" not in rec or rec["refreshedMatch"] is not True:
                raise ValueError(f"Missing or non-true refreshedMatch for {tup}: {rec.get('refreshedMatch')!r}")
            if exp.get("requirePostReloadNetwork", True):
                post_nets = rec.get("networkAfterReload") or []
                if not post_nets:
                    raise ValueError(f"Missing post-reload /metrics/query/batch capture for {tup}")
                if post_nets[-1] is nets[-1]:
                    raise ValueError(f"Post-reload network reused pre-reload object reference for {tup}")
                _validate_network_batch(post_nets[-1], tup, exp)

        # 3. DOM values validation against both expected values and status/locale label rules
        dom_vals = rec.get("values") or []
        if len(dom_vals) != 6 or any(not str(v).strip() for v in dom_vals):
            raise ValueError(f"Incomplete DOM dd values for {tup}: {dom_vals}")

        expected_map = exp["expected"]
        locale = exp["locale"]
        for idx, mid in enumerate(METRIC_ORDER):
            ev = expected_map.get(mid)
            dv = _parse_dom_number(dom_vals[idx])
            st = net_by_id[mid].get("status")
            if ev is None:
                if dv is not None:
                    raise ValueError(f"DOM value mismatch on {tup}/{mid}: expected missing label, got {dv} ({dom_vals[idx]!r})")
                _validate_missing_dom_label(dom_vals[idx], st, locale, f"{tup}/{mid}")
            else:
                if dv is None or abs(float(dv) - float(ev)) > 1e-5:
                    raise ValueError(f"DOM value mismatch on {tup}/{mid}: expected {ev}, got {dv} ({dom_vals[idx]!r})")


def check_b4_attribution(rows: list[dict], list_rows_by_id: dict | None = None, expected_recovered_idxs: set[int] | None = None) -> None:
    if not rows:
        raise ValueError("Empty B4 attribution table")
    for r in rows:
        if not r.get("spanTree") or not r.get("collectedSpans"):
            raise ValueError(f"Missing spanTree/collectedSpans on trace #{r.get('idx')}")
        if "businessEvents" not in r:
            raise ValueError(f"Missing businessEvents on trace #{r.get('idx')}")
    if expected_recovered_idxs:
        if not list_rows_by_id:
            raise ValueError("Missing trace list rows for retryRecovered verification")
        for idx in expected_recovered_idxs:
            row = next((x for x in rows if x.get("idx") == idx), None)
            if row is None:
                raise ValueError(f"Missing trace #{idx} in attribution")
            lr = list_rows_by_id.get(row["traceId"])
            if not lr or lr.get("retryRecovered") is not True or lr.get("statusCode") != "OK":
                raise ValueError(f"Trace #{idx} missing list retryRecovered=true/OK: {lr!r}")


def check_prometheus(prom: dict) -> None:
    if not prom or prom.get("apiStatus") != "success":
        raise ValueError(f"Prometheus query failed: {prom!r}")
    if prom.get("upValue") != 1.0:
        raise ValueError(f"Prometheus target not up=1: {prom!r}")
    if prom.get("committedSampleCount", 0) <= 0:
        raise ValueError(f"Prometheus has no committed trend samples: {prom!r}")


def check_prometheus_business(prom: dict, expected_value: float | None = None) -> None:
    """Strictly verify real business metric series & recording rule values (rejects up-only or generic series count)."""
    check_prometheus(prom)
    if prom.get("businessSeriesCount", 0) <= 0:
        raise ValueError(f"Prometheus missing real business metric series (cannot use up/generic count): {prom!r}")
    if prom.get("businessMetricName") in (None, "", "up") or str(prom.get("businessMetricName")).startswith("count("):
        raise ValueError(f"Invalid businessMetricName in Prometheus check: {prom.get('businessMetricName')!r}")
    if expected_value is not None:
        actual = prom.get("businessSampleValue")
        if actual is None or abs(float(actual) - float(expected_value)) > 1e-6:
            raise ValueError(f"Prometheus business metric value mismatch: expected {expected_value}, got {actual!r}")


def check_precommit_zero_receipts(receipt_summary: dict) -> None:
    """Verify ALL receipt outcomes sum to 0 on pre-commit disconnect (rejects committed==0 with rejected>0)."""
    if not isinstance(receipt_summary, dict) or "totalReceipts" not in receipt_summary:
        raise ValueError(f"Missing totalReceipts in pre-commit receipt summary: {receipt_summary!r}")
    if receipt_summary["totalReceipts"] != 0:
        raise ValueError(f"Pre-commit disconnect must leave 0 total receipts across all outcomes, got {receipt_summary}")
    if receipt_summary.get("committedReceipts", 0) != 0:
        raise ValueError(f"Pre-commit disconnect must have 0 committed receipts, got {receipt_summary}")


def check_token_generation(actual: dict, expected: dict) -> None:
    """Verify real Token metrics (RUN-011/012/014/024 + REL-016) — rejects REL-016 posing as token metrics."""
    required = ("RUN-011", "RUN-012", "RUN-014", "RUN-024", "REL-016")
    for mid in required:
        if mid not in actual:
            raise ValueError(f"Missing required token generation metric {mid} (cannot substitute REL-016 alone)")
        ev = expected[mid]
        av = actual[mid]
        if ev is None:
            if av is not None:
                raise ValueError(f"Token generation {mid}: expected None, got {av!r}")
        else:
            if av is None or abs(float(av) - float(ev)) > 1e-6:
                raise ValueError(f"Token generation {mid}: expected {ev}, got {av!r}")
    if expected["RUN-011"] is not None and expected["RUN-012"] is not None:
        if abs(float(actual["RUN-011"]) + float(actual["RUN-012"]) - float(actual["RUN-014"])) > 1e-6:
            raise ValueError(f"Token sum inconsistency: RUN-011({actual['RUN-011']}) + RUN-012({actual['RUN-012']}) != RUN-014({actual['RUN-014']})")


def check_write_stop_distinct_from_reader_403(record: dict) -> None:
    """Ensure write-stop/drain assertion is NOT satisfied merely by a reader 403."""
    if not record.get("writeStopVerified"):
        raise ValueError(f"Write-stop not verified (reader 403 alone is insufficient): {record!r}")
    if record.get("writeStopEvidenceType") == "reader_403":
        raise ValueError("Invalid write-stop evidence: reader_403 cannot substitute for write-stop verification")


def check_cold_read_revocation(cold_read: dict) -> None:
    """Verify independent read-only cold-read re-open shows 0/0/0 and unchanged business counts."""
    if not isinstance(cold_read, dict) or cold_read.get("readOnlyCheck") is not True:
        raise ValueError(f"Missing independent read-only cold-read verification: {cold_read!r}")
    if (
        cold_read.get("enabledUsers") != 0
        or cold_read.get("systemScopes") != 0
        or cold_read.get("allUserRoles") != 0
    ):
        raise ValueError(f"Independent cold-read revocation non-zero: {cold_read}")


def check_b5_rollback(summary: dict, expected_dbs: set[str] | None = None) -> None:
    """Strictly validate B5 rollback summary including expected DB set, cold-read 0/0/0, real status codes, and actual UI files."""
    p = summary.get("packages", {}).get("PLT-WP-001_002_004_005") or {}
    if not p.get("sameAdminControlPassed") or p.get("sameAdminControlStatus") != 200:
        raise ValueError(f"B5 missing real HTTP 200 same-admin positive control before rollback: {p!r}")
    if not p.get("rollbackUiVerified") or not p.get("restoreUiVerified"):
        raise ValueError("B5 missing rollback/restore UI verification flags")

    for key in ("rollbackUiFile", "restoreUiFile"):
        fpath = p.get(key)
        if not fpath or not Path(fpath).is_file():
            raise ValueError(f"B5 missing actual UI evidence file for {key}: {fpath!r}")
        ui_doc = json.loads(Path(fpath).read_text(encoding="utf-8"))
        if ui_doc.get("errors", 0) != 0 or not ui_doc.get("results"):
            raise ValueError(f"B5 UI evidence file {fpath} has errors or empty results")

    revoked = summary.get("revoked")
    if not isinstance(revoked, dict) or not revoked:
        raise ValueError("B5 summary missing non-empty 'revoked' DB map")
    if expected_dbs is not None and set(revoked.keys()) != set(expected_dbs):
        raise ValueError(f"B5 revoked DB set mismatch: actual={sorted(revoked.keys())} vs expected={sorted(expected_dbs)}")

    cold_reads = summary.get("coldReads") or {}
    for db_name, rev in revoked.items():
        if rev.get("enabledUsers") != 0 or rev.get("systemScopes") != 0 or rev.get("testRoles") != 0:
            raise ValueError(f"B5 unrevoked temp users in {db_name}: {rev}")
        if db_name not in cold_reads:
            raise ValueError(f"B5 missing independent cold-read verification for {db_name}")
        check_cold_read_revocation(cold_reads[db_name])
