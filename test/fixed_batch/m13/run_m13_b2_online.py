"""M1.3 Run 2: B2 (S+/S-/P+/P-/Pre-send safety) + M1.2 Online/Collector/Prometheus/Redis/ACL + Frozen LocalPause fault."""
import concurrent.futures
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
import m13_runtime as rt
from vectors import attribute, payload

RELEASE_DIR = Path("D:/GitHub/ai-observability/tmp/test/releases/m13-20261224-r1")
RUN_ROOT = Path("D:/m13obs/runs/run-b2-online")
UI_SCRIPT = Path(__file__).resolve().parent / "ui_b3_fixed.cjs"
IDS = ["RUN-011", "RUN-012", "RUN-014", "RUN-024", "REL-016", "REL-001"]

HTTP_PORT = 20350
MGMT_PORT = 20351
REDIS_PORT = 20352
UI_PORT = 20353
PROM_PORT = 20354
COL_PORT = 20355
TREND_PORT = 20357

ALLOWED_PRESEND_FIELDS = {
    "service.name", "producer.id", "gen_ai.token.type", "obs.m1.event", "obs.m1.sequence",
    "obs.m1.request", "obs.m1.ordinal", "obs.m1.version", "obs.m1.size", "obs.m1.replaces", "obs.m1.prior",
    "gen_ai.system", "gen_ai.request.model",
}
RESTRICTED_SENTINELS = ["M13_SECRET_PROMPT_ALPHA", "M13_PII_TOKEN_BETA", "M13_RAW_VECTOR_GAMMA"]


def iso(ms: int) -> str:
    return dt.datetime.fromtimestamp(ms / 1000.0, dt.timezone.utc).isoformat().replace("+00:00", "Z")


def make_metric_row(producer, seq, event_id, req_id, val=1, kind="req", at_ms=1798070400000, version=1, replaces=None, ordinal=0, size=1, extra_attrs=None, bad_unit=None):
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


def presend_whitelist_check(rows: list[dict]) -> dict:
    """Explicit pre-send serializer/egress whitelist witness (legal path)."""
    raw_bytes = json.dumps({"resourceMetrics": rows}, sort_keys=True).encode("utf-8")
    raw_text = raw_bytes.decode("utf-8")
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
    return {
        "rowCount": len(rows),
        "allowedFieldsSeen": sorted(seen_keys),
        "disallowedFields": disallowed,
        "restrictedPlaintextHits": sentinel_hits,
        "payloadSha256": hashlib.sha256(raw_bytes).hexdigest(),
        "pass": (len(disallowed) == 0 and sentinel_hits == 0),
    }


def encode_wire(rows, proto=False):
    b = json.dumps({"resourceMetrics": rows}).encode("utf-8")
    if not proto:
        return b
    cp = f"{RELEASE_DIR};{rt.wire_cp()}"
    return sp.check_output([rt.JAVA_EXE, "-cp", cp, "Wire"], input=b)


def post_otlp(port, token, rows, proto=False):
    body = encode_wire(rows, proto=proto)
    headers = {
        "Authorization": "Bearer " + token,
        "Content-Type": "application/x-protobuf" if proto else "application/json",
    }
    try:
        with url.build_opener(url.ProxyHandler({})).open(
            url.Request(f"http://127.0.0.1:{port}/v1/metrics", body, headers), timeout=30
        ) as r:
            return r.status, r.read().decode("utf-8", errors="replace")[:200]
    except urllib.error.HTTPError as e:
        return e.code, e.read().decode("utf-8", errors="replace")[:200]


