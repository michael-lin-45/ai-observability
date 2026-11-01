"""Seven P-layer bank-body/continuation gates, using owned Redis and real independent JVMs.

Not a native A2A/UI acceptance runner and not evidence of external bank settlement.
"""
from __future__ import annotations

import argparse
from contextlib import closing
import hashlib
import json
import os
from pathlib import Path
import socket
import sqlite3
import subprocess
import time
import xml.etree.ElementTree as ET

from jiuwen_confirmation_permit_recovery import check, redis_command


class Case:
    def __init__(self, root, module, java, redis, argfile):
        self.root, self.module, self.java, self.redis_exe, self.argfile = root, module, java, redis, argfile
        self.root.mkdir(parents=True, exist_ok=False)
        self.redis_dir = self.root / "redis"
        self.redis_dir.mkdir()
        with socket.socket() as free:
            free.bind(("127.0.0.1", 0))
            self.port = free.getsockname()[1]
        self.redis = None
        self.redis_log = (root / "redis.log").open("ab")
        self.children = []
        self.counter = self.root / "counter.csv"
        self.session = "mf-" + self.root.name
        try:
            self.start()
        except BaseException:
            self.close()
            raise

    def start(self):
        self.redis = subprocess.Popen([str(self.redis_exe), "--bind", "127.0.0.1", "--port", str(self.port),
            "--dir", str(self.redis_dir), "--dbfilename", "permit.rdb", "--appendonly", "no"],
            stdout=self.redis_log, stderr=subprocess.STDOUT)
        deadline = time.monotonic() + 10
        while time.monotonic() < deadline:
            check(self.redis.poll() is None, "owned Redis failed to start")
            try:
                if redis_command(self.port, "PING").startswith(b"+PONG"):
                    check(b"process_id:" + str(self.redis.pid).encode() in redis_command(self.port, "INFO", "server").splitlines(),
                          "Redis endpoint is not owned by the launched process")
                    return
            except OSError:
                time.sleep(.02)
        raise TimeoutError("owned Redis readiness")

    def stop_redis(self):
        if self.redis is not None and self.redis.poll() is None:
            self.redis.terminate()
            try:
                self.redis.wait(timeout=10)
            except subprocess.TimeoutExpired:
                self.redis.kill()
                self.redis.wait(timeout=10)
        self.redis = None

    def close(self):
        for child in self.children:
            if child["process"].poll() is None:
                child["process"].kill()
                child["process"].wait(timeout=10)
            if not child["finished"]:
                self.record_exit(child, child["process"].returncode, False, True)
            if not child["stream"].closed:
                child["stream"].close()
        self.stop_redis()
        self.redis_log.close()

    def spawn(self, label, phase, expected, *, fault="none", barrier=False, owner="a", crash=False, session=None):
        session = session or self.session
        state = self.root / session
        workspace = state / ("owner-" + owner)
        workspace.mkdir(parents=True, exist_ok=True)
        output, control = self.root / (label + ".json"), self.root / (label + "-control")
        command = [str(self.java), "@" + str(self.argfile),
            "com.bankdemo.jiuwen.result.BankConfirmationRecoveryProcess", "--phase", phase,
            "--db", str(state / "checkpoint.db"), "--counter", str(self.counter),
            "--obs", str(state / "obs.jsonl"), "--evidence", str(output), "--workspace", str(workspace),
            "--session", session, "--redis-port", str(self.port)]
        if phase == "resume":
            command += ["--decision", "confirm"]
        if crash:
            command += ["--crash-after-body"]
        if barrier:
            command += ["--permit-control", str(control), "--permit-fault", fault]
        stream = (self.root / (label + ".log")).open("wb")
        try:
            process = subprocess.Popen(command, cwd=self.module, stdout=stream, stderr=subprocess.STDOUT)
        except BaseException:
            stream.close()
            raise
        child = dict(process=process, stream=stream, output=output, label=label, expected=expected,
                     control=control, started=time.monotonic(), finished=False)
        self.children.append(child)
        return child

    def record_exit(self, child, code, timed_out, forced=False):
        (self.root / (child["label"] + ".exit.json")).write_text(json.dumps(dict(
            exit=code, expected_exit=child["expected"], timed_out=timed_out, cleanup_forced=forced,
            seconds=time.monotonic() - child["started"]), indent=2), encoding="utf-8")

    def finish(self, child):
        timed_out = False
        try:
            code = child["process"].wait(timeout=90)
        except subprocess.TimeoutExpired:
            child["process"].kill()
            code = child["process"].wait(timeout=10)
            timed_out = True
        child["stream"].close()
        child["finished"] = True
        self.record_exit(child, code, timed_out)
        check(not timed_out, "JVM timed out: " + child["label"])
        check(code == child["expected"], f"{child['label']}: expected {child['expected']}, actual {code}")
        if code == 9:
            return {}
        return json.loads(child["output"].read_text(encoding="utf-8"))

    def run(self, label, phase, expected=0, **options):
        return self.finish(self.spawn(label, phase, expected, **options))

    def ready(self, child):
        deadline = time.monotonic() + 45
        target = child["control"] / "cas-ready.json"
        while time.monotonic() < deadline:
            if target.exists():
                try:
                    value = json.loads(target.read_text(encoding="utf-8"))
                except PermissionError:
                    # Windows can briefly deny a reader while the atomic rename finishes.
                    # Keep the original deadline; malformed JSON still fails immediately.
                    time.sleep(.02)
                    continue
                check(value["expected"]["state"] == "IN_FLIGHT", "wrong CAS predecessor")
                check(value["proposed"]["state"] == "EXECUTING", "wrong CAS successor")
                return value
            if child["process"].poll() is not None:
                self.finish(child)
                raise AssertionError("JVM ended before the target CAS barrier: " + child["label"])
            time.sleep(.02)
        raise TimeoutError("CAS barrier was not reached")

    @staticmethod
    def release(child):
        (child["control"] / "release").write_text("release\n", encoding="utf-8")

    def events(self, child):
        return [json.loads(line)["event"] for line in
                (child["control"] / "events.jsonl").read_text(encoding="utf-8").splitlines()]

    def counts(self):
        rows = self.counter.read_text(encoding="utf-8").splitlines() if self.counter.exists() else []
        for row in rows:
            parts = row.split(",")
            check(len(parts) == 3 and parts[0] in ("BODY_ENTER", "SIDE_EFFECT_COMMIT"), "invalid counter record")
            check(parts[2].isdigit() and int(parts[2]) > 0, "invalid counter sequence")
        return dict(entries=sum(row.startswith("BODY_ENTER,") for row in rows),
                    returns=sum(row.startswith("SIDE_EFFECT_COMMIT,") for row in rows))

    def no_completed(self):
        files = list(self.root.glob("*/owner-*/root-outbox.db"))
        check(bool(files), "missing Outbox evidence")
        total = 0
        for path in files:
            with closing(sqlite3.connect(path.as_uri() + "?mode=ro", uri=True)) as db:
                rows = db.execute("SELECT event_json FROM session_event_outbox").fetchall()
            values = [json.loads(row[0]) for row in rows]
            check(all(value.get("event_type") in ("TURN_WAITING_USER", "TURN_FAILED", "TURN_COMPLETED", "SESSION_CANCELLED") for value in values),
                  "missing/invalid event type")
            total += len(values)
            check(all(value["event_type"] != "TURN_COMPLETED" for value in values),
                  "a rejected or crashed turn was recorded as completed")
        check(total > 0, "empty Outbox evidence")


