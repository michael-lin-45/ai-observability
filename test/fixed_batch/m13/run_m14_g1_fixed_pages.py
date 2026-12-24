"""R3 G1 scoped delta. Execution requires independent clearance per group."""
import argparse
import datetime as dt
import os
import shutil
import json
import re
import subprocess as sp
import sys
import time
import m14_g1_cache as cache
import m14_g1_groups as groups
import m14_g2_contract as lock
from m14_g2_contract import require
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
sys.path.insert(0, str(Path(__file__).resolve().parent.parent))
import m13_checkers as chk
import m13_runtime as rt
import run_c_g1_fixed_pages as g1base
import run_m13_b3 as b3mod

COLD = Path(__file__).with_name("G1ColdRead.java")
UI_SCRIPT = Path(__file__).resolve().parent / "ui_b3_fixed.cjs"
IDS = ["RUN-011", "RUN-012", "RUN-014", "RUN-024", "REL-016", "REL-001"]
EMPTY = {"b3-empty-window", "b3-left-only", "g1-trend-only"}
NO_SUMMARY = {"zh-CN": "当前范围和窗口没有可核对的同版闭桶。",
              "en-US": "No consistent closed batch for this scope and window."}


def check_empty_view(rec):
    expected = NO_SUMMARY[rec["locale"]]
    require(rec["fixedBatchPanelCount"] == rec["fixedBatchPanelCountAfterReload"] == 0
            and rec["statusText"] == rec["statusTextAfterReload"] == expected, "empty scope DOM")
    for phase in ("network","networkAfterReload"):
        targets = [n for n in rec[phase] if n["items"]]
        require(targets and all(len(n["items"]) == 6 and {i["id"] for i in n["items"]} == set(IDS)
                and all(i["envelopeCode"]==0 and i["status"]=="NO_DATA" and i["value"] is None
                        and i["pointCount"]==0 and i["hasSummary"] is False for i in n["items"])
                for n in targets), "empty scope network")


def run_ui(release_dir: Path, ui_out: Path, ui_inputs: dict, http_port: int, ui_port: int) -> dict:
    work = ui_out.parent/"browser-tmp"
    work.mkdir(exist_ok=False)
    env = dict(rt.isolated_env(), PLAYWRIGHT_BROWSERS_PATH=str(Path(os.environ["LOCALAPPDATA"])/"ms-playwright"),
               TEMP=str(work), TMP=str(work), USERPROFILE=str(work))
    with (work/"node.log").open("xb") as stream:
        sp.run(["node", str(UI_SCRIPT), str(ui_out), str(release_dir / "frontend"), str(http_port), str(ui_port)],
               input=json.dumps(ui_inputs), env=env, cwd=work, text=True, check=True, timeout=360,
               stdout=stream, stderr=sp.STDOUT)
    doc = json.loads(ui_out.read_text(encoding="utf-8"))
    assets = doc["served"]
    root = (release_dir/"frontend").resolve()
    require(doc["servedCount"] == len(assets) and "index.html" in assets and any(k.endswith(".js") for k in assets)
            and all((root/k).resolve().is_relative_to(root) and rt.sha256_file(root/k)==v
                    for k,v in assets.items()), "served frontend files")
    return doc


def cold_read(file, datasets, report):
    raw = sp.run([rt.JAVA_EXE, "-Duser.timezone=Asia/Shanghai", "-cp", str(rt.h2_jar()), str(COLD),
                  str(file.with_name("observability"))], cwd=file.parent, env=rt.isolated_env(),
                 text=True, capture_output=True, timeout=90, check=True)
    lines = raw.stdout.splitlines()
    enabled, scopes, roles, traces, online_tables = map(int, lines[:5])
    result = report["cold"] = dict(dbPath=file.as_posix(), dbSha256=rt.sha256_file(file),
            readOnlyCheck=True, enabledUsers=enabled, systemScopes=scopes, allUserRoles=roles,
            spans=traces, onlineReceiptTables=online_tables, facts=lines[5:])
    chk.check_cold_read_revocation(result)
    require(online_tables == traces == 0, "unexpected online schema or traces")
    expected = []
    for d in datasets:
        for r in d["rows"]:
            stamp = dt.datetime.fromisoformat(r["window_end"]).replace(tzinfo=dt.timezone(dt.timedelta(hours=8)))
            expected.append((d["sk"],r["metric_id"],r["fingerprint"],float(r["metric_value"]),
                             stamp.astimezone(dt.timezone.utc),r["source_series_key"]))
    actual = []
    for line in lines[5:]:
        sk, mid, key, value, at, series = line.split("|")
        actual.append((sk,mid,key,float(value),dt.datetime.fromisoformat(at),series))
    require(sorted(expected)==sorted(actual), "cold per-fact mismatch")


