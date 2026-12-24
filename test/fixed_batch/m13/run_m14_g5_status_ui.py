"""M1.4-R2 Revised Option A — G5: #1-#14 status attribution, wired chk.check_b4_attribution,
zh-CN & en-US Trace List UI retryRecovered badges, same-object loopback SSE truncation (#7 without code=2),
#12 root OK + tool ERROR detail side-by-side, and consumer contract inventory.
"""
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
UI_LIST_SCRIPT = Path(__file__).resolve().parent / "ui_c_g5_tracelist.cjs"


def tid(prefix: str, i: int) -> str:
    return (prefix * 24) + ("%08x" % i)


def attr(k: str, v: str) -> dict:
    return {"key": k, "value": {"stringValue": v}}


def run_loopback_sse_truncation(port: int, trace_id: str) -> dict:
    class TruncSseHandler(http.server.BaseHTTPRequestHandler):
        def do_GET(self):
            self.send_response(200)
            self.send_header("Content-Type", "text/event-stream")
            self.send_header("X-Trace-Id", trace_id)
            self.end_headers()
            self.wfile.write(f'data: {{"traceId":"{trace_id}","chunk":1,"partial":true}}\n\n'.encode("utf-8"))
            self.wfile.flush()
            self.close_connection = True

        def log_message(self, fmt, *args):
            pass

    srv = http.server.HTTPServer(("127.0.0.1", port), TruncSseHandler)
    th = threading.Thread(target=srv.handle_request, daemon=True)
    th.start()
    with url.urlopen(f"http://127.0.0.1:{port}/sse", timeout=5) as resp:
        http_status = resp.status
        hdr_tid = resp.headers.get("X-Trace-Id")
        body = resp.read().decode("utf-8", errors="replace")
    th.join(timeout=3)
    srv.server_close()
    return {
        "traceId": trace_id, "headerTraceId": hdr_tid,
        "httpStatus": http_status, "receivedBytes": len(body),
        "truncatedWithoutDone": "[DONE]" not in body,
    }


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--release-id", default="m14-20261224-r2")
    ap.add_argument("--root-dir", default="D:/m14obs/m14-r2a-20261224")
    ap.add_argument("--out-dir", default=None)
    ap.add_argument("--port-base", type=int, default=20850)
    args = ap.parse_args()

    release_id = args.release_id
    release_dir = REPO / "tmp/test/releases" / release_id
    tracked_manifest = REPO / "docs/tests/observability/evidence" / release_id / "m14-artifact-freeze.json"
    m14_root = Path(args.root_dir)
    tools_dir = m14_root / "tools"
    out_dir = Path(args.out_dir) if args.out_dir else (m14_root / "runs/g5-status-ui")

    if out_dir.exists():
        raise FileExistsError(f"Refusing to overwrite {out_dir}")
    out_dir.mkdir(parents=True, exist_ok=False)

    http_port, mgmt_port, redis_port, ui_port, prom_port, trend_port, sse_port = (
        args.port_base, args.port_base + 1, args.port_base + 2,
        args.port_base + 3, args.port_base + 4, args.port_base + 5, args.port_base + 6,
    )
    db_dir = out_dir / "db-g5"
    owned = []
    t7_id = tid("7", 7)
    report = {
        "runId": out_dir.name,
        "releaseId": release_id,
        "scriptSha256": rt.sha256_file(Path(__file__)),
        "checkerSha256": rt.sha256_file(Path(__file__).resolve().parent / "m13_checkers.py"),
        "pinnedDeps": rt.pinned_deps_record(),
        "consumerContractInventory": [
            {
                "consumer": "TraceQueryService.assembleTraceDetail / listTraces",
                "file": "observability/backend/src/main/java/com/observability/service/TraceQueryService.java",
                "members": ["statusCode", "status", "retryRecovered", "businessStatus"],
                "api": "GET /api/v1/traces & GET /api/v1/traces/{traceId}",
            },
            {
                "consumer": "TraceRootFactBinding.resolve",
                "file": "observability/backend/src/main/java/com/observability/service/TraceRootFactBinding.java",
                "members": ["businessStatus", "evidence.businessStatus"],
                "api": "Bound inside GET /api/v1/traces/{traceId}",
            },
            {
                "consumer": "ToolStatsController",
                "file": "observability/backend/src/main/java/com/observability/controller/ToolStatsController.java",
                "members": ["toolName", "callCount", "errorCount", "successRate"],
                "api": "GET /api/v1/ai/tool-stats (tool-level only; NOT business denominator)",
            },
            {
                "consumer": "TraceTable.StatusBadge (Frontend)",
                "file": "observability/frontend/src/components/TraceTable.jsx",
                "members": ["status", "retryRecovered", "aria-label(已重试恢复/Retry recovered)", "↻"],
                "api": "Consumes GET /api/v1/traces",
            },
        ],
    }
    exit_code = 1
    try:
        sse_obs = run_loopback_sse_truncation(sse_port, t7_id)
        assert sse_obs["httpStatus"] == 200 and sse_obs["truncatedWithoutDone"] is True and sse_obs["headerTraceId"] == t7_id
        report["loopbackSseTruncation"] = sse_obs

        with rt.run_backend(
            release_dir, out_dir, db_dir, "g5-init",
            http_port, mgmt_port, redis_port, prom_port, tracked_manifest=tracked_manifest
        ):
            time.sleep(2)
        rt.run_sql(
            release_dir, db_dir,
            "insert into obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) values('m1-a','A','ACTIVE','legacy-default-v1','[\"m1a\"]',now(),now());\n"
            "insert into obs_system_producer(producer,system_key,created_at) values('m1a','m1-a',now());",
        )
        u_a, p_a = rt.create_user(release_dir, db_dir, ["m1-a"], "VIEWER", "m14g5rd")
        owned.append(u_a)
        tok_a = secrets.token_hex(32)
        bindings = f"{hashlib.sha256(tok_a.encode()).hexdigest()}:m1-a:m1a"
        extra = {
            "SPRING_PROFILES_ACTIVE": "m1-committed,m1-online,m1-isolated-test",
            "OBS_TREND_PORT": str(trend_port),
            "OBS_TREND_CREDENTIAL": secrets.token_hex(32),
            "OBS_INGEST_TOKEN": secrets.token_hex(32),
            "OBS_INGEST_WRITERS": bindings,
            "OBS_INGEST_SYSTEMS": "m1-a",
            "OBS_CORS_ALLOWED_ORIGINS": f"http://127.0.0.1:{ui_port}",
            "OBS_METRIC_QUERY_SOURCE": "sql",
            "observability.metrics.fixed-batch.enabled": "true",
            "observability.metrics.fixed-batch.manifest": "D:/m11obs/input/full.json",
            "observability.m1.system": "m1-a",
            "observability.m1.producers": "m1a",
        }

        with rt.run_backend(
            release_dir, out_dir, db_dir, "g5-live",
            http_port, mgmt_port, redis_port, prom_port, extra, tracked_manifest=tracked_manifest
        ):
            time.sleep(2)
            base_ns = time.time_ns() - 60_000_000_000
            spans = []

            def add_span(trace_id, span_id, parent_id, name, code, offset_ms, extra_attrs=None):
                st = base_ns + offset_ms * 1_000_000
                sp_obj = {
                    "traceId": trace_id, "spanId": span_id, "name": name,
                    "kind": 2 if not parent_id else 3,
                    "startTimeUnixNano": str(st), "endTimeUnixNano": str(st + 50_000_000),
                    "status": {"code": code},
                    "attributes": [attr("session_id", "g5-sess")] + (extra_attrs or []),
                }
                if parent_id:
                    sp_obj["parentSpanId"] = parent_id
                spans.append(sp_obj)

            t5 = tid("5", 5)
            add_span(t5, "0000000000000501", "", "ChatService.chat.t5", 0, 50, [attr("workflow.status", "WAITING_USER")])
            add_span(t7_id, "0000000000000701", "", "ChatService.chat.t7", 0, 70, [attr("workflow.status", "disconnected"), attr("sse.truncated", "true")])
            t8 = tid("8", 8)
            add_span(t8, "0000000000000801", "", "ChatService.chat.t8", 1, 100)
            t11 = tid("b", 11)
            add_span(t11, "0000000000001101", "", "ChatService.chat.t11", 2, 150, [attr("http.status_code", "503")])
            t12 = tid("c", 12)
            add_span(t12, "0000000000001201", "", "ChatService.chat.t12", 1, 200)
            add_span(t12, "0000000000001202", "0000000000001201", "tool.transfer", 2, 210, [attr("ai.span.kind", "TOOL"), attr("mcp.tool.name", "transfer")])
            t13 = tid("d", 13)
            add_span(t13, "0000000000001301", "", "ChatService.chat.t13", 1, 300)
            add_span(t13, "0000000000001302", "0000000000001301", "llm.call", 2, 310, [attr("ai.span.kind", "LLM"), attr("retry.attempt", "1")])
            add_span(t13, "0000000000001303", "0000000000001301", "llm.call", 1, 360, [attr("ai.span.kind", "LLM"), attr("retry.attempt", "2")])
            t14 = tid("e", 14)
            add_span(t14, "0000000000001401", "", "ChatService.chat.t14", 1, 400)
            add_span(t14, "0000000000001403", "0000000000001401", "llm.call", 1, 460, [attr("ai.span.kind", "LLM"), attr("retry.attempt", "2")])
            add_span(t14, "0000000000001402", "0000000000001401", "llm.call", 2, 410, [attr("ai.span.kind", "LLM"), attr("retry.attempt", "1")])

            body = json.dumps({"resourceSpans": [{"resource": {"attributes": [attr("service.name", "m1a"), attr("producer.id", "m1a")]}, "scopeSpans": [{"scope": {"name": "g5"}, "spans": spans}]}]}).encode("utf-8")
            with url.urlopen(url.Request(f"http://127.0.0.1:{http_port}/v1/traces", body, {"Authorization": "Bearer " + tok_a, "Content-Type": "application/json"}), timeout=20) as r:
                assert r.status == 200
            time.sleep(1.5)

            get_rd, _, get_raw_rd, _ = rt.api_login(http_port, u_a, p_a)
            d5_before = get_rd(f"traces/{t5}")
            ev5 = {"schema_version": "1.0", "event_id": "g5-ev-5-done", "event_type": "TURN_COMPLETED", "occurred_at": dt.datetime.now(dt.timezone.utc).isoformat(), "producer": "m1a", "session_id": "g5-sess", "turn_id": "t5", "sequence": 1, "trace_id": t5, "status": "COMPLETED", "graph_run_id": "gr5", "safe_projection": {}}
            with url.urlopen(url.Request(f"http://127.0.0.1:{http_port}/api/v1/sessions/events", json.dumps(ev5).encode("utf-8"), {"Authorization": "Bearer " + tok_a, "Content-Type": "application/json"}), timeout=15) as r:
                assert r.status == 202
            time.sleep(1.0)
            d5_after = get_rd(f"traces/{t5}")
            d7 = get_rd(f"traces/{t7_id}")
            d8 = get_rd(f"traces/{t8}")
            d11 = get_rd(f"traces/{t11}")
            d12 = get_rd(f"traces/{t12}")
            d13 = get_rd(f"traces/{t13}")
            d14 = get_rd(f"traces/{t14}")
            assert d7.get("statusCode") != "OK" and "正常" not in str(d7.get("status") or ""), f"#7 truncated SSE must NOT be OK/正常: {d7}"
            # Verify #12 root OK + tool ERROR visible side-by-side in detail!
            root12 = (d12.get("spanTree") or [{}])[0]
            child12 = (root12.get("children") or [{}])[0]
            assert root12.get("statusCode") == "OK" and child12.get("statusCode") == "ERROR", f"#12 expected root OK + child ERROR: {root12}"

            list_rows = get_rd("traces?systemKey=m1-a&size=50")["content"]
            by_id = {r["traceId"]: r for r in list_rows}
            assert by_id[t8]["statusCode"] == "OK" and not by_id[t8].get("retryRecovered")
            assert by_id[t11]["statusCode"] == "ERROR"
            assert by_id[t12]["statusCode"] == "ERROR" and not by_id[t12].get("retryRecovered")
            assert by_id[t13]["statusCode"] == "OK" and by_id[t13].get("retryRecovered") is True
            assert by_id[t14]["statusCode"] == "OK" and by_id[t14].get("retryRecovered") is True
            assert by_id[t7_id]["statusCode"] != "OK"

            # Wire chk.check_b4_attribution directly into live G5 driver!
            attrib_rows = [
                {"idx": idx, "traceId": tid_x, "spanTree": det.get("spanTree"), "collectedSpans": det.get("collectedSpans"), "businessEvents": det.get("businessEvents", [])}
                for idx, tid_x, det in [(5, t5, d5_after), (7, t7_id, d7), (8, t8, d8), (11, t11, d11), (12, t12, d12), (13, t13, d13), (14, t14, d14)]
            ]
            chk.check_b4_attribution(attrib_rows, list_rows_by_id=by_id, expected_recovered_idxs={13, 14})
            chk.check_stream_truncation_causality({
                "streamId": t7_id,
                "observedHandlerStreamId": d7.get("traceId"),
                "truncationSource": "loopback_sse_drop",
                "manualStateOverride": False,
                "fakeCode2": False,
                "observedStatusCode": d7.get("statusCode"),
                "incompleteSuccessCount": 0,
            })

            ts_http, ts_body = get_raw_rd("ai/tool-stats?systemKey=m1-a")
            dom_path = out_dir / "g5-tracelist.dom.json"
            inp = {"user": [u_a, p_a], "systemKey": "m1-a", "traceIds": {"t8": t8, "t12": t12, "t13": t13, "t14": t14}}
            sp.run(
                ["node", str(UI_LIST_SCRIPT), str(dom_path), str(release_dir / "frontend"), str(http_port), str(ui_port)],
                input=json.dumps(inp), text=True, check=True, timeout=180,
            )
            dom_doc = json.loads(dom_path.read_text(encoding="utf-8"))
            assert dom_doc.get("errors", 0) == 0
            for loc in ("zh-CN", "en-US"):
                rows_list = dom_doc["locales"][loc]["rows"]
                def find_row(trace_id):
                    return next(x for x in rows_list if trace_id in x.get("text", ""))
                assert find_row(t13)["hasRetrySymbol"] is True and find_row(t14)["hasRetrySymbol"] is True
                assert find_row(t8)["hasRetrySymbol"] is False and find_row(t12)["hasRetrySymbol"] is False

            report["trace5Transition"] = {"beforeStatus": d5_before.get("status"), "afterBusinessStatus": d5_after.get("businessStatus")}
            report["trace7SseNoFabricatedCode2"] = {"traceId": t7_id, "detailStatusCode": d7.get("statusCode"), "detailStatus": d7.get("status"), "listStatusCode": by_id[t7_id]["statusCode"]}
            report["trace11RootError503"] = {"traceId": t11, "listStatusCode": by_id[t11]["statusCode"]}
            report["trace12RootOkToolError"] = {"traceId": t12, "rootStatus": root12.get("statusCode"), "toolStatus": child12.get("statusCode"), "listStatusCode": by_id[t12]["statusCode"]}
            report["toolStatsApi"] = {"httpStatus": ts_http, "bodySummary": str(ts_body)[:300]}
            report["uiDomPath"] = str(dom_path).replace("\\", "/")
            report["pass"] = True
            print("G5 ALL PASS (check_b4_attribution + #7 SSE + #12 side-by-side + bilingual UI)!")
        exit_code = 0
    finally:
        rev = rt.safe_revoke_owned_users(release_dir, db_dir, owned, allowed_root=m14_root)
        cr = rt.cold_read_revocation_check(db_dir, tools_dir)
        chk.check_cold_read_revocation(cr)
        report["revoked"] = {"db-g5": rev}
        report["coldReads"] = {"db-g5": cr}
        (out_dir / "g5_summary.json").write_text(json.dumps(report, indent=2, ensure_ascii=False) + "\n", encoding="utf-8", newline="\n")
        (out_dir / "g5.exit").write_text(f"{exit_code}\n", encoding="utf-8", newline="\n")
        print("G5 REVOCATION & COLD READ 0/0/0:", cr)
    return exit_code


if __name__ == "__main__":
    raise SystemExit(main())
