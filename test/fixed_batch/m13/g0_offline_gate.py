"""Work Package C — Step 1 (G0) Offline Gate & Checker Self-Test.

Strictly offline: NO live services, NO historical DB connections, NO writes to historical directories.
"""
import copy
import json
import sys
import tempfile
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import m13_checkers as chk
import m13_runtime as rt

REPO = Path("D:/GitHub/ai-observability")
RELEASE = REPO / "tmp/test/releases/m13-20261224-r1"
TRACKED_MANIFEST = REPO / "docs/tests/observability/evidence/m13-20261224-r1/m13-artifact-freeze.json"
OUT_ROOT = Path("D:/m13obs/c-20261224-r1/offline")

AUDIT_MD = Path("D:/CodexScratch/agent-insight-poc/整改规划/成果/04-跨线评审与总计划/10-M1原案逐项审计与收口清单.md")
AUDIT_JSON = Path("D:/CodexScratch/agent-insight-poc/整改规划/成果/04-跨线评审与总计划/10附件-M1原案离线复核数据.json")
DF_MD = Path("D:/CodexScratch/agent-insight-poc/df/docs/tests/observability/agent-insight-poc-1222/phase3/逐次对账.md")
R2_B2_UI = Path("D:/m13obs/r2/run-r2-b2-online-8/b2-online.dom.json")
R2_DF_LEDGER = Path("D:/m13obs/r2/run-r2-b3-live-2/b3-turn-ledger.json")


def expect_reject(name: str, fn) -> dict:
    try:
        fn()
    except Exception as e:
        return {"case": name, "kind": "negative", "passed": True, "rejectedWith": f"{type(e).__name__}: {e}"}
    raise AssertionError(f"Negative self-test FAILED to reject: {name}")


def expect_pass(name: str, fn) -> dict:
    fn()
    return {"case": name, "kind": "positive", "passed": True}


def make_valid_ui_doc():
    pre_items = [
        {"id": "RUN-011", "source": "fixed-batch", "status": "OK", "value": 10.0},
        {"id": "RUN-012", "source": "fixed-batch", "status": "OK", "value": 3.0},
        {"id": "RUN-014", "source": "fixed-batch", "status": "OK", "value": 13.0},
        {"id": "RUN-024", "source": "fixed-batch", "status": "OK", "value": 13.0},
        {"id": "REL-016", "source": "fixed-batch", "status": "OK", "value": 1.0},
        {"id": "REL-001", "source": "fixed-batch", "status": "NO_DATA", "value": None},
    ]
    post_items = copy.deepcopy(pre_items)
    doc = {
        "errors": 0,
        "results": [{
            "key": "tok_g1",
            "tz": "Asia/Shanghai",
            "route": "/catalog?metricId=RUN-014",
            "locale": "zh-CN",
            "values": ["10", "3", "13", "13", "1", "缺少证据"],
            "dom": "10 3 13 13 1 缺少证据",
            "refreshedMatch": True,
            "network": [{"code": 200, "ts": 1000, "items": pre_items}],
            "networkAfterReload": [{"code": 200, "ts": 2000, "items": post_items}],
        }],
    }
    exps = [{
        "key": "tok_g1",
        "tz": "Asia/Shanghai",
        "route": "/catalog?metricId=RUN-014",
        "locale": "zh-CN",
        "expected": {"RUN-011": 10.0, "RUN-012": 3.0, "RUN-014": 13.0, "RUN-024": 13.0, "REL-016": 1.0, "REL-001": None},
        "expectedStatus": {"RUN-011": "OK", "RUN-012": "OK", "RUN-014": "OK", "RUN-024": "OK", "REL-016": "OK", "REL-001": "NO_DATA"},
        "expectedSource": "fixed-batch",
        "requireReload": True,
        "requirePostReloadNetwork": True,
    }]
    return doc, exps