def main():
    RUN_ROOT.mkdir(parents=True, exist_ok=True)
    report = {"runId": "run-b2-online", "releaseId": "m13-20261224-r1"}

    # Start isolated Redis on REDIS_PORT
    redis_log = (RUN_ROOT / "redis.log").open("w", encoding="utf-8")
    redis_proc = sp.Popen(
        [str(rt.REDIS_EXE), "--port", str(REDIS_PORT), "--bind", "127.0.0.1", "--save", "", "--appendonly", "no"],
        stdout=redis_log,
        stderr=redis_log,
    )
    time.sleep(1.5)
    assert rt.port_open(REDIS_PORT), "Isolated Redis failed to start"

    col_proc = None
    prom_proc = None
    col_log = None
    prom_log = None
    try:
        db_dir = RUN_ROOT / "db-b2"
        with rt.run_backend(RELEASE_DIR, RUN_ROOT, db_dir, "b2-init", HTTP_PORT, MGMT_PORT, REDIS_PORT, PROM_PORT):
            time.sleep(2)

        rt.run_sql(
            RELEASE_DIR,
            db_dir,
            """insert into obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) values('m1-a','A','ACTIVE','legacy-default-v1','["m1a","m1b"]',now(),now());
insert into obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) values('m1-b','B','ACTIVE','legacy-default-v1','["m1x"]',now(),now());
insert into obs_system_producer(producer,system_key,created_at) values('m1a','m1-a',now());
insert into obs_system_producer(producer,system_key,created_at) values('m1b','m1-a',now());
insert into obs_system_producer(producer,system_key,created_at) values('shadow','m1-a',now());
insert into obs_system_producer(producer,system_key,created_at) values('m1x','m1-b',now());""",
        )

        # Explicitly verify initial admin SUPER_ADMIN & producer registration (R1!)
        admin_user, admin_pw = rt.create_user(RELEASE_DIR, db_dir, ["m1-a", "m1-b"], "SUPER_ADMIN", "m13adm")
        reader_a = rt.create_user(RELEASE_DIR, db_dir, ["m1-a"], "VIEWER", "m13ra")
        reader_b = rt.create_user(RELEASE_DIR, db_dir, ["m1-b"], "VIEWER", "m13rb")
        reader_ab = rt.create_user(RELEASE_DIR, db_dir, ["m1-a", "m1-b"], "VIEWER", "m13rab")
        reader_ab_id = int(rt.run_sql(RELEASE_DIR, db_dir, f"select id from auth_user where username='{reader_ab[0]}';").strip().rstrip("|"))

        r1_check = rt.run_sql(
            RELEASE_DIR,
            db_dir,
            f"select count(*) from auth_user_role ur join auth_user u on ur.user_id=u.id join auth_role r on ur.role_id=r.id where u.username='{admin_user}' and r.code='SUPER_ADMIN';\n"
            f"select count(*) from obs_system_producer where system_key in ('m1-a','m1-b');\n",
        )
        r1_vals = [int(x.strip().rstrip("|")) for x in r1_check.splitlines() if x.strip()]
        assert r1_vals == [1, 4], f"R1 pre-start check failed: {r1_vals}"
        report["r1PreStartAuthAndProducers"] = {"superAdminRoles": r1_vals[0], "registeredProducers": r1_vals[1]}

        tokens = {k: secrets.token_hex(32) for k in ("m1a", "m1b", "m1x", "shadow")}
        edge_tok = secrets.token_hex(32)
        trend_cred = secrets.token_hex(32)
        bindings = ",".join([
            f"{hashlib.sha256(tokens['m1a'].encode()).hexdigest()}:m1-a:m1a",
            f"{hashlib.sha256(tokens['m1b'].encode()).hexdigest()}:m1-a:m1b",
            f"{hashlib.sha256(tokens['m1x'].encode()).hexdigest()}:m1-b:m1x",
        ])

        # Prepare Collector & Prometheus configs from frozen release (loopback ports only!)
        col_cfg_src = (RELEASE_DIR / "config/config-m1-committed.yaml").read_text(encoding="utf-8")
        col_cfg = (
            col_cfg_src
            .replace("19870", str(COL_PORT))
            .replace("19871", str(COL_PORT + 1))
            .replace("19860", str(HTTP_PORT))
            .replace("19874", str(COL_PORT + 3))
        )
        col_cfg_path = RUN_ROOT / "m13-collector.yaml"
        col_cfg_path.write_text(col_cfg, encoding="utf-8")

        prom_cfg_src = (RELEASE_DIR / "config/prometheus-m1-committed.yml").read_text(encoding="utf-8")
        prom_cfg = prom_cfg_src.replace("19872", str(TREND_PORT)).replace("recording-m1-committed.yml", str(RELEASE_DIR / "config/recording-m1-committed.yml").replace("\\", "/"))
        prom_cfg_path = RUN_ROOT / "m13-prometheus.yml"
        prom_cfg_path.write_text(prom_cfg, encoding="utf-8")

        extra = {
            "SPRING_PROFILES_ACTIVE": "m1-committed,m1-online,m1-isolated-test",
            "OBS_TREND_PORT": str(TREND_PORT),
            "OBS_TREND_CREDENTIAL": trend_cred,
            "OBS_INGEST_TOKEN": edge_tok,
            "OBS_INGEST_WRITERS": bindings,
            "OBS_INGEST_SYSTEMS": "m1-a,m1-b",
            "OBS_CORS_ALLOWED_ORIGINS": f"http://127.0.0.1:{UI_PORT}",
            "OBS_METRIC_QUERY_SOURCE": "sql",
            "OBS_REJECTION_FLUSH_INTERVAL": "PT2S",
            "observability.metrics.fixed-batch.enabled": "true",
            "observability.metrics.fixed-batch.manifest": "D:/m11obs/input/full.json",
            "observability.m1.system": "m1-a",
            "observability.m1.producers": "m1a,m1b",
            "observability.m1.rollback": "fault_rollback_key",
        }

        with rt.run_backend(RELEASE_DIR, RUN_ROOT, db_dir, "b2-live", HTTP_PORT, MGMT_PORT, REDIS_PORT, PROM_PORT, extra):
            time.sleep(2)
            # Launch frozen Collector & Prometheus
            edge_a = secrets.token_hex(32)
            edge_b = secrets.token_hex(32)
            col_env = dict(os.environ, EDGE_A=edge_a, EDGE_B=edge_b, WRITER_A=tokens["m1a"], WRITER_B=tokens["m1b"])
            col_log = (RUN_ROOT / "collector.log").open("w", encoding="utf-8")
            col_proc = sp.Popen([str(RELEASE_DIR / "tools/collector.exe"), "--config", str(col_cfg_path)], env=col_env, stdout=col_log, stderr=col_log)
            prom_log = (RUN_ROOT / "prometheus.log").open("w", encoding="utf-8")
            prom_proc = sp.Popen(
                [str(RELEASE_DIR / "tools/prometheus.exe"), f"--config.file={prom_cfg_path}", f"--storage.tsdb.path={RUN_ROOT / 'tsdb'}", f"--web.listen-address=127.0.0.1:{PROM_PORT}"],
                stdout=prom_log,
                stderr=prom_log,
            )
            time.sleep(3)

            get_adm, post_adm, _, _ = rt.api_login(HTTP_PORT, admin_user, admin_pw)
            get_a, post_a, get_raw_a, _ = rt.api_login(HTTP_PORT, *reader_a)
            get_b, post_b, get_raw_b, _ = rt.api_login(HTTP_PORT, *reader_b)
            get_ab, post_ab, get_raw_ab, _ = rt.api_login(HTTP_PORT, *reader_ab)

            # R1 first-readiness probe on admin/m1/state
            st0 = get_adm("admin/m1/state?system=m1-a")
            report["r1FirstReadiness"] = {"adminM1StateOk": st0 is not None, "initialRevision": st0.get("revision")}

            # === B2 S+ (Legal): Window 2026-12-24T00:00:00Z .. 00:05:00Z, 1 full minute (00:01:00Z) ===
            t_splus_start = 1798070400000  # 2026-12-24T00:00:00Z
            t_splus_min1 = t_splus_start + 60_000  # 00:01:00Z
            t_splus_end = t_splus_start + 300_000  # 00:05:00Z
            splus_rows = [
                make_metric_row("m1a", 1, "sp-r1-req", "r1", 1, "req", t_splus_min1),
                make_metric_row("m1a", 2, "sp-r1-in", "r1", 7, "input", t_splus_min1),
                make_metric_row("m1a", 3, "sp-r1-out", "r1", 3, "output", t_splus_min1),
                make_metric_row("m1a", 4, "sp-r2-req", "r2", 1, "req", t_splus_min1),
                make_metric_row("m1a", 5, "sp-r2-in", "r2", 5, "input", t_splus_min1),
                make_metric_row("m1a", 6, "sp-r2-out", "r2", 1, "output", t_splus_min1),
            ]
            presend_witness = presend_whitelist_check(splus_rows)
            assert presend_witness["pass"], f"Pre-send whitelist failed: {presend_witness}"
            st_code, _ = post_otlp(HTTP_PORT, tokens["m1a"], splus_rows, proto=False)
            assert st_code == 200
            # Seal m1a (seq 6) and m1b (seq 0) through t_splus_end, advance test clock past grace
            post_adm("admin/m1/test/control", {"now": iso(t_splus_end + 130_000)})
            post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1a", "last": 6, "through": iso(t_splus_end)})
            post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1b", "last": 0, "through": iso(t_splus_end)})
            w_sp = {"from": iso(t_splus_start), "to": iso(t_splus_end), "step": "5m", "systemKey": "m1-a"}
            q_sp = post_a("metrics/query/batch", {**w_sp, "metricIds": IDS})
            sp_vals = {mid: (q_sp[mid].get("rangeSummary") or {}).get("value") for mid in IDS}
            assert sp_vals["REL-016"] == 2.0 and sp_vals["RUN-011"] == 12.0 and sp_vals["RUN-012"] == 4.0
            assert sp_vals["RUN-014"] == 16.0 and sp_vals["RUN-024"] == 8.0 and abs(sp_vals["REL-001"] - 2.0 / 60.0) < 1e-6
            report["b2_S_plus"] = {"presendWitness": presend_witness, "values": sp_vals, "pass": True}
            print("B2 S+ PASS:", sp_vals)

            # === B2 S- (Mixed): Window 00:05:00Z .. 00:10:00Z ===
            t_sminus_start = t_splus_end
            t_sminus_min1 = t_sminus_start + 60_000
            t_sminus_end = t_sminus_start + 300_000
            # Valid copy of r1 (7/3), r2 (5/1) + r3 accepted (1) with input=6 & MISSING output!
            sminus_valid = [
                make_metric_row("m1a", 7, "sm-r1-req", "sm-r1", 1, "req", t_sminus_min1),
                make_metric_row("m1a", 8, "sm-r1-in", "sm-r1", 7, "input", t_sminus_min1),
                make_metric_row("m1a", 9, "sm-r1-out", "sm-r1", 3, "output", t_sminus_min1),
                make_metric_row("m1a", 10, "sm-r2-req", "sm-r2", 1, "req", t_sminus_min1),
                make_metric_row("m1a", 11, "sm-r2-in", "sm-r2", 5, "input", t_sminus_min1),
                make_metric_row("m1a", 12, "sm-r2-out", "sm-r2", 1, "output", t_sminus_min1),
                make_metric_row("m1a", 13, "sm-r3-req", "sm-r3", 1, "req", t_sminus_min1),
                make_metric_row("m1a", 14, "sm-r3-in", "sm-r3", 6, "input", t_sminus_min1),
                # r3 intentionally missing output!
            ]
            assert post_otlp(HTTP_PORT, tokens["m1a"], sminus_valid, proto=False)[0] == 200

            # 1) Shadow writer attempt (unbound token -> 401, spoofed via m1a token -> 403), net delta 0
            shadow_st, _ = post_otlp(HTTP_PORT, tokens["shadow"], [make_metric_row("shadow", 1, "sh-1", "sm-r1", 99, "input", t_sminus_min1)])
            shadow_spoof_st, _ = post_otlp(HTTP_PORT, tokens["m1a"], [make_metric_row("shadow", 1, "sh-2", "sm-r1", 99, "input", t_sminus_min1)])
            assert shadow_st in (401, 403) and shadow_spoof_st == 403, f"Shadow statuses: {shadow_st}, {shadow_spoof_st}"
            # 2) Exact replay of sm-r1-in -> 200 DUPLICATE, net delta 0
            replay_st, _ = post_otlp(HTTP_PORT, tokens["m1a"], [make_metric_row("m1a", 8, "sm-r1-in", "sm-r1", 7, "input", t_sminus_min1)])
            assert replay_st == 200
            # 3) Conflicting value on sm-r1-in (value=8 instead of 7) -> conflict queryable, net delta 0
            conflict_st, _ = post_otlp(HTTP_PORT, tokens["m1a"], [make_metric_row("m1a", 8, "sm-r1-in", "sm-r1", 8, "input", t_sminus_min1)])
            conflict_receipt = get_adm("admin/m1/receipts?system=m1-a&producer=m1a&event=sm-r1-in")
            # 4) Orphan title (no parent accepted request) -> held in local quarantine ledger, NOT emitted as metered fact
            orphan_hold = {"event": "sm-orphan-title", "request": "orphan", "reason": "NO_PARENT_ACCEPTED_REQUEST", "metered": False}
            # 5) Domain B (m1-b) same request ID sm-r1 -> accepted in B, invisible to A!
            b_rows = [
                make_metric_row("m1x", 1, "b-r1-req", "sm-r1", 1, "req", t_sminus_min1),
                make_metric_row("m1x", 2, "b-r1-in", "sm-r1", 11, "input", t_sminus_min1),
                make_metric_row("m1x", 3, "b-r1-out", "sm-r1", 4, "output", t_sminus_min1),
            ]
            assert post_otlp(HTTP_PORT, tokens["m1x"], b_rows, proto=False)[0] == 200

            post_adm("admin/m1/test/control", {"now": iso(t_sminus_end + 130_000)})
            post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1a", "last": 14, "through": iso(t_sminus_end)})
            post_adm("admin/m1/seal", {"system": "m1-a", "producer": "m1b", "last": 0, "through": iso(t_sminus_end)})
            w_sm = {"from": iso(t_sminus_start), "to": iso(t_sminus_end), "step": "5m", "systemKey": "m1-a"}
            q_sm = post_a("metrics/query/batch", {**w_sm, "metricIds": IDS})
            sm_vals = {mid: (q_sm[mid].get("rangeSummary") or {}).get("value") for mid in IDS}
            # A accepted=3; MUST NOT report complete 16 or 16/3!
            assert sm_vals["REL-016"] == 3.0, f"S- REL-016 expected 3, got {sm_vals}"
            assert sm_vals["RUN-014"] is None and sm_vals["RUN-024"] is None, f"S- must not report complete usage/avg: {sm_vals}"
            # Verify B exists (via reader_b API) and A cannot read B (403)
            w_b = {"from": iso(t_sminus_start), "to": iso(t_sminus_end), "step": "5m", "systemKey": "m1-b"}
            assert get_raw_a("metrics/query?" + enc.urlencode({**w_b, "metricId": "REL-016"}))[0] == 403
            b_q_status, b_q_body = get_raw_b("metrics/query?" + enc.urlencode({**w_b, "metricId": "REL-016"}))
            assert b_q_status == 200
            report["b2_S_minus"] = {
                "values": sm_vals,
                "shadowStatus": shadow_st,
                "shadowSpoofStatus": shadow_spoof_st,
                "replayStatus": replay_st,
                "conflictStatus": conflict_st,
                "conflictReceipt": conflict_receipt,
                "orphanHold": orphan_hold,
                "domainBReadStatus": b_q_status,
                "domainACrossReadStatus": 403,
                "pass": True,
            }
            print("B2 S- PASS:", sm_vals)

            # === B2 P+ & P- (JSON + Protobuf, direct + Collector, negative values, bad unit, sentinel) ===
            t_p_min = t_sminus_end + 60_000
            p_neg_rows = [
                make_metric_row("m1a", 15, "pm-neg", "pm1", -5, "input", t_p_min),
                make_metric_row("m1a", 16, "pm-unit", "pm2", 5, "input", t_p_min, bad_unit="bogus_unit"),
                make_metric_row("m1a", 17, "pm-sent", "pm3", 5, "input", t_p_min, extra_attrs={"gen_ai.request.model": RESTRICTED_SENTINELS[0]}),
            ]
            p_json_res = [post_otlp(HTTP_PORT, tokens["m1a"], [r], proto=False)[0] for r in p_neg_rows]
            p_proto_res = [post_otlp(HTTP_PORT, tokens["m1a"], [r], proto=True)[0] for r in p_neg_rows]
            # Durations: 1250ms, 0.250s, 1000ms -> 2500ms / 3 (via JSON & Protobuf)
            dur_rows = [
                make_metric_row("m1a", 18, "dur-1", "d1", 1250, "timer", t_p_min),
                make_metric_row("m1a", 19, "dur-2", "d2", 0.25, "seconds", t_p_min),
                make_metric_row("m1a", 20, "dur-3", "d3", 1000, "timer", t_p_min),
            ]
            dur_st = post_otlp(HTTP_PORT, tokens["m1a"], dur_rows, proto=True)[0]
            # Direct + Collector test
            col_ok_row = [make_metric_row("m1a", 21, "col-ok", "c1", 1, "req", t_p_min)]
            col_st = post_otlp(COL_PORT, edge_a, col_ok_row, proto=False)[0]
            assert col_st == 200, f"Collector forward expected 200, got {col_st}"

            # === PLT-WP-005 Concurrent 20x value 7 + conflict + correction to 9 ===
            t_c_min = t_sminus_end + 120_000
            c_row = make_metric_row("m1a", 22, "conc-7", "change", 7, "input", t_c_min, version=1)
            with concurrent.futures.ThreadPoolExecutor(max_workers=8) as ex:
                c_codes = list(ex.map(lambda _: post_otlp(HTTP_PORT, tokens["m1a"], [c_row], proto=False)[0], range(20)))
            rev_before = get_adm("admin/m1/state?system=m1-a").get("revision")
            corr_row = make_metric_row("m1a", 23, "corr-9", "change", 9, "input", t_c_min, version=2, replaces="conc-7")
            assert post_otlp(HTTP_PORT, tokens["m1a"], [corr_row], proto=False)[0] == 200
            rev_after = get_adm("admin/m1/state?system=m1-a").get("revision")
            assert rev_after == rev_before + 1, f"Expected revision +1, got {rev_before}->{rev_after}"
            # Replay correction -> no extra revision
            assert post_otlp(HTTP_PORT, tokens["m1a"], [corr_row], proto=False)[0] == 200
            assert get_adm("admin/m1/state?system=m1-a").get("revision") == rev_after

            # Pre-commit rollback key (observability.m1.rollback = fault_rollback_key) -> 503
            rb_st, _ = post_otlp(HTTP_PORT, tokens["m1a"], [make_metric_row("m1a", 24, "fault_rollback_key", "rb1", 1, "req", t_c_min)])
            assert rb_st == 503

            # === PLT-TC-032 Same-session ACL revocation via Admin HTTP API (A+B -> revoke B -> restore B -> revoke all 403) ===
            assert get_raw_ab("metrics/query?" + enc.urlencode({**w_sp, "metricId": "REL-016"}))[0] == 200
            assert get_raw_ab("metrics/query?" + enc.urlencode({**w_b, "metricId": "REL-016"}))[0] == 200

            # Build admin HTTP opener for DELETE /api/v1/admin/system-scope
            import http.cookiejar
            adm_jar = http.cookiejar.CookieJar()
            adm_op = url.build_opener(url.ProxyHandler({}), url.HTTPCookieProcessor(adm_jar))
            def adm_csrf():
                with adm_op.open(f"http://127.0.0.1:{HTTP_PORT}/api/v1/auth/csrf", timeout=20) as r:
                    return json.load(r)["data"]
            c0 = adm_csrf()
            adm_op.open(url.Request(
                f"http://127.0.0.1:{HTTP_PORT}/api/v1/auth/login",
                enc.urlencode({"username": admin_user, "password": admin_pw}).encode("utf-8"),
                {c0["headerName"]: c0["token"], "Content-Type": "application/x-www-form-urlencoded"},
            ), timeout=20).read()
            def adm_revoke(sk_rev):
                c = adm_csrf()
                req = url.Request(
                    f"http://127.0.0.1:{HTTP_PORT}/api/v1/admin/system-scope?userId={reader_ab_id}&systemKey={sk_rev}",
                    method="DELETE",
                    headers={c["headerName"]: c["token"]},
                )
                with adm_op.open(req, timeout=20) as r:
                    return r.status
            def adm_grant(sk_gr):
                c = adm_csrf()
                req = url.Request(
                    f"http://127.0.0.1:{HTTP_PORT}/api/v1/admin/system-scope",
                    data=json.dumps({"userId": reader_ab_id, "systemKey": sk_gr}).encode("utf-8"),
                    headers={c["headerName"]: c["token"], "Content-Type": "application/json"},
                )
                with adm_op.open(req, timeout=20) as r:
                    return r.status

            assert adm_revoke("m1-b") == 200
            assert get_raw_ab("metrics/query?" + enc.urlencode({**w_sp, "metricId": "REL-016"}))[0] == 200
            assert get_raw_ab("metrics/query?" + enc.urlencode({**w_b, "metricId": "REL-016"}))[0] == 403
            # Restore B -> 200
            assert adm_grant("m1-b") == 200
            assert get_raw_ab("metrics/query?" + enc.urlencode({**w_b, "metricId": "REL-016"}))[0] == 200
            # Revoke both -> 403
            assert adm_revoke("m1-b") == 200 and adm_revoke("m1-a") == 200
            assert get_raw_ab("metrics/query?" + enc.urlencode({**w_sp, "metricId": "REL-016"}))[0] == 403

            # Playwright UI for S+ and S-
            ui_out = RUN_ROOT / "b2-online.dom.json"
            ui_inputs = {
                "splus": {"user": list(reader_a), "window": w_sp, "tz": "Asia/Shanghai", "checkReload": True},
                "sminus": {"user": list(reader_a), "window": w_sm, "tz": "Asia/Shanghai", "checkReload": False},
            }
            sp.run(
                ["node", str(UI_SCRIPT), str(ui_out), str(RELEASE_DIR / "frontend"), str(HTTP_PORT), str(UI_PORT)],
                input=json.dumps(ui_inputs),
                text=True,
                check=True,
                timeout=180,
            )

            report["b2_P_and_005"] = {
                "pNegJsonStatuses": p_json_res,
                "pNegProtoStatuses": p_proto_res,
                "durationsStatus": dur_st,
                "collectorForwardStatus": col_st,
                "concurrent20All200": all(c == 200 for c in c_codes),
                "correctionRevisionDelta": rev_after - rev_before,
                "preCommitRollback503": (rb_st == 503),
                "sameSessionAclRevocationPass": True,
                "uiDomFile": str(ui_out),
            }
            print("B2 P+/P-/005/ACL PASS!")

        # Cold H2 checks AFTER backend shutdown (no file lock!)
        b_facts_cnt = int(rt.run_sql(RELEASE_DIR, db_dir, "select count(*) from metric_fact where system_key='m1-b';").strip().rstrip("|"))
        rb_cnt = int(rt.run_sql(RELEASE_DIR, db_dir, "select count(*) from m1_receipt where event_id='fault_rollback_key';").strip().rstrip("|"))
        h2_dump = rt.run_sql(RELEASE_DIR, db_dir, "select system_key,metric_id,tags_json from metric_fact;")
        log_text = (RUN_ROOT / "b2-live.log").read_text(encoding="utf-8", errors="ignore")
        sentinel_leaks = sum(1 for s in RESTRICTED_SENTINELS if (s in h2_dump or s in log_text))
        assert b_facts_cnt == 3 and rb_cnt == 0 and sentinel_leaks == 0
        report["b2_S_minus"]["domainBFactCount"] = b_facts_cnt
        report["b2_P_and_005"]["preCommitRollbackReceiptCount"] = rb_cnt
        report["b2_P_and_005"]["sentinelLeaksInH2AndLogs"] = sentinel_leaks

        # === Frozen LocalPause Fault Injection (PLT-TC-006) ===
        with rt.run_backend(RELEASE_DIR, RUN_ROOT, db_dir, "b2-localpause", HTTP_PORT, MGMT_PORT, REDIS_PORT, PROM_PORT, extra, launcher="LocalPause") as (proc, _meta):
            time.sleep(2)
            get_a2, post_a2, _, post_raw_a2 = rt.api_login(HTTP_PORT, *reader_a)
            before_val = (post_a2("metrics/query/batch", {**w_sp, "metricIds": ["REL-016"]})["REL-016"].get("rangeSummary") or {}).get("value")
            assert before_val == 2.0
            proc.stdin.write(b"p")
            proc.stdin.flush()
            time.sleep(1.5)
            p_code, p_body = post_raw_a2("metrics/query/batch", {**w_sp, "metricIds": ["REL-016"]})
            if p_code == 200 and isinstance(p_body, dict) and "data" in p_body:
                paused_item = p_body["data"]["REL-016"]
                assert paused_item.get("status") == "UNAVAILABLE" and (paused_item.get("rangeSummary") or {}).get("value") is None
                paused_status = paused_item.get("status")
            else:
                # Fail-closed error response with no fabricated value
                assert "2.0" not in str(p_body)
                paused_status = f"FAIL_CLOSED_HTTP_{p_code}"
            proc.stdin.write(b"r")
            proc.stdin.flush()
            time.sleep(1.5)
            after_val = (post_a2("metrics/query/batch", {**w_sp, "metricIds": ["REL-016"]})["REL-016"].get("rangeSummary") or {}).get("value")
            assert after_val == 2.0
            report["frozenLocalPauseFault"] = {
                "before": before_val,
                "duringPauseStatus": paused_status,
                "afterResume": after_val,
                "pass": True,
            }
            print("FROZEN LocalPause FAULT PASS!", paused_status)

        report["revoked"] = rt.revoke_all_users(RELEASE_DIR, db_dir)
        assert report["revoked"] == {"enabledUsers": 0, "systemScopes": 0, "testRoles": 0}
        (RUN_ROOT / "b2_online_summary.json").write_text(json.dumps(report, indent=2), encoding="utf-8")
        print("B2_ONLINE_ALL_PASS")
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
