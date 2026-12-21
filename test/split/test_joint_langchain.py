"""Run through joint.py --mall on verified exports."""
import importlib.util

import pytest

import os
import sys
import unittest
from pathlib import Path

PLATFORM = Path(os.environ["SPL_PLATFORM"])
APP = Path(os.environ["SPL_APP"])
DEMO = APP / "demo/credit-mall-langchain"
sys.path.insert(0, str(PLATFORM / "adapters/langchain-py"))

from bank_obs_lc.callbacks import BankCallbackHandler
from bank_obs_lc.config import load_config
from bank_obs_lc.metrics import Recorder
from bank_obs_lc.session_sink import SessionSink
from bank_obs_lc.topology import TopologyModeBlocked, TopologyReporter


def _load(name: str, path: Path):
    spec = importlib.util.spec_from_file_location(name, path)
    module = importlib.util.module_from_spec(spec)
    # Resolve forward annotations against this exact verified asset in the isolated process.
    sys.modules[name] = module
    spec.loader.exec_module(module)
    return module


class _Response:
    def __init__(self, usage):
        self.llm_output = {"usage_metadata": usage}


class _Port:
    def __init__(self) -> None:
        self.rows = []

    def upsert(self, system_key, graph_id, source, payload) -> None:
        self.rows.append((system_key, graph_id, source, payload))


class JointContractTest(unittest.TestCase):
    def test_cfg01_disabled_is_noop_and_chain_still_runs(self):
        chain = _load("chain_app", DEMO / "chain_app.py")
        recorder = Recorder()
        handler = BankCallbackHandler(recorder, enabled=False)
        handler.on_llm_end(_Response({"input_tokens": 3, "output_tokens": 4}))
        cfg = load_config({
            "BANK_LC_ENABLED": "false",
            "BANK_LC_INGEST_URL": "http://127.0.0.1:9090",
            "BANK_LC_INGEST_TOKEN": "token",
        })
        sink = SessionSink(cfg)
        result = chain.run_chain("余额", {"session_id": "s1"})
        self.assertEqual(recorder.points, [])
        self.assertIsNone(sink.emit("TURN_COMPLETED", {"metadata": {"session_id": "s1"}}))
        self.assertIn("余额", result["answer"])

    def test_topology_path_map_classify_and_server_block(self):
        graph = _load("graph_app", DEMO / "graph_app.py")
        port = _Port()
        reporter = TopologyReporter(port)
        reporter.report(graph.TOPOLOGY, "credit-mall-lc", "credit-mall")
        again = reporter.report(graph.TOPOLOGY, "credit-mall-lc", "credit-mall")
        self.assertEqual(len(port.rows), 1)
        self.assertTrue(again["skipped"])
        self.assertEqual(port.rows[0][2], "static_api")
        with self.assertRaises(TopologyModeBlocked):
            reporter.report(graph.TOPOLOGY, "credit-mall-lc", "credit-mall", mode="server_api")

def test_real_graph_topology_publishes_only_with_explicit_conditional_routes():
    from bank_obs_lc.topology import ConditionalEdgeUndeclared, TopologyReporter
    graph = _load("graph_app", DEMO / "graph_app.py")
    DECLARED_PATH_MAPS, build_app = graph.DECLARED_PATH_MAPS, graph.build_app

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
