"""Studio evaluation result trace IDs must come from the executed workflow."""

import pytest

from openjiuwen_studio.core.executor.evaluation.evaluation_harness import EvaluationHarness


@pytest.mark.asyncio
async def test_collect_trace_preserves_nested_trace_id_from_studio_response():
    harness = object.__new__(EvaluationHarness)

    async def response_stream():
        yield {
            "type": "trace",
            "payload": {
                "trace_id": "native-workflow-trace-id",
                "status": "finish",
                "outputs": {"response": "TRACK_A_TERMINAL"},
            },
        }

    result = await harness._collect_trace(response_stream())

    assert result["trace_id"] == "native-workflow-trace-id"
