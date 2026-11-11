"""Record Collector-to-platform acknowledgements for one frozen local P05 run."""

import argparse
import hashlib
import hmac
import http.client
import json
import os
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

SIGNALS = {f"/v1/{signal}": signal for signal in ("traces", "metrics", "logs")}
MAX_BYTES = 8 * 1024 * 1024


def digest(raw):
    return hashlib.sha256(raw).hexdigest()


def trace_count(raw):
    try:
        packet = json.loads(raw)
        return sum(
            len(scope.get("spans") or [])
            for resource in packet.get("resourceSpans") or []
            for scope in resource.get("scopeSpans") or []
        )
    except (ValueError, AttributeError, TypeError, RecursionError):
        return None


class Recorder:
    def __init__(self, args):
        self.run_dir = args.run_dir.resolve(strict=True)
        self.identity = {
            "runId": self.run_dir.name,
            "scope": args.scope,
            "recorderPid": os.getpid(),
            "backendPid": args.backend_pid,
            "freezeSha256": args.freeze_sha256,
        }
        self.backend_port = args.backend_port
        inbound = os.environ.get("P05_RECORDER_INBOUND_TOKEN", "")
        platform = os.environ.get("P05_RECORDER_PLATFORM_TOKEN", "")
        if not inbound.strip() or not platform.strip() or inbound == platform:
            raise ValueError("Separate recorder credentials are required")
        self.inbound_authorization = "Bearer " + inbound
        self.platform_authorization = "Bearer " + platform
        self.binding_file = self.run_dir / "collector-recorder-binding.json"
        self.proof_file = self.run_dir / "collector-drain-proof.json"
        self.lock = threading.Lock()
        self.expected = {}
        self.attempts = []
        self.binding = None
        retained = set(getattr(args, "retain_wire_signal", []))
        if args.retain_trace_wire:
            retained.add("traces")
        directories = {"traces": "trace", "metrics": "metrics", "logs": "logs"}
        if not retained.issubset(directories):
            raise ValueError("Unknown retained wire signal")
        self.wire_dirs = {
            signal: self.run_dir / f"collector-{directories[signal]}-wire" for signal in sorted(retained)
        }
        self.wire_dir = self.wire_dirs.get("traces")  # Preserve the existing trace-only interface/path.
        if self.proof_file.exists() or self.binding_file.exists():
            raise ValueError("Recorder run already has a binding or proof")
        for directory in self.wire_dirs.values():
            directory.mkdir()

    def collector_pid(self):
        with self.lock:
            try:
                value = json.loads(self.binding_file.read_bytes())
                if any(value.get(key) != expected for key, expected in self.identity.items()):
                    return None
                pid = value.get("collectorPid")
                if type(pid) is not int or pid <= 0 or self.binding not in (None, pid):
                    return None
                self.binding = pid
                return pid
            except (FileNotFoundError, ValueError, AttributeError):
                return None

    def publish(self, collector_pid):
        snapshot = {
            **self.identity,
            "collectorPid": collector_pid,
            "expected": list(self.expected.values()),
            "attempts": self.attempts,
        }
        temp = self.proof_file.with_suffix(".next")
        temp.write_text(json.dumps(snapshot, separators=(",", ":")), encoding="utf-8")
        for attempt in range(5):
            try:
                temp.replace(self.proof_file)
                return
            except PermissionError:
                if attempt == 4:
                    raise
                time.sleep(0.02)

    def save_wire(self, attempt, name, raw):
        directory = self.wire_dirs.get(attempt["signal"])
        if directory is None:
            return
        path = directory / f"attempt-{attempt['physicalAttempt']:06d}.{name}.bin"
        temporary = path.with_suffix(".next")
        with temporary.open("xb") as stream:
            stream.write(raw)
        temporary.replace(path)
        attempt[name + "Wire"] = {
            "path": path.relative_to(self.run_dir).as_posix(), "bytes": len(raw), "sha256": digest(raw),
        }

    def begin(self, collector_pid, signal, raw, content_type=None):
        key = digest(raw)
        with self.lock:
            expected = {"signal": signal, "bodySha256": key}
            if signal == "traces":
                expected["recordCount"] = trace_count(raw)
            self.expected.setdefault((signal, key), expected)
            attempt = {
                "physicalAttempt": len(self.attempts) + 1, "signal": signal, "bodySha256": key,
                "platformResponseState": "NOT_RECEIVED", "collectorResponseFlushed": False,
            }
            if content_type is not None:
                attempt["requestContentType"] = content_type
            self.save_wire(attempt, "request", raw)
            self.attempts.append(attempt)
            self.publish(collector_pid)
            return attempt

    def observe_response(self, collector_pid, attempt, state, status, raw=None):
        with self.lock:
            attempt.update(platformResponseState=state, platformHttpObserved=status)
            if raw is not None:
                name = "response" if state == "COMPLETE" else "responsePrefix"
                self.save_wire(attempt, name, raw)
                if state == "COMPLETE":
                    attempt["responseSha256"] = digest(raw)
            self.publish(collector_pid)

    def finish(self, collector_pid, attempt, status, body, content_type="application/json"):
        try:
            envelope = json.loads(body) if content_type.split(";", 1)[0].strip().lower() == "application/json" else {}
            if not isinstance(envelope, dict):
                envelope = {}
        except (ValueError, RecursionError):
            envelope = {}
        data = envelope.get("data")
        if not isinstance(data, dict):
            data = {}
        with self.lock:
            attempt.update(http=status, appCode=envelope.get("code"), responseContentType=content_type,
                           responseSha256=digest(body), collectorResponseFlushed=True)
            if attempt["signal"] == "traces":
                attempt.update({key: data.get(key) for key in ("parsed", "failed", "quarantined", "partial")})
            self.publish(collector_pid)