def make_g1_exps(key: str, expected_map: dict, exact_source: str, window: dict, system_key: str,
                 expected_status: dict | None = None, expect_hidden: bool = False, forbidden: list[str] | None = None) -> list[dict]:
    exps = []
    for route, loc in [("/catalog?metricId=RUN-014", "zh-CN"), ("/insight?tab=token", "en-US")]:
        e = {
            "key": key, "tz": "Asia/Shanghai", "route": route, "locale": loc,
            "expected": expected_map,
            "expectedSource": exact_source, "expectedCatalogVersion": "2026-12-12.1",
            "expectedSystemKey": system_key,
            "expectedAppliedSystems": [system_key],
            "expectedWindow": {"from": window["from"], "to": window["to"], "step": window["step"]},
            "expectedRoute": route,
            "requireRequestedMetricIds": True, "requireReload": True, "requirePostReloadNetwork": True, "requireNavBinding": True,
            "expectHiddenPanel": expect_hidden,
        }
        if expected_status:
            e["expectedStatus"] = expected_status
        if forbidden:
            e["forbiddenSnippets"] = forbidden
        exps.append(e)
    return exps


def validate_g1_run_paths(root_dir: Path, out_dir: Path, allowed_root: Path | None = None, dry_run: bool = False) -> Path:
    """Review #16 §4.1: Validate exclusive new G1 output directory BEFORE mkdir (rejects old roots, A/A-d15, D, traversal, overwrite)."""
    allow = allowed_root if allowed_root is not None else root_dir
    require(root_dir.resolve() == allow.resolve(), "G1 root mismatch")
    return rt.prepare_exclusive_run_dir(out_dir, allow, dry_run=dry_run)


def prepare(group):
    if group == "cache":
        seed = g1base.build_47_fact_tc005()
        rows = seed["rows"]
        require(len(rows) == len({r["fingerprint"] for r in rows}) == 47, "seed cardinality")
        totals = {k: sum(r["metric_value"] for r in rows if r["metric_id"] == k)
                  for k in ("RUN-011", "RUN-012", "REL-016")}
        require(totals == {"RUN-011": 1400, "RUN-012": 650, "REL-016": 20}, "seed drift")
        seed.update(expected=[1400, 650, 2050, 102.5, 20, None], window=cache.WINDOW)
        return {"datasets": [seed], "cases": ["PLT-TC-005"], "scope": "A5 exact target keys only"}
    return groups.plan(group)


def install(db, datasets, owned):
    columns = ("system_key metric_id fingerprint window_start window_end observed_at ingested_at "
               "source_series_key source agg_window instrument_type temporality status canonical_name tags_json metric_value").split()
    credentials = {}
    for data in datasets:
        sk = data["sk"]
        require(re.fullmatch("[a-z0-9-]+", sk) and sk not in credentials, "duplicate or invalid system")
        sql = [f"insert into obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) "
               f"values('{sk}','{sk}','ACTIVE','legacy-default-v1','[\"{sk}\"]',now(),now());"]
        for row in data["rows"]:
            require(row["system_key"] == sk, "cross-domain seed")
            sql.append("insert into metric_fact(" + ",".join(columns) + ") values(" +
                       ",".join(g1base.q(row[k]) for k in columns) + ");")
        rt.run_sql(cache.RELEASE, db, "\n".join(sql))
        credentials[sk] = rt.create_user(cache.RELEASE, db, [sk], "VIEWER", "r3g1", register=owned.append)
    return credentials


