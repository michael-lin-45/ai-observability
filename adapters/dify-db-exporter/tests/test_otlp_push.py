"""契约测试：``otlp_push``（74 §A1 循环末段）。

离线跑，不装 OpenTelemetry wheel —— 网关是注入式的，与真机同一条代码路径。
"""

from __future__ import annotations

import sys
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))

from dify_obs_exporter.config import load_config
from dify_obs_exporter.otlp_push import (
    INSTRUMENTS,
    SOURCE_LABEL,
    SOURCE_VALUE,
    MetricPusher,
    RecordingPushGateway,
    canonical_unit,
)


class _Result:
    """`puller.PullResult` 的最小替身：只带上 pusher 会读的两个字段。"""

    def __init__(self, metrics=None, feedback_points=None):
        self.metrics = metrics or []
        self.feedback_points = feedback_points or []


def _point(name, value, unit, **attributes):
    return {"name": name, "value": value, "unit": unit, "attributes": attributes}


class OtlpPushContractTest(unittest.TestCase):
    def setUp(self):
        self.cfg = load_config({})
        self.gateway = RecordingPushGateway()
        self.pusher = MetricPusher(self.cfg, self.gateway)

    # ── 基本面 ────────────────────────────────────────────────────────────
    def test_empty_payload_pushes_nothing_and_is_not_an_error(self):
        report = self.pusher.push(_Result())
        self.assertEqual(self.gateway.batches, [])
        self.assertEqual(report.pushed, 0)
        self.assertEqual(report.rejected, [])
        self.assertTrue(report.ok)

    def test_projected_points_are_pushed_with_the_dify_db_source_label(self):
        report = self.pusher.push(
            _Result(
                metrics=[
                    _point("gen_ai.client.operation.duration", 1500.0, "ms"),
                    _point("dify.request.count", 1, "count"),
                ]
            )
        )
        self.assertEqual(report.pushed, 2)
        self.assertTrue(report.ok)
        batch = self.gateway.batches[0]
        self.assertEqual(batch["service_name"], "credit-mall-dify-exporter")
        self.assertEqual(batch["resource"][SOURCE_LABEL], SOURCE_VALUE)
        for point in batch["points"]:
            self.assertEqual(point["attributes"][SOURCE_LABEL], SOURCE_VALUE)

    def test_instrument_type_comes_from_the_table_not_from_the_unit(self):
        self.pusher.push(
            _Result(
                metrics=[
                    _point("gen_ai.client.operation.duration", 1.0, "s"),
                    _point("gen_ai.client.token.usage", 12, "tok"),
                ]
            )
        )
        kinds = {p["name"]: p["instrument"] for p in self.gateway.batches[0]["points"]}
        self.assertEqual(kinds["gen_ai.client.operation.duration"], "histogram")
        self.assertEqual(kinds["gen_ai.client.token.usage"], "counter")

    def test_feedback_points_travel_on_the_same_batch_and_carry_the_label(self):
        report = self.pusher.push(
            _Result(
                feedback_points=[
                    {"name": "dify.feedback.rating.up.count", "value": 0,
                     "unit": "count", "attributes": {}},
                ]
            )
        )
        self.assertEqual(report.pushed, 1)
        point = self.gateway.batches[0]["points"][0]
        self.assertEqual(point["attributes"][SOURCE_LABEL], SOURCE_VALUE)
        # 真实测得的 0 是数据（没人点赞），不是缺数 —— 必须照推。
        self.assertEqual(point["value"], 0)

    # ── 否定面（本轮的核心纪律）──────────────────────────────────────────
    def test_unknown_canonical_name_is_refused_not_guessed(self):
        report = self.pusher.push(
            _Result(metrics=[_point("gen_ai.tool.made.up.metric", 5, "1")])
        )
        self.assertEqual(report.pushed, 0)
        self.assertEqual(self.gateway.batches, [])
        self.assertEqual(report.rejected[0]["reason"], "UNKNOWN_INSTRUMENT")
        self.assertFalse(report.ok)

    def test_missing_value_is_refused_and_never_defaulted_to_zero(self):
        report = self.pusher.push(
            _Result(metrics=[_point("dify.request.count", None, "count")])
        )
        self.assertEqual(report.pushed, 0)
        self.assertEqual(report.rejected[0]["reason"], "MISSING_VALUE")
        self.assertIn("never defaulted to 0", report.rejected[0]["detail"])

    def test_unit_disagreement_is_loud_but_does_not_silently_convert(self):
        """LangChain 按秒导出、Dify 按毫秒导出同一个 canonical 名。

        本模块**不替它做决定**：照原单位推出去，同时把分歧报出来。
        """
        report = self.pusher.push(
            _Result(metrics=[_point("gen_ai.client.operation.duration", 1500.0, "ms")])
        )
        self.assertEqual(report.pushed, 1)
        self.assertEqual(self.gateway.batches[0]["points"][0]["unit"], "ms")
        self.assertTrue(any("unit='ms'" in w for w in report.warnings))
        self.assertTrue(any("'s'" in w for w in report.warnings))

    def test_two_units_for_one_name_in_a_batch_is_flagged(self):
        report = self.pusher.push(
            _Result(
                metrics=[
                    _point("gen_ai.client.operation.duration", 1500.0, "ms"),
                    _point("gen_ai.client.operation.duration", 1.5, "s"),
                ]
            )
        )
        self.assertEqual(report.pushed, 2)
        self.assertTrue(any("more than one unit" in w for w in report.warnings))

    def test_rejected_points_do_not_block_the_accepted_ones(self):
        report = self.pusher.push(
            _Result(
                metrics=[
                    _point("dify.request.count", 1, "count"),
                    _point("nope.not.declared", 1, "1"),
                    _point("gen_ai.client.token.usage", 9, "tok"),
                ]
            )
        )
        self.assertEqual(report.pushed, 2)
        self.assertEqual(len(report.rejected), 1)
        self.assertEqual(len(self.gateway.batches[0]["points"]), 2)

    # ── 单元归一 ─────────────────────────────────────────────────────────
    def test_unit_aliases(self):
        self.assertEqual(canonical_unit(None), "1")
        self.assertEqual(canonical_unit(""), "1")
        self.assertEqual(canonical_unit("count"), "1")
        self.assertEqual(canonical_unit("seconds"), "s")
        self.assertEqual(canonical_unit("TOK"), "tok")

    def test_instrument_table_covers_every_name_the_projectors_can_emit(self):
        """投影器能产的名字必须都在表里 —— 否则它们会被静默拒推。"""
        from dify_obs_exporter.feedback import QLT_COVERAGE, QLT_DOWN, QLT_UP
        from dify_obs_exporter.projector import (
            CANONICAL_DURATION,
            CANONICAL_TOKEN_USAGE,
            DIFY_REQUEST_COUNT,
        )

        emitted = {
            CANONICAL_DURATION,
            CANONICAL_TOKEN_USAGE,
            DIFY_REQUEST_COUNT,
            QLT_UP,
            QLT_DOWN,
            QLT_COVERAGE,
        }
        missing = emitted - set(INSTRUMENTS)
        self.assertEqual(missing, set(), f"这些名字会被拒推：{sorted(missing)}")

    def test_live_transport_is_explicitly_not_wired_yet(self):
        """真传输留 B-4；现在调用必须显式失败而不是假装成功。"""
        from dify_obs_exporter.otlp_push import connect

        gateway = connect("http://127.0.0.1:4318")
        with self.assertRaises((NotImplementedError, ImportError)):
            gateway.push([], service_name="x", resource={})


if __name__ == "__main__":
    unittest.main()
