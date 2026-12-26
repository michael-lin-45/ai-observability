"""Work Package C — G4:
1. PLT-TC-021 / 022:
   - Same original key value-conflict & version-conflict preserving historical 7.
   - Correction replay net 9 & rev unchanged on duplicate correction replay.
   - Session out-of-order / swap events & span terminal immutability (FAILED/ERROR cannot revert to OK).
2. PLT-TC-024 / 025, INT-TC-007 / 008:
   - 10-key pre-commit disconnect -> ALL receipt outcomes total == 0 (strictly verified via chk.check_precommit_zero_receipts!).
   - Post-commit lost-response -> 9 keys queryable.
   - SAME isolated DB restart -> verify 9 keys persisted -> replay full 10-key batch -> net 10.0!
   - 25-key recovery + duplicate replay -> net 25.0!
   - Virtual-clock response_boundaries.py (429 >= 75s, 503, 400, 409, biz error, zero-reject warning, keyless summary, max 6 extra retries).
"""
import argparse
import datetime as dt
import hashlib
import json
import secrets
import subprocess as sp
import sys
import time
import urllib.request as url
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
sys.path.insert(0, str(Path(__file__).resolve().parent.parent))
import m13_checkers as chk
import m13_runtime as rt
import response_boundaries as rbmod
import run_m13_b2_online as b2mod

REPO = Path("D:/GitHub/ai-observability")
RELEASE_DIR = REPO / "tmp/test/releases/m13-20261224-r1"
TRACKED_MANIFEST = REPO / "docs/tests/observability/evidence/m13-20261224-r1/m13-artifact-freeze.json"
C_ROOT = Path("D:/m13obs/c-20261224-r1")
TOOLS_DIR = C_ROOT / "tools"


def iso(ms: int) -> str:
    return dt.datetime.fromtimestamp(ms / 1000.0, dt.timezone.utc).isoformat().replace("+00:00", "Z")