def collect(out, group, plan, ports, report, observer=None, bank_probe=None):
    http, mgmt, redis, ui, prom = ports
    datasets = plan["datasets"]
    db = out/"db-g1"
    errors = report["cleanupErrors"]
    owned = []
    proc = handle = None
    def cleanup(stage, action):
        try:
            return action()
        except Exception as exc:
            errors.append({"stage": stage, "error": type(exc).__name__})
            return None

    def backend(tag, env):
        return rt.run_backend(cache.RELEASE, out, db, tag, http, mgmt, redis, prom, env,
                              tracked_manifest=cache.MANIFEST, isolated=True)

    manifest = out/"manifest.json"
    cache.save(manifest, [x["manifest"] for x in datasets])
    report["manifestSha256"] = rt.sha256_file(manifest)
    env = {"OBS_CORS_ALLOWED_ORIGINS": f"http://127.0.0.1:{ui}", "OBS_METRIC_QUERY_SOURCE": "sql",
           "observability.metrics.fixed-batch.enabled": "true",
           "observability.metrics.fixed-batch.manifest": manifest.as_posix()}
    try:
        if observer:
            observer.start()
            env["OBS_METRIC_QUERY_SOURCE"]="prometheus"
        if group == "cache":
            proof = cache.witness(out/"witness")
            cache.validate_java(proof, out/"witness/catalog.yaml")
            report["proofSha256"] = rt.sha256_file(out/"witness/java.json")
            env.update(OBS_REDIS_ENABLED="true", OBS_REDIS_DATABASE="0", OBS_REDIS_NAMESPACE=cache.NS,
                       OBS_METRIC_CACHE_ENABLED="true", OBS_METRIC_CACHE_OP_TIMEOUT="PT3S",
                       SPRING_DATA_REDIS_HOST="127.0.0.1", SPRING_DATA_REDIS_PORT=str(redis))
        report["profile"] = env
        with backend("g1-init", {}):
            pass
        users = install(db, datasets + ([dict(sk="b3-weighted",rows=[])] if group=="weighted" else []), owned)
        if group == "cache":
            work = out/"redis"
            work.mkdir(exist_ok=False)
            handle = (out/"redis.log").open("xb")
            require(not rt.port_open(redis), "Redis already occupied")
            cmd = [str(rt.REDIS_EXE), "--bind", "127.0.0.1", "--port", str(redis), "--save", "",
                   "--appendonly", "no", "--dir", str(work)]
            proc = sp.Popen(cmd, cwd=work, env=rt.isolated_env(), stdout=handle, stderr=sp.STDOUT)
            report["redis"] = dict(pid=proc.pid, cmd=cmd, start=rt.now_iso())
            for _ in range(60):
                require(proc.poll() is None, "premature Redis exit")
                try:
                    if cache.redis(redis, "PING") == "PONG":
                        break
                except OSError:
                    pass
                time.sleep(.25)
            else:
                raise TimeoutError("Redis readiness")
        for file, digest in (("input.json", report["inputSha256"]), ("manifest.json", report["manifestSha256"])):
            require(rt.sha256_file(out/file) == digest, "pre-send drift")
        with backend("g1-live", env):
            if observer:
                observer.observe()
            views, exps = {}, []
            report["observed"] = {}
            for data in datasets:
                sk, w = data["sk"], data["window"]
                _, _, raw, raw_post = rt.api_login(http, *users[sk])
                def post(path, request):
                    status, body = raw_post(path, request)
                    report.setdefault("responses", []).append(dict(at=rt.now_iso(), request=request,
                                                                    http=status, body=body))
                    data = lock.envelope(status, body, path)
                    require(body["meta"]["applied_systems"] == [sk]
                            and body["meta"]["catalog_version"] == cat["activeVersion"], "batch scope/version")
                    return data
                cat = lock.catalog(cache.RELEASE, cache.MANIFEST, raw("metrics/catalog?envelope=true"))
                report["catalog"] = cat
                if group == "cache":
                    require(proc.poll() is None and cat["activeVersion"] == proof["catalogVersion"]
                            and cat["liveSourceSha256"] == proof["sourceSha256"], "live catalog/cache")
                    cache.exercise(proof, out/"witness/catalog.yaml", redis, post, report.setdefault("pollution", {}))
                values = report["observed"][sk] = {}
                expected = dict(zip(IDS, data["expected"], strict=True))
                source = "fixed-batch/" + data["manifest"]["revision"]
                statuses = data.get("statuses", {k:"FRESH" if v is not None else "WAITING_SOURCE"
                                                 for k,v in expected.items()})
                for subwindow, subexpected in [(w, expected)] + data.get("probes", []):
                    query = dict(subwindow, metricIds=list(subexpected))
                    response = post("metrics/query/batch", query)
                    values[subwindow["from"] + "/" + subwindow["to"]] = dict(request=query, result=response)
                    require(set(response) == set(subexpected), "batch scope")
                    for mid, value in subexpected.items():
                        result = response[mid]
                        require(result["metricId"] == mid and result["source"] == source, "source/version")
                        if value is None:
                            require(result["status"] == statuses.get(mid, "WAITING_SOURCE")
                                    and not result.get("points") and not result.get("rangeSummary"), "missing data state")
                        else:
                            summary = result["rangeSummary"]
                            require(result["status"] == summary["dataStatus"] == "FRESH"
                                    and summary["source"] == source and summary["state"] == "COMPLETE"
                                    and type(summary["value"]) in (float, int) and summary["value"] == value
                                    and all(summary[k] == subwindow[k] for k in ("from", "to", "systemKey")),
                                    "formal value/window")
                            if mid=="RUN-024":
                                n = subexpected.get("REL-016", 1 if subwindow["to"]==groups.MID else 3)
                                require(summary["count"] == n and summary["sum"] == value*n, "cohort operands")
                                if sk.startswith("b3-weighted"):
                                    stamps = [(groups.MID,10,1,10),(groups.END,30,3,90)]
                                    require([(p["timestamp"],p["value"],p["count"],p["sum"]) for p in result["points"]]
                                            == [v for v in stamps if subwindow["from"]<v[0]<=subwindow["to"]],
                                            "weighted bucket operands")
                views[sk] = {"user": list(users[sk]), "window": w, "checkReload": True}
                if sk in EMPTY:
                    require(group in ("formula","trend") and all(statuses[k]=="NO_DATA" and expected[k] is None
                            for k in IDS), "unapproved empty view")
                    views[sk]["emptyStatus"] = NO_SUMMARY
                exps += make_g1_exps(sk, expected, source, w, sk, expected_status=statuses, expect_hidden=sk in EMPTY)
            if group=="weighted":
                sk = "b3-weighted"
                before = plan["replay"]["body"]["data"]
                views[sk] = dict(user=list(users[sk]),window=plan["window"],reverse=before,checkReload=True)
                exps += make_g1_exps(sk,dict(zip(IDS,[67,33,100,25,4,None])),"fixed-batch/v1",
                                     plan["window"],sk,{k:v["status"] for k,v in before.items()})
            dom = run_ui(cache.RELEASE, out/"g1.dom.json", views, http, ui)
            chk.check_ui_dom(dom, exps)
            for rec in dom["results"]:
                if rec["key"] in EMPTY:
                    check_empty_view(rec)
            report["views"] = len(exps)
            if observer:
                observer.observe()
            if bank_probe:
                bank_probe(plan,report,post,observer,out,views,exps,http,ui)
    finally:
        if observer:
            cleanup("trend-stop",observer.stop)
        if proc is not None:
            def stop():
                require(proc.poll() is None, "Redis stopped early")
                proc.terminate()
                require(proc.wait(timeout=10) in (0, 1, -15), "Redis stop")
            cleanup("redis-stop", stop)
            if proc.poll() is None:
                cleanup("redis-kill", lambda: (proc.kill(), proc.wait(timeout=10)))
            report["redis"].update(exit=proc.poll(), end=rt.now_iso())
        if handle:
            cleanup("redis-log", handle.close)
        closed = report["closed"] = {p: cleanup("port", lambda: rt.wait_port_closed(p)) for p in ports}
        if not all(closed.values()):
            errors.append({"stage": "port-close"})
        def cold():
            cold_read(file, datasets, report)
        def revoke():
            rev = rt.safe_revoke_owned_users(cache.RELEASE, db, owned, allowed_root=out)
            report["revoked"] = rev
            require(rev["enabledUsers"] == rev["testRoles"] == rev["systemScopes"] == 0, "revocation")
        file = db/"data/observability.mv.db"
        inventory = list(out.rglob("*.mv.db"))
        if inventory == [file] and file.resolve().is_relative_to(out.resolve()) and closed[http] and closed[mgmt]:
            cleanup("revoke", revoke)
            cleanup("cold", cold)
        elif inventory or db.exists() or owned:
            errors.append({"stage": "inventory-or-open-db"})


