"""Run the pinned LangGraph carrier, not just its source-shape contracts."""

from __future__ import annotations

import importlib.util
import sys
from pathlib import Path

import pytest


pytestmark = pytest.mark.skipif(
    importlib.util.find_spec("langgraph") is None,
    reason="install adapters/langchain-py/requirements.lock for the live graph gate",
)

REPO = Path(__file__).resolve().parents[3]
sys.path.insert(0, str(REPO / "adapters" / "langchain-py"))


# ── 真 SDK 上的回调链验证（2026-10-11 追加）────────────────────────────────
# 以下四条把「耗时通道」和「工具族通道」建立在真 langchain-core 1.6.4 的
# 回调行为上，而不是契约测试里的手写形状。它们回答的是核查报告 §5-C 里
# 「补通道前要先定耗时从哪来」和 §3① 「前提从未被真机验证过」两处欠账。


def test_upstream_still_never_passes_duration_seconds():
    """前提守卫：上游若不传 duration_seconds，自算就是唯一通道。

    哪天上游开始传了（例如 0.14 线），这条会红 —— 提醒我们重新评审
    「显式关键字 vs 自算」的优先级，而不是让它静默变成两套数。
    """
    import langchain_core

    root = Path(langchain_core.__file__).parent
    occurrences = 0
    for module in root.rglob("*.py"):
        occurrences += module.read_text(encoding="utf-8", errors="ignore").count(
            "duration_seconds"
        )
    assert occurrences == 0, (
        "langchain_core now references duration_seconds; re-review the callback "
        "handler precedence (tests/test_contracts.py::test_met19)"
    )


def test_real_chat_model_drives_the_duration_channel():
    """真 chat 模型 → 真回调链 → RUN-005 产出点。

    关键点：`on_chat_model_start` 与 `on_llm_end` 必须携带**同一个 run_id**，
    否则按 run_id 配对无从成立（本机实测两者一致）。
    """
    from langchain_core.language_models.fake_chat_models import GenericFakeChatModel
    from langchain_core.messages import AIMessage

    from bank_obs_lc.callbacks import BankCallbackHandler
    from bank_obs_lc.metrics import Recorder

    recorder = Recorder()
    handler = BankCallbackHandler(recorder)
    model = GenericFakeChatModel(messages=iter([AIMessage(content="hello")]))
    model.invoke("hi", config={"callbacks": [handler]})

    assert recorder.count("gen_ai.client.operation.count") == 1
    durations = [p for p in recorder.points
                 if p["name"] == "gen_ai.client.operation.duration"]
    assert len(durations) == 1
    assert durations[0]["unit"] == "s"
    assert durations[0]["value"] > 0
    # 假模型不报 usage ⇒ 缺数不产 0 值点（58 §A1 纪律 2）。
    assert recorder.token_points() == []
    assert recorder.skipped == [{"reason": "usage_missing"}]


def test_real_tool_call_drives_the_tool_family():
    """真 `@tool` → `on_tool_start`/`on_tool_end` → 工具名与耗时都到位。

    实测 `serialized` 形状是 `{"name": ..., "description": ...}`，名字不在
    `kwargs` 里；`on_tool_end` 则**会**把 `name` 传进来。两条路径都要认。
    """
    from langchain_core.tools import tool

    from bank_obs_lc.callbacks import BankCallbackHandler
    from bank_obs_lc.metrics import Recorder

    @tool
    def points_lookup(user: str) -> str:
        """Look up the points balance."""
        return "100"

    recorder = Recorder()
    handler = BankCallbackHandler(recorder)
    assert points_lookup.invoke({"user": "u1"}, config={"callbacks": [handler]}) == "100"

    aggregate = next(p for p in recorder.points if p["name"] == "gen_ai.tool.call.count")
    duration = next(p for p in recorder.points if p["name"] == "gen_ai.tool.duration")
    assert aggregate["attributes"]["gen_ai.tool.name"] == "points_lookup"
    assert duration["attributes"]["gen_ai.tool.name"] == "points_lookup"
    assert duration["value"] > 0


def test_real_llm_result_usage_shape_is_readable():
    """真 `LLMResult` 的 usage 形状：`_usage()` 必须能读懂或明确判缺，不许瞎猜。"""
    from langchain_core.callbacks import BaseCallbackHandler
    from langchain_core.language_models.fake_chat_models import GenericFakeChatModel
    from langchain_core.messages import AIMessage

    from bank_obs_lc.callbacks import _usage

    model = GenericFakeChatModel(messages=iter([AIMessage(content="hello")]))
    captured = {}

    class Capture(BaseCallbackHandler):
        def on_llm_end(self, response, **kwargs):
            captured["usage"] = _usage(response)

    model.invoke("hi", config={"callbacks": [Capture()]})
    assert captured["usage"] is None, (
        "fake model reports no usage; _usage() must return None rather than a "
        "fabricated zero-shaped dict"
    )
