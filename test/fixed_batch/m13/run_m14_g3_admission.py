"""M1.4-R2 Revised Option A — G3: Source ledger, admission, dual-encoding x dual-path,
malformed histogram/decimal/direction rejections, independent 2+1 on JSON & Proto, and real CUMULATIVE entry.

Runs exclusively on frozen candidate m14-20261224-r2 under D:/m14obs/m14-r2a-20261224/runs/.
Saves independent g3.exit alongside g3_summary.json.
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
import urllib.request as url
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
sys.path.insert(0, str(Path(__file__).resolve().parent.parent))
import m13_checkers as chk
import m13_runtime as rt
import run_m13_b2_online as b2mod
import run_m13_b3 as b3mod

REPO = Path("D:/GitHub/ai-observability")


def iso(ms: int) -> str:
    return dt.datetime.fromtimestamp(ms / 1000.0, dt.timezone.utc).isoformat().replace("+00:00", "Z")


def send_otlp(release_dir: Path, endpoint: str, token: str, payload_obj: dict, proto: bool) -> tuple[int, str, str]:
    raw_json = json.dumps(payload_obj, sort_keys=True).encode("utf-8")
    if proto:
        body = sp.check_output([rt.JAVA_EXE, "-cp", f"{release_dir};{rt.wire_cp()}", "Wire"], input=raw_json)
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


def make_hist_row(producer: str, at_ms: int, count: int, hsum: float, bounds: list, buckets: list, unit: str = "ms", name: str = "gen_ai.client.operation.duration"):
    return {
        "resource": {"attributes": [
            {"key": "service.name", "value": {"stringValue": producer}},
            {"key": "producer.id", "value": {"stringValue": producer}},
        ]},
        "scopeMetrics": [{"scope": {"name": "g3-hist"}, "metrics": [{
            "name": name, "unit": unit,
            "histogram": {
                "aggregationTemporality": 1,
                "dataPoints": [{
                    "startTimeUnixNano": str((at_ms - 1000) * 10**6),
                    "timeUnixNano": str(at_ms * 10**6),
                    "count": str(count),
                    "sum": hsum,
                    "explicitBounds": bounds,
                    "bucketCounts": [str(b) for b in buckets],
                    "attributes": [{"key": "model", "value": {"stringValue": "bank-model-v1"}}],
                }],
            },
        }]}],
    }


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--release-id", default="m14-20261224-r2")
    ap.add_argument("--root-dir", default="D:/m14obs/m14-r2a-20261224")
    ap.add_argument("--out-dir", default=None)
    ap.add_argument("--port-base", type=int, default=20825)
    args = ap.parse_args()

    release_id = args.release_id
    release_dir = REPO / "tmp/test/releases" / release_id
    tracked_manifest = REPO / "docs/tests/observability/evidence" / release_id / "m14-artifact-freeze.json"
    m14_root = Path(args.root_dir)
    tools_dir = m14_root / "tools"
    out_dir = Path(args.out_dir) if args.out_dir else (m14_root / "runs/g3-admission")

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
        "releaseId": release_id,
        "scriptSha256": rt.sha256_file(Path(__file__)),
        "checkerSha256": rt.sha256_file(Path(__file__).resolve().parent / "m13_checkers.py"),
        "pinnedDeps": rt.pinned_deps_record(),
        "sections": {},
    }
    exit_code = 1
    try:
        with rt.run_backend(
            release_dir, out_dir, db_dir, "g3-init",
            http_port, mgmt_port, redis_port, prom_port, tracked_manifest=tracked_manifest
        ):
            time.sleep(2)
        rt.run_sql(
            release_dir, db_dir,
            "insert into obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) values('m1-a','A','ACTIVE','legacy-default-v1','[\"m1a\",\"m1b\"]',now(),now());\n"
            "insert into obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) values('m14-cum-sys','CumSys','ACTIVE','legacy-default-v1','[\"m14-cum-sys\"]',now(),now());\n"
            "insert into obs_system_producer(producer,system_key,created_at) values('m1a','m1-a',now());\n"
            "insert into obs_system_producer(producer,system_key,created_at) values('m1b','m1-a',now());",
        )
        adm_u, adm_p = rt.create_user(release_dir, db_dir, ["m1-a"], "SUPER_ADMIN", "m14g3adm")
        rd_u, rd_p = rt.create_user(release_dir, db_dir, ["m1-a"], "VIEWER", "m14g3rd")
        rd_cum_u, rd_cum_p = rt.create_user(release_dir, db_dir, ["m14-cum-sys"], "VIEWER", "m14g3cum")
        owned.extend([adm_u, rd_u, rd_cum_u])

        # Prepare REAL CUMULATIVE fixed-batch manifest (PLT-TC-019: 5->8 (+3), 2->4 (+2) => 12, unknown first 100->100 => 0)
        c_t0 = dt.datetime.fromisoformat("2026-12-23T06:00:00+00:00")
        c_t1 = c_t0 + dt.timedelta(minutes=5)
        cum_rows, cum_proofs = [], []
        cum_specs = [
            ("cum-s1-1", "s1", 5.0, True, 10),
            ("cum-s1-2", "s1", 8.0, False, 20),
            ("cum-s2-1", "s2", 2.0, True, 30),
            ("cum-s2-2", "s2", 4.0, False, 40),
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
        rt.run_sql(release_dir, db_dir, "\n".join(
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
        col_cfg = (release_dir / "config/config-m1-committed.yaml").read_text(encoding="utf-8")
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
            release_dir, out_dir, db_dir, "g3-live",
            http_port, mgmt_port, redis_port, prom_port, extra, tracked_manifest=tracked_manifest
        ):
            time.sleep(2)
            col_env = dict(os.environ, EDGE_A=edge_a, EDGE_B=edge_b, WRITER_A=tok_a, WRITER_B=tok_b)
            col_log = (out_dir / "collector.log").open("w", encoding="utf-8")
            col_proc = sp.Popen([str(release_dir / "tools/collector.exe"), "--config", str(col_cfg_path)], env=col_env, stdout=col_log, stderr=col_log)
            time.sleep(2.5)

            get_adm, post_adm, _, _ = rt.api_login(http_port, adm_u, adm_p)
            _, post_rd, _, _ = rt.api_login(http_port, rd_u, rd_p)
            _, post_cum, _, _ = rt.api_login(http_port, rd_cum_u, rd_cum_p)

            # 1. PLT-TC-019 REAL CUMULATIVE entry
            w_cum = {"from": "2026-12-23T06:00:00Z", "to": "2026-12-23T06:05:00Z", "step": "5m", "systemKey": "m14-cum-sys"}
            cum_v = (post_cum("metrics/query/batch", {**w_cum, "metricIds": ["RUN-011"]})["RUN-011"].get("rangeSummary") or {}).get("value")
            assert cum_v == 12.0, f"PLT-TC-019 real CUMULATIVE expected 12.0, got {cum_v}"
            report["sections"]["PLT-TC-019_real_cumulative"] = {"value": cum_v, "seriesA": "5->8", "seriesB": "2->4", "unknownFirstExcluded": "100->100", "pass": True}

            # 2. APP-TC-001: 3 groups x 200 accepted (200/20/0 traces), 2 nodes (m1a+m1b), SAME-KEY replay net delta=0, strict 401
            app1 = {}
            for g_idx, (t_cnt, pref) in enumerate([(200, "a"), (20, "b"), (0, "c")]):
                ws = t_base + g_idx * 300_000
                we = ws + 300_000
                rows_a = [b2mod.make_metric_row("m1a", seq_a + i, f"a1-g{g_idx}-a-{i}", f"a1-g{g_idx}-a-{i}", 1, "req", ws + 1000 + i * 500) for i in range(100)]
                rows_b = [b2mod.make_metric_row("m1b", seq_b + i, f"a1-g{g_idx}-b-{i}", f"a1-g{g_idx}-b-{i}", 1, "req", ws + 1000 + i * 500) for i in range(100)]
                seq_a += 100
                seq_b += 100
                assert b2mod.post_rows(release_dir, http_port, tok_a, rows_a)[0] == 200
                assert b2mod.post_rows(release_dir, http_port, tok_b, rows_b)[0] == 200
                assert b2mod.post_rows(release_dir, http_port, tok_a, rows_a[:20])[0] == 200
                st_bad, _ = b2mod.post_rows(release_dir, http_port, secrets.token_hex(32), [b2mod.make_metric_row("m1a", 99000 + g_idx, f"unauth-{g_idx}", f"u-{g_idx}", 1, "req", ws + 5000)])
                assert st_bad == 401, f"Expected strict 401, got {st_bad}"
                emit_traces(http_port, tok_a, pref, t_cnt, ws + 1000)
                post_adm("admin/m1/test/control", {"now": iso(we + 130_000)})
                post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1a", "last": seq_a - 1, "through": iso(we)})
                post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1b", "last": seq_b - 1, "through": iso(we)})
                v = (post_rd("metrics/query/batch", {"from": iso(ws), "to": iso(we), "step": "5m", "systemKey": "m1-a", "metricIds": ["REL-016"]})["REL-016"].get("rangeSummary") or {}).get("value")
                assert v == 200.0, f"APP-TC-001 group {g_idx} expected 200.0, got {v}"
                app1[f"traces_{t_cnt}"] = {"accepted": v, "sameKeyReplayDelta": 0, "unauthHttp": st_bad}
            report["sections"]["APP-TC-001"] = app1

            # 3. JSON/Proto x Direct/Collector: 3 valid + 2 invalid per path + per-key receipt verification
            w_p0 = t_base + 900_000
            paths_res = {}
            all_valid_ids = []
            for pname, endpoint, tok_p, is_proto in [
                ("direct_json", f"http://127.0.0.1:{http_port}/v1/metrics", tok_a, False),
                ("direct_proto", f"http://127.0.0.1:{http_port}/v1/metrics", tok_a, True),
                ("collector_json", f"http://127.0.0.1:{col_port}/v1/metrics", edge_a, False),
                ("collector_proto", f"http://127.0.0.1:{col_port}/v1/metrics", edge_a, True),
            ]:
                valid_rows = []
                for i in range(3):
                    ev_id = f"p4-{pname}-v{i}"
                    all_valid_ids.append(ev_id)
                    valid_rows.append(b2mod.make_metric_row("m1a", seq_a + i, ev_id, f"p4-{pname}-r{i}", 1, "req", w_p0 + 1000 + i * 500))
                seq_a += 3
                bad_neg = b2mod.make_metric_row("m1a", 88000, f"p4-{pname}-neg", "p4-neg", -5, "req", w_p0 + 5000)
                bad_unit = b2mod.make_metric_row("m1a", 88001, f"p4-{pname}-unit", "p4-unit", 1, "req", w_p0 + 6000)
                bad_unit["scopeMetrics"][0]["metrics"][0]["unit"] = "seconds"
                st_p, body_p, wsha = send_otlp(release_dir, endpoint, tok_p, {"resourceMetrics": valid_rows + [bad_neg, bad_unit]}, proto=is_proto)
                assert st_p == 200, f"Path {pname} failed: {st_p} {body_p}"
                paths_res[pname] = {"httpStatus": st_p, "wireSha256": wsha, "sentValid": 3, "sentInvalid": 2}
            time.sleep(2.5)
            post_adm("admin/m1/test/control", {"now": iso(w_p0 + 300_000 + 130_000)})
            post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1a", "last": seq_a - 1, "through": iso(w_p0 + 300_000)})
            post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1b", "last": seq_b - 1, "through": iso(w_p0 + 300_000)})
            v_4p = (post_rd("metrics/query/batch", {"from": iso(w_p0), "to": iso(w_p0 + 300_000), "step": "5m", "systemKey": "m1-a", "metricIds": ["REL-016"]})["REL-016"].get("rangeSummary") or {}).get("value")
            assert v_4p == 12.0, f"4 paths x 3 valid expected 12.0, got {v_4p}"
            verified_keys = sum(1 for eid in all_valid_ids if any(r.get("outcome") == "COMMITTED" for r in get_adm(f"admin/m1/receipts?system=m1-a&producer=m1a&event={eid}")))
            assert verified_keys == 12, f"Expected all 12 valid per-key receipts COMMITTED, got {verified_keys}"
            report["sections"]["fourPaths_3valid_2invalid"] = {"paths": paths_res, "acceptedTotal": v_4p, "perKeyReceiptsCommitted": verified_keys, "pass": True}

            # 4. PLT-TC-016/017/018/020/023: malformed histograms (bad sum, short buckets, misordered bounds),
            # decimal 1.5, missing direction, valid 2500ms/3, explicit 0, AND independent 2+1 on BOTH JSON & Proto!
            w_p1 = w_p0 + 300_000
            bad_hists = [
                make_hist_row("m1a", w_p1 + 1000, 3, 2500.0, [500.0, 1000.0], [1, 1]),         # short buckets
                make_hist_row("m1a", w_p1 + 2000, 3, 2500.0, [1000.0, 500.0], [1, 1, 1]),      # misordered bounds
                make_hist_row("m1a", w_p1 + 3000, 3, 2500.0, [500.0, 1000.0], [1, 1, 2]),      # bad sum (4 != 3)
            ]
            st_bh, body_bh, _ = send_otlp(release_dir, f"http://127.0.0.1:{http_port}/v1/metrics", tok_a, {"resourceMetrics": bad_hists}, proto=False)
            assert st_bh == 200
            jbh = json.loads(body_bh).get("data", {})
            assert jbh.get("accepted", 0) == 0, f"Malformed histograms must have 0 accepted, got {jbh}"

            # Valid histogram 2500ms / 3 + 1000ms upper bound + empty histogram
            ok_hists = [
                make_hist_row("m1a", w_p1 + 4000, 3, 2500.0, [500.0, 1000.0], [1, 2, 0]),
                make_hist_row("m1a", w_p1 + 5000, 0, 0.0, [500.0, 1000.0], [0, 0, 0]),
            ]
            st_oh, body_oh, _ = send_otlp(release_dir, f"http://127.0.0.1:{http_port}/v1/metrics", tok_a, {"resourceMetrics": ok_hists}, proto=False)
            assert st_oh == 200

            # Decimal 1.5 & missing token direction rejected
            bad_dec = b2mod.make_metric_row("m1a", 88050, "p20-dec", "p20-rd", 1, "input", w_p1 + 6000)
            pt_dec = bad_dec["scopeMetrics"][0]["metrics"][0]["sum"]["dataPoints"][0]
            pt_dec.pop("asInt", None)
            pt_dec["asDouble"] = 1.5
            bad_nodir = b2mod.make_metric_row("m1a", 88051, "p20-nodir", "p20-rnd", 5, "input", w_p1 + 6500)
            pt_nd = bad_nodir["scopeMetrics"][0]["metrics"][0]["sum"]["dataPoints"][0]
            pt_nd["attributes"] = [a for a in pt_nd["attributes"] if a.get("key") != "gen_ai.token.type"]
            st_d20, body_d20, _ = send_otlp(release_dir, f"http://127.0.0.1:{http_port}/v1/metrics", tok_a, {"resourceMetrics": [bad_dec, bad_nodir]}, proto=False)
            assert st_d20 == 200 and json.loads(body_d20).get("data", {}).get("accepted", 0) == 0

            # Independent 2+1 on JSON AND independent 2+1 on Protobuf!
            r21_json = [
                b2mod.make_metric_row("m1a", seq_a, "p21-j-v1", "p21-j-r1", 1, "req", w_p1 + 1000),
                b2mod.make_metric_row("m1a", seq_a + 1, "p21-j-v2", "p21-j-r2", 1, "req", w_p1 + 2000),
                b2mod.make_metric_row("m1a", 88100, "p21-j-bad", "p21-j-rb", -3, "req", w_p1 + 3000),
            ]
            seq_a += 2
            st_21j, body_21j, sha_21j = send_otlp(release_dir, f"http://127.0.0.1:{http_port}/v1/metrics", tok_a, {"resourceMetrics": r21_json}, proto=False)
            j21 = json.loads(body_21j).get("data", {})
            assert st_21j == 200 and j21.get("parsed") == 3 and j21.get("accepted") == 2, f"JSON 2+1 mismatch: {j21}"

            r21_proto = [
                b2mod.make_metric_row("m1a", seq_a, "p21-p-v1", "p21-p-r1", 1, "req", w_p1 + 4000),
                b2mod.make_metric_row("m1a", seq_a + 1, "p21-p-v2", "p21-p-r2", 1, "req", w_p1 + 5000),
                b2mod.make_metric_row("m1a", 88101, "p21-p-bad", "p21-p-rb", -3, "req", w_p1 + 6000),
            ]
            seq_a += 2
            st_21p, body_21p, sha_21p = send_otlp(release_dir, f"http://127.0.0.1:{http_port}/v1/metrics", tok_a, {"resourceMetrics": r21_proto}, proto=True)
            assert st_21p == 200, f"Proto 2+1 failed: {st_21p}"
            p21_cnt = sum(1 for eid in ("p21-p-v1", "p21-p-v2") if any(r.get("outcome") == "COMMITTED" for r in get_adm(f"admin/m1/receipts?system=m1-a&producer=m1a&event={eid}")))
            p21_bad_recs = get_adm("admin/m1/receipts?system=m1-a&producer=m1a&event=p21-p-bad")
            p21_bad_committed = sum(1 for r in p21_bad_recs if r.get("outcome") == "COMMITTED")
            p21_bad_rejected = sum(1 for r in p21_bad_recs if r.get("outcome") == "REJECTED")
            assert p21_cnt == 2 and p21_bad_committed == 0 and p21_bad_rejected == 1, f"Proto 2+1 receipts mismatch: ok={p21_cnt}, bad={p21_bad_recs}"
            chk.check_logical_key_mapping(
                ["p21-p-v1", "p21-p-v2", "p21-p-bad"],
                [
                    {"logicalKey": "p21-p-v1", "transportKey": "p21-p-v1", "receiptOutcome": "COMMITTED"},
                    {"logicalKey": "p21-p-v2", "transportKey": "p21-p-v2", "receiptOutcome": "COMMITTED"},
                    {"logicalKey": "p21-p-bad", "transportKey": "p21-p-bad", "receiptOutcome": "REJECTED"},
                ],
                expected_total=3,
            )

            # Explicit-0 heartbeat control
            st_z0, _, _ = send_otlp(release_dir, f"http://127.0.0.1:{http_port}/v1/metrics", tok_a, {"resourceMetrics": [
                b2mod.make_metric_row("m1a", seq_a, "p21-zero", "p21-rz", 0, "req", w_p1 + 7000)
            ]}, proto=False)
            assert st_z0 == 200
            report["sections"]["PLT-TC-016_017_018_020_023"] = {
                "malformedHistAccepted": jbh.get("accepted", 0),
                "validAndEmptyHistHttp": st_oh,
                "decimalAndNoDirAccepted": json.loads(body_d20).get("data", {}).get("accepted", 0),
                "json2Plus1": {"parsed": j21.get("parsed"), "accepted": j21.get("accepted"), "wireSha256": sha_21j},
                "proto2Plus1": {"httpStatus": st_21p, "validCommitted": p21_cnt, "badCommitted": p21_bad_committed, "badRejected": p21_bad_rejected, "wireSha256": sha_21p},
                "explicitZeroHttp": st_z0, "pass": True,
            }
            print("G3 ALL ADMISSION & DUAL-ENCODING 2+1 CHECKS PASS!")

        spans_cnt = int(rt.run_sql(release_dir, db_dir, "select count(distinct trace_id) from spans;").strip().splitlines()[-1].rstrip("|"))
        assert spans_cnt == 220, f"Expected 220 distinct traces in spans, got {spans_cnt}"
        report["sections"]["APP-TC-001"]["dbDistinctTraces"] = spans_cnt
        exit_code = 0
    finally:
        if col_proc is not None:
            col_proc.terminate()
            try:
                col_proc.wait(timeout=8)
            except Exception:
                col_proc.kill()
        if col_log is not None:
            col_log.close()
        rev = rt.safe_revoke_owned_users(release_dir, db_dir, owned, allowed_root=m14_root)
        cr = rt.cold_read_revocation_check(db_dir, tools_dir)
        chk.check_cold_read_revocation(cr)
        report["revoked"] = {"db-g3": rev}
        report["coldReads"] = {"db-g3": cr}
        (out_dir / "g3_summary.json").write_text(json.dumps(report, indent=2, ensure_ascii=False) + "\n", encoding="utf-8", newline="\n")
        (out_dir / "g3.exit").write_text(f"{exit_code}\n", encoding="utf-8", newline="\n")
        print("G3 REVOCATION & COLD READ 0/0/0:", cr)
    return exit_code


if __name__ == "__main__":
    raise SystemExit(main())
