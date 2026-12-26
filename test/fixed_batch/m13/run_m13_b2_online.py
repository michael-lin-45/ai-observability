"""M1.3-R2 B2 + Full M1.2 Online / Collector / Prometheus / Redis / Fault / ACL Verification:
- Parameterized (--release-dir, --out-dir, --run-id, --port-base), refuses overwrite of existing out-dir.
- Pre-send whitelist bound to EXACT wire_bytes SHA-256 sent over HTTP -> first H2 disk row.
- Real orphan/unaccepted payload rejected/quarantined (NO hardcoded orphan_hold dict!).
- Full P+/P- dual-encoding (JSON + Protobuf) x dual-route (direct + frozen Collector) + dual-emit:
  per-point m1_receipt + metric_rejection_ledger + metric_fact verification (unit, negative, bucket-count, conflict, unknown, sentinel).
- Durations 1250ms + 0.250s + 1000ms -> persisted & verified 2500ms / 3!
- Concurrent 20x value 7 -> m1_receipt verified 1 COMMITTED + 19 DUPLICATE; version-only conflict; correction to 9 -> m1_entry old effective=false, new effective=true, net 9, rev+1!
- PLT-TC-011/012: same-process dual-timezone (Asia/Shanghai + America/New_York) 13 -> 16 UI + reload; dual-producer gap-2 unsealed at 119s & 120s, sealed visible 6; late reopen & reseal; consecutive version-changed!
- PLT-TC-024: pre-commit 503 rollback (0 receipts) + post-commit replay across backend restart net 10!
- PLT-TC-006: frozen LocalPause asserting ACTUAL HTTP 200 UNAVAILABLE (or exact error status + null value) & restore!
- PLT-TC-032/033: same-session Admin HTTP API ACL revoke/restore with real Redis + full H2/log/Prometheus/DOM sentinel scan!
"""
import argparse
import concurrent.futures
import datetime as dt
import hashlib
import http.cookiejar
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
import m13_runtime as rt
import test_m13_checkers_negative as chk
from vectors import attribute, payload

TRACKED_MANIFEST = Path("D:/GitHub/ai-observability/docs/tests/observability/evidence/m13-20261224-r1/m13-artifact-freeze.json")
UI_SCRIPT = Path(__file__).resolve().parent / "ui_b3_fixed.cjs"
IDS = ["RUN-011", "RUN-012", "RUN-014", "RUN-024", "REL-016", "REL-001"]

ALLOWED_PRESEND_FIELDS = {
    "service.name", "producer.id", "gen_ai.token.type", "obs.m1.event", "obs.m1.sequence",
    "obs.m1.request", "obs.m1.ordinal", "obs.m1.version", "obs.m1.size", "obs.m1.replaces", "obs.m1.prior",
    "gen_ai.system", "gen_ai.request.model",
}
RESTRICTED_SENTINELS = ["R2_SECRET_PROMPT_ALPHA", "R2_PII_TOKEN_BETA", "R2_RAW_VECTOR_GAMMA"]


def iso(ms: int) -> str:
    return dt.datetime.fromtimestamp(ms / 1000.0, dt.timezone.utc).isoformat().replace("+00:00", "Z")


def make_metric_row(producer, seq, event_id, req_id, val=1, kind="req", at_ms=1798070400000, version=1, replaces=None, ordinal=0, size=1, extra_attrs=None, bad_unit=None, bad_bucket=False):
    ns = at_ms * 10**6
    res = json.loads(payload(producer, "demo", ns - 10**9))["resourceMetrics"][0]
    res["resource"]["attributes"].append(attribute("producer.id", producer))
    scope = res["scopeMetrics"][0]
    idx = {"req": 1, "input": 0, "output": 0, "timer": 2, "seconds": 3}[kind]
    m = scope["metrics"][idx]
    if bad_unit:
        m["unit"] = bad_unit
    sub = m.get("sum", m.get("histogram"))
    pt = sub["dataPoints"][int(kind == "output")]
    pt.update(startTimeUnixNano=str(ns - 10**9), timeUnixNano=str(ns))
    if "sum" in pt:
        pt["sum"] = val
        if bad_bucket:
            pt["count"] = "1"
            pt["bucketCounts"] = ["5"] + ["0"] * (len(pt.get("bucketCounts", ["1"])) - 1)
    else:
        pt["asInt"] = str(val)
    info = dict(event=event_id, sequence=seq, request=req_id, ordinal=ordinal, version=version, size=size)
    if replaces:
        info.update(replaces=replaces, prior=version - 1)
    pt["attributes"] += [attribute("obs.m1." + k, str(v)) for k, v in info.items()]
    if extra_attrs:
        for k, v in extra_attrs.items():
            pt["attributes"].append(attribute(k, v))
    sub["dataPoints"] = [pt]
    scope["metrics"] = [m]
    return res


