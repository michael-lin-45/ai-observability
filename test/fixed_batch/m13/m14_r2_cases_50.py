"""M1.4-R2 Authoritative 50-case machine-readable ledger builder & validator (Revised Option A).

Tracks:
- 50 distinct IDs: PLT=29, APP=11, INT=10
- Historical columns preserved verbatim:
  - hist_11_5 (12/36/1/1)
  - r1_dev_row (37/12/0/1)
  - r1_04_review (from 12-attachment: 6/43/0/1)
  - r1_stage_04 (from 13-attachment: 6/42/1/1, PLT-TC-006=FAIL on r1)
- New candidate column for m14-20261224-r2:
  - r2a_status: supports PASS / BLOCKED / FAIL / WAITING_SOURCE / NOT_RUN
  - r2a_action: granular classification (independent_reuse, reverify_on_r2, r2_prod_fix_and_verify, r2_full_verify, missing_source_02, blocked_by_02_source)
  - r2a_evidence: exact file/run citation
- All counts are computed programmatically from row statuses (never hardcoded!).
"""
import json
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import m14_cases_50 as c50

REV12_JSON = Path("D:/CodexScratch/agent-insight-poc/整改规划/成果/04-跨线评审与总计划/12附件-M1.4独立复核数据.json")
REV13_JSON = Path("D:/CodexScratch/agent-insight-poc/整改规划/成果/04-跨线评审与总计划/13附件-M1.4-R2第一步独立复核数据.json")
TRACKED_R2_OUT = Path("D:/GitHub/ai-observability/docs/tests/observability/evidence/m14-r2-20261224-r1/m14_r2_cases_50.json")
TRACKED_R2A_OUT = Path("D:/GitHub/ai-observability/docs/tests/observability/evidence/m14-20261224-r2/m14_r2a_cases_50.json")

INDEPENDENT_REUSE_IDS = {"PLT-TC-002", "APP-TC-045"}
REVERIFY_ON_R2_IDS = {"PLT-TC-011", "PLT-TC-024", "APP-TC-019", "INT-TC-003"}
MISSING_SOURCE_02_IDS = {"APP-TC-050"}
BLOCKED_BY_02_IDS = {"APP-TC-002", "INT-TC-004", "INT-TC-014"}
VALID_STATUSES = ("PASS", "BLOCKED", "FAIL", "WAITING_SOURCE", "NOT_RUN")


def compute_counts(rows: list[dict], field: str) -> dict:
    counts = {k: 0 for k in VALID_STATUSES}
    for r in rows:
        st = r[field]
        if st not in counts:
            raise ValueError(f"Unexpected status {st!r} on {r['id']}.{field}")
        counts[st] += 1
    return {k: v for k, v in counts.items() if k != "NOT_RUN" or v > 0}


def default_r2a_action(cid: str) -> str:
    if cid in INDEPENDENT_REUSE_IDS:
        return "independent_reuse"
    if cid in REVERIFY_ON_R2_IDS:
        return "reverify_on_r2"
    if cid == "PLT-TC-006":
        return "r2_prod_fix_and_verify"
    if cid in MISSING_SOURCE_02_IDS:
        return "missing_source_02"
    if cid in BLOCKED_BY_02_IDS:
        return "blocked_by_02_source"
    return "r2_full_verify"


