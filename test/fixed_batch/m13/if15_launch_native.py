"""Windows I/O for the separately authorized IF15 launcher."""

from contextlib import contextmanager
import datetime as dt
import http.cookiejar
import importlib.util
import json
import os
from pathlib import Path
import re
import secrets
import subprocess
import sys
import time
from urllib import parse, request
from uuid import UUID

import m13_runtime as rt
import run_if15_launch as launch
import run_if15_link as link
from delivery import Client, Grant, LoopbackHTTP, Point, Scope

REPO = link.ADAPTER.parents[1]
RELEASE = REPO / "tmp/test/releases" / link.RELEASE
MANIFEST = REPO / "docs/tests/observability/evidence" / link.RELEASE / "m14-artifact-freeze.json"
SUBMIT_CUT = 73


def now():
    return dt.datetime.now(dt.timezone.utc)


def guard_module():
    """Load only the sealed 45 implementation, without writing bytecode there."""
    index = launch.GUARD_ROOT / "index.json"
    path = launch.GUARD_ROOT / "guard.py"
    launch.require(rt.sha256_file(index) == link.GUARD_SHA
                   and rt.sha256_file(path) == launch.GUARD_CODE_SHA, "GUARD_PIN")
    spec = importlib.util.spec_from_file_location("if15_guard45", path)
    module = importlib.util.module_from_spec(spec)
    sys.dont_write_bytecode = True
    spec.loader.exec_module(module)
    return module


class NativeAccess:
    def __init__(self):
        self._guard = None

    @property
    def guard(self):
        if self._guard is None:
            self._guard = guard_module()
        return self._guard

    def now(self):
        return now()

    def read_launch(self, batch, sha):
        return self.guard.locked_json(self.guard.APPROVALS / batch / "launch.json", sha)

    def read_guard(self, batch, approval_sha, armed_sha):
        plan, directory = self.guard.load_plan(batch, approval_sha)
        self.guard.secure_artifacts(plan)
        return plan, self.guard.locked_json(directory / "armed.json", armed_sha)

    def verify_code(self, pins):
        launch.require(all(self.guard.plain_path(REPO / p, "file")
                           and rt.sha256_file(REPO / p) == sha for p, sha in pins.items()), "CODE_DRIFT")

    def check_stop(self, run, evidence):
        plan, armed = self.read_guard(run.batch, run.guard_sha, run.armed_sha)
        try:
            self.guard.validate_evidence(plan, armed, evidence, run.guard_sha)
        except self.guard.Blocked as exc:
            raise link.GateError(str(exc)) from None


def frozen():
    launch.require(rt.sha256_file(MANIFEST) == link.MANIFEST_SHA, "FREEZE_PIN")
    manifest = rt.load_manifest(RELEASE, MANIFEST)
    artifacts = rt.verify_frozen_artifacts(RELEASE, manifest)
    dependencies = rt.pinned_deps_record()
    launch.require(manifest["releaseId"] == link.RELEASE and len(artifacts) == 68
                   and len(dependencies) == 10 and dependencies == manifest["pinnedDependencies"],
                   "FREEZE_CONTENT")
    return {"artifacts": artifacts, "dependencies": dependencies}


def profile(run, stage, writer, scrape):
    ports = run.proposal["ports"]
    result = dict(run.proposal["profile"])
    result.update({
        "OBS_REDIS_HOST": "127.0.0.1", "OBS_REDIS_PORT": str(ports["redis"]),
        "OBS_METRIC_QUERY_SOURCE": "sql",
        "OBS_PROMETHEUS_URL": result["observability.metrics.prometheus.base-url"],
        "observability.metrics.fixed-batch.enabled": "false",
    })
    if stage == "if15-live":
        result.update({
            "SPRING_PROFILES_ACTIVE": "m1-committed,m1-online",
            "OBS_TREND_PORT": str(ports["trend"]), "OBS_TREND_CREDENTIAL": scrape,
            "OBS_INGEST_WRITERS": launch.digest(writer.encode()) + ":m1-a:m1a",
            "OBS_INGEST_SYSTEMS": "m1-a", "OBS_INGEST_TOKEN": "",
            "observability.m1.system": "m1-a", "observability.m1.producers": "m1a",
        })
    return result


