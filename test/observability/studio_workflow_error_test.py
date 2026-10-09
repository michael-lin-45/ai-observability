from datetime import datetime, timedelta
from types import SimpleNamespace
import unittest
from openjiuwen.core.session.tracer.span import TraceWorkflowSpan
from openjiuwen_studio.core.manager.repositories.workflow_execution_repository import WorkflowExecutionRepository


class WorkflowErrorTest(unittest.TestCase):
    def summary(self, error):
        now = datetime.now()
        start = TraceWorkflowSpan.model_validate({"traceId": "local_trace", "startTime": now, "endTime": now, "inputs": {"amount": 1}, "outputs": {"amount": 1}, "invokeId": "start_local", "parentInvokeId": "workflow_local", "status": "start", "executionId": "local_trace", "workflowId": "workflow_local", "componentId": "start_local", "componentName": "start", "componentType": "Start"})
        failure = start.model_copy(update={"status": "error", "error": error, "invoke_id": "http_local", "component_id": "http_local", "component_name": "http", "component_type": "HttpRequestComponent", "end_time": now + timedelta(milliseconds=20)})
        return WorkflowExecutionRepository()._summary_log_data(SimpleNamespace(workflow_id="workflow_local", workflow_version="draft", name="test", space_id="local_space"), [start, failure])

    def test_actual_sdk_error_code_field(self):
        summary = self.summary({"error_code": 203007, "message": "HTTP response rejected status=503"})
        self.assertEqual(summary.error_code, 203007)
        self.assertIn("503", summary.fail_reason)

    def test_stream_error_legacy_single_code_key(self):
        summary = self.summary({"203007": "HTTP response rejected status=503"})
        self.assertEqual(summary.error_code, 203007)
        self.assertIn("503", summary.fail_reason)

    def test_existing_code_message_shape(self):
        summary = self.summary({"code": 203007, "message": "connection refused"})
        self.assertEqual(summary.error_code, 203007)
        self.assertEqual(summary.fail_reason, "connection refused")

    def test_unknown_error_does_not_fabricate_code_or_lose_reason(self):
        summary = self.summary({"unexpected": "local malformed output"})
        self.assertIsNone(summary.error_code)
        self.assertIn("local malformed output", summary.fail_reason)


if __name__ == "__main__":
    unittest.main()
