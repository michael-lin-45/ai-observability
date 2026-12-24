"""M1.4-R2 Authoritative 50-case machine-readable ledger builder & validator.

Initialized strictly from 04's review 12 attachment (`matrix.review`):
- 50 distinct IDs: PLT=29, APP=11, INT=10
- 04 R1 verdicts: 6 PASS (PLT-TC-002, 011, 024, APP-TC-019, 045, INT-TC-003), 43 BLOCKED, 0 FAIL, 1 WAITING_SOURCE
- Preserves errata counts: 11§5 (12/36/1/1), R1 summary (32/17/0/1), R1 table recount (37/12/0/1).
- All counts are computed programmatically from row statuses (never hardcoded!).
"""
import json
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import m14_cases_50 as c50

REV12_JSON = Path("D:/CodexScratch/agent-insight-poc/整改规划/成果/04-跨线评审与总计划/12附件-M1.4独立复核数据.json")
TRACKED_OUT = Path("D:/GitHub/ai-observability/docs/tests/observability/evidence/m14-r2-20261224-r1/m14_r2_cases_50.json")

EXPECTED_SIX_PASS = {"PLT-TC-002", "PLT-TC-011", "PLT-TC-024", "APP-TC-019", "APP-TC-045", "INT-TC-003"}


def compute_counts(rows: list[dict], field: str) -> dict:
    counts = {"PASS": 0, "BLOCKED": 0, "FAIL": 0, "WAITING_SOURCE": 0}
    for r in rows:
        st = r[field]
        if st not in counts:
            raise ValueError(f"Unexpected status {st!r} on {r['id']}.{field}")
        counts[st] += 1
    return counts


def build_r2_ledger() -> dict:
    rev12 = json.loads(REV12_JSON.read_text(encoding="utf-8"))
    matrix = rev12["matrix"]
    assert isinstance(matrix, list) and len(matrix) == 50, f"Expected 50 rows in 12-attachment matrix, got {len(matrix)}"

    meta_by_id = {c["id"]: c for c in c50.CASES_50}
    rows = []
    seen = set()
    for item in matrix:
        cid = item["id"]
        assert cid not in seen, f"Duplicate case ID in 12-attachment: {cid}"
        seen.add(cid)
        m = meta_by_id[cid]
        r04 = item["review"]
        if r04 == "PASS":
            action = "direct_reuse"
        elif r04 == "WAITING_SOURCE":
            action = "missing_source_02"
        elif cid == "PLT-TC-006":
            action = "paused_pending_prod_fix_auth"
        else:
            action = "paused_pending_candidate_decision"
        rows.append({
            "id": cid,
            "prefix": m["prefix"],
            "group": item.get("group", m["group"]),
            "owner": m["owner"],
            "hist_11_5": item["history"],
            "r1_dev_row": item["developerRow"],
            "r1_04_review": r04,
            "r2_status": r04,
            "r2_action": action,
            "summary": m["summary"],
        })

    # Programmatic assertions
    assert len(rows) == 50 and len(seen) == 50
    plt_n = sum(1 for r in rows if r["prefix"] == "PLT")
    app_n = sum(1 for r in rows if r["prefix"] == "APP")
    int_n = sum(1 for r in rows if r["prefix"] == "INT")
    assert (plt_n, app_n, int_n) == (29, 11, 10), f"Prefix counts mismatch: {(plt_n, app_n, int_n)}"
    pass_set = {r["id"] for r in rows if r["r1_04_review"] == "PASS"}
    assert pass_set == EXPECTED_SIX_PASS, f"6 PASS set mismatch: {pass_set ^ EXPECTED_SIX_PASS}"

    hist_counts = compute_counts(rows, "hist_11_5")
    r1_dev_counts = compute_counts(rows, "r1_dev_row")
    r1_04_counts = compute_counts(rows, "r1_04_review")
    r2_counts = compute_counts(rows, "r2_status")

    assert hist_counts == {"PASS": 12, "BLOCKED": 36, "FAIL": 1, "WAITING_SOURCE": 1}
    assert r1_dev_counts == {"PASS": 37, "BLOCKED": 12, "FAIL": 0, "WAITING_SOURCE": 1}
    assert r1_04_counts == {"PASS": 6, "BLOCKED": 43, "FAIL": 0, "WAITING_SOURCE": 1}
    assert r2_counts == r1_04_counts

    return {
        "round": "M1.4-R2",
        "releaseId": "m14-20261224-r1",
        "sourceReview12Sha256": "b23744295328090c5f62254771af0a003fe00b9bc2a74621e0d7fea0ccb8312d",
        "denominator": {"total": 50, "PLT": plt_n, "APP": app_n, "INT": int_n},
        "errataCounts": {
            "hist_11_5": hist_counts,
            "r1_report_summary_erroneous": {"PASS": 32, "BLOCKED": 17, "FAIL": 0, "WAITING_SOURCE": 1},
            "r1_report_table_recount": r1_dev_counts,
            "r1_04_review": r1_04_counts,
            "r2_current": r2_counts,
        },
        "reusedPassIds": sorted(pass_set),
        "rows": rows,
    }


def main() -> int:
    ledger = build_r2_ledger()
    TRACKED_OUT.parent.mkdir(parents=True, exist_ok=True)
    TRACKED_OUT.write_text(json.dumps(ledger, indent=2, ensure_ascii=False) + "\n", encoding="utf-8", newline="\n")
    print(f"M14_R2_CASES_50_OK total=50 r2_counts={ledger['errataCounts']['r2_current']} out={TRACKED_OUT}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