def verify_env(run, expected, env):
    ports = run.proposal["ports"]
    launch.require(all(env.get(k) == v for k, v in expected.items()), "FINAL_PROFILE")
    launch.require((env.get("SERVER_ADDRESS"), env.get("MANAGEMENT_SERVER_ADDRESS"),
                    env.get("SERVER_PORT"), env.get("MANAGEMENT_SERVER_PORT"))
                   == ("127.0.0.1", "127.0.0.1", str(ports["http"]), str(ports["management"])),
                   "FINAL_BIND")
    normalized = lambda key: re.sub(r"[^a-z0-9]", "", key.lower())
    for key in env.keys() - expected.keys():
        label = normalized(key)
        if label in {"javatooloptions", "jdkjavaoptions", "javaoptions", "springapplicationjson"} or label.startswith(
                ("springconfig", "springdatasource", "springdataredis", "observabilitymetrics",
                 "obstrend", "obsingest", "observabilitym1", "springprofiles")):
            raise link.GateError("FINAL_OVERRIDE")


def collector_config(run):
    ports = run.proposal["ports"]
    # A lane of the reviewed frozen Collector config. Only service endpoints
    # change, and B is absent from extensions, receivers, exporters and pipelines.
    return f"""extensions:
  bearertokenauth/a:
    token: "${{env:EDGE_A}}"
receivers:
  otlp/a:
    protocols:
      http:
        endpoint: 127.0.0.1:{ports['collector_a']}
        auth:
          authenticator: bearertokenauth/a
exporters:
  otlp_http/a:
    endpoint: http://127.0.0.1:{ports['http']}
    headers:
      Authorization: "Bearer ${{env:WRITER_A}}"
    compression: none
    encoding: proto
    sending_queue:
      enabled: false
    retry_on_failure:
      enabled: false
service:
  extensions: [bearertokenauth/a]
  telemetry:
    metrics:
      readers:
        - pull:
            exporter:
              prometheus:
                host: 127.0.0.1
                port: {ports['collector_metrics']}
  pipelines:
    metrics/a:
      receivers: [otlp/a]
      exporters: [otlp_http/a]
"""


INIT_SQL = """insert into obs_system(system_key,display_name,status,mapping_profile,resource_service_names,created_at,updated_at) values('m1-a','A','ACTIVE','legacy-default-v1','["m1a"]',now(),now());
insert into obs_system_producer(producer,system_key,created_at) values('m1a','m1-a',now());
insert into auth_role(code,name,description,system_role,version,created_at,updated_at) values('DIAG_SCOPED','Scoped diagnostics','IF15 reader',false,0,now(),now());
insert into auth_role_permission(role_id,permission_code) select id,'OBS_ADMIN_DIAGNOSTICS' from auth_role where code='DIAG_SCOPED';"""


ROSTER_SQL = """select id,username,enabled from auth_user order by id;
select u.username,r.code from auth_user_role a join auth_user u on a.user_id=u.id join auth_role r on a.role_id=r.id order by u.username,r.code;
select u.username,s.system_key from obs_user_system_scope s join auth_user u on s.user_id=u.id order by u.username,s.system_key;"""
SEED_SQL = ("select state,cutoff_user_id from obs_migration_state "
            "where migration_key='system-scope-v1';")


def roster(raw, reader):
    rows = [line.rstrip("|").split("|") for line in raw.splitlines() if line.strip()]
    users = rows[:2]
    launch.require(len(rows) == 5 and all(len(row) == 3 and row[2].lower() == "true" for row in users)
                   and {r[1] for r in users} == {"r2bootstrap", reader}
                   and {tuple(r) for r in rows[2:4]} == {
                       ("r2bootstrap", "SUPER_ADMIN"), (reader, "DIAG_SCOPED")}
                   and rows[4] == [reader, "m1-a"], "OWNER_ROSTER")
    by_name = {r[1]: int(r[0]) for r in users}
    return [{"label": label, "id": by_name[name], "usernameSha": launch.digest(name.encode()),
             "registeredAt": now().isoformat()} for label, name in (
                 ("bootstrap", "r2bootstrap"), ("reader", reader))]


class NoRedirect(request.HTTPRedirectHandler):
    def redirect_request(self, *args, **kwargs):
        return None


