"""Run the launcher against isolated process, storage and network substitutes."""

import argparse
from contextlib import contextmanager, redirect_stderr
from copy import deepcopy
from datetime import timedelta
import http.cookiejar
import io
import json
from pathlib import Path
import re
import sys
from types import SimpleNamespace
import unittest
from unittest.mock import patch

import if15_launch_native as native
import run_if15_launch as launch
import run_if15_link as link

ROOT = Path("D:/m14obs/parallel-m1-20261224-2233/05-if15-launch-prep")
BATCH = "m14-r3-05-20261225-guard-if15launchtest01"
PROTO_BATCH = "m14-r3-05-20261225-guard-if15launchtest02"
HASH = "a" * 64
READER = "if15diag_synthetic"


class Access:
    """45 validates the original approval and stop objects without executing JDBC."""

    def __init__(self, encoding):
        self.guard = native.guard_module()
        self.stopped_calls = []
        self.batch, self.port = (BATCH, 20700) if encoding == "json" else (PROTO_BATCH, 20710)
        proposed = link.plan(encoding, self.batch, self.port)
        self.approval = {
            "schema": 1, "permit": "04_AUTHORIZED_NEW_RUN", "batch": self.batch,
            "dbRel": launch.DB_REL, "ports": list(range(self.port, self.port + 9)),
            "stages": launch.STAGES, "owners": launch.OWNERS,
            "guardSha": launch.GUARD_CODE_SHA, "javaSha": HASH, "classSha": HASH,
            "h2Sha": self.guard.H2_SHA,
        }
        self.armed = {"batch": self.batch, "approvalSha": HASH, "root": proposed["runtimeRoot"],
                      "nonce": "e" * 32, "at": (self.now() - timedelta(minutes=1)).isoformat()}
        self.document = {
            "schema": 1, "permit": "04_AUTHORIZED_IF15_LAUNCH", "batch": self.batch,
            "encoding": encoding, "portBase": self.port, "ports": proposed["ports"],
            "routes": proposed["routes"], "release": link.RELEASE, "manifestSha256": link.MANIFEST_SHA,
            "writers": deepcopy(launch.WRITERS), "cleanup": "45-stop-review-only",
            "guardApprovalSha": HASH, "armedSha": HASH, "code": dict.fromkeys(launch.CODE, HASH),
            "validUntil": (self.now() + timedelta(minutes=1)).isoformat(), "sourceEpoch": 1, "leaseEpoch": 1,
        }

    def now(self):
        return native.now()

    def read_launch(self, batch, sha):
        launch.require(sha == HASH, "LAUNCH_HASH")
        return self.document

    def read_guard(self, batch, approval_sha, armed_sha):
        launch.require(approval_sha == armed_sha == HASH, "GUARD_INPUT_HASH")
        self.guard.validate_plan(self.approval, batch)
        return self.approval, self.armed

    def verify_code(self, pins):
        launch.require(pins == dict.fromkeys(launch.CODE, HASH), "SCRIPT_HASH")

    def check_stop(self, run, evidence):
        self.guard.validate_evidence(self.approval, self.armed, evidence, run.guard_sha)
        self.stopped_calls.append(evidence)


class Process:
    def __init__(self, pid, runtime, stage):
        self.pid, self.runtime, self.stage = pid, runtime, stage
        self.returncode = None

    def poll(self):
        return self.returncode

    def communicate(self, body, timeout):
        safe = json.loads(body)
        self.runtime.test.assertEqual(set(safe), {"edge", "session", "at"})
        self.runtime.test.assertGreater(safe["at"], 0)
        self.returncode = (1 if self.stage == self.runtime.fail_phase else
                           native.SUBMIT_CUT if self.stage == "submit" else 0)
        self.runtime.events.append("child-exit:" + self.stage)
        if self.returncode != 1:
            native.write_record(self.runtime.directory / (self.stage + "-started.json"), {"pid": self.pid})
        if self.returncode == native.SUBMIT_CUT:
            state_sha = native.write_record(self.runtime.directory / "after-summary.json", {"confirmed": 0})
            if self.runtime.fail_phase != "missing-cut":
                native.write_record(self.runtime.directory / "submit-cut-ready.json",
                                    {"pid": self.pid, "pendingSha256": state_sha})

    def terminate(self):
        self.runtime.events.append("terminate:" + self.stage)
        self.returncode = 1

    def wait(self, timeout):
        return self.returncode