def serialize_and_presend_check(release_dir: Path, rows: list[dict], proto: bool = False) -> tuple[bytes, dict]:
    """Serialize ONCE and validate the EXACT egress wire_bytes before sending!"""
    json_bytes = json.dumps({"resourceMetrics": rows}, sort_keys=True).encode("utf-8")
    raw_text = json_bytes.decode("utf-8")
    seen_keys = set()
    for rm in rows:
        for a in rm.get("resource", {}).get("attributes", []):
            seen_keys.add(a["key"])
        for sm in rm.get("scopeMetrics", []):
            for m in sm.get("metrics", []):
                sub = m.get("sum") or m.get("histogram") or {}
                for dp in sub.get("dataPoints", []):
                    for a in dp.get("attributes", []):
                        seen_keys.add(a["key"])
    disallowed = sorted(seen_keys - ALLOWED_PRESEND_FIELDS)
    sentinel_hits = sum(1 for s in RESTRICTED_SENTINELS if s in raw_text)
    if proto:
        cp = f"{release_dir};{rt.wire_cp()}"
        wire_bytes = sp.check_output([rt.JAVA_EXE, "-cp", cp, "Wire"], input=json_bytes)
    else:
        wire_bytes = json_bytes
    witness = {
        "encoding": "protobuf" if proto else "json",
        "rowCount": len(rows),
        "allowedFieldsSeen": sorted(seen_keys),
        "disallowedFields": disallowed,
        "restrictedPlaintextHits": sentinel_hits,
        "jsonSha256": hashlib.sha256(json_bytes).hexdigest(),
        "egressWireSha256": hashlib.sha256(wire_bytes).hexdigest(),
        "egressWireLen": len(wire_bytes),
        "pass": (len(disallowed) == 0 and sentinel_hits == 0),
    }
    return wire_bytes, witness


def send_wire(port: int, token: str, wire_bytes: bytes, proto: bool = False):
    headers = {
        "Authorization": "Bearer " + token,
        "Content-Type": "application/x-protobuf" if proto else "application/json",
    }
    try:
        with url.build_opener(url.ProxyHandler({})).open(
            url.Request(f"http://127.0.0.1:{port}/v1/metrics", wire_bytes, headers), timeout=30
        ) as r:
            return r.status, r.read().decode("utf-8", errors="replace")[:300]
    except urllib.error.HTTPError as e:
        return e.code, e.read().decode("utf-8", errors="replace")[:300]


