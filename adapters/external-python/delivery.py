
"""Disabled-by-default IF15 pending ledger and authorized r2 receipt client."""

from contextlib import contextmanager
from dataclasses import asdict, dataclass, field
import http.client
import os
from pathlib import Path
import re
import sqlite3
from urllib.parse import urlencode
from uuid import UUID

from if15_wire import (InvalidResponse, LONG_MAX, MEDIA, classify, digest, encode,
                        json_bytes, parse_json, platform_digest, resource_metric)


SEND_PATH = "/v1/metrics"
RECEIPT_PATH = "/api/v1/admin/m1/receipts"
MAX_BATCH = 32
MAX_RECORDS = 10_000
MAX_WIRE = 32 * 1024
MAX_RESPONSE = 64 * 1024
APP_ID = 0x49463135
RESPONSE_FIELDS = {"receipt_id", "producer", "event_id", "point_no", "source_version",
                   "seq_no", "outcome", "reason", "revision", "digest"}
ID = re.compile(r"[a-z][a-z0-9_.-]{0,47}", re.ASCII)
SENSITIVE = re.compile(
    r"(?<![a-z0-9_])(?:sk|ak)-[a-z0-9_-]{8,}|"
    r"(?<![0-9x])[0-9]{17}[0-9x](?![0-9x])|"
    r"(?<!\d)(?:1[3-9]\d{9}|[3-6]\d{14,17})(?!\d)", re.ASCII)
SECRET = re.compile(r"[A-Za-z0-9._~+/-]{1,510}={0,2}", re.ASCII)


class GateError(RuntimeError):
    """Public diagnostic contains a fixed reason only."""


def _require(condition, reason):
    if not condition:
        raise GateError(reason)


def _number(value, minimum=1, maximum=LONG_MAX):
    return type(value) is int and minimum <= value <= maximum


def _alias(value):
    return type(value) is str and ID.fullmatch(value) and not SENSITIVE.search(value)


def _opaque(value):
    return type(value) is UUID and value.int != 0


def _letters(hex_text):
    return hex_text.translate(str.maketrans("0123456789abcdef", "abcdefghijklmnop"))


@dataclass(frozen=True)
class Scope:
    """Explicit approval and routing for a single isolated source lease and writer."""

    tenant: str
    system: str
    app: str
    producer: str
    partition: str
    origin: UUID
    source_epoch: int
    lease_epoch: int
    platform_instance: UUID
    send_port: int
    read_port: int
    writer: str
    reader: str
    models: tuple[str, ...]
    initial_confirmed: int = 0

    def validate(self):
        _require(all(_alias(alias) for alias in (self.tenant, self.system, self.app,
                 self.producer, self.partition, self.writer, self.reader)), "SCOPE_UNKNOWN")
        _require(self.writer != self.reader, "PRINCIPALS_NOT_SEPARATE")
        _require(_opaque(self.origin) and _opaque(self.platform_instance)
                 and _number(self.source_epoch) and _number(self.lease_epoch),
                 "SCOPE_EPOCH")
        _require(_number(self.send_port, 1024, 65535) and _number(self.read_port, 1024, 65535),
                 "ROUTE_PORT")
        _require(type(self.models) is tuple and 1 <= len(self.models) <= 32
                 and all(_alias(mode) for mode in self.models)
                 and len(set(self.models)) == len(self.models), "MODEL_POLICY")
        # This pilot opens fresh partitions only. A prior confirmation position
        # requires an explicit audited handover outside this client.
        _require(type(self.initial_confirmed) is int and self.initial_confirmed == 0,
                 "FRESH_PARTITION_REQUIRED")

    def binding(self):
        values = asdict(self)
        values["origin"] = _letters(self.origin.hex)
        values["platform_instance"] = _letters(self.platform_instance.hex)
        return json_bytes(values).decode("ascii")


@dataclass(frozen=True)
class Grant:
    """Runtime authority. Provider must check its current approved registration."""

    scope: Scope
    writer_bearer: str = field(repr=False)
    reader_session: str = field(repr=False)


@dataclass(frozen=True)
class Point:
    """One source position maps to one M1 DELTA token point."""

    position: int
    sequence: int
    source_version: int
    request: UUID
    start_ns: int
    end_ns: int
    direction: str
    model: str
    value: int