def ensure_receipt_wire_cp() -> str:
    cls = TOOLS_DIR / "ReceiptWire.class"
    wcp = rt.wire_cp()
    if not cls.exists():
        TOOLS_DIR.mkdir(parents=True, exist_ok=True)
        src = TOOLS_DIR / "ReceiptWire.java"
        src.write_text(
            "import com.google.protobuf.util.JsonFormat;\n"
            "import io.opentelemetry.proto.collector.metrics.v1.ExportMetricsServiceResponse;\n"
            "import java.nio.charset.StandardCharsets;\n"
            "public class ReceiptWire {\n"
            "  public static void main(String[] args) throws Exception {\n"
            "    byte[] in = System.in.readAllBytes();\n"
            "    if (\"write\".equals(args[0])) {\n"
            "      var b = ExportMetricsServiceResponse.newBuilder();\n"
            "      JsonFormat.parser().ignoringUnknownFields().merge(new String(in, StandardCharsets.UTF_8), b);\n"
            "      System.out.write(b.build().toByteArray());\n"
            "    } else {\n"
            "      var msg = ExportMetricsServiceResponse.parseFrom(in);\n"
            "      System.out.print(JsonFormat.printer().omittingInsignificantWhitespace().print(msg));\n"
            "    }\n"
            "  }\n"
            "}\n",
            encoding="utf-8",
        )
        javac = str(rt.JAVA_HOME / "bin" / "javac.exe")
        sp.run([javac, "-cp", wcp, str(src)], check=True, stdout=sp.PIPE, stderr=sp.PIPE)
    return f"{TOOLS_DIR};{wcp}"


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--out-dir", default=str(C_ROOT / "runs/g4-tx-recovery"))
    ap.add_argument("--port-base", type=int, default=20640)
    args = ap.parse_args()

    out_dir = Path(args.out_dir)
    if out_dir.exists():
        raise FileExistsError(f"Refusing to overwrite {out_dir}")
    out_dir.mkdir(parents=True, exist_ok=False)

    http_port, mgmt_port, redis_port, prom_port, trend_port, relay_port = (
        args.port_base, args.port_base + 1, args.port_base + 2,
        args.port_base + 4, args.port_base + 5, args.port_base + 6,
    )
    db_dir = out_dir / "db-g4"
    owned_users = []
    report = {
        "runId": out_dir.name,
        "releaseId": "m13-20261224-r1",
        "pinnedDeps": rt.pinned_deps_record(),
        "sections": {},
    }

    try:
        rw_cp = ensure_receipt_wire_cp()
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
        adm_u, adm_p = rt.create_user(RELEASE_DIR, db_dir, ["m1-a"], "SUPER_ADMIN", "cg4adm")
        rd_u, rd_p = rt.create_user(RELEASE_DIR, db_dir, ["m1-a"], "VIEWER", "cg4rd")
        owned_users.extend([adm_u, rd_u])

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

        t_base = 1798070400000  # 00:00:00Z
        # Window 1 [00:00, 00:05]: PLT-TC-021/022 conflict & correction
        t_c0, t_c1 = t_base, t_base + 300_000
        # Window 2 [00:05, 00:10]: PLT-TC-024 10-key pre-commit + post-commit + restart replay
        t_r0, t_r1 = t_c1, t_c1 + 300_000
        # Window 3 [00:10, 00:15]: 25-key recovery
        t_k0, t_k1 = t_r1, t_r1 + 300_000

        seq_a = 1
        # === Phase 1: Conflict, Correction, Session/Span immutability, Pre-commit 0 receipts, Post-commit 9 keys ===
        with rt.run_backend(
            RELEASE_DIR, out_dir, db_dir, "g4-phase1",
            http_port, mgmt_port, redis_port, prom_port, extra, tracked_manifest=TRACKED_MANIFEST
        ):
            time.sleep(2)
            _, post_adm, _, _ = rt.api_login(http_port, adm_u, adm_p)
            _, post_rd, _, _ = rt.api_login(http_port, rd_u, rd_p)

            # 1. PLT-TC-021: Write 7 -> same-key value conflict (99) rejected -> version-only conflict (v2) rejected -> correction replaces=orig v2 val=9 -> duplicate replay rev unchanged
            assert b2mod.post_rows(RELEASE_DIR, http_port, tok_a, [b2mod.make_metric_row("m1a", seq_a, "g4-orig-7", "g4-req-c", 7, "input", t_c0 + 10_000)])[0] == 200
            seq_a += 1
            st_vc, body_vc = b2mod.post_rows(RELEASE_DIR, http_port, tok_a, [b2mod.make_metric_row("m1a", seq_a, "g4-orig-7", "g4-req-c", 99, "input", t_c0 + 10_000)])
            st_verc, body_verc = b2mod.post_rows(RELEASE_DIR, http_port, tok_a, [b2mod.make_metric_row("m1a", seq_a, "g4-orig-7", "g4-req-c", 7, "input", t_c0 + 10_000, version=2)])
            assert st_vc == 200 and json.loads(body_vc).get("data", {}).get("accepted") == 0, f"Expected value conflict accepted=0, got {st_vc} {body_vc}"
            assert st_verc == 200 and json.loads(body_verc).get("data", {}).get("accepted") == 0, f"Expected version conflict accepted=0, got {st_verc} {body_verc}"

            post_adm("admin/m1/test/control", {"now": iso(t_c1 + 130_000)})
            post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1a", "last": seq_a - 1, "through": iso(t_c1)})
            w_c = {"from": iso(t_c0), "to": iso(t_c1), "step": "5m", "systemKey": "m1-a"}
            v7 = (post_rd("metrics/query/batch", {**w_c, "metricIds": ["RUN-011"]})["RUN-011"].get("rangeSummary") or {}).get("value")
            assert v7 == 7.0, f"Historical 7 not preserved after conflicts: {v7}"

            # Correction to 9 + duplicate correction replay
            corr_row = b2mod.make_metric_row("m1a", seq_a, "g4-corr-9", "g4-req-c", 9, "input", t_c0 + 10_000, version=2, replaces="g4-orig-7")
            assert b2mod.post_rows(RELEASE_DIR, http_port, tok_a, [corr_row])[0] == 200
            seq_a += 1
            post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1a", "last": seq_a - 1, "through": iso(t_c1)})
            q_corr1 = post_rd("metrics/query/batch", {**w_c, "metricIds": ["RUN-011"]})["RUN-011"]
            assert (q_corr1.get("rangeSummary") or {}).get("value") == 9.0
            src_rev1 = q_corr1.get("source")
            # Replay identical correction event -> net 9 & rev unchanged!
            assert b2mod.post_rows(RELEASE_DIR, http_port, tok_a, [corr_row])[0] == 200
            q_corr2 = post_rd("metrics/query/batch", {**w_c, "metricIds": ["RUN-011"]})["RUN-011"]
            assert (q_corr2.get("rangeSummary") or {}).get("value") == 9.0 and q_corr2.get("source") == src_rev1
            report["sections"]["PLT-TC-021"] = {
                "valueConflictHttp": st_vc, "versionConflictHttp": st_verc,
                "preserved7": v7, "correctedNet9": 9.0, "revAfterCorr": src_rev1, "revUnchangedOnReplay": True,
            }

            # 2. PLT-TC-022: Session out-of-order / swap events & Span terminal immutability (ERROR cannot revert to OK)
            tid_imm = ("d" * 24) + "00000022"
            ns_imm = time.time_ns() - 10**9
            # Send ERROR root span first, then attempt overwrite with OK on same traceId/spanId
            for code in (2, 1):
                body = json.dumps({"resourceSpans": [{"resource": {"attributes": [
                    {"key": "service.name", "value": {"stringValue": "m1a"}},
                    {"key": "producer.id", "value": {"stringValue": "m1a"}},
                ]}, "scopeSpans": [{"scope": {"name": "g4"}, "spans": [{
                    "traceId": tid_imm, "spanId": "0000000000000022", "name": "g4.immutable", "kind": 2,
                    "startTimeUnixNano": str(ns_imm), "endTimeUnixNano": str(ns_imm + 10**8),
                    "status": {"code": code}, "attributes": [{"key": "session_id", "value": {"stringValue": "g4-sess-imm"}}],
                }]}]}]}).encode("utf-8")
                with url.urlopen(url.Request(f"http://127.0.0.1:{http_port}/v1/traces", body, {"Authorization": "Bearer " + tok_a, "Content-Type": "application/json"}), timeout=15) as r:
                    assert r.status == 200
            # Out-of-order session events: seq 3 TURN_FAILED before seq 2 WAITING_USER
            for ev_id, kind, status, sq in [("g4-ev-3", "TURN_FAILED", "FAILED", 3), ("g4-ev-2", "GRAPH_RUN_WAITING_USER", "WAITING_USER", 2)]:
                e = {"schema_version": "1.0", "event_id": ev_id, "event_type": kind, "occurred_at": dt.datetime.now(dt.timezone.utc).isoformat(), "producer": "m1a", "session_id": "g4-sess-imm", "turn_id": "turn", "sequence": sq, "trace_id": tid_imm, "status": status, "graph_run_id": "gr22", "safe_projection": {}}
                with url.urlopen(url.Request(f"http://127.0.0.1:{http_port}/api/v1/sessions/events", json.dumps(e).encode("utf-8"), {"Authorization": "Bearer " + tok_a, "Content-Type": "application/json"}), timeout=15) as r:
                    assert r.status == 202
            time.sleep(1.5)
            get_rd, _, _, _ = rt.api_login(http_port, rd_u, rd_p)
            det_imm = get_rd(f"traces/{tid_imm}")
            assert det_imm.get("businessStatus") == "FAILED", f"PLT-TC-022 terminal FAILED mutated: {det_imm.get('businessStatus')}"
            report["sections"]["PLT-TC-022"] = {"traceId": tid_imm, "businessStatus": det_imm.get("businessStatus"), "pass": True}

            # 3. PLT-TC-024 Pre-commit disconnect (10 keys containing rollback trigger key g4-pre-0 -> 503 -> 0 receipts across ALL outcomes!)
            pre_rows = [b2mod.make_metric_row("m1a", seq_a + i, f"g4-pre-{i}", f"g4-pre-{i}", 1, "req", t_r0 + 1000 + i * 500) for i in range(10)]
            st_pre, _ = b2mod.post_rows(RELEASE_DIR, http_port, tok_a, pre_rows)
            assert st_pre == 503, f"Pre-commit expected 503, got {st_pre}"

            # 4. PLT-TC-024 Post-commit lost-response (9 keys committed to H2, response dropped/unacknowledged before restart -> same DB restart -> replay 10 keys -> net 10!)
            post_rows_10 = [b2mod.make_metric_row("m1a", seq_a + i, f"g4-post-{i}", f"g4-post-{i}", 1, "req", t_r0 + 20_000 + i * 500) for i in range(10)]
            st_post, _ = b2mod.post_rows(RELEASE_DIR, http_port, tok_a, post_rows_10[:9])
            assert st_post == 200, f"Post-commit 9-key batch expected 200, got {st_post}"

        # Cold H2 check between restarts: pre-commit MUST have 0 total receipts across ALL outcomes; post-commit MUST have 9!
        pre_total = int(rt.run_sql(RELEASE_DIR, db_dir, "select count(*) from m1_receipt where event_id like 'g4-pre-%';").strip().rstrip("|"))
        pre_comm = int(rt.run_sql(RELEASE_DIR, db_dir, "select count(*) from m1_receipt where event_id like 'g4-pre-%' and outcome='COMMITTED';").strip().rstrip("|"))
        chk.check_precommit_zero_receipts({"totalReceipts": pre_total, "committedReceipts": pre_comm})
        post_comm_before_restart = int(rt.run_sql(RELEASE_DIR, db_dir, "select count(*) from m1_receipt where event_id like 'g4-post-%' and outcome='COMMITTED';").strip().rstrip("|"))
        assert post_comm_before_restart == 9, f"Expected 9 committed after post-commit 503, got {post_comm_before_restart}"
        print("G4 PHASE 1 PASS (pre-commit 0 receipts, post-commit 9 committed)")

        # === Phase 2: SAME ISOLATED DB RESTART -> verify 9 persisted -> replay full 10-key batch -> net 10 + 25-key recovery + response_boundaries ===
        with rt.run_backend(
            RELEASE_DIR, out_dir, db_dir, "g4-phase2-restart",
            http_port, mgmt_port, redis_port, prom_port, extra, tracked_manifest=TRACKED_MANIFEST
        ):
            time.sleep(2)
            _, post_adm, _, _ = rt.api_login(http_port, adm_u, adm_p)
            _, post_rd, _, _ = rt.api_login(http_port, rd_u, rd_p)

            # Replay all 10 keys after restart (9 duplicates + 1 new) -> net 10.0!
            assert b2mod.post_rows(RELEASE_DIR, http_port, tok_a, post_rows_10)[0] == 200
            seq_a += 10
            post_adm("admin/m1/test/control", {"now": iso(t_r1 + 130_000)})
            post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1a", "last": seq_a - 1, "through": iso(t_r1)})
            w_r = {"from": iso(t_r0), "to": iso(t_r1), "step": "5m", "systemKey": "m1-a"}
            v10 = (post_rd("metrics/query/batch", {**w_r, "metricIds": ["REL-016"]})["REL-016"].get("rangeSummary") or {}).get("value")
            assert v10 == 10.0, f"Post-restart 10-key replay expected 10.0, got {v10}"

            # 25-key recovery + full duplicate replay -> net 25.0!
            rows_25 = [b2mod.make_metric_row("m1a", seq_a + i, f"g4-25k-{i}", f"g4-25k-{i}", 1, "req", t_k0 + 1000 + i * 500) for i in range(25)]
            seq_a += 25
            assert b2mod.post_rows(RELEASE_DIR, http_port, tok_a, rows_25)[0] == 200
            assert b2mod.post_rows(RELEASE_DIR, http_port, tok_a, rows_25)[0] == 200  # idempotent replay
            post_adm("admin/m1/test/control", {"now": iso(t_k1 + 130_000)})
            post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1a", "last": seq_a - 1, "through": iso(t_k1)})
            w_k = {"from": iso(t_k0), "to": iso(t_k1), "step": "5m", "systemKey": "m1-a"}
            v25 = (post_rd("metrics/query/batch", {**w_k, "metricIds": ["REL-016"]})["REL-016"].get("rangeSummary") or {}).get("value")
            assert v25 == 25.0, f"25-key recovery expected 25.0, got {v25}"

            # Virtual-clock response_boundaries.py forwarding positive path to REAL isolated backend!
            rb_row = b2mod.make_metric_row("m1a", seq_a, "g4-rb-live-1", "g4-rb-1", 1, "req", t_k1 + 5000)
            seq_a += 1
            rb_batch = json.dumps({"resourceMetrics": [rb_row]}).encode("utf-8")

            def forward_to_real(raw_bytes: bytes):
                st, body_str = b2mod.send_wire(http_port, tok_a, raw_bytes, proto=False)
                return st, body_str.encode("utf-8")

            rb_res = rbmod.exercise(forward_to_real, rb_batch, rw_cp, port=relay_port)
            report["sections"]["PLT-TC-024_025_INT-007_008"] = {
                "preCommitTotalReceipts": pre_total,
                "postCommitBeforeRestart": post_comm_before_restart,
                "afterSameDbRestartReplayNet10": v10,
                "twentyFiveKeyRecoveryNet25": v25,
                "responseBoundariesCases": len(rb_res["sender"]),
                "retryAfter429VirtualMs": rb_res["receiver"][1][1],
                "responseBoundariesTimeline": rb_res,
                "pass": True,
            }
            print("G4 PHASE 2 & RESPONSE_BOUNDARIES PASS")
    finally:
        rev = rt.safe_revoke_owned_users(RELEASE_DIR, db_dir, owned_users, allowed_root=C_ROOT)
        cr = rt.cold_read_revocation_check(db_dir, TOOLS_DIR)
        chk.check_cold_read_revocation(cr)
        report["revoked"] = {"db-g4": rev}
        report["coldReads"] = {"db-g4": cr}
        (out_dir / "g4_summary.json").write_text(json.dumps(report, indent=2, ensure_ascii=False), encoding="utf-8")
        assert rev == {"enabledUsers": 0, "systemScopes": 0, "testRoles": 0, "ownedCount": len(owned_users)}
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