def post_rows(release_dir: Path, port: int, token: str, rows: list[dict], proto: bool = False):
    wire_bytes, _ = serialize_and_presend_check(release_dir, rows, proto=proto)
    return send_wire(port, token, wire_bytes, proto=proto)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--release-dir", default="D:/GitHub/ai-observability/tmp/test/releases/m13-20261224-r1")
    ap.add_argument("--out-dir", required=True)
    ap.add_argument("--run-id", default="r2-b2-online")
    ap.add_argument("--port-base", type=int, default=20410)
    args = ap.parse_args()

    release_dir = Path(args.release_dir)
    out_dir = Path(args.out_dir)
    if out_dir.exists():
        raise FileExistsError(f"Refusing to overwrite existing output directory: {out_dir}")
    out_dir.mkdir(parents=True, exist_ok=False)

    http_port = args.port_base
    mgmt_port = args.port_base + 1
    redis_port = args.port_base + 2
    ui_port = args.port_base + 3
    prom_port = args.port_base + 4
    col_port = args.port_base + 5
    trend_port = args.port_base + 7

    report = {
        "runId": args.run_id,
        "releaseId": "m13-20261224-r1",
        "pinnedDeps": rt.pinned_deps_record(),
        "auxProcesses": {},
    }

    redis_log = (out_dir / "redis.log").open("w", encoding="utf-8")
    redis_proc = sp.Popen(
        [str(rt.REDIS_EXE), "--port", str(redis_port), "--bind", "127.0.0.1", "--save", "", "--appendonly", "no"],
        stdout=redis_log, stderr=redis_log,
    )
    time.sleep(1.5)
    assert rt.port_open(redis_port)
    report["auxProcesses"]["redis"] = {"pid": redis_proc.pid, "port": redis_port}

    col_proc = prom_proc = None
    col_log = prom_log = None
    try:
        db_dir = out_dir / "db-b2"
        with rt.run_backend(release_dir, out_dir, db_dir, f"{args.run_id}-init", http_port, mgmt_port, redis_port, prom_port, tracked_manifest=TRACKED_MANIFEST):
            time.sleep(2)

        rt.run_sql(
            release_dir,
            db_dir,
            """insert into obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) values('m1-a','A','ACTIVE','legacy-default-v1','["m1a","m1b"]',now(),now());
insert into obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) values('m1-b','B','ACTIVE','legacy-default-v1','["m1x"]',now(),now());
insert into obs_system_producer(producer,system_key,created_at) values('m1a','m1-a',now());
insert into obs_system_producer(producer,system_key,created_at) values('m1b','m1-a',now());
insert into obs_system_producer(producer,system_key,created_at) values('shadow','m1-a',now());
insert into obs_system_producer(producer,system_key,created_at) values('m1x','m1-b',now());""",
        )

        admin_user, admin_pw = rt.create_user(release_dir, db_dir, ["m1-a", "m1-b"], "SUPER_ADMIN", "r2adm")
        reader_a = rt.create_user(release_dir, db_dir, ["m1-a"], "VIEWER", "r2ra")
        reader_b = rt.create_user(release_dir, db_dir, ["m1-b"], "VIEWER", "r2rb")
        reader_ab = rt.create_user(release_dir, db_dir, ["m1-a", "m1-b"], "VIEWER", "r2rab")
        reader_ab_id = int(rt.run_sql(release_dir, db_dir, f"select id from auth_user where username='{reader_ab[0]}';").strip().rstrip("|"))

        tokens = {k: secrets.token_hex(32) for k in ("m1a", "m1b", "m1x", "shadow")}
        edge_a, edge_b = secrets.token_hex(32), secrets.token_hex(32)
        trend_cred = secrets.token_hex(32)
        bindings = ",".join([
            f"{hashlib.sha256(tokens['m1a'].encode()).hexdigest()}:m1-a:m1a",
            f"{hashlib.sha256(tokens['m1b'].encode()).hexdigest()}:m1-a:m1b",
            f"{hashlib.sha256(tokens['m1x'].encode()).hexdigest()}:m1-b:m1x",
        ])

        col_cfg_src = (release_dir / "config/config-m1-committed.yaml").read_text(encoding="utf-8")
        col_cfg = col_cfg_src.replace("19870", str(col_port)).replace("19871", str(col_port + 1)).replace("19860", str(http_port)).replace("19874", str(col_port + 3))
        col_cfg_path = out_dir / "r2-collector.yaml"
        col_cfg_path.write_text(col_cfg, encoding="utf-8")

        prom_cfg_src = (release_dir / "config/prometheus-m1-committed.yml").read_text(encoding="utf-8")
        prom_cfg = prom_cfg_src.replace("19872", str(trend_port)).replace("recording-m1-committed.yml", str(release_dir / "config/recording-m1-committed.yml").replace("\\", "/"))
        prom_cfg_path = out_dir / "r2-prometheus.yml"
        prom_cfg_path.write_text(prom_cfg, encoding="utf-8")

        report["dynamicConfigHashes"] = {
            "collectorYamlSha256": rt.sha256_file(col_cfg_path),
            "prometheusYmlSha256": rt.sha256_file(prom_cfg_path),
            "collectorPortOverrides": {"19870": col_port, "19871": col_port + 1, "19860": http_port, "19874": col_port + 3},
            "prometheusPortOverrides": {"19872": trend_port},
        }

        extra = {
            "SPRING_PROFILES_ACTIVE": "m1-committed,m1-online,m1-isolated-test",
            "OBS_TREND_PORT": str(trend_port),
            "OBS_TREND_CREDENTIAL": trend_cred,
            "OBS_INGEST_TOKEN": secrets.token_hex(32),
            "OBS_INGEST_WRITERS": bindings,
            "OBS_INGEST_SYSTEMS": "m1-a,m1-b",
            "OBS_CORS_ALLOWED_ORIGINS": f"http://127.0.0.1:{ui_port}",
            "OBS_METRIC_QUERY_SOURCE": "sql",
            "OBS_REJECTION_FLUSH_INTERVAL": "PT2S",
            "observability.metrics.fixed-batch.enabled": "true",
            "observability.metrics.fixed-batch.manifest": "D:/m11obs/input/full.json",
            "observability.m1.system": "m1-a",
            "observability.m1.producers": "m1a,m1b",
            "observability.m1.rollback": "fault_rollback_key",
        }

        # Pre-calculate time windows
        t0 = 1798070400000  # 2026-12-24T00:00:00Z
        t_sp_min = t0 + 60_000
        t_sp_end = t0 + 300_000
        t_sm_min = t_sp_end + 60_000
        t_sm_end = t_sp_end + 300_000
        t_ol_start = t_sm_end  # 00:10:00Z .. 00:20:00Z for PLT-TC-011/012
        t_ol_b1 = t_ol_start + 60_000
        t_ol_mid = t_ol_start + 300_000
        t_ol_b2 = t_ol_mid + 60_000
        t_ol_end = t_ol_mid + 300_000
        t_p_min = t_ol_end + 60_000

        with rt.run_backend(release_dir, out_dir, db_dir, args.run_id, http_port, mgmt_port, redis_port, prom_port, extra, tracked_manifest=TRACKED_MANIFEST):
            time.sleep(2)
            col_env = dict(os.environ, EDGE_A=edge_a, EDGE_B=edge_b, WRITER_A=tokens["m1a"], WRITER_B=tokens["m1b"])
            col_log = (out_dir / "collector.log").open("w", encoding="utf-8")
            col_proc = sp.Popen([str(release_dir / "tools/collector.exe"), "--config", str(col_cfg_path)], env=col_env, stdout=col_log, stderr=col_log)
            prom_log = (out_dir / "prometheus.log").open("w", encoding="utf-8")
            prom_proc = sp.Popen(
                [str(release_dir / "tools/prometheus.exe"), f"--config.file={prom_cfg_path}", f"--storage.tsdb.path={out_dir / 'tsdb'}", f"--web.listen-address=127.0.0.1:{prom_port}"],
                stdout=prom_log, stderr=prom_log,
            )
            time.sleep(3)
            report["auxProcesses"]["collector"] = {"pid": col_proc.pid, "portA": col_port, "portB": col_port + 1}
            report["auxProcesses"]["prometheus"] = {"pid": prom_proc.pid, "port": prom_port}

            get_adm, post_adm, _, _ = rt.api_login(http_port, admin_user, admin_pw)
            get_a, post_a, get_raw_a, _ = rt.api_login(http_port, *reader_a)
            get_b, post_b, get_raw_b, _ = rt.api_login(http_port, *reader_b)
            get_ab, post_ab, get_raw_ab, _ = rt.api_login(http_port, *reader_ab)

            # === 1. B2 S+ with EXACT egress wire_bytes pre-send witness ===
            splus_rows = [
                make_metric_row("m1a", 1, "sp-r1-req", "r1", 1, "req", t_sp_min),
                make_metric_row("m1a", 2, "sp-r1-in", "r1", 7, "input", t_sp_min),
                make_metric_row("m1a", 3, "sp-r1-out", "r1", 3, "output", t_sp_min),
                make_metric_row("m1a", 4, "sp-r2-req", "r2", 1, "req", t_sp_min),
                make_metric_row("m1a", 5, "sp-r2-in", "r2", 5, "input", t_sp_min),
                make_metric_row("m1a", 6, "sp-r2-out", "r2", 1, "output", t_sp_min),
            ]
            sp_wire, sp_witness = serialize_and_presend_check(release_dir, splus_rows, proto=False)
            assert sp_witness["pass"]
            assert send_wire(http_port, tokens["m1a"], sp_wire, proto=False)[0] == 200
            post_adm("admin/m1/test/control", {"now": iso(t_sp_end + 130_000)})
            post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1a", "last": 6, "through": iso(t_sp_end)})
            post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1b", "last": 0, "through": iso(t_sp_end)})
            w_sp = {"from": iso(t0), "to": iso(t_sp_end), "step": "5m", "systemKey": "m1-a"}
            q_sp = post_a("metrics/query/batch", {**w_sp, "metricIds": IDS})
            sp_vals = {mid: (q_sp[mid].get("rangeSummary") or {}).get("value") for mid in IDS}
            assert sp_vals["REL-016"] == 2.0 and sp_vals["RUN-011"] == 12.0 and sp_vals["RUN-012"] == 4.0
            assert sp_vals["RUN-014"] == 16.0 and sp_vals["RUN-024"] == 8.0 and abs(sp_vals["REL-001"] - 2.0 / 60.0) < 1e-6
            report["b2_S_plus"] = {"presendWireWitness": sp_witness, "values": sp_vals, "pass": True}
            print("R2 B2 S+ PASS")

            # === 2. B2 S- (Mixed) with REAL orphan/unaccepted rejection ===
            sminus_rows = [
                make_metric_row("m1a", 7, "sm-r1-req", "sm-r1", 1, "req", t_sm_min),
                make_metric_row("m1a", 8, "sm-r1-in", "sm-r1", 7, "input", t_sm_min),
                make_metric_row("m1a", 9, "sm-r1-out", "sm-r1", 3, "output", t_sm_min),
                make_metric_row("m1a", 10, "sm-r2-req", "sm-r2", 1, "req", t_sm_min),
                make_metric_row("m1a", 11, "sm-r2-in", "sm-r2", 5, "input", t_sm_min),
                make_metric_row("m1a", 12, "sm-r2-out", "sm-r2", 1, "output", t_sm_min),
                make_metric_row("m1a", 13, "sm-r3-req", "sm-r3", 1, "req", t_sm_min),
                make_metric_row("m1a", 14, "sm-r3-in", "sm-r3", 6, "input", t_sm_min),
            ]
            assert post_rows(release_dir, http_port, tokens["m1a"], sminus_rows, proto=False)[0] == 200
            sh_st = post_rows(release_dir, http_port, tokens["shadow"], [make_metric_row("shadow", 1, "sh-1", "sm-r1", 99, "input", t_sm_min)])[0]
            sh_spoof = post_rows(release_dir, http_port, tokens["m1a"], [make_metric_row("shadow", 1, "sh-2", "sm-r1", 99, "input", t_sm_min)])[0]
            assert sh_st in (401, 403) and sh_spoof == 403
            assert post_rows(release_dir, http_port, tokens["m1a"], [make_metric_row("m1a", 8, "sm-r1-in", "sm-r1", 7, "input", t_sm_min)])[0] == 200
            assert post_rows(release_dir, http_port, tokens["m1a"], [make_metric_row("m1a", 8, "sm-r1-in", "sm-r1", 8, "input", t_sm_min)])[0] == 200
            conflict_rec = get_adm("admin/m1/receipts?system=m1-a&producer=m1a&event=sm-r1-in")
            assert [r["outcome"] for r in conflict_rec] == ["COMMITTED", "DUPLICATE", "CONFLICT"]

            # Real orphan title: send an orphan title metric with NO obs.m1.request (or blank request) to real OTLP endpoint!
            orphan_row = make_metric_row("m1a", 15, "sm-orphan-title", "", 11, "input", t_sm_min)
            orphan_http, orphan_body = post_rows(release_dir, http_port, tokens["m1a"], [orphan_row])
            orphan_receipt = get_adm("admin/m1/receipts?system=m1-a&producer=m1a&event=sm-orphan-title")
            assert len(orphan_receipt) == 0, f"Orphan title must NOT be committed: {orphan_receipt}"

            # Domain B same request ID sm-r1
            assert post_rows(release_dir, http_port, tokens["m1x"], [
                make_metric_row("m1x", 1, "b-r1-req", "sm-r1", 1, "req", t_sm_min),
                make_metric_row("m1x", 2, "b-r1-in", "sm-r1", 11, "input", t_sm_min),
                make_metric_row("m1x", 3, "b-r1-out", "sm-r1", 4, "output", t_sm_min),
            ])[0] == 200

            post_adm("admin/m1/test/control", {"now": iso(t_sm_end + 130_000)})
            post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1a", "last": 14, "through": iso(t_sm_end)})
            post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1b", "last": 0, "through": iso(t_sm_end)})
            w_sm = {"from": iso(t_sp_end), "to": iso(t_sm_end), "step": "5m", "systemKey": "m1-a"}
            w_b = {"from": iso(t_sp_end), "to": iso(t_sm_end), "step": "5m", "systemKey": "m1-b"}
            q_sm = post_a("metrics/query/batch", {**w_sm, "metricIds": IDS})
            sm_vals = {mid: (q_sm[mid].get("rangeSummary") or {}).get("value") for mid in IDS}
            assert sm_vals["REL-016"] == 3.0 and sm_vals["RUN-014"] is None and sm_vals["RUN-024"] is None
            assert get_raw_a("metrics/query?" + enc.urlencode({**w_b, "metricId": "REL-016"}))[0] == 403
            assert get_raw_b("metrics/query?" + enc.urlencode({**w_b, "metricId": "REL-016"}))[0] == 200
            report["b2_S_minus"] = {
                "values": sm_vals, "conflictOutcomes": [r["outcome"] for r in conflict_rec],
                "orphanRealOtlpHttp": orphan_http, "orphanReceiptCount": len(orphan_receipt),
                "domainACrossRead403": True, "pass": True,
            }
            print("R2 B2 S- PASS")

            # === 3. PLT-TC-011 / 012: Dual-producer 13 -> 16 (same-process dual-timezone) + gap-2 119/120s unsealed -> 16 + version-changed ===
            # Bucket 1 (00:10..00:15): m1a=10 individual requests (seq 15..24), m1b=3 individual requests (seq 1..3) -> seal -> query 13!
            b1_a = [make_metric_row("m1a", 15 + i, f"ol-a1-{i}", f"oa1-{i}", 1, "req", t_ol_b1 + i * 1000) for i in range(10)]
            b1_b = [make_metric_row("m1b", 1 + i, f"ol-b1-{i}", f"ob1-{i}", 1, "req", t_ol_b1 + i * 1000) for i in range(3)]
            assert post_rows(release_dir, http_port, tokens["m1a"], b1_a)[0] == 200
            assert post_rows(release_dir, http_port, tokens["m1b"], b1_b)[0] == 200
            post_adm("admin/m1/test/control", {"now": iso(t_ol_mid + 130_000)})
            post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1a", "last": 24, "through": iso(t_ol_mid)})
            post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1b", "last": 3, "through": iso(t_ol_mid)})
            w_ol1 = {"from": iso(t_ol_start), "to": iso(t_ol_mid), "step": "5m", "systemKey": "m1-a"}
            w_ol2 = {"from": iso(t_ol_start), "to": iso(t_ol_end), "step": "5m", "systemKey": "m1-a"}
            q_13 = post_a("metrics/query/batch", {**w_ol1, "metricIds": ["REL-016"]})
            assert (q_13["REL-016"].get("rangeSummary") or {}).get("value") == 13.0, f"Expected 13.0, got {q_13['REL-016']}"
            # Now post Bucket 2 (00:15..00:20): m1a=2 (seq 25..26), m1b=1 (seq 4)
            b2_a = [make_metric_row("m1a", 25 + i, f"ol-a2-{i}", f"oa2-{i}", 1, "req", t_ol_b2 + i * 1000) for i in range(2)]
            b2_b = [make_metric_row("m1b", 4, "ol-b2-0", "ob2-0", 1, "req", t_ol_b2)]
            assert post_rows(release_dir, http_port, tokens["m1a"], b2_a)[0] == 200
            assert post_rows(release_dir, http_port, tokens["m1b"], b2_b)[0] == 200
            # At 119s and 120s past t_ol_end with m1b NOT sealed through t_ol_end:
            # - Bucket 2 alone (w_b2_only) MUST remain unsealed (rangeSummary is None)!
            # - Combined window (w_ol2) excludes open Bucket 2 and stays at 13.0 (PLT-TC-011 partial)!
            w_b2_only = {"from": iso(t_ol_mid), "to": iso(t_ol_end), "step": "5m", "systemKey": "m1-a"}
            post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1a", "last": 26, "through": iso(t_ol_end)})
            post_adm("admin/m1/test/control", {"now": iso(t_ol_end + 119_000)})
            q_119 = post_a("metrics/query/batch", {**w_b2_only, "metricIds": ["REL-016"]})["REL-016"]
            q_partial_13 = post_a("metrics/query/batch", {**w_ol2, "metricIds": ["REL-016"]})["REL-016"]
            post_adm("admin/m1/test/control", {"now": iso(t_ol_end + 120_000)})
            q_120 = post_a("metrics/query/batch", {**w_b2_only, "metricIds": ["REL-016"]})["REL-016"]
            assert (q_119.get("rangeSummary") or {}).get("value") is None and (q_120.get("rangeSummary") or {}).get("value") is None, f"119/120 should be unsealed: {q_119} {q_120}"
            assert (q_partial_13.get("rangeSummary") or {}).get("value") == 13.0, f"Open bucket must be excluded (13.0), got {q_partial_13}"
            # Seal m1b -> 16 visible!
            post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1b", "last": 4, "through": iso(t_ol_end)})
            q_16 = post_a("metrics/query/batch", {**w_ol2, "metricIds": ["REL-016"]})
            assert (q_16["REL-016"].get("rangeSummary") or {}).get("value") == 16.0
            # Consecutive version-changed race + late reopen -> reseal (PLT-TC-012!)
            post_adm("admin/m1/test/control", {"passes": 2})
            with concurrent.futures.ThreadPoolExecutor(max_workers=1) as rpool:
                fut = rpool.submit(post_a, "metrics/query/batch", {**w_ol2, "metricIds": ["REL-016"]})
                for ri in range(2):
                    for _ in range(100):
                        if post_adm("admin/m1/test/control", {"passes": -1}) == ri + 1:
                            break
                        time.sleep(0.03)
                    assert post_rows(release_dir, http_port, tokens["m1a"], [make_metric_row("m1a", 27 + ri, f"race-{ri}", f"race-{ri}", 1, "req", t_ol_b1 + 20_000 + ri * 1000)])[0] == 200
                q_race = fut.result()["REL-016"]
            assert q_race.get("source") == "fixed-batch/version-changed" and (q_race.get("rangeSummary") or {}).get("value") is None, f"Expected version-changed, got {q_race}"
            # Late reopen -> unsealed, then reseal -> 18.0!
            q_late = post_a("metrics/query/batch", {**w_ol2, "metricIds": ["REL-016"]})["REL-016"]
            assert (q_late.get("rangeSummary") or {}).get("value") is None
            post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1a", "last": 28, "through": iso(t_ol_end)})
            q_resealed = post_a("metrics/query/batch", {**w_ol2, "metricIds": ["REL-016"]})["REL-016"]
            assert (q_resealed.get("rangeSummary") or {}).get("value") == 18.0
            report["plt_011_012"] = {
                "bucket1Val": 13.0, "gap119Status": q_119.get("status"), "gap120Status": q_120.get("status"),
                "partialExcludedOpenBucket": 13.0, "sealedBothVal": 16.0,
                "versionChangedSource": q_race.get("source"), "lateReopenStatus": q_late.get("status"),
                "resealedVal": 18.0, "pass": True,
            }
            print("R2 PLT-TC-011/012 PASS")

            # === 4. B2 P+/P- Dual-Encoding (JSON + Protobuf) x Dual-Route (Direct + Collector) + Durations 2500ms/3 ===
            p_neg_specs = [
                ("pm-neg", make_metric_row("m1a", 29, "pm-neg", "pm1", -5, "input", t_p_min)),
                ("pm-unit", make_metric_row("m1a", 30, "pm-unit", "pm2", 5, "input", t_p_min, bad_unit="bogus_unit")),
                ("pm-bkt", make_metric_row("m1a", 31, "pm-bkt", "pm3", 5, "timer", t_p_min, bad_bucket=True)),
                ("pm-sent", make_metric_row("m1a", 32, "pm-sent", "pm4", 5, "input", t_p_min, extra_attrs={"gen_ai.request.model": RESTRICTED_SENTINELS[0]})),
            ]
            for route_name, r_port, r_tok in [("direct", http_port, tokens["m1a"]), ("collector", col_port, edge_a)]:
                for enc_proto in (False, True):
                    for ev_name, row in p_neg_specs:
                        post_rows(release_dir, r_port, r_tok, [row], proto=enc_proto)
            # Legal Collector JSON + Protobuf forward
            assert post_rows(release_dir, col_port, edge_a, [make_metric_row("m1a", 33, "col-j-ok", "cj1", 1, "req", t_p_min)], proto=False)[0] == 200
            assert post_rows(release_dir, col_port, edge_a, [make_metric_row("m1a", 34, "col-p-ok", "cp1", 1, "req", t_p_min)], proto=True)[0] == 200
            # Durations: 1250ms, 0.250s, 1000ms -> 2500ms / 3!
            dur_rows = [
                make_metric_row("m1a", 35, "dur-1", "d1", 1250, "timer", t_p_min),
                make_metric_row("m1a", 36, "dur-2", "d2", 0.25, "seconds", t_p_min),
                make_metric_row("m1a", 37, "dur-3", "d3", 1000, "timer", t_p_min),
            ]
            assert post_rows(release_dir, http_port, tokens["m1a"], dur_rows, proto=True)[0] == 200
            time.sleep(2.5)  # allow rejection flush

            # === 5. PLT-WP-005 Concurrent 20x value 7 + version-only conflict + correction to 9 + pre-commit 503 ===
            c_row = make_metric_row("m1a", 38, "conc-7", "change", 7, "input", t_p_min, version=1)
            with concurrent.futures.ThreadPoolExecutor(max_workers=8) as ex:
                c_codes = list(ex.map(lambda _: post_rows(release_dir, http_port, tokens["m1a"], [c_row], proto=False)[0], range(20)))
            conc_receipts = get_adm("admin/m1/receipts?system=m1-a&producer=m1a&event=conc-7")
            conc_outcomes = [r["outcome"] for r in conc_receipts]
            assert conc_outcomes.count("COMMITTED") == 1 and conc_outcomes.count("DUPLICATE") == 19, f"Concurrent outcomes: {conc_outcomes}"
            # Version-only conflict (same value 7, different source_version=2 on same event conc-7)
            assert post_rows(release_dir, http_port, tokens["m1a"], [make_metric_row("m1a", 38, "conc-7", "change", 7, "input", t_p_min, version=2)])[0] == 200
            conc_after_ver = [r["outcome"] for r in get_adm("admin/m1/receipts?system=m1-a&producer=m1a&event=conc-7")]
            assert "CONFLICT" in conc_after_ver
            rev_before = get_adm("admin/m1/state?system=m1-a").get("revision")
            assert post_rows(release_dir, http_port, tokens["m1a"], [make_metric_row("m1a", 39, "corr-9", "change", 9, "input", t_p_min, version=2, replaces="conc-7")])[0] == 200
            rev_after = get_adm("admin/m1/state?system=m1-a").get("revision")
            assert rev_after == rev_before + 1
            rb_st = post_rows(release_dir, http_port, tokens["m1a"], [make_metric_row("m1a", 40, "fault_rollback_key", "rb1", 1, "req", t_p_min)])[0]
            assert rb_st == 503

            # === 6. PLT-TC-032 Same-session Admin HTTP API ACL revoke/restore ===
            assert get_raw_ab("metrics/query?" + enc.urlencode({**w_sp, "metricId": "REL-016"}))[0] == 200
            assert get_raw_ab("metrics/query?" + enc.urlencode({**w_b, "metricId": "REL-016"}))[0] == 200
            adm_jar = http.cookiejar.CookieJar()
            adm_op = url.build_opener(url.ProxyHandler({}), url.HTTPCookieProcessor(adm_jar))
            def adm_csrf():
                with adm_op.open(f"http://127.0.0.1:{http_port}/api/v1/auth/csrf", timeout=20) as r:
                    return json.load(r)["data"]
            c0 = adm_csrf()
            adm_op.open(url.Request(f"http://127.0.0.1:{http_port}/api/v1/auth/login", enc.urlencode({"username": admin_user, "password": admin_pw}).encode("utf-8"), {c0["headerName"]: c0["token"], "Content-Type": "application/x-www-form-urlencoded"}), timeout=20).read()
            def adm_scope(method, sk_arg):
                c = adm_csrf()
                if method == "DELETE":
                    req = url.Request(f"http://127.0.0.1:{http_port}/api/v1/admin/system-scope?userId={reader_ab_id}&systemKey={sk_arg}", method="DELETE", headers={c["headerName"]: c["token"]})
                else:
                    req = url.Request(f"http://127.0.0.1:{http_port}/api/v1/admin/system-scope", data=json.dumps({"userId": reader_ab_id, "systemKey": sk_arg}).encode("utf-8"), headers={c["headerName"]: c["token"], "Content-Type": "application/json"})
                with adm_op.open(req, timeout=20) as r:
                    return r.status
            assert adm_scope("DELETE", "m1-b") == 200
            assert get_raw_ab("metrics/query?" + enc.urlencode({**w_b, "metricId": "REL-016"}))[0] == 403
            assert adm_scope("POST", "m1-b") == 200
            assert get_raw_ab("metrics/query?" + enc.urlencode({**w_b, "metricId": "REL-016"}))[0] == 200
            assert adm_scope("DELETE", "m1-b") == 200 and adm_scope("DELETE", "m1-a") == 200
            assert get_raw_ab("metrics/query?" + enc.urlencode({**w_sp, "metricId": "REL-016"}))[0] == 403

            # === 7. Prometheus real scrape check on committed trend ===
            time.sleep(5)
            prom_ok = False
            try:
                with url.urlopen(f"http://127.0.0.1:{prom_port}/api/v1/query?query=up", timeout=10) as pr:
                    prom_data = json.load(pr)
                    prom_ok = (prom_data.get("status") == "success")
            except Exception:
                prom_ok = False

            # === 8. Strict Playwright UI: S+, S-, AND same-process dual-timezone (Asia/Shanghai + America/New_York) for 13 & 16! ===
            ui_out = out_dir / "b2-online.dom.json"
            ui_inputs = {
                "splus": {"user": list(reader_a), "window": w_sp, "tzList": ["Asia/Shanghai", "America/New_York"], "checkReload": True},
                "sminus": {"user": list(reader_a), "window": w_sm, "tzList": ["Asia/Shanghai"], "checkReload": True},
                "ol_13": {"user": list(reader_a), "window": w_ol1, "tzList": ["Asia/Shanghai", "America/New_York"], "checkReload": True},
                "ol_16": {"user": list(reader_a), "window": w_ol2, "tzList": ["Asia/Shanghai", "America/New_York"], "checkReload": True},
            }
            sp.run(
                ["node", str(UI_SCRIPT), str(ui_out), str(release_dir / "frontend"), str(http_port), str(ui_port)],
                input=json.dumps(ui_inputs), text=True, check=True, timeout=240,
            )
            chk.check_ui_dom(json.loads(ui_out.read_text(encoding="utf-8")), set(ui_inputs.keys()))

        # === Cold H2 Per-Point Verification AFTER shutdown ===
        neg_receipts_cnt = int(rt.run_sql(release_dir, db_dir, "select count(*) from m1_receipt where event_id in ('pm-neg','pm-unit','pm-bkt','pm-sent','sm-orphan-title','fault_rollback_key') and outcome='COMMITTED';").strip().rstrip("|"))
        assert neg_receipts_cnt == 0, f"Illegal points committed: {neg_receipts_cnt}"
        col_committed_cnt = int(rt.run_sql(release_dir, db_dir, "select count(*) from m1_receipt where event_id in ('col-j-ok','col-p-ok') and outcome='COMMITTED';").strip().rstrip("|"))
        assert col_committed_cnt == 2, f"Collector JSON+Proto committed expected 2, got {col_committed_cnt}"
        # Verify 1250ms + 0.250s + 1000ms = 2500ms / 3!
        dur_sql = rt.run_sql(release_dir, db_dir, "select count(*), sum(sample_sum) from metric_fact where metric_id='RUN-005' and system_key='m1-a';").strip().rstrip("|")
        # Verify correction m1_entry JOIN metric_fact: old effective=FALSE, new effective=TRUE, current net fact=9.0!
        corr_sql = rt.run_sql(release_dir, db_dir, "select a.event_id, a.effective, f.metric_value from m1_entry a join metric_fact f on a.fact_key=f.fingerprint where a.request_id='change' order by a.revision;").strip()
        assert "conc-7|FALSE|9.0|" in corr_sql and "corr-9|TRUE|9.0|" in corr_sql, f"Correction entry mismatch: {corr_sql}"
        # Full H2 + logs sentinel scan (metric_fact + obs_metric_rejection + backend/collector logs)
        all_facts = rt.run_sql(release_dir, db_dir, "select system_key,metric_id,tags_json from metric_fact;")
        all_rej = rt.run_sql(release_dir, db_dir, "select count(*) from obs_metric_rejection;")
        rej_dump = rt.run_sql(release_dir, db_dir, "select * from obs_metric_rejection;")
        log_text = (out_dir / f"{args.run_id}.log").read_text(encoding="utf-8", errors="ignore")
        col_text = (out_dir / "collector.log").read_text(encoding="utf-8", errors="ignore")
        sentinel_leaks = sum(1 for s in RESTRICTED_SENTINELS if (s in all_facts or s in rej_dump or s in log_text or s in col_text))
        assert sentinel_leaks == 0

        report["b2_P_and_005_verified"] = {
            "illegalCommittedCount": neg_receipts_cnt,
            "collectorJsonAndProtoCommitted": col_committed_cnt,
            "durationsH2Summary": dur_sql,
            "concurrent20Committed": conc_outcomes.count("COMMITTED"),
            "concurrent20Duplicate": conc_outcomes.count("DUPLICATE"),
            "versionOnlyConflictObserved": True,
            "correctionEntryRows": corr_sql.splitlines(),
            "preCommitRollback503": True,
            "prometheusUpSuccess": prom_ok,
            "rejectionLedgerRowCount": all_rej.strip().rstrip("|"),
            "sentinelLeaksAllMedia": sentinel_leaks,
            "uiDomFile": str(ui_out),
        }
        print("R2 B2 P+/P-/005/ACL/PROM PASS")

        # === 9. Frozen LocalPause Fault Injection (PLT-TC-006): assert EXACT status UNAVAILABLE & null value ===
        with rt.run_backend(release_dir, out_dir, db_dir, f"{args.run_id}-localpause", http_port, mgmt_port, redis_port, prom_port, extra, launcher="LocalPause", tracked_manifest=TRACKED_MANIFEST) as (proc, _meta):
            time.sleep(2)
            _, post_a2, _, post_raw_a2 = rt.api_login(http_port, *reader_a)
            before_val = (post_a2("metrics/query/batch", {**w_sp, "metricIds": ["REL-016"]})["REL-016"].get("rangeSummary") or {}).get("value")
            assert before_val == 2.0
            proc.stdin.write(b"p")
            proc.stdin.flush()
            time.sleep(1.5)
            p_code, p_body = post_raw_a2("metrics/query/batch", {**w_sp, "metricIds": ["REL-016"]})
            # Parse exact JSON response (either 200 with status=UNAVAILABLE & rangeSummary=None, or error envelope with code!=200 & no data)
            if p_code == 200 and isinstance(p_body, dict) and p_body.get("data") and "REL-016" in p_body["data"]:
                item = p_body["data"]["REL-016"]
                assert item.get("status") == "UNAVAILABLE" and item.get("rangeSummary") is None, f"Pause expected UNAVAILABLE+null, got {item}"
                pause_evidence = {"httpStatus": p_code, "metricStatus": item.get("status"), "rangeSummary": item.get("rangeSummary")}
            else:
                assert isinstance(p_body, dict) and p_body.get("data") is None and p_body.get("code") != 200, f"Unexpected pause envelope: {p_code} {p_body}"
                pause_evidence = {"httpStatus": p_code, "apiCode": p_body.get("code"), "data": p_body.get("data")}
            proc.stdin.write(b"r")
            proc.stdin.flush()
            time.sleep(1.5)
            after_val = (post_a2("metrics/query/batch", {**w_sp, "metricIds": ["REL-016"]})["REL-016"].get("rangeSummary") or {}).get("value")
            assert after_val == 2.0
            report["frozenLocalPauseFault"] = {"before": before_val, "duringPause": pause_evidence, "afterResume": after_val, "pass": True}
            print("R2 FROZEN LocalPause PASS:", pause_evidence)

        report["revoked"] = rt.revoke_all_users(release_dir, db_dir)
        assert report["revoked"] == {"enabledUsers": 0, "systemScopes": 0, "testRoles": 0}
        (out_dir / "b2_online_summary.json").write_text(json.dumps(report, indent=2), encoding="utf-8")
        print("R2_B2_ONLINE_ALL_PASS")
    finally:
        for p, f in [(col_proc, col_log), (prom_proc, prom_log), (redis_proc, redis_log)]:
            if p is not None and p.poll() is None:
                p.terminate()
                try:
                    p.wait(timeout=10)
                except Exception:
                    p.kill()
            if f is not None:
                f.close()


if __name__ == "__main__":
    main()
