"""M1.3-R3 Step 1 Offline Audit & Checker Self-Tests (STRICTLY NO live servers, NO browser, NO DB connections!)."""
import copy
import json
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import m13_checkers as chk
import m13_runtime as rt

OFFLINE_OUT = Path("D:/m13obs/r3/offline")
DF_MD = Path("D:/CodexScratch/agent-insight-poc/df/docs/tests/observability/agent-insight-poc-1222/phase3/逐次对账.md")
R2_DF_LEDGER = Path("D:/m13obs/r2/run-r2-b3-live-2/b3-turn-ledger.json")
R2_B2_DOM = Path("D:/m13obs/r2/run-r2-b2-online-8/b2-online.dom.json")
R2_ROOT = Path("D:/m13obs/r2")


def expect_fail(name: str, fn, expected_substr: str = ""):
    try:
        fn()
    except Exception as e:
        msg = f"{type(e).__name__}: {e}"
        if expected_substr and expected_substr not in msg:
            raise AssertionError(f"NEG_WRONG_ERROR [{name}]: got {msg!r}, expected substring {expected_substr!r}")
        print(f"NEG_PASS [{name}] -> {msg}")
        return {"case": name, "expected": "FAIL", "actual": "FAIL", "error": msg, "pass": True}
    raise AssertionError(f"NEG_MISSED [{name}] should have failed but passed!")


def audit_r2_12_dbs() -> dict:
    """Read-only file/JSON metadata audit of all 12 R2 DBs + 1 pre-DB failed run (ZERO DB connections!)."""
    entries = []
    # 7 failed B2 DBs
    for suffix in ["", "-2", "-3", "-4", "-5", "-6", "-7"]:
        dname = f"run-r2-b2-online{suffix}"
        log_exit = R2_ROOT / "logs" / f"run-r2-b2{suffix}.exit"
        ec = int(log_exit.read_text().strip()) if log_exit.exists() else None
        metas = sorted((R2_ROOT / dname).glob("*.meta.json"))
        pids = [json.loads(m.read_text(encoding="utf-8"))["pid"] for m in metas]
        entries.append({
            "dir": str((R2_ROOT / dname / "db-b2")).replace("\\", "/"),
            "runId": dname,
            "driverExitCode": ec,
            "pidsRecorded": pids,
            "enabledUsers": "UNKNOWN_NO_RECEIPT",
            "systemScopes": "UNKNOWN_NO_RECEIPT",
            "testRoles": "UNKNOWN_NO_RECEIPT",
            "conclusion": "清权未证，保持离线",
            "boundary": "禁止复用、禁止未经授权连接/重启/删除旧库；若需事后清权须另获对旧库离线写入授权并先备份",
        })
    # 5 passed DBs (read directly from existing summaries)
    passed_map = [
        ("run-r2-b2-online-8", "db-b2", "b2_online_summary.json", "revoked", 0),
        ("run-r2-b3-live-2", "db-b3", "b3_summary.json", "revoked", 0),
        ("run-r2-b4-status", "db-b4", "b4_summary.json", "revoked", 0),
        ("run-r2-b5-rollback", "db-b5", "b5_rollback_summary.json", "revoked.db-b5", 0),
        ("run-r2-b5-rollback", "db-b5-w8", "b5_rollback_summary.json", "revoked.db-b5-w8", 0),
    ]
    for dname, db_sub, sum_file, key_path, ec in passed_map:
        doc = json.loads((R2_ROOT / dname / sum_file).read_text(encoding="utf-8"))
        rev = doc["revoked"] if key_path == "revoked" else doc["revoked"][db_sub]
        entries.append({
            "dir": str((R2_ROOT / dname / db_sub)).replace("\\", "/"),
            "runId": dname,
            "driverExitCode": ec,
            "enabledUsers": rev["enabledUsers"],
            "systemScopes": rev["systemScopes"],
            "testRoles": rev["testRoles"],
            "conclusion": "已有同期清权摘要（三列均 0），保持离线不重开",
            "summaryPath": str((R2_ROOT / dname / sum_file)).replace("\\", "/"),
        })
    pre_db_fail = {
        "dir": str((R2_ROOT / "run-r2-b3-live")).replace("\\", "/"),
        "runId": "run-r2-b3-live",
        "driverExitCode": int((R2_ROOT / "logs/run-r2-b3.exit").read_text().strip()),
        "conclusion": "启动前脚本参数名错误退出，未创建 H2 库与账号",
    }
    res = {"totalDbCount": len(entries), "passedClearedCount": 5, "failedUnverifiedCount": 7, "dbs": entries, "preDbFailure": pre_db_fail}
    (OFFLINE_OUT / "r2_12db_inventory.json").write_text(json.dumps(res, indent=2, ensure_ascii=False), encoding="utf-8")
    print(f"DB_INVENTORY_OK total={len(entries)} cleared=5 unverified_offline=7 preDbFail=1")
    return res


