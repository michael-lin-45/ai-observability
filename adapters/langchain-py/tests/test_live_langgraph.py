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
sys.path.insert(0, str(REPO / "demo" / "credit-mall-langchain"))
sys.path.insert(0, str(REPO / "adapters" / "langchain-py"))


class _Port:
    def __init__(self):
        self.rows = []

    def upsert(self, *args):
        self.rows.append(args)


def test_graph_topology_and_recommendation_run_with_pinned_langgraph():
    from graph_app import build_app

    app = build_app()
    topology = app.get_graph(xray=True).to_json()
    assert topology["nodes"]
    assert topology["edges"]

    result = app.invoke(
        {"points": 10, "cost": 20, "skus": ["sku-1"], "order_id": "order-1"},
        {"configurable": {"thread_id": "recommend-1"}, "metadata": {"session_id": "biz-1"}},
    )
    assert result["decision"] == "recommend"
    assert result["comparisons"] == []


def test_real_graph_topology_publishes_only_with_explicit_conditional_routes():
    from bank_obs_lc.topology import ConditionalEdgeUndeclared, TopologyReporter
    from graph_app import DECLARED_PATH_MAPS, build_app

    app = build_app()
    port = _Port()
    reporter = TopologyReporter(port)
    with pytest.raises(ConditionalEdgeUndeclared):
        reporter.report_app(app, "credit-mall-lc", "credit-mall", conditional_routes={})

    first = reporter.report_app(
        app, "credit-mall-lc", "credit-mall", conditional_routes=DECLARED_PATH_MAPS
    )
    again = reporter.report_app(
        app, "credit-mall-lc", "credit-mall", conditional_routes=DECLARED_PATH_MAPS
    )
    assert first["skipped"] is False
    assert again["skipped"] is True
    assert len(port.rows) == 1
    assert '"id": "benefits:benefit"' in port.rows[0][3]


def test_interrupt_resume_preserves_send_fanout_without_losing_updates():
    from langgraph.types import Command

    from graph_app import build_app

    app = build_app()
    config = {"configurable": {"thread_id": "redeem-1"}, "metadata": {"session_id": "biz-2"}}
    paused = app.invoke(
        {"points": 100, "cost": 20, "skus": ["sku-1", "sku-2"], "order_id": "order-2"},
        config,
    )
    assert paused["__interrupt__"]

    completed = app.invoke(Command(resume=True), config)
    assert completed["confirmed"] is True
    assert sorted(completed["comparisons"]) == ["sku-1", "sku-2"]
    assert sorted(completed["benefits"]) == ["sku-1", "sku-2"]


def test_plain_chain_counterpart_is_a_real_langchain_runnable():
    from langchain_core.runnables import Runnable
    from chain_app import build_chain

    chain = build_chain()
    assert isinstance(chain, Runnable)
    result = chain.invoke(
        {"question": "积分余额"},
        config={"metadata": {"session_id": "biz-plain", "user_id": "u1", "turn_id": "t1"}},
    )
    assert result["answer"] == "points:积分余额"
