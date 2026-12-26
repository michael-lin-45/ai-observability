"""M1.4 Step 1 Offline Gate: 50-case denominator assertion, typed checker self-tests, and 02 source ledger audit.

Strictly offline & non-destructive:
- Writes ONLY to D:/m14obs/m14-20261224-r1/offline/
- Never modifies historical evidence or connects to historical DBs
- Never catches arbitrary Exception for negative self-tests; asserts exact CheckerError subclass + message substring.
"""
import copy
import json
import sys
import tempfile
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import m13_checkers as chk
import m13_runtime as rt
import m14_cases_50 as c50

M14_ROOT = Path("D:/m14obs/m14-20261224-r1")
OUT_DIR = M14_ROOT / "offline"

REV11_MD = Path("D:/CodexScratch/agent-insight-poc/整改规划/成果/04-跨线评审与总计划/11-M1工作包C独立复核与工时核销意见.md")
REV11_JSON = Path("D:/CodexScratch/agent-insight-poc/整改规划/成果/04-跨线评审与总计划/11附件-M1工作包C离线复核数据.json")
DF_MD = Path("D:/CodexScratch/agent-insight-poc/df/docs/tests/observability/agent-insight-poc-1222/phase3/逐次对账.md")
R2_B2_UI = Path("D:/m13obs/r2/run-r2-b2-online-8/b2-online.dom.json")
R2_DF_LEDGER = Path("D:/m13obs/r2/run-r2-b3-live-2/b3-turn-ledger.json")
R3_DF_LEDGER = Path("D:/m13obs/r3/runs/r3-b3-leftonly-3/b3-r3-turn-ledger.json")
C_TOK_DOM = Path("D:/m13obs/c-20261224-r1/runs/g2-clock-token-fault-4/tok_gen1_sealed.dom.json")
APP_REPO = Path("D:/GitHub/service-app-demo")


def expect_reject(name: str, expected_exc: type[Exception], must_contain: str, fn) -> dict:
    try:
        fn()
    except expected_exc as e:
        msg = str(e)
        if must_contain not in msg:
            raise AssertionError(
                f"Negative test {name} raised {type(e).__name__} but message {msg!r} did not contain {must_contain!r}"
            )
        return {
            "case": name,
            "kind": "negative",
            "expectedError": expected_exc.__name__,
            "expectedContains": must_contain,
            "actualError": type(e).__name__,
            "actualMessage": msg,
            "passed": True,
        }
    except Exception as e:
        raise AssertionError(
            f"Negative test {name} raised WRONG exception {type(e).__name__}: {e} (expected {expected_exc.__name__})"
        )
    raise AssertionError(f"Negative self-test FAILED to reject: {name}")


def expect_pass(name: str, fn) -> dict:
    res = fn()
    return {"case": name, "kind": "positive", "result": res if isinstance(res, dict) else "ok", "passed": True}


