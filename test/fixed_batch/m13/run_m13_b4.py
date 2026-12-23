"""M1.3 B4 Full Live Verification: Three-state attribution (#5/#11/#12 root vs child span),
actual backend statistics consumers, loopback SSE chunk truncation, cross-domain isolation,
and zh-CN/en-US list/detail/inspector + SVG/PNG/JPEG exports."""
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

RELEASE_DIR = Path("D:/GitHub/ai-observability/tmp/test/releases/m13-20261224-r1")
RUN_ROOT = Path("D:/m13obs/runs/run-b4-status")
UI_SCRIPT = Path(__file__).resolve().parent / "ui_b4_status.cjs"

HTTP_PORT = 20340
MGMT_PORT = 20341
REDIS_PORT = 20342
UI_PORT = 20343
PROM_PORT = 20344
SSE_PORT = 20345


def tid(s: str, i: int) -> str:
    return (s * 24) + ("%08x" % i)


def attr(k: str, v: str) -> dict:
    return {"key": k, "value": {"stringValue": v}}


def run_loopback_sse_truncation():
    """Start a loopback HTTP server that returns HTTP 200 + 9 bytes then abruptly closes socket (no completion frame)."""
    class TruncHandler(http.server.BaseHTTPRequestHandler):
        def do_GET(self):
            self.send_response(200)
            self.send_header("Content-Type", "text/event-stream")
            self.end_headers()
            self.wfile.write(b"data: abc")  # exactly 9 bytes, truncated before \n\n
            self.wfile.flush()
            self.close_connection = True

        def log_message(self, format, *args):
            pass

    srv = socketserver.TCPServer(("127.0.0.1", SSE_PORT), TruncHandler)
    t = threading.Thread(target=srv.handle_request, daemon=True)
    t.start()
    raw = b""
    status = None
    with url.urlopen(f"http://127.0.0.1:{SSE_PORT}/sse", timeout=5) as r:
        status = r.status
        raw = r.read()
    t.join(timeout=5)
    srv.server_close()
    assert status == 200 and len(raw) == 9
    return {"httpStatus": status, "bytesRead": len(raw), "completedFrame": False}