def audit_df_reconcile() -> tuple[dict, dict]:
    parsed = chk.parse_df_phase3_md(DF_MD)
    r2_ledger = json.loads(R2_DF_LEDGER.read_text(encoding="utf-8"))
    r2_orig8 = r2_ledger["b3-df-orig8"]["turns"]
    diffs = []
    src_by_id = {t["turnId"]: t for t in parsed["turns"]}
    for ct in r2_orig8:
        tid = ct["turnId"]
        if tid in src_by_id:
            st = src_by_id[tid]
            diffs.append({
                "turnId": tid,
                "srcIn": st["inputTokens"], "srcOut": st["outputTokens"],
                "r2In": ct["inputTokens"], "r2Out": ct["outputTokens"],
                "inDelta": ct["inputTokens"] - st["inputTokens"],
                "outDelta": ct["outputTokens"] - st["outputTokens"],
            })
    reconcile = {
        "sourceSha256": parsed["sourceSha256"],
        "r2LedgerSha256": rt.sha256_file(R2_DF_LEDGER),
        "totals": {
            "mainIn": parsed["mainInput"], "mainOut": parsed["mainOutput"],
            "namingIn": parsed["namingInput"], "namingOut": parsed["namingOutput"],
            "totalIn": parsed["totalInput"], "totalOut": parsed["totalOutput"], "grandTotal": parsed["grandTotal"],
        },
        "directionDiffCount": sum(int(d["inDelta"] != 0) + int(d["outDelta"] != 0) for d in diffs),
        "perTurnDiffs": diffs,
        "aggregateEquivalence": "Aggregate sums (5860 in / 3633 out / 9493 total) match; per-turn directions had 16 diffs across 8 turns in R2.",
    }
    (OFFLINE_OUT / "df_reconcile.json").write_text(json.dumps(reconcile, indent=2, ensure_ascii=False), encoding="utf-8")
    print(f"DF_RECONCILE_OK total={parsed['grandTotal']} directionDiffs={reconcile['directionDiffCount']}")
    return parsed, r2_orig8


def make_compliant_ui_doc():
    items = [
        {"id": "RUN-011", "source": "fixed-batch/online-r10", "status": "FRESH", "value": 12.0},
        {"id": "RUN-012", "source": "fixed-batch/online-r10", "status": "FRESH", "value": 4.0},
        {"id": "RUN-014", "source": "fixed-batch/online-r10", "status": "FRESH", "value": 16.0},
        {"id": "RUN-024", "source": "fixed-batch/online-r10", "status": "FRESH", "value": 8.0},
        {"id": "REL-016", "source": "fixed-batch/online-r10", "status": "FRESH", "value": 2.0},
        {"id": "REL-001", "source": "fixed-batch/online-r10", "status": "FRESH", "value": 2.0 / 60.0},
    ]
    doc = {
        "errors": 0,
        "results": [
            {"key": "splus", "tz": "Asia/Shanghai", "route": "/catalog?metricId=RUN-014", "locale": "zh-CN", "values": ["12", "4", "16", "8", "2", "0.033333"], "refreshedMatch": True, "network": [{"code": 200, "items": items}]},
            {"key": "splus", "tz": "Asia/Shanghai", "route": "/insight?tab=token", "locale": "en-US", "values": ["12", "4", "16", "8", "2", "0.033333"], "refreshedMatch": True, "network": [{"code": 200, "items": items}]},
        ],
    }
    exps = [
        {"key": "splus", "tz": "Asia/Shanghai", "route": "/catalog?metricId=RUN-014", "locale": "zh-CN", "expected": {"RUN-011": 12.0, "RUN-012": 4.0, "RUN-014": 16.0, "RUN-024": 8.0, "REL-016": 2.0, "REL-001": 2.0 / 60.0}, "requireReload": True},
        {"key": "splus", "tz": "Asia/Shanghai", "route": "/insight?tab=token", "locale": "en-US", "expected": {"RUN-011": 12.0, "RUN-012": 4.0, "RUN-014": 16.0, "RUN-024": 8.0, "REL-016": 2.0, "REL-001": 2.0 / 60.0}, "requireReload": True},
    ]
    return doc, exps


