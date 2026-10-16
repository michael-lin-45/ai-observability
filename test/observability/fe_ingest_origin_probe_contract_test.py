"""fe_ingest_origin_probe 的离线合同测试（合成计划 §5-①）。

只测纯函数：判定逻辑必须能在平台不在线时被证明，探针脚本自己负责现场取数。
反向样本与「空输入不得算绿」按 [[E2E 判据要能咬人]] 写。
"""
import json
import os
import sys
import unittest

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__))))

import fe_ingest_origin_probe as probe  # noqa: E402


class CheckBrowserOriginTest(unittest.TestCase):
    """判据①：浏览器带自身 Origin 的埋点，经同源代理必须真的落到平台。"""

    def test_accepted_202_is_pass(self):
        ok, reason = probe.check_browser_origin(
            202, json.dumps({"code": 0, "message": "accepted"}))
        self.assertTrue(ok, reason)

    def test_duplicate_200_is_pass(self):
        ok, reason = probe.check_browser_origin(
            200, json.dumps({"code": 0, "message": "duplicate"}))
        self.assertTrue(ok, reason)

    def test_403_is_fail_and_names_cors(self):
        ok, reason = probe.check_browser_origin(403, "Invalid CORS request")
        self.assertFalse(ok)
        self.assertIn("403", reason)

    def test_400_body_validation_is_fail(self):
        ok, reason = probe.check_browser_origin(
            400, json.dumps({"code": 40001, "message": "event_id is required"}))
        self.assertFalse(ok)
        self.assertIn("40001", reason)

    def test_envelope_code_nonzero_is_fail(self):
        ok, reason = probe.check_browser_origin(
            200, json.dumps({"code": 500, "message": "boom"}))
        self.assertFalse(ok)

    def test_missing_response_is_never_a_pass(self):
        for status, text in ((None, None), (0, ""), (202, None)):
            ok, _reason = probe.check_browser_origin(status, text)
            self.assertFalse(ok, (status, text))


class CheckForeignOriginGuardTest(unittest.TestCase):
    """判据②反向控制：不能为了绿灯把平台自身的来源守卫关掉。"""

    def test_foreign_origin_403_is_pass(self):
        ok, reason = probe.check_foreign_origin_guard(403)
        self.assertTrue(ok, reason)

    def test_foreign_origin_200_means_guard_disabled(self):
        ok, reason = probe.check_foreign_origin_guard(200)
        self.assertFalse(ok)
        self.assertIn("守卫", reason)

    def test_foreign_origin_missing_is_fail(self):
        ok, _reason = probe.check_foreign_origin_guard(None)
        self.assertFalse(ok)


class CheckNoOriginBaselineTest(unittest.TestCase):
    """判据③：不带 Origin 的机器请求必须本来就通——用来把「只有浏览器路径坏」与
    「整条写路径坏」区分开，这是这次 403 归因的关键对照。"""

    def test_no_origin_202_is_pass(self):
        ok, reason = probe.check_no_origin_baseline(202)
        self.assertTrue(ok, reason)

    def test_no_origin_403_is_fail(self):
        ok, reason = probe.check_no_origin_baseline(403)
        self.assertFalse(ok)
        self.assertIn("整条写路径", reason)

    def test_no_origin_missing_is_fail(self):
        ok, _reason = probe.check_no_origin_baseline(None)
        self.assertFalse(ok)


class BuildProbeBodyTest(unittest.TestCase):
    def test_body_satisfies_public_validator(self):
        body = probe.build_probe_body("evt-probe-x")
        self.assertEqual(body["eventId"], "evt-probe-x")
        self.assertEqual(body["eventType"], "mbank_page_view")
        self.assertTrue(body["page"], "mbank_page_view 必须带 page")
        self.assertTrue(body["sessionId"].startswith("probe-cors-"))
        self.assertNotIn("unknown_field", body)


class SummarizeTest(unittest.TestCase):
    def test_all_pass_only_when_every_leg_passes(self):
        rows = [("a", True, "ok"), ("b", True, "ok")]
        self.assertTrue(probe.summarize(rows))
        rows.append(("c", False, "403"))
        self.assertFalse(probe.summarize(rows))

    def test_empty_rows_is_not_pass(self):
        self.assertFalse(probe.summarize([]))


if __name__ == "__main__":
    unittest.main()