class Runtime(native.NativeRuntime):
    def __init__(self, access, directory, test, fail_phase=None):
        super().__init__(access)
        self.output, self.test, self.fail_phase = directory, test, fail_phase
        self.events, self.observations = [], []
        self.cfg = None

    def exclusive(self, run):
        from contextlib import nullcontext
        return nullcontext()

    def preflight(self, run):
        self.test.assertEqual(run.root, launch.ROOTS / self.access.batch)
        self.events.append("preflight")
        self.frozen = native.frozen()

    def open_run(self, run):
        self.directory = self.output
        self.directory.mkdir()
        self.db = self.output / "db-if15"

    def start_process(self, label, command, env, pipe=False):
        self.events.append("spawn:" + label)
        if label == "collector":
            self.test.assertEqual(set(env) - set(native.rt.isolated_env()), {"EDGE_A", "WRITER_A"})
            self.cfg = Path(command[-1]).read_text()
        if pipe:
            self.test.assertEqual(command[-1], label)
            self.test.assertIn("-I", command)
            self.test.assertNotIn("synthetic-session", repr(command))
        process = Process(501 + len(self.support), self, label)
        self.support[label] = process, native.now().isoformat()
        return process

    def observed_listeners(self):
        base = self.access.port
        ports = [(base + 2, 501)]
        if "backend:if15-live" in self.events:
            ports.extend((base + offset, 602) for offset in (0, 1, 7))
        if "spawn:collector" in self.events:
            ports.extend((base + offset, 502) for offset in (5, 8))
        observed = [("tcp", "127.0.0.1", port, pid) for port, pid in ports]
        if self.fail_phase == "foreign-listener" and "spawn:collector" in self.events:
            observed.append(("tcp", "127.0.0.1", base + 6, 999))
        return observed

    @contextmanager
    def backend_process(self, _, directory, db, stage, port, management, redis, prom, env, **kwargs):
        self.events.append("backend:" + stage)
        args = dict(env, SERVER_ADDRESS="127.0.0.1", MANAGEMENT_SERVER_ADDRESS="127.0.0.1",
                    SERVER_PORT=str(port), MANAGEMENT_SERVER_PORT=str(management))
        kwargs["validate_env"](args)
        self.observations.append({k: env[k] for k in ("OBS_REDIS_PORT", "OBS_PROMETHEUS_URL")})
        if stage == "if15-live":
            self.test.assertRegex(env["OBS_INGEST_WRITERS"], r"^[a-f0-9]{64}:m1-a:m1a$")
            self.test.assertEqual(env["observability.m1.producers"], "m1a")
        start = (native.now() - timedelta(microseconds=1)).isoformat()
        try:
            yield SimpleNamespace(pid=601 if stage.endswith("init") else 602), {}
        finally:
            self.events.append("backend-exit:" + stage)
            if self.fail_phase != "missing-meta" or stage != "if15-live":
                native.write_record(directory / (stage + ".meta.json"), {
                    "runId": stage, "releaseId": link.RELEASE, "pid": 601 if stage.endswith("init") else 602,
                    "verifiedFrozenFileCount": 68, "postHashesMatch": True, "stopError": None,
                    "portClosedAfterExit": True, "dbDir": str(db), "exitCode": 0,
                    "startTs": start, "endTs": native.now().isoformat(),
                })


