"""Governance rail loaded by JiuwenSwarm's RailManager.import_extension.

Does not create spans and does not rewrite upstream span names.
Telemetry stays off unless OTEL_ENABLED is set.
"""

from __future__ import annotations

import asyncio
import sys
from collections.abc import Mapping
from typing import Any

from openjiuwen.harness.rails.base import DeepAgentRail

from .config import load_config
from .session_sink import SessionSink


def _final_result(ctx: Any) -> Any:
    inputs = getattr(ctx, "inputs", None)
    result = inputs.get("result") if isinstance(inputs, Mapping) else getattr(inputs, "result", None)
    return getattr(ctx, "result", None) if result is None else result


def _task_loop_error(result: Any) -> str | None:
    # The pinned TaskLoopEventHandler's round completion returns an error-only
    # mapping. Do not confuse an ordinary answer/business field with that schema.
    if isinstance(result, Mapping) and set(result) == {"error"}:
        value = result["error"]
        if isinstance(value, str) and value.strip():
            return value
    return None


def _is_cancelled(ctx: Any) -> bool:
    status = str(getattr(ctx, "status", "") or "").upper()
    if status in {"CANCELLED", "CANCELED"}:
        return True
    if _task_loop_error(_final_result(ctx)) in {"aborted", "cancelled"}:
        return True
    # SDK lifecycle catches Exception, not BaseException. Its finally callback
    # still runs while a CancelledError is propagating, with ctx.exception unset.
    error = getattr(ctx, "exception", None)
    return isinstance(error, asyncio.CancelledError) or isinstance(sys.exc_info()[1], asyncio.CancelledError)


def _has_final_error(ctx: Any) -> bool:
    # ReAct's stream catches runtime errors and returns an answer chunk with
    # result_type=error. DeepAgent preserves it in InvokeInputs.result without
    # raising an outer exception. Only this structured final result is terminal;
    # an inner model attempt or the word "error" in normal text is not.
    result = _final_result(ctx)
    return ((isinstance(result, Mapping) and result.get("result_type") == "error")
            or _task_loop_error(result) is not None)


class BankGovernedRail(DeepAgentRail):
    """Inject bank governance attributes and push the 15-field session event."""

    priority: int = 30

    def __init__(self) -> None:
        self._cfg = load_config()
        self._sink = SessionSink(self._cfg, outbox_path=self._cfg.outbox_path)
        self._context_bridge = None
        if self._cfg.capture_context:
            from .context_bridge import ContextFactBridge
            self._context_bridge = ContextFactBridge(self._sink)

    async def before_invoke(self, ctx: Any) -> None:
        self._on_boundary(ctx, "TURN_STARTED", "L0")
        if self._context_bridge is not None:
            try:
                turn = self._sink.current_turn(ctx)
                if turn:
                    self._context_bridge.enter(ctx, turn, self._root_span(ctx))
            except Exception:
                self._sink.count_skip("context_bridge_owner_error")

    async def after_invoke(self, ctx: Any) -> None:
        if _is_cancelled(ctx):
            event_type = "SESSION_CANCELLED"
        elif getattr(ctx, "exception", None) is not None or _has_final_error(ctx):
            event_type = "TURN_FAILED"
        else:
            event_type = "TURN_COMPLETED"
        self._on_boundary(ctx, event_type, "L0")
        if self._context_bridge is not None:
            try:
                self._context_bridge.leave(ctx)
            except Exception:
                self._sink.count_skip("context_bridge_owner_error")

    async def on_model_exception(self, ctx: Any) -> None:
        # A model attempt can recover. Only the outer invoke owns a durable
        # terminal event, and the inner context need not carry its turn id.
        self._sink.count_skip("model_attempt_not_terminal")
        if self._context_bridge is not None:
            self._context_bridge.clear_model()

    async def before_model_call(self, ctx: Any) -> None:
        if self._context_bridge is not None:
            try:
                self._context_bridge.bind_model(ctx)
            except Exception:
                self._sink.count_skip("context_model_owner_error")

    async def after_model_call(self, ctx: Any) -> None:
        if self._context_bridge is not None:
            self._context_bridge.clear_model()

    async def before_task_iteration(self, ctx: Any) -> None:
        span = self._root_span(ctx)
        if span is not None:
            self._safe_set(span, {"agent.layer": "L0"})

    async def after_tool_call(self, ctx: Any) -> None:
        if self._context_bridge is not None:
            try:
                self._context_bridge.record_tool(ctx)
            except Exception:
                self._sink.count_skip("trajectory_hook_error")

    def _on_boundary(self, ctx: Any, event_type: str, layer: str) -> None:
        try:
            span = self._root_span(ctx)
            turn_id = self._sink.begin_turn(ctx) if event_type.endswith("STARTED") else self._sink.current_turn(ctx)
            if span is None:
                self._sink.count_skip("no_root_span")
            else:
                self._safe_set(span, {"agent.layer": layer, "turn.id": turn_id or ""})
                self._stamp_semantics(span)
            self._sink.emit(event_type, ctx, turn_id, span)
        except Exception:
            self._sink.count_skip("rail_error")

    def _stamp_semantics(self, span: Any) -> None:
        # This rail knows the invoke boundary, not the model request. The SDK's
        # actual model callback owns chat/model semantics and call-id binding.
        self._safe_set(span, {"gen_ai.operation.name": "invoke_agent"})

    @staticmethod
    def _root_span(ctx: Any):
        session = getattr(ctx, "session", None)
        getter = getattr(session, "get_session_id", None)
        session_id = str(getter() or "") if callable(getter) else str(getattr(ctx, "session_id", "") or "")
        if session_id:
            try:
                from openjiuwen.harness.observability.span_context import resolve_run_root_span
            except ImportError:
                # Older installed SDKs predate the core-owned run registry.
                pass
            else:
                span = resolve_run_root_span(session_id=session_id)
                if span is not None:
                    return span
        try:
            if session_id:
                from jiuwenswarm.telemetry import get_telemetry_runtime

                binding = get_telemetry_runtime().trace_bindings.resolve_session(session_id)
                if binding is not None and getattr(binding, "root_span", None) is not None:
                    return binding.root_span
        except Exception:
            pass
        if session_id:
            # A concrete owner absent from both registries cannot borrow a
            # foreign current span, even if it is the only live operation.
            return None
        try:
            from opentelemetry import trace

            current = trace.get_current_span()
            return current
        except Exception:
            return None

    @staticmethod
    def _safe_set(span: Any, attributes: dict) -> None:
        setter = getattr(span, "set_attribute", None)
        if not callable(setter):
            return
        for key, value in attributes.items():
            if value is None:
                continue
            try:
                setter(key, value)
            except Exception:
                continue
