"""Run ORIGINAL Studio backend only, fresh local databases, no Studio frontend/LLM.

Uses an explicitly supplied Studio Python (dependency runtime only). Archives a
fixed upstream HEAD plus individually reviewed working-tree overlays; imports
must resolve to that fresh archive. Evidence is signed per SP ledger criterion,
never a production OJ-STUDIO acceptance signature.
"""
import argparse
import base64
import copy
from contextlib import closing
import hashlib
import importlib.metadata
import json
import os
from pathlib import Path
import secrets
import shutil
import socket
import sqlite3
import subprocess
import sys
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
import zipfile

from studio_track_a_fixture import make_workflow, start_fixture

ROOT = Path(__file__).resolve().parents[2]


def sanitize(value):
    if isinstance(value, dict):
        return {k: "[REDACTED]" if any(x in k.lower() for x in ("token", "secret", "password", "authorization", "api_key")) else sanitize(v) for k, v in value.items()}
    if isinstance(value, list):
        return [sanitize(v) for v in value]
    return value


def free_port():
    with socket.socket() as sock:
        sock.bind(("127.0.0.1", 0))
        return sock.getsockname()[1]


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *args):
        return None


class Client:
    def __init__(self, base):
        self.base, self.token, self.journal = base, None, []
        self.opener = urllib.request.build_opener(urllib.request.ProxyHandler({}), NoRedirect())

    def request(self, path, payload=None, auth=True, content_type="application/json", timeout=30):
        data = json.dumps(payload).encode() if isinstance(payload, dict) else payload
        headers = {"Content-Type": content_type} if data is not None else {}
        if auth and self.token:
            headers["Authorization"] = "Bearer " + self.token
        try:
            with self.opener.open(urllib.request.Request(self.base + path, data=data, headers=headers), timeout=timeout) as response:
                status, text = response.status, response.read(2_000_001).decode("utf-8")
        except urllib.error.HTTPError as exc:
            status, text = exc.code, exc.read(2_000_001).decode("utf-8")
            exc.close()
        if len(text) > 2_000_000:
            raise RuntimeError("Unexpected oversized probe response")
        try:
            body = json.loads(text)
        except ValueError:
            body = text
        self.journal.append({"path": path, "status": status, "response": sanitize(body)})
        return status, body

    def ok(self, path, payload=None, **kwargs):
        status, body = self.request(path, payload, **kwargs)
        if status != 200 or isinstance(body, dict) and body.get("code", 200) != 200:
            raise AssertionError((path, status, sanitize(body)))
        return body

    def upload(self, flow, space_id, auth=True):
        boundary = "studio-track-a-" + secrets.token_hex(8)
        parts = []
        if space_id is not None:
            parts.append(f'--{boundary}\r\nContent-Disposition: form-data; name="space_id"\r\n\r\n{space_id}\r\n')
        parts.append(f'--{boundary}\r\nContent-Disposition: form-data; name="validate_strict"\r\n\r\ntrue\r\n')
        parts.append(f'--{boundary}\r\nContent-Disposition: form-data; name="file"; filename="readonly-v3.json"\r\nContent-Type: application/json\r\n\r\n{json.dumps(flow)}\r\n--{boundary}--\r\n')
        return self.request("/api/v1/workflows/import", "".join(parts).encode(), auth=auth, content_type="multipart/form-data; boundary=" + boundary)


def rows(db, sql, params=()):
    with closing(sqlite3.connect(db.as_uri() + "?mode=ro", uri=True)) as con:
        con.row_factory = sqlite3.Row
        return [dict(row) for row in con.execute(sql, params)]