def validate_permit(value):
    check(value.get("shadowExists") is True, "invalid permit: shadow missing")
    claim, record = value.get("claim"), value.get("continuation")
    check(isinstance(claim, dict) and isinstance(record, dict), "invalid permit: claim/record missing")
    for mapping, keys in ((claim, ("token", "batchId", "continuationId")),
                          (record, ("owner", "batchId", "continuationId"))):
        check(all(isinstance(mapping.get(k), str) and bool(mapping[k].strip()) for k in keys),
              "invalid permit: identity missing")
        check(type(mapping.get("attempt")) is int and mapping["attempt"] > 0,
              "invalid permit: attempt")
    check(record.get("state") in ("IN_FLIGHT", "EXECUTING", "ABANDONED"), "invalid permit: state")
    if record["state"] != "IN_FLIGHT":
        check(isinstance(record.get("executionId"), str) and bool(record["executionId"].strip()),
              "invalid permit: executionId")
    check(claim["token"] == record["owner"] and all(claim[k] == record[k]
          for k in ("attempt", "batchId", "continuationId")), "invalid permit: incoherent claim")


def same_claim(a, b, execution=True):
    validate_permit(a)
    validate_permit(b)
    check(a["claim"] == b["claim"], "claim changed owner/attempt")
    keys = ["owner", "attempt", "batchId", "continuationId"] + (["executionId"] if execution else [])
    check(all(a["continuation"].get(k) == b["continuation"].get(k) for k in keys), "permit identity changed")


