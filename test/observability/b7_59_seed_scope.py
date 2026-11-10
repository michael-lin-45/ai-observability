"""B7-59: seed a disposable file H2 and verify the real servlet authorization chain."""
import argparse
import base64
import csv
import hashlib
import http.cookiejar
import json
import os
from pathlib import Path
import re
import socket
import subprocess
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid
import zipfile


def sha(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def save(path, value):
    path.write_text(json.dumps(value, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")


def port():
    with socket.socket() as sock:
        sock.bind(("127.0.0.1", 0))
        return sock.getsockname()[1]


def request(client, origin, path, data=None, headers=None):
    req = urllib.request.Request(origin + path, data=data, headers=headers or {})
    try:
        response = client.open(req, timeout=10)
    except urllib.error.HTTPError as error:
        response = error
    with response:
        return response.status, response.read()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--jar", type=Path, required=True)
    parser.add_argument("--jar-sha256", required=True)
    parser.add_argument("--old-launcher", type=Path, required=True)
    parser.add_argument("--out", type=Path, required=True)
    parser.add_argument("--legacy-only", action="store_true")
    args = parser.parse_args()
    root = Path(__file__).resolve().parents[2]
    launcher = root / "scripts/observability/restart-jiuwen-manual-stack.ps1"
    policy = launcher.with_name("seed-jiuwen-manual-system-scopes.sql")
    jar = args.jar.resolve(strict=True)
    out = args.out.resolve()
    out.mkdir(parents=True, exist_ok=False)
    assert sha(jar) == args.jar_sha256.lower()
    legacy_line = next(line for line in args.old_launcher.read_text(encoding="utf-8").splitlines()
                       if "INSERT INTO obs_user_system_scope" in line)
    old_sql = out / "legacy.sql"
    old_sql.write_text(re.search(r'\$lines\.Add\("(.*)"\)', legacy_line)[1], encoding="utf-8")
    with zipfile.ZipFile(jar) as bundle:
        h2_entry, = [name for name in bundle.namelist() if name.startswith("BOOT-INF/lib/h2-")]
        h2 = out / Path(h2_entry).name
        h2.write_bytes(bundle.read(h2_entry))
    db = out / "scope.mv.db"
    jdbc = f"jdbc:h2:file:{db.with_suffix('').with_suffix('').as_posix()};MODE=MySQL;DATABASE_TO_LOWER=TRUE"
    records = {"sha256": {"jar": sha(jar), "h2": sha(h2), "launcher": sha(launcher),
                         "oldLauncher": sha(args.old_launcher), "policy": sha(policy) if policy.exists() else None,
                         "probe": sha(Path(__file__))}, "sql": [], "boots": []}
    pw = f"Test-{uuid.uuid4()}!9"
    env = {key: os.environ[key] for key in ("PATH", "SystemRoot", "TEMP", "TMP", "USERPROFILE")
           if key in os.environ}
    ops_password = f"Ops-{uuid.uuid4()}!9"
    env.update(OBS_BOOTSTRAP_ADMIN_USERNAME="b759-admin", OBS_BOOTSTRAP_ADMIN_PASSWORD=pw,
               OBS_ACTUATOR_USERNAME="b759-ops", OBS_ACTUATOR_PASSWORD=ops_password,
               OBS_INGEST_TOKEN=str(uuid.uuid4()))
    ops_auth = "Basic " + base64.b64encode(f"b759-ops:{ops_password}".encode()).decode()

    def run_sql(path):
        cmd = ["java", "-cp", str(h2), "org.h2.tools.RunScript",
               "-url", jdbc, "-user", "sa", "-script", str(path.resolve())]
        result = subprocess.run(cmd, cwd=out, capture_output=True, env=env, timeout=30)
        (out / f"sql-{len(records['sql']):02d}.log").write_bytes(result.stdout + result.stderr)
        records["sql"].append({"command": cmd, "exit": result.returncode})
        assert result.returncode == 0, cmd

    def read_scopes(name):
        rows = out / f"{name}.csv"
        script = out / f"{name}.sql"
        script.write_text(
            f"""CALL CSVWRITE('{rows.as_posix().replace("'", "''")}',
              'SELECT u.username, s.system_key, s.granted_by, s.id, s.created_at
               FROM obs_user_system_scope s JOIN auth_user u ON u.id=s.user_id
               ORDER BY u.username,s.system_key');""", encoding="utf-8")
        run_sql(script)
        with rows.open(encoding="utf-8", newline="") as stream:
            return {(user, system): (by, ident, created)
                    for user, system, by, ident, created in list(csv.reader(stream))[1:]}

    def boot(label, verify=None):
        app_port, management_port = port(), port()
        while app_port == management_port:
            management_port = port()
        origin = f"http://127.0.0.1:{app_port}"
        management = f"http://127.0.0.1:{management_port}"
        cmd = ["java", "-Xmx512m", "-XX:ActiveProcessorCount=2", "-Dfile.encoding=UTF-8", "-jar", str(jar),
               "--server.address=127.0.0.1", f"--server.port={app_port}",
               f"--management.server.port={management_port}", "--management.server.address=127.0.0.1",
               "--management.endpoints.web.exposure.include=health,shutdown",
               "--management.endpoint.shutdown.access=unrestricted",
               "--management.endpoint.health.probes.enabled=true", f"--spring.datasource.url={jdbc}",
               "--observability.metrics.query-source=sql", "--observability.metrics.cache.enabled=false",
               "--observability.alerts.scheduler-enabled=false", "--observability.demo.seed-business-events=false",
               "--spring.data.redis.port=1"]
        report = {"label": label, "command": cmd, "startUnix": time.time(),
                  "appPort": app_port, "managementPort": management_port,
                  "dbBefore": sha(db) if db.exists() else None}
        records["boots"].append(report)
        no_proxy = urllib.request.build_opener(urllib.request.ProxyHandler({}))
        with (out / f"{label}.log").open("wb") as log:
            proc = subprocess.Popen(cmd, cwd=out, env=env, stdout=log, stderr=subprocess.STDOUT,
                                    creationflags=subprocess.CREATE_NO_WINDOW)
            report["pid"] = proc.pid
            try:
                deadline = time.monotonic() + 60
                while time.monotonic() < deadline and proc.poll() is None:
                    try:
                        status, _ = request(no_proxy, management, "/actuator/health/readiness",
                                            headers={"Authorization": ops_auth})
                        if status == 200:
                            break
                    except (urllib.error.URLError, TimeoutError):
                        pass
                    time.sleep(.3)
                else:
                    raise AssertionError(f"{label}: backend unavailable, inspect {label}.log")
                if verify:
                    verify(label, origin)
            finally:
                try:
                    report["shutdownHttp"], _ = request(no_proxy, management, "/actuator/shutdown",
                                                        b"{}", {"Content-Type": "application/json",
                                                                "Authorization": ops_auth})
                    proc.wait(timeout=20)
                except (urllib.error.URLError, TimeoutError, subprocess.TimeoutExpired):
                    proc.terminate()
                    proc.wait(timeout=10)
                report["exit"] = proc.returncode
                report["endUnix"] = time.time()
                report["dbAfter"] = sha(db) if db.exists() else None
                report["portsReleased"] = []
                for checked_port in (app_port, management_port):
                    with socket.socket() as sock:
                        sock.settimeout(1)
                        report["portsReleased"].append(sock.connect_ex(("127.0.0.1", checked_port)) != 0)
        assert report["shutdownHttp"] == 200 and report["exit"] == 0 and all(report["portsReleased"]), report

    allowed = {"mbank-demo", "mobile-bank-jiuwen-java"}
    foreign, manual = "b759-foreign", "b759-manual"
    seeded = {"jiuwen-operator": "OPERATOR", "jiuwen-viewer": "VIEWER", "jiuwen-auditor": "AUDITOR"}
    read_perms = {"OBS_TRACE_READ", "OBS_SESSION_READ", "OBS_LOG_READ", "OBS_METRICS_READ"}
    foreign_trace = "be59" * 8
    unknown_trace = "0000" * 8

    def verify_auth(label, origin, *, legacy):
        evidence = []
        try:
            for user in (*seeded, "b759-sentinel", "b759-no-read"):
                client = urllib.request.build_opener(urllib.request.ProxyHandler({}),
                                                       urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar()))
                status, body = request(client, origin, "/api/v1/auth/csrf")
                assert status == 200
                token = json.loads(body)["data"]["token"]
                status, _ = request(client, origin, "/api/v1/auth/login",
                                    urllib.parse.urlencode({"username": user, "password": pw}).encode(),
                                    {"Content-Type": "application/x-www-form-urlencoded", "X-XSRF-TOKEN": token})
                evidence.append({"user": user, "path": "/api/v1/auth/login", "status": status})
                assert status == 200, (user, status)

                def get(path, expected):
                    actual, body = request(client, origin, path)
                    response = json.loads(body)
                    evidence.append({"user": user, "path": path, "status": actual, "response": response})
                    assert actual == expected, (user, path, expected, actual, response)
                    return response

                me = get("/api/v1/auth/me", 200)["data"]
                scopes = set(me["readableSystemKeys"])
                perms = set(me["permissions"])
                if user in seeded:
                    assert read_perms <= perms, (user, perms)
                    assert (allowed | {foreign, manual} <= scopes if legacy else
                            scopes == (allowed | ({manual} if user == "jiuwen-operator" else set()))), (user, scopes)
                    for system in sorted(allowed):
                        get(f"/api/v1/traces?systemKey={system}", 200)
                    for endpoint in ("traces", "sessions", "logs", "metrics/history"):
                        get(f"/api/v1/{endpoint}?systemKey={foreign}", 200 if legacy else 403)
                    detail = get(f"/api/v1/traces/{foreign_trace}", 200 if legacy else 404)
                    absent = get(f"/api/v1/traces/{unknown_trace}", 404)
                    if not legacy:
                        assert detail == absent, (detail, absent)
                    if user == "jiuwen-operator":
                        get(f"/api/v1/traces?systemKey={manual}", 200)
                elif user == "b759-sentinel":
                    assert scopes == {foreign} and read_perms <= perms, (scopes, perms)
                    get(f"/api/v1/traces/{foreign_trace}", 200)
                else:
                    assert not read_perms.intersection(perms), perms
                    get("/api/v1/traces?systemKey=mbank-demo", 403)
                    get(f"/api/v1/traces/{foreign_trace}", 403)
        finally:
            save(out / f"{label}-http.json", evidence)

    try:
        boot("bootstrap")
        fixture = out / "fixture.sql"
        fixture_sql = []
        for username, role in (*seeded.items(), ("b759-sentinel", "VIEWER"), ("b759-no-read", None)):
            fixture_sql.append(
                f"""INSERT INTO auth_user (username,display_name,password_hash,enabled,must_change_password,
                     failed_attempts,auth_version,password_changed_at,created_at,updated_at,version)
                    SELECT '{username}','{username}',password_hash,TRUE,FALSE,0,0,
                           CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0
                    FROM auth_user WHERE username='b759-admin';""")
            if role:
                fixture_sql.append(
                    f"""INSERT INTO auth_user_role (user_id,role_id)
                        SELECT u.id,r.id FROM auth_user u JOIN auth_role r ON r.code='{role}'
                        WHERE u.username='{username}';""")
        for system in sorted((allowed - {"mbank-demo"}) | {foreign, manual}):
            fixture_sql.append(
                f"""INSERT INTO obs_system (system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at)
                    SELECT '{system}','{system}','ACTIVE','legacy-default-v1','[]',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP
                    WHERE NOT EXISTS (SELECT 1 FROM obs_system WHERE system_key='{system}');""")
        for user, system, actor in (("jiuwen-operator", manual, "human-admin"),
                                    ("jiuwen-viewer", "mbank-demo", "human-admin"),
                                    ("b759-sentinel", foreign, "manual-seed"),
                                    ("b759-no-read", "mbank-demo", "human-admin")):
            fixture_sql.append(
                f"""INSERT INTO obs_user_system_scope (user_id,system_key,granted_by,created_at)
                    SELECT id,'{system}','{actor}',CURRENT_TIMESTAMP FROM auth_user WHERE username='{user}';""")
        fixture_sql.append(
            f"""INSERT INTO spans (trace_id,span_id,system_key,operation_name,kind,start_time,end_time,duration_ms,status_code)
                VALUES ('{foreign_trace}','1111111111111111','{foreign}','b759-positive','OTHER',
                        CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0,'OK');""")
        fixture.write_text("\n".join(fixture_sql), encoding="utf-8")
        run_sql(fixture)
        original = read_scopes("fixture-scopes")
        run_sql(old_sql)
        overgrant = read_scopes("legacy-scopes")
        assert original.items() <= overgrant.items()
        assert all(overgrant[(user, foreign)][0] == "manual-seed" for user in seeded)
        boot("legacy", lambda label, origin: verify_auth(label, origin, legacy=True))
        if args.legacy_only:
            records.update(result="OVERGRANT_REPRODUCED")
            return

        expected = {key: val for key, val in overgrant.items()
                    if key[0] not in seeded or key[1] in allowed or val[0] != "manual-seed"}
        run_sql(policy)
        first = read_scopes("restart-1-scopes")
        assert first == expected and original.items() <= first.items(), first
        boot("restart-1", lambda label, origin: verify_auth(label, origin, legacy=False))

        run_sql(policy)
        second = read_scopes("restart-2-scopes")
        assert second == first, (first, second)
        boot("restart-2", lambda label, origin: verify_auth(label, origin, legacy=False))
        assert read_scopes("final-scopes") == first
        records.update(removed=len(overgrant) - len(first), finalGrantRows=len(first), result="PASS")
    finally:
        records["sha256"].update(finalDb=sha(db) if db.exists() else None, jarAfter=sha(jar),
                                 policyAfter=sha(policy) if policy.exists() else None)
        save(out / "receipt.json", records)


if __name__ == "__main__":
    main()