def audit_02_readonly_sources() -> dict:
    """Read-only inventory of 02 service-app-demo telemetry control points and explicit M1 gaps."""
    files = {
        "turnLifecycleAdmission": APP_REPO / "demo/mobile-bank-spring-ai/src/main/java/com/mobileagent/app/observability/TurnLifecycleMetrics.java",
        "outboxDispatcher": APP_REPO / "demo/mobile-bank-spring-ai/src/main/java/com/mobileagent/app/observability/session/SessionOutboxDispatcher.java",
        "outboxRepo": APP_REPO / "demo/mobile-bank-spring-ai/src/main/java/com/mobileagent/app/observability/session/JdbcOutboxEventRepository.java",
        "httpSessionTransport": APP_REPO / "demo/mobile-bank-spring-ai/src/main/java/com/mobileagent/app/observability/session/HttpSessionEventTransport.java",
        "dataClassificationPolicy": APP_REPO / "demo/mobile-bank-spring-ai/src/main/java/com/mobileagent/app/observability/security/DataClassificationPolicy.java",
        "safeSessionProjection": APP_REPO / "demo/mobile-bank-spring-ai/src/main/java/com/mobileagent/app/observability/session/SafeSessionProjection.java",
        "redactionService": APP_REPO / "demo/mobile-bank-spring-ai/src/main/java/com/mobileagent/app/observability/security/RedactionService.java",
    }
    found = {}
    for k, p in files.items():
        assert p.is_file(), f"Expected 02 source file missing: {p}"
        found[k] = {"path": str(p).replace("\\", "/"), "sha256": rt.sha256_file(p)}
    return {
        "repo": str(APP_REPO).replace("\\", "/"),
        "readOnly": True,
        "locatedControlPoints": found,
        "explicitGaps": [
            {
                "caseIds": ["APP-TC-002"],
                "missingControl": "Valid-parent-not-arrived pending-hold queue in app sender",
                "detail": "SessionOutboxDispatcher dispatches SessionEvent via claimBatch/send/reschedule/markDead, but service-app-demo does not yet implement an M1 online /v1/metrics sender with parent-key pending hold before dispatch.",
                "minimumRequirement": "Deferred to M2 live wiring; M1 verifies platform-side admission/out-of-order/conflict and synthetic sender side-ledger under ai-observability/test/.",
            },
            {
                "caseIds": ["APP-TC-050", "INT-TC-014"],
                "missingControl": "Same-message pre-serialization whitelist + first-disk outbox + live M1 OTLP export from service-app-demo",
                "detail": "DataClassificationPolicy (allowedSpanAttributes + deniedAttributeNamePattern) and SafeSessionProjection (MAX_LENGTH=8192 + maskPhones/maskLongNumbers) exist in read-only service-app-demo, but no live M1 OTLP metric/span sender connects them to ai-observability in M1.",
                "minimumRequirement": "Keep APP-TC-050 as WAITING_SOURCE for real app-side first-disk export; verify synthetic pre-send whitelist -> wire SHA-256 -> platform storage & 128/256/8192 byte boundaries in G3/G6.",
            },
        ],
    }


