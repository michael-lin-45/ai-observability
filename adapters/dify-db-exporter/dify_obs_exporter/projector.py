"""``messages`` -> metric projection using canonical semantic names.

The exporter does **not** invent metrics. It emits the same canonical names the
LangChain recorder emits (58 §B), so both carriers share one ``match_rules`` chain
in ``semantic-mapping/*.yaml``; the only difference is the source label
``source=dify-db`` (74 §A1).

Deliberate omissions:

* ``gen_ai.client.operation.count`` is **not** emitted — the only catalog
  candidate was ``ai.agent.model.call.count``, which does not exist in the 96-row
  catalog (LC-Q1 ruling: do not create it). Request volume is carried by
  ``dify.request.count -> REL-016`` instead.
* ``RUN-004`` (TTFT) stays ``NOT_IMPLEMENTED`` until a 1.17.x probe confirms the
  attribute shape (DFY-Q3).
"""

from __future__ import annotations

from dataclasses import dataclass, field

CANONICAL_DURATION = "gen_ai.client.operation.duration"  # -> RUN-005
CANONICAL_TOKEN_USAGE = "gen_ai.client.token.usage"  # -> RUN-011 / RUN-012
DIFY_REQUEST_COUNT = "dify.request.count"  # -> REL-016 (strips to request.count)

# Named so a reader can see it is intentionally absent, not forgotten.
NOT_EMITTED = ("gen_ai.client.operation.count",)


@dataclass
class MetricPoint:
    name: str
    value: float | int
    unit: str
    attributes: dict = field(default_factory=dict)

    def as_dict(self) -> dict:
        return {
            "name": self.name,
            "value": self.value,
            "unit": self.unit,
            "attributes": dict(self.attributes),
        }


@dataclass
class Projection:
    points: list[MetricPoint] = field(default_factory=list)
    facts: dict = field(default_factory=dict)
    skipped: list[dict] = field(default_factory=list)


def elapsed_ms(value) -> float | None:
    """Dify stores the turn latency in seconds (float); RUN-005 wants ms.

    This is the T0-c sec->ms conversion applied once at the source adapter, not a
    second unit system.

    ``None`` means "no signal", and so does **0** — ★ D1 live finding: the real
    column is ``provider_response_latency`` declared ``nullable=False`` with
    ``server_default=0`` (``api/models/model.py`` Message). Dify therefore never
    writes NULL; it writes 0 when no latency was measured (errored / stopped
    turns). Reporting that 0 as a real ``0 ms`` duration would fabricate data
    (invariant I-4), so it is treated as absent here.
    """
    if value is None:
        return None
    seconds = float(value)
    if seconds <= 0:
        return None
    return round(seconds * 1000.0, 3)


def duration_point(row: dict, resolved: dict[str, str]) -> MetricPoint | None:
    col = resolved.get("elapsed")
    if not col:
        return None
    ms = elapsed_ms(row.get(col))
    if ms is None:
        return None
    return MetricPoint(CANONICAL_DURATION, ms, "ms")


def token_points(row: dict, resolved: dict[str, str]) -> list[MetricPoint]:
    points: list[MetricPoint] = []
    for semantic, token_type in (("input_tokens", "input"), ("output_tokens", "output")):
        col = resolved.get(semantic)
        if not col:
            continue
        raw = row.get(col)
        if raw is None:
            continue
        points.append(
            MetricPoint(
                CANONICAL_TOKEN_USAGE,
                int(raw),
                "tok",
                {"gen_ai.token.type": token_type},
            )
        )
    return points


def request_count_point(row: dict) -> MetricPoint:
    return MetricPoint(DIFY_REQUEST_COUNT, 1, "count")


# ★ D1 live finding: ``Message.message_tokens`` / ``answer_tokens`` are declared
# ``nullable=False, server_default=0`` exactly like ``provider_response_latency``.
# A turn that never completed therefore carries 0 in all three columns — that 0 is
# Dify's "unset" sentinel, not a measurement. ``status`` is the only field that
# separates the two, so a non-``normal`` turn contributes request volume (it was
# really requested) but no duration and no token usage.
NORMAL_STATUS = "normal"


def project_message(
    row: dict,
    resolved: dict[str, str],
    *,
    conversation_id: str | None = None,
    status_key: str | None = None,
) -> Projection:
    """Project one ``messages`` row into metric points plus session facts."""
    proj = Projection()
    raw_status = row.get(status_key) if status_key else None
    status = str(raw_status) if raw_status is not None else None
    conv = (
        conversation_id
        if conversation_id is not None
        else row.get(resolved.get("conversation_id", "conversation_id"))
    )
    user_col = resolved.get("user")

    if status is not None and status != NORMAL_STATUS:
        # Never fake the sentinel as a measurement (I-4).
        proj.skipped.append(
            {
                "metric": "RUN-005/RUN-011/RUN-012",
                "status": "SOURCE_NOT_NORMAL",
                "reason": (
                    f"message status={status!r}; token/latency columns hold Dify's "
                    "unset sentinel (0), not measured values"
                ),
            }
        )
        proj.points.append(request_count_point(row))
        proj.facts = {
            "message_id": row.get(resolved.get("id", "id")),
            "conversation_id": conv,
            "user": row.get(user_col) if user_col else None,
            "elapsed_ms": None,
            "tokens": {},
            "status": status,
        }
        return proj

    duration = duration_point(row, resolved)
    if duration is None:
        proj.skipped.append(
            {
                "metric": "RUN-005",
                "status": "NOT_IMPLEMENTED",
                "reason": "provider_response_latency absent or 0 (Dify's no-latency sentinel)",
            }
        )
    else:
        proj.points.append(duration)

    tokens = token_points(row, resolved)
    if not tokens:
        proj.skipped.append(
            {"metric": "RUN-011/012", "status": "WAITING_SOURCE", "reason": "token columns absent"}
        )
    proj.points.extend(tokens)
    proj.points.append(request_count_point(row))

    proj.facts = {
        "message_id": row.get(resolved.get("id", "id")),
        "conversation_id": conv,
        "user": row.get(user_col) if user_col else None,
        "elapsed_ms": duration.value if duration else None,
        "tokens": {p.attributes["gen_ai.token.type"]: p.value for p in tokens},
        "status": status,
    }
    return proj