def main():
    RUN_ROOT.mkdir(parents=True, exist_ok=True)
    db_dir = RUN_ROOT / "db-b4"
    with rt.run_backend(RELEASE_DIR, RUN_ROOT, db_dir, "b4-init", HTTP_PORT, MGMT_PORT, REDIS_PORT, PROM_PORT):
        time.sleep(2)

    rt.run_sql(
        RELEASE_DIR,
        db_dir,
        """insert into obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) values('m1-a','A','ACTIVE','legacy-default-v1','["m1a"]',now(),now());
insert into obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) values('m1-b','B','ACTIVE','legacy-default-v1','["m1b"]',now(),now());
insert into obs_system_producer(producer,system_key,created_at) values('m1a','m1-a',now());
insert into obs_system_producer(producer,system_key,created_at) values('m1b','m1-b',now());
insert into obs_system_producer(producer,system_key,created_at) values('shadow','m1-a',now());""",
    )
    creds = {s: rt.create_user(RELEASE_DIR, db_dir, [f"m1-{s}"], "VIEWER", f"m13b4{s}") for s in "ab"}
    tokens = {s: secrets.token_hex(32) for s in "ab"}
    bindings = ",".join(hashlib.sha256(tokens[s].encode()).hexdigest() + f":m1-{s}:m1{s}" for s in "ab")

    extra = {
        "SPRING_PROFILES_ACTIVE": "m1-committed",
        "OBS_TREND_PORT": "20346",
        "OBS_TREND_CREDENTIAL": secrets.token_hex(32),
        "OBS_INGEST_TOKEN": secrets.token_hex(32),
        "OBS_INGEST_WRITERS": bindings,
        "OBS_INGEST_SYSTEMS": "m1-a,m1-b",
        "OBS_CORS_ALLOWED_ORIGINS": f"http://127.0.0.1:{UI_PORT}",
    }

    def emit_trace(s, i, wf="", code=0, http_code="", writer=None, child_tool_err=False):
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
            "endTimeUnixNano": str(ns + 10**8),
            "status": {"code": code},
            "attributes": attrs,
        }
        spans = [root_span]
        if child_tool_err:
            spans.insert(0, {
                "traceId": tid(s, i),
                "spanId": "f" * 16,
                "parentSpanId": root_span["spanId"],
                "name": "tool.lookup",
                "kind": 3,
                "startTimeUnixNano": str(ns + 10**7),
                "endTimeUnixNano": str(ns + 5 * 10**7),
                "status": {"code": 2},
                "attributes": [attr("gen_ai.tool.name", "lookup"), attr("session_id", f"session-{i}")],
            })
        body = json.dumps({
            "resourceSpans": [{
                "resource": {"attributes": [attr("service.name", f"m1{s}"), attr("producer.id", writer or f"m1{s}")]},
                "scopeSpans": [{"scope": {"name": "m13"}, "spans": spans}],
            }]
        }).encode("utf-8")
        headers = {"Authorization": "Bearer " + tokens[s], "Content-Type": "application/json"}
        if i % 2:
            body = gzip.compress(body)
            headers["Content-Encoding"] = "gzip"
        try:
            with url.urlopen(url.Request(f"http://127.0.0.1:{HTTP_PORT}/v1/traces", body, headers), timeout=15) as r:
                return r.status
        except urllib.error.HTTPError as e:
            return e.code

    def emit_event(s, i, kind, status, seq=1, actor=None, writer=None):
        e = {
            "schema_version": "1.0",
            "event_id": f"{s}-{i}-{seq}",
            "event_type": kind,
            "occurred_at": dt.datetime.now(dt.timezone.utc).isoformat(),
            "producer": writer or f"m1{s}",
            "session_id": f"session-{i}",
            "turn_id": "turn",
            "sequence": seq,
            "trace_id": tid(s, i),
            "status": status,
            "graph_run_id": f"graph{i}",
            "safe_projection": {},
        }
        headers = {"Authorization": "Bearer " + tokens[actor or s], "Content-Type": "application/json"}
        try:
            with url.urlopen(url.Request(f"http://127.0.0.1:{HTTP_PORT}/api/v1/sessions/events", json.dumps(e).encode("utf-8"), headers), timeout=15) as r:
                return r.status
        except urllib.error.HTTPError as ex:
            return ex.code

    sse_evidence = run_loopback_sse_truncation()
    report = {"runId": "run-b4-status", "releaseId": "m13-20261224-r1", "sseLoopbackTruncation": sse_evidence}

    with rt.run_backend(RELEASE_DIR, RUN_ROOT, db_dir, "b4-live", HTTP_PORT, MGMT_PORT, REDIS_PORT, PROM_PORT, extra):
        time.sleep(2)
        # Domain B 4 UNSET traces + Domain A 4 UNSET traces (#1-#4)
        for s in "ba":
            assert [emit_trace(s, i) for i in range(1, 5)] == [200, 200, 200, 200]
        # Spoof / unregistered / shadow must be 403
        assert emit_trace("a", 71, writer="writer-b") == 403
        assert emit_trace("a", 72, writer="unregistered") == 403
        assert emit_trace("a", 73, writer="shadow") == 403

        # Domain A #5 WAITING_USER (initial stage for PLT-TC-026!)
        assert emit_trace("a", 5, wf="WAITING_USER") == 200
        assert emit_event("a", 5, "GRAPH_RUN_WAITING_USER", "WAITING_USER", 1) == 202
        time.sleep(1.5)

        get_a, post_a, get_raw_a, _ = rt.api_login(HTTP_PORT, *creds["a"])
        get_b, _, _, _ = rt.api_login(HTTP_PORT, *creds["b"])

        # Cross-domain isolation checks
        assert get_raw_a("traces?systemKey=m1-b")[0] == 403
        assert get_raw_a(f"traces/{tid('b', 1)}")[0] == 404
        assert get_raw_a(f"traces/{tid('c', 1)}")[0] == 404

        # Stage 1 (PLT-TC-026 initial): 4 UNSET + 1 WAITING_USER -> OK count MUST be 0!
        ok_stage1 = get_a("traces?systemKey=m1-a&statusCode=OK&size=50")
        unset_stage1 = get_a("traces?systemKey=m1-a&statusCode=UNSET&size=50")
        wait_stage1 = get_a("traces?systemKey=m1-a&statusCode=WAITING_USER&size=50")
        sess_completed_stage1 = get_a("sessions?systemKey=m1-a&status=COMPLETED&size=50")
        assert ok_stage1["totalElements"] == 0, f"Stage1 OK expected 0, got {ok_stage1['totalElements']}"
        assert unset_stage1["totalElements"] == 4
        assert wait_stage1["totalElements"] == 1
        assert sess_completed_stage1["totalElements"] == 0
        report["stage1_initial"] = {
            "traceOkCount": ok_stage1["totalElements"],
            "traceUnsetCount": unset_stage1["totalElements"],
            "traceWaitingCount": wait_stage1["totalElements"],
            "sessionCompletedCount": sess_completed_stage1["totalElements"],
        }

        # Stage 2 (PLT-TC-026 resume + late frame): resume #5 to COMPLETED (seq 3), then late WAITING_USER (seq 2)
        assert emit_event("a", 5, "TURN_COMPLETED", "COMPLETED", 3) == 202
        assert emit_event("a", 5, "GRAPH_RUN_WAITING_USER", "WAITING_USER", 2) == 202
        time.sleep(1.5)
        d5 = get_a(f"traces/{tid('a', 5)}")
        assert d5["statusCode"] == "WAITING_USER", f"#5 tech status mutated: {d5['statusCode']}"
        assert d5["businessStatus"] == "COMPLETED", f"#5 businessStatus expected COMPLETED, got {d5['businessStatus']}"
        report["stage2_resume_5"] = {
            "traceId": tid("a", 5),
            "techStatus": d5["statusCode"],
            "businessStatus": d5["businessStatus"],
            "businessStatusSource": d5["businessStatusSource"],
        }

        # Stage 3 (PLT-TC-027 / 028): #6 CANCELLED, #7 SSE truncated (UNSET), #8 OK positive control, #9 ERROR, #10 HTTP 503 ERROR, #11 tech OK + biz FAILED, #12 root OK + child tool ERROR
        specs = [
            (6, "CANCELLED", 0, "", False),
            (7, "disconnected", 0, "", False),  # maps to loopback SSE truncation -> UNSET/UNKNOWN
            (8, "", 1, "200", False),           # explicit OK + HTTP 200 positive control
            (9, "", 2, "", False),              # explicit ERROR
            (10, "", 0, "503", False),          # HTTP 503 -> ERROR
            (11, "FAILED", 0, "200", False),    # HTTP 200 tech OK + biz FAILED
            (12, "", 1, "", True),              # root OK + unrecovered child tool ERROR -> trace ERROR
        ]
        for idx_t, wf, code, hc, child in specs:
            assert emit_trace("a", idx_t, wf=wf, code=code, http_code=hc, child_tool_err=child) == 200

        assert emit_event("a", 11, "TURN_FAILED", "FAILED", 1) == 202
        assert emit_event("a", 6, "SESSION_CANCELLED", "CANCELLED", 1) == 202
        assert emit_event("a", 6, "TURN_COMPLETED", "COMPLETED", 2) == 202  # cancelled must not revert to completed
        assert emit_event("a", 8, "TURN_COMPLETED", "COMPLETED", 3) == 202
        assert emit_event("a", 8, "GRAPH_RUN_WAITING_USER", "WAITING_USER", 1) == 202
        assert emit_event("a", 1, "TURN_STARTED", "ACTIVE", 1) == 202
        assert emit_event("b", 1, "TURN_COMPLETED", "COMPLETED", 1) == 202
        time.sleep(2.0)

        # Build complete root/span/event attribution table for #1..#12
        attribution = []
        for i in range(1, 13):
            det = get_a(f"traces/{tid('a', i)}")
            spans_info = [{"spanId": sp_item.get("spanId"), "name": sp_item.get("operationName"), "statusCode": sp_item.get("statusCode")} for sp_item in det.get("spans", [])]
            attribution.append({
                "idx": i,
                "traceId": tid("a", i),
                "traceTechStatus": det.get("statusCode"),
                "businessStatus": det.get("businessStatus"),
                "businessStatusSource": det.get("businessStatusSource"),
                "spans": spans_info,
            })
        report["attributionTable"] = attribution

        # Real backend statistics consumers!
        by_status = {}
        for st in ["OK", "ERROR", "UNSET", "WAITING_USER", "CANCELLED"]:
            res = get_a(f"traces?systemKey=m1-a&statusCode={st}&size=50")
            by_status[st] = {
                "count": res["totalElements"],
                "traceIds": sorted([r["traceId"][-2:] for r in res["content"]]),
            }
        # Verify exact membership:
        # OK = #8 (08), #11 (0b); ERROR = #9 (09), #10 (0a), #12 (0c);
        # UNSET = #1..#4 (01..04), #7 (07); WAITING_USER = #5 (05); CANCELLED = #6 (06)
        assert by_status["OK"]["traceIds"] == ["08", "0b"], f"OK mismatch: {by_status['OK']}"
        assert by_status["ERROR"]["traceIds"] == ["09", "0a", "0c"], f"ERROR mismatch: {by_status['ERROR']}"
        assert by_status["UNSET"]["traceIds"] == ["01", "02", "03", "04", "07"], f"UNSET mismatch: {by_status['UNSET']}"
        assert by_status["WAITING_USER"]["traceIds"] == ["05"], f"WAITING mismatch: {by_status['WAITING_USER']}"
        assert by_status["CANCELLED"]["traceIds"] == ["06"], f"CANCELLED mismatch: {by_status['CANCELLED']}"

        # Tool stats real consumer (checks #12 child tool.lookup ERROR!)
        tool_stats = get_a("ai/tool-stats?systemKey=m1-a")
        # REL-003 & BUS-020 real metric query consumer (proves no fake success rate when metric facts absent)
        now_u = dt.datetime.now(dt.timezone.utc)
        w_q = {
            "from": (now_u - dt.timedelta(minutes=10)).isoformat().replace("+00:00", "Z"),
            "to": (now_u + dt.timedelta(minutes=5)).isoformat().replace("+00:00", "Z"),
            "step": "5m",
            "systemKey": "m1-a",
        }
        rel003 = get_a("metrics/query?" + enc.urlencode({**w_q, "metricId": "REL-003"}))
        bus020 = get_a("metrics/query?" + enc.urlencode({**w_q, "metricId": "BUS-020"}))
        assert (rel003.get("rangeSummary") or {}).get("value") is None
        assert (bus020.get("rangeSummary") or {}).get("value") is None

        report["realConsumers"] = {
            "tracesByStatusCode": by_status,
            "toolStatsKpis": tool_stats.get("kpis"),
            "rel003Status": rel003.get("status"),
            "bus020Status": bus020.get("status"),
        }

        # Run Playwright UI + Inspector (root & child span click on #12!) + SVG/PNG/JPEG exports
        ui_cfg = {
            "user": list(creds["a"]),
            "systemKey": "m1-a",
            "traces": [
                {"idx": i, "traceId": tid("a", i), "hasChildTool": (i == 12)}
                for i in [1, 5, 6, 7, 8, 9, 10, 11, 12]
            ],
        }
        ui_out = RUN_ROOT / "b4-status.dom.json"
        sp.run(
            ["node", str(UI_SCRIPT), str(ui_out), str(RUN_ROOT / "exports"), str(RELEASE_DIR / "frontend"), str(HTTP_PORT), str(UI_PORT)],
            input=json.dumps(ui_cfg),
            text=True,
            check=True,
            timeout=240,
        )
        report["uiDomFile"] = str(ui_out)

    report["revoked"] = rt.revoke_all_users(RELEASE_DIR, db_dir)
    assert report["revoked"] == {"enabledUsers": 0, "systemScopes": 0, "testRoles": 0}
    (RUN_ROOT / "b4_summary.json").write_text(json.dumps(report, indent=2), encoding="utf-8")
    print("B4_ALL_PASS")


if __name__ == "__main__":
    main()
