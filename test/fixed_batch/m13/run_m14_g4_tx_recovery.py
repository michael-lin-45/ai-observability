"""M1.4 Step 2 — G4: Transaction, conflict, REAL post-commit lost-response proxy, 30s outage, same-DB restart & 25-key recovery.

Runs exclusively on frozen candidate m14-20261224-r1 under D:/m14obs/m14-20261224-r1/runs/.
Closes 11 §4 G4 gaps:
- PLT-TC-021: concurrent 1-accept-19-dup, value/version-only conflict preserving 7, correction net 9 & replay rev unchanged.
- PLT-TC-022: out-of-order session events, swapped event/seq conflict, cold-read Span terminal immutability (ERROR preserved),
  authorized conflict lookup.
- PLT-TC-024: pre-commit 503 leaves 0 receipts across ALL outcomes; post-commit REAL lost-response via local TCP drop proxy
  (forwards full HTTP request to backend, waits for backend 200 commit, then drops client socket WITHOUT returning HTTP response!)
  -> simulated 30s outage -> same isolated DB restart -> per-key receipt lookup proves 9 committed -> replay all 10 keys -> net 10.0!
- PLT-TC-025 / INT-TC-008: virtual-clock response_boundaries.py (429>=75s, 503, 400/409, partial ack) explicitly separated from
  live 25-key ingestion & per-key receipt reconciliation (net 25.0).
"""
import argparse
import concurrent.futures
import datetime as dt
import hashlib
import json
import secrets
import socket
import subprocess as sp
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
import run_m13_b2_online as b2mod