def reader_session(port, username, password):
    jar = http.cookiejar.CookieJar()
    opener = request.build_opener(request.ProxyHandler({}), NoRedirect(), request.HTTPCookieProcessor(jar))
    base = f"http://127.0.0.1:{port}/api/v1/auth/"

    def fetch(path, body=None, headers=None):
        with opener.open(request.Request(base + path, body, headers or {}), timeout=8) as response:
            launch.require(response.status == 200, "READER_HTTP")
            value = json.loads(response.read(65537))
            launch.require(value.get("code") == 0, "READER_AUTH")
            return value["data"]

    csrf = fetch("csrf")
    launch.require(csrf["headerName"].lower() in ("x-xsrf-token", "x-csrf-token"), "CSRF_HEADER")
    payload = parse.urlencode({"username": username, "password": password}).encode()
    fetch("login", payload, {csrf["headerName"]: csrf["token"],
                             "Content-Type": "application/x-www-form-urlencoded"})
    current = fetch("me")
    launch.require(current["username"] == username and current["roles"] == ["DIAG_SCOPED"]
                   and current["permissions"] == ["OBS_ADMIN_DIAGNOSTICS"]
                   and current["readableSystemKeys"] == ["m1-a"], "READER_GRANT")
    sessions = [c.value for c in jar if c.name == "OBSSESSION" and c.domain == "127.0.0.1"]
    launch.require(len(sessions) == 1, "READER_COOKIE")
    return sessions[0], {key: current[key] for key in (
        "id", "roles", "permissions", "readableSystemKeys", "systemScopeRevision")}


def query(run, session, system, event):
    return LoopbackHTTP().request(run.base, "GET", link.RECEIPT_PATH + "?" + parse.urlencode(
        dict(system=system, producer="m1a", event=event)), {"Cookie": "OBSSESSION=" + session}, None)


def write_record(path, value):
    with path.open("xb") as stream:
        body = (json.dumps(value, indent=2, allow_nan=False) + "\n").encode()
        stream.write(body)
        stream.flush()
        os.fsync(stream.fileno())
    return launch.digest(body)


def powershell(code, values=None):
    executable = Path(os.environ["SYSTEMROOT"]) / "System32/WindowsPowerShell/v1.0/powershell.exe"
    return subprocess.check_output(
        [str(executable), "-NoProfile", "-NonInteractive", "-Command", "$ErrorActionPreference='Stop'\n" + code],
        env=dict(rt.isolated_env(), **(values or {})), timeout=20,
    ).decode("ascii")


def secure_private_directory(path):
    verified = powershell("""
$path = $env:IF15_PRIVATE_DIRECTORY
$sid = [Security.Principal.WindowsIdentity]::GetCurrent().User
$acl = [Security.AccessControl.DirectorySecurity]::new()
$acl.SetOwner($sid)
$acl.SetAccessRuleProtection($true, $false)
$rule = [Security.AccessControl.FileSystemAccessRule]::new(
    $sid, 'FullControl', 'ContainerInherit,ObjectInherit', 'None', 'Allow')
$acl.AddAccessRule($rule)
Set-Acl -LiteralPath $path -AclObject $acl
$check = Get-Acl -LiteralPath $path
$rules = @($check.GetAccessRules($true,$true,[Security.Principal.SecurityIdentifier]))
if (!$check.AreAccessRulesProtected -or $check.GetOwner([Security.Principal.SecurityIdentifier]) -ne $sid -or
    $rules.Count -ne 1 -or $rules[0].IdentityReference -ne $sid -or $rules[0].AccessControlType -ne 'Allow' -or
    $rules[0].FileSystemRights -ne 'FullControl') { exit 8 }
'PRIVATE'
""", {"IF15_PRIVATE_DIRECTORY": str(path)})
    launch.require(verified.strip() == "PRIVATE", "PRIVATE_DIRECTORY_ACL")


def check_ownership(reserved, expected, listeners):
    owned = set(expected.values())
    seen = set()
    for protocol, address, port, pid in listeners:
        if port in reserved or pid in owned:
            launch.require(protocol == "tcp" and address == "127.0.0.1" and expected.get(port) == pid,
                           "LISTENER_OWNERSHIP")
            seen.add(port)
    return seen == set(expected)


def listeners():
    rows = powershell("""
Get-NetTCPConnection -State Listen | ForEach-Object {
    "tcp;$($_.LocalAddress);$($_.LocalPort);$($_.OwningProcess)"
}
Get-NetUDPEndpoint | ForEach-Object {
    "udp;$($_.LocalAddress);$($_.LocalPort);$($_.OwningProcess)"
}
""")
    return [(protocol, address, int(port), int(pid)) for protocol, address, port, pid in
            (row.split(";") for row in rows.splitlines())]


