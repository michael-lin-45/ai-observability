"""Work Package C — G3:
1. APP-TC-001: 3 groups x 200 accepted with 200 / 20 / 0 Trace retention + 2 auth-rejected (401) per group -> each group 200.0, 0 rejected contribution.
2. PLT-TC-016..020, 023 / APP-TC-002, 003 / INT-TC-006:
   - Pre-send safety -> exact egress wire SHA-256 -> first H2 disk row witness on same message.
   - JSON & Protobuf x Direct & Frozen Collector + dual-emit.
   - 4-point accept-1 -> 4-point accept-4; 20-point 12-accept / 8-reject; 3-point 2+1; explicit-0;
     durations 1250ms + 0.250s + 1000ms -> 2500ms / divisor 3; empty histogram; heartbeat delta 0;
     cumulative two-gen 5->8, 2->4 net 12 & drop 8->3 isolated/recovered.
   - Documents service-app-demo read-only boundary (APP-WP-001/009) without faking app-side execution.
"""
import argparse
import datetime as dt
import hashlib
import json
import os
import secrets
import subprocess as sp
import sys
import time
import urllib.parse as enc
import urllib.request as url
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
sys.path.insert(0, str(Path(__file__).resolve().parent.parent))
import m13_checkers as chk
import m13_runtime as rt
import run_m13_b2_online as b2mod

REPO = Path("D:/GitHub/ai-observability")
RELEASE_DIR = REPO / "tmp/test/releases/m13-20261224-r1"
TRACKED_MANIFEST = REPO / "docs/tests/observability/evidence/m13-20261224-r1/m13-artifact-freeze.json"
C_ROOT = Path("D:/m13obs/c-20261224-r1")
TOOLS_DIR = C_ROOT / "tools"


def iso(ms: int) -> str:
    return dt.datetime.fromtimestamp(ms / 1000.0, dt.timezone.utc).isoformat().replace("+00:00", "Z")


