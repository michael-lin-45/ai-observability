"""M1.4-R2 Step 1 Offline Gate: comprehensive positive & negative self-tests calling real checker functions.

Strictly offline:
- Zero live services, zero browsers, zero network listeners, zero historical DB connections.
- Writes ONLY under D:/m14obs/m14-r2-20261224-r1/offline/.
- Every negative test asserts exact CheckerError subclass AND rejection reason substring (never catches arbitrary Exception).
"""
import copy
import json
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import m13_checkers as chk
import m13_runtime as rt
import m14_r2_cases_50 as c50r2

R2_ROOT = Path("D:/m14obs/m14-r2-20261224-r1")
OUT_DIR = R2_ROOT / "offline"
HANDOVER_MD = Path("D:/CodexScratch/agent-insight-poc/整改规划/成果/09-M1.4补充整改/M1.4-R2补充整改交接单.md")
REV12_MD = Path("D:/CodexScratch/agent-insight-poc/整改规划/成果/04-跨线评审与总计划/12-M1.4独立复核与工时核销意见.md")
REV12_JSON = Path("D:/CodexScratch/agent-insight-poc/整改规划/成果/04-跨线评审与总计划/12附件-M1.4独立复核数据.json")
R1_TOK_DOM = Path("D:/m14obs/m14-20261224-r1/runs/g2-006-clock-token-4/tok_gen1_sealed.dom.json")
R1_MANIFEST = Path("D:/GitHub/ai-observability/docs/tests/observability/evidence/m14-20261224-r1/m14-artifact-freeze.json")


def expect_reject(name: str, expected_exc: type[Exception], must_contain: str, fn) -> dict:
    try:
        fn()
    except expected_exc as e:
        msg = str(e)
        if must_contain not in msg:
            raise AssertionError(f"Negative test {name} raised {type(e).__name__} but message {msg!r} lacked {must_contain!r}")
        return {
            "case": name, "kind": "negative", "expectedError": expected_exc.__name__,
            "expectedContains": must_contain, "actualError": type(e).__name__, "actualMessage": msg, "passed": True,
        }
    except Exception as e:
        raise AssertionError(f"Negative test {name} raised WRONG exception {type(e).__name__}: {e} (expected {expected_exc.__name__})")
    raise AssertionError(f"Negative self-test FAILED to reject: {name}")