def scope_for(run):
    def identity(label):
        return UUID(bytes=bytes.fromhex(launch.digest((label + run.nonce).encode())[:32]))
    return Scope("tenant-a", "m1-a", "app-a", "m1a", "if15-synthetic", identity("source"),
                 run.source_epoch, run.lease_epoch, identity("platform"), run.base + 5, run.base,
                 "collector-a", "diag-scoped", ("model-a",))


def worker(run, phase, frame):
    """Used inside distinct OS processes. Credentials arrive on stdin only."""
    directory = run.root / launch.STATE_REL
    scope = scope_for(run)
    link.check_binding(run.proposal, scope, directory)
    service_grant = Grant(scope, frame["edge"], frame["session"])
    client = Client(scope, directory, lambda: service_grant, enabled=True, create=phase == "submit")
    witness = lambda name, data: write_record(run.root / "C" / (name + ".json"), data)
    if phase == "submit":
        at = frame["at"]
        point = Point(1, 1, 1, UUID(int=1045), at - 1_000_000_000, at, "input", "model-a", 11)
        link.submit(client, (point,), run.encoding, witness)
        return
    pending = client.snapshot()
    launch.require(pending == json.loads((run.root / "C/after-summary.json").read_bytes()),
                   "COLD_PENDING_DRIFT")
    witness("after-cold-open", pending)
    launch.require(link.reconcile_once(client, witness, "after-readback") == 1, "NO_CONFIRMATION")
    link.verify_confirmed(client, 1, witness)
    row, = client.snapshot()["positions"]
    status, raw = query(run, frame["session"], "m1-a", row["event"])
    launch.require(status == 200, "RECEIPT_READBACK")
    history = json.loads(raw)
    launch.require(set(history) == {"data"} and len(history["data"]) == 1, "RECEIPT_HISTORY")
    result, = history["data"]
    launch.require(result == {
        "receipt_id": row["receipt_id"], "producer": "m1a", "event_id": row["event"],
        "point_no": 0, "source_version": row["version"], "seq_no": row["seq"],
        "outcome": "COMMITTED", "reason": "", "revision": row["rev"], "digest": row["platform_sha"],
    }, "RECEIPT_DRIFT")
    witness("receipt", result)


def worker_entry(batch, phase):
    try:
        launch.require(phase in ("submit", "reconcile"), "WORKER_PHASE")
        access = NativeAccess()
        run = launch.admit(batch, access, launch.REVIEWED_LAUNCH)
        claim = run.root / "C" / (phase + "-claimed.json")
        launch.require(access.guard.plain_path(claim, "file")
                       and json.loads(claim.read_bytes())["nonce"] == run.nonce, "WORKER_CLAIM")
        write_record(claim.with_name(phase + "-started.json"), {"pid": os.getpid()})
        frame = json.loads(sys.stdin.buffer.read(4097))
        launch.keys(frame, "edge session at", "WORKER_FRAME")
        worker(run, phase, frame)
        if phase == "submit":
            marker = claim.with_name("submit-cut-ready.json")
            write_record(marker, {"pid": os.getpid(), "pendingSha256":
                                  rt.sha256_file(claim.with_name("after-summary.json"))})
            os._exit(SUBMIT_CUT)
    except Exception as exc:
        print(str(exc) if isinstance(exc, link.GateError) else type(exc).__name__, file=sys.stderr)
        return 1
    return 0


