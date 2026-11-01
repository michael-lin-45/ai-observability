"""Run the test-only bank-body/production-continuation fixture across JVM and Redis restarts.

Requires a compiled business-result test module and its matching Surefire classpath report.
This is P-layer evidence; it does not claim native A2A, real banking commits, UI or Replay.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
from pathlib import Path
import socket
import subprocess
import time
import xml.etree.ElementTree as ET


def check(condition: bool, message: str) -> None:
    if not condition:
        raise AssertionError(message)


def run_child(command: list[str], cwd: Path, log: Path, sidecar: Path, timeout: float) -> int:
    started = time.monotonic()
    timed_out = False
    with log.open("wb") as stream:
        child = subprocess.Popen(command, cwd=cwd, stdout=stream, stderr=subprocess.STDOUT)
        try:
            code = child.wait(timeout=timeout)
        except subprocess.TimeoutExpired:
            child.kill()
            code = child.wait(timeout=10)
            timed_out = True
    sidecar.write_text(json.dumps({"exit": code, "timed_out": timed_out,
                                  "seconds": time.monotonic() - started}, indent=2), encoding="utf-8")
    if timed_out:
        raise TimeoutError("test JVM timed out")
    return code


def redis_command(port: int, *words: str, may_close: bool = False) -> bytes:
    data = f"*{len(words)}\r\n".encode()
    for word in words:
        value = word.encode()
        data += f"${len(value)}\r\n".encode() + value + b"\r\n"
    with socket.create_connection(("127.0.0.1", port), timeout=2) as stream:
        stream.sendall(data)
        reply = stream.recv(8192)
    if reply.startswith(b"-") or (not reply and not may_close):
        raise RuntimeError("owned Redis command failed: " + reply.decode(errors="replace"))
    return reply


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--module", type=Path, required=True)
    parser.add_argument("--evidence", type=Path, required=True)
    parser.add_argument("--redis", type=Path, required=True)
    parser.add_argument("--java", type=Path, required=True)
    args = parser.parse_args()
    module, evidence = args.module.resolve(), args.evidence.resolve()
    # Never overwrite an earlier candidate's evidence or persistence files.
    evidence.mkdir(parents=True, exist_ok=False)
    report = module / "target/surefire-reports/TEST-com.bankdemo.jiuwen.result.BankConfirmationRecoveryProcessTest.xml"
    root = ET.parse(report).getroot()
    props = {p.get("name"): p.get("value") for p in root.find("properties")}
    classpath = props.get("surefire.test.class.path") or props.get("java.class.path")
    if not classpath or "test-classes" not in classpath:
        raise RuntimeError("matching compiled test classpath is missing")
    for item in classpath.split(os.pathsep):
        if not Path(item).exists():
            raise RuntimeError("test classpath entry no longer exists: " + item)
    argfile = evidence / "java.args"
    argfile.write_text('-cp\n"' + classpath.replace("\\", "/") + '"\n', encoding="utf-8")

    results = []
    for crash, committed in (("--crash-after-body", 0), ("--crash-after-commit", 1)):
        case = evidence / crash.removeprefix("--")
        case.mkdir()
        redis_dir = case / "redis"
        redis_dir.mkdir()
        with socket.socket() as free:
            free.bind(("127.0.0.1", 0))
            port = free.getsockname()[1]
        process = None
        log_stream = (case / "redis.log").open("ab")

        def start() -> None:
            nonlocal process
            process = subprocess.Popen([str(args.redis), "--bind", "127.0.0.1", "--port", str(port),
                                        "--dir", str(redis_dir), "--dbfilename", "permit.rdb", "--appendonly", "no"],
                                       stdout=log_stream, stderr=subprocess.STDOUT)
            deadline = time.monotonic() + 10
            while time.monotonic() < deadline:
                if process.poll() is not None:
                    raise RuntimeError("owned Redis exited before readiness")
                try:
                    if redis_command(port, "PING").startswith(b"+PONG"):
                        info = redis_command(port, "INFO", "server")
                        check(b"process_id:" + str(process.pid).encode() in info.splitlines(),
                              "owned Redis lost the port bind race")
                        return
                except OSError:
                    time.sleep(.02)
            raise RuntimeError("owned Redis readiness timed out")

        def stop() -> None:
            nonlocal process
            if process is None:
                return
            if process.poll() is None:
                process.terminate()
                try:
                    process.wait(timeout=10)
                except subprocess.TimeoutExpired:
                    process.kill()
                    process.wait(timeout=10)
            process = None

        def run(label: str, phase: str, expected: int, *extra: str) -> dict:
            output = case / (label + ".json")
            command = [str(args.java), "@" + str(argfile),
                       "com.bankdemo.jiuwen.result.BankConfirmationRecoveryProcess", "--phase", phase,
                       "--db", str(case / "checkpoint.db"), "--counter", str(case / "counter.csv"),
                       "--obs", str(case / "obs.jsonl"), "--evidence", str(output),
                       "--workspace", str(case), "--session", "permit-" + case.name,
                       "--redis-port", str(port)]
            if phase == "resume":
                command += ["--decision", "confirm"]
            command += list(extra)
            sidecar_path = case / (label + ".exit.json")
            code = run_child(command, module, case / (label + ".log"), sidecar_path, 120)
            sidecar = json.loads(sidecar_path.read_text(encoding="utf-8"))
            sidecar["expected_exit"] = expected
            sidecar_path.write_text(json.dumps(sidecar, indent=2), encoding="utf-8")
            if code != expected:
                raise AssertionError(f"{case.name}/{label}: expected {expected}, actual {code}; inspect preserved evidence")
            if code == 9:
                # Runtime.halt deliberately bypasses finally and the normal JSON writer.
                return sidecar
            return json.loads(output.read_text(encoding="utf-8"))

        try:
            start()
            run("01-interrupt", "interrupt", 0)
            run("02-crash", "resume", 9, crash)
            check(redis_command(port, "SAVE").startswith(b"+OK"), "Redis SAVE failed")
            rdb = redis_dir / "permit.rdb"
            saved = hashlib.sha256(rdb.read_bytes()).hexdigest()
            stop()
            start()
            recovered = run("03-scan", "recover", 0)
            scanned_again = run("03b-scan-again", "recover", 0)
            retry = run("04-retry", "resume", 4)
            a = recovered["beforeRecovery"]["continuation"]
            b = recovered["afterRecovery"]["continuation"]
            c = retry["afterFailure"]["continuation"]
            check(a["state"] == "EXECUTING" and b["state"] == c["state"] == "ABANDONED", "invalid recovery states")
            check(scanned_again["beforeRecovery"] == scanned_again["afterRecovery"] == recovered["afterRecovery"],
                  "a second scan changed the held execution")
            identity = ("batchId", "continuationId", "owner", "attempt", "executionId")
            check(all(a[k] == b[k] == c[k] for k in identity), "execution permit identity changed")
            check(recovered["beforeRecovery"]["claim"] == recovered["afterRecovery"]["claim"] == retry["afterFailure"]["claim"], "claim changed")
            check("CORE_RESUME_IN_FLIGHT" in retry["error"], "retry did not hit production fence")
            lines = (case / "counter.csv").read_text(encoding="utf-8").splitlines()
            entered = sum(row.startswith("BODY_ENTER,") for row in lines)
            returned = sum(row.startswith("SIDE_EFFECT_COMMIT,") for row in lines)
            check(entered == 1 and returned == committed, "bank body reentered or returned unexpectedly")
            results.append({"case": case.name, "redis_restarted": True, "rdb_sha256": saved,
                            "body_entries_total": entered, "demo_body_returns_total": returned,
                            "same_execution_permit": True, "final_state": c["state"]})
        finally:
            stop()
            log_stream.close()
    (evidence / "summary.json").write_text(json.dumps({"scope": "test transport + real bank body + production continuation gate; not native A2A",
                                                       "cases": results}, indent=2), encoding="utf-8")
    print(json.dumps({"cases_passed": len(results), "evidence": str(evidence)}))


if __name__ == "__main__":
    main()
