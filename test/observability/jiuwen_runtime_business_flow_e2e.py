"""Deterministic integration against the installed OpenJiuwen DeepAgent runtime.

Run with the JiuwenSwarm virtualenv so the test executes the real upstream
agent/tool/rail pipeline while keeping the model, receiver, and outbox local.
"""

from __future__ import annotations

import asyncio
import importlib.util
import json
import os
import queue
import sys
import tempfile
import threading
import time
import uuid
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from typing import Any, cast
from urllib import request

import pytest

pytest.importorskip("openjiuwen", reason="run with the JiuwenSwarm virtualenv")

PROJECT_ROOT = Path(__file__).resolve().parents[2]
ADAPTER_ROOT = PROJECT_ROOT / "adapters" / "openjiuwen-python"
AGENT_CORE_ROOT = PROJECT_ROOT.parent / "openjiuwen-agent-core"
sys.path.insert(0, str(ADAPTER_ROOT))

from bank_obs.rail import BankGovernedRail  # noqa: E402
from openjiuwen.core.foundation.llm import Model  # noqa: E402
from openjiuwen.core.foundation.tool import LocalFunction, ToolCard  # noqa: E402
from openjiuwen.core.single_agent.schema.agent_card import AgentCard  # noqa: E402
from openjiuwen.extensions.observability.semconv import OJ_TRACE_ROOT  # noqa: E402
from openjiuwen.extensions.observability.span_context import (  # noqa: E402
    clear_ambient_root_span,
    clear_root_span,
    set_ambient_root_span,
    set_root_span,
)
from openjiuwen.harness import create_deep_agent  # noqa: E402
from openjiuwen.harness.observability.rail import AgentObservabilityRail  # noqa: E402
from opentelemetry.sdk.trace import TracerProvider  # noqa: E402
from opentelemetry.sdk.resources import Resource  # noqa: E402
from opentelemetry.sdk.trace.export import SimpleSpanProcessor  # noqa: E402
from opentelemetry.sdk.trace.export.in_memory_span_exporter import (  # noqa: E402
    InMemorySpanExporter,
)


def _load_mock_model_helpers() -> Any:
    fixture = AGENT_CORE_ROOT / "tests" / "unit_tests" / "fixtures" / "mock_llm.py"
    if not fixture.is_file():
        pytest.skip(f"OpenJiuwen test fixture is unavailable: {fixture}")
    spec = importlib.util.spec_from_file_location("_openjiuwen_mock_llm", fixture)
    if spec is None or spec.loader is None:
        pytest.skip(f"OpenJiuwen test fixture cannot be loaded: {fixture}")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


class _RuntimeModel:
    """Expose the deterministic SDK test model through DeepAgent's model API."""

    def __init__(self, client: Any) -> None:
        self.client = client
        self.model_client_config = client.model_client_config
        self.model_config = client.model_config

    async def invoke(self, *args: Any, **kwargs: Any) -> Any:
        return await self.client.invoke(*args, **kwargs)

    async def stream(self, *args: Any, **kwargs: Any) -> Any:
        async for chunk in self.client.stream(*args, **kwargs):
            yield chunk