class Handler(BaseHTTPRequestHandler):
    def log_message(self, *unused):
        pass

    @property
    def recorder(self):
        return self.server.recorder

    def setup(self):
        self.request.settimeout(6)
        super().setup()

    def respond(self, status, body, content_type="application/json"):
        self.send_response(status)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)
        self.wfile.flush()

    def do_GET(self):
        if self.path != "/ready":
            self.send_error(404)
            return
        body = json.dumps({**self.recorder.identity, "collectorPid": self.recorder.collector_pid()}).encode("utf-8")
        self.respond(200, body)

    def do_POST(self):
        signal = SIGNALS.get(self.path)
        if signal is None:
            self.send_error(404)
            return
        supplied = self.headers.get("Authorization", "")
        if not hmac.compare_digest(supplied.encode("utf-8"), self.recorder.inbound_authorization.encode("utf-8")):
            self.send_error(401)
            return
        collector_pid = self.recorder.collector_pid()
        if collector_pid is None:
            self.send_error(503)
            return
        content_type = self.headers.get("Content-Type", "")
        if (self.headers.get("Content-Encoding", "identity") != "identity"
                or self.headers.get("Transfer-Encoding")
                or self.headers.get_content_type() not in {"application/json", "application/x-protobuf"}):
            self.send_error(415)
            return
        try:
            length = int(self.headers["Content-Length"])
        except (TypeError, ValueError):
            self.send_error(411)
            return
        if not 0 < length <= MAX_BYTES:
            self.send_error(413)
            return
        try:
            raw = self.rfile.read(length)
        except OSError:
            return
        if len(raw) != length:
            self.send_error(400)
            return
        try:
            attempt = self.recorder.begin(collector_pid, signal, raw, content_type)
        except OSError:
            os._exit(1)  # A stale proof must lose its live recorder owner.
        connection = http.client.HTTPConnection("127.0.0.1", self.recorder.backend_port, timeout=6)
        status = None
        body = None
        response_state = "NOT_RECEIVED"
        try:
            connection.request("POST", self.path, body=raw, headers={
                "Content-Type": content_type, "Authorization": self.recorder.platform_authorization,
            })
            reply = connection.getresponse()
            status = reply.status
            expected_length = reply.length
            content_type = reply.getheader("Content-Type", "application/json")
            body = reply.read(MAX_BYTES + 1)
            if len(body) > MAX_BYTES:
                response_state, body = "OVERSIZE", None
            elif expected_length is not None and len(body) != expected_length:
                response_state = "TRUNCATED"
            else:
                response_state = "COMPLETE"
        except http.client.IncompleteRead as failure:
            response_state, body = "TRUNCATED", failure.partial
        except (OSError, http.client.HTTPException):
            response_state = "READ_FAILED" if status is not None else "NOT_RECEIVED"
        finally:
            connection.close()
        try:
            self.recorder.observe_response(collector_pid, attempt, response_state, status, body)
        except OSError:
            os._exit(1)
        if response_state != "COMPLETE":
            self.send_error(502)
            return
        try:
            self.respond(status, body, content_type)
        except OSError:
            return
        try:
            self.recorder.finish(collector_pid, attempt, status, body, content_type)
        except OSError:
            os._exit(1)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--run-dir", type=Path, required=True)
    parser.add_argument("--scope", choices=("TEST_ONLY", "NATIVE"), required=True)
    parser.add_argument("--port", type=int, required=True)
    parser.add_argument("--backend-port", type=int, required=True)
    parser.add_argument("--backend-pid", type=int, required=True)
    parser.add_argument("--freeze-sha256", required=True)
    parser.add_argument("--retain-trace-wire", action="store_true",
                        help="Retain trace request and response entity bytes in the private run directory")
    parser.add_argument("--retain-wire-signal", choices=("traces", "metrics", "logs"),
                        action="append", default=[],
                        help="Opt in to entity-byte retention for one signal; repeat to select more signals")
    args = parser.parse_args()
    if not all(1 <= value <= 65535 for value in (args.port, args.backend_port)):
        parser.error("Ports must be positive loopback port numbers")
    if args.port == args.backend_port or args.backend_pid <= 0:
        parser.error("Backend identity must be separate")
    if len(args.freeze_sha256) != 64 or any(c not in "0123456789abcdef" for c in args.freeze_sha256):
        parser.error("Invalid freeze SHA256")
    recorder = Recorder(args)
    with ThreadingHTTPServer(("127.0.0.1", args.port), Handler) as server:
        server.recorder = recorder
        server.serve_forever()


if __name__ == "__main__":
    main()
