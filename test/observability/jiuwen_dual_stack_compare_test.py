#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""`jiuwen_dual_stack_compare.py` 的判定力回归（P10 / N9-FE01、N9-FE02）。

证明的是**对比器能判红**，不是任何一次真实双栈运行通过：
* 正控：规范值一致、展示格式不同（千分位/货币符号/百分号 vs 比率/浮点）⇒ PASS；
* 负控：差一分、百分号单位写错、单位缺失（歧义）、null 与 0、排序交换、单侧缺字段、
  夹具摘要不符、单侧夹具 SHA 不符、超出展示噪声的舍入 ⇒ 各自给出预期理由码。

真实两栈 API+DOM（N9-FE03/FE04）必须有自有窗口，本文件不生成、也不代替那种证据。
跑法：python -X utf8 test/observability/jiuwen_dual_stack_compare_test.py
退出码：0 全绿；1 有失败。
"""

from __future__ import annotations

import copy
import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "test" / "observability"))

from jiuwen_dual_stack_compare import PASS, RED, compare, fixture_file_sha256, fixture_sha  # noqa: E402

FIXTURE_PATH = ROOT / "test" / "observability" / "fixtures" / "jiuwen_dual_stack_fixture.json"
FIXTURE = json.loads(FIXTURE_PATH.read_text(encoding="utf-8"))
SHA = fixture_sha(FIXTURE)
FILE_SHA = fixture_file_sha256(FIXTURE_PATH)


def legacy_side(**overrides):
    """What the 8080 stack renders: thousands separators, currency glyph, percent points."""
    side = {
        "stack": "legacy-8080",
        "fixtureSha256": SHA,
        "fixtureFileSha256": FILE_SHA,
        "sourceBound": True,
        "artifactSource": "release",
        "account": {"accountLabel": "储蓄卡（尾号8888）", "currency": "cny",
                    "balance": "12,345.67", "availableBalance": "¥12,000.00"},
        "risk": {"level": "R2", "assessmentNote": None},
        "products": [
            {"id": "P-001", "name": "稳健增利A", "currency": "CNY",
             "minAmount": "10,000.00", "annualRatePct": "3.25%", "annualRateUnit": "pct", "risk": "R2"},
            {"id": "P-002", "name": "现金管理B", "currency": "CNY",
             "minAmount": "1.00", "annualRatePct": "1.85%", "annualRateUnit": "pct", "risk": "R1"},
            {"id": "P-003", "name": "增强收益C", "currency": "CNY",
             "minAmount": "50,000.00", "annualRatePct": "4.10%", "annualRateUnit": "pct", "risk": "R3"},
        ],
    }
    side.update(overrides)
    return side


def jiuwen_side(**overrides):
    """What the Jiuwen stack returns: plain decimals and ratio-form rates."""
    side = {
        "stack": "jiuwen",
        "fixtureSha256": SHA,
        "fixtureFileSha256": FILE_SHA,
        "sourceBound": True,
        "artifactSource": "release",
        "account": {"accountLabel": "储蓄卡（尾号8888）", "currency": "CNY",
                    "balance": 12345.67, "availableBalance": "12000"},
        "risk": {"level": "R2", "assessmentNote": None},
        "products": [
            {"id": "P-001", "name": "稳健增利A", "currency": "CNY",
             "minAmount": "10000", "annualRatePct": 0.0325, "annualRateUnit": "ratio", "risk": "R2"},
            {"id": "P-002", "name": "现金管理B", "currency": "CNY",
             "minAmount": "1", "annualRatePct": 0.0185, "annualRateUnit": "ratio", "risk": "R1"},
            {"id": "P-003", "name": "增强收益C", "currency": "CNY",
             "minAmount": "50000", "annualRatePct": 0.041, "annualRateUnit": "ratio", "risk": "R3"},
        ],
    }
    side.update(overrides)
    return side


def run(legacy=None, jiuwen=None, fixture=None):
    return compare(fixture or copy.deepcopy(FIXTURE),
                   {"legacy": legacy_side() if legacy is None else legacy,
                    "jiuwen": jiuwen_side() if jiuwen is None else jiuwen})


def reasons(report):
    return [problem["reason"] for problem in report["problems"]]


class DualStackCompareTest(unittest.TestCase):

    def test_same_wrong_fixture_values_on_both_stacks_are_red(self):
        left, right = legacy_side(), jiuwen_side()
        left["account"]["balance"] = right["account"]["balance"] = "12800"
        self.assertEqual(RED, run(left, right)["verdict"])

    def test_duplicate_product_ids_on_both_stacks_are_red(self):
        left, right = legacy_side(), jiuwen_side()
        left["products"].append(copy.deepcopy(left["products"][0]))
        right["products"].append(copy.deepcopy(right["products"][0]))
        self.assertEqual(RED, run(left, right)["verdict"])

    def test_identical_values_with_different_display_formats_pass(self):
        report = run()
        self.assertEqual(PASS, report["verdict"], report["problems"])
        self.assertEqual(0, report["problemCount"])
        self.assertGreater(report["fieldsCompared"], 10)

    def test_one_cent_difference_is_red(self):
        side = jiuwen_side()
        side["account"]["balance"] = "12345.66"
        report = run(jiuwen=side)
        self.assertEqual(RED, report["verdict"])
        self.assertIn("VALUE_MISMATCH", reasons(report))
        hit = [p for p in report["problems"] if p["field"] == "account.balance"][0]
        self.assertEqual("12,345.67", hit["legacy"])
        self.assertEqual("12345.66", hit["jiuwen"])

    def test_percent_unit_error_is_red(self):
        side = jiuwen_side()
        # ratio value but declared as pct: the 100x error must not be swallowed
        side["products"][0]["annualRateUnit"] = "pct"
        report = run(jiuwen=side)
        self.assertEqual(RED, report["verdict"])
        self.assertIn("VALUE_MISMATCH", reasons(report))

    def test_missing_rate_unit_is_ambiguous_not_passed(self):
        side = jiuwen_side()
        side["products"][0].pop("annualRateUnit")
        report = run(jiuwen=side)
        self.assertEqual(RED, report["verdict"])
        self.assertIn("AMBIGUOUS_UNIT", reasons(report))

    def test_null_against_zero_is_red(self):
        side = jiuwen_side()
        side["account"]["availableBalance"] = "0"
        legacy = legacy_side()
        legacy["account"]["availableBalance"] = None
        report = run(legacy=legacy, jiuwen=side)
        self.assertEqual(RED, report["verdict"])
        self.assertIn("NULL_VS_ZERO", reasons(report))

    def test_product_order_swap_is_red(self):
        side = jiuwen_side()
        side["products"] = list(reversed(side["products"]))
        report = run(jiuwen=side)
        self.assertEqual(RED, report["verdict"])
        self.assertIn("ORDER_MISMATCH", reasons(report))

    def test_field_missing_on_one_side_is_red(self):
        side = jiuwen_side()
        side["risk"].pop("assessmentNote")
        report = run(jiuwen=side)
        self.assertEqual(RED, report["verdict"])
        self.assertIn("FIELD_ONLY_ON_LEGACY", reasons(report))

    def test_fixture_digest_mismatch_blocks_comparison(self):
        fixture = copy.deepcopy(FIXTURE)
        fixture["account"]["balance"] = "99999.99"  # tampered body, stale digest
        report = run(fixture=fixture)
        self.assertEqual(RED, report["verdict"])
        self.assertEqual(["FIXTURE_DIGEST_MISMATCH"], reasons(report))

    def test_side_claiming_another_fixture_is_red(self):
        side = jiuwen_side()
        side["fixtureSha256"] = "0" * 64
        report = run(jiuwen=side)
        self.assertEqual(RED, report["verdict"])
        self.assertIn("SIDE_FIXTURE_MISMATCH", reasons(report))

    def test_rounding_within_display_noise_passes_but_real_difference_fails(self):
        ok = jiuwen_side()
        ok["account"]["balance"] = "12345.6700"
        self.assertEqual(PASS, run(jiuwen=ok)["verdict"])

        off = jiuwen_side()
        off["account"]["balance"] = "12345.671"
        self.assertEqual(RED, run(jiuwen=off)["verdict"])

    def test_unparseable_amount_is_reported_not_treated_as_equal(self):
        side = jiuwen_side()
        side["account"]["balance"] = "约一万二"
        report = run(jiuwen=side)
        self.assertEqual(RED, report["verdict"])
        self.assertIn("UNPARSEABLE_AMOUNT", reasons(report))

    def test_cli_exit_codes(self):
        script = ROOT / "test" / "observability" / "jiuwen_dual_stack_compare.py"
        fixture_path = ROOT / "test" / "observability" / "fixtures" / "jiuwen_dual_stack_fixture.json"
        with tempfile.TemporaryDirectory() as tmp:
            legacy_path = Path(tmp) / "legacy.json"
            jiuwen_path = Path(tmp) / "jiuwen.json"
            legacy_path.write_text(json.dumps(legacy_side(), ensure_ascii=False), encoding="utf-8")
            jiuwen_path.write_text(json.dumps(jiuwen_side(), ensure_ascii=False), encoding="utf-8")
            base = [sys.executable, "-X", "utf8", str(script), "--fixture", str(fixture_path),
                    "--legacy", str(legacy_path), "--jiuwen", str(jiuwen_path)]

            ok = subprocess.run(base, capture_output=True, text=True)
            self.assertEqual(0, ok.returncode, ok.stderr[-600:])
            self.assertEqual(PASS, json.loads(ok.stdout)["verdict"])

            broken = jiuwen_side()
            broken["account"]["balance"] = "12345.66"
            jiuwen_path.write_text(json.dumps(broken, ensure_ascii=False), encoding="utf-8")
            red = subprocess.run(base, capture_output=True, text=True)
            self.assertEqual(1, red.returncode, red.stderr[-600:])
            self.assertEqual(RED, json.loads(red.stdout)["verdict"])

            missing = subprocess.run(base[:-1] + [str(Path(tmp) / "absent.json")],
                                     capture_output=True, text=True)
            self.assertEqual(2, missing.returncode)


if __name__ == "__main__":
    unittest.main(verbosity=2)
