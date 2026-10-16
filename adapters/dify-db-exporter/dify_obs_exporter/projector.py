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


# ── 工具族：``workflow_node_executions`` 的 ``node_type = tool`` 行 ──────────
#
# 依据：设计 `73 §130`「工具族 AGT-020/021/022 从 `workflow_node_executions`
# (`node_type=tool`) 投影」+ `74 §A1.1` 表行「工具族投影 + 实测路径」。
#
# ★★ 映射目标在 96 条目录里**不存在**（实测 `grep -c` 各 0 命中；现存 AGT 只有
#    001/002/004/016/017/018/019，全是 Skill/Agent 执行族）⇒ 这里产出的点会落
#    `UNMAPPED` 台账。这是 **LC-Q1 裁决（不新增目录项）** 的直接后果，属预期行为，
#    不是缺陷。**不得**为了让它们亮起来而改投别的 ID（那是口径污染）。
CANONICAL_TOOL_COUNT = "gen_ai.tool.call.count"  # 设计目标 AGT-021（目录中不存在）
CANONICAL_TOOL_DURATION = "gen_ai.tool.duration"  # 设计目标 AGT-020（目录中不存在）
CANONICAL_TOOL_ERROR = "gen_ai.tool.error.count"  # 设计目标 AGT-022（目录中不存在）

# Dify 的节点类型标识（demo DSL 实测为 `tool`）。
TOOL_NODE_TYPE = "tool"


def is_tool_node(row: dict, node_type_key: str | None) -> bool:
    """只认 `node_type == tool`（大小写与空白归一）；该列缺失时一律不算工具节点。"""
    if not node_type_key:
        return False
    raw = row.get(node_type_key)
    return raw is not None and str(raw).strip().lower() == TOOL_NODE_TYPE


def tool_points(
    row: dict,
    resolved: dict[str, str],
    *,
    name_key: str | None = None,
    elapsed_key: str | None = None,
    error_key: str | None = None,
) -> Projection:
    """把一个工具节点执行行投影成工具族点位。

    **门控纪律**（与 `R-66` 同源）：

    * **计数**（`gen_ai.tool.call.count`）：只要这一行存在就产点 —— 行存在本身就是
      「这个工具被调用过一次」的测量值，零哨兵风险。
    * **耗时**（`gen_ai.tool.duration`）：仅当 `elapsed_time` 取值为**正数**才产点。
      门控是**防御性**的：Dify 对 `messages` 的耗时列实测是 `nullable=False
      server_default=0`（0 表示未测），而 `workflow_node_executions.elapsed_time`
      的 nullability **尚未实测**。取 `> 0` 在两种世界里都安全（一次真实工具调用
      不可能恰好耗时 0 秒）。**待 D1 式实测确认后再定是否放宽。**
    * **错误**（`gen_ai.tool.error.count`）：仅当 `error` 列是**非空字符串**才产点 ——
      用"有没有错误文本"判定，**不依赖 status 词表**（词表未实测，猜词表会静默判错）。
    """
    proj = Projection()
    tool_name = None
    if name_key:
        raw_name = row.get(name_key)
        tool_name = str(raw_name) if raw_name is not None else None

    proj.points.append(
        MetricPoint(
            CANONICAL_TOOL_COUNT,
            1,
            "1",
            {"gen_ai.tool.name": tool_name} if tool_name else {},
        )
    )

    if elapsed_key:
        raw = row.get(elapsed_key)
        seconds = None if raw is None else float(raw)
        if seconds is not None and seconds > 0:
            proj.points.append(
                MetricPoint(
                    CANONICAL_TOOL_DURATION,
                    round(seconds, 6),
                    "s",
                    {"gen_ai.tool.name": tool_name} if tool_name else {},
                )
            )
        else:
            proj.skipped.append(
                {
                    "metric": "AGT-020",
                    "status": "NOT_IMPLEMENTED",
                    "reason": "elapsed_time absent or 0 (treated as no-signal; see tool_points docstring)",
                }
            )

    if error_key:
        raw_error = row.get(error_key)
        text = "" if raw_error is None else str(raw_error).strip()
        if text:
            proj.points.append(
                MetricPoint(
                    CANONICAL_TOOL_ERROR,
                    1,
                    "1",
                    {"gen_ai.tool.name": tool_name, "error.type": text[:128]}
                    if tool_name
                    else {"error.type": text[:128]},
                )
            )

    proj.facts = {
        "node_id": tool_name,
        "node_type": TOOL_NODE_TYPE,
        "workflow_run_id": row.get(resolved.get("run_id", "run_id")),
        "predecessor_node_id": row.get(resolved.get("predecessor_node_id", "predecessor_node_id")),
        "created_at": row.get(resolved.get("created_at", "created_at")),
    }
    return proj