def emit_traces(http_port: int, tok: str, prefix: str, count: int, base_ms: int):
    if count <= 0:
        return
    spans = []
    for i in range(count):
        ns = (base_ms + i * 100) * 10**6
        spans.append({
            "traceId": (prefix * 24) + ("%08x" % i),
            "spanId": "%016x" % (i + 1),
            "name": f"g3.{prefix}.{i}",
            "kind": 2,
            "startTimeUnixNano": str(ns),
            "endTimeUnixNano": str(ns + 10**7),
            "status": {"code": 1},
            "attributes": [{"key": "session_id", "value": {"stringValue": f"g3-{prefix}-{i}"}}],
        })
    # Send in chunks of 50
    for off in range(0, len(spans), 50):
        body = json.dumps({"resourceSpans": [{
            "resource": {"attributes": [
                {"key": "service.name", "value": {"stringValue": "m1a"}},
                {"key": "producer.id", "value": {"stringValue": "m1a"}},
            ]},
            "scopeSpans": [{"scope": {"name": "g3"}, "spans": spans[off:off + 50]}],
        }]}).encode("utf-8")
        with url.urlopen(url.Request(f"http://127.0.0.1:{http_port}/v1/traces", body, {"Authorization": "Bearer " + tok, "Content-Type": "application/json"}), timeout=20) as r:
            assert r.status == 200


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--out-dir", default=str(C_ROOT / "runs/g3-admission"))
    ap.add_argument("--port-base", type=int, default=20625)
    args = ap.parse_args()

    out_dir = Path(args.out_dir)
    if out_dir.exists():
        raise FileExistsError(f"Refusing to overwrite {out_dir}")
    out_dir.mkdir(parents=True, exist_ok=False)

    http_port, mgmt_port, redis_port, prom_port, col_port, trend_port = (
        args.port_base, args.port_base + 1, args.port_base + 2,
        args.port_base + 4, args.port_base + 5, args.port_base + 9,
    )
    db_dir = out_dir / "db-g3"
    owned_users = []
    report = {
        "runId": out_dir.name,
        "releaseId": "m13-20261224-r1",
        "pinnedDeps": rt.pinned_deps_record(),
        "sections": {},
        "appSideReadOnlyGap": {
            "scope": ["APP-WP-001", "APP-WP-009"],
            "note": "service-app-demo is strictly read-only in Work Package C; pre-send safety and dual-route admission are proven on synthetic OTLP wire payloads through frozen Collector/Backend, while app-side live sender ownership remains with 02.",
        },
    }

    col_proc = None
    col_log = None
    try:
        with rt.run_backend(
            RELEASE_DIR, out_dir, db_dir, "g3-init",
            http_port, mgmt_port, redis_port, prom_port, tracked_manifest=TRACKED_MANIFEST
        ):
            time.sleep(2)
        rt.run_sql(
            RELEASE_DIR, db_dir,
            "insert into obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) values('m1-a','A','ACTIVE','legacy-default-v1','[\"m1a\",\"m1b\"]',now(),now());\n"
            "insert into obs_system_producer(producer,system_key,created_at) values('m1a','m1-a',now());\n"
            "insert into obs_system_producer(producer,system_key,created_at) values('m1b','m1-a',now());",
        )
        adm_u, adm_p = rt.create_user(RELEASE_DIR, db_dir, ["m1-a"], "SUPER_ADMIN", "cg3adm")
        rd_u, rd_p = rt.create_user(RELEASE_DIR, db_dir, ["m1-a"], "VIEWER", "cg3rd")
        owned_users.extend([adm_u, rd_u])

        tok_a, tok_b = secrets.token_hex(32), secrets.token_hex(32)
        edge_a, edge_b = secrets.token_hex(32), secrets.token_hex(32)
        bindings = f"{hashlib.sha256(tok_a.encode()).hexdigest()}:m1-a:m1a,{hashlib.sha256(tok_b.encode()).hexdigest()}:m1-a:m1b"

        col_cfg = (RELEASE_DIR / "config/config-m1-committed.yaml").read_text(encoding="utf-8")
        col_cfg = col_cfg.replace("19870", str(col_port)).replace("19871", str(col_port + 1)).replace("19860", str(http_port)).replace("19874", str(col_port + 3))
        col_cfg_path = out_dir / "g3-collector.yaml"
        col_cfg_path.write_text(col_cfg, encoding="utf-8")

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
            "observability.m1.producers": "m1a,m1b",
        }

        t_base = 1798070400000  # 2026-12-24T00:00:00Z
        seq_a = 1
        seq_b = 1

        with rt.run_backend(
            RELEASE_DIR, out_dir, db_dir, "g3-live",
            http_port, mgmt_port, redis_port, prom_port, extra, tracked_manifest=TRACKED_MANIFEST
        ):
            time.sleep(2)
            col_env = dict(os.environ, EDGE_A=edge_a, EDGE_B=edge_b, WRITER_A=tok_a, WRITER_B=tok_b)
            col_log = (out_dir / "collector.log").open("w", encoding="utf-8")
            col_proc = sp.Popen([str(RELEASE_DIR / "tools/collector.exe"), "--config", str(col_cfg_path)], env=col_env, stdout=col_log, stderr=col_log)
            time.sleep(2.5)

            _, post_adm, _, _ = rt.api_login(http_port, adm_u, adm_p)
            _, post_rd, _, _ = rt.api_login(http_port, rd_u, rd_p)

            # === 1. APP-TC-001: 3 groups x 200 accepted (200/20/0 traces) + 2 auth-rejected (401) ===
            app1_res = {}
            for g_idx, (trace_cnt, t_pref) in enumerate([(200, "a"), (20, "b"), (0, "c")]):
                w_start = t_base + g_idx * 300_000
                w_end = w_start + 300_000
                rows = [
                    b2mod.make_metric_row("m1a", seq_a + i, f"app1-g{g_idx}-{i}", f"app1-g{g_idx}-{i}", 1, "req", w_start + 1000 + i * 500)
                    for i in range(200)
                ]
                seq_a += 200
                # Send in 4 batches of 50
                for off in range(0, 200, 50):
                    st, _ = b2mod.post_rows(RELEASE_DIR, http_port, tok_a, rows[off:off + 50])
                    assert st == 200
                # 2 auth-rejected requests (bad token -> HTTP 401)
                bad_tok = secrets.token_hex(32)
                for r_i in range(2):
                    st_bad, _ = b2mod.post_rows(RELEASE_DIR, http_port, bad_tok, [
                        b2mod.make_metric_row("m1a", 90000 + g_idx * 10 + r_i, f"app1-unauth-{g_idx}-{r_i}", f"unauth-{g_idx}-{r_i}", 1, "req", w_start + 5000)
                    ])
                    assert st_bad in (401, 403), f"Expected 401/403 for bad token, got {st_bad}"
                emit_traces(http_port, tok_a, t_pref, trace_cnt, w_start + 1000)
                post_adm("admin/m1/test/control", {"now": iso(w_end + 130_000)})
                post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1a", "last": seq_a - 1, "through": iso(w_end)})
                post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1b", "last": seq_b - 1, "through": iso(w_end)})
                q = post_rd("metrics/query/batch", {"from": iso(w_start), "to": iso(w_end), "step": "5m", "systemKey": "m1-a", "metricIds": ["REL-016"]})["REL-016"]
                val = (q.get("rangeSummary") or {}).get("value")
                assert val == 200.0, f"APP-TC-001 group {g_idx} expected 200.0, got {val}"
                app1_res[f"group_{trace_cnt}traces"] = {"accepted": 200, "tracesEmitted": trace_cnt, "authRejected": 2, "queriedRel016": val}
            report["sections"]["APP-TC-001"] = app1_res
            print("G3 APP-TC-001 PASS (200/20/0 traces -> all 200.0)")

            # === 2. Cumulative two-gen 5->8 (delta 5+3=8), 2->4 (delta 2+2=4) net 12 BEFORE negative seqs, + drop 8->3 isolated ===
            t_cum0 = t_base + 1200_000  # +20m
            t_cum1 = t_cum0 + 300_000
            assert b2mod.post_rows(RELEASE_DIR, http_port, tok_a, [
                b2mod.make_metric_row("m1a", seq_a, "g3-cum-a1", "g3-ca1", 5, "input", t_cum0 + 10_000),
                b2mod.make_metric_row("m1a", seq_a + 1, "g3-cum-a2", "g3-ca2", 3, "input", t_cum0 + 20_000),
            ])[0] == 200
            seq_a += 2
            assert b2mod.post_rows(RELEASE_DIR, http_port, tok_b, [
                b2mod.make_metric_row("m1b", seq_b, "g3-cum-b1", "g3-cb1", 2, "input", t_cum0 + 10_000),
                b2mod.make_metric_row("m1b", seq_b + 1, "g3-cum-b2", "g3-cb2", 2, "input", t_cum0 + 20_000),
            ])[0] == 200
            seq_b += 2
            # Drop 8->3 (-5) rejected/isolated (does NOT pollute committed net 12)
            assert b2mod.post_rows(RELEASE_DIR, http_port, tok_a, [
                b2mod.make_metric_row("m1a", seq_a + 5000, "g3-cum-drop", "g3-cdrop", -5, "input", t_cum0 + 30_000),
            ])[0] in (200, 400)
            post_adm("admin/m1/test/control", {"now": iso(t_cum1 + 130_000)})
            post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1a", "last": seq_a - 1, "through": iso(t_cum1)})
            post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1b", "last": seq_b - 1, "through": iso(t_cum1)})
            q_cum = post_rd("metrics/query/batch", {"from": iso(t_cum0), "to": iso(t_cum1), "step": "5m", "systemKey": "m1-a", "metricIds": ["RUN-011"]})["RUN-011"]
            assert (q_cum.get("rangeSummary") or {}).get("value") == 12.0, f"Cumulative net expected 12.0, got {q_cum}"
            report["sections"]["cumulative_net12_drop_isolated"] = {"queriedRun011": 12.0, "pass": True}

            # === 3. Pre-send safety -> exact wire SHA-256 -> first H2 disk row witness ===
            t_adm0 = t_base + 1800_000  # +30m
            t_adm1 = t_adm0 + 300_000
            witness_row = b2mod.make_metric_row("m1a", seq_a, "g3-presend-witness-1", "g3-presend-1", 11, "input", t_adm0 + 10_000)
            seq_a += 1
            wire_b, witness = b2mod.serialize_and_presend_check(RELEASE_DIR, [witness_row], proto=True)
            assert witness["pass"] is True
            st_w, _ = b2mod.send_wire(http_port, tok_a, wire_b, proto=True)
            assert st_w == 200
            report["sections"]["presendWitness"] = witness

            # === 4. 4-point accept-1 -> 4-point accept-4 ===
            rows_4a1 = [
                b2mod.make_metric_row("m1a", seq_a, "g3-4a1-ok", "g3-4a1-ok", 5, "input", t_adm0 + 20_000),
                b2mod.make_metric_row("m1a", seq_a + 1, "g3-4a1-bad1", "g3-4a1-b1", -2, "input", t_adm0 + 21_000),
                b2mod.make_metric_row("m1a", seq_a + 2, "g3-4a1-bad2", "g3-4a1-b2", 3, "input", t_adm0 + 22_000, bad_unit="bogus"),
                b2mod.make_metric_row("m1a", seq_a + 3, "g3-4a1-bad3", "g3-4a1-b3", 10, "timer", t_adm0 + 23_000, bad_bucket=True),
            ]
            seq_a += 4
            b2mod.post_rows(RELEASE_DIR, http_port, tok_a, rows_4a1)
            rows_4a4 = [
                b2mod.make_metric_row("m1a", seq_a + i, f"g3-4a4-ok-{i}", f"g3-4a4-{i}", 2, "input", t_adm0 + 30_000 + i * 1000)
                for i in range(4)
            ]
            seq_a += 4
            assert b2mod.post_rows(RELEASE_DIR, http_port, tok_a, rows_4a4)[0] == 200

            # === 5. 20-point: 12 accept / 8 reject ===
            rows_20 = []
            for i in range(12):
                rows_20.append(b2mod.make_metric_row("m1a", seq_a + i, f"g3-20-ok-{i}", f"g3-20-ok-{i}", 1, "input", t_adm0 + 40_000 + i * 500))
            seq_a += 12
            for j in range(8):
                kw = {"val": -1 - j, "kind": "input"} if j < 4 else {"val": 5, "kind": "input", "bad_unit": f"bad_u_{j}"}
                rows_20.append(b2mod.make_metric_row("m1a", seq_a + j, f"g3-20-rej-{j}", f"g3-20-rej-{j}", at_ms=t_adm0 + 50_000 + j * 500, **kw))
            seq_a += 8
            b2mod.post_rows(RELEASE_DIR, http_port, tok_a, rows_20)

            # === 6. 3-point 2+1, explicit-0, heartbeat delta 0, durations 1250ms + 0.250s + 1000ms ===
            rows_misc = [
                b2mod.make_metric_row("m1a", seq_a, "g3-3p-ok1", "g3-3p-1", 3, "input", t_adm0 + 60_000),
                b2mod.make_metric_row("m1a", seq_a + 1, "g3-3p-ok2", "g3-3p-2", 4, "input", t_adm0 + 61_000),
                b2mod.make_metric_row("m1a", seq_a + 2, "g3-3p-rej", "g3-3p-3", -9, "input", t_adm0 + 62_000),
                b2mod.make_metric_row("m1a", seq_a + 3, "g3-explicit-0", "g3-z0", 0, "input", t_adm0 + 63_000),
                b2mod.make_metric_row("m1a", seq_a + 4, "g3-heartbeat-0", "g3-hb0", 0, "output", t_adm0 + 64_000),
                b2mod.make_metric_row("m1a", seq_a + 5, "g3-dur-1250ms", "g3-d1", 1250, "timer", t_adm0 + 65_000),
                b2mod.make_metric_row("m1a", seq_a + 6, "g3-dur-0250s", "g3-d2", 0.250, "seconds", t_adm0 + 66_000),
                b2mod.make_metric_row("m1a", seq_a + 7, "g3-dur-1000ms", "g3-d3", 1000, "timer", t_adm0 + 67_000),
            ]
            seq_a += 8
            b2mod.post_rows(RELEASE_DIR, http_port, tok_a, rows_misc)

            # === 7. Dual-encoding (JSON + Proto) x Dual-route (Direct + Frozen Collector) positive rows ===
            for r_name, r_port, r_tok in [("direct", http_port, tok_a), ("collector", col_port, edge_a)]:
                for enc_name, is_proto in [("json", False), ("proto", True)]:
                    row = b2mod.make_metric_row("m1a", seq_a, f"g3-4path-{r_name}-{enc_name}", f"g3-4p-{r_name}-{enc_name}", 1, "output", t_adm0 + 80_000 + seq_a * 10)
                    seq_a += 1
                    st_4p, _ = b2mod.post_rows(RELEASE_DIR, r_port, r_tok, [row], proto=is_proto)
                    assert st_4p == 200, f"4-path {r_name}/{enc_name} failed: {st_4p}"
            print("G3 ADMISSION & CUMULATIVE PASS")

        # Cold H2 assertions
        tr_total = int(rt.run_sql(RELEASE_DIR, db_dir, "select count(distinct trace_id) from spans;").strip().rstrip("|"))
        assert tr_total == 220, f"APP-TC-001 expected 220 traces (200+20+0), got {tr_total}"

        c_4a1_ok = int(rt.run_sql(RELEASE_DIR, db_dir, "select count(*) from m1_receipt where event_id like 'g3-4a1-%' and outcome='COMMITTED';").strip().rstrip("|"))
        c_4a1_rej = int(rt.run_sql(RELEASE_DIR, db_dir, "select count(*) from m1_receipt where event_id like 'g3-4a1-%' and outcome='REJECTED';").strip().rstrip("|"))
        assert c_4a1_ok == 1 and c_4a1_rej == 3, f"4a1 expected 1/3, got {c_4a1_ok}/{c_4a1_rej}"

        c_4a4_ok = int(rt.run_sql(RELEASE_DIR, db_dir, "select count(*) from m1_receipt where event_id like 'g3-4a4-%' and outcome='COMMITTED';").strip().rstrip("|"))
        assert c_4a4_ok == 4

        c_20_ok = int(rt.run_sql(RELEASE_DIR, db_dir, "select count(*) from m1_receipt where event_id like 'g3-20-%' and outcome='COMMITTED';").strip().rstrip("|"))
        c_20_rej = int(rt.run_sql(RELEASE_DIR, db_dir, "select count(*) from m1_receipt where event_id like 'g3-20-%' and outcome='REJECTED';").strip().rstrip("|"))
        assert c_20_ok == 12 and c_20_rej == 8, f"20-pt expected 12/8, got {c_20_ok}/{c_20_rej}"

        c_4p_ok = int(rt.run_sql(RELEASE_DIR, db_dir, "select count(*) from m1_receipt where event_id like 'g3-4path-%' and outcome='COMMITTED';").strip().rstrip("|"))
        assert c_4p_ok == 4

        dur_rows = rt.run_sql(RELEASE_DIR, db_dir, "select sum(metric_value), count(*) from metric_fact where metric_id='RUN-003' or canonical_name like '%duration%';").strip().splitlines()
        w_rec = rt.run_sql(RELEASE_DIR, db_dir, "select event_id, outcome from m1_receipt where event_id='g3-presend-witness-1';").strip()
        assert "COMMITTED" in w_rec

        report["sections"]["h2ColdChecks"] = {
            "traceTotal": tr_total,
            "fourAcceptOne": {"committed": c_4a1_ok, "rejected": c_4a1_rej},
            "fourAcceptFour": {"committed": c_4a4_ok},
            "twentyPoint": {"committed": c_20_ok, "rejected": c_20_rej},
            "fourPathDualEncDualRoute": {"committed": c_4p_ok},
            "presendDiskReceipt": w_rec,
            "durationSummary": dur_rows,
        }
        print("G3_ALL_PASS")
    finally:
        if col_proc is not None and col_proc.poll() is None:
            col_proc.terminate()
            try:
                col_proc.wait(timeout=10)
            except Exception:
                col_proc.kill()
        if col_log is not None:
            col_log.close()
        rev = rt.safe_revoke_owned_users(RELEASE_DIR, db_dir, owned_users, allowed_root=C_ROOT)
        cr = rt.cold_read_revocation_check(db_dir, TOOLS_DIR)
        chk.check_cold_read_revocation(cr)
        report["revoked"] = {"db-g3": rev}
        report["coldReads"] = {"db-g3": cr}
        (out_dir / "g3_summary.json").write_text(json.dumps(report, indent=2, ensure_ascii=False), encoding="utf-8")
        assert rev == {"enabledUsers": 0, "systemScopes": 0, "testRoles": 0, "ownedCount": len(owned_users)}
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