def expect_pass(name: str, fn) -> dict:
    fn()
    return {"case": name, "kind": "positive", "passed": True}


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
        "code": 200, "ts": 1798083100000, "systemKey": "m1-a", "appliedSystems": ["m1-a"],
        "pageUrl": "http://127.0.0.1:20713/catalog?metricId=RUN-014&lang=zh-CN",
        "window": {"from": "2026-12-25T01:00:00Z", "to": "2026-12-25T01:05:00Z", "step": "5m"},
        "items": copy.deepcopy(items),
    }
    post = copy.deepcopy(pre)
    post["ts"] = 1798083101500
    doc = {
        "errors": 0,
        "results": [{
            "key": "tok_g1", "tz": "Asia/Shanghai", "route": "/catalog?metricId=RUN-014", "locale": "zh-CN",
            "values": ["10", "3", "13", "13", "1", "0.016667"],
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
        "expectedWindow": {"from": "2026-12-25T01:00:00Z", "to": "2026-12-25T01:05:00Z", "step": "5m"},
        "expectedRoute": "/catalog?metricId=RUN-014",
        "requireReload": True, "requirePostReloadNetwork": True,
    }]
    return doc, exp


def main() -> int:
    OUT_DIR.mkdir(parents=True, exist_ok=True)
    # 1. Verify authoritative input hashes & 50-case ledger
    h_handover = rt.sha256_file(HANDOVER_MD)
    h_rev12_md = rt.sha256_file(REV12_MD)
    h_rev12_json = rt.sha256_file(REV12_JSON)
    h_r1_manifest = rt.sha256_file(R1_MANIFEST)
    assert h_handover == "5ea1fa9cd43e7ec0a4b4d835e730d40896d176eb72d7d1a1e45eecf0acf33826"
    assert h_rev12_md == "ce67b37af99ef4d4b3d8e984055ec30e49f9727b39cd15c568ea1826a3fab4e4"
    assert h_rev12_json == "b23744295328090c5f62254771af0a003fe00b9bc2a74621e0d7fea0ccb8312d"
    assert h_r1_manifest == "04584988cbf3591b9b5d8fa73f6591fd68b47af446273cd38889b6e3aba1a29a"

    ledger = c50r2.build_r2_ledger()
    tests = []

    # 2. UI Request Context Binding (positive + all handover §2 counterexamples)
    d_ok, e_ok = make_full_bound_ui_view()
    tests.append(expect_pass("pos_ui_bound_same_values_newer_ts", lambda: chk.check_ui_dom(d_ok, e_ok)))

    # Missing request fields (old R1 tok_gen1_sealed lacks systemKey/window) -> MUST reject!
    r1_tok = json.loads(R1_TOK_DOM.read_text(encoding="utf-8"))
    r1_one = copy.deepcopy(r1_tok["results"][0])
    tests.append(expect_reject(
        "neg_ui_missing_request_system_and_window_fields",
        chk.MissingRequestContextError,
        "Missing systemKey/appliedSystems",
        lambda: chk.check_ui_dom({"errors": 0, "results": [r1_one]}, [{
            "key": r1_one["key"], "tz": r1_one["tz"], "route": r1_one["route"], "locale": r1_one["locale"],
            "expected": {"RUN-011": 10.0, "RUN-012": 3.0, "RUN-014": 13.0, "RUN-024": 13.0, "REL-016": 1.0, "REL-001": 1.0 / 60.0},
            "expectedSystemKey": "other-sys",
            "expectedWindow": {"from": "1990-01-01T00:00:00Z", "to": "1990-01-01T00:05:00Z", "step": "5m"},
            "requireReload": True, "requirePostReloadNetwork": True,
        }]),
    ))

    # Wrong systemKey -> reject
    d_sys, e_sys = make_full_bound_ui_view()
    e_sys[0]["expectedSystemKey"] = "wrong-sys"
    tests.append(expect_reject("neg_ui_wrong_system_key", chk.RequestContextMismatchError, "systemKey mismatch", lambda: chk.check_ui_dom(d_sys, e_sys)))

    # Wrong 1990 window -> reject
    d_win, e_win = make_full_bound_ui_view()
    e_win[0]["expectedWindow"]["from"] = "1990-01-01T00:00:00Z"
    tests.append(expect_reject("neg_ui_wrong_1990_window", chk.RequestContextMismatchError, "window.from mismatch", lambda: chk.check_ui_dom(d_win, e_win)))

    # Same prefix wrong version r999-g999 across reload -> reject!
    d_ver, e_ver = make_full_bound_ui_view()
    for it in d_ver["results"][0]["networkAfterReload"][0]["items"]:
        it["source"] = "fixed-batch/online-r999-g999"
    e_ver[0].pop("expectedSource")
    e_ver[0]["expectedSourcePrefix"] = "fixed-batch/online-"
    tests.append(expect_reject("neg_ui_same_prefix_wrong_version_r999_g999", chk.SourceMismatchError, "Source drifted across reload", lambda: chk.check_ui_dom(d_ver, e_ver)))

    # Mixed versions within single batch -> reject
    d_mix, e_mix = make_full_bound_ui_view()
    d_mix["results"][0]["network"][0]["items"][1]["source"] = "fixed-batch/online-r39-g51"
    e_mix[0].pop("expectedSource")
    e_mix[0]["expectedSourcePrefix"] = "fixed-batch/online-"
    tests.append(expect_reject("neg_ui_mixed_versions_in_batch", chk.SourceMismatchError, "Mixed source versions", lambda: chk.check_ui_dom(d_mix, e_mix)))

    # Serialized copy of pre-reload response (JSON round-trip) -> reject
    d_cp, e_cp = make_full_bound_ui_view()
    d_cp["results"][0]["networkAfterReload"] = json.loads(json.dumps(d_cp["results"][0]["network"]))
    tests.append(expect_reject("neg_ui_json_roundtrip_stale_reload", chk.ReloadStaleError, "timestamp did not advance", lambda: chk.check_ui_dom(d_cp, e_cp)))

    # Wrong navigation URL -> reject
    d_nav, e_nav = make_full_bound_ui_view()
    d_nav["results"][0]["network"][0]["pageUrl"] = "http://127.0.0.1:20713/insight?tab=token"
    tests.append(expect_reject("neg_ui_wrong_navigation_url", chk.RequestContextMismatchError, "pageUrl mismatch", lambda: chk.check_ui_dom(d_nav, e_nav)))

    # 3. Protocol fixture response_boundaries.exercise() checks
    valid_rb = {
        "batchSha256": "a" * 64,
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
    tests.append(expect_pass("pos_response_boundaries_valid", lambda: chk.check_response_boundaries(valid_rb, expected_batch_sha="a" * 64)))
    tests.append(expect_reject("neg_rb_placeholder_exit0_uncalled", chk.ProtocolFixtureError, "Placeholder exit=0", lambda: chk.check_response_boundaries({"exit": 0})))
    tests.append(expect_reject("neg_rb_empty_dict", chk.ProtocolFixtureError, "Empty or non-dict", lambda: chk.check_response_boundaries({})))
    bad_429 = copy.deepcopy(valid_rb)
    bad_429["sender"][1][1] = 30000
    bad_429["receiver"][1][1] = 30000
    tests.append(expect_reject("neg_rb_429_under_75s", chk.ProtocolFixtureError, "429 Retry-After backoff violated", lambda: chk.check_response_boundaries(bad_429)))
    tests.append(expect_reject("neg_rb_stale_batch_sha", chk.ProtocolFixtureError, "Stale or wrong batchSha256", lambda: chk.check_response_boundaries(valid_rb, expected_batch_sha="b" * 64)))

    # 4. Independent control metric (rejects BUS-001 batch-query UNAVAILABLE)
    healthy_ctrl = {"status": "FRESH", "source": "answer-feedback", "rangeSummary": {"value": 1.0}}
    failed_bus001 = {"status": "UNAVAILABLE", "source": "batch-query", "rangeSummary": None}
    tests.append(expect_pass("pos_independent_control_metric_bus015", lambda: chk.check_control_metric_healthy(healthy_ctrl, healthy_ctrl, healthy_ctrl, 1.0)))
    tests.append(expect_reject("neg_control_metric_bus001_unavailable", chk.ControlMetricError, "degraded in phase during", lambda: chk.check_control_metric_healthy(healthy_ctrl, failed_bus001, healthy_ctrl, 1.0)))

    # 5. Real Redis fingerprint key vs hand-assembled fake key
    real_key = chk.compute_real_metric_cache_key("2026-12-12.1", "REL-016", "ai.agent.http.request.count", 1798070400000, 1798070700000, "5m", "c-tc005", ["c-tc005"])
    tests.append(expect_pass("pos_real_redis_fingerprint_key", lambda: chk.check_redis_cache_key_binding(real_key, real_key)))
    tests.append(expect_reject("neg_fake_hand_assembled_redis_key", chk.CacheKeyMismatchError, "Redis cache key mismatch", lambda: chk.check_redis_cache_key_binding("metrics:query:c-tc005:REL-016:5m", real_key)))

    # 6. Prometheus dual raw+rule sample timestamp & restart boundary
    p_before = {"apiStatus": "success", "upValue": 1.0, "committedSampleCount": 3, "businessMetricName": "workbuddy:metric:window_value", "businessSeriesCount": 1, "businessSampleValue": 9.0, "sampleTimestamp": 1000.0, "rawSampleTimestamp": 995.0}
    p_after_ok = {**p_before, "sampleTimestamp": 1060.0, "rawSampleTimestamp": 1055.0}
    p_after_stale_raw = {**p_before, "sampleTimestamp": 1060.0, "rawSampleTimestamp": 995.0}
    tests.append(expect_pass("pos_prom_dual_raw_and_rule_recovery", lambda: chk.check_prometheus_recovery(p_before, p_after_ok, 9.0, restart_boundary_ts=1040.0)))
    tests.append(expect_reject("neg_prom_stale_raw_timestamp", chk.PromStaleSampleError, "rawSampleTimestamp", lambda: chk.check_prometheus_recovery(p_before, p_after_stale_raw, 9.0, restart_boundary_ts=1040.0)))

    # 7. Rejection ledger wrong route 404 vs real /api/v1/admin/metric-rejections
    tests.append(expect_pass("pos_rejection_endpoint_acl", lambda: chk.check_rejection_endpoint_acl({"endpoint": "/api/v1/admin/metric-rejections", "authorizedControlHttp": 200, "revokedDomainHttp": 403})))
    tests.append(expect_reject("neg_rejection_wrong_route_404", chk.RejectionEndpointError, "Invalid rejection ledger endpoint", lambda: chk.check_rejection_endpoint_acl({"endpoint": "/api/v1/metrics/rejections", "authorizedControlHttp": 404, "revokedDomainHttp": 404})))

    # 8. Target field budget (side-field-only rejected)
    tests.append(expect_pass("pos_target_field_budget_retained", lambda: chk.check_target_field_budget({"targetFieldName": "graph.node.id", "observedTargetValue": "node-128b", "expectRetained": True, "restrictedSentinelLeaked": False})))
    tests.append(expect_reject("neg_side_field_only_budget", chk.TargetFieldBudgetError, "side-field check insufficient", lambda: chk.check_target_field_budget({"allowedRetained": True, "noCorruptUtf8": True})))

    # 9. Non-empty W8 4-state rollback & fact content digest (count-only rejected)
    tests.append(expect_pass("pos_w8_nonempty_4_states", lambda: chk.check_w8_nonempty_rollback({"obsTraceCount": 4, "stateMapping": {"UNSET": "UNSET", "WAITING_USER": "WAITING_USER", "ERROR": "ERROR", "OK": "OK"}})))
    tests.append(expect_reject("neg_w8_empty_db_rollback", chk.RollbackEvidenceError, ">=4 non-empty traces", lambda: chk.check_w8_nonempty_rollback({"obsTraceCount": 0, "catalogCount": 93})))
    tests.append(expect_pass("pos_fact_content_digest_equal", lambda: chk.check_fact_content_digest("c" * 64, "c" * 64)))
    tests.append(expect_reject("neg_fact_count_only_instead_of_digest", chk.RollbackEvidenceError, "Invalid SHA-256 fact content digest", lambda: chk.check_fact_content_digest("3", "3")))

    # 10. Protected historical root mutation guard
    tests.append(expect_reject("neg_mutate_r1_historical_root", PermissionError, "Refusing to mutate protected historical path", lambda: rt.assert_mutable_path(Path("D:/m14obs/m14-20261224-r1/runs/g2-006-clock-token-4/db-g2"), allowed_root=R2_ROOT)))

    # Also protect R1 root inside m13_runtime check (verify R2 root allowed)
    tests.append(expect_pass("pos_mutable_r2_root", lambda: rt.assert_mutable_path(R2_ROOT / "runs/test-db", allowed_root=R2_ROOT)))

    report = {
        "ts": rt.now_iso(),
        "step": "M1.4-R2-Step1-Offline-Gate",
        "scriptSha256": rt.sha256_file(Path(__file__)),
        "checkerSha256": rt.sha256_file(Path(__file__).resolve().parent / "m13_checkers.py"),
        "inputs": {
            "handoverSha256": h_handover,
            "rev12MdSha256": h_rev12_md,
            "rev12JsonSha256": h_rev12_json,
            "r1ManifestSha256": h_r1_manifest,
        },
        "denominator50": ledger["denominator"],
        "errataCounts": ledger["errataCounts"],
        "selfTests": tests,
        "summary": {
            "total": len(tests),
            "positive": sum(1 for t in tests if t["kind"] == "positive"),
            "negative": sum(1 for t in tests if t["kind"] == "negative"),
            "allPassed": all(t["passed"] for t in tests),
        },
    }
    out_file = OUT_DIR / "m14_r2_step1_gate_report.json"
    out_file.write_text(json.dumps(report, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    print(f"M14_R2_STEP1_GATE_OK total={report['summary']['total']} pos={report['summary']['positive']} neg={report['summary']['negative']} out={out_file}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