def main() -> int:
    OUT_ROOT.mkdir(parents=True, exist_ok=True)
    report = {"ts": rt.now_iso(), "inputs": {}, "freezeCheck": {}, "selfTests": []}

    # 1. Verify authoritative Work Package B inputs
    audit_md_sha = rt.sha256_file(AUDIT_MD)
    audit_json_sha = rt.sha256_file(AUDIT_JSON)
    assert audit_md_sha == "53f1dc85d80bd71118e44a836d2e125f712af7019f4f2a96abaee5191a26c33a", f"Audit MD sha mismatch: {audit_md_sha}"
    assert audit_json_sha == "afd7425b63375a8503bf48cd062c420382aecfa8ebe30e5dc8271bed751d0788", f"Audit JSON sha mismatch: {audit_json_sha}"
    report["inputs"] = {
        "auditMdSha256": audit_md_sha,
        "auditJsonSha256": audit_json_sha,
    }

    # 2. Verify all 67 frozen release files + pinned jars/redis
    manifest = rt.load_manifest(RELEASE, tracked_manifest=TRACKED_MANIFEST)
    checked_files = rt.verify_frozen_artifacts(RELEASE, manifest)
    assert len(checked_files) == 67, f"Expected 67 frozen files, got {len(checked_files)}"
    deps = rt.pinned_deps_record()
    report["freezeCheck"] = {
        "releaseId": manifest["releaseId"],
        "verifiedFileCount": len(checked_files),
        "pinnedDepsCount": len(deps),
        "allMatch": True,
    }

    tests = report["selfTests"]

    # 3. Real R2 failure samples
    r2_ui_doc = json.loads(R2_B2_UI.read_text(encoding="utf-8"))
    tests.append(expect_reject("neg_r2_real_ui_ol13_ol16_mismatch", lambda: chk.check_ui_dom(r2_ui_doc, [
        {
            "key": "ol_13", "tz": "Asia/Shanghai", "route": "/catalog?metricId=RUN-014", "locale": "zh-CN",
            "expected": {"RUN-011": None, "RUN-012": None, "RUN-014": None, "RUN-024": None, "REL-016": 13.0, "REL-001": None},
            "requireReload": True,
        }
    ])))

    df_parsed = chk.parse_df_phase3_md(DF_MD)
    r2_df_doc = json.loads(R2_DF_LEDGER.read_text(encoding="utf-8"))
    r2_df_turns = r2_df_doc if isinstance(r2_df_doc, list) else (r2_df_doc.get("turns") or [])
    tests.append(expect_reject("neg_r2_real_df_direction_mismatch", lambda: chk.check_df_turns(df_parsed, r2_df_turns)))

    # 4. Positive baseline UI
    doc, exps = make_valid_ui_doc()
    tests.append(expect_pass("pos_valid_ui_with_post_reload_network", lambda: chk.check_ui_dom(doc, exps)))

    # 5. Exact source mismatch (prefix matches 'fixed-batch' but exact is 'fixed-batch-v2')
    d_src, e_src = make_valid_ui_doc()
    d_src["results"][0]["network"][0]["items"][0]["source"] = "fixed-batch-stale"
    tests.append(expect_reject("neg_exact_source_mismatch", lambda: chk.check_ui_dom(d_src, e_src)))

    # 6. Status vs value inconsistency (UNAVAILABLE carrying numeric value)
    d_st, e_st = make_valid_ui_doc()
    d_st["results"][0]["network"][0]["items"][5] = {"id": "REL-001", "source": "fixed-batch", "status": "UNAVAILABLE", "value": 99.0}
    tests.append(expect_reject("neg_unavailable_with_numeric_value", lambda: chk.check_ui_dom(d_st, e_st)))

    # 7. Raw items duplicate metric ID
    d_dup, e_dup = make_valid_ui_doc()
    d_dup["results"][0]["network"][0]["items"].append({"id": "RUN-011", "source": "fixed-batch", "status": "OK", "value": 10.0})
    tests.append(expect_reject("neg_duplicate_metric_id_in_batch", lambda: chk.check_ui_dom(d_dup, e_dup)))

    # 8. Label swap: NO_DATA showing '用量不完整' (must be rejected) & INCOMPLETE showing '缺少证据' (must be rejected)
    d_lbl1, e_lbl1 = make_valid_ui_doc()
    d_lbl1["results"][0]["values"][5] = "用量不完整"
    tests.append(expect_reject("neg_nodata_labeled_incomplete", lambda: chk.check_ui_dom(d_lbl1, e_lbl1)))

    d_lbl2, e_lbl2 = make_valid_ui_doc()
    d_lbl2["results"][0]["network"][0]["items"][5]["status"] = "INCOMPLETE"
    d_lbl2["results"][0]["networkAfterReload"][0]["items"][5]["status"] = "INCOMPLETE"
    e_lbl2[0]["expectedStatus"]["REL-001"] = "INCOMPLETE"
    d_lbl2["results"][0]["values"][5] = "缺少证据"
    tests.append(expect_reject("neg_incomplete_labeled_no_evidence", lambda: chk.check_ui_dom(d_lbl2, e_lbl2)))

    # 9. Missing post-reload network or reusing pre-reload response object
    d_nr1, e_nr1 = make_valid_ui_doc()
    del d_nr1["results"][0]["networkAfterReload"]
    tests.append(expect_reject("neg_missing_post_reload_network", lambda: chk.check_ui_dom(d_nr1, e_nr1)))

    d_nr2, e_nr2 = make_valid_ui_doc()
    d_nr2["results"][0]["networkAfterReload"] = [d_nr2["results"][0]["network"][0]]
    tests.append(expect_reject("neg_reused_pre_reload_network_object", lambda: chk.check_ui_dom(d_nr2, e_nr2)))

    # 10. REL-016 posing as Token generation
    tests.append(expect_reject("neg_rel016_posing_as_token_generation", lambda: chk.check_token_generation(
        {"REL-016": 1.0},
        {"RUN-011": 10.0, "RUN-012": 3.0, "RUN-014": 13.0, "RUN-024": 13.0, "REL-016": 1.0},
    )))
    tests.append(expect_pass("pos_real_token_generation", lambda: chk.check_token_generation(
        {"RUN-011": 10.0, "RUN-012": 3.0, "RUN-014": 13.0, "RUN-024": 13.0, "REL-016": 1.0},
        {"RUN-011": 10.0, "RUN-012": 3.0, "RUN-014": 13.0, "RUN-024": 13.0, "REL-016": 1.0},
    )))

    # 11. Prometheus up/count posing as business sample
    tests.append(expect_reject("neg_prom_up_only_posing_as_business", lambda: chk.check_prometheus_business(
        {"apiStatus": "success", "upValue": 1.0, "committedSampleCount": 5, "businessMetricName": "up", "businessSeriesCount": 1},
        expected_value=9.0,
    )))
    tests.append(expect_pass("pos_prom_real_business_series", lambda: chk.check_prometheus_business(
        {"apiStatus": "success", "upValue": 1.0, "committedSampleCount": 5, "businessMetricName": "m1_committed_total", "businessSeriesCount": 1, "businessSampleValue": 9.0},
        expected_value=9.0,
    )))

    # 12. Pre-commit disconnect: committed=0 but totalReceipts=16 rejected
    tests.append(expect_reject("neg_precommit_committed0_with_rejected_receipts", lambda: chk.check_precommit_zero_receipts(
        {"committedReceipts": 0, "rejectedReceipts": 16, "totalReceipts": 16}
    )))
    tests.append(expect_pass("pos_precommit_zero_total_receipts", lambda: chk.check_precommit_zero_receipts(
        {"committedReceipts": 0, "rejectedReceipts": 0, "totalReceipts": 0}
    )))

    # 13. Reader 403 posing as write-stop
    tests.append(expect_reject("neg_reader_403_posing_as_write_stop", lambda: chk.check_write_stop_distinct_from_reader_403(
        {"writeStopVerified": True, "writeStopEvidenceType": "reader_403"}
    )))

    # 14. Independent cold-read non-zero revocation
    tests.append(expect_reject("neg_cold_read_nonzero_revocation", lambda: chk.check_cold_read_revocation(
        {"readOnlyCheck": True, "enabledUsers": 1, "systemScopes": 0, "allUserRoles": 1}
    )))
    tests.append(expect_pass("pos_cold_read_zero_revocation", lambda: chk.check_cold_read_revocation(
        {"readOnlyCheck": True, "enabledUsers": 0, "systemScopes": 0, "allUserRoles": 0}
    )))

    # 15. B5 rollback summary: missing revoked / missing UI file / fake boolean
    tests.append(expect_reject("neg_b5_missing_revoked_and_fake_ui", lambda: chk.check_b5_rollback({
        "packages": {"PLT-WP-001_002_004_005": {
            "sameAdminControlPassed": True,
            "sameAdminControlStatus": 200,
            "rollbackUiVerified": True,
            "restoreUiVerified": True,
        }},
    }, expected_dbs={"db-a"})))

    with tempfile.TemporaryDirectory() as td:
        rb_ui = Path(td) / "rb.json"
        rs_ui = Path(td) / "rs.json"
        rb_ui.write_text(json.dumps({"errors": 0, "results": [{"key": "rb"}]}), encoding="utf-8")
        rs_ui.write_text(json.dumps({"errors": 0, "results": [{"key": "rs"}]}), encoding="utf-8")
        tests.append(expect_pass("pos_b5_valid_summary_with_files_and_cold_read", lambda: chk.check_b5_rollback({
            "packages": {"PLT-WP-001_002_004_005": {
                "sameAdminControlPassed": True,
                "sameAdminControlStatus": 200,
                "rollbackUiVerified": True,
                "restoreUiVerified": True,
                "rollbackUiFile": str(rb_ui),
                "restoreUiFile": str(rs_ui),
            }},
            "revoked": {"db-a": {"enabledUsers": 0, "systemScopes": 0, "testRoles": 0}},
            "coldReads": {"db-a": {"readOnlyCheck": True, "enabledUsers": 0, "systemScopes": 0, "allUserRoles": 0}},
        }, expected_dbs={"db-a"})))

    # 16. Protected historical roots & allowed_root allowlist check
    for protected in ("D:/m1obs/x", "D:/m11obs/x", "D:/m13obs/runs/x", "D:/m13obs/r2/x", "D:/m13obs/r3/x", "D:/m13obs/a04-20261224-0428/x"):
        tests.append(expect_reject(f"neg_forbid_mutate_{Path(protected).parent.name}", lambda p=protected: rt.assert_mutable_path(Path(p))))
    tests.append(expect_reject("neg_outside_allowed_root", lambda: rt.assert_mutable_path(
        Path("D:/m13obs/other/db"), allowed_root=Path("D:/m13obs/c-20261224-r1")
    )))
    tests.append(expect_pass("pos_inside_allowed_root", lambda: rt.assert_mutable_path(
        Path("D:/m13obs/c-20261224-r1/runs/g1/db"), allowed_root=Path("D:/m13obs/c-20261224-r1")
    )))

    report["totalSelfTests"] = len(tests)
    report["passedSelfTests"] = sum(1 for t in tests if t["passed"])
    out_file = OUT_ROOT / "g0_gate_report.json"
    out_file.write_text(json.dumps(report, indent=2, ensure_ascii=False), encoding="utf-8")
    print(f"G0_OFFLINE_GATE_PASS total={report['totalSelfTests']} passed={report['passedSelfTests']} out={out_file}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