@dataclass(frozen=True)
class _Item:
    position: int
    sequence: int
    version: int
    event: str
    content_sha: str
    platform_sha: str


class LoopbackHTTP:
    """No proxy, redirects, cookies retained, environment routing or connection reuse."""

    def request(self, port, method, target, headers, body):
        _require(_number(port, 1024, 65535) and
                 ((method == "POST" and target == SEND_PATH and type(body) is bytes)
                  or (method == "GET" and target.startswith(RECEIPT_PATH + "?") and body is None)),
                 "ROUTE_POLICY")
        connection = http.client.HTTPConnection("127.0.0.1", port, timeout=8)
        try:
            connection.request(method, target, body=body, headers=headers)
            with connection.getresponse() as response:
                if response.status != 200:
                    return response.status, b""
                return response.status, response.read(MAX_RESPONSE + 1)
        finally:
            connection.close()


class Client:
    """Use one private pre-existing directory per scope. No attempt retries."""

    def __init__(self, scope, directory, grant_provider, *, enabled=False, create=False, exchange=None):
        _require(enabled is True, "DISABLED")
        _require(type(scope) is Scope, "SCOPE_UNKNOWN")
        scope.validate()
        _require(callable(grant_provider), "AUTH_PROVIDER")
        self.scope = scope
        self._grant_provider = grant_provider
        self._exchange = LoopbackHTTP().request if exchange is None else exchange
        _require(callable(self._exchange), "IO_PROVIDER")
        self._grant()
        root = Path(directory)
        _require(root.is_absolute() and root.is_dir() and root.resolve() == root
                 and not root.is_symlink() and not root.is_junction(), "STATE_DIRECTORY")
        self._path = root / "if15.sqlite3"
        if create:
            _require(not os.path.lexists(self._path), "STATE_EXISTS")
            self._safe_paths(creating=True)
            fd = os.open(self._path, os.O_CREAT | os.O_EXCL | os.O_WRONLY, 0o600)
            os.close(fd)
        with self._transaction(check=not create) as db:
            if create:
                db.execute(f"PRAGMA application_id={APP_ID}")
                db.execute("CREATE TABLE scope (singleton INTEGER PRIMARY KEY CHECK (singleton=1), "
                           "binding TEXT NOT NULL, scan INTEGER NOT NULL, confirmed INTEGER NOT NULL, "
                           "revoked INTEGER NOT NULL)")
                db.execute("INSERT INTO scope VALUES (1, ?, 0, 0, 0)", (scope.binding(),))
                db.execute("CREATE TABLE queue (position INTEGER PRIMARY KEY, seq INTEGER NOT NULL UNIQUE, "
                           "version INTEGER NOT NULL, event TEXT NOT NULL UNIQUE, "
                           "content_sha TEXT NOT NULL, platform_sha TEXT NOT NULL, encoding TEXT NOT NULL, "
                           "wire_sha TEXT NOT NULL, state TEXT NOT NULL, transport TEXT, rejected INTEGER, "
                           "warning INTEGER NOT NULL DEFAULT 0, observation TEXT, receipt_id INTEGER, rev INTEGER)")
            else:
                self._active(db)

    def _grant(self):
        try:
            grant = self._grant_provider()
        except Exception:
            raise GateError("AUTH_UNAVAILABLE") from None
        _require(type(grant) is Grant and grant.scope == self.scope, "AUTH_SCOPE")
        _require(all(type(v) is str and SECRET.fullmatch(v)
                     for v in (grant.writer_bearer, grant.reader_session))
                 and grant.writer_bearer != grant.reader_session, "AUTH_CREDENTIALS")
        return grant

    def _safe_paths(self, creating=False):
        root = self._path.parent
        _require(root.resolve() == root and root.is_dir()
                 and not root.is_symlink() and not root.is_junction(), "STATE_DIRECTORY")
        for suffix in ("", "-journal", "-wal", "-shm"):
            path = root / (self._path.name + suffix)
            if not os.path.lexists(path):
                _require(suffix or creating, "STATE_MISSING")
                continue
            _require(path.is_file() and not path.is_symlink() and path.stat().st_nlink == 1,
                     "STATE_FILE_UNSAFE")
            _require(not creating, "STATE_EXISTS")
            _require(suffix not in ("-wal", "-shm"), "STATE_UNEXPECTED_MODE")

    @contextmanager
    def _transaction(self, check=True):
        self._safe_paths()
        db = sqlite3.connect(self._path.as_uri() + "?mode=rw", uri=True, timeout=12)
        db.row_factory = sqlite3.Row
        try:
            db.execute("PRAGMA trusted_schema=OFF")
            _require(db.execute("PRAGMA journal_mode").fetchone()[0] == "delete",
                     "STATE_UNEXPECTED_MODE")
            db.execute("PRAGMA synchronous=FULL")
            db.execute("PRAGMA max_page_count=8192")
            db.execute("BEGIN IMMEDIATE")
            if check:
                _require(db.execute("PRAGMA application_id").fetchone()[0] == APP_ID,
                         "STATE_SCHEMA")
                self._state(db)
            yield db
            db.commit()
        except BaseException:
            db.rollback()
            raise
        finally:
            db.close()

    def _state(self, db):
        row = db.execute("SELECT * FROM scope WHERE singleton=1").fetchone()
        _require(row is not None and row["binding"] == self.scope.binding(), "STATE_SCOPE")
        return row

    def _active(self, db):
        row = self._state(db)
        _require(row["revoked"] == 0, "LEASE_REVOKED")
        return row

    def revoke(self):
        """Retire this local lease irreversibly. A new lease needs a fresh approved scope."""
        with self._transaction() as db:
            db.execute("UPDATE scope SET revoked=1 WHERE singleton=1")

    def snapshot(self):
        """Operational witness with no request contents, route credentials or warning text."""
        self._safe_paths()
        db = sqlite3.connect(self._path.as_uri() + "?mode=ro", uri=True, timeout=12)
        db.row_factory = sqlite3.Row
        try:
            db.execute("PRAGMA trusted_schema=OFF")
            db.execute("BEGIN")
            _require(db.execute("PRAGMA application_id").fetchone()[0] == APP_ID,
                     "STATE_SCHEMA")
            state = dict(self._state(db))
            del state["binding"]
            state["positions"] = [dict(row) for row in db.execute(
                "SELECT * FROM queue ORDER BY position")]
            return state
        finally:
            db.close()

    def _project(self, points, encoding):
        _require(type(encoding) is str and encoding in MEDIA, "ENCODING")
        _require(type(points) in (list, tuple) and 1 <= len(points) <= MAX_BATCH,
                 "BATCH_LIMIT")
        scope = self.scope
        source = json_bytes([scope.tenant, scope.system, scope.app, scope.producer,
                             scope.partition, scope.origin.hex, scope.source_epoch])
        items, resources = [], []
        for p in points:
            _require(type(p) is Point and _number(p.position, 1, MAX_RECORDS) and _number(p.sequence)
                     and _number(p.source_version) and _opaque(p.request), "POINT_IDENTITY")
            _require(_number(p.start_ns) and _number(p.end_ns) and p.start_ns < p.end_ns,
                     "POINT_CLOCK")
            _require(type(p.direction) is str and p.direction in ("input", "output")
                     and type(p.model) is str and p.model in self.scope.models
                     and _number(p.value, 0, 9_999_999), "POINT_POLICY")
            event = "if15-" + _letters(digest(source + b"|" + str(p.position).encode()))
            tags = {"gen_ai.request.model": p.model, "gen_ai.token.type": p.direction,
                    "obs.m1.event": event, "obs.m1.sequence": str(p.sequence),
                    "obs.m1.request": "rq-" + _letters(p.request.hex),
                    "obs.m1.ordinal": "0", "obs.m1.version": str(p.source_version),
                    "obs.m1.size": "1"}
            producer = self.scope.producer
            resource = resource_metric(producer, tags, p.start_ns, p.end_ns, p.value)
            resources.append(resource)
            items.append(_Item(p.position, p.sequence, p.source_version, event,
                               digest(json_bytes(resource)),
                               platform_digest(producer, tags, p.start_ns, p.end_ns, p.value)))
        _require(len({item.position for item in items}) == len(items) and
                 len({item.sequence for item in items}) == len(items), "BATCH_IDENTITY")
        wire = encode(resources, encoding)
        _require(len(wire) <= MAX_WIRE, "WIRE_LIMIT")
        return items, wire

    def prepare(self, points, encoding):
        """Atomically persist only a validated batch's technical identity, without sending."""
        items, wire = self._project(points, encoding)
        self._grant()
        wire_sha = digest(wire)
        with self._transaction() as db:
            self._active(db)
            self._grant()
            new = []
            for item in items:
                row = db.execute("SELECT * FROM queue WHERE position=?", (item.position,)).fetchone()
                if row is None:
                    new.append(item)
                else:
                    self._same(row, item, encoding, wire_sha)
            _require(not new or len(new) == len(items), "MIXED_PREPARE")
            if new:
                count = db.execute("SELECT count(*) FROM queue").fetchone()[0]
                _require(count + len(new) <= MAX_RECORDS, "STATE_CAPACITY")
                try:
                    db.executemany("INSERT INTO queue(position,seq,version,event,content_sha,platform_sha,"
                                   "encoding,wire_sha,state) VALUES(?,?,?,?,?,?,?,?,'PREPARED')",
                                   ((i.position, i.sequence, i.version, i.event, i.content_sha,
                                     i.platform_sha, encoding, wire_sha) for i in new))
                except sqlite3.IntegrityError:
                    raise GateError("SOURCE_SEQUENCE_REUSE") from None
                db.execute("UPDATE scope SET scan=max(scan,?) WHERE singleton=1",
                           (max(item.position for item in new),))
        return tuple(item.event for item in items)

    @staticmethod
    def _same(row, item, encoding, wire_sha):
        _require(row is not None, "UNPREPARED")
        _require((row["seq"], row["version"], row["event"], row["content_sha"], row["platform_sha"]) ==
                 (item.sequence, item.version, item.event, item.content_sha, item.platform_sha),
                 "SOURCE_POSITION_CONFLICT")
        _require((row["encoding"], row["wire_sha"]) == (encoding, wire_sha), "BATCH_CHANGED")

    def _prepared(self, db, items, encoding, wire_sha):
        self._active(db)
        for item in items:
            row = db.execute("SELECT * FROM queue WHERE position=?", (item.position,)).fetchone()
            self._same(row, item, encoding, wire_sha)
            _require(row["state"] == "PREPARED", "ALREADY_ATTEMPTED")

    def _query(self, event):
        grant = self._grant()
        target = RECEIPT_PATH + "?" + urlencode(
            dict(system=self.scope.system, producer=self.scope.producer, event=event))
        try:
            status, body = self._exchange(self.scope.read_port, "GET", target,
                                          {"Cookie": "OBSSESSION=" + grant.reader_session,
                                           "Accept": "application/json"}, None)
        except (OSError, http.client.HTTPException):
            raise GateError("QUERY_UNAVAILABLE") from None
        if status in (401, 403):
            self.revoke()
            raise GateError("QUERY_DENIED")
        _require(status == 200 and type(body) is bytes and len(body) <= MAX_RESPONSE,
                 "QUERY_UNAVAILABLE")
        try:
            envelope = parse_json(body)
        except InvalidResponse:
            raise GateError("QUERY_ENVELOPE") from None
        _require(type(envelope) is dict and set(envelope) == {"data"}
                 and type(envelope["data"]) is list and len(envelope["data"]) <= 64,
                 "QUERY_ENVELOPE")
        return envelope["data"]

    def send(self, points, encoding):
        """Preflight receipt history, then claim the exact prepared batch before one POST."""
        items, wire = self._project(points, encoding)
        wire_sha = digest(wire)
        self._grant()
        with self._transaction() as db:
            self._prepared(db, items, encoding, wire_sha)
        for item in items:
            _require(not self._query(item.event), "PRIOR_RECEIPT")
        with self._transaction() as db:
            self._prepared(db, items, encoding, wire_sha)
            self._grant()
            db.executemany("UPDATE queue SET state='PENDING',transport='IN_FLIGHT' WHERE position=?",
                           ((item.position,) for item in items))
        # Durable claim above survives process death. The lock here serializes
        # POST with local revocation and keeps another process from racing it.
        with self._transaction() as db:
            self._active(db)
            grant = self._grant()
            try:
                status, body = self._exchange(
                    self.scope.send_port, "POST", SEND_PATH,
                    {"Authorization": "Bearer " + grant.writer_bearer,
                     "Content-Type": MEDIA[encoding], "Accept": MEDIA[encoding]}, wire)
                summary = (classify(status, body, encoding, len(items))
                           if type(status) is int and type(body) is bytes and len(body) <= MAX_RESPONSE
                           else ("INVALID_SUMMARY", None, False))
            except TimeoutError:
                summary = "TIMEOUT", None, False
            except (OSError, http.client.HTTPException):
                summary = "TRANSPORT_UNKNOWN", None, False
            if summary[0] == "DENIED":
                db.execute("UPDATE scope SET revoked=1 WHERE singleton=1")
            db.executemany("UPDATE queue SET transport=?,rejected=?,warning=? WHERE position=?",
                           ((*summary, item.position) for item in items))
        return summary

    def _check(self, row, history):
        if not history:
            return "MISSING", None, None
        receipt_id = 0
        commit = None
        duplicate = None
        for record in history:
            if type(record) is not dict or set(record) != RESPONSE_FIELDS:
                return "RECEIPT_SHAPE", None, None
            current = record["receipt_id"]
            if (record["producer"], record["event_id"]) != (self.scope.producer, row["event"]):
                return "RECEIPT_SCOPE_KEY", None, None
            if (not _number(current) or current <= receipt_id or
                not _number(record["point_no"], 0, 0) or
                not _number(record["source_version"]) or record["source_version"] != row["version"] or
                not _number(record["seq_no"]) or record["seq_no"] != row["seq"]):
                return "RECEIPT_POSITION", None, None
            receipt_id = current
            outcome = record["outcome"]
            revision = record["revision"]
            if outcome in ("REJECTED", "CONFLICT"):
                if not _number(revision, 0):
                    return "RECEIPT_POSITION", None, None
                return outcome, current, revision
            if outcome not in ("COMMITTED", "DUPLICATE"):
                return "NON_TERMINAL", None, None
            if record["reason"] != "" or not _number(revision) or record["digest"] != row["platform_sha"]:
                return "RECEIPT_CONTENT", None, None
            if outcome == "COMMITTED" and commit is None:
                commit = (current, revision)
            elif outcome == "DUPLICATE" and commit is not None and revision == commit[1]:
                duplicate = (current, revision)
            else:
                return "RECEIPT_HISTORY", None, None
        selected = duplicate or commit
        return ("DUPLICATE_MATCHED" if duplicate else "COMMITTED", *selected)

    def reconcile(self):
        """Authorized readback only. Recheck held receipts each time before crossing a hole."""
        self._grant()
        with self._transaction() as db:
            state = self._active(db)
            confirmed = state["confirmed"]
            pending = db.execute("SELECT * FROM queue WHERE state='PENDING' "
                                 "ORDER BY position LIMIT ?", (MAX_BATCH,)).fetchall()
        observed = [(row["position"], *self._check(row, self._query(row["event"]))) for row in pending]
        with self._transaction() as db:
            state = self._active(db)
            self._grant()
            _require(state["confirmed"] == confirmed, "CONCURRENT_RECONCILE")
            for position, status, receipt_id, revision in observed:
                if status in ("REJECTED", "CONFLICT"):
                    next_state = "QUARANTINED"
                elif position == confirmed + 1 and status in ("COMMITTED", "DUPLICATE_MATCHED"):
                    confirmed = position
                    next_state = "CONFIRMED"
                else:
                    next_state = "PENDING"
                update = db.execute("UPDATE queue SET state=?,observation=?,receipt_id=?,rev=? "
                                    "WHERE position=? AND state='PENDING'",
                                    (next_state, status, receipt_id, revision, position))
                _require(update.rowcount == 1, "CONCURRENT_RECONCILE")
            db.execute("UPDATE scope SET confirmed=? WHERE singleton=1", (confirmed,))
        return confirmed