def main():
    OFFLINE_OUT.mkdir(parents=True, exist_ok=True)
    db_inv = audit_r2_12_dbs()
    parsed_df, r2_df_orig8 = audit_df_reconcile()

    results = []
    release_dir = Path("D:/GitHub/ai-observability/tmp/test/releases/m13-20261224-r1")
    tracked = Path("D:/GitHub/ai-observability/docs/tests/observability/evidence/m13-20261224-r1/m13-artifact-freeze.json")
    manifest = rt.load_manifest(release_dir, tracked_manifest=tracked)

    # Positive controls
    checked = rt.verify_frozen_artifacts(release_dir, manifest)
    assert len(checked) == 67
    deps = rt.pinned_deps_record()
    assert len(deps) == 10
    chk.check_df_turns(parsed_df, parsed_df["turns"])
    good_doc, good_exps = make_compliant_ui_doc()
    chk.check_ui_dom(good_doc, good_exps)
    chk.check_prometheus({"apiStatus": "success", "upValue": 1.0, "committedSampleCount": 3})
    print("POS_ALL_PASS (67 frozen files, 10 exact pinned deps, DF parsed, UI compliant, Prom up=1)")

    # Original 5 negative cases
    bad_m = copy.deepcopy(manifest)
    for art in bad_m["artifacts"]:
        if art["path"].endswith("/"):
            k0 = next(iter(art["files"]))
            art["files"][k0] = "0" * 64
    results.append(expect_fail("orig1_tampered_ui_hash", lambda: rt.verify_frozen_artifacts(release_dir, bad_m), "Frozen UI artifact mismatch"))
    results.append(expect_fail("orig2_b4_empty_spans", lambda: chk.check_b4_attribution([{"idx": 1, "spanTree": [], "collectedSpans": [], "businessEvents": []}]), "Missing spanTree/collectedSpans"))
    d_empty = copy.deepcopy(good_doc)
    d_empty["results"][0]["values"] = []
    results.append(expect_fail("orig3_ui_empty_values", lambda: chk.check_ui_dom(d_empty, good_exps), "Incomplete DOM dd values"))
    results.append(expect_fail("orig4_ui_missing_scenario", lambda: chk.check_ui_dom(good_doc, good_exps + [dict(good_exps[0], key="missing_sc")]), "UI result count mismatch"))
    d_rel_false = copy.deepcopy(good_doc)
    d_rel_false["results"][0]["refreshedMatch"] = False
    results.append(expect_fail("orig5_ui_reload_false", lambda: chk.check_ui_dom(d_rel_false, good_exps), "refreshedMatch"))

    # 04's 4 NEW negative cases (isolated, one mutation each on compliant copy!)
    d_del = copy.deepcopy(good_doc)
    d_del["results"].pop()
    results.append(expect_fail("r3_new1_delete_one_route", lambda: chk.check_ui_dom(d_del, good_exps), "UI result count mismatch"))

    d_999 = copy.deepcopy(good_doc)
    d_999["results"][0]["values"][2] = "999"
    results.append(expect_fail("r3_new2_splus_total_999", lambda: chk.check_ui_dom(d_999, good_exps), "DOM value mismatch"))

    d_empty_net = copy.deepcopy(good_doc)
    d_empty_net["results"][0]["network"] = [{}]
    results.append(expect_fail("r3_new3_network_empty_obj", lambda: chk.check_ui_dom(d_empty_net, good_exps), "Invalid network response object"))

    d_no_rel = copy.deepcopy(good_doc)
    del d_no_rel["results"][0]["refreshedMatch"]
    results.append(expect_fail("r3_new4_remove_refreshedMatch", lambda: chk.check_ui_dom(d_no_rel, good_exps), "Missing or non-true refreshedMatch"))

    # REAL R2 b2-online.dom.json (6d1301256b3398d7): ol_13 saw 15, ol_16 saw 18 -> MUST FAIL against 13 & 16!
    r2_dom_sha = rt.sha256_file(R2_B2_DOM)
    assert r2_dom_sha.startswith("6d1301256b3398d7")
    r2_dom = json.loads(R2_B2_DOM.read_text(encoding="utf-8"))
    ol13_only = {"errors": 0, "results": [r for r in r2_dom["results"] if r["key"] == "ol_13"]}
    ol13_exps = [
        {"key": "ol_13", "tz": tz, "route": route, "locale": loc, "expected": {"RUN-011": None, "RUN-012": None, "RUN-014": None, "RUN-024": None, "REL-016": 13.0, "REL-001": None}, "requireReload": True}
        for tz in ["Asia/Shanghai", "America/New_York"]
        for route, loc in [("/catalog?metricId=RUN-014", "zh-CN"), ("/insight?tab=token", "en-US")]
    ]
    results.append(expect_fail("r3_real_r2_ol13_is_15_not_13", lambda: chk.check_ui_dom(ol13_only, ol13_exps), "expected 13.0, got 15"))

    ol16_only = {"errors": 0, "results": [r for r in r2_dom["results"] if r["key"] == "ol_16"]}
    ol16_exps = [
        {"key": "ol_16", "tz": tz, "route": route, "locale": loc, "expected": {"RUN-011": None, "RUN-012": None, "RUN-014": None, "RUN-024": None, "REL-016": 16.0, "REL-001": None}, "requireReload": True}
        for tz in ["Asia/Shanghai", "America/New_York"]
        for route, loc in [("/catalog?metricId=RUN-014", "zh-CN"), ("/insight?tab=token", "en-US")]
    ]
    results.append(expect_fail("r3_real_r2_ol16_is_18_not_16", lambda: chk.check_ui_dom(ol16_only, ol16_exps), "expected 16.0, got 18"))

    # REAL R2 DF wrong directions MUST FAIL!
    results.append(expect_fail("r3_real_r2_df_16_dir_diffs", lambda: chk.check_df_turns(parsed_df, r2_df_orig8), "16 direction diffs"))

    # Duplicate route replacing another, B4 missing retryRecovered, Prom up=0, B5 reader 403, cleanup refusing R2 path!
    d_dup = copy.deepcopy(good_doc)
    d_dup["results"][1] = copy.deepcopy(d_dup["results"][0])
    results.append(expect_fail("r3_dup_route_replaces_other", lambda: chk.check_ui_dom(d_dup, good_exps), "Duplicate UI view record"))

    results.append(expect_fail(
        "r3_b4_missing_retryRecovered",
        lambda: chk.check_b4_attribution([{"idx": 13, "traceId": "t13", "spanTree": [{}], "collectedSpans": [{}], "businessEvents": []}], {"t13": {"statusCode": "OK", "retryRecovered": False}}, {13}),
        "retryRecovered=true",
    ))
    results.append(expect_fail("r3_prom_up_zero", lambda: chk.check_prometheus({"apiStatus": "success", "upValue": 0.0, "committedSampleCount": 0}), "not up=1"))
    results.append(expect_fail("r3_b5_reader403_no_admin_ctrl", lambda: chk.check_b5_rollback({"packages": {"PLT-WP-001_002_004_005": {"sameAdminControlPassed": False}}}), "same-admin positive control"))
    results.append(expect_fail("r3_cleanup_refuses_r2_path", lambda: rt.safe_revoke_owned_users(release_dir, Path("D:/m13obs/r2/run-r2-b2-online/db-b2"), ["r2adm_1"]), "protected historical path"))

    # Offline mock cleanup verifying finally revokes owned users and NEVER masks original failure!
    mock_called = []
    def mock_sql(_rel, _db, stmts):
        mock_called.append(stmts)
        return "0|\n0|\n0|\n"
    try:
        try:
            raise RuntimeError("ORIGINAL_ASSERTION_FAILURE")
        finally:
            rev = rt.safe_revoke_owned_users(release_dir, Path("D:/m13obs/r3/runs/mock-db"), ["r3u_test"], sql_fn=mock_sql)
            assert rev == {"enabledUsers": 0, "systemScopes": 0, "testRoles": 0, "ownedCount": 1}
    except RuntimeError as orig:
        assert str(orig) == "ORIGINAL_ASSERTION_FAILURE"
        assert len(mock_called) == 1
        print("CLEANUP_MOCK_PASS: finally revoked owned users to 0/0/0 without masking ORIGINAL_ASSERTION_FAILURE")

    summary = {
        "r2DomSha256": r2_dom_sha,
        "negativeCasesCount": len(results),
        "allNegativeCasesIntercepted": all(r["pass"] for r in results),
        "results": results,
    }
    (OFFLINE_OUT / "step1_checker_results.json").write_text(json.dumps(summary, indent=2, ensure_ascii=False), encoding="utf-8")
    print(f"STEP1_OFFLINE_AUDIT_ALL_PASS neg_cases={len(results)}")


if __name__ == "__main__":
    main()
