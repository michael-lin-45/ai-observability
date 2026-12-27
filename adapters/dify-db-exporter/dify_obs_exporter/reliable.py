"""APP-WP-007. Private, single-source, single-partition Dify delivery state.

The authorized registry supplies one database directory per writer. No credentials,
source text, user attributes or raw transport responses belong in this database.
"""
from __future__ import annotations

from contextlib import contextmanager
from dataclasses import astuple, dataclass
from hashlib import sha256
import json
import os
from pathlib import Path
import re
import sqlite3
from uuid import UUID

from .mask import mask_text

APP_ID = 0x44465931
LONG_MAX = (1 << 63) - 1


class Closed(RuntimeError):
    """Fixed reasons are safe for diagnostics, including on rejected input."""


def require(condition, reason):
    if not condition:
        raise Closed(reason)


def number(value, minimum=1, maximum=LONG_MAX):
    return type(value) is int and minimum <= value <= maximum


def alias(value):
    return (type(value) is str and re.fullmatch(r"[a-zA-Z0-9][a-zA-Z0-9_.-]{0,63}", value)
            and mask_text(value) == value)


def uid(value):
    if type(value) is str:
        try:
            value = UUID(value)
        except ValueError:
            raise Closed("INVALID_SOURCE_ID") from None
    require(type(value) is UUID and value.int != 0, "INVALID_SOURCE_ID")
    return str(value)


def digest(values):
    return sha256(json.dumps(values, separators=(",", ":"), allow_nan=False).encode()).hexdigest()


@dataclass(frozen=True)
class Scope:
    tenant: str
    system: str
    app: str
    producer: str
    partition: str
    source_epoch: int
    release: str
    definition_version: str = "1"

    def validate(self):
        # M1 numbers are unique per writer, even across local partitions and source epochs.
        # No approved sequence handoff exists for a replacement source under the same writer.
        require(number(self.source_epoch, 1, 1), "FRESH_WRITER_REQUIRED")
        require(number(self.source_epoch) and all(alias(v) for v in (
            self.tenant, self.system, self.app, self.producer, self.partition, self.release
        )), "INVALID_SCOPE")
        version = self.definition_version
        require(alias(version) or (type(version) is str and re.fullmatch(
            r"\d{4}-\d{2}-\d{2}[ T]\d{2}:\d{2}:\d{2}(?:\.\d{1,9})?(?:Z|[+-]\d{2}:\d{2})?",
            version, re.ASCII)), "DEFINITION_VERSION")


@dataclass(frozen=True)
class Point:
    message_id: str | UUID
    request_id: str | UUID
    direction: str
    value: int | None
    model: str
    start_ns: int
    end_ns: int
    version: int = 1


_SCHEMA = """
CREATE TABLE lease (
    singleton INTEGER PRIMARY KEY CHECK(singleton=1), binding TEXT NOT NULL,
    epoch INTEGER NOT NULL, confirmed INTEGER NOT NULL DEFAULT 0,
    suspended INTEGER NOT NULL DEFAULT 0, resume_at INTEGER NOT NULL DEFAULT 0
);
CREATE TABLE queue (
    seq INTEGER PRIMARY KEY, event TEXT NOT NULL UNIQUE, content_sha TEXT NOT NULL,
    request_id TEXT NOT NULL, direction TEXT NOT NULL, value INTEGER, model TEXT NOT NULL,
    start_ns INTEGER NOT NULL, end_ns INTEGER NOT NULL, version INTEGER NOT NULL,
    state TEXT NOT NULL, attempts INTEGER NOT NULL DEFAULT 0, reason TEXT, transport TEXT,
    platform_sha TEXT, receipt_id INTEGER, revision INTEGER
);
CREATE TABLE cursor (
    source TEXT NOT NULL, lane TEXT NOT NULL, clock TEXT NOT NULL,
    lower_bound TEXT NOT NULL, upper_bound TEXT NOT NULL, at TEXT, row_id TEXT,
    done INTEGER NOT NULL, summary TEXT NOT NULL, PRIMARY KEY(source, lane)
);
"""