def main() -> int:
    ap = argparse.ArgumentParser(allow_abbrev=False)
    ap.add_argument("--release-id", choices=[lock.RELEASE], default=lock.RELEASE)
    ap.add_argument("--root-dir", required=True, type=Path)
    ap.add_argument("--out-dir", required=True, type=Path)
    ap.add_argument("--port-base", type=int, default=20810)
    ap.add_argument("--group", choices=("cache", "formula", "df", "bank"), action="append", required=True)
    ap.add_argument("--plan-only", action="store_true")
    args = ap.parse_args()
    if len(args.group) != 1 or not 20300 <= args.port_base <= 20995 or not __debug__:
        ap.error("one group and an isolated port range required")
    group, = args.group
    if not args.plan_only and group in ("bank", "df"):
        ap.error("source review only, no live entry for this group")
    if args.out_dir.parent != args.root_dir / ("A" if args.plan_only else "B"):
        ap.error("expected <root>/<A for plans or B for execution>/<runId>")
    out = validate_g1_run_paths(args.root_dir, args.out_dir)
    report = dict(runId=out.name, releaseId=args.release_id, group=group, start=rt.now_iso(),
                  mode="plan" if args.plan_only else "execution", cleanupErrors=[], exitCode=1)
    try:
        report["scripts"] = {p.name: rt.sha256_file(p) for p in [
            Path(__file__), Path(rt.__file__), Path(chk.__file__), Path(groups.__file__), Path(cache.__file__),
            Path(g1base.__file__), Path(b3mod.__file__), Path(lock.__file__), cache.SOURCE, UI_SCRIPT, COLD]}
        report["candidate"] = lock.locked_candidate(cache.RELEASE, cache.MANIFEST)
        plan = prepare(group)
        cache.save(out/"input.json", plan)
        report.update(inputSha256=rt.sha256_file(out/"input.json"), cases=plan["cases"])
        if not args.plan_only:
            ports = report["ports"] = list(range(args.port_base, args.port_base+5))
            require(not any(rt.port_open(p) for p in ports) and shutil.disk_usage(out).free > 512*1024**2,
                    "ports/disk")
            collect(out, group, plan, ports, report)
    except Exception as exc:
        report["failure"] = type(exc).__name__
        if isinstance(exc, chk.CheckerError):
            report["reason"] = str(exc)[:220]
    finally:
        try:
            report["postVerified"] = lock.locked_candidate(cache.RELEASE, cache.MANIFEST) == report["candidate"]
        except Exception as exc:
            report["cleanupErrors"].append({"stage": "freeze", "error": type(exc).__name__})
        if report["cleanupErrors"]:
            report["quarantined"] = True
        if not report.get("failure") and report.get("postVerified") and not report["cleanupErrors"]:
            report["exitCode"] = 0
        report["end"] = rt.now_iso()
        cache.save(out/"g1_summary.json", report)
        with (out/"g1.exit").open("x", encoding="ascii") as f:
            f.write(str(report["exitCode"])+"\n")
    return report["exitCode"]


if __name__ == "__main__":
    raise SystemExit(main())
