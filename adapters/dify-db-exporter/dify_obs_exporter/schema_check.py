"""Startup schema check. A missing table or column refuses startup (DFY2).

Dify's DB schema drifts every 4-7 weeks, so we lock the server version (73 §8)
*and* verify the physical schema at boot. The first version of the expectation
table lists semantic columns with candidate physical names; D1 (a real 1.17.1
instance, ``\\d+`` output) freezes the exact name and flips ``PROVISIONAL`` off.

Failure is loud: the error carries the expected-vs-actual diff so nobody has to
guess why the exporter stopped.
"""

from __future__ import annotations

from dataclasses import dataclass, field

# Flipped to False once D1 records the exact columns of a 1.17.1 instance.
# D1 DONE 2026-10-05 against langgenius/dify-api:1.17.1 (alembic c3f1a9b2e6d4,
# 144 public tables, PostgreSQL 15). Four expected columns had been guessed wrong;
# they are now pinned to the measured physical names (see the inline ★ notes).
PROVISIONAL = False


@dataclass(frozen=True)
class ColumnExpectation:
    semantic: str
    candidates: tuple[str, ...]


SCHEMA: dict[str, tuple[ColumnExpectation, ...]] = {
    "messages": (
        ColumnExpectation("id", ("id",)),
        ColumnExpectation("conversation_id", ("conversation_id",)),
        ColumnExpectation("query_body", ("query",)),
        ColumnExpectation("answer_body", ("answer",)),
        # ★ D1 实测：Dify 用的是 message_tokens / answer_tokens，不是通用 *_tokens 名。
        ColumnExpectation("input_tokens", ("message_tokens",)),
        ColumnExpectation("output_tokens", ("answer_tokens",)),
        # ★ D1 实测：耗时列是 provider_response_latency（double precision）。
        #   单位=秒；转 ms 由 projector.elapsed_ms 在源头做一次。
        ColumnExpectation("elapsed", ("provider_response_latency",)),
        ColumnExpectation("created_at", ("created_at",)),
        ColumnExpectation("user", ("from_account_id",)),
        # ★ D1 追加（读镜像源码 model.py + 实机 \\d 双证据）：status 是
        #   EnumText(MessageStatus) NOT NULL default 'normal'。它不是装饰列 ——
        #   token/耗时列都是 nullable=False/default 0，非 normal 的轮次这些列全是 0，
        #   必须靠 status 才能区分"测得 0"与"未测到"（I-4 缺数不伪装）。
        ColumnExpectation("status", ("status",)),
    ),
    "message_feedbacks": (
        ColumnExpectation("message_id", ("message_id",)),
        ColumnExpectation("rating", ("rating",)),
        ColumnExpectation("created_at", ("created_at",)),
    ),
    "workflow_node_executions": (
        ColumnExpectation("run_id", ("workflow_run_id", "run_id")),
        ColumnExpectation("node_id", ("node_id",)),
        ColumnExpectation("node_type", ("node_type",)),
        ColumnExpectation("predecessor_node_id", ("predecessor_node_id",)),
        ColumnExpectation("created_at", ("created_at",)),
    ),
    "workflow_runs": (
        ColumnExpectation("id", ("id",)),
        # ★ D1 实测：workflow_runs **没有** conversation_id 列（原设计猜错）。
        #   会话归属只能走 messages.workflow_run_id 反向关联，或经 app_id 间接归属；
        #   这里锚定实测存在的 workflow_id。
        ColumnExpectation("workflow_id", ("workflow_id",)),
        ColumnExpectation("graph", ("graph",)),
        ColumnExpectation("created_at", ("created_at",)),
    ),
}


class SchemaMismatch(RuntimeError):
    """Raised by ``assert_schema`` when the live schema drifts from expectation."""


@dataclass
class SchemaReport:
    ok: bool
    provisional: bool = PROVISIONAL
    missing_tables: list[str] = field(default_factory=list)
    missing_columns: dict[str, list[str]] = field(default_factory=dict)
    resolved: dict[str, dict[str, str]] = field(default_factory=dict)

    def diff_text(self) -> str:
        lines: list[str] = []
        if self.missing_tables:
            lines.append("missing tables: " + ", ".join(self.missing_tables))
        for table, cols in self.missing_columns.items():
            lines.append(f"{table}: missing columns {', '.join(cols)}")
        return "; ".join(lines) if lines else "schema ok"


def _resolve(expectation: ColumnExpectation, actual: set[str]) -> str | None:
    for candidate in expectation.candidates:
        if candidate in actual:
            return candidate
    return None


def check_schema(actual: dict[str, set[str]]) -> SchemaReport:
    """``actual`` maps table name -> set of present columns."""
    report = SchemaReport(ok=True)
    for table, expectations in SCHEMA.items():
        if table not in actual:
            report.missing_tables.append(table)
            report.ok = False
            continue
        present = actual[table]
        per_table: dict[str, str] = {}
        for expectation in expectations:
            hit = _resolve(expectation, present)
            if hit is None:
                report.missing_columns.setdefault(table, []).append(
                    f"{expectation.semantic}{list(expectation.candidates)}"
                )
                report.ok = False
            else:
                per_table[expectation.semantic] = hit
        report.resolved[table] = per_table
    return report


def assert_schema(actual: dict[str, set[str]]) -> SchemaReport:
    report = check_schema(actual)
    if not report.ok:
        raise SchemaMismatch(report.diff_text())
    return report