def test_real_deep_agent_business_flow_keeps_one_turn_id_and_trace_across_events(
    monkeypatch: pytest.MonkeyPatch,
    tmp_path: Path,
) -> None:
    """A real DeepAgent tool run emits durable, correlated start/complete facts."""
    accepted_events: queue.Queue[dict[str, Any]] = queue.Queue()

    class Receiver(BaseHTTPRequestHandler):
        def do_POST(self) -> None:  # noqa: N802
            length = int(self.headers.get("Content-Length", "0"))
            event = json.loads(self.rfile.read(length))
            accepted_events.put(event)
            response = {
                "code": "SESSION_EVENT_ACCEPTED",
                "data": {"event_id": event["event_id"], "ingest_status": "ACCEPTED"},
            }
            encoded = json.dumps(response).encode("utf-8")
            self.send_response(202)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(encoded)))
            self.end_headers()
            self.wfile.write(encoded)

        def log_message(self, _format: str, *_args: Any) -> None:
            return

    server = ThreadingHTTPServer(("127.0.0.1", 0), Receiver)
    server_thread = threading.Thread(target=server.serve_forever, daemon=True)
    server_thread.start()
    monkeypatch.setenv("BANK_OBS_INGEST_URL", f"http://127.0.0.1:{server.server_port}")
    monkeypatch.setenv("BANK_OBS_OUTBOX_PATH", str(tmp_path / "jiuwen-business-flow.sqlite3"))
    monkeypatch.setenv("BANK_OBS_PRODUCER", "jiuwenswarm-runtime-e2e")

    accepted_inputs: list[str] = []

    def get_balance(account: str) -> str:
        accepted_inputs.append(account)
        return "1250 units"

    tool = LocalFunction(
        card=ToolCard(
            id="get_balance",
            name="get_balance",
            description="Return the available balance for one local demo account.",
            input_params={
                "type": "object",
                "properties": {"account": {"type": "string"}},
                "required": ["account"],
            },
        ),
        func=get_balance,
    )

    mock_helpers = _load_mock_model_helpers()
    fake_model = mock_helpers.MockLLMModel()
    fake_model.set_responses(
        [
            mock_helpers.create_tool_call_response(
                "get_balance",
                '{"account":"checking"}',
                tool_call_id="business-flow-balance-call",
            ),
            mock_helpers.create_text_response("The checking balance is 1250 units."),
        ]
    )
    bank_rail = BankGovernedRail()
    span_exporter = InMemorySpanExporter()
    provider = TracerProvider()
    provider.add_span_processor(SimpleSpanProcessor(span_exporter))
    tracer = provider.get_tracer("mobile-ai-bank-openjiuwen-runtime-e2e")
    agent_rail = AgentObservabilityRail(tracer=tracer)
    agent = create_deep_agent(
        model=cast(Model, _RuntimeModel(fake_model)),
        card=AgentCard(id="bank-business-flow-e2e", name="Bank business flow E2E"),
        system_prompt="Use the local get_balance tool and report its exact result.",
        tools=[tool],
        rails=[agent_rail, bank_rail],
        enable_task_loop=False,
        enable_read_image_multimodal=False,
        max_iterations=4,
        workspace=str(tmp_path / "workspace"),
    )

    try:
        with tracer.start_as_current_span(
            "bank.business.request",
            attributes={OJ_TRACE_ROOT: True},
        ) as root_span:
            set_root_span(root_span, session_id="bank-runtime-session")
            set_ambient_root_span(root_span)
            try:
                result = asyncio.run(
                    agent.invoke(
                        {
                            "query": "Check the checking account balance.",
                            "conversation_id": "bank-runtime-session",
                        }
                    )
                )
            finally:
                clear_root_span(session_id="bank-runtime-session", expected_span=root_span)
                clear_ambient_root_span()
        events = [accepted_events.get(timeout=5), accepted_events.get(timeout=5)]
    finally:
        bank_rail._sink.close()
        provider.force_flush()
        provider.shutdown()
        server.shutdown()
        server.server_close()
        server_thread.join(timeout=2)

    by_type = {event["event_type"]: event for event in events}
    assert set(by_type) == {"TURN_STARTED", "TURN_COMPLETED"}
    started = by_type["TURN_STARTED"]
    completed = by_type["TURN_COMPLETED"]
    assert started["session_id"] == completed["session_id"]
    assert started["session_id"] != "unknown-session"
    assert started["turn_id"]
    assert completed["turn_id"] == started["turn_id"]
    assert started["trace_id"]
    assert completed["trace_id"] == started["trace_id"]
    assert len({event["sequence"] for event in events}) == 2
    assert accepted_inputs == ["checking"]
    assert "1250" in str(result)

    finished_spans = span_exporter.get_finished_spans()
    assert any(
        span.name.startswith("agent.")
        and f"{span.context.trace_id:032x}" == started["trace_id"]
        for span in finished_spans
    )


def _attribute(key: str, value: Any) -> dict[str, Any]:
    if isinstance(value, (dict, list, tuple)):
        value = json.dumps(value, ensure_ascii=False, sort_keys=True, default=str)
    return {"key": key, "value": {"stringValue": str(value)}}


