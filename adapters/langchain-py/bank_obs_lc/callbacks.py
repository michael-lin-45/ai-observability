"""Callback handler. Disabled mode is a no-op and does not touch the recorder."""

from __future__ import annotations

import time

try:
    from langchain_core.callbacks import BaseCallbackHandler as _Base
except ImportError:  # contract tests run without the SDK installed
    class _Base:  # type: ignore[no-redef]
        pass

from .metrics import Recorder

# ── 耗时通道（设计 58 §A1）────────────────────────────────────────────────────
# 设计 58 §A1 指定 `gen_ai.client.operation.duration`（→ RUN-005）由
# `on_chat_model_start` → `on_llm_end` 计时；gen_ai.tool.duration源instrument
# 由on_tool_start → on_tool_end计时，工具源保持UNMAPPED、无已批准目录ID。
# 历史“工具耗时→AGT-020”已作废：AGT-020现为A1专属工具终态计数，不能由此自动扩源。
#
# 上游回调**不传** `duration_seconds`：langchain-core 1.6.4 全包命中 0 次
# （见 `docs/reviews/observability/LangChain侧0值哨兵同类核查-1005.md` §3②）。
# 因此模型/工具耗时源使用单调时钟自算；源点存在不等于工具时长获得目录批准。
#
# 显式 `duration_seconds=` 关键字的优先级高于自算值，保持既有调用方兼容
# （`tests/test_contracts.py::test_met03`）。
#
# `_PENDING_LIMIT` 是防漏配对的兜底：`*_start` 与 `*_end/_error` 在正常链路上
# 一定成对，但任何一次回调丢失都不应让这个关联表无界增长。
_PENDING_LIMIT = 1024


def _usage(response):
    llm_output = getattr(response, "llm_output", None)
    if isinstance(llm_output, dict):
        if "usage_metadata" in llm_output:
            return llm_output.get("usage_metadata")
        if "token_usage" in llm_output:
            return llm_output.get("token_usage")
    return getattr(response, "usage_metadata", None)


def _model_from_serialized(serialized) -> str | None:
    """尽力从回调的 `serialized` 取模型名。

    取不到就返回 `None` —— 标签会被 `Recorder._add` 丢弃，不编造一个模型名
    （58 §A1 纪律 2「不打 0 值点」的同一原则）。
    """
    if not isinstance(serialized, dict):
        return None
    kwargs = serialized.get("kwargs")
    if not isinstance(kwargs, dict):
        kwargs = {}
    for key in ("model_name", "model", "model_id", "deployment_name"):
        value = kwargs.get(key)
        if isinstance(value, str) and value:
            return value
    return None


def _name_from_serialized(serialized, fallback: str) -> str:
    """工具名优先取 `serialized["name"]`（LangChain 的 Tool 序列化形状）。"""
    if isinstance(serialized, dict):
        for key in ("name", "tool_name"):
            value = serialized.get(key)
            if isinstance(value, str) and value:
                return value
        kwargs = serialized.get("kwargs")
        if isinstance(kwargs, dict):
            value = kwargs.get("name")
            if isinstance(value, str) and value:
                return value
    return fallback


class BankCallbackHandler(_Base):
    def __init__(self, recorder: Recorder | None = None, enabled: bool = True) -> None:
        super().__init__()
        self.recorder = recorder or Recorder(enabled=enabled)
        self.enabled = enabled
        # perf_counter is monotonic and avoids 15.6 ms Windows ticks on Python 3.12.
        # run_id -> (monotonic_start, model)；run_id -> (monotonic_start, tool_name)
        self._llm_starts: dict[str, tuple[float, str | None]] = {}
        self._tool_starts: dict[str, tuple[float, str]] = {}

    # ── 耗时自算（设计 58 §A1）────────────────────────────────────────────
    @staticmethod
    def _remember(table: dict, run_id, payload) -> None:
        if run_id is None:
            return
        if len(table) >= _PENDING_LIMIT:
            table.pop(next(iter(table)))
        table[str(run_id)] = payload

    @staticmethod
    def _take(table: dict, run_id):
        if run_id is None:
            return None
        return table.pop(str(run_id), None)

    def _mark_llm_start(self, run_id, serialized) -> None:
        if not self.enabled:
            return
        self._remember(self._llm_starts, run_id, (time.perf_counter(), _model_from_serialized(serialized)))

    def on_chat_model_start(self, serialized, messages, *, run_id=None, **kwargs) -> None:
        self._mark_llm_start(run_id, serialized)

    def on_llm_start(self, serialized, prompts, *, run_id=None, **kwargs) -> None:
        # 补全模型（非 chat）的同一通道；两者由上游按模型类型二选一触发。
        self._mark_llm_start(run_id, serialized)

    def _resolve_duration(self, kwargs):
        """返回 (seconds, model)；显式关键字优先，其次自算，都没有则 (None, None)。"""
        explicit = kwargs.get("duration_seconds")
        model = kwargs.get("model")
        if explicit is not None:
            return explicit, model
        started = self._take(self._llm_starts, kwargs.get("run_id"))
        if started is None:
            return None, model
        elapsed, started_model = started
        return time.perf_counter() - elapsed, model if model is not None else started_model

    # ── LLM 钩子 ─────────────────────────────────────────────────────────
    def on_llm_end(self, response, **kwargs) -> None:
        if not self.enabled:
            return
        self.recorder.record_operation()
        self.recorder.record_usage(_usage(response))
        duration, model = self._resolve_duration(kwargs)
        if duration is not None:
            self.recorder.record_duration_seconds(duration, model=model)

    def on_llm_error(self, error, **kwargs) -> None:
        if not self.enabled:
            return
        self.recorder.record_operation(error_type=type(error).__name__)
        duration, model = self._resolve_duration(kwargs)
        if duration is not None:
            self.recorder.record_duration_seconds(duration, model=model)

    # ── 工具钩子（设计 58 §A1：on_tool_start/on_tool_end/on_tool_error）────
    def on_tool_start(self, serialized, input_str, *, run_id=None, name=None, **kwargs) -> None:
        if not self.enabled:
            return
        self._remember(
            self._tool_starts,
            run_id,
            (time.perf_counter(), _name_from_serialized(serialized, name or "tool")),
        )

    def on_tool_end(self, output, *, name="tool", duration_seconds=None, run_id=None, **kwargs) -> None:
        if not self.enabled:
            return
        seconds, tool_name = self._resolve_tool(run_id, duration_seconds, name)
        self.recorder.record_tool(tool_name, duration_seconds=seconds)

    def on_tool_error(
        self, error, *, name="tool", duration_seconds=None, run_id=None, **kwargs
    ) -> None:
        if not self.enabled:
            return
        seconds, tool_name = self._resolve_tool(run_id, duration_seconds, name)
        self.recorder.record_tool(
            tool_name, duration_seconds=seconds, error_type=type(error).__name__
        )

    def _resolve_tool(self, run_id, explicit_seconds, explicit_name):
        started = self._take(self._tool_starts, run_id)
        if explicit_seconds is not None:
            return explicit_seconds, explicit_name
        if started is None:
            return None, explicit_name
        elapsed, started_name = started
        name = started_name if explicit_name == "tool" else explicit_name
        return time.perf_counter() - elapsed, name
