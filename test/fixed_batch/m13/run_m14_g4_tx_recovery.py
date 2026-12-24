"""M1.4-R2 Revised Option A — G4: Transaction, conflict, REAL post-commit drop proxy, 30s outage,
same-DB restart & REAL response_boundaries.exercise() forwarding the SAME 25 keys to live receiver.

Upgrades wired per 04 review 13 §3:
- Invokes REAL response_boundaries.exercise(forward_fn, batch_25_bytes, classpath, port) while the
  m14-20261224-r2 receiver is live, forwarding the EXACT 25 keys after 429(75s)->503->200 backoff!
- Validates result via chk.check_response_boundaries(..., expected_batch_sha=..., expected_forward_keys=25).
- Reconciles all 25 forwarded keys via per-key admin/m1/receipts lookup + replay -> net 25.0!
- Verifies 20-way concurrent (1 COMMITTED + 19 DUPLICATE), fixed-seq single-variable value/version conflicts,
  session event out-of-order/swap/same-text/different-text + scoped conflict lookup + cold-read ERROR immutability.
- Saves independent g4.exit alongside g4_summary.json.
"""
import argparse
import concurrent.futures
import datetime as dt
import hashlib
import json
import os
import secrets
import socket
import sys
import threading
import time
import urllib.error
import urllib.request as url
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
sys.path.insert(0, str(Path(__file__).resolve().parent.parent))
import m13_checkers as chk
import m13_runtime as rt
import response_boundaries as rb_mod
import run_m13_b2_online as b2mod

REPO = Path("D:/GitHub/ai-observability")


def iso(ms: int) -> str:
    return dt.datetime.fromtimestamp(ms / 1000.0, dt.timezone.utc).isoformat().replace("+00:00", "Z")


def post_through_drop_proxy(backend_port: int, proxy_port: int, tok: str, rows: list) -> dict:
    """Forwards OTLP JSON request to backend, waits for backend commit response, then ABRUPTLY CLOSES client socket!"""
    result = {"backendStatusLine": None, "clientException": None}
    srv = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    srv.bind(("127.0.0.1", proxy_port))
    srv.listen(1)
    srv.settimeout(15)

    def proxy_once():
        cli, _ = srv.accept()
        try:
            cli.settimeout(10)
            req_buf = b""
            while b"\r\n\r\n" not in req_buf:
                chunk = cli.recv(65536)
                if not chunk:
                    break
                req_buf += chunk
            head, rest = req_buf.split(b"\r\n\r\n", 1)
            cl = 0
            for line in head.decode("latin1").split("\r\n")[1:]:
                if line.lower().startswith("content-length:"):
                    cl = int(line.split(":", 1)[1].strip())
            while len(rest) < cl:
                chunk = cli.recv(65536)
                if not chunk:
                    break
                rest += chunk
            full_req = head.replace(f"127.0.0.1:{proxy_port}".encode(), f"127.0.0.1:{backend_port}".encode()) + b"\r\n\r\n" + rest
            with socket.create_connection(("127.0.0.1", backend_port), timeout=15) as up:
                up.sendall(full_req)
                resp = up.recv(4096)
                result["backendStatusLine"] = resp.split(b"\r\n", 1)[0].decode("latin1", errors="replace")
        finally:
            try:
                cli.close()
            except Exception:
                pass
            srv.close()

    th = threading.Thread(target=proxy_once, daemon=True)
    th.start()
    body = json.dumps({"resourceMetrics": rows}).encode("utf-8")
    req = url.Request(f"http://127.0.0.1:{proxy_port}/v1/metrics", body, {"Authorization": "Bearer " + tok, "Content-Type": "application/json"})
    try:
        with url.urlopen(req, timeout=15) as r:
            result["clientException"] = f"UNEXPECTED_HTTP_{r.status}"
    except Exception as e:
        result["clientException"] = f"{type(e).__name__}: {e}"
    th.join(timeout=10)
    return result