def build_r2_ledger(
    r2a_updates: dict[str, dict] | None = None,
    release_id: str = "m14-20261224-r2",
) -> dict:
    rev12 = json.loads(REV12_JSON.read_text(encoding="utf-8"))
    rev13 = json.loads(REV13_JSON.read_text(encoding="utf-8"))
    matrix = rev12["matrix"]
    assert isinstance(matrix, list) and len(matrix) == 50, f"Expected 50 rows in 12-attachment matrix, got {len(matrix)}"

    r13_by_id = {}
    for item in rev13.get("matrix50", []):
        r13_by_id[item["id"]] = item.get("current", item.get("review"))
    meta_by_id = {c["id"]: c for c in c50.CASES_50}
    updates = r2a_updates or {}

    rows = []
    seen = set()
    for item in matrix:
        cid = item["id"]
        assert cid not in seen, f"Duplicate case ID in 12-attachment: {cid}"
        seen.add(cid)
        m = meta_by_id[cid]
        r04_12 = item["review"]
        r04_13 = r13_by_id.get(cid, "FAIL" if cid == "PLT-TC-006" else r04_12)
        action = default_r2a_action(cid)

        # Default r2a status before running r2 live suites:
        if cid in INDEPENDENT_REUSE_IDS:
            r2a_st = "PASS"
            r2a_ev = "independent_historical_reuse"
            r2a_note = "独立历史原件沿用，不依赖本次换版"
        elif cid in MISSING_SOURCE_02_IDS:
            r2a_st = "WAITING_SOURCE"
            r2a_ev = "waiting_02_source"
            r2a_note = "缺02同消息发前白名单至首盘/解压/死信真实来源"
        elif cid in BLOCKED_BY_02_IDS:
            r2a_st = "BLOCKED"
            r2a_ev = "blocked_by_02_source"
            r2a_note = "依赖02应用仓源端实现或同消息实联，本轮02仓保持只读"
        else:
            r2a_st = "NOT_RUN"
            r2a_ev = "pending_r2_run"
            r2a_note = "待 m14-20261224-r2 冻结后执行依赖新候选的完整适用断言"

        if cid in updates:
            u = updates[cid]
            r2a_st = u["status"]
            r2a_ev = u.get("evidence", r2a_ev)
            r2a_note = u.get("note", r2a_note)
            action = u.get("action", action)

        rows.append({
            "id": cid,
            "prefix": m["prefix"],
            "group": item.get("group", m["group"]),
            "owner": m["owner"],
            "hist_11_5": item["history"],
            "r1_dev_row": item["developerRow"],
            "r1_04_review": r04_12,
            "r1_stage_04": r04_13,
            "r2a_status": r2a_st,
            "r2a_action": action,
            "r2a_evidence": r2a_ev,
            "r2a_note": r2a_note,
            "summary": m["summary"],
        })

    assert len(rows) == 50 and len(seen) == 50
    plt_n = sum(1 for r in rows if r["prefix"] == "PLT")
    app_n = sum(1 for r in rows if r["prefix"] == "APP")
    int_n = sum(1 for r in rows if r["prefix"] == "INT")
    assert (plt_n, app_n, int_n) == (29, 11, 10), f"Prefix counts mismatch: {(plt_n, app_n, int_n)}"

    hist_counts = compute_counts(rows, "hist_11_5")
    r1_dev_counts = compute_counts(rows, "r1_dev_row")
    r1_04_counts = compute_counts(rows, "r1_04_review")
    r1_stage_counts = compute_counts(rows, "r1_stage_04")
    r2a_counts = compute_counts(rows, "r2a_status")

    assert hist_counts == {"PASS": 12, "BLOCKED": 36, "FAIL": 1, "WAITING_SOURCE": 1}
    assert r1_dev_counts == {"PASS": 37, "BLOCKED": 12, "FAIL": 0, "WAITING_SOURCE": 1}
    assert r1_04_counts == {"PASS": 6, "BLOCKED": 43, "FAIL": 0, "WAITING_SOURCE": 1}
    assert r1_stage_counts == {"PASS": 6, "BLOCKED": 42, "FAIL": 1, "WAITING_SOURCE": 1}

    action_breakdown = {}
    for r in rows:
        action_breakdown[r["r2a_action"]] = action_breakdown.get(r["r2a_action"], 0) + 1

    return {
        "round": "M1.4-R2-OptionA",
        "releaseId": release_id,
        "sourceReview12Sha256": "b23744295328090c5f62254771af0a003fe00b9bc2a74621e0d7fea0ccb8312d",
        "sourceReview13Sha256": "0b78df5f6efcf5824495c1f027f402bdafde1ad38946833e4667defe61491add",
        "denominator": {"total": 50, "PLT": plt_n, "APP": app_n, "INT": int_n},
        "errataCounts": {
            "hist_11_5": hist_counts,
            "r1_report_summary_erroneous": {"PASS": 32, "BLOCKED": 17, "FAIL": 0, "WAITING_SOURCE": 1},
            "r1_report_table_recount": r1_dev_counts,
            "r1_04_review_12": r1_04_counts,
            "r1_04_stage_13": r1_stage_counts,
            "r2a_current": r2a_counts,
        },
        "actionBreakdown": action_breakdown,
        "independentReuseIds": sorted(INDEPENDENT_REUSE_IDS),
        "reverifyOnR2Ids": sorted(REVERIFY_ON_R2_IDS),
        "rows": rows,
    }


def write_ledger(ledger: dict, out_path: Path) -> None:
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_text(json.dumps(ledger, indent=2, ensure_ascii=False) + "\n", encoding="utf-8", newline="\n")


def main() -> int:
    ledger = build_r2_ledger()
    write_ledger(ledger, TRACKED_R2A_OUT)
    print(f"M14_R2A_CASES_50_OK total=50 r1_stage={ledger['errataCounts']['r1_04_stage_13']} r2a={ledger['errataCounts']['r2a_current']} actions={ledger['actionBreakdown']} out={TRACKED_R2A_OUT}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
