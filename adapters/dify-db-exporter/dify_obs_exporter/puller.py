"""``messages`` / ``message_feedbacks`` pull loop (74 §A1).

    startup -> schema_check (fail => refuse to start)
            -> cursor.restore (watermark + lookback)
    loop    -> select messages in window
            -> per row: mask -> metric projection / session event
            -> feedback projection over the same window
            -> cursor.advance

The DB surface is a **narrow injectable adapter** (``PgGateway``), so the loop is
exercised by contract tests with a fake and by the live run with psycopg, on the
same code path. psycopg is imported lazily and only by ``connect``.

Invariants carried by this module:

* **I-2 never silently drop** — a row that cannot be projected lands in
  ``PullResult.errors`` with its fingerprint; a session event that the sink
  refuses is counted in ``session_refused`` and the sink's own warning is kept.
  Nothing disappears without a trace.
* **I-4 missing data is never faked** — null elapsed / null tokens are decided by
  ``projector``; the puller only forwards and records ``skipped`` reasons.
* **I-6 fingerprint idempotency** — each row carries
  ``sha256(table|id|created_at)``. Re-read rows (the lookback window guarantees
  some) are recognised as duplicates inside a process and are absorbed
  downstream otherwise; the watermark only ever moves forward.
"""

from __future__ import annotations

import hashlib
from dataclasses import dataclass, field
from datetime import datetime, timezone

from .cursor import IncrementalCursor, Window, iso
from .feedback import project_feedback
from .mask import BodyMasker
from .projector import is_tool_node, project_message, tool_points
from .schema_check import SCHEMA, assert_schema
from .session_sink import DifySessionSink
# Columns the messages SELECT always asks for, keyed by semantic name. Physical
# names come from the frozen expectation table, never from a guess.
MESSAGES_SEMANTICS = (
    "id",
    "conversation_id",
    "query_body",
    "answer_body",
    "input_tokens",
    "output_tokens",
    "elapsed",
    "created_at",
    "user",
    "status",
)

# Dify's MessageStatus -> the session event's status vocabulary.
SESSION_STATUS = {"normal": "COMPLETED", "error": "FAILED", "stopped": "STOPPED"}

# Optional columns: used when present, never required. They deliberately live
# *outside* SCHEMA — anything listed there becomes mandatory and would make
# assert_schema fail on an instance that lacks it.
#
# `workflow_node_executions` 的三列同理：设计 `74 §A1.1` 只把 run_id / node_id /
# node_type / predecessor_node_id / created_at 列为**必须**；工具族投影要用到的
# elapsed_time / error 不在其中，所以按可选处理（D1 实测它们在 1.17.1 上确实存在）。
OPTIONAL_COLUMNS = {
    "graph_run_id": ("workflow_run_id",),
    "tool_elapsed": ("elapsed_time",),
    "tool_error": ("error",),
}
MESSAGES_OPTIONAL = OPTIONAL_COLUMNS  # 旧名保留，避免外部引用断裂

NODE_EXECUTIONS_TABLE = "workflow_node_executions"

# `workflow_node_executions` 的必须列（设计 `74 §A1.1` 冻结的 5 个语义列）。
MESSAGES_NODE_SEMANTICS = (
    "run_id",
    "node_id",
    "node_type",
    "predecessor_node_id",
    "created_at",
)

FEEDBACK_TABLE = "message_feedbacks"


def fingerprint(table: str, row_id, created_at) -> str:
    """Stable row identity for idempotency (I-6). Never a random value."""
    raw = f"{table}|{row_id}|{_as_iso(created_at)}"
    return hashlib.sha256(raw.encode("utf-8")).hexdigest()[:32]


def _as_iso(value) -> str:
    if isinstance(value, datetime):
        return iso(value)
    return "" if value is None else str(value)


def db_instant(moment: datetime) -> str:
    """Format a bound value for Dify's **naive** ``created_at`` column.

    ★ D1 live finding: ``Message.created_at`` is declared ``sa.DateTime`` (i.e.
    ``timestamp without time zone``) with ``server_default=current_timestamp()``,
    and the DB session runs with ``TimeZone = UTC``, so Dify stores a **naive UTC
    wall clock**. Binding an ISO string that carries ``Z`` would let PostgreSQL
    silently drop the offset; if the server's TimeZone GUC were ever not UTC the
    window would shift by hours with no error. Binding a naive UTC string makes
    the assumption explicit instead of implicit.
    """
    return moment.astimezone(timezone.utc).strftime("%Y-%m-%dT%H:%M:%S.%f")


