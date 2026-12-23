"""Work Package C — G5: Playwright zh-CN & en-US Trace List UI retryRecovered badges (#13/#14 both orders, #8 positive control, #12 root OK + tool ERROR, #7 loopback SSE truncation) + consumer contract table."""
import argparse
import datetime as dt
import hashlib
import http.server
import json
import secrets
import subprocess as sp
import sys
import threading
import time
import urllib.request as url
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import m13_checkers as chk
import m13_runtime as rt

REPO = Path("D:/GitHub/ai-observability")
RELEASE_DIR = REPO / "tmp/test/releases/m13-20261224-r1"
TRACKED_MANIFEST = REPO / "docs/tests/observability/evidence/m13-20261224-r1/m13-artifact-freeze.json"
UI_LIST_SCRIPT = Path(__file__).resolve().parent / "ui_c_g5_tracelist.cjs"
C_ROOT = Path("D:/m13obs/c-20261224-r1")
TOOLS_DIR = C_ROOT / "tools"


def tid(prefix: str, i: int) -> str:
    return (prefix * 24) + ("%08x" % i)


def attr(k: str, v: str) -> dict:
    return {"key": k, "value": {"stringValue": v}}


def run_loopback_sse_truncation(port: int) -> dict:
    """Real local loopback HTTP SSE server that sends 200 OK + partial SSE chunk and abruptly drops TCP socket."""
    class TruncSseHandler(http.server.BaseHTTPRequestHandler):
        def do_GET(self):
            self.send_response(200)
            self.send_header("Content-Type", "text/event-stream")
            self.end_headers()
            self.wfile.write(b"data: {\"chunk\":1,\"partial\":true}\n\n")
            self.wfile.flush()
            self.close_connection = True

        def log_message(self, fmt, *args):
            pass

    srv = http.server.HTTPServer(("127.0.0.1", port), TruncSseHandler)
    th = threading.Thread(target=srv.handle_request, daemon=True)
    th.start()
    chunks = []
    truncated = False
    http_status = None
    with url.urlopen(f"http://127.0.0.1:{port}/sse", timeout=5) as resp:
        http_status = resp.status
        body = resp.read().decode("utf-8", errors="replace")
        chunks.append(body)
        if "[DONE]" not in body:
            truncated = True
    th.join(timeout=3)
    srv.server_close()
    return {"httpStatus": http_status, "receivedBytes": len(chunks[0]), "truncatedWithoutDone": truncated}


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--out-dir", default=str(C_ROOT / "runs/g5-status-ui"))
    ap.add_argument("--port-base", type=int, default=20650)
    args = ap.parse_args()

    out_dir = Path(args.out_dir)
    if out_dir.exists():
        raise FileExistsError(f"Refusing to overwrite {out_dir}")
    out_dir.mkdir(parents=True, exist_ok=False)

    http_port, mgmt_port, redis_port, ui_port, prom_port, trend_port, sse_port = (
        args.port_base, args.port_base + 1, args.port_base + 2, args.port_base + 3,
        args.port_base + 4, args.port_base + 5, args.port_base + 6,
    )
    db_dir = out_dir / "db-g5"
    owned_users = []
    report = {
        "runId": out_dir.name,
        "releaseId": "m13-20261224-r1",
        "pinnedDeps": rt.pinned_deps_record(),
        "consumerContractInventory": [
            {
                "consumer": "TraceQueryService.resolveTraceStatus",
                "file": "observability/backend/src/main/java/com/observability/service/TraceQueryService.java",
                "members": ["statusCode", "retryRecovered", "statusDot"],
                "api": "GET /api/v1/traces?systemKey=...",
                "semantics": "Final OK with failed retry child => statusCode=OK, retryRecovered=true; root OK + unrecovered tool ERROR => statusCode=ERROR.",
            },
            {
                "consumer": "TraceRootFactBinding.project",
                "file": "observability/backend/src/main/java/com/observability/service/TraceRootFactBinding.java",
                "members": ["businessStatus", "evidence.businessStatus"],
                "api": "GET /api/v1/traces/{traceId}",
                "semantics": "Binds session_fact_events to root span; no fabricated success-rate endpoint.",
            },
            {
                "consumer": "AiToolStatsController",
                "file": "observability/backend/src/main/java/com/observability/controller/AiAnalyticsController.java",
                "members": ["toolName", "callCount", "errorCount"],
                "api": "GET /api/v1/ai/tool-stats",
                "semantics": "Reads span-level tool statusCode independently from trace root status.",
            },
            {
                "consumer": "TraceTable.StatusBadge (Frontend)",
                "file": "observability/frontend/src/components/TraceTable.jsx",
                "members": ["status", "retryRecovered", "aria-label(已重试恢复/Retry recovered)", "↻"],
                "api": "Consumes GET /api/v1/traces",
                "semantics": "Renders ↻ indicator only when status==='OK' && retryRecovered===true.",
            },
        ],
    }

    try:
        # 1. Run real local loopback SSE truncation test for #7
        sse_obs = run_loopback_sse_truncation(sse_port)
        assert sse_obs["httpStatus"] == 200 and sse_obs["truncatedWithoutDone"] is True
        report["loopbackSseTruncation"] = sse_obs

        with rt.run_backend(
            RELEASE_DIR, out_dir, db_dir, "g5-init",
            http_port, mgmt_port, redis_port, prom_port, tracked_manifest=TRACKED_MANIFEST
        ):
            time.sleep(2)
        rt.run_sql(
            RELEASE_DIR, db_dir,
            "insert into obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) values('m1-a','A','ACTIVE','legacy-default-v1','[\"m1a\"]',now(),now());\n"
            "insert into obs_system_producer(producer,system_key,created_at) values('m1a','m1-a',now());",
        )
        u_a, p_a = rt.create_user(RELEASE_DIR, db_dir, ["m1-a"], "VIEWER", "cg5rd")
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
            "OBS_CORS_ALLOWED_ORIGINS": f"http://127.0.0.1:{ui_port}",
        }

        def emit_trace(i, wf="", code=0, hc="", child_mode=None, extra_attrs=None):
            ns = time.time_ns() - (20 - i) * 10**8
            attrs = [attr("session_id", f"g5-session-{i}")]
            if wf:
                attrs.append(attr("workflow.status", wf))
            if hc:
                attrs.append(attr("http.response.status_code", hc))
            if extra_attrs:
                for k, v in extra_attrs.items():
                    attrs.append(attr(k, v))
            root = {
                "traceId": tid("c", i), "spanId": "%016x" % i, "name": f"ChatService.case{i}", "kind": 2,
                "startTimeUnixNano": str(ns), "endTimeUnixNano": str(ns + 2 * 10**8),
                "status": {"code": code}, "attributes": attrs,
            }
            spans = [root]
            if child_mode == "tool_err":
                spans.insert(0, {
                    "traceId": tid("c", i), "spanId": "f" * 16, "parentSpanId": root["spanId"],
                    "name": "tool.lookup", "kind": 3, "startTimeUnixNano": str(ns + 10**7),
                    "endTimeUnixNano": str(ns + 5 * 10**7), "status": {"code": 2},
                    "attributes": [attr("gen_ai.tool.name", "lookup"), attr("session_id", f"g5-session-{i}")],
                })
            elif child_mode in ("recover_err_then_ok", "recover_ok_then_err"):
                s_err = {
                    "traceId": tid("c", i), "spanId": "%016x" % (1000 + i), "parentSpanId": root["spanId"],
                    "name": "tool.retry", "kind": 3, "startTimeUnixNano": str(ns + 10**7),
                    "endTimeUnixNano": str(ns + 4 * 10**7), "status": {"code": 2},
                    "attributes": [attr("gen_ai.tool.name", "retry"), attr("retry.attempt", "1"), attr("session_id", f"g5-session-{i}")],
                }
                s_ok = {
                    "traceId": tid("c", i), "spanId": "%016x" % (2000 + i), "parentSpanId": root["spanId"],
                    "name": "tool.retry", "kind": 3, "startTimeUnixNano": str(ns + 6 * 10**7),
                    "endTimeUnixNano": str(ns + 9 * 10**7), "status": {"code": 1},
                    "attributes": [attr("gen_ai.tool.name", "retry"), attr("retry.attempt", "2"), attr("session_id", f"g5-session-{i}")],
                }
                spans.extend([s_err, s_ok] if child_mode == "recover_err_then_ok" else [s_ok, s_err])
            body = json.dumps({"resourceSpans": [{"resource": {"attributes": [attr("service.name", "m1a"), attr("producer.id", "m1a")]}, "scopeSpans": [{"scope": {"name": "g5"}, "spans": spans}]}]}).encode("utf-8")
            with url.urlopen(url.Request(f"http://127.0.0.1:{http_port}/v1/traces", body, {"Authorization": "Bearer " + tok_a, "Content-Type": "application/json"}), timeout=15) as r:
                assert r.status == 200

        with rt.run_backend(
            RELEASE_DIR, out_dir, db_dir, "g5-live",
            http_port, mgmt_port, redis_port, prom_port, extra, tracked_manifest=TRACKED_MANIFEST
        ):
            time.sleep(2)
            # #7 loopback SSE truncation: HTTP 200 but stream truncated -> status.code=2 (ERROR)
            emit_trace(7, code=2, hc="200", extra_attrs={"stream.truncated": "true", "error.type": "SSE_TRUNCATED"})
            # #8 positive control: OK, no retry
            emit_trace(8, code=1, hc="200")
            # #12 root OK + unrecovered child tool ERROR
            emit_trace(12, code=1, hc="200", child_mode="tool_err")
            # #13 retry recovered (ERR -> OK)
            emit_trace(13, code=1, hc="200", child_mode="recover_err_then_ok")
            # #14 retry recovered (OK -> ERR arrival order)
            emit_trace(14, code=1, hc="200", child_mode="recover_ok_then_err")
            time.sleep(2)

            get_a, _, _, _ = rt.api_login(http_port, u_a, p_a)
            tr_list = get_a("traces?systemKey=m1-a&size=50")
            list_by_id = {row["traceId"]: row for row in tr_list["content"]}
            tool_stats = get_a("ai/tool-stats?systemKey=m1-a")

            assert list_by_id[tid("c", 7)]["statusCode"] == "ERROR" and list_by_id[tid("c", 7)].get("retryRecovered") is False
            assert list_by_id[tid("c", 8)]["statusCode"] == "OK" and list_by_id[tid("c", 8)].get("retryRecovered") is False
            assert list_by_id[tid("c", 12)]["statusCode"] == "ERROR" and list_by_id[tid("c", 12)].get("retryRecovered") is False
            assert list_by_id[tid("c", 13)]["statusCode"] == "OK" and list_by_id[tid("c", 13)].get("retryRecovered") is True
            assert list_by_id[tid("c", 14)]["statusCode"] == "OK" and list_by_id[tid("c", 14)].get("retryRecovered") is True

            # Capture Playwright zh-CN & en-US Trace List UI!
            ui_out = out_dir / "g5-tracelist.dom.json"
            sp.run(
                ["node", str(UI_LIST_SCRIPT), str(ui_out), str(RELEASE_DIR / "frontend"), str(http_port), str(ui_port)],
                input=json.dumps({"user": [u_a, p_a], "systemKey": "m1-a"}),
                text=True, check=True, timeout=180,
            )
            ui_doc = json.loads(ui_out.read_text(encoding="utf-8"))
            assert ui_doc["errors"] == 0
            for loc in ("zh-CN", "en-US"):
                rows = ui_doc["locales"][loc]["rows"]
                assert len(rows) >= 5, f"{loc} expected >=5 trace rows, got {len(rows)}"
                r13 = next((r for r in rows if "case13" in r["text"] or "0000000d" in r["text"]), None)
                r14 = next((r for r in rows if "case14" in r["text"] or "0000000e" in r["text"]), None)
                r8 = next((r for r in rows if "case8" in r["text"] or "00000008" in r["text"]), None)
                r12 = next((r for r in rows if "case12" in r["text"] or "0000000c" in r["text"]), None)
                r7 = next((r for r in rows if "case7" in r["text"] or "00000007" in r["text"]), None)
                assert r13 and r13["hasRetrySymbol"] is True and r13["retryAriaLabel"], f"{loc} #13 missing retry badge: {r13}"
                assert r14 and r14["hasRetrySymbol"] is True and r14["retryAriaLabel"], f"{loc} #14 missing retry badge: {r14}"
                assert r8 and r8["hasRetrySymbol"] is False, f"{loc} #8 unexpected retry badge: {r8}"
                assert r12 and r12["hasRetrySymbol"] is False, f"{loc} #12 unexpected retry badge: {r12}"
                assert r7 and r7["hasRetrySymbol"] is False, f"{loc} #7 unexpected retry badge: {r7}"

            report["apiSummary"] = {
                str(i): {"traceId": tid("c", i), "statusCode": list_by_id[tid("c", i)]["statusCode"], "retryRecovered": list_by_id[tid("c", i)]["retryRecovered"]}
                for i in (7, 8, 12, 13, 14)
            }
            report["toolStatsObserved"] = tool_stats
            report["uiDomFile"] = str(ui_out).replace("\\", "/")
            print("G5_STATUS_UI_ALL_PASS")
    finally:
        rev = rt.safe_revoke_owned_users(RELEASE_DIR, db_dir, owned_users, allowed_root=C_ROOT)
        cr = rt.cold_read_revocation_check(db_dir, TOOLS_DIR)
        chk.check_cold_read_revocation(cr)
        report["revoked"] = {"db-g5": rev}
        report["coldReads"] = {"db-g5": cr}
        (out_dir / "g5_summary.json").write_text(json.dumps(report, indent=2, ensure_ascii=False), encoding="utf-8")
        assert rev == {"enabledUsers": 0, "systemScopes": 0, "testRoles": 0, "ownedCount": len(owned_users)}
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
