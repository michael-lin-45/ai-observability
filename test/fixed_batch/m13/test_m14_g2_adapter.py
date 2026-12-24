"""Review 18. Run the real 001 CLI in a closed in-memory I/O sandbox, print JSON only."""
import contextlib
import hashlib
import io
import json
import os
import socket
import struct
import subprocess
import sys
import time
import urllib.parse as parse
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import patch
from concurrent.futures import ProcessPoolExecutor

import run_m14_g2_006_and_clock as g

rt = g.rt
ROOT = Path("D:/m14obs/m14-r3-05-20261224-virtual18")
OUT = ROOT / "B" / "probe"
ARGS = ["g2", "--root-dir", str(ROOT), "--out-dir", str(OUT), "--case", "PLT-TC-001"]
HIST = Path("D:/m14obs/m14-r2a-20261224/runs/g2-006-clock-token-5")
CAT = json.loads((HIST / "g2_summary.json").read_bytes())["sections"]["catalogVerification"]
CLOCK = 1798091501000
T1 = (CLOCK // 300000 + 1) * 300000
TRACE = [f"{i:032x}" for i in range(1, 11)]
LABELS = {"job": "m1-committed", "instance": "127.0.0.1:20817"}


def wal_bytes(start, fault):
    """Build uncompressed CRC-protected series and sample records, not decoded observations."""
    def record(buf):
        return struct.pack(">BHI", 1, len(buf), g.chk._crc32c(buf)) + buf

    series = b"\x01"
    samples = b""
    for ref, name in enumerate(("workbuddy_committed_window", "workbuddy:metric:window_value", "up"), 1):
        tags = dict(LABELS, __name__=name)
        if ref != 3:
            tags.update(metric_id="REL-016", system_key="m1-a", statistic="value", window="5m")
        if ref == 2 and fault == "foreign":
            tags.update(instance="other")
        if ref == 2 and fault == "same":
            tags.update(__name__="workbuddy_committed_window")
        series += struct.pack(">QB", ref, len(tags))
        for k, v in tags.items():
            series += bytes([len(k)]) + k.encode() + bytes([len(v)]) + v.encode()
        for i in range(3):
            step = {"grid": 5000, "gap": 22000}.get(fault, 15000)
            if fault == "no-rule" and ref == 2 and i == 1:
                continue
            stamp = start + 2000 + i * step + (6500 if ref == 2 else 0)
            if fault == "stale":
                stamp -= 55000
            value = 1 if ref == 3 else 20
            if fault == "wrong-first" and ref == 1 and i == 0:
                value = 3
            if fault == "nan" and ref == 2 and i == 1:
                value = float("nan")
            if fault == "missed" and ref == 3 and i == 0:
                value = 0
            samples += record(struct.pack(">BQqBBd", 2, ref, stamp, 0, 0, value))
    return record(series) + samples


class Process:
    def __init__(self, pid, fault):
        self.pid, self.fault, self.returncode = pid, fault, None

    def poll(self):
        return self.returncode

    def communicate(self, **kw):
        if self.pid == 2 and self.fault == "backend-stop":
            raise TimeoutError()
        self.returncode = 0

    def terminate(self):
        if self.fault == "prom-stop":
            raise RuntimeError("prom stop injection")
        self.returncode = 1

    def kill(self):
        self.returncode = 1

    def wait(self, **kw):
        return self.returncode


class Sandbox:
    def __init__(self, fault):
        self.fault = fault
        self.fs = {}
        self.events = []
        self.ms = CLOCK
        if fault == "edge":
            self.ms = T1 - 4000
        self.starts = 0
        self.owned = []
        self.writer = None
        self.cred = None
        self.checked = []
        self.revoke_seen = False

    def launch(self, cmd, **kw):
        env = kw["env"]
        assert "JAVA_TOOL_OPTIONS" not in env and "SPRING_CONFIG_LOCATION" not in env
        self.starts += 1
        if self.starts < 3:
            assert cmd[-2:] == ["Local", "run"] and str(g.REPO / "tmp/test/releases/m14-20261224-r2/app.jar") in cmd[-3]
            assert env["OBSERVABILITY_INGEST_FIXED_BATCH_ADMISSION"] == "true"
            assert env["SERVER_ADDRESS"] == "127.0.0.1" and env["SERVER_PORT"] == "20810"
            if self.starts == 1:
                assert "SPRING_PROFILES_ACTIVE" not in env
                self.fs[OUT / "db-g2/data/observability.mv.db"] = b"virtual db"
            else:
                assert set(env["SPRING_PROFILES_ACTIVE"].split(",")) == {"m1-online", "m1-committed", "m1-isolated-test"}
                assert env["observability.m1.system"] == env["OBS_INGEST_SYSTEMS"] == "m1-a"
                assert env["observability.m1.producers"] == "m1a,m1b"
                assert env["observability.metrics.fixed-batch.enabled"] == "true"
                assert env["observability.metrics.fixed-batch.manifest"] == "D:/m11obs/input/full.json"
                assert env["OBS_METRIC_QUERY_SOURCE"] == "sql"
                assert env["OBS_TREND_PORT"] == "20817"
                self.cred = self.fs[OUT / "m1-scrape.credential"].decode()
                assert len(self.cred) >= 32 and env["OBS_TREND_CREDENTIAL"] == self.cred != env["OBS_INGEST_TOKEN"]
                bindings = env["OBS_INGEST_WRITERS"].split(",")
                assert len(bindings) == 2 and [b[64:] for b in bindings] == [":m1-a:m1a", ":m1-a:m1b"]
                self.writer = bindings[0][:64]
                assert self.writer != bindings[1][:64] and hashlib.sha256(self.cred.encode()).hexdigest() not in (self.writer, bindings[1][:64])
                self.checked.append("isolated-env")
                self.launch_env = {k: env[k] for k in (
                    "SPRING_PROFILES_ACTIVE", "OBS_INGEST_SYSTEMS", "OBS_TREND_PORT", "OBS_METRIC_QUERY_SOURCE",
                    "observability.m1.system", "observability.m1.producers", "observability.metrics.fixed-batch.enabled",
                    "observability.metrics.fixed-batch.manifest", "OBSERVABILITY_INGEST_FIXED_BATCH_ADMISSION",
                    "SERVER_PORT", "MANAGEMENT_SERVER_PORT", "OBS_REDIS_PORT", "OBS_PROMETHEUS_URL")}
            self.events.append("init" if self.starts == 1 else "live")
            kw["stdout"].write("Started demo in 1 seconds (process running for 2)")
            kw["stdout"].flush()
        else:
            assert self.starts == 3 and Path(cmd[0]) == g.REPO / "tmp/test/releases/m14-20261224-r2/tools/prometheus.exe"
            assert cmd[1:] == [f"--config.file={OUT / 'g2-prometheus.yml'}", f"--storage.tsdb.path={OUT / 'tsdb'}",
                               "--web.listen-address=127.0.0.1:20814"]
            config = self.fs[OUT / "g2-prometheus.yml"].decode()
            for value in ("scrape_interval: 15s", "evaluation_interval: 15s", "metrics_path: /metrics",
                          "type: Bearer", "job_name: m1-committed", "127.0.0.1:20817",
                          (OUT / "m1-scrape.credential").as_posix(),
                          (g.REPO / "tmp/test/releases/m14-20261224-r2/config/recording-m1-committed.yml").as_posix()):
                assert config.count(value) == 1, value
            assert self.cred not in config and "20810" not in config and "19872" not in config
            assert len(json.loads(self.fs[OUT / "confirmed.json"])["receipts"]) == 20
            self.checked.append("prom-config")
            self.events.append("start-prom")
            self.fs[OUT / "tsdb/wal/00000000"] = wal_bytes(self.ms, self.fault)
        return Process(self.starts, self.fault)

    def sql(self, release, db, stmts):
        assert db == OUT / "db-g2"
        if "insert into auth_user(" in stmts:
            self.owned.append(stmts.split("values('")[1].split("'")[0])
            if self.fault == "user2" and len(self.owned) == 2:
                raise RuntimeError("partial second user")
        if "delete from obs_user_system_scope" in stmts:
            assert all(u in stmts for u in self.owned + ["r2bootstrap"])
            self.revoke_seen = True
            self.events.append("revoke")
            if self.fault == "revoke-error":
                raise RuntimeError("revoke injection")
            return "1|\n0|\n0|" if self.fault == "revoke-count" else "0|\n0|\n0|"
        return ""

    def java(self, cmd, **kwargs):
        if "javac.exe" in cmd[0]:
            assert "ACCESS_MODE_DATA=r;IFEXISTS=TRUE" in self.fs[OUT / "tools/ColdReadCheck.java"].decode()
        else:
            assert cmd[-2] == "ColdReadCheck" and Path(cmd[-1]) == OUT / "db-g2/data/observability"
            self.events.append("cold")
            if self.fault == "cold-error":
                raise RuntimeError("cold injection")
            if self.fault == "cold-unavailable":
                return SimpleNamespace(stdout="0,0,0,20,-1,10")
            if self.fault == "cold-short":
                return SimpleNamespace(stdout="0,0,0,19,20,10")
        return SimpleNamespace(stdout=("0,0,1" if self.fault == "cold-count" else "0,0,0") + ",20,20,10")

    def network(self, req, **kw):
        u = parse.urlparse(req.full_url)
        assert u.hostname == "127.0.0.1" and u.port == 20810
        path = u.path.removeprefix("/api/v1/")
        params = dict(parse.parse_qsl(u.query))
        fault = self.fault
        self.events.append(path)
        code = 0
        if path == "auth/csrf":
            data = {"headerName": "X-CSRF", "token": "local"}
        elif path == "auth/login":
            data = {}
        elif path == "metrics/catalog":
            assert params == {"envelope": "true"}
            data = {"catalogVersion": CAT["activeVersion"], "sourceSha256": CAT["liveSourceSha256"],
                    "contentSha256": CAT["liveContentSha256"]}
            if fault in data:
                data[fault] = CAT["manifestYamlFileSha256"]
            if fault == "missing":
                del data["contentSha256"]
            if fault == "code":
                code = 7
        elif path in ("/v1/metrics", "/v1/traces"):
            assert hashlib.sha256(req.get_header("Authorization").removeprefix("Bearer ").encode()).hexdigest() == self.writer
            expected = json.loads(self.fs[OUT / "expected.json"])
            if path == "/v1/metrics":
                assert hashlib.sha256(req.data).hexdigest() == expected["witness"]["egressWireSha256"]
                assert len(json.loads(req.data)["resourceMetrics"]) == 20
                data = {"parsed": 20, "accepted": 19 if fault in ("accepted", "both") else 20, "quarantined": 0}
            else:
                assert hashlib.sha256(req.data).hexdigest() == expected["traceWireSha256"]
                assert [s["traceId"] for s in json.loads(req.data)["resourceSpans"][0]["scopeSpans"][0]["spans"]] == TRACE
                data = {"parsed": 10, "failed": 0, "quarantined": 0, "partial": fault == "partial"}
        elif path == "admin/m1/receipts":
            i = self.events.count(path)
            assert params == {"system": "m1-a", "producer": "m1a", "event": f"tc1-e-{i-1:02d}"}
            row = {"producer": "m1a", "event_id": f"tc1-e-{i-1:02d}", "point_no": 0, "source_version": 1,
                   "seq_no": i, "outcome": "COMMITTED", "receipt_id": i, "revision": i, "reason": "",
                   "digest": hashlib.sha256(str(i).encode()).hexdigest()}
            if i == 11 and fault in row:
                row[fault] = "DUPLICATE" if fault == "outcome" else 1 if fault == "receipt_id" else -1
            data = [] if i == 11 and fault == "absent" else [row]
        elif path == "traces":
            assert params == {"systemKey": "m1-a", "page": "0", "size": "50", "limit": "50"}
            page = [{"traceId": t, "systemKey": "m1-a"} for t in reversed(TRACE)]
            if fault == "trace":
                page[2] = page[1]
            data = {"content": page, "totalElements": 10, "number": 0, "size": 50,
                    "totalPages": 1, "applied_systems": ["m1-a"]}
            if fault == "items":
                data["items"] = data.pop("content")
        elif path == "admin/m1/test/control":
            assert json.loads(req.data) == {"now": g.iso(self.end + 130000)}
            data = 0
        elif path == "admin/m1/seal":
            seal = json.loads(req.data)
            assert seal["last"] == {"m1a": 20, "m1b": 0}[seal["producer"]] and seal["through"] == g.iso(self.end)
            data = fault != "seal"
        elif path == "admin/m1/state":
            data = {"revision": 20, "generation": 23, "test_time": self.end + 130000, "through_ms": self.end}
        elif path in ("metrics/query", "metrics/query/batch"):
            data = {"metricId": "REL-016", "source": "fixed-batch/online-r20-g23", "status": "FRESH",
                    "rangeSummary": {"value": 20, "source": "fixed-batch/online-r20-g23", "dataStatus": "FRESH",
                                     "state": "COMPLETE", "systemKey": "m1-a", "from": g.iso(self.end - 300000),
                                     "to": g.iso(self.end + 300000 if fault == "window" else self.end)}}
            if path.endswith("batch"):
                if fault == "batch":
                    data["status"] = "UNAVAILABLE"
                data = {"REL-016": data}
        else:
            raise AssertionError("unexpected HTTP path")
        obj = {"code": code, "data": data}
        if path == "metrics/catalog" and fault == "flat":
            obj = data
        reply = io.BytesIO(json.dumps(obj).encode())
        reply.status = 200
        return reply

    @contextlib.contextmanager
    def isolate(self):
        # All frozen/historical reads go to disk. No writes, ports, subprocesses or databases.
        fs = self.fs
        original_open, exists, iterdir = Path.open, Path.exists, Path.iterdir
        original_is_file, rglob = Path.is_file, Path.rglob
        assert not ROOT.exists()
        def opening(p, mode="r", *a, **kw):
            if not p.is_relative_to(ROOT):
                assert mode in ("rb", "r")
                if (self.fault in ("posthash", "both") and p.name == "Local.class"
                        and OUT / "g2-live.log" in fs and not self.revoke_seen):
                    return io.BytesIO(b"simulated hash drift")
                return original_open(p, mode, *a, **kw)
            if "r" in mode:
                if p not in fs:
                    raise FileNotFoundError(p.name)
                return io.BytesIO(fs[p]) if "b" in mode else io.StringIO(fs[p].decode())
            if "x" in mode and p in fs:
                raise FileExistsError(p.name)
            class Virtual(io.BytesIO if "b" in mode else io.StringIO):
                def flush(self):
                    raw = self.getvalue()
                    fs[p] = raw if isinstance(raw, bytes) else raw.encode()

                def close(self):
                    if not self.closed:
                        self.flush()
                    super().close()
            return Virtual()
        def mkdir(p, *a, **kw):
            assert p.is_relative_to(ROOT)
        def sleep(seconds):
            self.ms += int(seconds * 1000)
        def fail(*a, **kw):
            raise AssertionError("unexpected external operation")
        def port(p):
            return self.fault == "port" and self.starts == 3 and p == 20814
        def stop(port_no, *a, **kw):
            return not port(port_no)
        def file_exists(p):
            return p in fs if p.is_relative_to(ROOT) else exists(p)
        with contextlib.ExitStack() as stack:
            def stub(obj, name, val):
                stack.enter_context(patch.object(obj, name, val))
            stack.enter_context(patch.dict(os.environ, {"JAVA_TOOL_OPTIONS": "invalid", "SPRING_CONFIG_LOCATION": "invalid",
                                                       "SPRING_PROFILES_ACTIVE": "invalid"}))
            stub(Path, "mkdir", mkdir)
            stub(Path, "open", opening)
            stub(Path, "exists", file_exists)
            stub(Path, "is_file", lambda p: p in fs if p.is_relative_to(ROOT) else original_is_file(p))
            stub(Path, "iterdir", lambda p: iter([f for f in fs if f.parent == p]) if p.is_relative_to(ROOT) else iterdir(p))
            stub(Path, "rglob", lambda p, glob: (f for f in fs if f.is_relative_to(p) and f.match(glob))
                 if p == OUT else rglob(p, glob))
            stub(g.shutil, "disk_usage", lambda p: SimpleNamespace(free=2**30))
            stub(subprocess, "Popen", self.launch)
            stub(subprocess, "run", self.java)
            stub(subprocess, "check_output", fail)
            stub(socket, "socket", fail)
            stub(g.url, "build_opener", lambda *a: SimpleNamespace(open=self.network))
            stub(rt, "run_sql", self.sql)
            stub(rt, "hash_password", lambda *a: "simulated")
            stub(rt, "port_open", port)
            stub(rt, "wait_port_closed", stop)
            stub(time, "time", lambda: self.ms / 1000)
            stub(time, "sleep", sleep)
            stub(sys, "argv", ARGS)
            yield

    def run(self):
        self.end = T1 + 300000 if self.fault == "edge" else T1
        with self.isolate():
            code = g.main()
        doc = json.loads(self.fs[OUT / "g2_summary.json"])
        exit_text = self.fs[OUT / "g2.exit"].decode()
        assert code == doc["exitCode"] == int(exit_text) and doc["pass"] is (code == 0)
        assert doc["selectedCases"] == ["PLT-TC-001"] and doc["callTrace"][-1] == "cleanup_and_finalize"
        assert not any("006" in t or "012" in t or "004" in t for t in doc["callTrace"])
        assert self.revoke_seen and self.events[-2:] == ["revoke", "cold"]
        assert self.fs[OUT / "m1-scrape.credential"] == b""
        if self.cred:
            assert self.cred not in json.dumps(doc)
        if code == 0:
            assert self.checked == ["isolated-env", "prom-config"]
            assert self.events.count("admin/m1/receipts") == 20 and self.starts == 3
            assert doc["postVerified"] and doc["sections"]["PLT-TC-001"]["firstScrapeVerified"]["pairsMs"]
            points = json.loads(self.fs[OUT / "expected.json"])["keys"]
            assert all(self.end - 300000 < p["endMs"] <= self.end for p in points)
        if self.fault in ("posthash", "both"):
            assert doc["cleanupErrors"][0]["stage"] == "backend-exit"
            assert "Frozen artifact mismatch" in doc["cleanupErrors"][0]["message"]
            if self.fault == "both":
                assert "metric acceptance" in doc["error"]["message"] and self.starts == 2
        return {"fault": self.fault, "cli": code, "exitFile": exit_text.strip(), "summaryExit": doc["exitCode"],
                "pass": doc["pass"], "firstFailure": doc.get("error"), "cleanupErrors": doc["cleanupErrors"],
                "trace": doc["callTrace"], "events": self.events, "checked": self.checked,
                "registered": len(self.owned), "promStarted": self.starts == 3,
                "configuration": {"env": self.launch_env, "prom": self.fs[OUT / "g2-prometheus.yml"].decode(),
                                  "catalog": doc["sections"]["catalogVerification"],
                                  "preScrape": doc["audit"]["beforeScrape"]} if not code else None,
                "witness": doc["sections"].get("PLT-TC-001") if not code else None}


def guard_probes():
    a2 = Path("D:/m14obs/m14-r3-05-20261224-a2")
    results = {}
    for key, root, out in (
        ("a2", a2, a2 / "probe18"), ("nested", a2, a2 / "B/deep/probe18"),
        ("old", HIST, HIST / "new"), ("freeze", g.REPO / "tmp/test/releases/m14-20261224-r2",
                                      g.REPO / "tmp/test/releases/m14-20261224-r2/probe18"),
        ("same", ROOT, ROOT), ("escape", ROOT, ROOT / "../other"),
        ("fresh", ROOT, OUT),
    ):
        try:
            results[key] = str(g.validate_g2_run_paths(root, out, dry_run=True))
            assert key == "fresh"
        except PermissionError as e:
            assert key != "fresh"
            results[key] = str(e)
    assert not ROOT.exists()
    for key, args in (("missingCase", ARGS[:-2]), ("multiple", ARGS + ["--case", "PLT-TC-006"]),
                      ("wrongRelease", ARGS + ["--release-id", "other"])):
        sandbox = Sandbox(key)
        with sandbox.isolate(), patch.object(sys, "argv", args), contextlib.redirect_stderr(io.StringIO()):
            try:
                g.main()
                raise AssertionError("unsafe selection")
            except SystemExit as exc:
                assert exc.code == 2 and not sandbox.events and not sandbox.fs
                results[key] = exc.code
    return results


def exercise(fault):
    return Sandbox(fault).run()


def main():
    if not __debug__:
        raise RuntimeError("offline assertions required")
    cases = {
        "positive": "", "flat": "catalog envelope", "code": "catalog envelope", "missing": "catalog content",
        "catalogVersion": "catalog version", "contentSha256": "catalog content", "sourceSha256": "catalog source",
        "accepted": "metric acceptance", "absent": "receipt cardinality", "event_id": "receipt mismatch event_id",
        "seq_no": "receipt mismatch seq_no", "point_no": "receipt mismatch point_no",
        "source_version": "receipt mismatch source_version", "receipt_id": "receipt uniqueness",
        "outcome": "uncommitted", "items": "trace content", "trace": "trace content", "partial": "trace ingestion",
        "seal": "seal refused", "batch": "batch formal", "user2": "partial second user",
        "wrong-first": "value mismatch", "grid": "too close", "foreign": "missing or ambiguous",
        "same": "missing or ambiguous", "stale": "outside expected", "gap": "nonconsecutive WAL",
        "missed": "missed initial", "nan": "non-exact WAL", "no-rule": "nonconsecutive WAL",
        "prom-stop": "prom stop injection", "backend-stop": "backend-exit", "port": "port-20814",
        "revoke-error": "revoke injection", "revoke-count": "nonzero revocation",
        "cold-count": "cold-read", "cold-error": "cold injection",
        "posthash": "backend-exit", "both": "metric acceptance", "window": "single formal",
        "producer": "receipt mismatch producer",
        "cold-unavailable": "cold count unavailable", "cold-short": "cold count mismatch", "edge": "",
    }
    if len(sys.argv) > 1:
        cases = {key: cases[key] for key in sys.argv[1:]}
    print(json.dumps({"mode": "offline synthetic I/O only", "expected": cases, "argv": ARGS,
                      "guards": guard_probes(), "scripts": {p.name: rt.sha256_file(p) for p in (
                          Path(__file__), Path(g.__file__), Path(rt.__file__), Path(g.contract.__file__),
                          Path(g.chk.__file__), Path(g.b2mod.__file__))}}), flush=True)
    errors = []
    # Separate Python interpreters keep per-test virtual clocks and files independent.
    with ProcessPoolExecutor(max_workers=min(4, len(cases))) as pool:
        for result in pool.map(exercise, cases):
            print(json.dumps(result), flush=True)
            fault = result["fault"]
            expected = cases[fault]
            reasons = json.dumps([result["firstFailure"], result["cleanupErrors"]])
            if result["cli"] != int(bool(expected)) or expected not in reasons:
                errors.append(fault)
    print(json.dumps({"total": len(cases), "mismatch": errors}))
    return int(bool(errors))


if __name__ == "__main__":
    sys.exit(main())
