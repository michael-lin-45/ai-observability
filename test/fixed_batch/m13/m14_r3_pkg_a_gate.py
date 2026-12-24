"""M1.4-R3 Work Package A Offline Gate (A1 + A3 + A4 + A5 + A6 + 56-View Replay + WAL Replay + Driver AST Audit).

STRICTLY OFFLINE:
- Zero backend, browser, collector, prometheus, Redis, or DB connections.
- D:/m14obs/m14-r2a-20261224/ is strictly READ-ONLY.
- A2 inputs are sealed. CLI replays to stdout only, callers may capture the report.
- Retains all 43 prior R2-A gate cases and expands across A1/A3/A4/A5/A6.
"""
import ast
import copy
import hashlib
import json
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import m13_checkers as chk
import m13_runtime as rt
import m14_r3_cases_50 as c50r3
import run_m14_g1_fixed_pages as g1mod
import run_m14_g2_006_and_clock as g2mod

REPO = Path("D:/GitHub/ai-observability")
R2A_ROOT = Path("D:/m14obs/m14-r2a-20261224")
R3_ROOT = Path("D:/m14obs/m14-r3-05-20261224-a2")
# Exclusive new Review #17 run root so A/, A-d15/, and A-b1/ all remain untouched!
OUT_DIR = R3_ROOT  # legacy input fixture, never written
PRIOR_R3_A1_ROOT = Path("D:/m14obs/m14-r3-05-20261224-a1")
CATALOG_YAML = REPO / "observability/backend/src/main/resources/observability/metric-catalog-v1.yaml"
REV14_JSON = Path("D:/CodexScratch/agent-insight-poc/整改规划/成果/04-跨线评审与总计划/14附件-M1.4-R2修订版A独立复核数据.json")
REV15_MD = Path("D:/CodexScratch/agent-insight-poc/整改规划/成果/04-跨线评审与总计划/15-M1.4-R3工作包D独立复核与复用裁定.md")
REV15_JSON = Path("D:/CodexScratch/agent-insight-poc/整改规划/成果/04-跨线评审与总计划/15附件-M1.4-R3工作包D复核与复用索引.json")
REV16_MD = Path("D:/CodexScratch/agent-insight-poc/整改规划/成果/04-跨线评审与总计划/16-M1.4-R3工作包A独立复核与B包准入裁定.md")
REV16_JSON = Path("D:/CodexScratch/agent-insight-poc/整改规划/成果/04-跨线评审与总计划/16附件-M1.4-R3工作包A独立复核数据.json")
REV17_MD = Path("D:/CodexScratch/agent-insight-poc/整改规划/成果/04-跨线评审与总计划/17-M1.4-R3工作包A第一批复核与B-G2准入裁定.md")
REV17_JSON = Path("D:/CodexScratch/agent-insight-poc/整改规划/成果/04-跨线评审与总计划/17附件-M1.4-R3第一批复核与G2反例.json")
D_ROOT = Path("D:/m14obs/m14-r3-02-20261224-161224-7e14d9/D")
DF_MD = Path("D:/CodexScratch/agent-insight-poc/df/docs/tests/observability/agent-insight-poc-1222/phase3/逐次对账.md")
R1_TOK_DOM = Path("D:/m14obs/m14-20261224-r1/runs/g2-006-clock-token-4/tok_gen1_sealed.dom.json")
R2A_WAL_DIR = R2A_ROOT / "runs/g2-006-clock-token-5/tsdb/wal"


def expect_reject(name: str, expected_exc: type[Exception], must_contain: str, fn) -> dict:
    try:
        fn()
    except expected_exc as e:
        msg = str(e)
        if must_contain not in msg:
            raise AssertionError(
                f"Negative test {name} raised {type(e).__name__} but message {msg!r} lacked {must_contain!r}"
            )
        return {
            "case": name, "kind": "negative", "expectedError": expected_exc.__name__,
            "expectedContains": must_contain, "actualError": type(e).__name__, "actualMessage": msg, "passed": True,
        }
    except Exception as e:
        raise AssertionError(
            f"Negative test {name} raised WRONG exception {type(e).__name__}: {e} (expected {expected_exc.__name__})"
        )
    raise AssertionError(f"Negative self-test FAILED to reject: {name}")


def expect_pass(name: str, fn) -> dict:
    res = fn()
    out = {"case": name, "kind": "positive", "passed": True}
    if isinstance(res, dict):
        out["detail"] = res
    return out


def make_full_bound_ui_view():
    items = [
        {"id": "RUN-011", "source": "fixed-batch/online-r38-g50", "status": "FRESH", "value": 10.0},
        {"id": "RUN-012", "source": "fixed-batch/online-r38-g50", "status": "FRESH", "value": 3.0},
        {"id": "RUN-014", "source": "fixed-batch/online-r38-g50", "status": "FRESH", "value": 13.0},
        {"id": "RUN-024", "source": "fixed-batch/online-r38-g50", "status": "FRESH", "value": 13.0},
        {"id": "REL-016", "source": "fixed-batch/online-r38-g50", "status": "FRESH", "value": 1.0},
        {"id": "REL-001", "source": "fixed-batch/online-r38-g50", "status": "FRESH", "value": 1.0 / 60.0},
    ]
    pre = {
        "code": 200, "ts": 1798083100000, "requestTs": 1798083099900,
        "navId": 1, "requestId": "req-1-1",
        "systemKey": "m1-a", "appliedSystems": ["m1-a"],
        "pageUrl": "http://127.0.0.1:20813/catalog?metricId=RUN-014&lang=zh-CN",
        "window": {"from": "2026-12-25T01:00:00Z", "to": "2026-12-25T01:05:00Z", "step": "5m"},
        "items": copy.deepcopy(items),
    }
    post = copy.deepcopy(pre)
    post["ts"] = 1798083101500
    post["requestTs"] = 1798083101400
    post["navId"] = 2
    post["requestId"] = "req-2-2"
    doc = {
        "errors": 0,
        "results": [{
            "key": "tok_g1", "tz": "Asia/Shanghai", "route": "/catalog?metricId=RUN-014", "locale": "zh-CN",
            "values": ["10", "3", "13", "13", "1", "0.016667"],
            "valuesAfterReload": ["10", "3", "13", "13", "1", "0.016667"],
            "dom": "10 3 13 13 1 0.016667",
            "refreshedMatch": True,
            "network": [pre],
            "networkAfterReload": [post],
        }],
    }
    exp = [{
        "key": "tok_g1", "tz": "Asia/Shanghai", "route": "/catalog?metricId=RUN-014", "locale": "zh-CN",
        "expected": {"RUN-011": 10.0, "RUN-012": 3.0, "RUN-014": 13.0, "RUN-024": 13.0, "REL-016": 1.0, "REL-001": 1.0 / 60.0},
        "expectedSource": "fixed-batch/online-r38-g50",
        "expectedSystemKey": "m1-a",
        "expectedAppliedSystems": ["m1-a"],
        "expectedWindow": {"from": "2026-12-25T01:00:00Z", "to": "2026-12-25T01:05:00Z", "step": "5m"},
        "expectedRoute": "/catalog?metricId=RUN-014",
        "requireReload": True, "requirePostReloadNetwork": True, "requireNavBinding": True,
    }]
    return doc, exp


def replay_56_views_offline(rev14: dict) -> dict:
    """A3: Offline replay of ALL 56 metric DOM views from 14-attachment.views (13 DOM files)
    using the upgraded check_ui_dom — zero browser launched, zero modification to R2-A files."""
    views = rev14["views"]
    assert len(views) == 56, f"Expected 56 views in 14-attachment, got {len(views)}"
    by_file: dict[str, list[dict]] = {}
    for v in views:
        by_file.setdefault(v["file"], []).append(v)
    assert len(by_file) == 13, f"Expected 13 DOM files for 56 views, got {len(by_file)}"

    replayed = 0
    missing_fields_report = {"requestedMetricIdsAbsentInR2a": 0, "systemKeyNullWithAppliedSystems": 0}
    per_file_summary = []

    for rel_file, vlist in sorted(by_file.items()):
        dom_path = R2A_ROOT / rel_file
        doc = json.loads(dom_path.read_text(encoding="utf-8"))
        exps = []
        for idx, rec in enumerate(doc["results"]):
            v = vlist[idx]
            # Validate identity matches 14-attachment view entry
            assert rec["key"] == v["case"] and rec["locale"] == v["lang"] and rec["tz"] == v["tz"]
            exp_vals = {mid: v["values"][i] for i, mid in enumerate(chk.METRIC_ORDER)}
            exp_states = {mid: v["states"][i] for i, mid in enumerate(chk.METRIC_ORDER)}
            src_list = v["sources"]
            exp_src = src_list[0] if len(src_list) == 1 else src_list
            is_hidden = rec.get("fixedBatchPanelCount") == 0
            # Track absent optional fields in historical R2-A captures honestly
            for n in (rec.get("network") or []) + (rec.get("networkAfterReload") or []):
                if "requestedMetricIds" not in n:
                    missing_fields_report["requestedMetricIdsAbsentInR2a"] += 1
                    break
            if v["system"] is None and v["applied"]:
                missing_fields_report["systemKeyNullWithAppliedSystems"] += 1
            exps.append({
                "key": rec["key"], "tz": rec["tz"], "route": rec["route"], "locale": rec["locale"],
                "expected": exp_vals,
                "expectedStatus": exp_states,
                "expectedSource": exp_src,
                "requireConsistentBatchSource": (len(src_list) == 1),
                "expectedSystemKey": v["system"],
                "expectedAppliedSystems": v["applied"],
                "expectedWindow": v["window"],
                "expectedRoute": rec["route"],
                "expectHiddenPanel": is_hidden,
                "requireReload": True,
                "requirePostReloadNetwork": True,
                "requireNavBinding": True,
                "requireRequestTs": True,
                "requireReloadValues": not is_hidden,
            })
        chk.check_ui_dom(doc, exps)
        replayed += len(exps)
        per_file_summary.append({
            "file": rel_file,
            "sha256": rt.sha256_file(dom_path),
            "views": len(exps),
            "servedCount": doc.get("servedCount"),
            "errors": doc.get("errors"),
            "replayPassed": True,
        })

    # Also replay G5 bilingual trace-list DOM (14 rows across zh-CN / en-US)
    g5_dom_path = R2A_ROOT / "runs/g5-status-ui/g5-tracelist.dom.json"
    g5_doc = json.loads(g5_dom_path.read_text(encoding="utf-8"))
    assert g5_doc.get("errors") == 0
    for loc in ("zh-CN", "en-US"):
        assert len(g5_doc["locales"][loc]["rows"]) == 7

    assert replayed == 56
    return {
        "replayedMetricViews": replayed,
        "domFilesCount": len(per_file_summary),
        "g5BilingualRows": 14,
        "missingHistoricalFields": missing_fields_report,
        "files": per_file_summary,
    }


def audit_driver_ast_wiring() -> dict:
    """A6: Pure static AST verification proving all 6 real drivers parse cleanly and invoke upgraded chk.* checkers,
    plus verifying run_m14_g2_006_and_clock.main() routes through unified run_g2_workflow() calling all 5 G2 evaluators."""
    driver_requirements = {
        "run_m14_g1_fixed_pages.py": ["check_ui_dom", "check_cold_read_revocation"],
        "m14_g1_cache.py": ["load_catalog_canonical_names", "compute_real_metric_cache_key", "check_redis_cache_key_binding", "check_redis_pollution_plan"],
        "m14_g1_groups.py": ["check_df_turns", "check_df_cohort_integrity"],
        "run_m14_g2_006_and_clock.py": ["check_prometheus_first_scrape", "check_prometheus_phase_timeline", "parse_prometheus_wal_dir", "check_prometheus_wal_recovery", "check_ui_dom", "check_df_cohort_integrity", "check_cold_read_revocation"],
        "run_m14_g3_admission.py": ["check_logical_key_mapping", "check_cold_read_revocation"],
        "run_m14_g4_tx_recovery.py": ["check_concurrent_duplicate_outcomes", "check_conflict_single_variable", "check_session_conflict_outcomes", "check_precommit_zero_receipts", "check_response_boundaries"],
        "run_m14_g5_status_ui.py": ["check_b4_attribution", "check_stream_truncation_causality", "check_cold_read_revocation"],
        "run_m14_g6_security_rollback.py": ["check_rejection_endpoint_acl", "check_target_field_budget", "check_sentinel_rejection_envelope", "check_write_stop_distinct_from_reader_403", "check_three_state_rollback", "check_write_stop_evidence", "check_fact_content_digest", "check_w8_nonempty_rollback"],
    }
    base = REPO / "test/fixed_batch/m13"
    results = {}
    for fname, req_calls in driver_requirements.items():
        fpath = base / fname
        tree = ast.parse(fpath.read_text(encoding="utf-8"), filename=str(fpath))
        called = set()
        for node in ast.walk(tree):
            if isinstance(node, ast.Call) and isinstance(node.func, ast.Attribute):
                if isinstance(node.func.value, ast.Name) and node.func.value.id == "chk":
                    called.add(node.func.attr)
        missing = sorted(set(req_calls) - called)
        if missing:
            raise AssertionError(f"Driver {fname} missing required chk.* call sites: {missing} (found {sorted(called)})")
        entry = {
            "sha256": rt.sha256_file(fpath),
            "syntaxOk": True,
            "requiredCalls": req_calls,
            "verifiedCalls": sorted(called),
        }
        if fname == "run_m14_g2_006_and_clock.py":
            # Verify main() calls run_g2_workflow and run_g2_workflow calls all 5 G2 evaluators (incl. skipped_scrape_slots_ms)
            fn_map = {n.name: n for n in tree.body if isinstance(n, ast.FunctionDef)}
            main_calls = {n.func.id for n in ast.walk(fn_map["main"]) if isinstance(n, ast.Call) and isinstance(n.func, ast.Name)}
            wf_calls = {}
            for n in ast.walk(fn_map["run_g2_workflow"]):
                if isinstance(n, ast.Call) and isinstance(n.func, ast.Name):
                    wf_calls.setdefault(n.func.id, []).append(sorted(kw.arg for kw in n.keywords if kw.arg))
            assert "run_g2_workflow" in main_calls, f"main() must call run_g2_workflow, got {main_calls}"
            req_wf = {
                "validate_g2_run_paths", "evaluate_g2_first_scrape_from_range",
                "evaluate_g2_phase_timeline", "evaluate_g2_wal_recovery",
                "evaluate_g2_tc012_double_rev_barrier", "evaluate_g2_app004_utc_midnight",
            }
            missing_wf = sorted(req_wf - set(wf_calls.keys()))
            assert not missing_wf, f"run_g2_workflow missing calls: {missing_wf}"
            assert any("skipped_scrape_slots_ms" in kws for kws in wf_calls["evaluate_g2_wal_recovery"]), (
                f"evaluate_g2_wal_recovery in run_g2_workflow must pass skipped_scrape_slots_ms: {wf_calls['evaluate_g2_wal_recovery']}"
            )
            entry["unifiedWorkflowVerified"] = {"mainCalls": sorted(main_calls), "workflowEvaluatorCalls": {k: wf_calls[k] for k in sorted(req_wf)}}
        results[fname] = entry
    return results