class Delivery:
    def __init__(self, directory, scope, *, lease, authorized, models, capacity=20, create=False,
                 exhaustion_alerts=None, usage_lookup=None):
        require(type(scope) is Scope and callable(authorized), "AUTH_REQUIRED")
        scope.validate()
        require(number(lease) and number(capacity, 1, 10000), "INVALID_LIMIT")
        require(type(models) is tuple and 1 <= len(models) <= 32 and all(map(alias, models)),
                "MODEL_POLICY")
        self.scope, self.lease, self.capacity = scope, lease, capacity
        self._models, self._authorized = models, authorized
        require(usage_lookup is None or callable(usage_lookup), "USAGE_LOOKUP")
        self._usage_lookup = usage_lookup
        # A verified scanner must never inherit pre-gate READY rows or a manual queue.
        mode = "verified-usage-v1" if usage_lookup is not None else "manual-v1"
        self._binding = digest([astuple(scope), models, capacity, mode])
        self._grant()
        self.path = Path(directory) / "dify.sqlite3"
        self._check_path(create)
        if create:
            fd = os.open(self.path, os.O_CREAT | os.O_EXCL | os.O_WRONLY, 0o600)
            os.close(fd)
        with self._transaction(initial=create) as db:
            if create:
                db.execute(f"PRAGMA application_id={APP_ID}")
                for sql in _SCHEMA.split(";"):
                    if sql.strip():
                        db.execute(sql)
                db.execute("INSERT INTO lease(singleton, binding, epoch) VALUES(1,?,?)",
                           (self._binding, lease))

        self._exhaustion_alerts = exhaustion_alerts
        self.exhaustion_results = ()
        if not create:
            self._report_exhaustion()

    def _report_exhaustion(self, seq=None):
        if self._exhaustion_alerts is None:
            return
        try:
            from ._exhaustion import report
            self.exhaustion_results = report(self, seq)
        except Exception:
            # The usage transaction has already committed. Leave the terminal
            # row available for a subsequent authorized startup scan.
            self.exhaustion_results = None

    def _grant(self):
        try:
            approved = self._authorized()
        except Exception:
            raise Closed("AUTH_UNAVAILABLE") from None
        require(approved is True, "AUTH_DENIED")

    def _check_path(self, create=False):
        root = self.path.parent
        require(root.is_absolute() and root.resolve() == root and root.is_dir()
                and not root.is_symlink(), "PRIVATE_DIRECTORY")
        for suffix in ("", "-journal", "-wal", "-shm"):
            path = root / (self.path.name + suffix)
            if os.path.lexists(path):
                require(not create and suffix in ("", "-journal") and path.is_file()
                        and not path.is_symlink() and path.stat().st_nlink == 1, "UNSAFE_STATE")
            else:
                require(create or suffix, "STATE_MISSING")

    @contextmanager
    def _transaction(self, *, initial=False):
        self._grant()
        self._check_path()
        db = sqlite3.connect(self.path.as_uri() + "?mode=rw", uri=True)
        db.row_factory = sqlite3.Row
        try:
            db.execute("PRAGMA trusted_schema=OFF")
            db.execute("PRAGMA synchronous=FULL")
            db.execute("PRAGMA temp_store=MEMORY")
            require(db.execute("PRAGMA journal_mode").fetchone()[0] == "delete", "JOURNAL_MODE")
            db.execute("BEGIN IMMEDIATE")
            if not initial:
                require(db.execute("PRAGMA application_id").fetchone()[0] == APP_ID, "STATE_SCHEMA")
                state = db.execute("SELECT * FROM lease WHERE singleton=1").fetchone()
                require(state and state["binding"] == self._binding, "STATE_SCOPE")
                require(state["epoch"] == self.lease and not state["suspended"], "LEASE_REVOKED")
            yield db
            self._grant()
            db.commit()
        except BaseException:
            db.rollback()
            raise
        finally:
            db.close()

    def handover(self, new_lease):
        """Invalidate retained handles and late callbacks before another process resumes."""
        require(number(new_lease) and new_lease > self.lease, "STALE_LEASE")
        with self._transaction() as db:
            db.execute("UPDATE lease SET epoch=?", (new_lease,))

    def revoke(self):
        with self._transaction() as db:
            db.execute("UPDATE lease SET suspended=1")

    def snapshot(self):
        with self._transaction() as db:
            state = dict(db.execute("SELECT epoch, confirmed, resume_at FROM lease").fetchone())
            state["positions"] = [dict(row) for row in db.execute(
                "SELECT seq,event,content_sha,version,state,attempts,reason,transport,platform_sha,"
                "receipt_id,revision FROM queue ORDER BY seq")]
            state["cursors"] = [dict(row) for row in db.execute(
                "SELECT * FROM cursor ORDER BY source,lane")]
            return state

    def _room(self, db):
        used = db.execute("SELECT count(*) FROM queue WHERE state!='CONFIRMED'").fetchone()[0]
        return self.capacity - used

    def _append(self, db, point):
        require(type(point) is Point and point.direction in ("input", "output")
                and type(point.model) is str and point.model in self._models, "POINT_POLICY")
        require(number(point.start_ns) and number(point.end_ns) and point.start_ns < point.end_ns
                and number(point.version), "POINT_CLOCK")
        request, message = uid(point.request_id), uid(point.message_id)
        event = "df-" + digest([astuple(self.scope), "messages", message, point.direction]).translate(
            str.maketrans("0123456789abcdef", "abcdefghijklmnop"))
        require(point.value is None or number(point.value, 0, 9999999), "POINT_VALUE")
        data = (request, point.direction, point.value, point.model, point.start_ns,
                point.end_ns, point.version)
        content = digest([event, data])
        old = db.execute("SELECT content_sha FROM queue WHERE event=?", (event,)).fetchone()
        if old:
            require(old[0] == content, "SOURCE_CONFLICT")
            return False
        require(self._room(db) > 0, "CAPACITY")
        state, reason = ("QUARANTINED", "MISSING_VALUE") if point.value is None else ("READY", None)
        db.execute("INSERT INTO queue(event,content_sha,request_id,direction,value,model,start_ns,"
                   "end_ns,version,state,reason) VALUES(?,?,?,?,?,?,?,?,?,?,?)",
                   (event, content, *data, state, reason))
        return True

    def enqueue(self, points):
        """One atomic group. A different payload for an existing key fails the transaction."""
        with self._transaction() as db:
            require(self._usage_lookup is None, "SCAN_REQUIRED")
            return sum(self._append(db, p) for p in points)

    def scan(self, *args, **kwargs):
        from .source import scan
        return scan(self, *args, **kwargs)

    def tick(self, gateway, *, now=None):
        from .dispatch import tick
        return tick(self, gateway, now=now)

    def reconcile(self, gateway):
        from .dispatch import reconcile
        return reconcile(self, gateway)

    def feedback_snapshot(self, *args, **kwargs):
        from .feedback import feedback_snapshot
        return feedback_snapshot(self, *args, **kwargs)