def _span_to_otlp_json(span: Any) -> dict[str, Any]:
    # The isolated E2E mirrors the configured Collector's OTLP/JSON export;
    # production processes still send OTLP through the Collector pipeline.
    kind = {
        "INTERNAL": 1,
        "SERVER": 2,
        "CLIENT": 3,
        "PRODUCER": 4,
        "CONSUMER": 5,
    }.get(getattr(span.kind, "name", "INTERNAL"), 0)
    parent = getattr(span, "parent", None)
    parent_span_id = getattr(parent, "span_id", 0) if parent is not None else 0
    status_code = getattr(getattr(span, "status", None), "status_code", None)
    status_value = {"UNSET": 0, "OK": 1, "ERROR": 2}.get(
        getattr(status_code, "name", "UNSET"), 0
    )
    events = [
        {
            "name": event.name,
            "timeUnixNano": str(event.timestamp),
            "attributes": [_attribute(key, value) for key, value in event.attributes.items()],
        }
        for event in getattr(span, "events", ())
    ]
    result = {
        "traceId": f"{span.context.trace_id:032x}",
        "spanId": f"{span.context.span_id:016x}",
        "name": span.name,
        "kind": kind,
        "startTimeUnixNano": str(span.start_time),
        "endTimeUnixNano": str(span.end_time),
        "attributes": [_attribute(key, value) for key, value in span.attributes.items()],
        "status": {"code": status_value},
        "events": events,
    }
    if parent_span_id:
        result["parentSpanId"] = f"{parent_span_id:016x}"
    return result


def _read_outbox(sink: Any, session_id: str) -> list[tuple[str, dict[str, Any], str]]:
    with sink._lock:
        rows = sink._db.execute(
            "SELECT event_id, body, status FROM outbox WHERE session_id = ? ORDER BY seq",
            (session_id,),
        ).fetchall()
    return [(event_id, json.loads(body), status) for event_id, body, status in rows]


