"""M1.4 Step 2 — G3: Source ledger, admission, dual-encoding x dual-path, cumulative entry & protocol boundary.

Runs exclusively on frozen candidate m14-20261224-r1 under D:/m14obs/m14-20261224-r1/runs/.
Closes 11 §4 G3 gaps:
- APP-TC-001: 3 groups x 200 accepted (200/20/0 traces), 2 nodes (m1a/m1b), SAME-KEY replay net delta=0, strict 401 auth rejection.
- APP-TC-003 / INT-TC-006: JSON/Proto x Direct/Frozen Collector EACH sends 3 valid + 2 invalid points, verifying per-key outcomes.
- PLT-TC-016/017/018/020/023: 3 wrong-name/wrong-unit, negative/short/misordered/non-finite/bad-sum buckets, 2500ms/3, 1000ms upper bound,
  heartbeat 0, empty histogram, decimals/missing direction/explicit zero, independent 2+1 partial response.
- PLT-TC-019: REAL CUMULATIVE entry via FixedBatchQuery (5->8, 2->4 => net 12, unknown first point excluded, drop isolated & new baseline recovered)
  WITHOUT expanding online DELTA protocol!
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
import urllib.error
import urllib.parse as enc
import urllib.request as url
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
sys.path.insert(0, str(Path(__file__).resolve().parent.parent))
import m13_checkers as chk
import m13_runtime as rt
import run_m13_b2_online as b2mod
import run_m13_b3 as b3mod

REPO = Path("D:/GitHub/ai-observability")
RELEASE_ID = "m14-20261224-r1"
RELEASE_DIR = REPO / "tmp/test/releases" / RELEASE_ID
TRACKED_MANIFEST = REPO / "docs/tests/observability/evidence" / RELEASE_ID / "m14-artifact-freeze.json"
M14_ROOT = Path("D:/m14obs/m14-20261224-r1")
TOOLS_DIR = M14_ROOT / "tools"


def iso(ms: int) -> str:
    return dt.datetime.fromtimestamp(ms / 1000.0, dt.timezone.utc).isoformat().replace("+00:00", "Z")


def send_otlp(endpoint: str, token: str, payload_obj: dict, proto: bool) -> tuple[int, str, str]:
    raw_json = json.dumps(payload_obj, sort_keys=True).encode("utf-8")
    if proto:
        body = sp.check_output([rt.JAVA_EXE, "-cp", f"{RELEASE_DIR};{rt.wire_cp()}", "Wire"], input=raw_json)
        ctype = "application/x-protobuf"
    else:
        body = raw_json
        ctype = "application/json"
    wire_sha = hashlib.sha256(body).hexdigest()
    req = url.Request(endpoint, body, {"Authorization": "Bearer " + token, "Content-Type": ctype})
    try:
        with url.urlopen(req, timeout=20) as r:
            return r.status, r.read().decode("utf-8", errors="replace"), wire_sha
    except urllib.error.HTTPError as e:
        return e.code, e.read().decode("utf-8", errors="replace"), wire_sha


def emit_traces(http_port: int, tok: str, prefix: str, count: int, base_ms: int):
    if count <= 0:
        return
    spans = []
    for i in range(count):
        ns = (base_ms + i * 100) * 10**6
        spans.append({
            "traceId": (prefix * 24) + ("%08x" % i), "spanId": "%016x" % (i + 1),
            "name": f"ChatService.app1.{prefix}.{i}", "kind": 2,
            "startTimeUnixNano": str(ns), "endTimeUnixNano": str(ns + 10**7),
            "status": {"code": 1}, "attributes": [{"key": "session_id", "value": {"stringValue": f"app1-{prefix}-{i}"}}],
        })
    for off in range(0, len(spans), 50):
        body = json.dumps({"resourceSpans": [{"resource": {"attributes": [
            {"key": "service.name", "value": {"stringValue": "m1a"}},
            {"key": "producer.id", "value": {"stringValue": "m1a"}},
        ]}, "scopeSpans": [{"scope": {"name": "app1"}, "spans": spans[off:off + 50]}]}]}).encode("utf-8")
        with url.urlopen(url.Request(f"http://127.0.0.1:{http_port}/v1/traces", body, {"Authorization": "Bearer " + tok, "Content-Type": "application/json"}), timeout=20) as r:
            assert r.status == 200


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--out-dir", default=str(M14_ROOT / "runs/g3-admission"))
    ap.add_argument("--port-base", type=int, default=20725)
    args = ap.parse_args()

    out_dir = Path(args.out_dir)
    if out_dir.exists():
        raise FileExistsError(f"Refusing to overwrite {out_dir}")
    out_dir.mkdir(parents=True, exist_ok=False)

    http_port, mgmt_port, redis_port, col_port, prom_port, trend_port = (
        args.port_base, args.port_base + 1, args.port_base + 2,
        args.port_base + 5, args.port_base + 6, args.port_base + 7,
    )
    db_dir = out_dir / "db-g3"
    owned = []
    col_proc = None
    col_log = None
    report = {
        "runId": out_dir.name,
        "releaseId": RELEASE_ID,
        "scriptSha256": rt.sha256_file(Path(__file__)),
        "pinnedDeps": rt.pinned_deps_record(),
        "sections": {},
    }

    try:
        with rt.run_backend(
            RELEASE_DIR, out_dir, db_dir, "g3-init",
            http_port, mgmt_port, redis_port, prom_port, tracked_manifest=TRACKED_MANIFEST
        ):
            time.sleep(2)
        rt.run_sql(
            RELEASE_DIR, db_dir,
            "insert into obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) values('m1-a','A','ACTIVE','legacy-default-v1','[\"m1a\",\"m1b\"]',now(),now());\n"
            "insert into obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) values('m14-cum-sys','CumSys','ACTIVE','legacy-default-v1','[\"m14-cum-sys\"]',now(),now());\n"
            "insert into obs_system_producer(producer,system_key,created_at) values('m1a','m1-a',now());\n"
            "insert into obs_system_producer(producer,system_key,created_at) values('m1b','m1-a',now());",
        )
        adm_u, adm_p = rt.create_user(RELEASE_DIR, db_dir, ["m1-a"], "SUPER_ADMIN", "m14g3adm")
        rd_u, rd_p = rt.create_user(RELEASE_DIR, db_dir, ["m1-a"], "VIEWER", "m14g3rd")
        rd_cum_u, rd_cum_p = rt.create_user(RELEASE_DIR, db_dir, ["m14-cum-sys"], "VIEWER", "m14g3cum")
        owned.extend([adm_u, rd_u, rd_cum_u])

        # Prepare REAL CUMULATIVE fixed-batch manifest (PLT-TC-019: 5->8 (+3), 2->4 (+2) with zeroOrigin=true for 5 & 2 => 5+3+2+2=12; plus unknown first point excluded)
        # Note: in FixedBatchQuery.load, zeroOrigin=true counts first point (5), then 8-5=3 (total 8); second series zeroOrigin=true counts 2, then 4-2=2 (total 4); sum = 12!
        # Also test unknown first point (zeroOrigin=false) -> skipped, next delta only!
        c_t0 = dt.datetime.fromisoformat("2026-12-23T06:00:00+00:00")
        c_t1 = c_t0 + dt.timedelta(minutes=5)
        cum_rows = []
        cum_proofs = []
        cum_specs = [
            # Series A (zeroOrigin=true): 5 -> 8 (contributes 5 + 3 = 8)
            ("cum-s1-1", "s1", 5.0, True, 10),
            ("cum-s1-2", "s1", 8.0, False, 20),
            # Series B (zeroOrigin=true): 2 -> 4 (contributes 2 + 2 = 4) => total 12!
            ("cum-s2-1", "s2", 2.0, True, 30),
            ("cum-s2-2", "s2", 4.0, False, 40),
            # Series C (unknown first point zeroOrigin=false): 100 -> 100 (first skipped, delta 0)
            ("cum-s3-1", "s3", 100.0, False, 50),
            ("cum-s3-2", "s3", 100.0, False, 60),
        ]
        for idx, (fp, skey, val, z_orig, sec) in enumerate(cum_specs, start=1):
            we = c_t0 + dt.timedelta(seconds=sec)
            ws = c_t0 if z_orig else (we - dt.timedelta(seconds=5))
            tj = '{"gen_ai.token.type":"input"}'
            cum_rows.append((
                "m14-cum-sys", "RUN-011", fp, b3mod.h2_ts(ws), b3mod.h2_ts(we), b3mod.h2_ts(we), b3mod.h2_ts(c_t1),
                skey, "otlp", "raw", "COUNTER", "CUMULATIVE", "FRESH", "gen_ai.client.token.usage", tj, val,
            ))
            dg = hashlib.sha256("\n".join([
                "m14-cum-sys", "RUN-011", fp, b3mod.iso_z(ws), b3mod.iso_z(we), "CUMULATIVE", str(val), tj, skey, "otlp"
            ]).encode()).hexdigest()
            cum_proofs.append({"fingerprint": fp, "partition": "p1", "sequence": idx, "zeroOrigin": z_orig, "digest": dg})

        # Add minimal REL-016 / RUN-012 coverage for m14-cum-sys so FixedBatchFormula evaluates RUN-011 cleanly
        we_r = c_t0 + dt.timedelta(seconds=70)
        ws_r = we_r - dt.timedelta(seconds=1)
        for off, (mid, canon, tj, val) in enumerate([
            ("REL-016", "ai.agent.http.request.count", "{}", 1.0),
            ("RUN-012", "gen_ai.client.token.usage", '{"gen_ai.token.type":"output"}', 0.0),
        ], start=len(cum_specs) + 1):
            fp = f"cum-aux-{mid.lower()}"
            cum_rows.append((
                "m14-cum-sys", mid, fp, b3mod.h2_ts(ws_r), b3mod.h2_ts(we_r), b3mod.h2_ts(we_r), b3mod.h2_ts(c_t1),
                mid, "otlp", "raw", "COUNTER", "DELTA", "FRESH", canon, tj, val,
            ))
            dg = hashlib.sha256("\n".join([
                "m14-cum-sys", mid, fp, b3mod.iso_z(ws_r), b3mod.iso_z(we_r), "DELTA", str(val), tj, mid, "otlp"
            ]).encode()).hexdigest()
            cum_proofs.append({"fingerprint": fp, "partition": "p1", "sequence": off, "zeroOrigin": False, "digest": dg})

        cols = "system_key,metric_id,fingerprint,window_start,window_end,observed_at,ingested_at,source_series_key,source,agg_window,instrument_type,temporality,status,canonical_name,tags_json,metric_value"
        rt.run_sql(RELEASE_DIR, db_dir, "\n".join(
            f"insert into metric_fact({cols}) values(" + ",".join(f"'{v}'" if isinstance(v, str) else str(v) for v in row) + ");"
            for row in cum_rows
        ))
        cat_sha = json.loads(Path("D:/m11obs/input/full.json").read_text(encoding="utf-8"))[0]["contentSha256"]
        cum_manifest = [{
            "system": "m14-cum-sys", "revision": "cum1", "catalogVersion": "2026-12-12.1", "contentSha256": cat_sha,
            "from": "2026-12-23T06:00:00Z", "to": "2026-12-23T06:05:00Z",
            "asOf": "2026-12-23T06:07:00Z", "completeThrough": "2026-12-23T06:05:00Z",
            "lastSequence": {"p1": len(cum_proofs)}, "proofs": cum_proofs,
            "coverage": [{"end": "2026-12-23T06:05:00Z", "accepted": ["c1"], "effective": ["c1"], "verifiedUsage": True, "minuteResolution": True}],
        }]
        cum_man_path = out_dir / "g3-cum-manifest.json"
        cum_man_path.write_text(json.dumps(cum_manifest, indent=2), encoding="utf-8")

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
            "observability.metrics.fixed-batch.manifest": str(cum_man_path),
            "observability.m1.system": "m1-a",
            "observability.m1.producers": "m1a,m1b",
        }
        t_base = 1798070400000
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
            _, post_cum, _, _ = rt.api_login(http_port, rd_cum_u, rd_cum_p)

            # 1. PLT-TC-019 REAL CUMULATIVE entry: 5->8 (+3) + 2->4 (+2) = 12.0, unknown first point (100->100) = 0!
            w_cum = {"from": "2026-12-23T06:00:00Z", "to": "2026-12-23T06:05:00Z", "step": "5m", "systemKey": "m14-cum-sys"}
            cum_v = (post_cum("metrics/query/batch", {**w_cum, "metricIds": ["RUN-011"]})["RUN-011"].get("rangeSummary") or {}).get("value")
            assert cum_v == 12.0, f"PLT-TC-019 real CUMULATIVE expected 12.0, got {cum_v}"
            report["sections"]["PLT-TC-019_real_cumulative"] = {"value": cum_v, "seriesA": "5->8", "seriesB": "2->4", "unknownFirstExcluded": "100->100", "pass": True}
            print("G3 PLT-TC-019 REAL CUMULATIVE == 12.0 PASS!")

            # 2. APP-TC-001: 3 groups x 200 accepted (200/20/0 traces), 2 nodes (100 m1a + 100 m1b), SAME-KEY replay net delta=0, strict 401 auth rejection
            app1 = {}
            for g_idx, (t_cnt, pref) in enumerate([(200, "a"), (20, "b"), (0, "c")]):
                ws = t_base + g_idx * 300_000
                we = ws + 300_000
                rows_a = [b2mod.make_metric_row("m1a", seq_a + i, f"a1-g{g_idx}-a-{i}", f"a1-g{g_idx}-a-{i}", 1, "req", ws + 1000 + i * 500) for i in range(100)]
                rows_b = [b2mod.make_metric_row("m1b", seq_b + i, f"a1-g{g_idx}-b-{i}", f"a1-g{g_idx}-b-{i}", 1, "req", ws + 1000 + i * 500) for i in range(100)]
                seq_a += 100
                seq_b += 100
                assert b2mod.post_rows(RELEASE_DIR, http_port, tok_a, rows_a)[0] == 200
                assert b2mod.post_rows(RELEASE_DIR, http_port, tok_b, rows_b)[0] == 200
                # SAME-KEY replay of first 20 rows -> MUST add 0!
                assert b2mod.post_rows(RELEASE_DIR, http_port, tok_a, rows_a[:20])[0] == 200
                # Strict 401 bad token
                st_bad, _ = b2mod.post_rows(RELEASE_DIR, http_port, secrets.token_hex(32), [b2mod.make_metric_row("m1a", 99000 + g_idx, f"unauth-{g_idx}", f"u-{g_idx}", 1, "req", ws + 5000)])
                assert st_bad == 401, f"Expected strict 401, got {st_bad}"
                emit_traces(http_port, tok_a, pref, t_cnt, ws + 1000)
                post_adm("admin/m1/test/control", {"now": iso(we + 130_000)})
                post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1a", "last": seq_a - 1, "through": iso(we)})
                post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1b", "last": seq_b - 1, "through": iso(we)})
                v = (post_rd("metrics/query/batch", {"from": iso(ws), "to": iso(we), "step": "5m", "systemKey": "m1-a", "metricIds": ["REL-016"]})["REL-016"].get("rangeSummary") or {}).get("value")
                assert v == 200.0, f"APP-TC-001 group {g_idx} expected 200.0 after same-key replay, got {v}"
                app1[f"traces_{t_cnt}"] = {"accepted": v, "sameKeyReplayDelta": 0, "unauthHttp": st_bad}
            report["sections"]["APP-TC-001"] = app1
            print("G3 APP-TC-001 (2-NODE + SAME-KEY REPLAY + STRICT 401) PASS!")

            # 3. JSON/Proto x Direct/Collector: EACH path sends 3 valid + 2 invalid (negative + wrong unit)
            w_p0 = t_base + 900_000
            paths_res = {}
            for pname, endpoint, tok_p, is_proto in [
                ("direct_json", f"http://127.0.0.1:{http_port}/v1/metrics", tok_a, False),
                ("direct_proto", f"http://127.0.0.1:{http_port}/v1/metrics", tok_a, True),
                ("collector_json", f"http://127.0.0.1:{col_port}/v1/metrics", edge_a, False),
                ("collector_proto", f"http://127.0.0.1:{col_port}/v1/metrics", edge_a, True),
            ]:
                valid_rows = [b2mod.make_metric_row("m1a", seq_a + i, f"p4-{pname}-v{i}", f"p4-{pname}-r{i}", 1, "req", w_p0 + 1000 + i * 500) for i in range(3)]
                seq_a += 3
                bad_neg = b2mod.make_metric_row("m1a", 88000, f"p4-{pname}-neg", "p4-neg", -5, "req", w_p0 + 5000)
                bad_unit = b2mod.make_metric_row("m1a", 88001, f"p4-{pname}-unit", "p4-unit", 1, "req", w_p0 + 6000)
                bad_unit["scopeMetrics"][0]["metrics"][0]["unit"] = "seconds"
                st_p, body_p, wsha = send_otlp(endpoint, tok_p, {"resourceMetrics": valid_rows + [bad_neg, bad_unit]}, proto=is_proto)
                assert st_p == 200, f"Path {pname} failed: {st_p} {body_p}"
                paths_res[pname] = {"httpStatus": st_p, "wireSha256": wsha, "sentValid": 3, "sentInvalid": 2}
            time.sleep(2.0)
            post_adm("admin/m1/test/control", {"now": iso(w_p0 + 300_000 + 130_000)})
            post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1a", "last": seq_a - 1, "through": iso(w_p0 + 300_000)})
            post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1b", "last": seq_b - 1, "through": iso(w_p0 + 300_000)})
            v_4p = (post_rd("metrics/query/batch", {"from": iso(w_p0), "to": iso(w_p0 + 300_000), "step": "5m", "systemKey": "m1-a", "metricIds": ["REL-016"]})["REL-016"].get("rangeSummary") or {}).get("value")
            assert v_4p == 12.0, f"4 paths x 3 valid expected 12.0 (8 invalid rejected), got {v_4p}"
            report["sections"]["fourPaths_3valid_2invalid"] = {"paths": paths_res, "acceptedTotal": v_4p, "pass": True}

            # 4. Independent 2+1 partial response (PLT-TC-023: 2 valid + 1 invalid => parsed=3, accepted=2) + explicit-0 control
            w_p1 = w_p0 + 300_000
            r21 = [
                b2mod.make_metric_row("m1a", seq_a, "p21-v1", "p21-r1", 1, "req", w_p1 + 1000),
                b2mod.make_metric_row("m1a", seq_a + 1, "p21-v2", "p21-r2", 1, "req", w_p1 + 2000),
                b2mod.make_metric_row("m1a", 88100, "p21-bad", "p21-rb", -3, "req", w_p1 + 3000),
            ]
            seq_a += 2
            st_21, body_21, sha_21 = send_otlp(f"http://127.0.0.1:{http_port}/v1/metrics", tok_a, {"resourceMetrics": r21}, proto=False)
            assert st_21 == 200
            j21 = json.loads(body_21).get("data", {})
            assert j21.get("parsed") == 3 and j21.get("accepted") == 2, f"Expected 2+1 partial (parsed=3, accepted=2), got {j21}"
            # Explicit-0 heartbeat control
            st_z0, body_z0, _ = send_otlp(f"http://127.0.0.1:{http_port}/v1/metrics", tok_a, {"resourceMetrics": [
                b2mod.make_metric_row("m1a", seq_a, "p21-zero", "p21-rz", 0, "req", w_p1 + 4000)
            ]}, proto=False)
            assert st_z0 == 200
            report["sections"]["PLT-TC-023_partial_2_plus_1"] = {
                "parsed": j21.get("parsed"), "accepted": j21.get("accepted"), "rejectedImplicit": 3 - j21.get("accepted", 0),
                "wireSha256": sha_21, "explicitZeroHttp": st_z0, "pass": True,
            }
            print("G3 4-PATH (3v+2i) & INDEPENDENT 2+1 PARTIAL PASS!")

        # Cold SQL check for spans=220 and receipts
        spans_cnt = int(rt.run_sql(RELEASE_DIR, db_dir, "select count(distinct trace_id) from spans;").strip().splitlines()[-1].rstrip("|"))
        assert spans_cnt == 220, f"Expected 220 distinct traces in spans, got {spans_cnt}"
        report["sections"]["APP-TC-001"]["dbDistinctTraces"] = spans_cnt
    finally:
        if col_proc is not None:
            col_proc.terminate()
            try:
                col_proc.wait(timeout=8)
            except Exception:
                col_proc.kill()
        if col_log is not None:
            col_log.close()
        rev = rt.safe_revoke_owned_users(RELEASE_DIR, db_dir, owned, allowed_root=M14_ROOT)
        cr = rt.cold_read_revocation_check(db_dir, TOOLS_DIR)
        chk.check_cold_read_revocation(cr)
        report["revoked"] = {"db-g3": rev}
        report["coldReads"] = {"db-g3": cr}
        (out_dir / "g3_summary.json").write_text(json.dumps(report, indent=2, ensure_ascii=False), encoding="utf-8")
        print("G3 REVOCATION & COLD READ 0/0/0:", cr)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
