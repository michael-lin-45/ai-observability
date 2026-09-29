"""Callback handler. Disabled mode is a no-op and does not touch the recorder."""

from __future__ import annotations

try:
    from langchain_core.callbacks import BaseCallbackHandler as _Base
except ImportError:  # contract tests run without the SDK installed
    class _Base:  # type: ignore[no-redef]
        pass

from .metrics import Recorder


def _usage(response):
    llm_output = getattr(response, "llm_output", None)
    if isinstance(llm_output, dict):
        if "usage_metadata" in llm_output:
            return llm_output.get("usage_metadata")
        if "token_usage" in llm_output:
            return llm_output.get("token_usage")
    return getattr(response, "usage_metadata", None)


class BankCallbackHandler(_Base):
    def __init__(self, recorder: Recorder | None = None, enabled: bool = True) -> None:
        super().__init__()
        self.recorder = recorder or Recorder(enabled=enabled)
        self.enabled = enabled

    def on_llm_end(self, response, **kwargs) -> None:
        if not self.enabled:
            return
        self.recorder.record_operation()
        self.recorder.record_usage(_usage(response))

    def on_llm_error(self, error, **kwargs) -> None:
        if not self.enabled:
            return
        self.recorder.record_operation(error_type=type(error).__name__)
        duration = kwargs.get("duration_seconds")
        if duration is not None:
            self.recorder.record_duration_seconds(duration, model=kwargs.get("model"))

    def on_tool_end(self, output, *, name: str = "tool", duration_seconds=None, **kwargs) -> None:
        if not self.enabled:
            return
        self.recorder.record_tool(name, duration_seconds=duration_seconds)

    def on_tool_error(self, error, *, name: str = "tool", duration_seconds=None, **kwargs) -> None:
        if not self.enabled:
            return
        self.recorder.record_tool(name, duration_seconds=duration_seconds, error_type=type(error).__name__)
