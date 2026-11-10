"""Validate the P10 business capture receipt against its original response files."""

import argparse
import hashlib
import json
import re
import sys
from pathlib import Path
from urllib.parse import urlsplit


CAPTURE_SCHEMA_V1 = "p10-pl-captures-v1"
CAPTURE_SCHEMA_V2 = "p10-pl-captures-v2"


def checks(run_id):
    for stack in ("legacy", "jiuwen"):
        for scenario, key in (("balance", "bal"), ("wealth", "wlt")):
            session = f"pl-{stack}-{key}-{run_id}"
            prefix = f"{stack}-chat-{scenario}"
            if stack == "legacy" and scenario == "wealth":
                for turn in range(1, 4):
                    yield f"{prefix}-turn{turn}", f"{prefix}-{run_id}-turn{turn}.json", session, "COMPLETED" if turn == 3 else "INTERRUPTED"
            else:
                ext = "json" if stack == "legacy" else "sse"
                yield prefix, f"{prefix}-{run_id}.{ext}", session, "COMPLETED"
    yield "legacy-state", f"legacy-state-{run_id}.json", f"pl-legacy-state-{run_id}", "STATE"
    yield "jiuwen-runtime-info", f"jiuwen-runtime-info-{run_id}.json", None, "READY"


def nonblank(value):
    return isinstance(value, str) and bool(value.strip())


def endpoint(name, expected):
    if expected == "STATE":
        return "/api/bank/state"
    if expected == "READY":
        return "/api/jiuwen/workflow-bank/runtime-info"
    return "/api/bank/chat" if name.startswith("legacy-") else "/api/jiuwen/workflow-bank/chat"


def v1_text_length(raw):
    # v1 records decoded text length in its "bytes" field. Saved Windows
    # SSE files use CRLF, while the historical response counted LF.
    return len(raw.decode("utf-8").replace("\r\n", "\n").encode("utf-16-le")) // 2


def check_body(raw, filename, expected, session):
    if filename.endswith(".sse"):
        payloads = [line[5:].strip() for line in raw.decode("utf-8").splitlines() if line.startswith("data:")]
        frames = [json.loads(payload) for payload in payloads if payload != "[DONE]"]
        terminal = [frame for frame in frames if frame.get("terminal") is True]
        if not frames or terminal != [frames[-1]] or any(
            frame.get("type") in {"ERROR", "CANCELLED"} for frame in frames
        ):
            return False
        last = terminal[0]
        ids = ("turn_id", "request_id", "trace_id")
        return (
            last.get("type") == "COMPLETE" and last.get("outcome") == "completed"
            and last.get("streamingComplete") is True and payloads.count("[DONE]") == 1
            and payloads[-1] == "[DONE]"
            and any(frame.get("type") == "CHUNK" and nonblank(frame.get("content")) for frame in frames)
            and all(nonblank(last.get(key)) for key in ids)
            and all(frame.get("session_id") == session and all(frame.get(key) == last[key] for key in ids)
                    for frame in frames)
        )
    body = json.loads(raw)
    if expected == "STATE":
        return body.get("sessionId") == session
    if expected == "READY":
        return body.get("ready") is True
    if body.get("status") != expected or body.get("errorMessage"):
        return False
    if "-wealth-" in filename and body.get("intent") != "WEALTH_RECOMMEND":
        return False
    if expected == "INTERRUPTED":
        return nonblank(body.get("question"))
    return not body.get("question") and nonblank(body.get("content"))