def schema_fingerprint(db, table_sets, dialect):
    """Return dialect- and track-specific hashes of actual table/column metadata."""
    tracks = {}
    for track, table_names in sorted(table_sets.items()):
        tables = []
        for table_name in sorted(table_names):
            if not table_name.isidentifier():
                raise ValueError("Schema table names must be identifiers")
            columns = rows(db, "PRAGMA table_info(" + table_name + ")")
            if not columns:
                raise AssertionError("Actual required table absent: " + table_name)
            tables.append({
                "name": table_name,
                "columns": [{
                    "name": column["name"],
                    "type": column["type"],
                    "not_null": bool(column["notnull"]),
                    "default": column["dflt_value"],
                    "primary_key_order": column["pk"],
                } for column in columns],
            })
        fingerprint_basis = {"dialect": dialect, "track": track, "tables": tables}
        encoded = json.dumps(fingerprint_basis, sort_keys=True, separators=(",", ":"), ensure_ascii=False).encode("utf-8")
        tracks[track] = {"dialect": dialect, "tables": tables, "sha256": hashlib.sha256(encoded).hexdigest()}
    return {"dialect": dialect, "tracks": tracks}


def process_tree_rss_bytes(pid):
    """Read resident bytes for the probe-owned backend process and descendants."""
    import psutil

    root = psutil.Process(pid)
    processes = [root]
    processes.extend(root.children(recursive=True))
    total = 0
    for process in processes:
        try:
            total += process.memory_info().rss
        except psutil.NoSuchProcess:
            continue
    return total