def _sort_key(value) -> datetime | None:
    if isinstance(value, datetime):
        moment = value
    elif isinstance(value, str) and value.strip():
        try:
            moment = datetime.fromisoformat(value.strip().replace("Z", "+00:00"))
        except ValueError:
            return None
    else:
        return None
    if moment.tzinfo is None:
        moment = moment.replace(tzinfo=timezone.utc)
    return moment.astimezone(timezone.utc)


# --------------------------------------------------------------------------- #
# DB surface
# --------------------------------------------------------------------------- #


class PgGateway:
    """The only place SQL lives. Everything the puller needs, nothing more."""

    def __init__(self, conn) -> None:
        self._conn = conn

    def _verify_reader(self):
        from .pg_reader import check_reader
        check_reader(self._conn)

    def read_page(self, scope, table, clock, lower, upper, after, limit):
        """APP-WP-007 scoped keyset reader. The legacy projection stays offline."""
        from .source import read_page
        self._verify_reader()
        return read_page(self._conn, scope, table, clock, lower, upper, after, limit)

    def column_map(self, tables) -> dict[str, set[str]]:
        with self._conn.cursor() as cur:
            cur.execute(
                "SELECT table_name, column_name FROM information_schema.columns "
                "WHERE table_schema = 'public' AND table_name = ANY(%s)",
                (list(tables),),
            )
            out: dict[str, set[str]] = {}
            for table, column in cur.fetchall():
                out.setdefault(table, set()).add(column)
        return out

    def select_rows(self, table, columns, key_col, start_iso, end_iso, limit) -> list[dict]:
        cols = ", ".join(f'"{c}"' for c in columns)
        sql = (
            f'SELECT {cols} FROM "{table}" '
            f'WHERE "{key_col}" >= %s AND "{key_col}" <= %s '
            f'ORDER BY "{key_col}" ASC LIMIT %s'
        )
        with self._conn.cursor() as cur:
            cur.execute(sql, (start_iso, end_iso, limit))
            names = [d[0] for d in cur.description]
            return [dict(zip(names, row)) for row in cur.fetchall()]


def connect(dsn: str, *, autocommit: bool = True):
    """Open the live psycopg connection, enforced read-only (74 §A0)."""
    import psycopg  # lazy: the offline core never needs the driver

    conn = psycopg.connect(dsn)
    conn.autocommit = autocommit
    conn.execute("SET SESSION CHARACTERISTICS AS TRANSACTION READ ONLY")
    return conn


# --------------------------------------------------------------------------- #
# Result
# --------------------------------------------------------------------------- #


@dataclass
class PullResult:
    window_start: str = ""
    window_end: str = ""
    messages_seen: int = 0
    metrics: list[dict] = field(default_factory=list)
    facts: list[dict] = field(default_factory=list)
    skipped: list[dict] = field(default_factory=list)
    duplicates: list[str] = field(default_factory=list)
    errors: list[dict] = field(default_factory=list)
    session_events: list[dict] = field(default_factory=list)
    session_refused: int = 0
    feedback_points: list[dict] = field(default_factory=list)
    feedback_coverage_status: str = "OK"
    feedback_anomalies: list[dict] = field(default_factory=list)
    advanced: bool = False
    limit_hit: bool = False
    cursor_state: dict = field(default_factory=dict)
    warnings: list[str] = field(default_factory=list)
    # 74 §A1 的循环末段：本批次经 OTLP 推出去的台账（未接线时为空 dict）。
    push: dict = field(default_factory=dict)

    @property
    def ok(self) -> bool:
        return not self.errors

    def to_dict(self) -> dict:
        return {
            "window": {"start": self.window_start, "end": self.window_end},
            "messages_seen": self.messages_seen,
            "metrics": len(self.metrics),
            "facts": len(self.facts),
            "skipped": len(self.skipped),
            "duplicates": len(self.duplicates),
            "errors": len(self.errors),
            "session_events": len(self.session_events),
            "session_refused": self.session_refused,
            "feedback_points": len(self.feedback_points),
            "feedback_coverage_status": self.feedback_coverage_status,
            "advanced": self.advanced,
            "limit_hit": self.limit_hit,
            "cursor_state": dict(self.cursor_state),
            "warnings": list(self.warnings),
            "push": dict(self.push),
        }


# --------------------------------------------------------------------------- #
# Puller
# --------------------------------------------------------------------------- #


