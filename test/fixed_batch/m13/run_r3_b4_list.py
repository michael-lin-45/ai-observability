"""M1.3-R3 B4 Targeted: Verify TraceListVO retryRecovered=true on BOTH recovery orders (#13/#14)
+ real H2 readback of persisted session_fact_events / session_turns for #5/#6/#11!"""
import argparse
import datetime as dt
import hashlib
import json
import secrets
import sys
import time
import urllib.error
import urllib.request as url
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import m13_checkers as chk
import m13_runtime as rt

TRACKED_MANIFEST = Path("D:/GitHub/ai-observability/docs/tests/observability/evidence/m13-20261224-r1/m13-artifact-freeze.json")


def tid(s: str, i: int) -> str:
    return (s * 24) + ("%08x" % i)


def attr(k: str, v: str) -> dict:
    return {"key": k, "value": {"stringValue": v}}


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--release-dir", default="D:/GitHub/ai-observability/tmp/test/releases/m13-20261224-r1")
    ap.add_argument("--out-dir", required=True)
    ap.add_argument("--run-id", default="r3-b4-list")
    ap.add_argument("--port-base", type=int, default=20540)
    args = ap.parse_args()

    release_dir = Path(args.release_dir)
    out_dir = Path(args.out_dir)
    if out_dir.exists():
        raise FileExistsError(f"Refusing to overwrite {out_dir}")
    out_dir.mkdir(parents=True, exist_ok=False)

    http_port, mgmt_port, redis_port, prom_port, trend_port = (
        args.port_base, args.port_base + 1, args.port_base + 2, args.port_base + 4, args.port_base + 5
    )
    db_dir = out_dir / "db-b4"
    owned_users = []
    report = {"runId": args.run_id, "releaseId": "m13-20261224-r1", "pinnedDeps": rt.pinned_deps_record()}

    try:
        with rt.run_backend(release_dir, out_dir, db_dir, f"{args.run_id}-init", http_port, mgmt_port, redis_port, prom_port, tracked_manifest=TRACKED_MANIFEST):
            time.sleep(2)
        rt.run_sql(
            release_dir, db_dir,
            "insert into obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) values('m1-a','A','ACTIVE','legacy-default-v1','[\"m1a\"]',now(),now());\n"
            "insert into obs_system_producer(producer,system_key,created_at) values('m1a','m1-a',now());",
        )
        u_a, p_a = rt.create_user(release_dir, db_dir, ["m1-a"], "VIEWER", "r3b4")
        owned_users.append(u_a)
        tok_a = secrets.token_hex(32)
        bindings = f"{hashlib.sha256(tok_a.encode()).hexdigest()}:m1-a:m1a"

        extra = {
            "SPRING_PROFILES_ACTIVE": "m1-committed",
            "OBS_TREND_PORT": str(trend_port),
            "OBS_TREND_CREDENTIAL": secrets.token_hex(32),
            "OBS_INGEST_TOKEN": secrets.token_hex(32),
            "OBS_INGEST_WRITERS": bindings,
            "OBS_INGEST_SYSTEMS": "m1-a",
        }

        def emit_trace(i, wf="", code=0, hc="", child_mode=None):
            ns = time.time_ns() - 10**9
            attrs = [attr("session_id", f"session-{i}")]
            if wf:
                attrs.append(attr("workflow.status", wf))
            if hc:
                attrs.append(attr("http.response.status_code", hc))
            root = {"traceId": tid("a", i), "spanId": "%016x" % i, "name": "ChatService.chat", "kind": 2, "startTimeUnixNano": str(ns), "endTimeUnixNano": str(ns + 2 * 10**8), "status": {"code": code}, "attributes": attrs}
            spans = [root]
            if child_mode == "tool_err":
                spans.insert(0, {"traceId": tid("a", i), "spanId": "f" * 16, "parentSpanId": root["spanId"], "name": "tool.lookup", "kind": 3, "startTimeUnixNano": str(ns + 10**7), "endTimeUnixNano": str(ns + 5 * 10**7), "status": {"code": 2}, "attributes": [attr("gen_ai.tool.name", "lookup"), attr("session_id", f"session-{i}")]})
            elif child_mode in ("recover_err_then_ok", "recover_ok_then_err"):
                s_err = {"traceId": tid("a", i), "spanId": "%016x" % (1000 + i), "parentSpanId": root["spanId"], "name": "tool.retry", "kind": 3, "startTimeUnixNano": str(ns + 10**7), "endTimeUnixNano": str(ns + 4 * 10**7), "status": {"code": 2}, "attributes": [attr("gen_ai.tool.name", "retry"), attr("retry.attempt", "1"), attr("session_id", f"session-{i}")]}
                s_ok = {"traceId": tid("a", i), "spanId": "%016x" % (2000 + i), "parentSpanId": root["spanId"], "name": "tool.retry", "kind": 3, "startTimeUnixNano": str(ns + 6 * 10**7), "endTimeUnixNano": str(ns + 9 * 10**7), "status": {"code": 1}, "attributes": [attr("gen_ai.tool.name", "retry"), attr("retry.attempt", "2"), attr("session_id", f"session-{i}")]}
                spans.extend([s_err, s_ok] if child_mode == "recover_err_then_ok" else [s_ok, s_err])
            body = json.dumps({"resourceSpans": [{"resource": {"attributes": [attr("service.name", "m1a"), attr("producer.id", "m1a")]}, "scopeSpans": [{"scope": {"name": "r3"}, "spans": spans}]}]}).encode("utf-8")
            with url.urlopen(url.Request(f"http://127.0.0.1:{http_port}/v1/traces", body, {"Authorization": "Bearer " + tok_a, "Content-Type": "application/json"}), timeout=15) as r:
                assert r.status == 200

        def emit_event(i, kind, status, seq):
            e = {"schema_version": "1.0", "event_id": f"a-{i}-{seq}", "event_type": kind, "occurred_at": dt.datetime.now(dt.timezone.utc).isoformat(), "producer": "m1a", "session_id": f"session-{i}", "turn_id": "turn", "sequence": seq, "trace_id": tid("a", i), "status": status, "graph_run_id": f"graph{i}", "safe_projection": {}}
            with url.urlopen(url.Request(f"http://127.0.0.1:{http_port}/api/v1/sessions/events", json.dumps(e).encode("utf-8"), {"Authorization": "Bearer " + tok_a, "Content-Type": "application/json"}), timeout=15) as r:
                assert r.status == 202

        with rt.run_backend(release_dir, out_dir, db_dir, args.run_id, http_port, mgmt_port, redis_port, prom_port, extra, tracked_manifest=TRACKED_MANIFEST):
            time.sleep(2)
            emit_trace(5, wf="WAITING_USER")
            emit_trace(6, wf="CANCELLED")
            emit_trace(8, code=1, hc="200")
            emit_trace(11, wf="FAILED", code=0, hc="200")
            emit_trace(12, code=1, child_mode="tool_err")
            emit_trace(13, code=1, hc="200", child_mode="recover_err_then_ok")
            emit_trace(14, code=1, hc="200", child_mode="recover_ok_then_err")

            emit_event(5, "GRAPH_RUN_WAITING_USER", "WAITING_USER", 1)
            emit_event(5, "TURN_COMPLETED", "COMPLETED", 3)
            emit_event(5, "GRAPH_RUN_WAITING_USER", "WAITING_USER", 2)  # late frame
            emit_event(6, "SESSION_CANCELLED", "CANCELLED", 1)
            emit_event(6, "TURN_COMPLETED", "COMPLETED", 2)
            emit_event(11, "TURN_FAILED", "FAILED", 1)
            time.sleep(2)

            get_a, _, _, _ = rt.api_login(http_port, u_a, p_a)
            tr_list = get_a("traces?systemKey=m1-a&size=50")
            list_by_id = {row["traceId"]: row for row in tr_list["content"]}

            # Verify TraceListVO retryRecovered on #8 (False), #12 (False/ERROR), #13 (True/OK), #14 (True/OK)!
            assert list_by_id[tid("a", 8)].get("retryRecovered") is False and list_by_id[tid("a", 8)].get("statusCode") == "OK"
            assert list_by_id[tid("a", 12)].get("statusCode") == "ERROR"
            assert list_by_id[tid("a", 13)].get("retryRecovered") is True and list_by_id[tid("a", 13)].get("statusCode") == "OK"
            assert list_by_id[tid("a", 14)].get("retryRecovered") is True and list_by_id[tid("a", 14)].get("statusCode") == "OK"

            rows = []
            for i in [5, 6, 8, 11, 12, 13, 14]:
                det = get_a(f"traces/{tid('a', i)}")
                rows.append({
                    "idx": i,
                    "traceId": tid("a", i),
                    "listStatusCode": list_by_id[tid("a", i)].get("statusCode"),
                    "listRetryRecovered": list_by_id[tid("a", i)].get("retryRecovered"),
                    "detailBusinessStatus": det.get("businessStatus"),
                    "spanTree": det.get("spanTree") or [],
                    "collectedSpans": det.get("collectedSpans") or [],
                    "businessEvents": [],
                })
            chk.check_b4_attribution(rows, list_rows_by_id=list_by_id, expected_recovered_idxs={13, 14})
            report["listVerification"] = {str(r["idx"]): {"statusCode": r["listStatusCode"], "retryRecovered": r["listRetryRecovered"], "businessStatus": r["detailBusinessStatus"]} for r in rows}

        # Cold H2 readback of REAL persisted session_fact_events & session_turns for #5, #6, #11!
        ev_rows = rt.run_sql(release_dir, db_dir, "select session_id, event_id, sequence_no, event_type, status from session_fact_events where session_id in ('session-5','session-6','session-11') order by session_id, sequence_no;").strip().splitlines()
        turn_rows = rt.run_sql(release_dir, db_dir, "select session_id, status from session_turns where session_id in ('session-5','session-6','session-11') order by session_id;").strip().splitlines()
        assert len(ev_rows) >= 6 and len(turn_rows) == 3, f"Persisted readback mismatch: ev={ev_rows} turns={turn_rows}"
        report["persistedSessionEventsReadback"] = ev_rows
        report["persistedSessionTurnsReadback"] = turn_rows
        print("R3_B4_LIST_AND_READBACK_PASS")
    finally:
        rev = rt.safe_revoke_owned_users(release_dir, db_dir, owned_users)
        report["revoked"] = rev
        (out_dir / "b4_r3_summary.json").write_text(json.dumps(report, indent=2, ensure_ascii=False), encoding="utf-8")
        assert rev == {"enabledUsers": 0, "systemScopes": 0, "testRoles": 0, "ownedCount": len(owned_users)}


if __name__ == "__main__":
    main()
