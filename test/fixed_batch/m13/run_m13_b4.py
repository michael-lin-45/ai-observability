"""M1.3-R2 B4 Full Live Verification:
- Parameterized (--release-dir, --out-dir, --port-base), refuses overwrite.
- Reads REAL TraceDetailVO fields: spanTree AND collectedSpans (fails loudly if empty!).
- Records full businessEvents sequence + failure-then-recovery BOTH orders (#13 & #14, PLT-TC-027 retryRecovered=true)!
- Verifies real backend consumers + explicitly documents contract boundary (no trace-derived business success rate endpoint).
- Saves sanitized SVG + PNG + JPEG exports with SVG text node attribution.
"""
import argparse
import datetime as dt
import gzip
import hashlib
import http.server
import json
import secrets
import socketserver
import subprocess as sp
import sys
import threading
import time
import urllib.error
import urllib.parse as enc
import urllib.request as url
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import m13_runtime as rt
import test_m13_checkers_negative as chk

TRACKED_MANIFEST = Path("D:/GitHub/ai-observability/docs/tests/observability/evidence/m13-20261224-r1/m13-artifact-freeze.json")
UI_SCRIPT = Path(__file__).resolve().parent / "ui_b4_status.cjs"


def tid(s: str, i: int) -> str:
    return (s * 24) + ("%08x" % i)


def attr(k: str, v: str) -> dict:
    return {"key": k, "value": {"stringValue": v}}


def flatten_span_tree(nodes: list[dict]) -> list[dict]:
    out = []
    for n in nodes or []:
        out.append({
            "spanId": n.get("spanId"),
            "parentSpanId": n.get("parentSpanId"),
            "name": n.get("operationName") or n.get("name"),
            "statusCode": n.get("statusCode"),
        })
        out.extend(flatten_span_tree(n.get("children") or []))
    return out