class ResourcePeakSampler:
    def __init__(self, pid, interval_seconds=0.2):
        self.pid = pid
        self.interval_seconds = interval_seconds
        self.samples = []
        self.sample_errors = 0
        self._stop = threading.Event()
        self._thread = threading.Thread(target=self._run, name="studio-resource-probe", daemon=True)

    def _sample(self):
        try:
            value = process_tree_rss_bytes(self.pid)
        except Exception:
            self.sample_errors += 1
            return
        if value > 0:
            self.samples.append(value)

    def _run(self):
        while not self._stop.is_set():
            self._sample()
            self._stop.wait(self.interval_seconds)

    def start(self):
        self._sample()
        self._thread.start()

    def stop(self):
        self._stop.set()
        self._thread.join(timeout=max(1.0, self.interval_seconds * 4))
        if self._thread.is_alive():
            self.sample_errors += 1
        return {
            "scope": "process_tree_rss",
            "interval_ms": int(self.interval_seconds * 1000),
            "sample_count": len(self.samples),
            "sample_error_count": self.sample_errors,
            "peak_rss_bytes": max(self.samples, default=0),
        }


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--upstream", type=Path, default=Path("D:/GitHub/agent-studio"))
    parser.add_argument("--out", type=Path, required=True)
    parser.add_argument("--reviewed-file", action="append", default=[], help="Explicit tracked upstream patch file to include; no untracked source")
    parser.add_argument("--sync-fresh", action="store_true", help="uv sync --frozen in NEW isolated source using supplied runtime lock")
    args = parser.parse_args()
    out = args.out.resolve()
    if not out.is_relative_to((ROOT / "tmp/test").resolve()) or out.exists():
        raise ValueError("Use a NEW run directory below workspace tmp/test")
    dirty = subprocess.check_output(["git", "-C", str(args.upstream), "status", "--porcelain"], text=True).splitlines()
    if any(line[:2] == "??" or line[3:] not in args.reviewed_file for line in dirty):
        raise ValueError("Unreviewed upstream dirty paths; refuse to run")
    version = importlib.metadata.version("openjiuwen")
    if version != "0.1.10":
        raise ValueError("Studio baseline requires openjiuwen==0.1.10, got " + version)
    out.mkdir(parents=True)
    archive = out / "source.zip"
    subprocess.run(["git", "-C", str(args.upstream), "archive", "HEAD", "-o", str(archive)], check=True)
    source = out / "source"
    with zipfile.ZipFile(archive) as z:
        z.extractall(source)
    patch_files = {}
    for relative in args.reviewed_file:
        original = (args.upstream / relative).resolve()
        target = (source / relative).resolve()
        if not original.is_relative_to(args.upstream.resolve()) or not target.is_relative_to(source) or not target.is_file():
            raise ValueError("Reviewed patch must be a tracked file inside the archive")
        shutil.copyfile(original, target)
        patch_files[relative] = hashlib.sha256(target.read_bytes()).hexdigest()
    backend = source / "backend"
    (backend / "logs/run").mkdir(parents=True)
    db_dir = out / "databases"
    db_dir.mkdir()
    env = os.environ.copy()
    # Do not inherit an arbitrary .env or existing database/source configuration.
    env.update(DB_TYPE="sqlite", SQLITE_DB_PATH=str(db_dir), AGENT_SQLITE_DB="agent.db", OPS_SQLITE_DB="ops.db",
               INDEX_MANAGER_TYPE="chroma", MEMORY_DATA_PATH=str(out / "chroma"), HOST="127.0.0.1",
               PYTHONPATH=str(backend), PYTHONUTF8="1", ANONYMIZED_TELEMETRY="false", VITE_ENABLE_NEW_AUTH="false",
               SECRET_KEY=secrets.token_hex(32), SERVER_AES_MASTER_KEY_ENV=base64.b64encode(secrets.token_bytes(32)).decode(),
               NO_PROXY="127.0.0.1,localhost")
    port = free_port()
    env["BACKEND_PORT"] = str(port)
    manifest = {"upstream_head": subprocess.check_output(["git", "-C", str(args.upstream), "rev-parse", "HEAD"], text=True).strip(),
                "archive_sha256": hashlib.sha256(archive.read_bytes()).hexdigest(), "sdk": version, "python": sys.version,
                "runtime": sys.executable, "source": str(backend), "env": {k: env[k] for k in ("DB_TYPE", "SQLITE_DB_PATH", "AGENT_SQLITE_DB", "OPS_SQLITE_DB", "INDEX_MANAGER_TYPE", "HOST", "BACKEND_PORT")},
                "reviewed_patch_files_sha256": patch_files,
                "frontend_started": False, "llm_used": False, "checks": [], "status": "RUNNING"}
    freeze = subprocess.run(["uv", "pip", "freeze", "--python", sys.executable], capture_output=True, text=True, check=True)
    # A manifest hash, not a dump of potentially credential-bearing dependency URLs.
    manifest["resolved_dependencies_sha256"] = hashlib.sha256(freeze.stdout.encode()).hexdigest()
    lock = Path(sys.executable).parents[2] / "uv.lock"
    manifest["runtime_lock_sha256"] = hashlib.sha256(lock.read_bytes()).hexdigest() if lock.exists() else None
    proc, fixture, client, resource_sampler = None, None, None, None
    log = (out / "backend.log").open("w", encoding="utf-8")
    runtime = sys.executable
    try:
        if args.sync_fresh:
            if not lock.is_file():
                raise ValueError("Fresh sync requires the verified isolated runtime lock")
            shutil.copyfile(lock, backend / "uv.lock")
            # Windows uv trampoline PE rewriting can be blocked by local policy;
            # stdlib venv creates a normal new environment without touching the old one.
            bootstrap = subprocess.run([sys.executable, "-m", "venv", "--without-pip", str(backend / ".venv")], cwd=backend, env=env, stdout=log, stderr=log, timeout=60)
            manifest["stdlib_venv_exit_code"] = bootstrap.returncode
            if bootstrap.returncode:
                raise AssertionError("Fresh stdlib venv creation failed")
            sync = subprocess.run(["uv", "sync", "--frozen", "--python", sys.executable], cwd=backend, env=env, stdout=log, stderr=log, timeout=180)
            manifest["uv_sync_exit_code"] = sync.returncode
            if sync.returncode:
                raise AssertionError("Isolated fresh uv sync failed")
            runtime = str(backend / ".venv" / ("Scripts/python.exe" if os.name == "nt" else "bin/python"))
            manifest["backend_runtime"] = runtime
            check = subprocess.run(["uv", "pip", "check", "--python", runtime], stdout=log, stderr=log, timeout=30)
            manifest["uv_pip_check_exit_code"] = check.returncode
            if check.returncode:
                raise AssertionError("Fresh installed dependency check failed")
        for name in ("agent", "ops"):
            completed = subprocess.run([runtime, "-m", "alembic", "-n", "alembic_sqlite_" + name, "stamp", "head"], cwd=backend, env=env, stdout=log, stderr=log, timeout=60)
            manifest["checks"].append({"stamp_fresh_db": name, "exit_code": completed.returncode})
            if completed.returncode:
                raise AssertionError("Fresh DB stamp failed: " + name)
        proc = subprocess.Popen([runtime, "main.py"], cwd=backend, env=env, stdout=log, stderr=log,
                                creationflags=subprocess.CREATE_NO_WINDOW if os.name == "nt" else 0)
        manifest["owned_pid"] = proc.pid
        resource_sampler = ResourcePeakSampler(proc.pid)
        resource_sampler.start()
        client = Client("http://127.0.0.1:" + str(port))
        # Cold start (table/index bootstrap) is environment-sensitive; a loaded
        # host can legitimately exceed a fixed 90s. Keep 90 as the default and
        # allow an explicit override without changing any other behavior.
        startup_timeout = float(os.environ.get("STUDIO_TRACK_A_STARTUP_TIMEOUT_SECONDS", "90"))
        deadline = time.monotonic() + startup_timeout
        while True:
            if proc.poll() is not None:
                raise AssertionError("Original backend exited " + str(proc.returncode))
            try:
                health = client.ok("/api/health", auth=False, timeout=2)
                break
            except (OSError, AssertionError):
                if time.monotonic() > deadline:
                    raise AssertionError("Original backend startup exceeded %.0f seconds" % startup_timeout)
                time.sleep(.5)
        manifest["health"] = health
        login = client.ok("/api/v1/auth/login", urllib.parse.urlencode({"username": "local-track-a-" + secrets.token_hex(4) + "@example.com", "password": secrets.token_hex(16)}).encode(), auth=False, content_type="application/x-www-form-urlencoded")
        client.token = login["access_token"]
        spaces = client.ok("/api/v1/spaces/")
        space_rows = spaces["data"]["space_list"]
        space_id = space_rows[0]["space_id"]
        fixture = start_fixture()
        base = "http://127.0.0.1:" + str(fixture.server_port)
        db = db_dir / "agent.db"
        table_sets = {
            "workflow": ("workflow_execution", "workflow_execution_details"),
            "agent": ("trace_summary", "trace_detail"),
        }
        manifest["schema_fingerprints"] = schema_fingerprint(db, table_sets, dialect="sqlite")
        for table in ("workflow_execution", "workflow_execution_details", "trace_summary", "trace_detail"):
            columns = rows(db, "PRAGMA table_info(" + table + ")")
            assert columns, "Actual required table absent: " + table
            manifest.setdefault("schema", {})[table] = columns
        flow = make_workflow(base, branch=True)
        for label, payload, sid, auth in (("no_auth", flow, space_id, False), ("no_space", flow, None, True), ("malformed_strict", {"schema": {"nodes": [], "edges": []}}, space_id, True)):
            status, body = client.upload(payload, sid, auth)
            assert status != 200 or body.get("code", 200) != 200, label + " unexpectedly accepted"
            manifest["checks"].append({"negative_import": label, "http": status, "code": body.get("code")})
        status, imported = client.upload(flow, space_id)
        assert status == 200 and imported["code"] == 200, sanitize(imported)
        wid = imported["data"]["workflow_id"]
        query = urllib.parse.urlencode({"space_id": space_id, "version": "draft"})
        converted = client.ok("/api/v1/workflows/" + wid + "?" + query)
        canvas_response = client.ok("/api/v1/workflows/canvas", {"workflow_id": wid, "space_id": space_id, "workflow_version": "draft"})
        canvas = canvas_response["data"]["workflow"]["schema"]
        canvas = json.loads(canvas) if isinstance(canvas, str) else canvas
        ids = {n["id"] for n in canvas["nodes"]}
        assert ids.isdisjoint({n["id"] for n in flow["schema"]["nodes"]})
        for edge in canvas["edges"]:
            assert edge["sourceNodeID"] in ids and edge["targetNodeID"] in ids
        for n in canvas["nodes"]:
            for branch in n["data"].get("branches", []):
                for condition in branch["conditions"]:
                    assert condition["left"]["content"][0] in ids
        manifest["imported"] = {"workflow_id": wid, "space_id": space_id, "version": "draft", "converted": converted}
        for amount, operation in ((99999, "review"), (1, "balance")):
            previous = len(fixture.records)
            sse = client.ok("/api/v1/execution/workflow", {"space_id": space_id, "id": wid, "version": "draft", "conversation_id": "not-a-db-session-key", "inputs": {"amount": amount}})
            assert isinstance(sse, str) and "TRACK_A_TERMINAL" in sse, "No real terminal marker in SSE"
            assert len(fixture.records) == previous + 1 and fixture.records[-1]["path"] == "/" + operation, "Unexpected actual HTTP branch"
            execution = rows(db, "SELECT * FROM workflow_execution WHERE workflow_id=? ORDER BY id DESC LIMIT 1", (wid,))[0]
            details = rows(db, "SELECT * FROM workflow_execution_details WHERE workflow_execution_id=?", (execution["id"],))
            assert execution["status"] == "finish" and execution["mode"] == 0
            assert execution["duration"] is not None and execution["duration"] >= 0
            http = [d for d in details if "HTTP" in d["component_type"].upper() and d["status"] == "finish"]
            assert len(http) == 1, "Need exactly one executed HTTP detail"
            manifest["checks"].append({"branch": operation, "execution": execution, "details": details, "fixture": fixture.records[-1]})
        for label, path in (("non_2xx", "/unavailable"), ("timeout", "/slow"), ("bad_url", "/balance")):
            failed_flow = make_workflow(base)
            failed_flow["name"] += "_" + label
            http = next(n for n in failed_flow["schema"]["nodes"] if n["type"] == "20")
            http["data"]["inputs"]["httpRequestParam"]["url"]["content"] = base + path if label != "bad_url" else "http://127.0.0.1:" + str(free_port()) + path
            status, imported = client.upload(failed_flow, space_id)
            assert status == 200 and imported["code"] == 200, sanitize(imported)
            failed_wid = imported["data"]["workflow_id"]
            client.ok("/api/v1/execution/workflow", {"space_id": space_id, "id": failed_wid, "version": "draft", "conversation_id": "failure_" + label, "inputs": {"amount": 1}})
            execution = rows(db, "SELECT * FROM workflow_execution WHERE workflow_id=? ORDER BY id DESC LIMIT 1", (failed_wid,))[0]
            details = rows(db, "SELECT * FROM workflow_execution_details WHERE workflow_execution_id=?", (execution["id"],))
            manifest["checks"].append({"http_failure": label, "execution": execution, "details": details})
            assert execution["status"] == "error" and execution["error_code"] and execution["fail_reason"], label + " not terminal error"
            assert any(d["error"] and d["error"] != "null" for d in details), label + " missing node error"
        # SP-H (1): a real SSE client abort mid-stream. The HTTP node points at the
        # 2s fixture route with this node's own timeout raised (schema max is 300),
        # and the abort is issued only after the run provably reaches the fixture,
        # so the disconnect happens while the execution is genuinely in flight.
        previous = len(fixture.records)
        abort_flow = make_workflow(base)
        abort_flow["name"] += "_sse_disconnect"
        abort_http = next(n for n in abort_flow["schema"]["nodes"] if n["type"] == "20")
        abort_http["data"]["inputs"]["httpRequestParam"]["url"]["content"] = base + "/slow"
        abort_http["data"]["inputs"]["httpRequestParam"]["advanced"]["timeout"] = 30
        status, imported = client.upload(abort_flow, space_id)
        assert status == 200 and imported["code"] == 200, sanitize(imported)
        abort_wid = imported["data"]["workflow_id"]
        abort_payload = {"space_id": space_id, "id": abort_wid, "version": "draft",
                         "conversation_id": "sse_disconnect_probe", "inputs": {"amount": 1}}
        abort_request = urllib.request.Request(
            client.base + "/api/v1/execution/workflow", data=json.dumps(abort_payload).encode(),
            headers={"Content-Type": "application/json", "Authorization": "Bearer " + client.token})
        stream = client.opener.open(abort_request, timeout=15)
        received = []

        def drain_stream():
            try:
                while True:
                    chunk = stream.read(64)
                    if not chunk:
                        break
                    received.append(chunk)
            except Exception:
                pass

        reader = threading.Thread(target=drain_stream, daemon=True)
        reader.start()
        deadline = time.monotonic() + 15
        while len(fixture.records) == previous and time.monotonic() < deadline:
            time.sleep(.05)
        assert len(fixture.records) == previous + 1 and fixture.records[-1]["path"] == "/slow", "Disconnected run never reached the fixture"
        stream.close()
        reader.join(timeout=5)
        client_bytes = sum(len(chunk) for chunk in received)
        assert client_bytes >= 1, "SSE stream produced no bytes before the client abort"
        assert not any(b"TRACK_A_TERMINAL" in chunk for chunk in received), "Client saw a terminal marker before aborting"
        assert proc.poll() is None, "Backend must survive a mid-stream SSE client disconnect"
        client.journal.append({"path": "/api/v1/execution/workflow[sse-client-abort]", "status": "CLIENT_ABORT", "bytes_read": client_bytes})
        log.flush()
        trail_marker = "Workflow execution starting: conversation_id=sse_disconnect_probe"
        deadline = time.monotonic() + 10
        while True:
            backend_trail = (out / "backend.log").read_text(encoding="utf-8", errors="replace")
            if trail_marker in backend_trail or time.monotonic() > deadline:
                break
            time.sleep(.25)
        assert trail_marker in backend_trail, "Disconnected run must leave a retriable backend log trail"
        aborted_rows = rows(db, "SELECT * FROM workflow_execution WHERE workflow_id=? ORDER BY id", (abort_wid,))
        assert all(row["trace_id"] for row in aborted_rows), "Any recorded row for the disconnected run must keep a trace id"
        # Upstream aborts the run on client disconnect: routers/execution.py:158
        # raises on is_disconnected(), so the runner generator is closed at its
        # yield and never reaches save_execution_traces() => zero rows is the
        # expected current behavior. Do NOT pin "must be zero rows" (upstream may
        # legitimately start recording an interrupted row later); pin the real
        # acceptance point instead: a disconnect must never be recorded as a
        # fabricated success. See docs .../00-现行口径与作废条款索引-0922.md R-69.
        assert not any(row["status"] == "finish" for row in aborted_rows), \
            "A disconnected run must never be recorded as a fabricated success"
        manifest["checks"].append({"sse_client_disconnect": {"workflow_id": abort_wid,
            "client_bytes_before_abort": client_bytes, "client_saw_terminal": False,
            "fixture": sanitize(fixture.records[-1]), "recorded_execution_rows": len(aborted_rows)}})
        # SP-H (2): a repeat request must be its own run, never a fabricated
        # success inherited from the aborted attempt.
        repeat = client.ok("/api/v1/execution/workflow",
                           {"space_id": space_id, "id": abort_wid, "version": "draft",
                            "conversation_id": "sse_disconnect_repeat", "inputs": {"amount": 1}})
        assert isinstance(repeat, str) and "TRACK_A_TERMINAL" in repeat, "Repeat execution must stream a real terminal marker"
        repeat_execution = rows(db, "SELECT * FROM workflow_execution WHERE workflow_id=? ORDER BY id DESC LIMIT 1", (abort_wid,))[0]
        assert repeat_execution["status"] == "finish", "Repeat execution must reach a real terminal finish"
        assert repeat_execution["trace_id"] and repeat_execution["trace_id"] not in {row["trace_id"] for row in aborted_rows}, "Repeat must own a distinct trace id"
        manifest["checks"].append({"sse_repeat_after_disconnect": {"workflow_id": abort_wid, "execution": repeat_execution}})
        # SP-H (3): execution-time auth failures, each once; rejected calls must
        # never create a workflow execution row.
        for auth_label, auth_token in (("execution_no_auth", None), ("execution_bad_token", "not-a-valid-token")):
            saved_token, client.token = client.token, auth_token
            before = len(rows(db, "SELECT id FROM workflow_execution WHERE workflow_id=?", (wid,)))
            status, body = client.request("/api/v1/execution/workflow",
                                          {"space_id": space_id, "id": wid, "version": "draft",
                                           "conversation_id": "auth_probe_" + auth_label, "inputs": {"amount": 1}})
            client.token = saved_token
            assert status in (401, 403), auth_label + " must be rejected, got " + str(status)
            after = len(rows(db, "SELECT id FROM workflow_execution WHERE workflow_id=?", (wid,)))
            assert after == before, auth_label + " must not create a workflow execution"
            manifest["checks"].append({"execution_auth_rejected": auth_label, "http": status,
                                       "code": body.get("code") if isinstance(body, dict) else None})
        evaluation = client.ok("/api/v1/evaluation/create", {"suite_name": "track_a_readonly", "space_id": space_id})
        eid = evaluation["data"]["evaluation_id"]
        # Studio's PatternType.ROUTING enum is integer 0; the harness accepts
        # stringified enum values but not the human label "routing".
        client.ok("/api/v1/evaluation/task/add", {"evaluation_id": eid, "task": {"task_id": "review_task", "task_name": "review_only", "input": {"amount": 99999}, "trials": 1, "graders": [], "pattern_types": ["0"]}})
        started = client.ok("/api/v1/evaluation/run/start", {"evaluation_id": eid, "space_id": space_id, "workflow_id": wid, "workflow_version": "draft", "parallel": False})
        run_id = started["data"]["run_id"]
        deadline = time.monotonic() + 30
        while True:
            run = client.ok("/api/v1/evaluation/run/" + run_id + "?space_id=" + space_id)
            if str(run["data"]["status"]) in ("2", "3", "4"):
                break
            if time.monotonic() > deadline:
                raise AssertionError("Evaluation did not reach terminal status")
            time.sleep(.2)
        results = client.ok("/api/v1/evaluation/results/" + run_id + "?space_id=" + space_id)
        metrics = results["data"]["metrics"]
        assert metrics["total_results"] == 1 and metrics["passed"] == 1, "Expected the valid routing-pattern evaluation to pass"
        evaluation_rows = rows(db, "SELECT * FROM evaluation_task_result WHERE run_id=?", (run_id,))
        workflow_rows = rows(db, "SELECT * FROM workflow_execution WHERE workflow_id=?", (wid,))
        assert len(evaluation_rows) == 1
        linked = [row for row in workflow_rows if row["trace_id"] == evaluation_rows[0]["trace_id"]]
        assert len(linked) == 1 and linked[0]["status"] == "finish", "Evaluation result trace_id must resolve to exactly one source workflow execution"
        manifest["evaluation"] = {"suite": evaluation, "run": run, "results": results,
                                  "db_results": evaluation_rows,
                                  "workflow_executions": workflow_rows}
        manifest["status"] = "PARTIAL_PROBE_PASS"
    except Exception as exc:
        manifest["status"] = "PROBE_FAIL"
        manifest["error"] = type(exc).__name__ + ": " + str(exc)
    finally:
        if proc is not None:
            proc.terminate()
            try:
                proc.wait(timeout=15)
            except subprocess.TimeoutExpired:
                proc.kill()
                proc.wait(timeout=10)
            manifest["owned_process_stopped"] = proc.poll() is not None
        if resource_sampler is not None:
            manifest["resource_peak"] = resource_sampler.stop()
            if manifest["status"] == "PARTIAL_PROBE_PASS" and manifest["resource_peak"]["peak_rss_bytes"] <= 0:
                manifest["status"] = "PROBE_FAIL"
                manifest["error"] = "Resource peak sampling produced no valid RSS sample"
        if fixture is not None:
            fixture.shutdown()
            fixture.server_close()
            manifest["fixture_records"] = fixture.records
        log.close()
        (out / "manifest.json").write_text(json.dumps(sanitize(manifest), ensure_ascii=False, indent=2), encoding="utf-8")
        if client is not None:
            (out / "http-journal.json").write_text(json.dumps(client.journal, ensure_ascii=False, indent=2), encoding="utf-8")
    print(json.dumps({"status": manifest["status"], "out": str(out), "checks": len(manifest["checks"])}, ensure_ascii=False))
    return 0 if manifest["status"] == "PARTIAL_PROBE_PASS" else 1


if __name__ == "__main__":
    sys.exit(main())