def matrix(case, name):
    if name == "isolation":
        claims = []
        for i in (1, 2):
            session = case.session + "-" + str(i)
            case.run(f"{i}-interrupt", "interrupt", session=session)
            case.run(f"{i}-execute", "resume", 9, session=session, crash=True)
            value = case.run(f"{i}-inspect", "inspect", session=session)["stateSnapshot"]
            claims.append(value["claim"])
            check(case.counts() == dict(entries=i, returns=0), "old counter globally blocked the new operation")
        check(claims[0]["token"] != claims[1]["token"], "distinct operations borrowed one owner")
        case.no_completed()
        return dict(counts=case.counts(), distinct_operations=2)

    case.run("01-interrupt", "interrupt")
    child = case.spawn("02-first", "resume", 9 if name in ("concurrent", "no-fault") else 4,
                       fault=name if name in ("cas-false", "throw-before", "ack-loss") else "none",
                       barrier=True, crash=True)
    ready = case.ready(child)
    before = case.run("02b-inspect", "inspect")["stateSnapshot"]
    check(before["continuation"] == ready["expected"], "barrier does not match the durable record")
    check(case.counts() == dict(entries=0, returns=0), "body entered before execution CAS")

    if name == "concurrent":
        peer = case.run("03-peer", "resume", 4, owner="b", crash=True)
        check("CORE_RESUME_IN_FLIGHT" in peer["error"], "peer failed for an unrelated reason")
        middle = case.run("03b-inspect", "inspect")["stateSnapshot"]
        same_claim(before, middle)
        check(case.counts() == dict(entries=0, returns=0), "second owner entered during first admission")
    if name == "redis-down":
        check(redis_command(case.port, "SAVE").startswith(b"+OK"), "owned RDB save failed")
        case.stop_redis()

    case.release(child)
    result = case.finish(child)
    events = case.events(child)
    check(events.count("CAS_ENTER") > 0, "target execution CAS was not exercised")
    if name == "redis-down":
        check(bool(result.get("inspectionUnavailable")) and "afterFailure" not in result,
              "unavailable inspection was disguised as empty state")
        check("Redis" in result["error"] or "TaskPersistenceException" in result["error"], "no real storage failure")
        case.start()
    after = case.run("04-inspect", "inspect")["stateSnapshot"]

    if name in ("concurrent", "no-fault"):
        check(case.counts() == dict(entries=1, returns=0), "winner must enter actual body exactly once")
        check(after["continuation"]["state"] == "EXECUTING", "no durable winner permit")
        same_claim(before, after, execution=False)
        check(after["continuation"]["executionId"] == ready["proposed"]["executionId"], "wrong CAS execution won")
        check(events.count("CAS_COMMITTED") == 1, "execution CAS must commit exactly once")
    elif name == "ack-loss":
        check(events.count("STORE_ACK_LOST") == events.count("CAS_COMMITTED") == 1, "no real write then lost ACK")
        check("CONTROLLED_EXECUTION_ACK_LOST" in result["error"], "wrong failure branch")
        check(after["continuation"]["state"] == "EXECUTING", "lost ACK cleared the ambiguous permit")
        same_claim(before, after, execution=False)
        check(after["continuation"]["executionId"] == ready["proposed"]["executionId"], "stored execution was not the proposed write")
        check(redis_command(case.port, "SAVE").startswith(b"+OK"), "lost-ACK RDB save failed")
        case.stop_redis()
        case.start()
        restored = case.run("04b-restored-inspect", "inspect")["stateSnapshot"]
        check(restored == after, "lost-ACK permit changed across Redis restart")
        scan = case.run("05-scan", "recover")
        again = case.run("06-scan-again", "recover")
        check(scan["afterRecovery"]["continuation"]["state"] == "ABANDONED", "unknown execution was not retained")
        same_claim(after, scan["afterRecovery"])
        check(scan["afterRecovery"] == again["beforeRecovery"] == again["afterRecovery"], "second scan changed held state")
        retry = case.run("07-retry", "resume", 4)
        check("CORE_RESUME_IN_FLIGHT" in retry["error"], "unknown write was automatically retried")
        same_claim(after, retry["afterFailure"])
    else:
        marker = {"cas-false": "CAS_REJECTED_INJECTED", "throw-before": "STORE_BEFORE_WRITE"}.get(name)
        if marker:
            check(marker in events, "specified storage fault was not injected")
        check("CAS_COMMITTED" not in events, "a before-write failure committed the execution")
        check(after["continuation"]["state"] == "IN_FLIGHT" and not after["continuation"].get("executionId"),
              "a failed execution write produced a permit")
        same_claim(before, after)
        if name == "cas-false":
            check("CORE_RESUME_STALE" in result["error"], "CAS false did not reach the production fence")
        if name == "throw-before":
            check("CONTROLLED_STORE_BEFORE_WRITE" in result["error"], "wrong write failure")
    if name not in ("concurrent", "no-fault"):
        check(case.counts() == dict(entries=0, returns=0), "storage failure entered the real bank body")
    case.no_completed()
    return dict(counts=case.counts(), events=events, final_state=after["continuation"]["state"])


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--module", type=Path, required=True)
    parser.add_argument("--evidence", type=Path, required=True)
    parser.add_argument("--redis", type=Path, required=True)
    parser.add_argument("--java", type=Path, required=True)
    parser.add_argument("--case", choices=["all", "concurrent", "isolation", "cas-false", "throw-before", "ack-loss", "redis-down", "no-fault"], default="all")
    args = parser.parse_args()
    module, root = args.module.resolve(), args.evidence.resolve()
    root.mkdir(parents=True, exist_ok=False)
    report = module / "target/surefire-reports/TEST-com.bankdemo.jiuwen.result.BankConfirmationRecoveryProcessTest.xml"
    xml = ET.parse(report).getroot()
    props = {p.get("name"): p.get("value") for p in xml.find("properties")}
    cp = props.get("surefire.test.class.path") or props.get("java.class.path")
    check(bool(cp) and "test-classes" in cp, "missing compiled fixture classpath")
    check(all(Path(p).exists() for p in cp.split(os.pathsep)), "classpath no longer matches artifacts")
    argfile = root / "java.args"
    argfile.write_text('-cp\n"' + cp.replace("\\", "/") + '"\n', encoding="utf-8")
    names = ["concurrent", "isolation", "cas-false", "throw-before", "ack-loss", "redis-down", "no-fault"] if args.case == "all" else [args.case]
    summary = {"scope": "P-layer controlled transport and original bank function; not native A2A or external banking commit",
               "complete": False, "required_cases": names, "cases": {}}
    sources = [Path(__file__).resolve(), Path(__file__).with_name("jiuwen_confirmation_permit_recovery.py").resolve(),
               module / "src/test/java/com/bankdemo/jiuwen/result/BankConfirmationRecoveryProcess.java",
               module / "src/test/java/com/openjiuwen/service/app/orchestrator/BankContinuationRecoveryDriver.java"]
    classes = list((module / "target/test-classes").rglob("BankConfirmationRecoveryProcess*.class"))
    classes += list((module / "target/test-classes").rglob("BankContinuationRecoveryDriver*.class"))
    check(bool(classes), "missing compiled fixture classes")
    summary["sha256"] = {str(p): hashlib.sha256(p.read_bytes()).hexdigest() for p in sources + classes}
    dependencies = [Path(p) for p in cp.split(os.pathsep) if Path(p).suffix == ".jar"]
    summary["dependency_sha256"] = {str(p): hashlib.sha256(p.read_bytes()).hexdigest() for p in dependencies}
    summary["classpath_sha256"] = hashlib.sha256(argfile.read_bytes()).hexdigest()
    for name in names:
        case = Case(root / name, module, args.java, args.redis, argfile)
        try:
            summary["cases"][name] = matrix(case, name)
            (root / "summary.json").write_text(json.dumps(summary, indent=2), encoding="utf-8")
            print("PASS " + name, flush=True)
        except BaseException as failure:
            summary["failed_case"] = name
            summary["failure_type"] = type(failure).__name__
            (root / "summary.json").write_text(json.dumps(summary, indent=2), encoding="utf-8")
            raise
        finally:
            case.close()
    for category in ("sha256", "dependency_sha256"):
        check(all(hashlib.sha256(Path(p).read_bytes()).hexdigest() == digest
                  for p, digest in summary[category].items()), "source/classes/dependencies changed during matrix")
    summary["complete"] = True
    (root / "summary.json").write_text(json.dumps(summary, indent=2), encoding="utf-8")
    print(json.dumps({"cases_passed": len(summary["cases"]), "evidence": str(root)}))


if __name__ == "__main__":
    main()