def main() -> int:
    OUT_DIR.mkdir(parents=True, exist_ok=True)
    report = {
        "ts": rt.now_iso(),
        "step": "M1.4-Step1-Offline-Gate",
        "inputs": {
            "rev11MdSha256": rt.sha256_file(REV11_MD),
            "rev11JsonSha256": rt.sha256_file(REV11_JSON),
        },
        "denominator50": c50.assert_50_case_denominator(),
        "source02Audit": audit_02_readonly_sources(),
        "selfTests": [],
    }
    assert report["inputs"]["rev11MdSha256"] == "a2b9b3117517dbb320465a751baee105f9bdd69ccb02720e9bb3a9075964608c"
    assert report["inputs"]["rev11JsonSha256"] == "f6361a227d7306744eddc137c4ca09ed7d13c3203bf046b6728cabac2e9329f2"

    tests = report["selfTests"]

    # 1. R2 real UI ol_13 (actual 15 vs expected 13) & ol_16 (actual 18 vs expected 16) — single-view slices
    r2_ui_full = json.loads(R2_B2_UI.read_text(encoding="utf-8"))
    ol13_rec = next(
        r for r in r2_ui_full["results"]
        if r["key"] == "ol_13" and r["tz"] == "Asia/Shanghai" and r["locale"] == "zh-CN"
    )
    ol16_rec = next(
        r for r in r2_ui_full["results"]
        if r["key"] == "ol_16" and r["tz"] == "Asia/Shanghai" and r["locale"] == "zh-CN"
    )
    tests.append(expect_reject(
        "neg_r2_real_ui_ol13_value_15_vs_13",
        chk.ValueMismatchError,
        "expected 13.0, got 15",
        lambda: chk.check_ui_dom({"errors": 0, "results": [copy.deepcopy(ol13_rec)]}, [{
            "key": "ol_13", "tz": "Asia/Shanghai", "route": ol13_rec["route"], "locale": "zh-CN",
            "expected": {"RUN-011": None, "RUN-012": None, "RUN-014": None, "RUN-024": None, "REL-016": 13.0, "REL-001": 0.216667},
            "requireReload": False,
        }]),
    ))
    tests.append(expect_reject(
        "neg_r2_real_ui_ol16_value_18_vs_16",
        chk.ValueMismatchError,
        "expected 16.0, got 18",
        lambda: chk.check_ui_dom({"errors": 0, "results": [copy.deepcopy(ol16_rec)]}, [{
            "key": "ol_16", "tz": "Asia/Shanghai", "route": ol16_rec["route"], "locale": "zh-CN",
            "expected": {"RUN-011": None, "RUN-012": None, "RUN-014": None, "RUN-024": None, "REL-016": 16.0, "REL-001": 0.216667},
            "requireReload": False,
        }]),
    ))

    # 2. R2 real DF turns per scenario (16 direction diffs each) + R3 corrected ledger pass
    df_parsed = chk.parse_df_phase3_md(DF_MD)
    r2_df = json.loads(R2_DF_LEDGER.read_text(encoding="utf-8"))
    for scen in ("b3-df-orig8", "b3-df-zero14", "b3-df-withdrawn"):
        turns = r2_df[scen]["turns"]
        tests.append(expect_reject(
            f"neg_r2_df_{scen}_16_direction_diffs",
            chk.DfDirectionMismatchError,
            "16 direction diffs",
            lambda t=turns: chk.check_df_turns(df_parsed, t),
        ))
    r3_df = json.loads(R3_DF_LEDGER.read_text(encoding="utf-8"))
    r3_scens = r3_df.get("scenarios", r3_df)
    for scen in ("b3-df-orig8-r3", "b3-df-zero14-r3"):
        turns = r3_scens[scen]["turns"]
        tests.append(expect_pass(
            f"pos_r3_df_{scen}_corrected_ledger",
            lambda t=turns: chk.check_df_turns(df_parsed, t),
        ))

    # 3. Real Token DOM deepcopy + JSON round-trip stale reload rejection vs advancing-ts same-value pass
    tok_dom = json.loads(C_TOK_DOM.read_text(encoding="utf-8"))
    tok_rec = copy.deepcopy(tok_dom["results"][0])
    tok_exp = {
        "key": tok_rec["key"],
        "tz": tok_rec["tz"],
        "route": tok_rec["route"],
        "locale": tok_rec["locale"],
        "expected": {"RUN-011": 10.0, "RUN-012": 3.0, "RUN-014": 13.0, "RUN-024": 13.0, "REL-016": 1.0, "REL-001": 1.0 / 60.0},
        "expectedSourcePrefix": "fixed-batch/online-",
        "requireReload": True,
        "requirePostReloadNetwork": True,
    }
    # Positive: real Token view with strictly newer post-reload timestamp and identical metric values
    tests.append(expect_pass(
        "pos_real_token_reload_same_values_newer_ts",
        lambda: chk.check_ui_dom({"errors": 0, "results": [copy.deepcopy(tok_rec)]}, [tok_exp]),
    ))
    # Negative: deep-copied & JSON round-tripped pre-reload response reused as post-reload
    stale_rec = copy.deepcopy(tok_rec)
    stale_rec["networkAfterReload"] = json.loads(json.dumps(stale_rec["network"]))
    tests.append(expect_reject(
        "neg_real_token_deepcopy_json_roundtrip_stale_ts",
        chk.ReloadStaleError,
        "timestamp did not advance",
        lambda: chk.check_ui_dom({"errors": 0, "results": [stale_rec]}, [tok_exp]),
    ))

    # 4. Null/status inconsistency, duplicate key, wrong version/source
    bad_null = copy.deepcopy(tok_rec)
    bad_null["network"][-1]["items"][0]["status"] = "UNAVAILABLE"
    tests.append(expect_reject(
        "neg_unavailable_with_numeric_value",
        chk.StatusValueInconsistencyError,
        "must not carry numeric value",
        lambda: chk.check_ui_dom({"errors": 0, "results": [bad_null]}, [tok_exp]),
    ))

    bad_dup = copy.deepcopy(tok_rec)
    bad_dup["network"][-1]["items"].append(copy.deepcopy(bad_dup["network"][-1]["items"][0]))
    tests.append(expect_reject(
        "neg_duplicate_metric_key",
        chk.DuplicateKeyError,
        "Duplicate metric ID",
        lambda: chk.check_ui_dom({"errors": 0, "results": [bad_dup]}, [tok_exp]),
    ))

    bad_src = copy.deepcopy(tok_rec)
    bad_src["network"][-1]["items"][0]["source"] = "fixed-batch/wrong-rev"
    exact_exp = copy.deepcopy(tok_exp)
    exact_exp["expectedSource"] = tok_rec["network"][-1]["items"][0]["source"]
    tests.append(expect_reject(
        "neg_wrong_source_version",
        chk.SourceMismatchError,
        "Exact source mismatch",
        lambda: chk.check_ui_dom({"errors": 0, "results": [bad_src]}, [exact_exp]),
    ))

    # 5. Fault marker missing / out-of-order
    tests.append(expect_reject(
        "neg_missing_fault_marker_m13paused",
        chk.FaultMarkerMissingError,
        "M13PAUSED",
        lambda: chk.check_fault_markers("INFO started\nM13BACK\n"),
    ))
    tests.append(expect_pass(
        "pos_valid_fault_markers_in_order",
        lambda: chk.check_fault_markers("INFO started\nM13PAUSED\nWARN unavailable\nM13BACK\n"),
    ))

    # 6. Stale Prometheus TSDB sample posing as post-restart recovery
    prom_before = {
        "apiStatus": "success", "upValue": 1.0, "committedSampleCount": 3,
        "businessMetricName": "workbuddy:metric:window_value", "businessSeriesCount": 1,
        "businessSampleValue": 9.0, "sampleTimestamp": 1798070700.0,
    }
    prom_stale = copy.deepcopy(prom_before)
    prom_fresh = {**prom_before, "sampleTimestamp": 1798070730.0}
    tests.append(expect_reject(
        "neg_prom_stale_tsdb_sample_recovery",
        chk.PromStaleSampleError,
        "Stale Prometheus TSDB sample",
        lambda: chk.check_prometheus_recovery(prom_before, prom_stale, 9.0),
    ))
    tests.append(expect_pass(
        "pos_prom_fresh_post_restart_sample",
        lambda: chk.check_prometheus_recovery(prom_before, prom_fresh, 9.0),
    ))

    # 7. Missing UI page posing as rollback & unrevoked cold-read
    tests.append(expect_reject(
        "neg_b5_missing_ui_file_posing_as_rollback",
        chk.RollbackEvidenceError,
        "missing actual UI evidence file",
        lambda: chk.check_b5_rollback({
            "packages": {"PLT-WP-001_002_004_005": {
                "sameAdminControlPassed": True, "sameAdminControlStatus": 200,
                "rollbackUiVerified": True, "restoreUiVerified": True,
                "rollbackUiFile": str(OUT_DIR / "nonexistent.dom.json"),
                "restoreUiFile": str(OUT_DIR / "nonexistent2.dom.json"),
            }},
        }, expected_dbs={"db-a"}),
    ))
    tests.append(expect_reject(
        "neg_cold_read_unrevoked_user",
        chk.RevocationError,
        "cold-read revocation non-zero",
        lambda: chk.check_cold_read_revocation({"readOnlyCheck": True, "enabledUsers": 1, "systemScopes": 0, "allUserRoles": 0}),
    ))
    with tempfile.TemporaryDirectory() as td:
        rb = Path(td) / "rb.dom.json"
        rs = Path(td) / "rs.dom.json"
        rb.write_text(json.dumps({"errors": 0, "results": [{"key": "rb"}]}), encoding="utf-8")
        rs.write_text(json.dumps({"errors": 0, "results": [{"key": "rs"}]}), encoding="utf-8")
        tests.append(expect_pass(
            "pos_b5_valid_rollback_and_cold_read",
            lambda: chk.check_b5_rollback({
                "packages": {"PLT-WP-001_002_004_005": {
                    "sameAdminControlPassed": True, "sameAdminControlStatus": 200,
                    "rollbackUiVerified": True, "restoreUiVerified": True,
                    "rollbackUiFile": str(rb), "restoreUiFile": str(rs),
                }},
                "revoked": {"db-a": {"enabledUsers": 0, "systemScopes": 0, "testRoles": 0}},
                "coldReads": {"db-a": {"readOnlyCheck": True, "enabledUsers": 0, "systemScopes": 0, "allUserRoles": 0}},
            }, expected_dbs={"db-a"}),
        ))

    report["summary"] = {
        "total": len(tests),
        "positive": sum(1 for t in tests if t["kind"] == "positive"),
        "negative": sum(1 for t in tests if t["kind"] == "negative"),
        "allPassed": all(t["passed"] for t in tests),
    }
    out_file = OUT_DIR / "m14_step1_gate_report.json"
    out_file.write_text(json.dumps(report, indent=2, ensure_ascii=False), encoding="utf-8")
    print(f"M14_STEP1_GATE_OK total={report['summary']['total']} pos={report['summary']['positive']} neg={report['summary']['negative']} out={out_file}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
