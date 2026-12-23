"""Targeted 40s LocalPause (stdin 'p'/'r') PLT-TC-006 fact-pause exact response reproducer."""
import datetime as dt
import hashlib
import json
import secrets
import sys
import time
import urllib.parse as enc
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
sys.path.insert(0, str(Path(__file__).resolve().parent.parent))
import m13_checkers as chk
import m13_runtime as rt
import run_m13_b2_online as b2mod

REL = Path("D:/GitHub/ai-observability/tmp/test/releases/m13-20261224-r1")
TM = Path("D:/GitHub/ai-observability/docs/tests/observability/evidence/m13-20261224-r1/m13-artifact-freeze.json")
C_ROOT = Path("D:/m13obs/c-20261224-r1")


def iso(ms: int) -> str:
    return dt.datetime.fromtimestamp(ms / 1000.0, dt.timezone.utc).isoformat().replace("+00:00", "Z")


def main() -> int:
    out = C_ROOT / "runs/g2-localpause-repro"
    if out.exists():
        raise FileExistsError(f"Refusing to overwrite {out}")
    out.mkdir(parents=True, exist_ok=False)
    db = out / "db-pause"
    owned = []
    res = {}
    try:
        with rt.run_backend(REL, out, db, "g2-lp-init", 20610, 20611, 20612, 20614, tracked_manifest=TM):
            time.sleep(2)
        rt.run_sql(
            REL, db,
            "insert into obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) values('m1-a','A','ACTIVE','legacy-default-v1','[\"m1a\"]',now(),now());\n"
            "insert into obs_system_producer(producer,system_key,created_at) values('m1a','m1-a',now());",
        )
        au, ap = rt.create_user(REL, db, ["m1-a"], "SUPER_ADMIN", "clpadm")
        ru, rp = rt.create_user(REL, db, ["m1-a"], "VIEWER", "clprd")
        owned.extend([au, ru])
        tok = secrets.token_hex(32)
        extra = {
            "SPRING_PROFILES_ACTIVE": "m1-committed,m1-online,m1-isolated-test",
            "OBS_TREND_PORT": "20617",
            "OBS_TREND_CREDENTIAL": secrets.token_hex(32),
            "OBS_INGEST_TOKEN": secrets.token_hex(32),
            "OBS_INGEST_WRITERS": f"{hashlib.sha256(tok.encode()).hexdigest()}:m1-a:m1a",
            "OBS_INGEST_SYSTEMS": "m1-a",
            "OBS_METRIC_QUERY_SOURCE": "sql",
            "observability.metrics.fixed-batch.enabled": "true",
            "observability.metrics.fixed-batch.manifest": "D:/m11obs/input/full.json",
            "observability.m1.system": "m1-a",
            "observability.m1.producers": "m1a",
        }
        t0, t1 = 1798070400000, 1798070700000
        w = {"from": iso(t0), "to": iso(t1), "step": "5m", "systemKey": "m1-a"}
        with rt.run_backend(REL, out, db, "g2-lp-run", 20610, 20611, 20612, 20614, extra, launcher="LocalPause", tracked_manifest=TM) as (proc, _):
            time.sleep(2)
            _, padm, _, _ = rt.api_login(20610, au, ap)
            for i, d in enumerate([2, 3, 4], 1):
                assert b2mod.post_rows(REL, 20610, tok, [b2mod.make_metric_row("m1a", i, f"lp-d{i}", f"lp-d{i}", d, "input", t0 + i * 10000)])[0] == 200
            padm("admin/m1/test/control", {"now": iso(t1 + 130000)})
            padm("admin/m1/seal", {"system": "m1-a", "producer": "m1a", "last": 3, "through": iso(t1)})
            _, prd, graw, praw = rt.api_login(20610, ru, rp)
            v_before = (prd("metrics/query/batch", {**w, "metricIds": ["RUN-011"]})["RUN-011"].get("rangeSummary") or {}).get("value")
            assert v_before == 9.0
            proc.stdin.write(b"p")
            proc.stdin.flush()
            time.sleep(1.5)
            sh, sb = graw("metrics/query?" + enc.urlencode({**w, "metricId": "RUN-011"}))
            bh, bb = praw("metrics/query/batch", {**w, "metricIds": ["RUN-011"]})
            proc.stdin.write(b"r")
            proc.stdin.flush()
            time.sleep(1.5)
            v_after = (prd("metrics/query/batch", {**w, "metricIds": ["RUN-011"]})["RUN-011"].get("rangeSummary") or {}).get("value")
            assert v_after == 9.0
            res = {"before": v_before, "singleHttp": sh, "singleBody": sb, "batchHttp": bh, "batchBody": bb, "after": v_after}
            print("LP_REPRO_RESULT:", json.dumps(res, ensure_ascii=False))
    finally:
        rev = rt.safe_revoke_owned_users(REL, db, owned, allowed_root=C_ROOT)
        cr = rt.cold_read_revocation_check(db, C_ROOT / "tools")
        chk.check_cold_read_revocation(cr)
        (out / "lp_repro_summary.json").write_text(json.dumps({"result": res, "revoked": rev, "coldRead": cr}, indent=2, ensure_ascii=False), encoding="utf-8")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
