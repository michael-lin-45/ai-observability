"""Single shared strict checker module for M1.3-R3 (used by BOTH live drivers and offline self-tests)."""
import hashlib
import re
from pathlib import Path

METRIC_ORDER = ["RUN-011", "RUN-012", "RUN-014", "RUN-024", "REL-016", "REL-001"]
MISSING_LABELS = {"缺少证据", "No evidence", "用量不完整", "Incomplete usage", "--", "—"}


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
    if not s or s in MISSING_LABELS:
        return None
    m = re.match(r"^-?\d+(?:\.\d+)?$", s)
    if m:
        return float(s)
    raise ValueError(f"Unrecognized DOM metric value text: {txt!r}")


def check_ui_dom(doc: dict, expectations: list[dict]) -> None:
    """Strictly validate UI DOM + network batch responses + reload against explicit per-view expectations.
    Each expectation entry:
      {
        "key": str, "tz": str, "route": str, "locale": str,
        "expected": {"RUN-011": float|None, ...},
        "requireReload": bool,
        "expectedSourcePrefix": str (optional)
      }
    """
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

        # 1. Reload check: when required, refreshedMatch MUST exist and be strictly True!
        if exp.get("requireReload", True):
            if "refreshedMatch" not in rec or rec["refreshedMatch"] is not True:
                raise ValueError(f"Missing or non-true refreshedMatch for {tup}: {rec.get('refreshedMatch')!r}")

        # 2. Network response check: MUST have valid HTTP 200 batch response with all 6 metric IDs!
        nets = rec.get("network") or []
        if not nets:
            raise ValueError(f"Empty network capture for {tup}")
        last_net = nets[-1]
        if not isinstance(last_net, dict) or last_net.get("code") != 200:
            raise ValueError(f"Invalid network response object for {tup}: {last_net!r}")
        items = last_net.get("items") or []
        net_by_id = {}
        for it in items:
            if not isinstance(it, dict) or "id" not in it:
                raise ValueError(f"Malformed network item for {tup}: {it!r}")
            net_by_id[it["id"]] = it
        if set(net_by_id.keys()) != set(METRIC_ORDER):
            raise ValueError(f"Network batch missing metrics for {tup}: got {sorted(net_by_id.keys())}")

        # 3. Compare expected metrics against BOTH network response AND DOM dd values!
        dom_vals = rec.get("values") or []
        if len(dom_vals) != 6 or any(not str(v).strip() for v in dom_vals):
            raise ValueError(f"Incomplete DOM dd values for {tup}: {dom_vals}")

        expected_map = exp["expected"]
        src_prefix = exp.get("expectedSourcePrefix")
        for idx, mid in enumerate(METRIC_ORDER):
            ev = expected_map.get(mid)
            nv = net_by_id[mid].get("value")
            dv = _parse_dom_number(dom_vals[idx])
            if src_prefix and not str(net_by_id[mid].get("source") or "").startswith(src_prefix):
                raise ValueError(f"Source mismatch on {tup}/{mid}: {net_by_id[mid].get('source')!r} does not start with {src_prefix!r}")
            if ev is None:
                if nv is not None:
                    raise ValueError(f"Network value mismatch on {tup}/{mid}: expected None, got {nv}")
                if dv is not None:
                    raise ValueError(f"DOM value mismatch on {tup}/{mid}: expected missing label, got {dv} ({dom_vals[idx]!r})")
            else:
                if nv is None or abs(float(nv) - float(ev)) > 1e-6:
                    raise ValueError(f"Network value mismatch on {tup}/{mid}: expected {ev}, got {nv}")
                # DOM may round to 6 decimals (e.g. 0.033333 or 678.071429)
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


def check_b5_rollback(summary: dict) -> None:
    p = summary.get("packages", {}).get("PLT-WP-001_002_004_005") or {}
    if not p.get("sameAdminControlPassed"):
        raise ValueError("B5 missing same-admin positive control before rollback")
    if not p.get("rollbackUiVerified") or not p.get("restoreUiVerified"):
        raise ValueError("B5 missing rollback/restore UI verification")
    for db_name, rev in (summary.get("revoked") or {}).items():
        if rev.get("enabledUsers") != 0 or rev.get("systemScopes") != 0 or rev.get("testRoles") != 0:
            raise ValueError(f"B5 unrevoked temp users in {db_name}: {rev}")