class NativeRuntime:
    def __init__(self, access):
        self.access = access
        self.directory = None
        self.support = {}
        self.backend = None
        self.owners = []

    @contextmanager
    def exclusive(self, run):
        import ctypes
        from ctypes import wintypes

        dll = ctypes.WinDLL("kernel32", use_last_error=True)
        dll.CreateMutexW.argtypes = [wintypes.LPVOID, wintypes.BOOL, wintypes.LPCWSTR]
        dll.CreateMutexW.restype = wintypes.HANDLE
        dll.CloseHandle.argtypes = [wintypes.HANDLE]
        handle = dll.CreateMutexW(None, False, r"Global\Codex.IF15.IsolatedRuntime")
        existing = ctypes.get_last_error() == 183
        launch.require(handle, "RUN_MUTEX")
        try:
            launch.require(not existing, "RUN_IN_PROGRESS")
            yield
        finally:
            dll.CloseHandle(handle)

    def preflight(self, run):
        guard = self.access.guard
        launch.require(guard.plain_path(launch.ROOTS, "directory") and not os.path.lexists(run.root),
                       "RUN_ROOT")
        guard.os_stopped(run.reserved, [])
        self.frozen = frozen()

    def open_run(self, run):
        run.root.mkdir()
        self.directory = run.root / "C"
        self.directory.mkdir()
        self.db = run.root / launch.DB_REL
        self.record(run, "admission", {"batch": run.batch, "launchSha256": run.launch_sha,
                                      "approvalSha256": run.guard_sha, "encoding": run.encoding,
                                      "ports": run.reserved, "candidate": self.frozen})
        private_dir = run.root / launch.STATE_REL
        try:
            private_dir.mkdir()
            secure_private_directory(private_dir)
        except Exception as exc:
            self.record(run, "setup-blocked", {"stage": "private-directory", "error": type(exc).__name__})
            raise

    def record(self, run, name, data):
        return write_record(self.directory / (name + ".json"), data)

    def start_process(self, label, command, env, pipe=False):
        launch.require(label not in self.support, "PROCESS_REUSE")
        stamp = now().isoformat()
        with (self.directory / (label + ".log")).open("xb") as log:
            process = subprocess.Popen(command, cwd=self.directory, env=env,
                                       stdin=subprocess.PIPE if pipe else subprocess.DEVNULL,
                                       stdout=log, stderr=subprocess.STDOUT)
        self.support[label] = (process, stamp)
        return process

    def wait_listener(self, process, port):
        for _ in range(60):
            launch.require(process.poll() is None, "SUPPORT_EXIT")
            if rt.port_open(port):
                return
            time.sleep(.25)
        raise link.GateError("SUPPORT_LISTENER")

    def confirm_listeners(self, run, expected):
        for _ in range(6):
            if check_ownership(run.reserved, expected, listeners()):
                return
            time.sleep(.25)
        raise link.GateError("LISTENER_MISSING")

    def backend_context(self, run, stage, writer, scrape):
        ports = run.proposal["ports"]
        env = profile(run, stage, writer, scrape)
        return rt.run_backend(RELEASE, self.directory, self.db, stage, ports["http"],
                              ports["management"], ports["redis"], ports["prometheus"], env,
                              tracked_manifest=MANIFEST, isolated=True,
                              validate_env=lambda result: verify_env(run, env, result))

    def provision(self):
        seed = rt.run_sql(RELEASE, self.db, SEED_SQL).strip().rstrip("|").split("|")
        launch.require(len(seed) == 2 and seed[0] == "COMPLETED" and seed[1].isdigit(),
                       "SCOPE_SEED_PHASE")
        rt.run_sql(RELEASE, self.db, INIT_SQL)
        reader, password = rt.create_user(RELEASE, self.db, ["m1-a"], "DIAG_SCOPED", "if15diag")
        self.owners = roster(rt.run_sql(RELEASE, self.db, ROSTER_SQL), reader)
        launch.require(self.owners[1]["id"] > int(seed[1]), "READER_IN_SEED_CUTOFF")
        write_record(self.directory / "scope-seed.json", {
            "state": seed[0], "cutoff": int(seed[1]), "owners": self.owners,
        })
        return reader, password

    def start(self, run):
        ports = run.proposal["ports"]
        redis_dir = self.directory / "redis"
        redis_dir.mkdir()
        redis = self.start_process("redis", [
            str(rt.REDIS_EXE), "--port", str(ports["redis"]), "--bind", "127.0.0.1",
            "--save", "", "--appendonly", "no", "--dir", str(redis_dir),
        ], rt.isolated_env())
        self.wait_listener(redis, ports["redis"])
        expected = {ports["redis"]: redis.pid}
        self.confirm_listeners(run, expected)
        with self.backend_context(run, "if15-init", "", ""):
            pass
        reader, password = self.provision()
        writer, scrape, self.edge = (secrets.token_hex(32) for _ in range(3))
        backend = self.backend_context(run, "if15-live", writer, scrape)
        live_process, _ = backend.__enter__()
        self.backend = backend
        expected.update({ports[name]: live_process.pid for name in ("http", "management", "trend")})
        self.confirm_listeners(run, expected)
        self.session, claims = reader_session(ports["http"], reader, password)
        launch.require(claims["id"] == self.owners[1]["id"], "READER_ID")
        status, data = query(run, self.session, "m1-a", "if15-authorization-probe")
        denied, _ = query(run, self.session, "if15-outside", "if15-authorization-probe")
        launch.require(status == 200 and json.loads(data) == {"data": []} and denied == 403,
                       "READ_SCOPE")
        self.record(run, "reader", dict(claims, allowed=status, denied=denied))
        config = self.directory / "collector-a.yaml"
        with config.open("x", encoding="utf-8", newline="\n") as stream:
            stream.write(collector_config(run))
        collector = self.start_process("collector", [str(RELEASE / "tools/collector.exe"),
                                       "--config", str(config)],
                                       dict(rt.isolated_env(), EDGE_A=self.edge, WRITER_A=writer))
        self.wait_listener(collector, ports["collector_a"])
        self.wait_listener(collector, ports["collector_metrics"])
        expected.update({ports[name]: collector.pid for name in ("collector_a", "collector_metrics")})
        self.confirm_listeners(run, expected)
        self.record(run, "listener-owners", expected)

    def client_round(self, run):
        entry = ("import sys;sys.path.insert(0,sys.argv[1]);"
                 "from if15_launch_native import worker_entry;"
                 "raise SystemExit(worker_entry(sys.argv[2],sys.argv[3]))")
        for phase in ("submit", "reconcile"):
            self.record(run, phase + "-claimed", {"nonce": run.nonce})
            process = self.start_process(phase, [sys.executable, "-B", "-I", "-S", "-X", "utf8", "-c",
                                         entry, str(Path(__file__).parent), run.batch, phase],
                                         rt.isolated_env(), pipe=True)
            process.communicate(json.dumps({"edge": self.edge, "session": self.session,
                                            "at": time.time_ns()}).encode(), timeout=45)
            stamp = now().isoformat()
            self.record(run, phase + "-exited", {"pid": process.pid, "exit": process.returncode,
                                                "observedAt": stamp})
            expected = SUBMIT_CUT if phase == "submit" else 0
            launch.require(process.returncode == expected
                           and json.loads((self.directory / (phase + "-started.json")).read_bytes())
                           == {"pid": process.pid}, "CLIENT_PHASE_EXIT")
            if phase == "submit":
                proof = json.loads((self.directory / "submit-cut-ready.json").read_bytes())
                launch.require(proof == {"pid": process.pid, "pendingSha256":
                               rt.sha256_file(self.directory / "after-summary.json")}, "CLIENT_CUT_PROOF")

    def stop(self, run):
        failures, support, exits = [], [], []
        # Stop children first, then the ingress, then the backend, then Redis.
        def stop_support(label):
            if label not in self.support:
                return
            process, start = self.support[label]
            expected_running = label in ("redis", "collector")
            observed_exit = process.poll()
            try:
                if observed_exit is None:
                    process.terminate()
                    try:
                        process.wait(timeout=12)
                    except subprocess.TimeoutExpired:
                        process.kill()
                        process.wait(timeout=12)
                        failures.append(label + "-forced")
                elif expected_running:
                    failures.append(label + "-early")
            except Exception:
                failures.append(label + "-exit")
            finally:
                support.append({"stage": label, "pid": process.pid, "launchAt": start,
                                "exitAt": now().isoformat(), "exit": process.returncode,
                                "alreadyExited": observed_exit is not None})

        for label in ("reconcile", "submit", "collector"):
            stop_support(label)
        if self.backend is not None:
            try:
                self.backend.__exit__(None, None, None)
            except Exception:
                failures.append("if15-live-exit")
        stop_support("redis")
        for stage in launch.STAGES:
            try:
                meta = json.loads((self.directory / (stage + ".meta.json")).read_bytes())
                launch.require(meta["runId"] == stage and meta["releaseId"] == link.RELEASE
                               and meta["verifiedFrozenFileCount"] == 68 and meta["postHashesMatch"]
                               and meta["portClosedAfterExit"] and not meta["stopError"]
                               and Path(meta["dbDir"]) == self.db, "BACKEND_EVIDENCE")
                exits.append({"stage": stage, "pid": meta["pid"], "exit": meta["exitCode"],
                              "launchAt": meta["startTs"], "exitAt": meta["endTs"]})
            except Exception:
                failures.append(stage + "-meta")
        support.reverse()
        try:
            self.access.guard.os_stopped(run.reserved, [x["pid"] for x in exits + support])
            launch.require(frozen() == self.frozen, "CANDIDATE_CHANGED")
        except Exception:
            failures.append("postflight")
        self.record(run, "stop-observations", {"exits": exits, "support": support, "failures": failures})
        return {"exits": exits, "support": support, "owners": self.owners,
                "observedAt": now().isoformat(), "stopped": not failures}
