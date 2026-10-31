"""契约测试：``workflow_node_executions`` 工具族投影（73 §130 / 74 §A1.1）。

这些源instrument仍无已批准的Dify工具映射，保持UNMAPPED。AGT-020现为A1专属
工具终态计数，不能接收此处耗时或自动扩给Dify。测试锁投影与缺数归属。
"""

from __future__ import annotations

import sys
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))

from dify_obs_exporter.projector import (
    CANONICAL_TOOL_COUNT,
    CANONICAL_TOOL_DURATION,
    CANONICAL_TOOL_ERROR,
    is_tool_node,
    tool_points,
)

RESOLVED = {
    "run_id": "workflow_run_id",
    "node_id": "node_id",
    "node_type": "node_type",
    "predecessor_node_id": "predecessor_node_id",
    "created_at": "created_at",
}


def _row(**over):
    row = {
        "workflow_run_id": "run-1",
        "node_id": "tool_node_1",
        "node_type": "tool",
        "predecessor_node_id": "llm_node_1",
        "created_at": "2026-10-05T12:00:00",
        "elapsed_time": 0.25,
        "error": None,
    }
    row.update(over)
    return row


def _names(proj):
    return [p.name for p in proj.points]


class ToolNodeDetectionTest(unittest.TestCase):
    def test_only_the_tool_type_counts(self):
        key = "node_type"
        self.assertTrue(is_tool_node({"node_type": "tool"}, key))
        self.assertTrue(is_tool_node({"node_type": " TOOL "}, key))
        for other in ("llm", "code", "knowledge-retrieval", "if-else", "answer", "start", ""):
            self.assertFalse(is_tool_node({"node_type": other}, key), other)

    def test_a_missing_column_never_looks_like_a_tool_node(self):
        self.assertFalse(is_tool_node({"node_type": "tool"}, None))
        self.assertFalse(is_tool_node({}, "node_type"))
        self.assertFalse(is_tool_node({"node_type": None}, "node_type"))


class ToolProjectionTest(unittest.TestCase):
    def test_row_existence_alone_is_the_call_count(self):
        proj = tool_points(_row(), RESOLVED, name_key="node_id")
        self.assertEqual(_names(proj), [CANONICAL_TOOL_COUNT])
        self.assertEqual(proj.points[0].value, 1)
        self.assertEqual(proj.points[0].attributes["gen_ai.tool.name"], "tool_node_1")

    def test_duration_is_emitted_when_positive(self):
        proj = tool_points(
            _row(elapsed_time=1.5), RESOLVED, name_key="node_id", elapsed_key="elapsed_time"
        )
        self.assertIn(CANONICAL_TOOL_DURATION, _names(proj))
        duration = next(p for p in proj.points if p.name == CANONICAL_TOOL_DURATION)
        self.assertEqual(duration.value, 1.5)
        self.assertEqual(duration.unit, "s")

    def test_zero_duration_is_no_signal_not_a_measurement(self):
        """★ Dify 的耗时列是 `server_default=0` 的哨兵 —— 0 不许当测量值推出去。"""
        proj = tool_points(
            _row(elapsed_time=0), RESOLVED, name_key="node_id", elapsed_key="elapsed_time"
        )
        self.assertNotIn(CANONICAL_TOOL_DURATION, _names(proj))
        self.assertEqual(set(proj.skipped[0]), {"metric", "status", "reason"})
        self.assertEqual(proj.skipped[0]["metric"], CANONICAL_TOOL_DURATION)
        self.assertEqual(proj.skipped[0]["status"], "NOT_IMPLEMENTED")
        self.assertIn("no-signal", proj.skipped[0]["reason"])
        self.assertIn("no approved metric_id", proj.skipped[0]["reason"])

    def test_nonpositive_or_null_duration_skip_never_names_the_count_id(self):
        for elapsed in (None, -1):
            with self.subTest(elapsed=elapsed):
                proj = tool_points(_row(elapsed_time=elapsed), RESOLVED,
                                   name_key="node_id", elapsed_key="elapsed_time")
                self.assertEqual(_names(proj), [CANONICAL_TOOL_COUNT])
                self.assertEqual(set(proj.skipped[0]), {"metric", "status", "reason"})
                self.assertEqual(proj.skipped[0]["metric"], CANONICAL_TOOL_DURATION)
                self.assertEqual(proj.skipped[0]["status"], "NOT_IMPLEMENTED")
                self.assertIn("no approved metric_id", proj.skipped[0]["reason"])

    def test_tool_source_points_do_not_self_declare_the_a1_count_id(self):
        proj = tool_points(_row(error="owned-error"), RESOLVED, name_key="node_id",
                           elapsed_key="elapsed_time", error_key="error")
        self.assertEqual(set(_names(proj)), {
            CANONICAL_TOOL_COUNT, CANONICAL_TOOL_DURATION, CANONICAL_TOOL_ERROR,
        })
        for point in proj.points:
            self.assertNotIn("metric_id", point.as_dict())
            self.assertNotIn("ai.metric.id", point.attributes)
            self.assertNotEqual(point.name, "bank.jiuwen.tool.execution.count")

    def test_absent_duration_column_is_skipped_loudly_not_faked(self):
        proj = tool_points(_row(), RESOLVED, name_key="node_id")
        self.assertNotIn(CANONICAL_TOOL_DURATION, _names(proj))
        self.assertEqual(len(proj.skipped), 0)  # 列不存在 => 连"跳过"都不记，属实无此通道

    def test_error_counts_only_on_non_empty_text(self):
        self.assertNotIn(
            CANONICAL_TOOL_ERROR,
            _names(tool_points(_row(error=None), RESOLVED, name_key="node_id", error_key="error")),
        )
        self.assertNotIn(
            CANONICAL_TOOL_ERROR,
            _names(tool_points(_row(error="   "), RESOLVED, name_key="node_id", error_key="error")),
        )
        proj = tool_points(
            _row(error="ToolInvokeError: timeout"), RESOLVED,
            name_key="node_id", error_key="error",
        )
        self.assertIn(CANONICAL_TOOL_ERROR, _names(proj))
        point = next(p for p in proj.points if p.name == CANONICAL_TOOL_ERROR)
        self.assertEqual(point.attributes["error.type"], "ToolInvokeError: timeout")
        self.assertEqual(point.attributes["gen_ai.tool.name"], "tool_node_1")

    def test_long_error_text_is_truncated_to_the_tag_budget(self):
        proj = tool_points(
            _row(error="x" * 400), RESOLVED, name_key="node_id", error_key="error"
        )
        point = next(p for p in proj.points if p.name == CANONICAL_TOOL_ERROR)
        self.assertEqual(len(point.attributes["error.type"]), 128)

    def test_a_missing_tool_name_is_omitted_not_fabricated(self):
        proj = tool_points(_row(node_id=None), RESOLVED, name_key="node_id")
        self.assertEqual(proj.points[0].attributes, {})

    def test_facts_carry_the_measured_path_fields(self):
        proj = tool_points(_row(), RESOLVED, name_key="node_id")
        self.assertEqual(proj.facts["workflow_run_id"], "run-1")
        self.assertEqual(proj.facts["predecessor_node_id"], "llm_node_1")
        self.assertEqual(proj.facts["node_type"], "tool")


if __name__ == "__main__":
    unittest.main()