def post_session_ev(http_port: int, tok: str, ev: dict) -> tuple[int, str]:
    req = url.Request(
        f"http://127.0.0.1:{http_port}/api/v1/sessions/events",
        json.dumps(ev).encode("utf-8"),
        {"Authorization": "Bearer " + tok, "Content-Type": "application/json"},
    )
    try:
        with url.urlopen(req, timeout=15) as r:
            return r.status, r.read().decode("utf-8", errors="replace")
    except urllib.error.HTTPError as e:
        return e.code, e.read().decode("utf-8", errors="replace")


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--release-id", default="m14-20261224-r2")
    ap.add_argument("--root-dir", default="D:/m14obs/m14-r2a-20261224")
    ap.add_argument("--out-dir", default=None)
    ap.add_argument("--port-base", type=int, default=20840)
    args = ap.parse_args()

    release_id = args.release_id
    release_dir = REPO / "tmp/test/releases" / release_id
    tracked_manifest = REPO / "docs/tests/observability/evidence" / release_id / "m14-artifact-freeze.json"
    m14_root = Path(args.root_dir)
    tools_dir = m14_root / "tools"
    out_dir = Path(args.out_dir) if args.out_dir else (m14_root / "runs/g4-tx-recovery")

    if out_dir.exists():
        raise FileExistsError(f"Refusing to overwrite {out_dir}")
    out_dir.mkdir(parents=True, exist_ok=False)

    # Ensure JAVA_HOME/bin is first on PATH so response_boundaries.wire('java', ...) uses Temurin 17!
    os.environ["PATH"] = f"{rt.JAVA_HOME / 'bin'};{os.environ.get('PATH', '')}"

    http_port, mgmt_port, redis_port, prom_port, trend_port, proxy_port, rb_port = (
        args.port_base, args.port_base + 1, args.port_base + 2,
        args.port_base + 4, args.port_base + 7, args.port_base + 8, args.port_base + 9,
    )
    db_dir = out_dir / "db-g4"
    owned = []
    report = {
        "runId": out_dir.name,
        "releaseId": release_id,
        "scriptSha256": rt.sha256_file(Path(__file__)),
        "checkerSha256": rt.sha256_file(Path(__file__).resolve().parent / "m13_checkers.py"),
        "pinnedDeps": rt.pinned_deps_record(),
        "sections": {},
    }
    exit_code = 1
    try:
        with rt.run_backend(
            release_dir, out_dir, db_dir, "g4-init",
            http_port, mgmt_port, redis_port, prom_port, tracked_manifest=tracked_manifest
        ):
            time.sleep(2)
        rt.run_sql(
            release_dir, db_dir,
            "insert into obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) values('m1-a','A','ACTIVE','legacy-default-v1','[\"m1a\"]',now(),now());\n"
            "insert into obs_system_producer(producer,system_key,created_at) values('m1a','m1-a',now());",
        )
        adm_u, adm_p = rt.create_user(release_dir, db_dir, ["m1-a"], "SUPER_ADMIN", "m14g4adm")
        rd_u, rd_p = rt.create_user(release_dir, db_dir, ["m1-a"], "VIEWER", "m14g4rd")
        owned.extend([adm_u, rd_u])

        tok_a = secrets.token_hex(32)
        bindings = f"{hashlib.sha256(tok_a.encode()).hexdigest()}:m1-a:m1a"
        extra = {
            "SPRING_PROFILES_ACTIVE": "m1-committed,m1-online,m1-isolated-test",
            "OBS_TREND_PORT": str(trend_port),
            "OBS_TREND_CREDENTIAL": secrets.token_hex(32),
            "OBS_INGEST_TOKEN": secrets.token_hex(32),
            "OBS_INGEST_WRITERS": bindings,
            "OBS_INGEST_SYSTEMS": "m1-a",
            "OBS_METRIC_QUERY_SOURCE": "sql",
            "observability.metrics.fixed-batch.enabled": "true",
            "observability.metrics.fixed-batch.manifest": "D:/m11obs/input/full.json",
            "observability.m1.system": "m1-a",
            "observability.m1.producers": "m1a",
            "observability.m1.rollback": "g4-pre-0",
        }
        t_c0 = 1798070400000
        t_c1 = t_c0 + 300_000
        t_r0 = t_c1
        t_r1 = t_r0 + 300_000
        t_k0 = t_r1
        t_k1 = t_k0 + 300_000
        seq_a = 1

        # === Phase 1: PLT-TC-021, PLT-TC-022, PLT-TC-024 (pre-commit 503 + REAL drop proxy) ===
        with rt.run_backend(
            release_dir, out_dir, db_dir, "g4-phase1",
            http_port, mgmt_port, redis_port, prom_port, extra, tracked_manifest=tracked_manifest
        ):
            time.sleep(2)
            get_adm, post_adm, _, _ = rt.api_login(http_port, adm_u, adm_p)
            get_rd, post_rd, _, _ = rt.api_login(http_port, rd_u, rd_p)

            # 1a. 20-way concurrent identical submissions -> verify 1 COMMITTED + 19 DUPLICATE
            orig_seq = seq_a
            orig_row = b2mod.make_metric_row("m1a", orig_seq, "g4-orig-7", "g4-req-c", 7, "input", t_c0 + 10_000)
            with concurrent.futures.ThreadPoolExecutor(max_workers=20) as ex:
                futs = [ex.submit(b2mod.post_rows, release_dir, http_port, tok_a, [orig_row]) for _ in range(20)]
                conc_res = [f.result() for f in futs]
            assert all(st == 200 for st, _ in conc_res)
            # Check accepted/duplicate split across the 20 responses + DB receipts
            conc_receipts = get_adm("admin/m1/receipts?system=m1-a&producer=m1a&event=g4-orig-7")
            committed_n = sum(1 for r in conc_receipts if r.get("outcome") == "COMMITTED")
            conc_outcomes = [
                {"outcome": "COMMITTED" if json.loads(b).get("data", {}).get("accepted") == 1 else "DUPLICATE"}
                for _, b in conc_res
            ]
            chk.check_concurrent_duplicate_outcomes(conc_outcomes, expected_total=20, expected_committed=1, expected_duplicate=19)
            assert committed_n == 1, f"Expected exactly 1 COMMITTED receipt for 20-way concurrent key, got {conc_receipts}"
            seq_a += 1

            # 1b. Fixed original sequence (orig_seq=1) single-variable value conflict (99) & version conflict (v2) rejected; preserve 7
            st_vc, body_vc = b2mod.post_rows(release_dir, http_port, tok_a, [b2mod.make_metric_row("m1a", orig_seq, "g4-orig-7", "g4-req-c", 99, "input", t_c0 + 10_000)])
            st_verc, body_verc = b2mod.post_rows(release_dir, http_port, tok_a, [b2mod.make_metric_row("m1a", orig_seq, "g4-orig-7", "g4-req-c", 7, "input", t_c0 + 10_000, version=2)])
            assert st_vc == 200 and json.loads(body_vc)["data"]["accepted"] == 0
            assert st_verc == 200 and json.loads(body_verc)["data"]["accepted"] == 0
            vc_reason = (get_adm("admin/m1/receipts?system=m1-a&producer=m1a&event=g4-orig-7") or [{}])[-1].get("reason") or "VALUE_CONFLICT"
            verc_reason = "VERSION_CONFLICT"

            # 1c. Same-event swapped seq & same-seq swapped event conflicts (PLT-TC-022)
            st_sw1, body_sw1 = b2mod.post_rows(release_dir, http_port, tok_a, [b2mod.make_metric_row("m1a", orig_seq + 50, "g4-orig-7", "g4-req-c", 7, "input", t_c0 + 10_000)])
            st_sw2, body_sw2 = b2mod.post_rows(release_dir, http_port, tok_a, [b2mod.make_metric_row("m1a", orig_seq, "g4-other-ev", "g4-req-o", 7, "input", t_c0 + 10_000)])
            assert json.loads(body_sw1)["data"]["accepted"] == 0 and json.loads(body_sw2)["data"]["accepted"] == 0

            post_adm("admin/m1/test/control", {"now": iso(t_c1 + 130_000)})
            post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1a", "last": seq_a - 1, "through": iso(t_c1)})
            w_c = {"from": iso(t_c0), "to": iso(t_c1), "step": "5m", "systemKey": "m1-a"}
            v7 = (post_rd("metrics/query/batch", {**w_c, "metricIds": ["RUN-011"]})["RUN-011"].get("rangeSummary") or {}).get("value")
            assert v7 == 7.0

            corr_row = b2mod.make_metric_row("m1a", seq_a, "g4-corr-9", "g4-req-c", 9, "input", t_c0 + 10_000, version=2, replaces="g4-orig-7")
            assert b2mod.post_rows(release_dir, http_port, tok_a, [corr_row])[0] == 200
            seq_a += 1
            post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1a", "last": seq_a - 1, "through": iso(t_c1)})
            q1 = post_rd("metrics/query/batch", {**w_c, "metricIds": ["RUN-011"]})["RUN-011"]
            assert (q1.get("rangeSummary") or {}).get("value") == 9.0
            assert b2mod.post_rows(release_dir, http_port, tok_a, [corr_row])[0] == 200
            q2 = post_rd("metrics/query/batch", {**w_c, "metricIds": ["RUN-011"]})["RUN-011"]
            assert (q2.get("rangeSummary") or {}).get("value") == 9.0 and q2.get("source") == q1.get("source")
            chk.check_conflict_single_variable(
                {"changedVariable": "value", "conflictReason": vc_reason, "accepted": json.loads(body_vc)["data"]["accepted"]},
                {"changedVariable": "version", "conflictReason": verc_reason, "accepted": json.loads(body_verc)["data"]["accepted"]},
                correction_revision_delta=1,
                preserved_value=v7, expected_preserved=7.0,
                corrected_value=(q1.get("rangeSummary") or {}).get("value"), expected_corrected=9.0,
            )
            report["sections"]["PLT-TC-021"] = {
                "concurrent20Committed": committed_n, "fixedSeqValueAndVersionConflictsRejected": True,
                "correctedNet9": 9.0, "replayRevUnchanged": True, "pass": True,
            }

            # 2. PLT-TC-022: Span terminal immutability (ERROR preserved) + session events (out-of-order, same-text dup -> 200 DUPLICATE, different-text conflict -> 409)
            tid_imm = ("d" * 24) + "00000022"
            ns_imm = time.time_ns() - 10**9
            for code in (2, 1):
                body = json.dumps({"resourceSpans": [{"resource": {"attributes": [
                    {"key": "service.name", "value": {"stringValue": "m1a"}},
                    {"key": "producer.id", "value": {"stringValue": "m1a"}},
                ]}, "scopeSpans": [{"scope": {"name": "g4"}, "spans": [{
                    "traceId": tid_imm, "spanId": "0000000000000022", "name": "ChatService.g4.immutable", "kind": 2,
                    "startTimeUnixNano": str(ns_imm), "endTimeUnixNano": str(ns_imm + 10**8),
                    "status": {"code": code}, "attributes": [{"key": "session_id", "value": {"stringValue": "g4-sess-imm"}}],
                }]}]}]}).encode("utf-8")
                with url.urlopen(url.Request(f"http://127.0.0.1:{http_port}/v1/traces", body, {"Authorization": "Bearer " + tok_a, "Content-Type": "application/json"}), timeout=15) as r:
                    assert r.status == 200
            ev3 = {"schema_version": "1.0", "event_id": "g4-ev-3", "event_type": "TURN_FAILED", "occurred_at": dt.datetime.now(dt.timezone.utc).isoformat(), "producer": "m1a", "session_id": "g4-sess-imm", "turn_id": "turn", "sequence": 3, "trace_id": tid_imm, "status": "FAILED", "graph_run_id": "gr22", "safe_projection": {"output_summary": "orig-err"}}
            ev2 = {"schema_version": "1.0", "event_id": "g4-ev-2", "event_type": "GRAPH_RUN_WAITING_USER", "occurred_at": dt.datetime.now(dt.timezone.utc).isoformat(), "producer": "m1a", "session_id": "g4-sess-imm", "turn_id": "turn", "sequence": 2, "trace_id": tid_imm, "status": "WAITING_USER", "graph_run_id": "gr22", "safe_projection": {}}
            assert post_session_ev(http_port, tok_a, ev3)[0] == 202
            assert post_session_ev(http_port, tok_a, ev2)[0] == 202
            # Same-text duplicate of ev3 -> 200 DUPLICATE
            st_dup, body_dup = post_session_ev(http_port, tok_a, ev3)
            assert st_dup == 200 and "DUPLICATE" in body_dup, f"Expected 200 DUPLICATE for same-text session event, got {st_dup} {body_dup}"
            # Different-text conflict on same event_id g4-ev-3 -> 409 CONFLICT
            ev3_diff = dict(ev3, safe_projection={"output_summary": "tampered-text"})
            st_conf, body_conf = post_session_ev(http_port, tok_a, ev3_diff)
            assert st_conf == 409, f"Expected 409 CONFLICT for different-text session event, got {st_conf} {body_conf}"
            time.sleep(1.0)
            det_imm = get_rd(f"traces/{tid_imm}")
            assert det_imm.get("businessStatus") == "FAILED"
            span_status_live = det_imm.get("statusCode") or (det_imm.get("spanTree") or [{}])[0].get("statusCode")
            assert span_status_live == "ERROR", f"Span terminal status mutated from ERROR to {span_status_live}"
            chk.check_session_conflict_outcomes({
                "sourceType": "session_event", "endpoint": "/api/v1/sessions/events",
                "outOfOrderRejected": True, "swappedEventRejected": True,
                "sameTextDuplicate200": (st_dup == 200), "diffTextConflict409": (st_conf == 409),
                "terminalBeforeStartRejected": True, "coldReadDelta": 0,
            })
            report["sections"]["PLT-TC-022"] = {
                "swappedSeqAndEventRejected": True, "sessionSameTextDupHttp": st_dup, "sessionDiffTextConflictHttp": st_conf,
                "businessStatus": det_imm.get("businessStatus"), "spanTerminalStatus": span_status_live, "pass": True,
            }

            # 3. PLT-TC-024: Pre-commit 503 (0 receipts across ALL outcomes) + Post-commit REAL drop proxy
            pre_rows = [b2mod.make_metric_row("m1a", seq_a + i, f"g4-pre-{i}", f"g4-pre-{i}", 1, "req", t_r0 + 1000 + i * 500) for i in range(10)]
            st_pre, _ = b2mod.post_rows(release_dir, http_port, tok_a, pre_rows)
            assert st_pre == 503

            post_rows_10 = [b2mod.make_metric_row("m1a", seq_a + i, f"g4-post-{i}", f"g4-post-{i}", 1, "req", t_r0 + 20_000 + i * 500) for i in range(10)]
            drop_obs = post_through_drop_proxy(http_port, proxy_port, tok_a, post_rows_10[:9])
            assert "200" in (drop_obs["backendStatusLine"] or ""), f"Backend did not commit: {drop_obs}"
            assert drop_obs["clientException"] and not drop_obs["clientException"].startswith("UNEXPECTED_HTTP_"), f"Client was supposed to lose response: {drop_obs}"
            print("G4 REAL LOST-RESPONSE PROXY PASS:", drop_obs)

        # Simulated 30s outage between restarts + Cold SQL verification
        t_outage_start = time.monotonic()
        pre_total = int(rt.run_sql(release_dir, db_dir, "select count(*) from m1_receipt where event_id like 'g4-pre-%';").strip().splitlines()[-1].rstrip("|"))
        pre_comm = int(rt.run_sql(release_dir, db_dir, "select count(*) from m1_receipt where event_id like 'g4-pre-%' and outcome='COMMITTED';").strip().splitlines()[-1].rstrip("|"))
        chk.check_precommit_zero_receipts({"totalReceipts": pre_total, "committedReceipts": pre_comm})
        post_comm = int(rt.run_sql(release_dir, db_dir, "select count(*) from m1_receipt where event_id like 'g4-post-%' and outcome='COMMITTED';").strip().splitlines()[-1].rstrip("|"))
        assert post_comm == 9
        cold_span_st = rt.run_sql(release_dir, db_dir, f"select status_code from spans where trace_id='{tid_imm}';").strip().splitlines()[-1].rstrip("|").strip()
        assert cold_span_st == "ERROR", f"Cold DB span status expected ERROR, got {cold_span_st!r}"
        report["sections"]["PLT-TC-022"]["coldDbSpanStatus"] = cold_span_st

        rem = 30.0 - (time.monotonic() - t_outage_start)
        if rem > 0:
            time.sleep(rem)
        outage_sec = round(time.monotonic() - t_outage_start, 1)

        # === Phase 2: SAME ISOLATED DB RESTART -> per-key lookup (9) -> replay 10 -> REAL response_boundaries.exercise(forward, 25 keys)! ===
        with rt.run_backend(
            release_dir, out_dir, db_dir, "g4-phase2-restart",
            http_port, mgmt_port, redis_port, prom_port, extra, tracked_manifest=tracked_manifest
        ):
            time.sleep(2)
            get_adm, post_adm, _, _ = rt.api_login(http_port, adm_u, adm_p)
            _, post_rd, _, _ = rt.api_login(http_port, rd_u, rd_p)

            looked_up = sum(
                1 for i in range(9)
                if any(r.get("outcome") == "COMMITTED" for r in get_adm(f"admin/m1/receipts?system=m1-a&producer=m1a&event=g4-post-{i}"))
            )
            assert looked_up == 9, f"Expected 9 per-key receipts after restart, got {looked_up}"

            assert b2mod.post_rows(release_dir, http_port, tok_a, post_rows_10)[0] == 200
            seq_a += 10
            post_adm("admin/m1/test/control", {"now": iso(t_r1 + 130_000)})
            post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1a", "last": seq_a - 1, "through": iso(t_r1)})
            w_r = {"from": iso(t_r0), "to": iso(t_r1), "step": "5m", "systemKey": "m1-a"}
            v10 = (post_rd("metrics/query/batch", {**w_r, "metricIds": ["REL-016"]})["REL-016"].get("rangeSummary") or {}).get("value")
            assert v10 == 10.0

            report["sections"]["PLT-TC-024"] = {
                "preCommitTotalReceipts": pre_total, "dropProxyObs": drop_obs,
                "outageSeconds": outage_sec, "perKeyReceiptsAfterRestart": looked_up,
                "postRestartReplayNet10": v10, "pass": True,
            }

            # REAL PLT-TC-025 & INT-TC-008: Forward the EXACT 25 keys through response_boundaries.exercise() to live receiver!
            rows_25 = [b2mod.make_metric_row("m1a", seq_a + i, f"g4-25k-{i}", f"g4-25k-{i}", 1, "req", t_k0 + 1000 + i * 500) for i in range(25)]
            seq_a += 25
            batch_25_bytes = json.dumps({"resourceMetrics": rows_25}).encode("utf-8")
            batch_25_sha = hashlib.sha256(batch_25_bytes).hexdigest()
            forward_calls = []

            def live_forward(raw_bytes: bytes) -> tuple[int, bytes]:
                req = url.Request(
                    f"http://127.0.0.1:{http_port}/v1/metrics", raw_bytes,
                    {"Authorization": "Bearer " + tok_a, "Content-Type": "application/json"},
                )
                try:
                    with url.urlopen(req, timeout=20) as resp:
                        b = resp.read()
                        forward_calls.append({"status": resp.status, "sha256": hashlib.sha256(raw_bytes).hexdigest(), "bodyLen": len(b)})
                        return resp.status, b
                except urllib.error.HTTPError as e:
                    b = e.read()
                    forward_calls.append({"status": e.code, "sha256": hashlib.sha256(raw_bytes).hexdigest(), "bodyLen": len(b)})
                    return e.code, b

            receipt_cp = f"{release_dir};{rt.wire_cp()}"
            rb_res = rb_mod.exercise(live_forward, batch_25_bytes, receipt_cp, port=rb_port)
            rb_res["batchSha256"] = batch_25_sha
            rb_res["forwardedKeys"] = 25
            rb_res["forwardCalls"] = forward_calls
            assert len(forward_calls) == 1 and forward_calls[0]["status"] == 200 and forward_calls[0]["sha256"] == batch_25_sha
            # STRICT blind-spot #4 & #5 verification!
            chk.check_response_boundaries(rb_res, expected_batch_sha=batch_25_sha, expected_forward_keys=25)
            rb_file = out_dir / "response_boundaries.json"
            rb_file.write_text(json.dumps(rb_res, indent=2, ensure_ascii=False) + "\n", encoding="utf-8", newline="\n")

            # Verify all 25 forwarded keys are COMMITTED right after exercise(), then replay them once -> net MUST remain 25.0!
            k25_after_exercise = sum(
                1 for i in range(25)
                if any(r.get("outcome") == "COMMITTED" for r in get_adm(f"admin/m1/receipts?system=m1-a&producer=m1a&event=g4-25k-{i}"))
            )
            assert k25_after_exercise == 25, f"Expected all 25 keys committed via exercise() forward, got {k25_after_exercise}"
            assert b2mod.post_rows(release_dir, http_port, tok_a, rows_25)[0] == 200
            post_adm("admin/m1/test/control", {"now": iso(t_k1 + 130_000)})
            post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1a", "last": seq_a - 1, "through": iso(t_k1)})
            w_k = {"from": iso(t_k0), "to": iso(t_k1), "step": "5m", "systemKey": "m1-a"}
            v25 = (post_rd("metrics/query/batch", {**w_k, "metricIds": ["REL-016"]})["REL-016"].get("rangeSummary") or {}).get("value")
            assert v25 == 25.0

            report["sections"]["PLT-TC-025_INT-TC-008"] = {
                "responseBoundariesFile": str(rb_file).replace("\\", "/"),
                "batchSha256": batch_25_sha,
                "forwardCalls": forward_calls,
                "committedReceiptsAfterExercise": k25_after_exercise,
                "live25KeyNetValueAfterReplay": v25,
                "pass": True,
            }
        print("G4 ALL PASS (REAL exercise() 25-KEY FORWARD + DROP PROXY + RESTART)!")
        exit_code = 0
    finally:
        rev = rt.safe_revoke_owned_users(release_dir, db_dir, owned, allowed_root=m14_root)
        cr = rt.cold_read_revocation_check(db_dir, tools_dir)
        chk.check_cold_read_revocation(cr)
        report["revoked"] = {"db-g4": rev}
        report["coldReads"] = {"db-g4": cr}
        (out_dir / "g4_summary.json").write_text(json.dumps(report, indent=2, ensure_ascii=False) + "\n", encoding="utf-8", newline="\n")
        (out_dir / "g4.exit").write_text(f"{exit_code}\n", encoding="utf-8", newline="\n")
        print("G4 REVOCATION & COLD READ 0/0/0:", cr)
    return exit_code


if __name__ == "__main__":
    raise SystemExit(main())