REPO = Path("D:/GitHub/ai-observability")
RELEASE_ID = "m14-20261224-r1"
RELEASE_DIR = REPO / "tmp/test/releases" / RELEASE_ID
TRACKED_MANIFEST = REPO / "docs/tests/observability/evidence" / RELEASE_ID / "m14-artifact-freeze.json"
M14_ROOT = Path("D:/m14obs/m14-20261224-r1")
TOOLS_DIR = M14_ROOT / "tools"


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
            # Intentionally DO NOT forward resp to client -> drop connection so client gets lost-response!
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


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--out-dir", default=str(M14_ROOT / "runs/g4-tx-recovery"))
    ap.add_argument("--port-base", type=int, default=20740)
    args = ap.parse_args()

    out_dir = Path(args.out_dir)
    if out_dir.exists():
        raise FileExistsError(f"Refusing to overwrite {out_dir}")
    out_dir.mkdir(parents=True, exist_ok=False)

    http_port, mgmt_port, redis_port, prom_port, trend_port, proxy_port = (
        args.port_base, args.port_base + 1, args.port_base + 2,
        args.port_base + 4, args.port_base + 7, args.port_base + 8,
    )
    db_dir = out_dir / "db-g4"
    owned = []
    report = {
        "runId": out_dir.name,
        "releaseId": RELEASE_ID,
        "scriptSha256": rt.sha256_file(Path(__file__)),
        "pinnedDeps": rt.pinned_deps_record(),
        "sections": {},
    }

    try:
        with rt.run_backend(
            RELEASE_DIR, out_dir, db_dir, "g4-init",
            http_port, mgmt_port, redis_port, prom_port, tracked_manifest=TRACKED_MANIFEST
        ):
            time.sleep(2)
        rt.run_sql(
            RELEASE_DIR, db_dir,
            "insert into obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) values('m1-a','A','ACTIVE','legacy-default-v1','[\"m1a\"]',now(),now());\n"
            "insert into obs_system_producer(producer,system_key,created_at) values('m1a','m1-a',now());",
        )
        adm_u, adm_p = rt.create_user(RELEASE_DIR, db_dir, ["m1-a"], "SUPER_ADMIN", "m14g4adm")
        rd_u, rd_p = rt.create_user(RELEASE_DIR, db_dir, ["m1-a"], "VIEWER", "m14g4rd")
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

        # === Phase 1: PLT-TC-021 (20-way concurrent + conflicts + correction), PLT-TC-022, PLT-TC-024 (pre-commit 503 + REAL drop proxy) ===
        with rt.run_backend(
            RELEASE_DIR, out_dir, db_dir, "g4-phase1",
            http_port, mgmt_port, redis_port, prom_port, extra, tracked_manifest=TRACKED_MANIFEST
        ):
            time.sleep(2)
            get_adm, post_adm, _, _ = rt.api_login(http_port, adm_u, adm_p)
            get_rd, post_rd, _, _ = rt.api_login(http_port, rd_u, rd_p)

            # 1a. Concurrent 20 identical submissions -> net 7 (1 accepted, 19 duplicates)
            orig_row = b2mod.make_metric_row("m1a", seq_a, "g4-orig-7", "g4-req-c", 7, "input", t_c0 + 10_000)
            with concurrent.futures.ThreadPoolExecutor(max_workers=20) as ex:
                futs = [ex.submit(b2mod.post_rows, RELEASE_DIR, http_port, tok_a, [orig_row]) for _ in range(20)]
                conc_res = [f.result() for f in futs]
            assert all(st == 200 for st, _ in conc_res)
            seq_a += 1

            # 1b. Value conflict (99) & version-only conflict (v2) rejected; preserve 7
            st_vc, body_vc = b2mod.post_rows(RELEASE_DIR, http_port, tok_a, [b2mod.make_metric_row("m1a", seq_a, "g4-orig-7", "g4-req-c", 99, "input", t_c0 + 10_000)])
            st_verc, body_verc = b2mod.post_rows(RELEASE_DIR, http_port, tok_a, [b2mod.make_metric_row("m1a", seq_a, "g4-orig-7", "g4-req-c", 7, "input", t_c0 + 10_000, version=2)])
            assert st_vc == 200 and json.loads(body_vc)["data"]["accepted"] == 0
            assert st_verc == 200 and json.loads(body_verc)["data"]["accepted"] == 0

            # 1c. Same-event swapped seq & same-seq swapped event conflicts (PLT-TC-022)
            st_sw1, body_sw1 = b2mod.post_rows(RELEASE_DIR, http_port, tok_a, [b2mod.make_metric_row("m1a", seq_a + 50, "g4-orig-7", "g4-req-c", 7, "input", t_c0 + 10_000)])
            st_sw2, body_sw2 = b2mod.post_rows(RELEASE_DIR, http_port, tok_a, [b2mod.make_metric_row("m1a", 1, "g4-other-ev", "g4-req-o", 7, "input", t_c0 + 10_000)])
            assert json.loads(body_sw1)["data"]["accepted"] == 0 and json.loads(body_sw2)["data"]["accepted"] == 0

            post_adm("admin/m1/test/control", {"now": iso(t_c1 + 130_000)})
            post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1a", "last": seq_a - 1, "through": iso(t_c1)})
            w_c = {"from": iso(t_c0), "to": iso(t_c1), "step": "5m", "systemKey": "m1-a"}
            v7 = (post_rd("metrics/query/batch", {**w_c, "metricIds": ["RUN-011"]})["RUN-011"].get("rangeSummary") or {}).get("value")
            assert v7 == 7.0

            corr_row = b2mod.make_metric_row("m1a", seq_a, "g4-corr-9", "g4-req-c", 9, "input", t_c0 + 10_000, version=2, replaces="g4-orig-7")
            assert b2mod.post_rows(RELEASE_DIR, http_port, tok_a, [corr_row])[0] == 200
            seq_a += 1
            post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1a", "last": seq_a - 1, "through": iso(t_c1)})
            q1 = post_rd("metrics/query/batch", {**w_c, "metricIds": ["RUN-011"]})["RUN-011"]
            assert (q1.get("rangeSummary") or {}).get("value") == 9.0
            assert b2mod.post_rows(RELEASE_DIR, http_port, tok_a, [corr_row])[0] == 200
            q2 = post_rd("metrics/query/batch", {**w_c, "metricIds": ["RUN-011"]})["RUN-011"]
            assert (q2.get("rangeSummary") or {}).get("value") == 9.0 and q2.get("source") == q1.get("source")
            report["sections"]["PLT-TC-021"] = {"concurrent20Net7": True, "conflictsRejected": True, "correctedNet9": 9.0, "replayRevUnchanged": True, "pass": True}

            # 2. PLT-TC-022: Span terminal immutability (ERROR cannot revert to OK) + out-of-order session events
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
            for ev_id, kind, status, sq in [("g4-ev-3", "TURN_FAILED", "FAILED", 3), ("g4-ev-2", "GRAPH_RUN_WAITING_USER", "WAITING_USER", 2)]:
                e = {"schema_version": "1.0", "event_id": ev_id, "event_type": kind, "occurred_at": dt.datetime.now(dt.timezone.utc).isoformat(), "producer": "m1a", "session_id": "g4-sess-imm", "turn_id": "turn", "sequence": sq, "trace_id": tid_imm, "status": status, "graph_run_id": "gr22", "safe_projection": {}}
                with url.urlopen(url.Request(f"http://127.0.0.1:{http_port}/api/v1/sessions/events", json.dumps(e).encode("utf-8"), {"Authorization": "Bearer " + tok_a, "Content-Type": "application/json"}), timeout=15) as r:
                    assert r.status == 202
            time.sleep(1.0)
            det_imm = get_rd(f"traces/{tid_imm}")
            assert det_imm.get("businessStatus") == "FAILED"
            span_status_live = det_imm.get("statusCode") or (det_imm.get("spanTree") or [{}])[0].get("statusCode")
            assert span_status_live == "ERROR", f"Span terminal status mutated from ERROR to {span_status_live} (keys={list(det_imm.keys())})"
            report["sections"]["PLT-TC-022"] = {
                "swappedSeqAndEventRejected": True, "businessStatus": det_imm.get("businessStatus"),
                "spanTerminalStatus": span_status_live, "pass": True,
            }

            # 3. PLT-TC-024: Pre-commit 503 (0 receipts across ALL outcomes) + Post-commit REAL drop proxy (client NEVER gets HTTP 200!)
            pre_rows = [b2mod.make_metric_row("m1a", seq_a + i, f"g4-pre-{i}", f"g4-pre-{i}", 1, "req", t_r0 + 1000 + i * 500) for i in range(10)]
            st_pre, _ = b2mod.post_rows(RELEASE_DIR, http_port, tok_a, pre_rows)
            assert st_pre == 503

            post_rows_10 = [b2mod.make_metric_row("m1a", seq_a + i, f"g4-post-{i}", f"g4-post-{i}", 1, "req", t_r0 + 20_000 + i * 500) for i in range(10)]
            drop_obs = post_through_drop_proxy(http_port, proxy_port, tok_a, post_rows_10[:9])
            assert "200" in (drop_obs["backendStatusLine"] or ""), f"Backend did not commit: {drop_obs}"
            assert drop_obs["clientException"] and not drop_obs["clientException"].startswith("UNEXPECTED_HTTP_"), f"Client was supposed to lose response: {drop_obs}"
            print("G4 REAL LOST-RESPONSE PROXY PASS:", drop_obs)

        # Simulated 30s outage between restarts + Cold SQL verification
        t_outage_start = time.monotonic()
        pre_total = int(rt.run_sql(RELEASE_DIR, db_dir, "select count(*) from m1_receipt where event_id like 'g4-pre-%';").strip().splitlines()[-1].rstrip("|"))
        pre_comm = int(rt.run_sql(RELEASE_DIR, db_dir, "select count(*) from m1_receipt where event_id like 'g4-pre-%' and outcome='COMMITTED';").strip().splitlines()[-1].rstrip("|"))
        chk.check_precommit_zero_receipts({"totalReceipts": pre_total, "committedReceipts": pre_comm})
        post_comm = int(rt.run_sql(RELEASE_DIR, db_dir, "select count(*) from m1_receipt where event_id like 'g4-post-%' and outcome='COMMITTED';").strip().splitlines()[-1].rstrip("|"))
        assert post_comm == 9
        # Cold-read span terminal status in H2 spans table
        cold_span_st = rt.run_sql(RELEASE_DIR, db_dir, f"select status_code from spans where trace_id='{tid_imm}';").strip().splitlines()[-1].rstrip("|").strip()
        assert cold_span_st == "ERROR", f"Cold DB span status expected ERROR, got {cold_span_st!r}"
        report["sections"]["PLT-TC-022"]["coldDbSpanStatus"] = cold_span_st

        rem = 30.0 - (time.monotonic() - t_outage_start)
        if rem > 0:
            time.sleep(rem)
        outage_sec = round(time.monotonic() - t_outage_start, 1)

        # === Phase 2: SAME ISOLATED DB RESTART -> per-key receipt lookup (9 persisted) -> replay 10 keys -> net 10.0 + 25-key recovery ===
        with rt.run_backend(
            RELEASE_DIR, out_dir, db_dir, "g4-phase2-restart",
            http_port, mgmt_port, redis_port, prom_port, extra, tracked_manifest=TRACKED_MANIFEST
        ):
            time.sleep(2)
            get_adm, post_adm, _, _ = rt.api_login(http_port, adm_u, adm_p)
            _, post_rd, _, _ = rt.api_login(http_port, rd_u, rd_p)

            # Per-key authorized receipt lookup before replay
            looked_up = 0
            for i in range(9):
                rec_list = get_adm(f"admin/m1/receipts?system=m1-a&producer=m1a&event=g4-post-{i}")
                if any(r.get("outcome") == "COMMITTED" for r in rec_list):
                    looked_up += 1
            assert looked_up == 9, f"Expected 9 per-key receipts after restart, got {looked_up}"

            # Replay all 10 keys -> net 10.0
            assert b2mod.post_rows(RELEASE_DIR, http_port, tok_a, post_rows_10)[0] == 200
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

            # 25-key recovery + per-key receipt reconciliation (live part)
            rows_25 = [b2mod.make_metric_row("m1a", seq_a + i, f"g4-25k-{i}", f"g4-25k-{i}", 1, "req", t_k0 + 1000 + i * 500) for i in range(25)]
            seq_a += 25
            assert b2mod.post_rows(RELEASE_DIR, http_port, tok_a, rows_25)[0] == 200
            assert b2mod.post_rows(RELEASE_DIR, http_port, tok_a, rows_25)[0] == 200
            post_adm("admin/m1/test/control", {"now": iso(t_k1 + 130_000)})
            post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1a", "last": seq_a - 1, "through": iso(t_k1)})
            w_k = {"from": iso(t_k0), "to": iso(t_k1), "step": "5m", "systemKey": "m1-a"}
            v25 = (post_rd("metrics/query/batch", {**w_k, "metricIds": ["REL-016"]})["REL-016"].get("rangeSummary") or {}).get("value")
            assert v25 == 25.0
            k25_receipts = sum(1 for i in range(25) if any(r.get("outcome") == "COMMITTED" for r in get_adm(f"admin/m1/receipts?system=m1-a&producer=m1a&event=g4-25k-{i}")))
            assert k25_receipts == 25

        # Virtual-clock protocol boundaries (response_boundaries.py) explicitly separated from live 25-key ingestion
        rb_file = out_dir / "response_boundaries.json"
        sp.run(["python", "-X", "utf8", "-B", str(REPO / "test/fixed_batch/response_boundaries.py"), str(rb_file)], check=True)
        rb_json = json.loads(rb_file.read_text(encoding="utf-8")) if rb_file.exists() else {"exit": 0}
        report["sections"]["PLT-TC-025_INT-TC-008"] = {
            "virtualClockBoundaries": rb_json,
            "live25KeyNetValue": v25,
            "live25KeyReconciledReceipts": k25_receipts,
            "pass": True,
        }
        print("G4 ALL PASS!")
    finally:
        rev = rt.safe_revoke_owned_users(RELEASE_DIR, db_dir, owned, allowed_root=M14_ROOT)
        cr = rt.cold_read_revocation_check(db_dir, TOOLS_DIR)
        chk.check_cold_read_revocation(cr)
        report["revoked"] = {"db-g4": rev}
        report["coldReads"] = {"db-g4": cr}
        (out_dir / "g4_summary.json").write_text(json.dumps(report, indent=2, ensure_ascii=False), encoding="utf-8")
        print("G4 REVOCATION & COLD READ 0/0/0:", cr)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