def run_loopback_sse_truncation(sse_port: int):
    class TruncHandler(http.server.BaseHTTPRequestHandler):
        def do_GET(self):
            self.send_response(200)
            self.send_header("Content-Type", "text/event-stream")
            self.end_headers()
            self.wfile.write(b"data: abc")
            self.wfile.flush()
            self.close_connection = True

        def log_message(self, format, *args):
            pass

    srv = socketserver.TCPServer(("127.0.0.1", sse_port), TruncHandler)
    t = threading.Thread(target=srv.handle_request, daemon=True)
    t.start()
    with url.urlopen(f"http://127.0.0.1:{sse_port}/sse", timeout=5) as r:
        status = r.status
        raw = r.read()
    t.join(timeout=5)
    srv.server_close()
    assert status == 200 and len(raw) == 9
    return {"httpStatus": status, "bytesRead": len(raw), "completedFrame": False}


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--release-dir", default="D:/GitHub/ai-observability/tmp/test/releases/m13-20261224-r1")
    ap.add_argument("--out-dir", required=True)
    ap.add_argument("--run-id", default="r2-b4-status")
    ap.add_argument("--port-base", type=int, default=20440)
    args = ap.parse_args()

    release_dir = Path(args.release_dir)
    out_dir = Path(args.out_dir)
    if out_dir.exists():
        raise FileExistsError(f"Refusing to overwrite existing output directory: {out_dir}")
    out_dir.mkdir(parents=True, exist_ok=False)

    http_port, mgmt_port, redis_port, ui_port, prom_port, sse_port, trend_port = (
        args.port_base, args.port_base + 1, args.port_base + 2, args.port_base + 3,
        args.port_base + 4, args.port_base + 5, args.port_base + 6
    )

    db_dir = out_dir / "db-b4"
    with rt.run_backend(release_dir, out_dir, db_dir, f"{args.run_id}-init", http_port, mgmt_port, redis_port, prom_port, tracked_manifest=TRACKED_MANIFEST):
        time.sleep(2)

    rt.run_sql(
        release_dir,
        db_dir,
        """insert into obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) values('m1-a','A','ACTIVE','legacy-default-v1','["m1a"]',now(),now());
insert into obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) values('m1-b','B','ACTIVE','legacy-default-v1','["m1b"]',now(),now());
insert into obs_system_producer(producer,system_key,created_at) values('m1a','m1-a',now());
insert into obs_system_producer(producer,system_key,created_at) values('m1b','m1-b',now());
insert into obs_system_producer(producer,system_key,created_at) values('shadow','m1-a',now());""",
    )
    creds = {s: rt.create_user(release_dir, db_dir, [f"m1-{s}"], "VIEWER", f"r2b4{s}") for s in "ab"}
    tokens = {s: secrets.token_hex(32) for s in "ab"}
    bindings = ",".join(hashlib.sha256(tokens[s].encode()).hexdigest() + f":m1-{s}:m1{s}" for s in "ab")

    extra = {
        "SPRING_PROFILES_ACTIVE": "m1-committed",
        "OBS_TREND_PORT": str(trend_port),
        "OBS_TREND_CREDENTIAL": secrets.token_hex(32),
        "OBS_INGEST_TOKEN": secrets.token_hex(32),
        "OBS_INGEST_WRITERS": bindings,
        "OBS_INGEST_SYSTEMS": "m1-a,m1-b",
        "OBS_CORS_ALLOWED_ORIGINS": f"http://127.0.0.1:{ui_port}",
    }

    sent_events = {}

    def emit_trace(s, i, wf="", code=0, http_code="", writer=None, child_mode=None):
        ns = time.time_ns() - 10**9
        attrs = [attr("session_id", f"session-{i}")]
        if wf:
            attrs.append(attr("workflow.status", wf))
        if http_code:
            attrs.append(attr("http.response.status_code", http_code))
        root_span = {
            "traceId": tid(s, i),
            "spanId": "%016x" % i,
            "name": "ChatService.chat",
            "kind": 2,
            "startTimeUnixNano": str(ns),
            "endTimeUnixNano": str(ns + 2 * 10**8),
            "status": {"code": code},
            "attributes": attrs,
        }
        spans = [root_span]
        if child_mode == "tool_err":
            spans.insert(0, {
                "traceId": tid(s, i), "spanId": "f" * 16, "parentSpanId": root_span["spanId"],
                "name": "tool.lookup", "kind": 3, "startTimeUnixNano": str(ns + 10**7), "endTimeUnixNano": str(ns + 5 * 10**7),
                "status": {"code": 2}, "attributes": [attr("gen_ai.tool.name", "lookup"), attr("session_id", f"session-{i}")],
            })
        elif child_mode in ("recover_err_then_ok", "recover_ok_after_err_reversed_order"):
            # Two attempts of same tool: attempt 1 ERROR (t+10ms), attempt 2 OK (t+60ms), sent in either array order!
            sp_err = {
                "traceId": tid(s, i), "spanId": ("%016x" % (1000 + i)), "parentSpanId": root_span["spanId"],
                "name": "tool.retry", "kind": 3, "startTimeUnixNano": str(ns + 10**7), "endTimeUnixNano": str(ns + 4 * 10**7),
                "status": {"code": 2}, "attributes": [attr("gen_ai.tool.name", "retry"), attr("retry.attempt", "1"), attr("session_id", f"session-{i}")],
            }
            sp_ok = {
                "traceId": tid(s, i), "spanId": ("%016x" % (2000 + i)), "parentSpanId": root_span["spanId"],
                "name": "tool.retry", "kind": 3, "startTimeUnixNano": str(ns + 6 * 10**7), "endTimeUnixNano": str(ns + 9 * 10**7),
                "status": {"code": 1}, "attributes": [attr("gen_ai.tool.name", "retry"), attr("retry.attempt", "2"), attr("session_id", f"session-{i}")],
            }
            spans.extend([sp_err, sp_ok] if child_mode == "recover_err_then_ok" else [sp_ok, sp_err])
        body = json.dumps({
            "resourceSpans": [{
                "resource": {"attributes": [attr("service.name", f"m1{s}"), attr("producer.id", writer or f"m1{s}")]},
                "scopeSpans": [{"scope": {"name": "m13r2"}, "spans": spans}],
            }]
        }).encode("utf-8")
        headers = {"Authorization": "Bearer " + tokens[s], "Content-Type": "application/json"}
        if i % 2:
            body = gzip.compress(body)
            headers["Content-Encoding"] = "gzip"
        try:
            with url.urlopen(url.Request(f"http://127.0.0.1:{http_port}/v1/traces", body, headers), timeout=15) as r:
                return r.status
        except urllib.error.HTTPError as e:
            return e.code

    def emit_event(s, i, kind, status, seq=1, actor=None, writer=None):
        eid = f"{s}-{i}-{seq}"
        e = {
            "schema_version": "1.0", "event_id": eid, "event_type": kind,
            "occurred_at": dt.datetime.now(dt.timezone.utc).isoformat(),
            "producer": writer or f"m1{s}", "session_id": f"session-{i}",
            "turn_id": "turn", "sequence": seq, "trace_id": tid(s, i),
            "status": status, "graph_run_id": f"graph{i}", "safe_projection": {},
        }
        headers = {"Authorization": "Bearer " + tokens[actor or s], "Content-Type": "application/json"}
        try:
            with url.urlopen(url.Request(f"http://127.0.0.1:{http_port}/api/v1/sessions/events", json.dumps(e).encode("utf-8"), headers), timeout=15) as r:
                code = r.status
        except urllib.error.HTTPError as ex:
            code = ex.code
        if s == "a" and actor is None and writer is None:
            sent_events.setdefault(i, []).append({"eventId": eid, "sequence": seq, "eventType": kind, "status": status, "httpStatus": code})
        return code

    sse_evidence = run_loopback_sse_truncation(sse_port)
    report = {
        "runId": args.run_id,
        "releaseId": "m13-20261224-r1",
        "pinnedDeps": rt.pinned_deps_record(),
        "sseLoopbackTruncation": sse_evidence,
    }

    with rt.run_backend(release_dir, out_dir, db_dir, args.run_id, http_port, mgmt_port, redis_port, prom_port, extra, tracked_manifest=TRACKED_MANIFEST):
        time.sleep(2)
        for s in "ba":
            assert [emit_trace(s, i) for i in range(1, 5)] == [200, 200, 200, 200]
        assert emit_trace("a", 71, writer="writer-b") == 403
        assert emit_trace("a", 72, writer="unregistered") == 403
        assert emit_trace("a", 73, writer="shadow") == 403

        assert emit_trace("a", 5, wf="WAITING_USER") == 200
        assert emit_event("a", 5, "GRAPH_RUN_WAITING_USER", "WAITING_USER", 1) == 202
        time.sleep(1.5)

        get_a, _, get_raw_a, _ = rt.api_login(http_port, *creds["a"])
        assert get_raw_a("traces?systemKey=m1-b")[0] == 403
        assert get_raw_a(f"traces/{tid('b', 1)}")[0] == 404
        assert get_raw_a(f"traces/{tid('c', 1)}")[0] == 404

        # Stage 1 (PLT-TC-026 initial): 4 UNSET + 1 WAITING_USER -> OK=0, COMPLETED=0
        ok1 = get_a("traces?systemKey=m1-a&statusCode=OK&size=50")
        un1 = get_a("traces?systemKey=m1-a&statusCode=UNSET&size=50")
        wa1 = get_a("traces?systemKey=m1-a&statusCode=WAITING_USER&size=50")
        sc1 = get_a("sessions?systemKey=m1-a&status=COMPLETED&size=50")
        assert ok1["totalElements"] == 0 and un1["totalElements"] == 4 and wa1["totalElements"] == 1 and sc1["totalElements"] == 0
        report["stage1_initial"] = {
            "expectedSuccessNumerator": [],
            "excludedMembers": {"UNSET": ["01", "02", "03", "04"], "WAITING_USER": ["05"]},
            "traceOkCount": ok1["totalElements"],
            "sessionCompletedCount": sc1["totalElements"],
        }

        # Stage 2 (PLT-TC-026 resume + late frame)
        assert emit_event("a", 5, "TURN_COMPLETED", "COMPLETED", 3) == 202
        assert emit_event("a", 5, "GRAPH_RUN_WAITING_USER", "WAITING_USER", 2) == 202
        time.sleep(1.5)
        d5 = get_a(f"traces/{tid('a', 5)}")
        assert d5["statusCode"] == "WAITING_USER" and d5["businessStatus"] == "COMPLETED"
        report["stage2_resume_5"] = {"traceId": tid("a", 5), "techStatus": d5["statusCode"], "businessStatus": d5["businessStatus"]}

        # Stage 3: #6-#12 + #13/#14 failure-then-recovery BOTH orders!
        specs = [
            (6, "CANCELLED", 0, "", None),
            (7, "disconnected", 0, "", None),
            (8, "", 1, "200", None),
            (9, "", 2, "", None),
            (10, "", 0, "503", None),
            (11, "FAILED", 0, "200", None),
            (12, "", 1, "", "tool_err"),
            (13, "", 1, "200", "recover_err_then_ok"),
            (14, "", 1, "200", "recover_ok_after_err_reversed_order"),
        ]
        for idx_t, wf, code, hc, cm in specs:
            assert emit_trace("a", idx_t, wf=wf, code=code, http_code=hc, child_mode=cm) == 200

        assert emit_event("a", 11, "TURN_FAILED", "FAILED", 1) == 202
        assert emit_event("a", 6, "SESSION_CANCELLED", "CANCELLED", 1) == 202
        assert emit_event("a", 6, "TURN_COMPLETED", "COMPLETED", 2) == 202
        assert emit_event("a", 8, "TURN_COMPLETED", "COMPLETED", 3) == 202
        assert emit_event("a", 8, "GRAPH_RUN_WAITING_USER", "WAITING_USER", 1) == 202
        assert emit_event("a", 1, "TURN_STARTED", "ACTIVE", 1) == 202
        assert emit_event("b", 1, "TURN_COMPLETED", "COMPLETED", 1) == 202
        time.sleep(2.0)

        # Build REAL attribution table reading spanTree AND collectedSpans from TraceDetailVO!
        attribution = []
        for i in range(1, 15):
            det = get_a(f"traces/{tid('a', i)}")
            tree_flat = flatten_span_tree(det.get("spanTree") or [])
            collected = [
                {"spanId": sp_item.get("spanId"), "parentSpanId": sp_item.get("parentSpanId"), "name": sp_item.get("operationName") or sp_item.get("name"), "statusCode": sp_item.get("statusCode")}
                for sp_item in (det.get("collectedSpans") or [])
            ]
            assert len(tree_flat) >= 1 and len(collected) >= 1, f"Empty spanTree/collectedSpans on trace #{i}!"
            attribution.append({
                "idx": i,
                "traceId": tid("a", i),
                "traceTechStatus": det.get("statusCode"),
                "retryRecovered": det.get("retryRecovered"),
                "businessStatus": det.get("businessStatus"),
                "businessStatusSource": det.get("businessStatusSource"),
                "spanTree": tree_flat,
                "collectedSpans": collected,
                "businessEvents": sent_events.get(i, []),
            })
        chk.check_b4_attribution(attribution)
        # Verify #12 has 2 spans (root OK + child tool ERROR) and #13/#14 recovered OK!
        assert len(attribution[11]["collectedSpans"]) == 2
        assert attribution[12]["traceTechStatus"] == "OK" and attribution[13]["traceTechStatus"] == "OK"
        report["attributionTable"] = attribution

        # Real backend consumers
        by_status = {}
        for st in ["OK", "ERROR", "UNSET", "WAITING_USER", "CANCELLED"]:
            res = get_a(f"traces?systemKey=m1-a&statusCode={st}&size=50")
            by_status[st] = {"count": res["totalElements"], "traceIds": sorted([r["traceId"][-2:] for r in res["content"]])}
        assert by_status["OK"]["traceIds"] == ["08", "0b", "0d", "0e"], f"OK mismatch: {by_status['OK']}"
        assert by_status["ERROR"]["traceIds"] == ["09", "0a", "0c"], f"ERROR mismatch: {by_status['ERROR']}"
        assert by_status["UNSET"]["traceIds"] == ["01", "02", "03", "04", "07"]
        assert by_status["WAITING_USER"]["traceIds"] == ["05"]
        assert by_status["CANCELLED"]["traceIds"] == ["06"]

        tool_stats = get_a("ai/tool-stats?systemKey=m1-a")
        now_u = dt.datetime.now(dt.timezone.utc)
        w_q = {"from": (now_u - dt.timedelta(minutes=10)).isoformat().replace("+00:00", "Z"), "to": (now_u + dt.timedelta(minutes=5)).isoformat().replace("+00:00", "Z"), "step": "5m", "systemKey": "m1-a"}
        rel003 = get_a("metrics/query?" + enc.urlencode({**w_q, "metricId": "REL-003"}))
        bus020 = get_a("metrics/query?" + enc.urlencode({**w_q, "metricId": "BUS-020"}))
        assert (rel003.get("rangeSummary") or {}).get("value") is None
        assert (bus020.get("rangeSummary") or {}).get("value") is None

        report["realConsumers"] = {
            "tracesByStatusCode": by_status,
            "toolStatsKpis": tool_stats.get("kpis"),
            "rel003Status": rel003.get("status"),
            "bus020Status": bus020.get("status"),
            "contractGapNote": "Platform has no trace/session-derived business success-rate aggregate API; REL-003 requires RAW_REQUEST_OUTCOME metric facts and BUS-020 requires external business facts; both return empty/NO_DATA/WAITING_EXTERNAL rather than fabricating a rate.",
        }

        # Playwright UI + SVG/PNG/JPEG exports
        ui_cfg = {
            "user": list(creds["a"]),
            "systemKey": "m1-a",
            "traces": [{"idx": i, "traceId": tid("a", i), "hasChildTool": (i == 12)} for i in [1, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14]],
        }
        ui_out = out_dir / "b4-status.dom.json"
        sp.run(
            ["node", str(UI_SCRIPT), str(ui_out), str(out_dir / "exports"), str(release_dir / "frontend"), str(http_port), str(ui_port)],
            input=json.dumps(ui_cfg),
            text=True,
            check=True,
            timeout=240,
        )
        report["uiDomFile"] = str(ui_out)

    report["revoked"] = rt.revoke_all_users(release_dir, db_dir)
    assert report["revoked"] == {"enabledUsers": 0, "systemScopes": 0, "testRoles": 0}
    (out_dir / "b4_summary.json").write_text(json.dumps(report, indent=2), encoding="utf-8")
    print("R2_B4_ALL_PASS")


if __name__ == "__main__":
    main()
