"""Governance rail loaded by JiuwenSwarm's RailManager.import_extension.

Does not create spans and does not rewrite upstream span names.
Telemetry stays off unless OTEL_ENABLED is set.
"""

from __future__ import annotations

from typing import Any

from openjiuwen.harness.rails.base import DeepAgentRail

from .config import load_config
from .session_sink import SessionSink


class BankGovernedRail(DeepAgentRail):
    """Inject bank governance attributes and push the 15-field session event."""

    priority: int = 30

    def __init__(self) -> None:
        self._cfg = load_config()
        self._sink = SessionSink(self._cfg, outbox_path=self._cfg.outbox_path)

    async def before_invoke(self, ctx: Any) -> None:
        self._on_boundary(ctx, "TURN_STARTED", "L0")

    async def after_invoke(self, ctx: Any) -> None:
        self._on_boundary(ctx, "TURN_COMPLETED", "L0")

    async def before_task_iteration(self, ctx: Any) -> None:
        span = self._root_span(ctx)
        if span is not None:
            self._safe_set(span, {"agent.layer": "L0"})

    def _on_boundary(self, ctx: Any, event_type: str, layer: str) -> None:
        try:
            span = self._root_span(ctx)
            turn_id = self._sink.begin_turn(ctx) if event_type.endswith("STARTED") else self._sink.current_turn(ctx)
            if span is None:
                self._sink.count_skip("no_root_span")
            else:
                self._safe_set(span, {"agent.layer": layer, "turn.id": turn_id or ""})
            self._sink.emit(event_type, ctx, turn_id, span)
        except Exception:
            self._sink.count_skip("rail_error")

    @staticmethod
    def _root_span(ctx: Any):
        try:
            session = getattr(ctx, "session", None)
            getter = getattr(session, "get_session_id", None)
            if callable(getter):
                from jiuwenswarm.telemetry import get_telemetry_runtime

                binding = get_telemetry_runtime().trace_bindings.resolve_session(str(getter() or ""))
                if binding is not None and getattr(binding, "root_span", None) is not None:
                    return binding.root_span
        except Exception:
            pass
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
