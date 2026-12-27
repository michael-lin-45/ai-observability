"""One retry owner. Only authenticated, keyed receipt history can advance confirmation."""
from __future__ import annotations

from functools import lru_cache
from hashlib import sha256
from pathlib import Path
import math
import random
import time
from types import ModuleType
from uuid import UUID

from .reliable import Closed, digest, number, require

WIRE_SHA = "71033d619b6644c144bb321a97230f626bab5a0c4aa49819d227c58c65b1ea87"
RECEIPT_FIELDS = {"receipt_id", "producer", "event_id", "point_no", "source_version",
                  "seq_no", "outcome", "reason", "revision", "digest"}
MAX_ATTEMPTS = 7


@lru_cache(maxsize=1)
def wire_library():
    """Use only the checked-in IF15 codec. No sys.path search or mutable bytecode cache."""
    path = Path(__file__).resolve().parents[2] / "external-python" / "if15_wire.py"
    require(path.is_file() and path.resolve() == path, "IF15_SOURCE")
    raw = path.read_bytes().replace(b"\r\n", b"\n")
    require(sha256(raw).hexdigest() == WIRE_SHA, "IF15_DIGEST")
    module = ModuleType("dify_if15_wire")
    exec(compile(raw, str(path), "exec"), vars(module))
    return module


def project(scope, row):
    wire = wire_library()
    content = tuple(row[key] for key in ("request_id", "direction", "value", "model",
                                         "start_ns", "end_ns", "version"))
    require(row["content_sha"] == digest([row["event"], content]), "STATE_CONTENT")
    request = UUID(row["request_id"]).hex.translate(str.maketrans(
        "0123456789abcdef", "abcdefghijklmnop"))
    tags = {"gen_ai.request.model": row["model"], "gen_ai.token.type": row["direction"],
            "obs.m1.event": row["event"], "obs.m1.sequence": str(row["seq"]),
            "obs.m1.request": "rq-" + request, "obs.m1.ordinal": "0",
            "obs.m1.version": str(row["version"]), "obs.m1.size": "1"}
    args = (scope.producer, tags, row["start_ns"], row["end_ns"], row["value"])
    expected = wire.platform_digest(*args)
    require(row["platform_sha"] in (None, expected), "STATE_DIGEST")
    return wire.encode([wire.resource_metric(*args)], "json"), expected


def check(scope, row, history, expected):
    """Same strict position, version, digest and commit-chain checks as IF15 r2."""
    if type(history) is not list or len(history) > 64:
        return "INVALID_HISTORY", None, None
    if not history:
        return "MISSING", None, None
    last, revision = 0, None
    for record in history:
        if type(record) is not dict or set(record) != RECEIPT_FIELDS:
            return "RECEIPT_SHAPE", None, None
        current = record["receipt_id"]
        if (not number(current) or current <= last or record["producer"] != scope.producer
                or record["event_id"] != row["event"] or not number(record["point_no"], 0, 0)
                or not number(record["source_version"]) or record["source_version"] != row["version"]
                or not number(record["seq_no"]) or record["seq_no"] != row["seq"]):
            return "RECEIPT_POSITION", None, None
        last = current
        outcome = record["outcome"]
        if outcome in ("REJECTED", "CONFLICT") and number(record["revision"], 0):
            return outcome, last, record["revision"]
        if outcome not in ("COMMITTED", "DUPLICATE"):
            return "NON_TERMINAL", None, None
        if (record["reason"] != "" or record["digest"] != expected
                or not number(record["revision"])):
            return "RECEIPT_CONTENT", None, None
        if outcome == "COMMITTED" and revision is None:
            revision = record["revision"]
        elif outcome != "DUPLICATE" or revision != record["revision"]:
            return "RECEIPT_HISTORY", None, None
    return ("DUPLICATE_MATCHED" if len(history) > 1 else "COMMITTED", last, revision)


def _observe(db, row, observation, expected):
    reason, receipt_id, revision = observation
    if reason in ("COMMITTED", "DUPLICATE_MATCHED"):
        confirmed = db.execute("SELECT confirmed FROM lease").fetchone()[0]
        if confirmed + 1 == row["seq"]:
            db.execute("UPDATE lease SET confirmed=?", (row["seq"],))
            state = "CONFIRMED"
        else:
            # A subsequent pass must read this receipt again after any earlier hole closes.
            state = "HELD"
    elif reason in ("REJECTED", "CONFLICT"):
        state = "QUARANTINED"
    else:
        state = "VERIFY"
    db.execute("UPDATE queue SET state=?,reason=?,receipt_id=?,revision=?,platform_sha=? WHERE seq=?",
               (state, reason, receipt_id, revision, expected, row["seq"]))
    return state