def verify(receipt_path, *, require_v2=False, check_phase=True):
    receipt_bytes = receipt_path.read_bytes()
    receipt = json.loads(receipt_bytes)
    run_id = receipt["runId"]
    schema = receipt["schema"]
    if schema not in (CAPTURE_SCHEMA_V1, CAPTURE_SCHEMA_V2) or not re.fullmatch(r"[A-Za-z0-9_-]+", run_id):
        raise ValueError("invalid receipt schema or run ID")
    bound = schema == CAPTURE_SCHEMA_V2
    if require_v2 and not bound:
        raise ValueError("a v2 capture receipt is required")
    owner_ports = receipt["ownerPorts"] if bound else None
    if bound and (
        not isinstance(owner_ports, dict) or set(owner_ports) != {"legacy", "jiuwen"}
        or any(type(port) is not int or not 1 <= port <= 65535 for port in owner_ports.values())
        or owner_ports["legacy"] == owner_ports["jiuwen"]
    ):
        raise ValueError("invalid distinct stack owner ports")
    entries = receipt["captures"]
    expected_checks = list(checks(run_id))
    entry_names = [entry["name"] for entry in entries]
    if sorted(entry_names) != sorted(name for name, *_ in expected_checks):
        raise ValueError("missing, duplicate, or unexpected capture")
    wealth_names = [name for name in entry_names if name.startswith("legacy-chat-wealth-turn")]
    if wealth_names != [f"legacy-chat-wealth-turn{turn}" for turn in range(1, 4)]:
        raise ValueError("wrong Legacy wealth turn order")
    by_name = {entry["name"]: entry for entry in entries}
    items = []
    for name, filename, session, expected in expected_checks:
        entry = by_name[name]
        result = {"name": name, "expected": expected, "file": filename}
        try:
            url = urlsplit(entry["url"])
            query = f"sessionId={session}" if session else ""
            if ((url.scheme, url.hostname, url.path, url.query) !=
                    ("http", "127.0.0.1", endpoint(name, expected), query)
                    or url.username is not None or url.password is not None or url.fragment):
                raise ValueError("capture endpoint or session mismatch")
            if bound and url.port != owner_ports[name.split("-", 1)[0]]:
                raise ValueError("capture port does not match the recorded stack owner")
            status = entry["status"]
            if (Path(entry["file"]).name != filename or (check_phase and status != 200)
                    or (bound and (type(status) is not int or not (status == 0 or 100 <= status <= 599)))):
                raise ValueError("capture filename or HTTP status mismatch")
            raw = receipt_path.with_name(filename).read_bytes()
            result["sha256"] = hashlib.sha256(raw).hexdigest()
            if bound and "sha256" not in entry:
                raise ValueError("response SHA-256 required for v2 capture")
            if "sha256" in entry and entry["sha256"] != result["sha256"]:
                raise ValueError("response SHA-256 mismatch")
            size = len(raw) if bound else v1_text_length(raw)
            if size != entry["bytes"] or (bound and type(entry["bytes"]) is not int):
                raise ValueError("response raw byte length mismatch" if bound else "v1 response text length mismatch")
            if check_phase and not check_body(raw, filename, expected, session):
                raise ValueError("response does not match expected phase")
        except (OSError, ValueError, TypeError, AttributeError, KeyError) as exc:
            result.update(verdict="FAIL", reason=str(exc))
        else:
            result["verdict"] = "PASS"
        items.append(result)
    return {
        "schema": "p10-business-capture-verification-v1",
        "scope": "captured response phase checks" if check_phase else "captured response integrity checks",
        "receiptMode": "raw-bytes-and-recorded-owner-port" if bound else "legacy-phase-diagnostic",
        "declaredResponseSha256Count": sum("sha256" in entry for entry in entries),
        "runId": run_id,
        "originalReceiptSha256": hashlib.sha256(receipt_bytes).hexdigest(),
        "originalVerdict": receipt.get("verdict"),
        "verdict": "PASS" if all(item["verdict"] == "PASS" for item in items) else "FAIL",
        "items": items,
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--receipt", type=Path, required=True)
    parser.add_argument("--out", type=Path, required=True)
    parser.add_argument("--require-v2", action="store_true", help="reject historical v1 phase-only receipts")
    args = parser.parse_args()
    try:
        result = verify(args.receipt, require_v2=args.require_v2)
        with args.out.open("x", encoding="utf-8") as out:
            json.dump(result, out, ensure_ascii=False, indent=2)
            out.write("\n")
    except (OSError, ValueError, TypeError, AttributeError, KeyError) as exc:
        print(str(exc), file=sys.stderr)
        return 2
    print(f"{result['runId']}: {result['verdict']} ({result['scope']})")
    return int(result["verdict"] != "PASS")


if __name__ == "__main__":
    sys.exit(main())