class SchemaGate:
    """Caches one schema verdict for the process lifetime."""

    def __init__(self, gateway, tables) -> None:
        self._gateway = gateway
        self._tables = tuple(tables)
        self._report = None
        self._actual: dict[str, set[str]] = {}

    def ensure(self):
        if self._report is None:
            self._actual = self._gateway.column_map(self._tables)
            self._report = assert_schema(self._actual)
        return self._report

    def optional_column(self, table: str, semantic: str) -> str | None:
        """First candidate actually present on the live instance, else ``None``."""
        present = self._actual.get(table, set())
        for candidate in MESSAGES_OPTIONAL.get(semantic, ()):  # noqa: PERF401
            if candidate in present:
                return candidate
        return None


class MessagePuller:
    def __init__(
        self,
        cfg,
        gateway,
        *,
        cursor: IncrementalCursor | None = None,
        masker: BodyMasker | None = None,
        sink: DifySessionSink | None = None,
        pusher=None,
        now_fn=None,
    ) -> None:
        self.cfg = cfg
        self.gateway = gateway
        self.cursor = cursor or IncrementalCursor(
            lookback_seconds=cfg.cursor_lookback_seconds
        )
        self.masker = masker or BodyMasker(enabled=cfg.mask_enabled)
        self.sink = sink
        # 74 §A1 循环末段：投影完的点经 OTLP 推给 Collector。未提供则跳过（离线契约保持原状）。
        self.pusher = pusher
        self._now = now_fn or (lambda: datetime.now(timezone.utc))
        self._schema = SchemaGate(gateway, SCHEMA.keys())
        self._seen: set[str] = set()

    # -- schema ------------------------------------------------------------- #

    def ensure_schema(self):
        return self._schema.ensure()

    # -- one pass ----------------------------------------------------------- #

    def pull_once(self) -> PullResult:
        report = self.ensure_schema()
        resolved = report.resolved
        result = PullResult()

        now = self._now()
        window: Window = self.cursor.window(now)
        result.window_start = window.start_iso
        result.window_end = window.end_iso

        message_rows = self._select_messages(resolved, window, result)
        result.messages_seen = len(message_rows)

        max_created = None
        for row in message_rows:
            moment = _sort_key(row.get(resolved["messages"]["created_at"]))
            if moment is not None and (max_created is None or moment > max_created):
                max_created = moment
            self._handle_message_row(row, resolved["messages"], result)

        self._pull_feedback(resolved, window, result, answer_count=len(message_rows))
        self._pull_node_executions(resolved, window, result)

        if max_created is not None:
            result.advanced = self.cursor.advance(max_created)
        else:
            result.warnings.append(
                "no messages in window; watermark held at "
                f"{iso(self.cursor.watermark) if self.cursor.watermark else 'none'}"
            )

        if result.limit_hit and self.cursor.lookback_seconds == 0:
            result.warnings.append(
                "batch limit hit with lookback=0; rows beyond the limit may be "
                "skipped — set BANK_DFY_CURSOR_LOOKBACK > 0"
            )
        result.warnings.extend(self.cursor.notes)
        result.warnings.extend(self.masker.warnings)
        if self.sink is not None:
            result.warnings.extend(self.sink.warnings)
        # 74 §A1 循环末段：投影 → OTLP push。未接线时留空，不伪造一个"推了 0 条"。
        if self.pusher is not None:
            push_report = self.pusher.push(result)
            result.push = push_report.to_dict()
            result.warnings.extend(push_report.warnings)
        result.cursor_state = self.cursor.to_state()
        return result

    # -- internals ---------------------------------------------------------- #

    def _select_messages(self, resolved, window: Window, result: PullResult) -> list[dict]:
        table = "messages"
        mapping = resolved[table]
        columns = [mapping[semantic] for semantic in MESSAGES_SEMANTICS]
        for semantic in MESSAGES_OPTIONAL:
            physical = self._schema.optional_column(table, semantic)
            if physical and physical not in columns:
                columns.append(physical)
        rows = self.gateway.select_rows(
            table,
            columns,
            mapping["created_at"],
            db_instant(window.start),
            db_instant(window.end),
            self.cfg.batch_limit,
        )
        result.limit_hit = len(rows) >= self.cfg.batch_limit
        return rows

    def _handle_message_row(self, row: dict, mapping: dict[str, str], result: PullResult) -> None:
        created = row.get(mapping["created_at"])
        fp = fingerprint("messages", row.get(mapping["id"]), created)
        if fp in self._seen:
            result.duplicates.append(fp)
            return
        self._seen.add(fp)
        try:
            masked = self.masker.apply_message(
                row,
                query_key=mapping["query_body"],
                answer_key=mapping["answer_body"],
            )
            conversation_id = masked.get(mapping["conversation_id"])
            projection = project_message(
                masked,
                mapping,
                conversation_id=conversation_id,
                status_key=mapping["status"],
            )
            result.metrics.extend(point.as_dict() for point in projection.points)
            result.facts.append(projection.facts)
            result.skipped.extend(projection.skipped)
            self._emit_session_event(masked, mapping, projection, result)
        except Exception as exc:  # noqa: BLE001 — recorded, never swallowed (I-2)
            result.errors.append(
                {"fingerprint": fp, "message_id": row.get(mapping["id"]), "error": repr(exc)}
            )

    def _emit_session_event(self, masked, mapping, projection, result: PullResult) -> None:
        if self.sink is None:
            result.session_refused += 1
            return
        graph_run = None
        physical_run = self._schema.optional_column("messages", "graph_run_id")
        if physical_run:
            graph_run = masked.get(physical_run)
        facts = projection.facts
        token = self.masker.apply(masked.get(mapping["query_body"]))
        answer = self.masker.apply(masked.get(mapping["answer_body"]))
        raw_status = facts.get("status")
        body = self.sink.emit(
            "TURN_COMPLETED" if raw_status in (None, "normal") else "TURN_FAILED",
            conversation_id=projection.facts.get("conversation_id"),
            message_id=facts.get("message_id"),
            graph_run_id=graph_run,
            user_id=facts.get("user"),
            status=SESSION_STATUS.get(raw_status, raw_status),
            safe_projection={
                "input_summary": token,
                "output_summary": answer,
                "duration_ms": facts.get("elapsed_ms"),
                "tokens": facts.get("tokens"),
            },
        )
        if body is None:
            result.session_refused += 1
        else:
            result.session_events.append(body)

    def _pull_feedback(self, resolved, window: Window, result: PullResult, *, answer_count: int) -> None:
        mapping = resolved[FEEDBACK_TABLE]
        rows = self.gateway.select_rows(
            FEEDBACK_TABLE,
            [mapping["message_id"], mapping["rating"], mapping["created_at"]],
            mapping["created_at"],
            db_instant(window.start),
            db_instant(window.end),
            self.cfg.batch_limit,
        )
        projection = project_feedback(
            rows,
            rating_key=mapping["rating"],
            total_answers=answer_count,
        )
        result.feedback_points = list(projection.points)
        result.feedback_coverage_status = projection.coverage_status
        result.feedback_anomalies = list(projection.anomalies)

    def _pull_node_executions(self, resolved, window: Window, result: PullResult) -> None:
        """工具族投影（`73 §130` / `74 §A1.1`）：`workflow_node_executions` 的 `node_type=tool` 行。

        产出的gen_ai.tool源instrument尚无已批准的Dify目录映射，保持UNMAPPED。
        AGT-020已是A1专属工具终态计数，不能借给此处耗时或DB行数。
        拓扑侧的「实测路径」由 `topology.py` 负责，本方法只做指标投影。
        """
        mapping = resolved.get(NODE_EXECUTIONS_TABLE)
        if not mapping:
            # 该表不在冻结清单里 => schema 闸门已经拒启过了，这里只是防御。
            return
        columns = [mapping[semantic] for semantic in MESSAGES_NODE_SEMANTICS if semantic in mapping]
        elapsed_key = self._schema.optional_column(NODE_EXECUTIONS_TABLE, "tool_elapsed")
        error_key = self._schema.optional_column(NODE_EXECUTIONS_TABLE, "tool_error")
        for optional in (elapsed_key, error_key):
            if optional and optional not in columns:
                columns.append(optional)

        rows = self.gateway.select_rows(
            NODE_EXECUTIONS_TABLE,
            columns,
            mapping["created_at"],
            db_instant(window.start),
            db_instant(window.end),
            self.cfg.batch_limit,
        )
        node_type_key = mapping.get("node_type")
        for row in rows:
            if not is_tool_node(row, node_type_key):
                continue
            created = row.get(mapping["created_at"])
            fp = fingerprint(NODE_EXECUTIONS_TABLE, row.get(mapping.get("node_id")), created)
            if fp in self._seen:
                result.duplicates.append(fp)
                continue
            self._seen.add(fp)
            try:
                projection = tool_points(
                    row,
                    mapping,
                    name_key=mapping.get("node_id"),
                    elapsed_key=elapsed_key,
                    error_key=error_key,
                )
            except Exception as exc:  # noqa: BLE001 — 记录不吞（I-2）
                result.errors.append(
                    {
                        "fingerprint": fp,
                        "message_id": row.get(mapping.get("node_id")),
                        "error": repr(exc),
                    }
                )
                continue
            result.metrics.extend(point.as_dict() for point in projection.points)
            result.skipped.extend(projection.skipped)
            result.facts.append(projection.facts)