def _lookup(delivery, gateway, row, expected):
    require(gateway.scope == delivery.scope, "ROUTE_SCOPE")
    delivery._grant()
    try:
        history = gateway.lookup(row["event"])
    except Closed as error:
        if error.args == ("AUTH_DENIED",):
            delivery.revoke()
        raise
    return check(delivery.scope, row, history, expected)


def reconcile(delivery, gateway):
    """Read-only at the remote endpoint. A late response cannot cross a lease handoff."""
    with delivery._transaction() as db:
        rows = db.execute("SELECT * FROM queue WHERE state IN ('VERIFY','HELD') ORDER BY seq").fetchall()
    for row in rows:
        _, expected = project(delivery.scope, row)
        observed = _lookup(delivery, gateway, row, expected)
        with delivery._transaction() as db:
            current = db.execute("SELECT * FROM queue WHERE seq=?", (row["seq"],)).fetchone()
            if current["state"] in ("VERIFY", "HELD"):
                _observe(db, row, observed, expected)
    with delivery._transaction() as db:
        return db.execute("SELECT confirmed FROM lease").fetchone()[0]


def tick(delivery, gateway, *, now=None):
    """Attempt at most one point. Durable VERIFY must precede every side effect."""
    real_clock = now is None
    now = int(time.time()) if real_clock else now
    require(number(now, 0) and gateway.scope == delivery.scope, "ROUTE_OR_CLOCK")
    with delivery._transaction() as db:
        if db.execute("SELECT resume_at FROM lease").fetchone()[0] > now:
            return "BACKOFF"
        waiting = db.execute("SELECT 1 FROM queue WHERE state='VERIFY' LIMIT 1").fetchone()
        row = db.execute("SELECT * FROM queue WHERE state IN ('READY','RETRY') "
                         "ORDER BY seq LIMIT 1").fetchone()
    if waiting or row is None:
        reconcile(delivery, gateway)
        return "RECONCILE" if waiting else "IDLE"
    payload, expected = project(delivery.scope, row)
    observation = _lookup(delivery, gateway, row, expected)
    with delivery._transaction() as db:
        current = db.execute("SELECT * FROM queue WHERE seq=?", (row["seq"],)).fetchone()
        require(current == row and db.execute("SELECT resume_at FROM lease").fetchone()[0] <= now,
                "CONCURRENT_CLAIM")
        if observation[0] != "MISSING":
            return _observe(db, row, observation, expected)
        require(row["attempts"] < MAX_ATTEMPTS, "ATTEMPT_LIMIT")
        db.execute("UPDATE queue SET state='VERIFY',reason='IN_FLIGHT',platform_sha=?,"
                   "attempts=attempts+1 WHERE seq=?", (expected, row["seq"]))
    # Serialize the actual POST with revocation. On unwinding or process death the
    # committed VERIFY survives, even when the response never reaches this caller.
    with delivery._transaction() as db:
        current = db.execute("SELECT * FROM queue WHERE seq=?", (row["seq"],)).fetchone()
        require(current["state"] == "VERIFY" and current["reason"] == "IN_FLIGHT",
                "CLAIM_CHANGED")
        delivery._grant()
        try:
            status, body, delay = gateway._submit(payload)
        except ConnectionRefusedError:
            status, body, delay = 503, b"", 0
        except OSError:
            status, body, delay = None, b"", 0
        state, summary = "VERIFY", "TRANSPORT_UNKNOWN"
        if status in (401, 403):
            db.execute("UPDATE lease SET suspended=1")
            summary = "AUTH_DENIED"
        elif status in (429, 503):
            attempts = current["attempts"]
            if attempts == MAX_ATTEMPTS:
                state, summary = "EXHAUSTED", "RETRY_EXHAUSTED"
            elif number(delay, 0, 2**31 - 1):
                wait = max(delay, random.randint(1, min(60, 2 ** (attempts - 1))))
                received = math.ceil(time.time()) if real_clock else now
                db.execute("UPDATE lease SET resume_at=?", (received + wait,))
                state, summary = "RETRY", "HTTP_" + str(status)
            else:
                summary = "INVALID_RETRY_AFTER"
        elif status in (400, 409):
            state, summary = "QUARANTINED", "HTTP_" + str(status)
        elif status == 200 and type(body) is bytes and len(body) <= 65536:
            summary, _, _ = wire_library().classify(status, body, "json", 1)
        db.execute("UPDATE queue SET state=?,reason=?,transport=? WHERE seq=?",
                   (state, summary, summary, row["seq"]))
    if state == "EXHAUSTED":
        delivery._report_exhaustion(row["seq"])
    if state == "VERIFY" and summary != "AUTH_DENIED":
        reconcile(delivery, gateway)
    return summary