class LaunchTest(unittest.TestCase):
    def boxed(self, name, encoding="json", fail_phase=None, edit=None, reviewed=(BATCH, HASH)):
        access = Access(encoding)
        if edit:
            edit(access)
        runtime = Runtime(access, self.output / name, self, fail_phase)
        sql_result = (f"1|r2bootstrap|TRUE|\n2|{READER}|TRUE|\n"
                      f"r2bootstrap|SUPER_ADMIN|\n{READER}|DIAG_SCOPED|\n{READER}|m1-a|\n")
        stdout = io.StringIO()
        poison_stop = link.GateError("STOP_LISTENER_PRESENT") if fail_phase == "foreign-listener" else None
        with patch.object(native, "frozen", return_value={"manifest": link.MANIFEST_SHA}), \
                patch.object(native.rt, "run_backend", runtime.backend_process), \
                patch.object(native.rt, "port_open", return_value=True), \
                patch.object(native, "listeners", runtime.observed_listeners), \
                patch.object(native.rt, "create_user", return_value=(READER, "synthetic")) as create_user, \
                patch.object(native.rt, "run_sql", side_effect=("COMPLETED|1|\n", "", sql_result)) as sql, \
                patch.object(native, "reader_session", return_value=("synthetic-session", {"id": 2})) as login, \
                patch.object(native, "query", side_effect=((200, b'{"data":[]}'), (403, b""))), \
                patch.object(access.guard, "os_stopped", side_effect=poison_stop) as stopped, redirect_stderr(stdout):
            result = launch.main(["--batch", access.batch], access=access, runtime=runtime, reviewed=reviewed)
        if result < 2:
            self.assertEqual(create_user.call_args.args[2:4], (["m1-a"], "DIAG_SCOPED"))
            self.assertIn("OBS_ADMIN_DIAGNOSTICS", sql.call_args_list[1].args[2])
            self.assertEqual(login.call_args.args[:2], (access.port, READER))
            self.assertEqual(stopped.call_count, 1)
        else:
            self.assertEqual(runtime.events, [])
            self.assertFalse(runtime.output.exists())
        native.write_record(self.output / (name + "-verdict.json"), {
            "exit": result, "events": runtime.events, "diagnostic": stdout.getvalue(),
            "validStop": len(access.stopped_calls), "profile": runtime.observations,
        })
        return result, runtime, access, stdout.getvalue().strip()

    def test_both_encodings_use_same_launcher_and_stop_handoff(self):
        for encoding in ("json", "proto"):
            with self.subTest(encoding=encoding):
                batch = BATCH if encoding == "json" else PROTO_BATCH
                result, runtime, access, _ = self.boxed(encoding, encoding, reviewed=(batch, HASH))
                self.assertEqual(result, 0)
                self.assertEqual(len(access.stopped_calls), 1)
                self.assertIn(f"endpoint: 127.0.0.1:{access.port + 5}", runtime.cfg)
                self.assertIn(f"endpoint: http://127.0.0.1:{access.port}", runtime.cfg)
                self.assertNotIn("otlp/b", runtime.cfg)
                self.assertLess(runtime.events.index("child-exit:submit"),
                                runtime.events.index("spawn:reconcile"))
                self.assertLess(runtime.events.index("terminate:collector"),
                                runtime.events.index("backend-exit:if15-live"))

    def test_gate_refuses_self_authority_and_mutations(self):
        entries = [
            ("absent", None, None, "AWAITING_04"),
            ("wrong-pin", (BATCH, "b" * 64), None, "LAUNCH_HASH"),
            ("proposed", (BATCH, HASH), lambda a: a.document.update(permit="PROPOSAL_ONLY"), "LAUNCH_PERMIT"),
            ("dir", (BATCH, HASH), lambda a: a.document.update(runtimeRoot="D:/other"), "LAUNCH_FORMAT"),
            ("armed-root", (BATCH, HASH), lambda a: a.armed.update(root="D:/other"), "ARMED_BINDING"),
            ("port", (BATCH, HASH), lambda a: a.document["ports"].update(http=19860), "ROUTE_BINDING"),
            ("routes", (BATCH, HASH), lambda a: a.document["routes"].update(
                query=["GET", 20700, "/api/v1/admin/m1/state"]), "ROUTE_BINDING"),
            ("guard-ports", (BATCH, HASH), lambda a: a.approval["ports"].pop(), "GUARD_BINDING"),
            ("double-writer", (BATCH, HASH), lambda a: a.document["writers"].append({"producer": "m1b"}),
             "WRITER_BINDING"),
            ("old-cleanup", (BATCH, HASH), lambda a: a.document.update(cleanup="finish"), "CLEANUP_MODE"),
        ]
        for name, reviewed, edit, expected in entries:
            with self.subTest(name=name):
                result, _, _, diagnostic = self.boxed(name, edit=edit, reviewed=reviewed)
                self.assertEqual((result, diagnostic), (2, expected))
        with redirect_stderr(io.StringIO()), self.assertRaises(SystemExit) as error:
            launch.main(["--batch", BATCH, "--root", "D:/other"])
        self.assertEqual(error.exception.code, 2)

    def test_failure_still_stops_and_missing_proof_blocks_handoff(self):
        result, runtime, access, _ = self.boxed("send-failure", fail_phase="submit")
        self.assertEqual(result, 1)
        self.assertNotIn("spawn:reconcile", runtime.events)
        self.assertTrue((runtime.output / "stop-candidate.json").is_file())
        self.assertEqual(len(access.stopped_calls), 1)
        result, runtime, access, _ = self.boxed("missing-stop", fail_phase="missing-meta")
        self.assertEqual(result, 1)
        self.assertIn("backend-exit:if15-live", runtime.events)
        self.assertFalse((runtime.output / "stop-candidate.json").exists())
        self.assertEqual(len(access.stopped_calls), 0)
        for reason in ("missing-cut", "foreign-listener"):
            with self.subTest(reason=reason):
                result, runtime, _, _ = self.boxed(reason, fail_phase=reason)
                self.assertEqual(result, 1)
                self.assertNotIn("spawn:reconcile", runtime.events)
                self.assertIn("backend-exit:if15-live", runtime.events)
                if reason == "foreign-listener":
                    self.assertFalse((runtime.output / "stop-candidate.json").exists())

    def test_seeded_and_final_environment_drift_refuse(self):
        with self.assertRaisesRegex(link.GateError, "OWNER_ROSTER"):
            native.roster(f"1|r2bootstrap|TRUE|\n2|{READER}|TRUE|\n"
                          f"r2bootstrap|SUPER_ADMIN|\n{READER}|DIAG_SCOPED|\n"
                          f"{READER}|m1-a|\n{READER}|*|\n", READER)
        run = launch.admit(BATCH, Access("json"), (BATCH, HASH))
        expected = native.profile(run, "if15-live", "synthetic", "scrape")
        env = dict(expected, SERVER_ADDRESS="127.0.0.1", MANAGEMENT_SERVER_ADDRESS="127.0.0.1",
                   SERVER_PORT="20700", MANAGEMENT_SERVER_PORT="20701")
        for override, code in (
                ({"spring.data.redis.port": "6379"}, "FINAL_PROFILE"),
                ({"SERVER_PORT": "19860"}, "FINAL_BIND"),
                ({"SPRING_DATASOURCE_URL": "other"}, "FINAL_OVERRIDE")):
            with self.subTest(override=override), self.assertRaisesRegex(link.GateError, code):
                native.verify_env(run, expected, dict(env, **override))

    def test_worker_entry_requires_claim_and_uses_abrupt_exit_only_for_submit(self):
        class Cut(BaseException):
            pass

        access = Access("json")
        payload = SimpleNamespace(buffer=io.BytesIO(b'{"edge":"synthetic","session":"synthetic","at":1}'))
        with patch.object(native, "NativeAccess", return_value=access), \
                patch.object(launch, "REVIEWED_LAUNCH", (BATCH, HASH)), \
                patch.object(access.guard, "plain_path", return_value=True), \
                patch.object(Path, "read_bytes", return_value=json.dumps({"nonce": "e" * 32}).encode()), \
                patch.object(native, "write_record") as record, \
                patch.object(native, "worker") as transfer, \
                patch.object(native.rt, "sha256_file", return_value=HASH), \
                patch.object(native.os, "_exit", side_effect=Cut) as terminate, \
                patch.object(native.sys, "stdin", payload):
            with self.assertRaises(Cut):
                native.worker_entry(BATCH, "submit")
            terminate.assert_called_once_with(native.SUBMIT_CUT)
            self.assertEqual(transfer.call_args.args[1], "submit")
            self.assertEqual(record.call_args.args[0].name, "submit-cut-ready.json")
            payload.buffer.seek(0)
            self.assertEqual(native.worker_entry(BATCH, "reconcile"), 0)
            self.assertEqual(transfer.call_args.args[1], "reconcile")
            self.assertEqual(terminate.call_count, 1)
        with patch.object(native, "NativeAccess", return_value=access), \
                patch.object(launch, "REVIEWED_LAUNCH", (BATCH, HASH)), \
                patch.object(access.guard, "plain_path", return_value=False), \
                patch.object(native, "worker") as transfer, redirect_stderr(io.StringIO()):
            self.assertEqual(native.worker_entry(BATCH, "submit"), 1)
            transfer.assert_not_called()

    def test_specialized_login_wires_auth_and_denies_an_admin_substitute(self):
        observed = []
        me = {"id": 2, "username": READER, "roles": ["DIAG_SCOPED"],
              "permissions": ["OBS_ADMIN_DIAGNOSTICS"], "readableSystemKeys": ["m1-a"],
              "systemScopeRevision": "synthetic"}

        def build(proxy, redirect, cookies):
            self.assertEqual(proxy.proxies, {})
            self.assertIsNone(redirect.redirect_request())

            class Opener:
                @contextmanager
                def open(self, req, timeout):
                    observed.append(req.full_url)
                    route = req.full_url.rsplit("/", 1)[1]
                    if route == "login":
                        self_test.assertEqual(req.get_method(), "POST")
                        self_test.assertIn("X-xsrf-token", req.headers)
                        cookies.cookiejar.set_cookie(http.cookiejar.Cookie(
                            0, "OBSSESSION", "synthetic-session", None, False,
                            "127.0.0.1", False, False, "/", True, False, None, True, None, None, {}))
                    data = {"csrf": {"headerName": "X-XSRF-TOKEN", "token": "synthetic"},
                            "login": {}, "me": me}[route]
                    yield SimpleNamespace(status=200, read=lambda size: json.dumps(
                        {"code": 0, "data": data}).encode())

            self_test = self
            return Opener()

        with patch.object(native.request, "build_opener", side_effect=build):
            session, claim = native.reader_session(20700, READER, "synthetic")
            self.assertEqual((session, claim["roles"]), ("synthetic-session", ["DIAG_SCOPED"]))
            self.assertEqual(observed, ["http://127.0.0.1:20700/api/v1/auth/" + route
                                        for route in ("csrf", "login", "me")])
            me["roles"] = ["SUPER_ADMIN"]
            with self.assertRaisesRegex(link.GateError, "READER_GRANT"):
                native.reader_session(20700, READER, "synthetic")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(allow_abbrev=False)
    parser.add_argument("--attempt", required=True)
    args = parser.parse_args()
    if ROOT.resolve() != ROOT or not ROOT.is_dir() or not re.fullmatch(r"[0-9]{2}", args.attempt):
        parser.error("exclusive evidence root required")
    LaunchTest.output = ROOT / ("offline-" + args.attempt)
    LaunchTest.output.mkdir()
    suite = unittest.defaultTestLoader.loadTestsFromTestCase(LaunchTest)
    sys.exit(not unittest.TextTestRunner(verbosity=2).run(suite).wasSuccessful())
