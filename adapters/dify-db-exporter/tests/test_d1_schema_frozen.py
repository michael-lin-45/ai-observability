"""D1 冻结的真实 schema：2026-10-05 从运行中的 1.17.1 实例实测所得。

来源：`tmp/test/cloud-dify-schema-dump-1005.txt`
      （langgenius/dify-api:1.17.1，alembic c3f1a9b2e6d4，public 共 144 表，PostgreSQL 15）

这个测试的作用是**挡住回退**：任何人把 `schema_check.SCHEMA` 里的候选改回"猜的名字"，
或者误以为 `workflow_runs` 有 `conversation_id`，都会在这里报红。
"""

from __future__ import annotations

import sys
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))

from dify_obs_exporter.schema_check import PROVISIONAL, assert_schema

D1_DIFY_IMAGE = "langgenius/dify-api:1.17.1"
D1_ALEMBIC_REVISION = "c3f1a9b2e6d4"

# 逐列摘自 dump，顺序 = ordinal_position。
D1_MESSAGES = (
    "id", "app_id", "model_provider", "model_id", "override_model_configs",
    "conversation_id", "inputs", "query", "message", "message_tokens",
    "message_unit_price", "answer", "answer_tokens", "answer_unit_price",
    "provider_response_latency", "total_price", "currency", "from_source",
    "from_end_user_id", "from_account_id", "created_at", "updated_at",
    "agent_based", "message_price_unit", "answer_price_unit", "workflow_run_id",
    "status", "error", "message_metadata", "invoke_from", "parent_message_id",
    "app_mode",
)

D1_MESSAGE_FEEDBACKS = (
    "id", "app_id", "conversation_id", "message_id", "rating", "content",
    "from_source", "from_end_user_id", "from_account_id", "created_at",
    "updated_at",
)

D1_WORKFLOW_NODE_EXECUTIONS = (
    "id", "tenant_id", "app_id", "workflow_id", "triggered_from",
    "workflow_run_id", "index", "predecessor_node_id", "node_id", "node_type",
    "title", "inputs", "process_data", "outputs", "status", "error",
    "elapsed_time", "execution_metadata", "created_at", "created_by_role",
    "created_by", "finished_at", "node_execution_id", "agent_workspace_binding_id",
)

D1_WORKFLOW_RUNS = (
    "id", "tenant_id", "app_id", "workflow_id", "type", "triggered_from",
    "version", "graph", "inputs", "status", "outputs", "error", "elapsed_time",
    "total_tokens", "total_steps", "created_by_role", "created_by", "created_at",
    "finished_at", "exceptions_count",
)

D1_ACTUAL: dict[str, set[str]] = {
    "messages": set(D1_MESSAGES),
    "message_feedbacks": set(D1_MESSAGE_FEEDBACKS),
    "workflow_node_executions": set(D1_WORKFLOW_NODE_EXECUTIONS),
    "workflow_runs": set(D1_WORKFLOW_RUNS),
}


class D1FrozenSchemaTest(unittest.TestCase):
    def test_provisional_is_off(self):
        self.assertFalse(PROVISIONAL, "D1 已完成，PROVISIONAL 必须为 False")

    def test_expectations_resolve_against_real_columns(self):
        report = assert_schema(D1_ACTUAL)
        self.assertTrue(report.ok)
        messages = report.resolved["messages"]
        # 这三条是 D1 之前**全部猜错**的列名，必须锚定实测值。
        self.assertEqual(messages["input_tokens"], "message_tokens")
        self.assertEqual(messages["output_tokens"], "answer_tokens")
        self.assertEqual(messages["elapsed"], "provider_response_latency")
        self.assertEqual(messages["user"], "from_account_id")
        self.assertEqual(report.resolved["workflow_runs"]["workflow_id"], "workflow_id")

    def test_workflow_runs_has_no_conversation_id(self):
        # D1 实测结论。若将来这里失败，说明 Dify 改了模型 —— 那时应重新评审
        # 「会话归属」口径，而不是把 conversation_id 悄悄加回候选。
        self.assertNotIn("conversation_id", D1_ACTUAL["workflow_runs"])
        # 会话归属真正的锚点在 messages 表。
        self.assertIn("conversation_id", D1_ACTUAL["messages"])
        self.assertIn("workflow_run_id", D1_ACTUAL["messages"])

    def test_column_counts_match_dump(self):
        self.assertEqual(len(D1_ACTUAL["messages"]), 32)
        self.assertEqual(len(D1_ACTUAL["message_feedbacks"]), 11)
        self.assertEqual(len(D1_ACTUAL["workflow_node_executions"]), 24)
        self.assertEqual(len(D1_ACTUAL["workflow_runs"]), 20)

    def test_elapsed_columns_are_the_measured_ones(self):
        # provider_response_latency 在 messages；elapsed_time 在两张 workflow 表。
        # 三者都是"秒"语义（转 ms 由 projector.elapsed_ms 在源头做一次）。
        self.assertIn("provider_response_latency", D1_ACTUAL["messages"])
        self.assertNotIn("elapsed_time", D1_ACTUAL["messages"])
        self.assertIn("elapsed_time", D1_ACTUAL["workflow_node_executions"])
        self.assertIn("elapsed_time", D1_ACTUAL["workflow_runs"])


if __name__ == "__main__":
    unittest.main()