def test_real_deep_agent_business_flow_is_visible_in_platform(
    monkeypatch: pytest.MonkeyPatch,
    tmp_path: Path,
) -> None:
    """Run Jiuwen's real agent/tool rails and prove platform ingest + query inputs."""
    platform_url = os.environ.get("OBS_E2E_PLATFORM_URL", "").rstrip("/")
    ingest_token = os.environ.get("OBS_E2E_INGEST_TOKEN", "")
    evidence_file = os.environ.get("OBS_E2E_RUNTIME_EVIDENCE_FILE", "")
    if not platform_url or not ingest_token or not evidence_file:
        pytest.skip("requires an isolated platform URL, ingest token, and evidence path")

    session_id = f"jiuwen-runtime-{uuid.uuid4().hex}"
    producer = "jiuwenswarm-runtime-platform-e2e"
    monkeypatch.setenv("BANK_OBS_INGEST_URL", platform_url)
    monkeypatch.setenv("BANK_OBS_INGEST_TOKEN", ingest_token)
    monkeypatch.setenv("BANK_OBS_OUTBOX_PATH", str(tmp_path / "platform-e2e.sqlite3"))
    monkeypatch.setenv("BANK_OBS_PRODUCER", producer)

    accepted_inputs: list[str] = []

    def get_balance(account: str) -> str:
        accepted_inputs.append(account)
        return "1250 units"

    tool = LocalFunction(
        card=ToolCard(
            id="get_balance",
            name="get_balance",
            description="Return the available balance for one local demo account.",
            input_params={
                "type": "object",
                "properties": {"account": {"type": "string"}},
                "required": ["account"],
            },
        ),
        func=get_balance,
    )

    mock_helpers = _load_mock_model_helpers()
    fake_model = mock_helpers.MockLLMModel()
    fake_model.set_responses(
        [
            mock_helpers.create_tool_call_response(
                "get_balance",
                '{"account":"checking"}',
                tool_call_id="platform-business-flow-balance-call",
            ),
            mock_helpers.create_text_response("The checking balance is 1250 units."),
        ]
    )
    bank_rail = BankGovernedRail()
    provider = TracerProvider(
        resource=Resource.create({"service.name": "jiuwenswarm-runtime-platform-e2e"})
    )
    span_exporter = InMemorySpanExporter()
    provider.add_span_processor(SimpleSpanProcessor(span_exporter))
    tracer = provider.get_tracer("mobile-ai-bank-openjiuwen-runtime-platform-e2e")
    agent_rail = AgentObservabilityRail(tracer=tracer)
    agent = create_deep_agent(
        model=cast(Model, _RuntimeModel(fake_model)),
        card=AgentCard(id="bank-platform-business-flow-e2e", name="Bank platform flow E2E"),
        system_prompt="Use the local get_balance tool and report its exact result.",
        tools=[tool],
        rails=[agent_rail, bank_rail],
        enable_task_loop=False,
        enable_read_image_multimodal=False,
        max_iterations=4,
        workspace=str(tmp_path / "workspace"),
    )

    try:
        with tracer.start_as_current_span(
            "bank.business.request",
            attributes={OJ_TRACE_ROOT: True, "session.id": session_id},
        ) as root_span:
            set_root_span(root_span, session_id=session_id)
            set_ambient_root_span(root_span)
            try:
                result = asyncio.run(
                    agent.invoke(
                        {
                            "query": "Check the checking account balance.",
                            "conversation_id": session_id,
                            "run": {
                                "context": {
                                    "extra": {
                                        "bank_obs.safe_projection": {
                                            "input_summary": "Check checking account balance.",
                                            "intent": "BALANCE_CHECK",
                                            "channel": "e2e",
                                        }
                                    }
                                }
                            },
                        }
                    )
                )
            finally:
                clear_root_span(session_id=session_id, expected_span=root_span)
                clear_ambient_root_span()

        spans = span_exporter.get_finished_spans()
        assert spans, "Jiuwen runtime did not emit any spans"
        trace_ids = {f"{span.context.trace_id:032x}" for span in spans}
        assert len(trace_ids) == 1, f"business flow emitted unrelated traces: {trace_ids}"
        trace_id = next(iter(trace_ids))
        trace_payload = {
            "resourceSpans": [
                {
                    "resource": {
                        "attributes": [
                            _attribute("service.name", "jiuwenswarm-runtime-platform-e2e")
                        ]
                    },
                    "scopeSpans": [
                        {
                            "scope": {
                                "name": "openjiuwen-runtime-e2e",
                                "version": "1",
                            },
                            "spans": [_span_to_otlp_json(span) for span in spans],
                        }
                    ],
                }
            ]
        }
        trace_request = request.Request(
            f"{platform_url}/v1/traces",
            data=json.dumps(trace_payload, ensure_ascii=False).encode("utf-8"),
            headers={
                "Authorization": f"Bearer {ingest_token}",
                "Content-Type": "application/json",
            },
            method="POST",
        )
        with request.urlopen(trace_request, timeout=10) as response:
            trace_ack = json.loads(response.read().decode("utf-8"))
        assert trace_ack.get("data", {}).get("parsed") == len(spans), trace_ack
        assert trace_ack.get("data", {}).get("failed") == 0, trace_ack

        deadline = time.monotonic() + 15
        outbox_rows = _read_outbox(bank_rail._sink, session_id)
        while time.monotonic() < deadline and (
            len(outbox_rows) < 2
            or any(status not in {"SENT", "DEAD"} for _, _, status in outbox_rows)
        ):
            time.sleep(0.1)
            outbox_rows = _read_outbox(bank_rail._sink, session_id)
        assert len(outbox_rows) == 2, f"expected both lifecycle events in outbox: {outbox_rows}"
        assert [status for _, _, status in outbox_rows] == ["SENT", "SENT"], outbox_rows
        events = [body for _, body, _ in outbox_rows]
        assert {event["event_type"] for event in events} == {"TURN_STARTED", "TURN_COMPLETED"}
        assert {event["session_id"] for event in events} == {session_id}
        assert {event["trace_id"] for event in events} == {trace_id}
        assert len({event["turn_id"] for event in events}) == 1
        assert events[0]["safe_projection"] == {
            "input_summary": "Check checking account balance.",
            "intent": "BALANCE_CHECK",
            "channel": "e2e",
        }
        assert accepted_inputs == ["checking"]
        assert "1250" in str(result)

        artifact = {
            "session_id": session_id,
            "trace_id": trace_id,
            "turn_id": events[0]["turn_id"],
            "event_ids": [event["event_id"] for event in events],
            "span_count": len(spans),
            "span_names": [span.name for span in spans],
            "business_result": "1250 units",
        }
        evidence_path = Path(evidence_file)
        evidence_path.parent.mkdir(parents=True, exist_ok=True)
        evidence_path.write_text(json.dumps(artifact, ensure_ascii=False, indent=2), encoding="utf-8")
    finally:
        bank_rail._sink.close()
        provider.force_flush()
        provider.shutdown()