def replay() -> dict:
    rev14 = json.loads(REV14_JSON.read_text(encoding="utf-8"))
    ledger = c50r3.build_r3_ledger()
    tests = []

    # ========================================================================
    # SECTION 1: ALL 43 ORIGINAL R2-A GATE CASES (100% RETAINED)
    # ========================================================================
    d_ok, e_ok = make_full_bound_ui_view()
    tests.append(expect_pass("pos_ui_bound_same_values_newer_ts_and_nav", lambda: chk.check_ui_dom(d_ok, e_ok)))

    r1_tok = json.loads(R1_TOK_DOM.read_text(encoding="utf-8"))
    r1_one = copy.deepcopy(r1_tok["results"][0])
    tests.append(expect_reject(
        "neg_ui_missing_request_system_and_window_fields",
        chk.MissingRequestContextError, "Missing systemKey/appliedSystems",
        lambda: chk.check_ui_dom({"errors": 0, "results": [r1_one]}, [{
            "key": r1_one["key"], "tz": r1_one["tz"], "route": r1_one["route"], "locale": r1_one["locale"],
            "expected": {"RUN-011": 10.0, "RUN-012": 3.0, "RUN-014": 13.0, "RUN-024": 13.0, "REL-016": 1.0, "REL-001": 1.0 / 60.0},
            "expectedSource": "fixed-batch/online-r38-g50",
            "expectedSystemKey": "other-sys",
            "expectedWindow": {"from": "1990-01-01T00:00:00Z", "to": "1990-01-01T00:05:00Z", "step": "5m"},
            "requireReload": True, "requirePostReloadNetwork": True,
        }]),
    ))

    d_b1, e_b1 = make_full_bound_ui_view()
    d_b1["results"][0]["networkAfterReload"][0]["appliedSystems"] = ["m1-b"]
    tests.append(expect_reject("neg_blindspot1_applied_systems_mismatch_on_reload", chk.RequestContextMismatchError, "appliedSystems mismatch", lambda: chk.check_ui_dom(d_b1, e_b1)))

    d_b2, e_b2 = make_full_bound_ui_view()
    d_b2["results"][0]["network"][0]["pageUrl"] = "http://127.0.0.1:20813/catalog?metricId=RUN-0140&lang=zh-CN"
    tests.append(expect_reject("neg_blindspot2_route_query_substring_run0140", chk.RequestContextMismatchError, "query param 'metricId' mismatch", lambda: chk.check_ui_dom(d_b2, e_b2)))

    d_b2n, e_b2n = make_full_bound_ui_view()
    d_b2n["results"][0]["networkAfterReload"][0]["navId"] = 1
    tests.append(expect_reject("neg_blindspot2b_stale_nav_id_in_reload_bucket", chk.ReloadStaleError, "navId did not advance", lambda: chk.check_ui_dom(d_b2n, e_b2n)))

    d_b3, e_b3 = make_full_bound_ui_view()
    for net in (d_b3["results"][0]["network"][0], d_b3["results"][0]["networkAfterReload"][0]):
        for it in net["items"]:
            it["source"] = "fixed-batch/online-r999-g999"
    e_b3[0].pop("expectedSource")
    e_b3[0]["expectedSourcePrefix"] = "fixed-batch/online-"
    tests.append(expect_reject("neg_blindspot3_both_pre_and_post_r999_g999_prefix_only_rejected", chk.SourceMismatchError, "Missing pre-locked exact expectedSource", lambda: chk.check_ui_dom(d_b3, e_b3)))

    d_b3e, e_b3e = make_full_bound_ui_view()
    for net in (d_b3e["results"][0]["network"][0], d_b3e["results"][0]["networkAfterReload"][0]):
        for it in net["items"]:
            it["source"] = "fixed-batch/online-r999-g999"
    tests.append(expect_reject("neg_blindspot3b_both_pre_and_post_r999_g999_exact_source", chk.SourceMismatchError, "Exact source mismatch", lambda: chk.check_ui_dom(d_b3e, e_b3e)))

    d_sys, e_sys = make_full_bound_ui_view()
    e_sys[0]["expectedSystemKey"] = "wrong-sys"
    tests.append(expect_reject("neg_ui_wrong_system_key", chk.RequestContextMismatchError, "systemKey mismatch", lambda: chk.check_ui_dom(d_sys, e_sys)))

    d_win, e_win = make_full_bound_ui_view()
    e_win[0]["expectedWindow"]["from"] = "1990-01-01T00:00:00Z"
    tests.append(expect_reject("neg_ui_wrong_1990_window", chk.RequestContextMismatchError, "window.from mismatch", lambda: chk.check_ui_dom(d_win, e_win)))

    d_mix, e_mix = make_full_bound_ui_view()
    d_mix["results"][0]["network"][0]["items"][1]["source"] = "fixed-batch/online-r39-g51"
    e_mix[0]["requireExactSource"] = False
    e_mix[0].pop("expectedSource")
    e_mix[0]["expectedSourcePrefix"] = "fixed-batch/online-"
    tests.append(expect_reject("neg_ui_mixed_versions_in_batch", chk.SourceMismatchError, "Mixed source versions", lambda: chk.check_ui_dom(d_mix, e_mix)))

    d_cp, e_cp = make_full_bound_ui_view()
    d_cp["results"][0]["networkAfterReload"] = json.loads(json.dumps(d_cp["results"][0]["network"]))
    tests.append(expect_reject("neg_ui_json_roundtrip_stale_reload", chk.ReloadStaleError, "timestamp did not advance", lambda: chk.check_ui_dom(d_cp, e_cp)))

    d_nav, e_nav = make_full_bound_ui_view()
    d_nav["results"][0]["network"][0]["pageUrl"] = "http://127.0.0.1:20813/insight?tab=token"
    tests.append(expect_reject("neg_ui_wrong_navigation_url", chk.RequestContextMismatchError, "pageUrl path mismatch", lambda: chk.check_ui_dom(d_nav, e_nav)))

    valid_rb = {
        "batchSha256": "a" * 64, "forwardedKeys": 25,
        "sender": [
            ["recover", 0, 429, "backoff"], ["recover", 75000, 503, "backoff"], ["recover", 76000, 200, "unkeyed"],
            ["permanent", 0, 400, "permanent"], ["conflict", 0, 409, "conflict"], ["business_error", 0, 200, "business_error"],
            ["partial", 0, 200, "partial"], ["warning", 0, 200, "warning"], ["warning_proto", 0, 200, "warning"],
            ["partial_proto", 0, 200, "partial"], ["unkeyed", 0, 200, "unkeyed"],
            *[["exhausted", i * 1000, 503, "backoff"] for i in range(7)],
        ],
        "receiver": [
            ["recover", 0], ["recover", 75000], ["recover", 76000],
            ["permanent", 0], ["conflict", 0], ["business_error", 0],
            ["partial", 0], ["warning", 0], ["warning_proto", 0], ["partial_proto", 0], ["unkeyed", 0],
            *[["exhausted", i * 1000] for i in range(7)],
        ],
    }
    tests.append(expect_pass("pos_response_boundaries_valid", lambda: chk.check_response_boundaries(valid_rb, expected_batch_sha="a" * 64, expected_forward_keys=25)))
    tests.append(expect_reject("neg_rb_placeholder_exit0_uncalled", chk.ProtocolFixtureError, "Placeholder exit=0", lambda: chk.check_response_boundaries({"exit": 0})))
    tests.append(expect_reject("neg_rb_empty_dict", chk.ProtocolFixtureError, "Empty or non-dict", lambda: chk.check_response_boundaries({})))
    bad_perm = copy.deepcopy(valid_rb)
    bad_perm["sender"][3] = ["permanent", 0, 200, "backoff"]
    tests.append(expect_reject("neg_blindspot4_permanent_200_backoff", chk.ProtocolFixtureError, "Case 'permanent' contract violation", lambda: chk.check_response_boundaries(bad_perm)))
    bad_delta = copy.deepcopy(valid_rb)
    bad_delta["sender"][0][1] = 74000
    bad_delta["receiver"][0][1] = 74000
    bad_delta["sender"][1][1] = 75000
    bad_delta["receiver"][1][1] = 75000
    tests.append(expect_reject("neg_blindspot5_429_adjacent_delta_1s", chk.ProtocolFixtureError, "adjacent backoff violated", lambda: chk.check_response_boundaries(bad_delta)))
    tests.append(expect_reject("neg_rb_stale_batch_sha", chk.ProtocolFixtureError, "Stale or wrong batchSha256", lambda: chk.check_response_boundaries(valid_rb, expected_batch_sha="b" * 64)))

    healthy_ctrl = {"metricId": "BUS-015", "status": "FRESH", "source": "session-csat", "systemKey": "m1-a", "appliedSystems": ["m1-a"], "rangeSummary": {"value": 1.0}}
    failed_bus001 = {"metricId": "BUS-001", "status": "UNAVAILABLE", "source": "batch-query", "systemKey": "m1-a", "appliedSystems": ["m1-a"], "rangeSummary": None}
    drifted_src = {**healthy_ctrl, "source": "other-source"}
    tests.append(expect_pass("pos_independent_control_metric_bus015_session_csat", lambda: chk.check_control_metric_healthy(healthy_ctrl, healthy_ctrl, healthy_ctrl, 1.0, expected_metric_id="BUS-015", expected_source="session-csat", expected_system_key="m1-a")))
    tests.append(expect_reject("neg_control_metric_bus001_unavailable", chk.ControlMetricError, "degraded in phase during", lambda: chk.check_control_metric_healthy(healthy_ctrl, failed_bus001, healthy_ctrl, 1.0, expected_source="session-csat")))
    tests.append(expect_reject("neg_blindspot6_control_source_drift", chk.ControlMetricError, "source mismatch in phase during", lambda: chk.check_control_metric_healthy(healthy_ctrl, drifted_src, healthy_ctrl, 1.0, expected_metric_id="BUS-015", expected_source="session-csat", expected_system_key="m1-a")))

    real_key = chk.compute_real_metric_cache_key("2026-12-12.1", "REL-016", "ai.agent.http.request.count", 1798070400000, 1798070700000, "5m", "c-tc005", ["c-tc005"])
    tests.append(expect_pass("pos_real_redis_fingerprint_key", lambda: chk.check_redis_cache_key_binding(real_key, real_key)))
    tests.append(expect_reject("neg_fake_hand_assembled_redis_key", chk.CacheKeyMismatchError, "Redis cache key mismatch", lambda: chk.check_redis_cache_key_binding("metrics:query:c-tc005:REL-016:5m", real_key)))

    p_before = {"apiStatus": "success", "upValue": 1.0, "committedSampleCount": 3, "businessMetricName": "workbuddy:metric:window_value", "businessSeriesCount": 1, "businessSampleValue": 9.0, "sampleTimestamp": 1000.0, "rawSampleTimestamp": 995.0, "businessLabels": {"metric_id": "RUN-011", "system_key": "m1-a"}}
    p_after_ok = {**p_before, "sampleTimestamp": 1060.0, "rawSampleTimestamp": 1055.0}
    p_after_stale_raw = {**p_before, "sampleTimestamp": 1060.0, "rawSampleTimestamp": 995.0}
    p_before_no_raw = {k: v for k, v in p_before.items() if k != "rawSampleTimestamp"}
    p_after_no_raw = {k: v for k, v in p_after_ok.items() if k != "rawSampleTimestamp"}
    tests.append(expect_pass("pos_prom_dual_raw_and_rule_recovery", lambda: chk.check_prometheus_recovery(p_before, p_after_ok, 9.0, restart_boundary_ts=1040.0, expected_labels={"metric_id": "RUN-011", "system_key": "m1-a"})))
    tests.append(expect_reject("neg_prom_stale_raw_timestamp", chk.PromStaleSampleError, "rawSampleTimestamp", lambda: chk.check_prometheus_recovery(p_before, p_after_stale_raw, 9.0, restart_boundary_ts=1040.0)))
    tests.append(expect_reject("neg_blindspot7_missing_raw_sample_timestamp_both", chk.PromStaleSampleError, "Missing required rawSampleTimestamp", lambda: chk.check_prometheus_recovery(p_before_no_raw, p_after_no_raw, 9.0, restart_boundary_ts=1040.0)))

    tests.append(expect_pass("pos_rejection_endpoint_acl", lambda: chk.check_rejection_endpoint_acl({"endpoint": "/api/v1/admin/metric-rejections", "authorizedControlHttp": 200, "revokedDomainHttp": 403})))
    tests.append(expect_reject("neg_rejection_wrong_route_404", chk.RejectionEndpointError, "Invalid rejection ledger endpoint", lambda: chk.check_rejection_endpoint_acl({"endpoint": "/api/v1/metrics/rejections", "authorizedControlHttp": 404, "revokedDomainHttp": 404})))

    tests.append(expect_pass("pos_target_field_budget_128b_retain", lambda: chk.check_target_field_budget({"targetFieldName": "operation_name", "maxBytes": 128, "policy": "retain", "observedTargetValue": "a" * 128, "restrictedSentinelLeaked": False})))
    tests.append(expect_pass("pos_target_field_budget_128b_truncate", lambda: chk.check_target_field_budget({"targetFieldName": "operation_name", "maxBytes": 128, "policy": "truncate", "inputBytes": 129, "observedTargetValue": "a" * 128, "restrictedSentinelLeaked": False})))
    tests.append(expect_pass("pos_target_field_budget_reject", lambda: chk.check_target_field_budget({"targetFieldName": "metric.name", "maxBytes": 128, "policy": "reject", "observedTargetValue": None, "persistedCount": 0, "restrictedSentinelLeaked": False})))
    tests.append(expect_reject("neg_side_field_only_budget", chk.TargetFieldBudgetError, "side-field check insufficient", lambda: chk.check_target_field_budget({"allowedRetained": True, "noCorruptUtf8": True})))
    tests.append(expect_reject("neg_blindspot8a_129b_in_128b_field", chk.TargetFieldBudgetError, "exceeded UTF-8 byte budget: 129B > maxBytes=128B", lambda: chk.check_target_field_budget({"targetFieldName": "operation_name", "maxBytes": 128, "policy": "retain", "observedTargetValue": "a" * 129, "restrictedSentinelLeaked": False})))
    tests.append(expect_reject("neg_blindspot8b_missing_sentinel_verdict", chk.TargetFieldBudgetError, "missing explicit boolean restrictedSentinelLeaked", lambda: chk.check_target_field_budget({"targetFieldName": "operation_name", "maxBytes": 128, "policy": "retain", "observedTargetValue": "a" * 128})))

    tests.append(expect_pass("pos_w8_nonempty_4_states", lambda: chk.check_w8_nonempty_rollback({"obsTraceCount": 4, "stateMapping": {"UNSET": "UNSET", "WAITING_USER": "WAITING_USER", "ERROR": "ERROR", "OK": "OK"}})))
    tests.append(expect_reject("neg_w8_empty_db_rollback", chk.RollbackEvidenceError, ">=4 non-empty traces", lambda: chk.check_w8_nonempty_rollback({"obsTraceCount": 0, "catalogCount": 93})))
    tests.append(expect_reject("neg_blindspot9_w8_all_four_mapped_to_ok", chk.RollbackEvidenceError, "must map to ERROR/failed", lambda: chk.check_w8_nonempty_rollback({"obsTraceCount": 4, "stateMapping": {"UNSET": "OK", "WAITING_USER": "OK", "ERROR": "OK", "OK": "OK"}})))
    tests.append(expect_reject("neg_blindspot9b_w8_unset_mapped_to_ok", chk.RollbackEvidenceError, "illegally collapsed to OK/normal", lambda: chk.check_w8_nonempty_rollback({"obsTraceCount": 4, "stateMapping": {"UNSET": "OK", "WAITING_USER": "WAITING_USER", "ERROR": "ERROR", "OK": "OK"}})))
    tests.append(expect_pass("pos_fact_content_digest_equal", lambda: chk.check_fact_content_digest("c" * 64, "c" * 64)))
    tests.append(expect_reject("neg_fact_count_only_instead_of_digest", chk.RollbackEvidenceError, "Invalid SHA-256 fact content digest", lambda: chk.check_fact_content_digest("3", "3")))

    tests.append(expect_reject("neg_mutate_r1_historical_root", PermissionError, "Refusing to mutate protected historical path", lambda: rt.assert_mutable_path(Path("D:/m14obs/m14-20261224-r1/runs/g2-006-clock-token-4/db-g2"), allowed_root=R3_ROOT)))
    tests.append(expect_reject("neg_mutate_r2_step1_historical_root", PermissionError, "Refusing to mutate protected historical path", lambda: rt.assert_mutable_path(Path("D:/m14obs/m14-r2-20261224-r1/offline"), allowed_root=R3_ROOT)))
    new_root = Path("D:/m14obs/m14-r3-05-20261224-virtual18")
    tests.append(expect_pass("pos_mutable_r3_root", lambda: rt.assert_mutable_path(new_root / "test-output", allowed_root=new_root)))
    assert len(tests) == 43

    # ========================================================================
    # SECTION 2: A1 DATA-DRIVEN PROMOTION REFUSAL SUITE (9 CASES)
    # ========================================================================
    all_50_ids = [r["id"] for r in ledger["rows"]]
    base_spec = {"id": "PLT-TC-001", "requiredEvidenceKeys": ["first_scrape_20", "cold_read_20"], "requiredSubassertions": ["s1", "s2"]}
    base_ev = {"releaseId": "m14-20261224-r2", "batchExit": 0, "evidenceKeys": ["first_scrape_20", "cold_read_20"], "passedSubassertions": ["s1", "s2"]}
    tests.append(expect_pass("pos_a1_promotion_all_conditions_met", lambda: {"status": chk.evaluate_case_promotion(base_spec, base_ev, all_case_ids=all_50_ids)}))
    tests.append(expect_reject("neg_a1_wrong_candidate_r1", chk.PromotionGateError, "Candidate releaseId mismatch", lambda: chk.evaluate_case_promotion(base_spec, {**base_ev, "releaseId": "m14-20261224-r1"}, all_case_ids=all_50_ids)))
    tests.append(expect_reject("neg_a1_duplicate_or_missing_50_ids", chk.PromotionGateError, "Invalid 50-case denominator", lambda: chk.evaluate_case_promotion(base_spec, base_ev, all_case_ids=all_50_ids[:49])))
    tests.append(expect_reject("neg_a1_missing_evidence_key", chk.PromotionGateError, "Missing required evidence keys", lambda: chk.evaluate_case_promotion(base_spec, {**base_ev, "evidenceKeys": ["first_scrape_20"]}, all_case_ids=all_50_ids)))
    tests.append(expect_reject("neg_a1_stale_output", chk.PromotionGateError, "Stale evidence output rejected", lambda: chk.evaluate_case_promotion(base_spec, {**base_ev, "staleOutput": True}, all_case_ids=all_50_ids)))
    tests.append(expect_reject("neg_a1_nonzero_exit_whole_batch_pass", chk.PromotionGateError, "Non-zero batch exit", lambda: chk.evaluate_case_promotion(base_spec, {**base_ev, "batchExit": 1, "claimWholeBatchPass": True}, all_case_ids=all_50_ids)))
    tests.append(expect_reject("neg_a1_primary_evidence_conflict", chk.PromotionGateError, "Conflicting primary evidence", lambda: chk.evaluate_case_promotion(base_spec, {**base_ev, "primaryEvidenceConflict": True}, all_case_ids=all_50_ids)))
    tests.append(expect_reject("neg_a1_incomplete_subassertions", chk.PromotionGateError, "Incomplete required sub-assertions", lambda: chk.evaluate_case_promotion(base_spec, {**base_ev, "passedSubassertions": ["s1"]}, all_case_ids=all_50_ids)))
    joint_spec = {"id": "INT-TC-001", "requiredEvidenceKeys": ["ref"], "requiredSubassertions": ["j"], "jointDependencies": ["PLT-TC-001", "PLT-TC-006"]}
    tests.append(expect_reject("neg_a1_unclosed_joint_dependency", chk.PromotionGateError, "unclosed dependencies: ['PLT-TC-006']", lambda: chk.evaluate_case_promotion(joint_spec, {**base_ev, "evidenceKeys": ["ref"], "passedSubassertions": ["j"]}, all_case_ids=all_50_ids, case_statuses={"PLT-TC-001": "PASS", "PLT-TC-006": "BLOCKED"})))

    # ========================================================================
    # SECTION 3: A3 THREE NEW UI LEAK FIXES + UNRELATED POSITIVE CONTROL
    # ========================================================================
    # A3-neg1: same nav/target appended last response with only 5 items -> REJECTED!
    d_a3_5, e_a3_5 = make_full_bound_ui_view()
    bad5 = copy.deepcopy(d_a3_5["results"][0]["networkAfterReload"][0])
    bad5["requestId"] = "req-2-3"
    bad5["requestTs"] += 100
    bad5["ts"] += 100
    bad5["items"] = bad5["items"][:5]
    d_a3_5["results"][0]["networkAfterReload"].append(bad5)
    tests.append(expect_reject("neg_a3_post_latest_missing_item_5_of_6", chk.CheckerError, "metric set/length mismatch", lambda: chk.check_ui_dom(d_a3_5, e_a3_5)))

    # A3-neg2: valuesAfterReload mutated to six '999' while refreshedMatch=True -> REJECTED!
    d_a3_999, e_a3_999 = make_full_bound_ui_view()
    d_a3_999["results"][0]["valuesAfterReload"] = ["999", "999", "999", "999", "999", "999"]
    d_a3_999["results"][0]["refreshedMatch"] = True
    tests.append(expect_reject("neg_a3_post_displayed_wrong_999_flag_true", chk.ValueMismatchError, "DOM value mismatch (afterReload)", lambda: chk.check_ui_dom(d_a3_999, e_a3_999)))

    # A3-neg3: reload requestTs predates initial requestTs -> REJECTED!
    d_a3_ts, e_a3_ts = make_full_bound_ui_view()
    d_a3_ts["results"][0]["networkAfterReload"][0]["requestTs"] = d_a3_ts["results"][0]["network"][0]["requestTs"] - 500
    tests.append(expect_reject("neg_a3_post_request_predates_first", chk.ReloadStaleError, "requestTs predates pre-reload", lambda: chk.check_ui_dom(d_a3_ts, e_a3_ts)))

    # A3-pos: subsequent unrelated non-fixed-batch overview request (different window, 0 items) does NOT interfere!
    d_a3_unrel, e_a3_unrel = make_full_bound_ui_view()
    unrelated_req = {
        "code": 200, "ts": 1798083102500, "requestTs": 1798083102400, "navId": 2, "requestId": "req-2-99",
        "systemKey": "m1-a", "appliedSystems": ["m1-a"],
        "pageUrl": "http://127.0.0.1:20813/catalog?metricId=RUN-014&lang=zh-CN",
        "window": {"from": "2026-12-24T04:00:00Z", "to": "2026-12-24T05:00:00Z", "step": "5m"},
        "requestedMetricIds": ["BUS-001", "RUN-001"],
        "items": [],
    }
    d_a3_unrel["results"][0]["networkAfterReload"].append(unrelated_req)
    tests.append(expect_pass("pos_a3_unrelated_subsequent_request_ignored", lambda: chk.check_ui_dom(d_a3_unrel, e_a3_unrel)))

    # ========================================================================
    # SECTION 4: A4 REAL WAL PARSE + G2 SAMPLING NEGATIVE/POSITIVE SUITE
    # ========================================================================
    wal_parsed = chk.parse_prometheus_wal_dir(R2A_WAL_DIR)
    assert wal_parsed["files"] == rev14["promWal"]["files"]
    assert wal_parsed["series"] == rev14["promWal"]["series"]
    assert wal_parsed["samples"] == rev14["promWal"]["samples"]
    tests.append(expect_pass("pos_a4_independent_wal_decode_matches_14att_exact", lambda: {"files": 2, "series": 15, "samples": 30}))

    # Real WAL Negative #1: P001 WAL #6 (REL-016 raw) & #14 (REL-016 rule) are 3.0, NOT 20.0 -> REJECTED!
    wal_p001_raw = [{**s, "labels": wal_parsed["series"][str(s["ref"])]} for s in wal_parsed["samples"] if s["ref"] == 6]
    wal_p001_rule = [{**s, "labels": wal_parsed["series"][str(s["ref"])]} for s in wal_parsed["samples"] if s["ref"] == 14]
    tests.append(expect_reject(
        "neg_a4_real_wal_p001_first_scrape_3_not_20",
        chk.ValueMismatchError, "expected 20.0, got 3.0",
        lambda: chk.check_prometheus_first_scrape(wal_p001_raw, wal_p001_rule, 20.0, {"metric_id": "REL-016", "system_key": "m1-a", "window": "5m", "statistic": "value"}),
    ))

    # Real WAL Negative #2: P006 WAL has new rule (#12 @ 1798091554982) but ONLY old raw (#4 max 1798091516086 <= 1798091554370.7783) -> REJECTED!
    restart_boundary_ms = 1798091554370.7783
    valid_r2a_slots = [1798091531086, 1798091546086]
    tests.append(expect_reject(
        "neg_a4_real_wal_p006_rule_new_raw_old",
        chk.PromStaleSampleError, "No post-restart raw sample in WAL",
        lambda: chk.check_prometheus_wal_recovery(wal_parsed, "RUN-011", "m1-a", 9.0, restart_boundary_ms, skipped_scrape_slots_ms=valid_r2a_slots),
    ))

    # Additional A4 negatives: instant query time, wrong window, pre-submitted phase increments, missing-point fill-with-1
    lbl_rel16 = {"metric_id": "REL-016", "system_key": "m1-a", "window": "5m", "statistic": "value"}
    lbl_rel16_raw = {**lbl_rel16, "__name__": "workbuddy_committed_window"}
    lbl_rel16_rule = {**lbl_rel16, "__name__": "workbuddy:metric:window_value"}
    trusted_zero_ok = {"rawValue": 0.0, "isMissingPoint": False}
    tests.append(expect_reject(
        "neg_a4_instant_query_time_spoofing",
        chk.PromStaleSampleError, "Instant query evaluation time",
        lambda: chk.check_prometheus_first_scrape(
            [{"timeMs": 1000, "value": 20.0, "labels": lbl_rel16_raw, "timestampSource": "instant_query_time"}, {"timeMs": 16000, "value": 20.0, "labels": lbl_rel16_raw}],
            [{"timeMs": 17000, "value": 20.0, "labels": lbl_rel16_rule}], 20.0, lbl_rel16,
        ),
    ))
    tests.append(expect_reject(
        "neg_a4_wrong_window_bounds",
        chk.PromStaleSampleError, "outside expected window",
        lambda: chk.check_prometheus_first_scrape(
            [{"timeMs": 1000, "value": 20.0, "labels": lbl_rel16_raw}, {"timeMs": 16000, "value": 20.0, "labels": lbl_rel16_raw}],
            [{"timeMs": 17000, "value": 20.0, "labels": lbl_rel16_rule}], 20.0, lbl_rel16, window_bounds_ms=(50000, 90000),
        ),
    ))
    tests.append(expect_reject(
        "neg_a4_phase_presubmitted_before_prom_start",
        chk.PromStaleSampleError, "injected before Prometheus started",
        lambda: chk.check_prometheus_phase_timeline(
            [{"injectedAtMs": 900, "increment": 2, "observedFirstRawValue": 2}, {"injectedAtMs": 910, "increment": 3}, {"injectedAtMs": 920, "increment": 4}],
            [2, 3, 4], prom_start_ms=1000, scrape_boundary_ms=1500, trusted_zero_baseline=trusted_zero_ok,
        ),
    ))
    tests.append(expect_reject(
        "neg_a4_phase_missing_point_filled_with_one",
        chk.PromStaleSampleError, "illegally filled missing point with 1",
        lambda: chk.check_prometheus_phase_timeline(
            [{"injectedAtMs": 1500, "increment": 2, "observedFirstRawValue": 2, "missingPointFilledWithOne": True}, {"injectedAtMs": 8500, "increment": 3}, {"injectedAtMs": 15500, "increment": 4}],
            [2, 3, 4], prom_start_ms=1000, scrape_boundary_ms=1500, trusted_zero_baseline=trusted_zero_ok,
        ),
    ))

    # A4 independent positive controls (live execution reserved for Package B)
    tests.append(expect_pass(
        "pos_a4_first_scrape_20_20_and_rule_20",
        lambda: chk.check_prometheus_first_scrape(
            [{"timeMs": 10000, "value": 20.0, "labels": lbl_rel16_raw}, {"timeMs": 25000, "value": 20.0, "labels": lbl_rel16_raw}],
            [{"timeMs": 26000, "value": 20.0, "labels": lbl_rel16_rule}],
            20.0, lbl_rel16, window_bounds_ms=(5000, 30000),
        ),
    ))
    tests.append(expect_pass(
        "pos_a4_phase_timeline_2_3_4_with_trusted_zero",
        lambda: chk.check_prometheus_phase_timeline(
            [{"injectedAtMs": 2000, "increment": 2, "observedFirstRawValue": 2.0}, {"injectedAtMs": 9000, "increment": 3}, {"injectedAtMs": 16000, "increment": 4}],
            [2, 3, 4], prom_start_ms=1000, scrape_boundary_ms=2000, trusted_zero_baseline=trusted_zero_ok,
        ),
    ))
    wal_good = copy.deepcopy(wal_parsed)
    wal_good["samples"].append({"segment": "00000001", "ref": 4, "timeMs": 1798091554500, "value": 9.0})
    tests.append(expect_pass(
        "pos_a4_wal_dual_raw_and_rule_recovery",
        lambda: chk.check_prometheus_wal_recovery(wal_good, "RUN-011", "m1-a", 9.0, restart_boundary_ms, skipped_scrape_slots_ms=valid_r2a_slots),
    ))

    # ========================================================================
    # SECTION 5: A5 CATALOG-BACKED REDIS CANONICAL NAME & POLLUTION SUITE
    # ========================================================================
    cat_names = chk.load_catalog_canonical_names(CATALOG_YAML)
    assert cat_names["RUN-014"] == "ai.agent.token.usage.total"
    assert cat_names["REL-016"] == "ai.agent.http.request.count"
    old_from_ms, old_to_ms = 1797991200000, 1797991500000  # 2026-12-23T02:00:00Z .. 02:05:00Z
    old_ns = "m13r2:g1-tc005-live"
    old_wrong_key = chk.compute_real_metric_cache_key("2026-12-12.1", "RUN-014", "ai.agent.token.total.count", old_from_ms, old_to_ms, "5m", "c-tc005", ["c-tc005"], namespace=old_ns)
    old_right_key = chk.compute_real_metric_cache_key("2026-12-12.1", "RUN-014", "ai.agent.token.usage.total", old_from_ms, old_to_ms, "5m", "c-tc005", ["c-tc005"], namespace=old_ns)
    assert old_wrong_key == rev14["redis"]["byDriverName"] and old_wrong_key.endswith("308614c8175d7bdcc0ec19c3a3c86e1c80a93309d0651bc0e337690c06172025")
    assert old_right_key == rev14["redis"]["byCatalogName"] and old_right_key.endswith("f8293d6c4e66dfcafbde6e7aec7ae4c927188cfdbd75d0570c9eea19880f7009")

    # Recorded Java cache key vectors, used only as offline checker fixtures.
    fixture0_java = 'm13r2:g1-tc005-live:metrics:query:f8293d6c4e66dfcafbde6e7aec7ae4c927188cfdbd75d0570c9eea19880f7009'
    dirty0_json = '{"metricId":"RUN-014","canonicalName":"ai.agent.token.usage.total","window":"5m","points":[{"timestamp":"2026-12-23T02:05:00Z","value":0.0,"count":null,"sum":null,"p50":null,"p95":null,"p99":null,"tags":{},"systemKey":"c-tc005","system_key":"c-tc005"}],"status":"FRESH","sourceUpdatedAt":"2026-12-24T11:51:14.532743300Z","freshnessSeconds":0,"source":"dirty-redis","thresholdStatus":"UNKNOWN","source_states":{}}'
    fixture777_java = 'm13r2:g1-tc005-live:metrics:query:510bfd91f9916033de37c7bf100cf4bfd5f5b558fe428c5e9d67e6311bbc2356'
    dirty777_json = '{"metricId":"REL-016","canonicalName":"ai.agent.http.request.count","window":"5m","points":[{"timestamp":"2026-12-23T02:05:00Z","value":777.0,"count":null,"sum":null,"p50":null,"p95":null,"p99":null,"tags":{},"systemKey":"c-tc005","system_key":"c-tc005"}],"status":"FRESH","sourceUpdatedAt":"2026-12-24T11:51:13.984416100Z","freshnessSeconds":0,"source":"dirty-redis","thresholdStatus":"UNKNOWN","source_states":{}}'
    rel016_key = chk.compute_real_metric_cache_key("2026-12-12.1", "REL-016", "ai.agent.http.request.count", old_from_ms, old_to_ms, "5m", "c-tc005", ["c-tc005"], namespace=old_ns)

    tests.append(expect_reject(
        "neg_a5_run014_wrong_canonical_name_308614c8_rejected",
        chk.CacheKeyMismatchError, "Canonical name mismatch for RUN-014",
        lambda: chk.check_redis_pollution_plan(CATALOG_YAML, "2026-12-12.1", "RUN-014", "ai.agent.token.total.count", old_wrong_key, old_from_ms, old_to_ms, "5m", "c-tc005", ["c-tc005"], old_ns, dirty0_json, dirty0_json, 0.0, 2050.0, 2050.0, java_witness_key=fixture0_java),
    ))
    tests.append(expect_reject(
        "neg_a5_run014_old_hash_308614c8_even_with_right_name",
        chk.CacheKeyMismatchError, "Redis cache key mismatch",
        lambda: chk.check_redis_pollution_plan(CATALOG_YAML, "2026-12-12.1", "RUN-014", "ai.agent.token.usage.total", old_wrong_key, old_from_ms, old_to_ms, "5m", "c-tc005", ["c-tc005"], old_ns, dirty0_json, dirty0_json, 0.0, 2050.0, 2050.0, java_witness_key=fixture0_java),
    ))
    tests.append(expect_reject(
        "neg_a5_missing_zero_readback_rejected",
        chk.CacheKeyMismatchError, "Missing Redis readback payload",
        lambda: chk.check_redis_pollution_plan(CATALOG_YAML, "2026-12-12.1", "RUN-014", "ai.agent.token.usage.total", old_right_key, old_from_ms, old_to_ms, "5m", "c-tc005", ["c-tc005"], old_ns, dirty0_json, None, 0.0, 2050.0, 2050.0, java_witness_key=fixture0_java),
    ))
    tests.append(expect_reject(
        "neg_a5_undecodable_substring_only_readback",
        chk.CacheKeyMismatchError, "Undecodable Redis readback JSON",
        lambda: chk.check_redis_pollution_plan(CATALOG_YAML, "2026-12-12.1", "REL-016", "ai.agent.http.request.count", rel016_key, old_from_ms, old_to_ms, "5m", "c-tc005", ["c-tc005"], old_ns, "not-json-777.0", dirty777_json, 777.0, 20.0, 20.0, java_witness_key=fixture777_java),
    ))
    tests.append(expect_reject(
        "neg_a5_wrong_granted_system_scope_dimension",
        chk.CacheKeyMismatchError, "Redis cache key mismatch",
        lambda: chk.check_redis_pollution_plan(CATALOG_YAML, "2026-12-12.1", "REL-016", "ai.agent.http.request.count", rel016_key, old_from_ms, old_to_ms, "5m", "c-tc005", ["c-tc005", "other-sys"], old_ns, dirty777_json, dirty777_json, 777.0, 20.0, 20.0, java_witness_key=fixture777_java),
    ))
    tests.append(expect_pass(
        "pos_a5_run014_catalog_name_f8293d6c_and_zero_decodable",
        lambda: chk.check_redis_pollution_plan(CATALOG_YAML, "2026-12-12.1", "RUN-014", "ai.agent.token.usage.total", old_right_key, old_from_ms, old_to_ms, "5m", "c-tc005", ["c-tc005"], old_ns, dirty0_json, dirty0_json, 0.0, 2050.0, 2050.0, java_witness_key=fixture0_java),
    ))
    tests.append(expect_pass(
        "pos_a5_rel016_catalog_name_and_777_decodable",
        lambda: chk.check_redis_pollution_plan(CATALOG_YAML, "2026-12-12.1", "REL-016", "ai.agent.http.request.count", rel016_key, old_from_ms, old_to_ms, "5m", "c-tc005", ["c-tc005"], old_ns, dirty777_json, dirty777_json, 777.0, 20.0, 20.0, java_witness_key=fixture777_java),
    ))

    # ========================================================================
    # SECTION 6: A6 C-GROUP & ROLLBACK NEGATIVE/POSITIVE SUITE
    # ========================================================================
    tests.append(expect_reject(
        "neg_a6_wrong_key_same_total",
        chk.ValueMismatchError, "Logical key set mismatch",
        lambda: chk.check_logical_key_mapping(["k1", "k2", "k3"], [
            {"logicalKey": "k1", "transportKey": "t1", "receiptOutcome": "COMMITTED"},
            {"logicalKey": "k2", "transportKey": "t2", "receiptOutcome": "COMMITTED"},
            {"logicalKey": "k999", "transportKey": "t3", "receiptOutcome": "COMMITTED"},
        ], expected_total=3),
    ))
    tests.append(expect_pass(
        "pos_a6_exact_logical_key_mapping",
        lambda: chk.check_logical_key_mapping(["k1", "k2", "k3"], [
            {"logicalKey": "k1", "transportKey": "t1", "receiptOutcome": "COMMITTED"},
            {"logicalKey": "k2", "transportKey": "t2", "receiptOutcome": "COMMITTED"},
            {"logicalKey": "k3", "transportKey": "t3", "receiptOutcome": "REJECTED"},
        ], expected_total=3),
    ))

    tests.append(expect_reject(
        "neg_a6_single_committed_pretending_19_duplicates",
        chk.ConcurrencyOutcomeError, "Unclassified concurrent attempt outcomes",
        lambda: chk.check_concurrent_duplicate_outcomes([{"outcome": "COMMITTED"}] + [{"outcome": "HTTP_200_ONLY"}] * 19),
    ))
    tests.append(expect_pass(
        "pos_a6_concurrent_1_committed_19_duplicate",
        lambda: chk.check_concurrent_duplicate_outcomes([{"outcome": "COMMITTED"}] + [{"outcome": "DUPLICATE"}] * 19),
    ))

    tests.append(expect_reject(
        "neg_a6_accepted_zero_pretending_conflict_classification",
        chk.ConcurrencyOutcomeError, "missing explicit conflict classification",
        lambda: chk.check_conflict_single_variable({"changedVariable": "value", "conflictReason": "ACCEPTED_ZERO", "accepted": 0}, {"changedVariable": "version", "conflictReason": "VERSION_CONFLICT", "accepted": 0}, 1, 7.0, 7.0, 9.0, 9.0),
    ))
    tests.append(expect_pass(
        "pos_a6_single_variable_conflicts_and_rev_plus1",
        lambda: chk.check_conflict_single_variable({"changedVariable": "value", "conflictReason": "VALUE_CONFLICT", "accepted": 0}, {"changedVariable": "version", "conflictReason": "VERSION_CONFLICT", "accepted": 0}, 1, 7.0, 7.0, 9.0, 9.0),
    ))

    tests.append(expect_reject(
        "neg_a6_metric_conflict_pretending_session_conflict",
        chk.ConcurrencyOutcomeError, "substituted non-session source",
        lambda: chk.check_session_conflict_outcomes({"sourceType": "metric_fact", "endpoint": "/v1/metrics", "outOfOrderRejected": True, "swappedEventRejected": True, "sameTextDuplicate200": True, "diffTextConflict409": True, "terminalBeforeStartRejected": True, "coldReadDelta": 0}),
    ))
    tests.append(expect_pass(
        "pos_a6_real_session_event_conflicts",
        lambda: chk.check_session_conflict_outcomes({"sourceType": "session_event", "endpoint": "/api/v1/sessions/events", "outOfOrderRejected": True, "swappedEventRejected": True, "sameTextDuplicate200": True, "diffTextConflict409": True, "terminalBeforeStartRejected": True, "coldReadDelta": 0}),
    ))

    tests.append(expect_reject(
        "neg_a6_manual_same_id_stream_disconnect_override",
        chk.StreamCausalityError, "manual state override",
        lambda: chk.check_stream_truncation_causality({"streamId": "t7", "observedHandlerStreamId": "t7", "truncationSource": "loopback_sse_drop", "manualStateOverride": True, "fakeCode2": False, "observedStatusCode": "UNSET", "incompleteSuccessCount": 0}),
    ))
    tests.append(expect_pass(
        "pos_a6_same_stream_truncation_causality",
        lambda: chk.check_stream_truncation_causality({"streamId": "t7", "observedHandlerStreamId": "t7", "truncationSource": "loopback_sse_drop", "manualStateOverride": False, "fakeCode2": False, "observedStatusCode": "UNSET", "incompleteSuccessCount": 0}),
    ))

    tests.append(expect_reject(
        "neg_a6_side_field_512_substituting_event_8192",
        chk.TargetFieldBudgetError, "Side-field proxy 'safe_projection.output_summary'",
        lambda: chk.check_event_8192_budget([
            {"targetFieldName": "safe_projection.output_summary", "maxBytes": 512, "policy": "retain", "inputBytes": 511, "observedTargetValue": "x" * 511, "restrictedSentinelLeaked": False},
            {"targetFieldName": "safe_projection.output_summary", "maxBytes": 512, "policy": "retain", "inputBytes": 512, "observedTargetValue": "x" * 512, "restrictedSentinelLeaked": False},
            {"targetFieldName": "safe_projection.output_summary", "maxBytes": 512, "policy": "reject", "inputBytes": 513, "observedTargetValue": None, "persistedCount": 0, "restrictedSentinelLeaked": False},
        ]),
    ))
    tests.append(expect_pass(
        "pos_a6_event_8192_3bounds_multibyte",
        lambda: chk.check_event_8192_budget([
            {"targetFieldName": "event.payload", "maxBytes": 8192, "policy": "retain", "inputBytes": 8191, "observedTargetValue": "a" * 8191, "restrictedSentinelLeaked": False},
            {"targetFieldName": "event.payload", "maxBytes": 8192, "policy": "retain", "inputBytes": 8192, "observedTargetValue": ("中" * 2730) + "ab", "multiByteUtf8": True, "restrictedSentinelLeaked": False},
            {"targetFieldName": "event.payload", "maxBytes": 8192, "policy": "truncate", "inputBytes": 8193, "observedTargetValue": "a" * 8192, "restrictedSentinelLeaked": False},
        ]),
    ))

    cov8 = ["systemKey", "metricId", "fingerprint", "value", "status", "version", "scope", "waitingState"]
    tests.append(expect_reject(
        "neg_a6_row_count_only_three_state_rollback",
        chk.RollbackEvidenceError, "row-count-only rejected",
        lambda: chk.check_three_state_rollback(
            {"contentSha256": "3", "coveredFields": cov8},
            {"contentSha256": "3", "coveredFields": cov8, "precisePanelHidden": True},
            {"contentSha256": "3", "coveredFields": cov8, "precisePanelVisible": True},
        ),
    ))
    tests.append(expect_pass(
        "pos_a6_three_state_rollback_8field_digest",
        lambda: chk.check_three_state_rollback(
            {"contentSha256": "d" * 64, "coveredFields": cov8},
            {"contentSha256": "d" * 64, "coveredFields": cov8, "precisePanelHidden": True},
            {"contentSha256": "d" * 64, "coveredFields": cov8, "precisePanelVisible": True},
        ),
    ))

    tests.append(expect_reject(
        "neg_a6_hardcoded_zero_new_receipts_placeholder",
        chk.RollbackEvidenceError, "Hardcoded boolean placeholder",
        lambda: chk.check_write_stop_evidence({
            "writeStopVerified": True, "writeStopEvidenceType": "ingest_writer_disabled_zero_new_receipts",
            "placeholderBooleanOnly": True, "writerHttpStatus": 401,
        }),
    ))
    tests.append(expect_reject(
        "neg_a6_reader_403_pretending_write_stop",
        chk.RollbackEvidenceError, "reader_403 cannot substitute",
        lambda: chk.check_write_stop_evidence({"writeStopVerified": True, "writeStopEvidenceType": "reader_403", "writerHttpStatus": 403}),
    ))
    tests.append(expect_pass(
        "pos_a6_real_write_stop_counters_and_restore_delta",
        lambda: chk.check_write_stop_evidence({
            "writeStopVerified": True, "writeStopEvidenceType": "ingest_writer_disabled_counters",
            "placeholderBooleanOnly": False, "writerHttpStatus": 401,
            "beforeReceipts": 3, "afterReceipts": 3, "beforeTrend": 0, "afterTrend": 0, "beforeConflicts": 0, "afterConflicts": 0,
            "restoreNewWindowNewKeyDelta": 1, "restoreOldBatchDelta": 0,
        }),
    ))

    # Protected R2-A historical root guard
    tests.append(expect_reject(
        "neg_a6_mutate_r2a_historical_root",
        PermissionError, "Refusing to mutate protected historical path",
        lambda: rt.assert_mutable_path(Path("D:/m14obs/m14-r2a-20261224/runs/g2-006-clock-token-5"), allowed_root=R3_ROOT),
    ))

    # ========================================================================
    # SECTION 7: REVIEW #15 §3 D-INTEGRATION & CHECKER CORRECTIONS (17 CASES)
    # ========================================================================
    assert rt.sha256_file(REV15_MD) == "aaa7eaaaf2cf6bc12a1dff2aa54c6908d2bb77ff6c0274baea7a62573cb74bc9"
    assert rt.sha256_file(REV15_JSON) == "2134ce9b237ea0c1140fd2b3a075a5656a16969eff33278c054288db12ce549e"
    assert rt.sha256_file(D_ROOT / "D-manifest.json") == "b09182fda17f58d973f883ab95344d5d1d6645bf56281f446a72dce67a4dbf20"
    assert rt.sha256_file(D_ROOT / "D-input-index.json") == "a3b2d9c7347a7cf9cdac605ffe84b2090969b97f43dc2737590c50a3a7565689"
    assert rt.sha256_file(D_ROOT / "D-source-ledger.json") == "775703a2ccc712fe2c6e9dd06afb9f1a37dbc4851bf2ebe50c8af9c8b02d3b57"
    assert rt.sha256_file(DF_MD) == "7c6cfa1f6d6f47a008cad45fce39ae3c1239228c6ad3d57415d33c1aa97fe9a9"
    d_input = json.loads((D_ROOT / "D-input-index.json").read_text(encoding="utf-8"))
    rev15 = json.loads(REV15_JSON.read_text(encoding="utf-8"))

    # 7.1 G6-5/6 sentinel envelope (rejects missing 'accepted' defaulting to 0 at G66S L378!)
    tests.append(expect_reject(
        "neg_d15_g6_missing_accepted_key_defaults_zero",
        chk.TargetFieldBudgetError, "missing explicit integer 'accepted' key",
        lambda: chk.check_sentinel_rejection_envelope(200, '{"data":{}}', "13800138999", 200, '{"reason":"RESTRICTED_METRIC_FIELD"}', persisted_delta=0),
    ))
    tests.append(expect_reject(
        "neg_d15_g6_missing_persisted_delta",
        chk.TargetFieldBudgetError, "explicit persisted_delta == 0",
        lambda: chk.check_sentinel_rejection_envelope(200, '{"data":{"accepted":0}}', "13800138999", 200, '{"reason":"RESTRICTED_METRIC_FIELD"}', persisted_delta=None),
    ))
    tests.append(expect_pass(
        "pos_d15_g6_explicit_sentinel_envelope",
        lambda: chk.check_sentinel_rejection_envelope(200, '{"data":{"accepted":0}}', "13800138999", 200, '{"reason":"RESTRICTED_METRIC_FIELD"}', persisted_delta=0),
    ))

    # 7.2 H02/TS pre-send witness separation (TS L83-115, L132-134)
    tests.append(expect_reject(
        "neg_d15_ts_discarded_witness_in_positive_mode",
        chk.TargetFieldBudgetError, "witness missing or discarded",
        lambda: chk.check_presend_witness({"mode": "positive_presend_guard", "witnessPresent": True, "witnessDiscarded": True, "checkedBeforeSend": True, "witnessPassed": True, "sentWhenCheckFailed": False, "wireDigestOnly": False, "firstDiskMappingPresent": True}),
    ))
    tests.append(expect_reject(
        "neg_d15_ts_sent_when_check_failed",
        chk.TargetFieldBudgetError, "sent despite failed pre-send check",
        lambda: chk.check_presend_witness({"mode": "positive_presend_guard", "witnessPresent": True, "witnessDiscarded": False, "checkedBeforeSend": True, "witnessPassed": False, "sentWhenCheckFailed": True, "wireDigestOnly": False, "firstDiskMappingPresent": True}),
    ))
    tests.append(expect_reject(
        "neg_d15_ts_wire_digest_only_no_first_disk",
        chk.TargetFieldBudgetError, "wire digest alone cannot promote",
        lambda: chk.check_presend_witness({"mode": "positive_presend_guard", "witnessPresent": True, "witnessDiscarded": False, "checkedBeforeSend": True, "witnessPassed": True, "sentWhenCheckFailed": False, "wireDigestOnly": True, "firstDiskMappingPresent": False}),
    ))
    tests.append(expect_reject(
        "neg_d15_receiver_neg_control_claiming_app_pass",
        chk.TargetFieldBudgetError, "cannot claim application-side pre-send PASS",
        lambda: chk.check_presend_witness({"mode": "receiver_negative_control", "claimAppPresendPass": True}),
    ))
    tests.append(expect_pass(
        "pos_d15_presend_guard_and_receiver_neg_separated",
        lambda: {
            "pos": chk.check_presend_witness({"mode": "positive_presend_guard", "witnessPresent": True, "witnessDiscarded": False, "checkedBeforeSend": True, "witnessPassed": True, "sentWhenCheckFailed": False, "wireDigestOnly": False, "firstDiskMappingPresent": True}),
            "neg": chk.check_presend_witness({"mode": "receiver_negative_control", "claimAppPresendPass": False}),
        },
    ))

    # 7.3 DF historical 8-turn direction ledger + mixed 6-turn cross-check + fixture misuse rejections
    df_parsed = chk.parse_df_phase3_md(DF_MD)
    assert [t["totalTokens"] for t in df_parsed["turns"]] == rev15["historical"]["turnTotals"]
    assert [df_parsed["mainInput"], df_parsed["mainOutput"]] == rev15["historical"]["answer"]
    assert [df_parsed["namingInput"], df_parsed["namingOutput"]] == rev15["historical"]["title"]
    assert [df_parsed["totalInput"], df_parsed["totalOutput"]] == rev15["historical"]["combined"]
    assert df_parsed["grandTotal"] == rev15["historical"]["total"]
    assert [m["success"] for m in d_input["historicalDF"]["mixed"]] == rev15["historical"]["mixed6SuccessFlags"]
    tests.append(expect_pass(
        "pos_d15_df_historical_8turn_and_mixed6_exact",
        lambda: chk.check_df_cohort_integrity({}, df_parsed),
    ))
    tests.append(expect_reject(
        "neg_d15_df_win6_chat_slice_as_mixed",
        chk.DfDirectionMismatchError, "chat-1..6 slice (df-win6) cannot substitute",
        lambda: chk.check_df_cohort_integrity({"chat1To6SliceUsedAsMixed": True}, df_parsed),
    ))
    tests.append(expect_reject(
        "neg_d15_df_zero14_cross_cohort_div14",
        chk.DfDirectionMismatchError, "zero14 rows cannot be divided across cohorts",
        lambda: chk.check_df_cohort_integrity({"syntheticZeroRowsDividedAcrossCohorts": True}, df_parsed),
    ))
    tests.append(expect_reject(
        "neg_d15_g1_min6_min3_substituting_orig_3_6_fail1",
        chk.ValueMismatchError, "minute-1(6)+minute-3(3) fixture cannot substitute",
        lambda: chk.check_df_cohort_integrity({"uniformMinute6And3UsedAsOriginal3And6": True}, df_parsed),
    ))
    tests.append(expect_reject(
        "neg_d15_g2_plus10s_substituting_utc_midnight",
        chk.ValueMismatchError, "+10s in-window points cannot substitute",
        lambda: chk.check_df_cohort_integrity({"inWindowPlus10sUsedAsUtcMidnight": True}, df_parsed),
    ))

    # 7.4 Real 8192B SpanEvent control location (OtlpParserService.java L1526-1555: otel.events / EVENT_BYTE_LIMIT) & input-echo rejection
    tests.append(expect_reject(
        "neg_d15_g6_input_echo_substituting_readback",
        chk.TargetFieldBudgetError, "used input_echo instead of actual storage readback",
        lambda: chk.check_target_field_budget({"targetFieldName": "safe_projection.output_summary", "maxBytes": 512, "policy": "retain", "observedTargetValue": "x" * 512, "valueSource": "input_echo", "restrictedSentinelLeaked": False}),
    ))
    tests.append(expect_reject(
        "neg_d15_event_8192_session_summary_8192_chars_proxy",
        chk.TargetFieldBudgetError, "Side-field proxy 'session_summary_8192_chars'",
        lambda: chk.check_event_8192_budget([
            {"targetFieldName": "session_summary_8192_chars", "maxBytes": 8192, "policy": "retain", "inputBytes": 8191, "observedTargetValue": "a" * 8191, "restrictedSentinelLeaked": False},
            {"targetFieldName": "session_summary_8192_chars", "maxBytes": 8192, "policy": "retain", "inputBytes": 8192, "observedTargetValue": "a" * 8192, "multiByteUtf8": True, "restrictedSentinelLeaked": False},
            {"targetFieldName": "session_summary_8192_chars", "maxBytes": 8192, "policy": "reject", "inputBytes": 8193, "observedTargetValue": None, "persistedCount": 0, "restrictedSentinelLeaked": False},
        ], require_sanitized_control_contract=True),
    ))
    tests.append(expect_reject(
        "neg_d15_event_8192_missing_event_byte_limit_reason",
        chk.TargetFieldBudgetError, "missing required rejectionReason='EVENT_BYTE_LIMIT'",
        lambda: chk.check_event_8192_budget([
            {"targetFieldName": "otel.events", "byteBasis": "sanitized_single_span_event_json", "maxBytes": 8192, "policy": "retain", "inputBytes": 8191, "observedTargetValue": "a" * 8191, "restrictedSentinelLeaked": False},
            {"targetFieldName": "otel.events", "byteBasis": "sanitized_single_span_event_json", "maxBytes": 8192, "policy": "retain", "inputBytes": 8192, "observedTargetValue": ("中" * 2730) + "ab", "multiByteUtf8": True, "restrictedSentinelLeaked": False},
            {"targetFieldName": "otel.events", "byteBasis": "sanitized_single_span_event_json", "maxBytes": 8192, "policy": "reject", "inputBytes": 8193, "observedTargetValue": None, "persistedCount": 0, "restrictedSentinelLeaked": False},
        ], require_sanitized_control_contract=True),
    ))
    tests.append(expect_pass(
        "pos_d15_real_otel_events_8192_sanitized_control_point",
        lambda: chk.check_event_8192_budget([
            {"targetFieldName": "otel.events", "byteBasis": "sanitized_single_span_event_json", "maxBytes": 8192, "policy": "retain", "inputBytes": 8191, "observedTargetValue": "a" * 8191, "restrictedSentinelLeaked": False},
            {"targetFieldName": "otel.events", "byteBasis": "sanitized_single_span_event_json", "maxBytes": 8192, "policy": "retain", "inputBytes": 8192, "observedTargetValue": ("中" * 2730) + "ab", "multiByteUtf8": True, "restrictedSentinelLeaked": False},
            {"targetFieldName": "otel.events", "byteBasis": "sanitized_single_span_event_json", "maxBytes": 8192, "policy": "reject", "inputBytes": 8193, "observedTargetValue": None, "persistedCount": 0, "rejectionReason": "EVENT_BYTE_LIMIT", "restrictedSentinelLeaked": False},
        ], require_sanitized_control_contract=True),
    ))

    # 7.5 Sealed D directory write-protection guard
    tests.append(expect_reject(
        "neg_d15_mutate_sealed_d_root",
        PermissionError, "Refusing to mutate protected historical path",
        lambda: rt.assert_mutable_path(D_ROOT / "D-manifest.json", allowed_root=R3_ROOT),
    ))
    assert len(tests) == 109

    # ========================================================================
    # SECTION 8: REVIEW #16 BATCH-1 FIXES & REAL DRIVER ENTRY VERIFICATION (20 CASES)
    # ========================================================================
    assert rt.sha256_file(REV16_MD) == "163614abe1c80a78cb44a82033818f6c878b372dfe8117050b19d2b05bdb972e"
    assert rt.sha256_file(REV16_JSON) == "97098ea71b49d2835277699ff33ec256e69b7e7f088c2265332047e27d0ff7e7"

    # 8.1 A1: Real ledger rows + authoritative 50-ID set + real build_r3_ledger promotion path
    real_row_001 = next(r for r in ledger["rows"] if r["id"] == "PLT-TC-001")
    fake_ids_999 = ["PLT-TC-999" if x == "PLT-TC-001" else x for x in all_50_ids]
    tests.append(expect_reject(
        "neg_r16_a1_no_evidence_keys_on_actual_row",
        chk.PromotionGateError, "Missing required evidence keys",
        lambda: c50r3.build_r3_ledger(candidate_promotions={
            "PLT-TC-001": {
                "releaseId": "m14-20261224-r2", "batchId": "b-g2-1", "batchExit": 0,
                "evidenceKeys": [], "passedSubassertions": list(real_row_001["requiredSubassertions"]),
            }
        }),
    ))
    tests.append(expect_reject(
        "neg_r16_a1_empty_spec_required_evidence_keys",
        chk.PromotionGateError, "missing non-empty requiredEvidenceKeys",
        lambda: chk.evaluate_case_promotion(
            {"id": "PLT-TC-001", "requiredEvidenceKeys": [], "requiredSubassertions": ["s1"]},
            {"releaseId": "m14-20261224-r2", "batchExit": 0, "evidenceKeys": [], "passedSubassertions": ["s1"]},
            all_case_ids=all_50_ids,
        ),
    ))
    tests.append(expect_reject(
        "neg_r16_a1_replace_real_case_with_PLT_TC_999",
        chk.PromotionGateError, "do not match authoritative 50-case set",
        lambda: chk.evaluate_case_promotion(
            {"id": "PLT-TC-999", "requiredEvidenceKeys": ["k1"], "requiredSubassertions": ["s1"]},
            {"releaseId": "m14-20261224-r2", "batchExit": 0, "evidenceKeys": ["k1"], "passedSubassertions": ["s1"]},
            all_case_ids=fake_ids_999,
        ),
    ))
    # Real in-memory artifact bytes + real SHA-256 resolver for A1 positive control (upgraded from format-only "a"*64 per Review #17 §3.1)
    a1_good_artifact_bytes = json.dumps({
        "releaseId": "m14-20261224-r2",
        "exitCode": 0,
        "pass": True,
        "sections": {
            "PLT-TC-001": {
                "pass": True,
                "pre_scrape_20_10trace_ui_cold": {"pass": True, "acceptedBeforeScrape": 20, "dbDistinctTraces": 10},
                "first_scrape_raw_20_20": {"pass": True, "rawCount": 2, "value": 20.0},
                "first_scrape_rule_20": {"pass": True, "ruleCount": 1, "value": 20.0},
            }
        },
    }, sort_keys=True).encode("utf-8")
    a1_good_sha = hashlib.sha256(a1_good_artifact_bytes).hexdigest()
    a1_mem_resolver = lambda p: a1_good_artifact_bytes if p == "mem://g2_summary.json" else None

    tests.append(expect_reject(
        "neg_r16_a1_cross_batch_splicing_rejected",
        chk.PromotionGateError, "cross-batch evidence splicing rejected",
        lambda: c50r3.build_r3_ledger(
            candidate_promotions={
                "PLT-TC-001": {
                    "releaseId": "m14-20261224-r2", "batchId": "b-g2-1", "batchExit": 0,
                    "evidenceKeys": list(real_row_001["requiredEvidenceKeys"]),
                    "passedSubassertions": list(real_row_001["requiredSubassertions"]),
                    "evidenceRecords": {
                        rk: {
                            "batchId": "other-batch" if i == 0 else "b-g2-1",
                            "exitCode": 0,
                            "locator": f"mem://g2_summary.json#sections.PLT-TC-001.{rk.split(':', 1)[1]}",
                            "sha256": a1_good_sha,
                        }
                        for i, rk in enumerate(real_row_001["requiredEvidenceKeys"])
                    },
                }
            },
            evidence_resolver=a1_mem_resolver,
        ),
    ))
    tests.append(expect_pass(
        "pos_r16_a1_real_ledger_apply_verified_promotions",
        lambda: c50r3.build_r3_ledger(
            candidate_promotions={
                "PLT-TC-001": {
                    "releaseId": "m14-20261224-r2", "batchId": "b-g2-1", "batchExit": 0,
                    "evidenceKeys": list(real_row_001["requiredEvidenceKeys"]),
                    "passedSubassertions": list(real_row_001["requiredSubassertions"]),
                    "evidenceRecords": {
                        rk: {
                            "batchId": "b-g2-1",
                            "exitCode": 0,
                            "locator": f"mem://g2_summary.json#sections.PLT-TC-001.{rk.split(':', 1)[1]}",
                            "sha256": a1_good_sha,
                        }
                        for rk in real_row_001["requiredEvidenceKeys"]
                    },
                }
            },
            evidence_resolver=a1_mem_resolver,
        )["promotionGateVerification"],
    ))

    # 8.2 A3: Request-level requestedMetricIds validation (rejects ['RUN-011'] & ['QLT-003'] even with 6-item response!)
    d_req1, e_req1 = make_full_bound_ui_view()
    d_req1["results"][0]["networkAfterReload"][0]["requestedMetricIds"] = ["RUN-011"]
    tests.append(expect_reject(
        "neg_r16_a3_requested_metric_ids_only_run011",
        chk.RequestContextMismatchError, "requestedMetricIds mismatch",
        lambda: chk.check_ui_dom(d_req1, e_req1),
    ))
    d_req2, e_req2 = make_full_bound_ui_view()
    d_req2["results"][0]["networkAfterReload"][0]["requestedMetricIds"] = ["QLT-003"]
    tests.append(expect_reject(
        "neg_r16_a3_disjoint_request_only_qlt003",
        chk.RequestContextMismatchError, "requestedMetricIds mismatch",
        lambda: chk.check_ui_dom(d_req2, e_req2),
    ))
    d_req_miss, e_req_miss = make_full_bound_ui_view()
    e_req_miss[0]["requireRequestedMetricIds"] = True
    tests.append(expect_reject(
        "neg_r16_a3_missing_requested_metric_ids_when_required",
        chk.MissingRequestContextError, "Missing requestedMetricIds",
        lambda: chk.check_ui_dom(d_req_miss, e_req_miss),
    ))
    d_req_sup, e_req_sup = make_full_bound_ui_view()
    d_req_sup["results"][0]["network"][0]["requestedMetricIds"] = list(chk.METRIC_ORDER) + ["QLT-003"]
    d_req_sup["results"][0]["networkAfterReload"][0]["requestedMetricIds"] = list(chk.METRIC_ORDER) + ["QLT-003"]
    e_req_sup[0]["requireRequestedMetricIds"] = True
    tests.append(expect_pass(
        "pos_r16_a3_requested_metric_ids_superset_with_qlt003",
        lambda: chk.check_ui_dom(d_req_sup, e_req_sup),
    ))

    # 8.3 A4 + REAL G2 Driver Offline Processing Entry Points (run_m14_g2_006_and_clock)
    tests.append(expect_reject(
        "neg_r16_a4_no_labels_rejected",
        chk.PromStaleSampleError, "Missing required labels dict",
        lambda: chk.check_prometheus_first_scrape(
            [{"timeMs": 20000, "value": 20.0}, {"timeMs": 35000, "value": 20.0}],
            [{"timeMs": 36000, "value": 20.0}], 20.0, lbl_rel16,
        ),
    ))
    tests.append(expect_reject(
        "neg_r16_a4_rule_precedes_first_raw_via_real_g2_driver",
        chk.PromStaleSampleError, "precedes first raw sample",
        lambda: g2mod.evaluate_g2_first_scrape_from_range(
            {"status": "success", "data": {"resultType": "matrix", "result": [{"metric": lbl_rel16_raw, "values": [[20.0, "20"], [35.0, "20"]]}]}},
            {"status": "success", "data": {"resultType": "matrix", "result": [{"metric": lbl_rel16_rule, "values": [[10.0, "20"]]}]}},
            20.0, lbl_rel16,
        ),
    ))
    tests.append(expect_reject(
        "neg_r16_a4_instant_vector_rejected_by_real_g2_driver",
        chk.PromStaleSampleError, "instant 'vector' rejected",
        lambda: g2mod.evaluate_g2_first_scrape_from_range(
            {"status": "success", "data": {"resultType": "vector", "result": [{"metric": lbl_rel16_raw, "value": [20.0, "20"]}]}},
            {"status": "success", "data": {"resultType": "matrix", "result": [{"metric": lbl_rel16_rule, "values": [[21.0, "20"]]}]}},
            20.0, lbl_rel16,
        ),
    ))
    wal_mix_1m_2m = {
        "series": {
            "1": {"__name__": "workbuddy_committed_window", "metric_id": "RUN-011", "system_key": "m1-a", "window": "1m", "statistic": "value"},
            "2": {"__name__": "workbuddy:metric:window_value", "metric_id": "RUN-011", "system_key": "m1-a", "window": "2m", "statistic": "value"},
        },
        "samples": [
            {"ref": 1, "timeMs": 1000, "value": 9.0}, {"ref": 2, "timeMs": 2000, "value": 9.0},
            {"ref": 1, "timeMs": 46000, "value": 9.0}, {"ref": 2, "timeMs": 47000, "value": 9.0},
        ],
    }
    tests.append(expect_reject(
        "neg_r16_a4_raw_1m_rule_2m_rejected_by_real_g2_driver",
        chk.PromStaleSampleError, "matching exact labels",
        lambda: g2mod.evaluate_g2_wal_recovery(wal_mix_1m_2m, "RUN-011", "m1-a", 9.0, restart_boundary_ms=40000.0, window="5m", statistic="value", skipped_scrape_slots_ms=[16000, 31000]),
    ))
    tests.append(expect_reject(
        "neg_r16_a4_real_r2a_wal_rejected_by_real_g2_driver",
        chk.PromStaleSampleError, "No post-restart raw sample in WAL",
        lambda: g2mod.evaluate_g2_wal_recovery(R2A_WAL_DIR, "RUN-011", "m1-a", 9.0, restart_boundary_ms=restart_boundary_ms, window="5m", statistic="value", skipped_scrape_slots_ms=valid_r2a_slots),
    ))
    tests.append(expect_reject(
        "neg_r16_a4_same_time_1001ms_rejected_by_real_g2_driver",
        chk.PromStaleSampleError, "not strictly increasing",
        lambda: g2mod.evaluate_g2_phase_timeline(
            [{"injectedAtMs": 1001, "increment": 2, "observedFirstRawValue": 2.0}, {"injectedAtMs": 1001, "increment": 3}, {"injectedAtMs": 1001, "increment": 4}],
            [2, 3, 4], prom_start_ms=1000, scrape_boundary_ms=1001, trusted_zero_baseline=trusted_zero_ok,
        ),
    ))
    tests.append(expect_reject(
        "neg_r16_a4_real_g2_driver_app004_plus10s_rejected",
        chk.ValueMismatchError, "+10s in-window",
        lambda: g2mod.evaluate_g2_app004_utc_midnight(
            [
                {"key": "k1", "sequence": 1, "eventTimeUtc": "2026-12-26T00:00:10Z"},
                {"key": "k3", "sequence": 3, "eventTimeUtc": "2026-12-26T00:10:10Z"},
                {"key": "k2", "sequence": 2, "eventTimeUtc": "2026-12-26T00:05:10Z"},
            ],
            pre_backfill_sealed=False, post_backfill_windows=[1.0, 1.0, 1.0], df_parsed_source=df_parsed,
        ),
    ))
    tests.append(expect_reject(
        "neg_r16_a4_real_g2_driver_tc012_mixed_rev_rejected",
        chk.SourceMismatchError, "did not reject mixed revision cleanly",
        lambda: g2mod.evaluate_g2_tc012_double_rev_barrier({
            "barrierPasses": 2, "barrierEnteredCount": 2,
            "revisionsObserved": [47, 48, 49],
            "inFlightStatus": "FRESH", "inFlightSource": "fixed-batch/online-r48-g50", "inFlightValue": 7.0,
            "watermarkBeforeMs": 1798243500000, "watermarkAfterMs": 1798243500000,
            "graceStartMs": 1798243500000, "commitAtMs": 1798243501000, "settledObservedAtMs": 1798243505000,
            "settledValue": 8.0,
        }),
    ))
    valid_tc012_obs = {
        "barrierPasses": 2, "barrierEnteredCount": 2,
        "revisionsObserved": [47, 48, 49],
        "inFlightStatus": "WAITING_EVALUATION", "inFlightSource": "fixed-batch/version-changed", "inFlightValue": None,
        "watermarkBeforeMs": 1798243500000, "watermarkAfterMs": 1798243500000,
        "graceStartMs": 1798243500000, "commitAtMs": 1798243501000, "settledObservedAtMs": 1798243509400,
        "settledValue": 8.0,
    }
    valid_app004_events = [
        {"key": "utc-k1", "sequence": 1, "eventTimeUtc": "2026-12-26T00:00:00Z"},
        {"key": "utc-k3", "sequence": 3, "eventTimeUtc": "2026-12-26T00:05:00.001Z"},
        {"key": "utc-k2", "sequence": 2, "eventTimeUtc": "2026-12-26T00:05:00Z"},
    ]
    tests.append(expect_pass(
        "pos_r16_a4_real_g2_driver_all_five_entry_points",
        lambda: {
            "firstScrape": g2mod.evaluate_g2_first_scrape_from_range(
                {"status": "success", "data": {"resultType": "matrix", "result": [{"metric": lbl_rel16_raw, "values": [[10.0, "20"], [25.0, "20"]]}]}},
                {"status": "success", "data": {"resultType": "matrix", "result": [{"metric": lbl_rel16_rule, "values": [[26.0, "20"]]}]}},
                20.0, lbl_rel16, window_bounds_ms=(5000, 30000),
            ),
            "phases": g2mod.evaluate_g2_phase_timeline(
                [{"injectedAtMs": 2000, "increment": 2, "observedFirstRawValue": 2.0}, {"injectedAtMs": 9000, "increment": 3}, {"injectedAtMs": 16000, "increment": 4}],
                [2, 3, 4], prom_start_ms=1000, scrape_boundary_ms=2000, trusted_zero_baseline=trusted_zero_ok,
            ),
            "wal": g2mod.evaluate_g2_wal_recovery(
                wal_good, "RUN-011", "m1-a", 9.0, restart_boundary_ms=restart_boundary_ms,
                window="5m", statistic="value", skipped_scrape_slots_ms=valid_r2a_slots,
            ),
            "app004": g2mod.evaluate_g2_app004_utc_midnight(
                valid_app004_events,
                pre_backfill_sealed=False, post_backfill_windows=[1.0, 1.0, 1.0],
            ),
            "tc012": g2mod.evaluate_g2_tc012_double_rev_barrier(valid_tc012_obs),
        },
    ))

    # 8.4 Output directory isolation (NO-WRITE dry_run=True probes through REAL G2 & G1 path validators!)
    tests.append(expect_reject(
        "neg_r16_path_A_as_allowed_root_rejected",
        PermissionError, "protected historical path",
        lambda: g2mod.validate_g2_run_paths(PRIOR_R3_A1_ROOT / "A", PRIOR_R3_A1_ROOT / "A/new-sub", allowed_root=PRIOR_R3_A1_ROOT / "A", dry_run=True),
    ))
    tests.append(expect_reject(
        "neg_r16_path_A_d15_as_allowed_root_rejected",
        PermissionError, "protected historical path",
        lambda: g2mod.validate_g2_run_paths(PRIOR_R3_A1_ROOT / "A-d15", PRIOR_R3_A1_ROOT / "A-d15/new-sub", allowed_root=PRIOR_R3_A1_ROOT / "A-d15", dry_run=True),
    ))
    tests.append(expect_reject(
        "neg_r16_path_traversal_and_existing_rejected",
        PermissionError, "outside explicit allowed_root",
        lambda: g1mod.validate_g1_run_paths(Path("D:/m14obs/m14-r3-05-20261224-b1"), Path("D:/m14obs/m14-r3-05-20261224-b1/../escape"), dry_run=True),
    ))
    tests.append(expect_reject(
        "neg_r16_path_existing_overwrite_rejected",
        FileExistsError, "Refusing to overwrite existing run directory",
        lambda: g2mod.validate_g2_run_paths(R3_ROOT, OUT_DIR / "pre_fix_r17_probes.json", allowed_root=R3_ROOT, dry_run=True),
    ))
    tests.append(expect_pass(
        "pos_r16_path_exclusive_new_b1_dry_run_no_write",
        lambda: {"validated": str(g2mod.validate_g2_run_paths(Path("D:/m14obs/m14-r3-05-20261224-b1"), Path("D:/m14obs/m14-r3-05-20261224-b1/g2-run1"), dry_run=True))},
    ))
    assert len(tests) == 132

    # ========================================================================
    # SECTION 9: REVIEW #17 COUNTEREXAMPLES (15/15) + UNIFIED run_g2_workflow PROOFS
    # ========================================================================
    assert rt.sha256_file(REV17_MD) == "dbf30b57770e272f3ad512c4d4ca5d47cf073b9c68173310dd7567a31cb3b1d9"
    assert rt.sha256_file(REV17_JSON) == "98b3a19558801a5af4df4d1288338bd87dde2e21ed84dd4806536a69f6a92cd3"
    rev17 = json.loads(REV17_JSON.read_text(encoding="utf-8"))
    r17_inputs = rev17["inputs"]
    r17_expected = rev17["expected"]

    # 9.1 Replay ALL 15 Review #17 inputs directly from 17附件.json against 17附件.expected!
    r17_post_results = {}
    for pname, pexp in r17_expected.items():
        pinp = r17_inputs[pname]
        if pname == "A1_missing_file":
            fn = lambda inp=pinp: c50r3.build_r3_ledger(candidate_promotions=inp["candidate_promotions"])
            exc_t, substr = chk.PromotionGateError, "forged/all-zero sha256"
        elif pname == "001_same_raw_as_rule":
            fn = lambda inp=pinp: g2mod.evaluate_g2_first_scrape_from_range(*inp)
            exc_t, substr = chk.PromStaleSampleError, "1000ms < 10000ms"
        elif pname == "012_one_change":
            fn = lambda inp=pinp: g2mod.evaluate_g2_tc012_double_rev_barrier(*inp)
            exc_t, substr = chk.SourceMismatchError, "barrierPasses==2"
        elif pname == "004_cross_day_duplicate":
            fn = lambda inp=pinp: g2mod.evaluate_g2_app004_utc_midnight(*inp)
            exc_t, substr = chk.DuplicateKeyError, "3 distinct non-empty event keys"
        elif pname == "006_zero_missing":
            fn = lambda inp=pinp: g2mod.evaluate_g2_phase_timeline(*inp)
            exc_t, substr = chk.PromStaleSampleError, "Missing required trusted_zero_baseline"
        elif pname.startswith("006_slots_") or pname == "006_post_raw_A_rule_B":
            fn = lambda inp=pinp: g2mod.evaluate_g2_wal_recovery(*inp)
            if pname == "006_slots_None":
                exc_t, substr = chk.PromStaleSampleError, "Missing required >=2 planned skipped_scrape_slots_ms"
            elif pname == "006_slots_[16000, 16000]":
                exc_t, substr = chk.PromStaleSampleError, "DISTINCT"
            else:
                exc_t, substr = chk.PromStaleSampleError, "cross-source raw/rule mixing rejected"
        elif pname.startswith("path_"):
            fn = lambda inp=pinp: g2mod.validate_g2_run_paths(Path(inp["root_dir"]), Path(inp["out_dir"]), dry_run=bool(inp["dry_run"]))
            exc_t, substr = PermissionError, "Refusing to mutate"
        else:
            raise AssertionError(f"Unknown Review #17 probe: {pname}")

        if pexp == "REJECT":
            t_res = expect_reject(f"neg_r17_att17_{pname}", exc_t, substr, fn)
            r17_post_results[pname] = ["REJECTED", t_res["actualError"], t_res["actualMessage"]]
        else:
            t_res = expect_pass(f"pos_r17_att17_{pname}", fn)
            r17_post_results[pname] = ["ACCEPTED", str(t_res.get("detail"))]
        tests.append(t_res)

    # 9.2 Additional Review #17 controls (15s-spaced same-raw-as-rule __name__ check, nonexistent file with non-zero SHA, wrong SHA-256, failed assertion node)
    tests.append(expect_reject(
        "neg_r17_001_same_raw_as_rule_15s_spaced_name_check",
        chk.PromStaleSampleError, "workbuddy:metric:window_value",
        lambda: g2mod.evaluate_g2_first_scrape_from_range(
            {"status": "success", "data": {"resultType": "matrix", "result": [{"metric": lbl_rel16_raw, "values": [[10.0, "20"], [25.0, "20"]]}]}},
            {"status": "success", "data": {"resultType": "matrix", "result": [{"metric": lbl_rel16_raw, "values": [[10.0, "20"], [25.0, "20"]]}]}},
            20.0, lbl_rel16,
        ),
    ))
    tests.append(expect_reject(
        "neg_r17_a1_nonexistent_file_nonzero_sha",
        chk.PromotionGateError, "does not exist on disk",
        lambda: c50r3.build_r3_ledger(
            candidate_promotions={
                "PLT-TC-001": {
                    "releaseId": "m14-20261224-r2", "batchId": "b-g2-1", "batchExit": 0,
                    "evidenceKeys": list(real_row_001["requiredEvidenceKeys"]),
                    "passedSubassertions": list(real_row_001["requiredSubassertions"]),
                    "evidenceRecords": {
                        rk: {"batchId": "b-g2-1", "exitCode": 0, "locator": f"D:/m14obs/does-not-exist-17.json#sections.PLT-TC-001", "sha256": a1_good_sha}
                        for rk in real_row_001["requiredEvidenceKeys"]
                    },
                }
            },
        ),
    ))
    tests.append(expect_reject(
        "neg_r17_a1_wrong_sha256_on_existing_artifact",
        chk.PromotionGateError, "SHA-256 mismatch",
        lambda: c50r3.build_r3_ledger(
            candidate_promotions={
                "PLT-TC-001": {
                    "releaseId": "m14-20261224-r2", "batchId": "b-g2-1", "batchExit": 0,
                    "evidenceKeys": list(real_row_001["requiredEvidenceKeys"]),
                    "passedSubassertions": list(real_row_001["requiredSubassertions"]),
                    "evidenceRecords": {
                        rk: {"batchId": "b-g2-1", "exitCode": 0, "locator": f"mem://g2_summary.json#sections.PLT-TC-001.{rk.split(':', 1)[1]}", "sha256": "b" * 64}
                        for rk in real_row_001["requiredEvidenceKeys"]
                    },
                }
            },
            evidence_resolver=a1_mem_resolver,
        ),
    ))
    a1_fail_artifact_bytes = json.dumps({
        "releaseId": "m14-20261224-r2", "exitCode": 0, "pass": False,
        "sections": {"PLT-TC-001": {"pre_scrape_20_10trace_ui_cold": {"pass": False}, "first_scrape_raw_20_20": {"pass": True}, "first_scrape_rule_20": {"pass": True}}},
    }, sort_keys=True).encode("utf-8")
    a1_fail_sha = hashlib.sha256(a1_fail_artifact_bytes).hexdigest()
    tests.append(expect_reject(
        "neg_r17_a1_failed_assertion_node_rejected",
        chk.PromotionGateError, "did not pass",
        lambda: c50r3.build_r3_ledger(
            candidate_promotions={
                "PLT-TC-001": {
                    "releaseId": "m14-20261224-r2", "batchId": "b-g2-1", "batchExit": 0,
                    "evidenceKeys": list(real_row_001["requiredEvidenceKeys"]),
                    "passedSubassertions": list(real_row_001["requiredSubassertions"]),
                    "evidenceRecords": {
                        rk: {"batchId": "b-g2-1", "exitCode": 0, "locator": f"mem://fail.json#sections.PLT-TC-001.{rk.split(':', 1)[1]}", "sha256": a1_fail_sha}
                        for rk in real_row_001["requiredEvidenceKeys"]
                    },
                }
            },
            evidence_resolver=lambda p: a1_fail_artifact_bytes if p == "mem://fail.json" else None,
        ),
    ))

    # 9.3 Unified `run_g2_workflow(MockG2IO, cfg)` End-to-End Orchestration Proofs (EXACT path used by main()!)
    class MockG2IO:
        mode = "offline-mock"

        def __init__(self, tc001_override=None, tc006_override=None, tc012_override=None, app004_override=None):
            self.setup_called = False
            self.cleanup_called = False
            self.tc001_called = False
            self.tc006_called = False
            self.tc012_called = False
            self.app004_called = False
            self.tc001_override = tc001_override or {}
            self.tc006_override = tc006_override or {}
            self.tc012_override = tc012_override or {}
            self.app004_override = app004_override or {}

        def setup(self, out_dir, cfg):
            self.setup_called = True

        def verify_catalog(self):
            return {"activeVersion": "2026-12-12.1", "liveSourceSha256": "e" * 64, "liveContentSha256": "f" * 64}

        def run_tc001_exclusive_first_scrape(self):
            self.tc001_called = True
            base = {
                "acceptedBeforeScrape": 20, "dbDistinctTraces": 10,
                "coldReadSingle": 20.0, "coldReadBatch": 20.0,
                "rawRangeJson": {"status": "success", "data": {"resultType": "matrix", "result": [{"metric": lbl_rel16_raw, "values": [[10.0, "20"], [25.0, "20"]]}]}},
                "ruleRangeJson": {"status": "success", "data": {"resultType": "matrix", "result": [{"metric": lbl_rel16_rule, "values": [[26.0, "20"]]}]}},
                "expectedLabels": lbl_rel16,
                "windowBoundsMs": (5000, 30000),
            }
            base.update(self.tc001_override)
            return base

        def run_tc006_phases_and_wal(self):
            self.tc006_called = True
            base = {
                "promStartMs": 1000, "scrapeBoundaryMs": 2000,
                "trustedZeroBaseline": trusted_zero_ok,
                "phases": [
                    {"injectedAtMs": 2000, "increment": 2.0, "observedFirstRawValue": 2.0},
                    {"injectedAtMs": 9000, "increment": 3.0},
                    {"injectedAtMs": 16000, "increment": 4.0},
                ],
                "cutTrendFactValue": 9.0,
                "restartBoundaryMs": restart_boundary_ms,
                "skippedScrapeSlotsMs": valid_r2a_slots,
                "walDirOrParsed": wal_good,
            }
            base.update(self.tc006_override)
            return base

        def run_tc012_double_rev_barrier(self):
            self.tc012_called = True
            base = dict(valid_tc012_obs)
            base.update(self.tc012_override)
            return base

        def run_app004_utc_midnight(self):
            self.app004_called = True
            base = {
                "submittedEvents": copy.deepcopy(valid_app004_events),
                "preBackfillSealed": False,
                "postBackfillWindows": [1.0, 1.0, 1.0],
            }
            base.update(self.app004_override)
            return base

        def cleanup_and_finalize(self, report):
            self.cleanup_called = True
            return {"mockCleanupDone": True}

    def _mk_cfg():
        return g2mod.G2RunConfig(
            release_id="m14-20261224-r2",
            root_dir=Path("D:/m14obs/m14-r3-05-20261224-b1"),
            out_dir=Path("D:/m14obs/m14-r3-05-20261224-b1/g2-offline-dryrun"),
            dry_run=True,
            include_reused=False,
        )

    def _test_g2_happy_workflow():
        mio = MockG2IO()
        res = g2mod.run_g2_workflow(mio, _mk_cfg())
        assert res["exitCode"] == 0 and res["pass"] is True
        assert mio.setup_called and mio.cleanup_called
        assert mio.tc001_called and mio.tc006_called and mio.tc012_called and mio.app004_called
        expected_trace = [
            "validate_g2_run_paths", "setup_environment", "verify_catalog",
            "tc001_seed_exclusive_window", "tc001_evaluate_first_scrape",
            "tc006_run_phases_and_wal", "tc006_evaluate_phase_timeline", "tc006_evaluate_wal_recovery",
            "tc012_run_in_query_double_rev_barrier", "tc012_evaluate_double_rev_barrier",
            "app004_run_utc_midnight", "app004_evaluate_utc_midnight",
            "cleanup_and_finalize",
        ]
        assert res["callTrace"] == expected_trace, f"Unexpected callTrace: {res['callTrace']}"
        assert set(res["reusedExempt"].keys()) == {"PLT-TC-011", "PLT-TC-006_LocalPause_BUS015"}
        assert all(res["sections"][k]["pass"] is True for k in ("PLT-TC-001", "PLT-TC-006", "PLT-TC-012", "APP-TC-004"))
        return {"callTrace": res["callTrace"], "reusedExempt": res["reusedExempt"]}

    def _test_g2_tc001_fail_blocks_tc006():
        mio = MockG2IO(tc001_override={"ruleRangeJson": r17_inputs["001_same_raw_as_rule"][1]})
        res = g2mod.run_g2_workflow(mio, _mk_cfg())
        assert res["exitCode"] == 1 and res["pass"] is False
        assert mio.tc001_called is True
        assert mio.tc006_called is False and mio.tc012_called is False and mio.app004_called is False
        assert "PLT-TC-001" not in res["sections"] and "PLT-TC-006" not in res["sections"]
        assert mio.cleanup_called is True
        assert res["error"]["type"] == "PromStaleSampleError"
        return {"callTrace": res["callTrace"], "error": res["error"]}

    def _test_g2_tc006_wal_fail_stops_downstream():
        bad_wal_inp = r17_inputs["006_post_raw_A_rule_B"]
        mio = MockG2IO(tc006_override={
            "walDirOrParsed": bad_wal_inp[0], "restartBoundaryMs": bad_wal_inp[4], "skippedScrapeSlotsMs": bad_wal_inp[8],
        })
        res = g2mod.run_g2_workflow(mio, _mk_cfg())
        assert res["exitCode"] == 1 and res["pass"] is False
        assert mio.tc001_called is True and mio.tc006_called is True
        assert mio.tc012_called is False and mio.app004_called is False
        assert "PLT-TC-006" not in res["sections"]
        assert mio.cleanup_called is True
        return {"callTrace": res["callTrace"], "error": res["error"]}

    def _test_g2_tc012_one_change_stops_downstream():
        mio = MockG2IO(tc012_override={"revisionsObserved": [47, 48]})
        res = g2mod.run_g2_workflow(mio, _mk_cfg())
        assert res["exitCode"] == 1 and res["pass"] is False
        assert mio.tc012_called is True and mio.app004_called is False
        assert "PLT-TC-012" not in res["sections"]
        assert mio.cleanup_called is True
        return {"callTrace": res["callTrace"], "error": res["error"]}

    def _test_g2_app004_cross_day_no_pass():
        mio = MockG2IO(app004_override={"submittedEvents": r17_inputs["004_cross_day_duplicate"][0]})
        res = g2mod.run_g2_workflow(mio, _mk_cfg())
        assert res["exitCode"] == 1 and res["pass"] is False
        assert mio.app004_called is True
        assert "APP-TC-004" not in res["sections"]
        assert mio.cleanup_called is True
        return {"callTrace": res["callTrace"], "error": res["error"]}

    def _test_g2_bad_path_stops_before_setup():
        mio = MockG2IO()
        bad_cfg = g2mod.G2RunConfig(
            release_id="m14-20261224-r2",
            root_dir=PRIOR_R3_A1_ROOT / "A-b1",
            out_dir=PRIOR_R3_A1_ROOT / "A-b1/never-write",
            dry_run=True,
        )
        try:
            g2mod.run_g2_workflow(mio, bad_cfg)
        except PermissionError:
            assert mio.setup_called is False and mio.tc001_called is False
            raise
        raise AssertionError("Expected PermissionError for sealed A-b1 path")

    tests.append(expect_pass("pos_r17_g2_workflow_full_order_and_reused_skipped", _test_g2_happy_workflow))
    tests.append(expect_pass("pos_r17_g2_workflow_tc001_fail_blocks_tc006", _test_g2_tc001_fail_blocks_tc006))
    tests.append(expect_pass("pos_r17_g2_workflow_tc006_wal_fail_no_pass", _test_g2_tc006_wal_fail_stops_downstream))
    tests.append(expect_pass("pos_r17_g2_workflow_tc012_one_change_no_pass", _test_g2_tc012_one_change_stops_downstream))
    tests.append(expect_pass("pos_r17_g2_workflow_app004_cross_day_no_pass", _test_g2_app004_cross_day_no_pass))
    tests.append(expect_reject("neg_r17_g2_workflow_bad_path_stops_before_setup", PermissionError, "Refusing to mutate", _test_g2_bad_path_stops_before_setup))

    # Replay all 56 views offline & audit all 6 drivers' AST wiring
    replay_56 = replay_56_views_offline(rev14)
    driver_ast = audit_driver_ast_wiring()

    report = {
        "ts": rt.now_iso(),
        "step": "M1.4-R3-PackageA-Batch1-Rev17-Offline-Gate",
        "releaseId": "m14-20261224-r2",
        "runRoot": str(OUT_DIR).replace("\\", "/"),
        "priorRunRootsPreserved": [
            str(PRIOR_R3_A1_ROOT / "A").replace("\\", "/"),
            str(PRIOR_R3_A1_ROOT / "A-d15").replace("\\", "/"),
            str(PRIOR_R3_A1_ROOT / "A-b1").replace("\\", "/"),
        ],
        "review17Provenance": {
            "review17MdSha256": rt.sha256_file(REV17_MD),
            "review17JsonSha256": rt.sha256_file(REV17_JSON),
            "preFixR17ProbesPath": str(OUT_DIR / "pre_fix_r17_probes.json").replace("\\", "/"),
            "preFixR17ProbesSha256": rt.sha256_file(OUT_DIR / "pre_fix_r17_probes.json") if (OUT_DIR / "pre_fix_r17_probes.json").is_file() else None,
            "postFix15Probes": r17_post_results,
            "postFixAllMatchExpected": all(
                (r17_post_results[k][0] == "REJECTED") == (v == "REJECT")
                for k, v in r17_expected.items()
            ),
        },
        "review16Provenance": {
            "review16MdSha256": rt.sha256_file(REV16_MD),
            "review16JsonSha256": rt.sha256_file(REV16_JSON),
            "preFixFalsePassProofPath": str(PRIOR_R3_A1_ROOT / "A-b1/pre_fix_false_pass_probes.json").replace("\\", "/"),
            "preFixFalsePassProofSha256": rt.sha256_file(PRIOR_R3_A1_ROOT / "A-b1/pre_fix_false_pass_probes.json"),
        },
        "review15Provenance": {
            "review15MdSha256": rt.sha256_file(REV15_MD),
            "review15JsonSha256": rt.sha256_file(REV15_JSON),
            "dManifestSha256": rt.sha256_file(D_ROOT / "D-manifest.json"),
            "dInputIndexSha256": rt.sha256_file(D_ROOT / "D-input-index.json"),
            "dSourceLedgerSha256": rt.sha256_file(D_ROOT / "D-source-ledger.json"),
            "dfLedgerMdSha256": rt.sha256_file(DF_MD),
            "realEvent8192ControlPoint": "OtlpParserService.java:L1526-1555 (otel.events, objectMapper.writeValueAsBytes(one).length <= 8192, >8192 -> EVENT_BYTE_LIMIT)",
            "verifiedG6BoundaryBytes": rev15["boundaryBytes"],
        },
        "scriptSha256": rt.sha256_file(Path(__file__)),
        "checkerSha256": rt.sha256_file(REPO / "test/fixed_batch/m13/m13_checkers.py"),
        "runtimeSha256": rt.sha256_file(REPO / "test/fixed_batch/m13/m13_runtime.py"),
        "uiDriverSha256": rt.sha256_file(REPO / "test/fixed_batch/m13/ui_b3_fixed.cjs"),
        "walDecodeSummary": {
            "files": wal_parsed["files"],
            "seriesCount": len(wal_parsed["series"]),
            "sampleCount": len(wal_parsed["samples"]),
            "exactMatch14Attachment": True,
            "p001WalFirstScrapeValues": [s["value"] for s in wal_p001_raw],
            "p006WalRawMaxTimeMs": max(s["timeMs"] for s in wal_parsed["samples"] if s["ref"] == 4),
            "p006WalRuleMaxTimeMs": max(s["timeMs"] for s in wal_parsed["samples"] if s["ref"] == 12),
            "restartBoundaryMs": restart_boundary_ms,
        },
        "redisCanonicalAudit": {
            "catalogYaml": str(CATALOG_YAML).replace("\\", "/"),
            "run014CatalogName": cat_names["RUN-014"],
            "rel016CatalogName": cat_names["REL-016"],
            "oldWrongDriverKey": old_wrong_key,
            "recomputedCatalogKey": old_right_key,
            "matches14AttachmentByCatalogName": old_right_key == rev14["redis"]["byCatalogName"],
        },
        "replay56Views": replay_56,
        "driverAstWiring": driver_ast,
        "selfTests": tests,
        "summary": {
            "total": len(tests),
            "retainedFromR2a": 43,
            "addedInR3PkgA": len(tests) - 43,
            "positive": sum(1 for t in tests if t["kind"] == "positive"),
            "negative": sum(1 for t in tests if t["kind"] == "negative"),
            "allPassed": all(t["passed"] for t in tests),
        },
    }
    report["inputRoot"] = report.pop("runRoot")
    return report


def main() -> int:
    report = replay()
    print(json.dumps(report, indent=2, ensure_ascii=False))
    return 0 if report["summary"]["allPassed"] else 1


if __name__ == "__main__":
    raise SystemExit(main())
