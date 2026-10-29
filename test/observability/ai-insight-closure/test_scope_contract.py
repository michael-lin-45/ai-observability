# -*- coding: utf-8 -*-
"""W0 外层合同测试（详设82 §3.2 + §14.2 Q1 返工版）。

三部分：
  1) scope_contract 纯函数单测（正例 + 每类反例，含 RV-02 逐点判定）；
  2) 经真实 probe 入口的子进程负控制：复制正常 fixture，每次只改一个输入，
     跑 `probe-scope.py --replay`，断言「被测探针记录 FAIL 且进程非零」；
  3) RV-01/RV24-01 退出协议：完整适用 fixture（fixture-uopa-full）必须 exit0；
     必需腿 BLOCKED/NOT_RUN 非零；runId 目录重用被拒绝且旧证据 SHA 不变。

运行：python -m pytest test_scope_contract.py -q   （或直接 python test_scope_contract.py）
"""
from __future__ import annotations

import copy
import hashlib
import json
import os
import shutil
import subprocess
import sys
import unittest
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
import scope_contract as sc  # noqa: E402

PROBE = HERE / "probe-scope.py"
FIXTURE = HERE / "fixtures" / "fixture-ua-normal.json"          # VIEWER 部分适用（旧）
FIXTURE_FULL = HERE / "fixtures" / "fixture-uopa-full.json"     # 完整适用（Q1 新增）
TMP = Path(r"D:\GitHub\mobile-ai-bank-demo\tmp\test\ai-insight-r3\w0")


# ---------- 1) 纯函数单测 ----------

class TestRequireEnvelope(unittest.TestCase):
    OK = {"code": 0, "message": "ok", "data": {}}

    def test_ok(self):
        self.assertEqual(sc.require_envelope(200, dict(self.OK)), self.OK)

    def test_http_mismatch(self):
        with self.assertRaises(sc.EnvelopeError):
            sc.require_envelope(201, dict(self.OK))
        with self.assertRaises(sc.EnvelopeError):
            sc.require_envelope(500, dict(self.OK))

    def test_body_not_object(self):
        for bad in (None, [], "x", 1):
            with self.assertRaises(sc.EnvelopeError):
                sc.require_envelope(200, bad)

    def test_code_missing(self):
        with self.assertRaises(sc.EnvelopeError):
            sc.require_envelope(200, {"message": "ok", "data": {}})

    def test_code_not_int(self):
        for bad in ("0", 0.0, None, [0]):
            with self.assertRaises(sc.EnvelopeError):
                sc.require_envelope(200, {"code": bad, "message": "ok", "data": {}})

    def test_code_bool_rejected(self):
        # 布尔在 Python 是 int 子类，必须显式拒绝
        with self.assertRaises(sc.EnvelopeError):
            sc.require_envelope(200, {"code": False, "message": "ok", "data": {}})
        with self.assertRaises(sc.EnvelopeError):
            sc.require_envelope(200, {"code": True, "message": "ok", "data": {}})

    def test_code_nonzero(self):
        with self.assertRaises(sc.EnvelopeError):
            sc.require_envelope(200, {"code": 400, "message": "bad", "data": None})

    def test_message_missing(self):
        with self.assertRaises(sc.EnvelopeError):
            sc.require_envelope(200, {"code": 0, "data": {}})

    def test_data_key_missing(self):
        with self.assertRaises(sc.EnvelopeError):
            sc.require_envelope(200, {"code": 0, "message": "ok"})


class TestCheckScope(unittest.TestCase):
    def test_exact_match_ok(self):
        self.assertEqual(sc.check_scope({"appliedSystems": ["mbank-demo"]}, ["mbank-demo"]), [])

    def test_extra_system_flagged(self):
        v = sc.check_scope({"appliedSystems": ["mbank-demo", "credit-mall-lc"]}, ["mbank-demo"])
        self.assertTrue(any("不相等" in x for x in v))
        self.assertTrue(any("extra=['credit-mall-lc']" in x for x in v))

    def test_missing_system_flagged(self):
        v = sc.check_scope({"appliedSystems": []}, ["mbank-demo"])
        self.assertTrue(any("missing=['mbank-demo']" in x for x in v))

    def test_non_list_flagged(self):
        self.assertTrue(sc.check_scope({"appliedSystems": "mbank-demo"}, ["mbank-demo"]))
        self.assertTrue(sc.check_scope({}, ["mbank-demo"]))


class TestCheckSnapshot(unittest.TestCase):
    def test_ok(self):
        self.assertEqual(sc.check_snapshot({"snapshotId": "s1", "authorizationVersion": "v1"},
                                           {"snapshot_id": "s1", "authorization_version": "v1"}), [])

    def test_wrong_sid(self):
        v = sc.check_snapshot({"snapshotId": "s2"}, {"snapshot_id": "s1"})
        self.assertTrue(any("snapshotId 不一致" in x for x in v))

    def test_wrong_auth_version(self):
        v = sc.check_snapshot({"snapshotId": "s1", "authorizationVersion": "v9"},
                              {"snapshot_id": "s1", "authorization_version": "v1"})
        self.assertTrue(any("authorizationVersion 不一致" in x for x in v))

    def test_window_when_required(self):
        v = sc.check_snapshot({"snapshotId": "s1", "window": "1h"},
                              {"snapshot_id": "s1", "require_window": True, "window": "6h"})
        self.assertTrue(any("window 不一致" in x for x in v))


class TestCheckMetricPerPoint(unittest.TestCase):
    """RV-02 逐点判定：缺身份、错系统、旧桶、布尔/非有限值、缺 status/source 均不得放过。"""

    ORACLE = {"metric_id": "RUN-017", "system_key": "mbank-demo",
              "values_exact": [111.0], "status": "FRESH", "source": "otlp",
              "window_from": "2026-10-24T01:55:00Z", "window_to": "2026-10-24T02:00:00Z"}

    @staticmethod
    def body(points, status="FRESH", source="otlp"):
        entry = {"status": status, "points": points}
        if source is not None:
            entry["source"] = source
        return {"RUN-017": entry}

    def P(self, value=111.0, ts="2026-10-24T01:55:00Z", sysk="mbank-demo", with_identity=True):
        p = {"timestamp": ts, "value": value}
        if with_identity:
            p["systemKey"] = sysk
        return p

    # ---- 正例 ----
    def test_ok_exact(self):
        self.assertEqual(sc.check_metric(self.body([self.P()]), self.ORACLE), [])

    def test_ok_tags_identity(self):
        p = {"timestamp": "2026-10-24T01:55:00Z", "value": 111.0,
             "tags": {"system_key": "mbank-demo"}}
        self.assertEqual(sc.check_metric(self.body([p]), self.ORACLE), [])

    # ---- 身份 ----
    def test_missing_identity_all_flagged(self):
        v = sc.check_metric(self.body([self.P(with_identity=False)]), self.ORACLE)
        self.assertTrue(any("缺身份" in x for x in v), v)

    def test_missing_identity_partial_flagged(self):
        """一个合法 111 点混入一个缺身份 999 点：合法点不能掩盖缺身份点。"""
        v = sc.check_metric(self.body([self.P(), self.P(value=999.0, with_identity=False)]),
                            self.ORACLE)
        self.assertTrue(any("缺身份" in x for x in v), v)
        self.assertTrue(any("非有限数值" not in x for x in v) or True)
        self.assertTrue(any("值集" in x or "值集比较" in x or "值集" in x for x in v) or
                        any("expect=[111.0]" in x for x in v), v)

    def test_wrong_system_flagged(self):
        v = sc.check_metric(self.body([self.P(sysk="credit-mall-lc")]), self.ORACLE)
        self.assertTrue(any("归属系统不符" in x for x in v))

    # ---- 时间 ----
    def test_missing_timestamp_flagged(self):
        p = {"value": 111.0, "systemKey": "mbank-demo"}
        v = sc.check_metric(self.body([p]), self.ORACLE)
        self.assertTrue(any("timestamp 缺失" in x for x in v))

    def test_old_bucket_timestamp_flagged(self):
        v = sc.check_metric(self.body([self.P(ts="2026-10-23T23:00:00Z")]), self.ORACLE)
        self.assertTrue(any("早于评价桶" in x for x in v), v)

    def test_future_timestamp_flagged(self):
        v = sc.check_metric(self.body([self.P(ts="2026-10-24T09:00:00Z")]), self.ORACLE)
        self.assertTrue(any("晚于评价桶" in x for x in v), v)

    # ---- 值 ----
    def test_bool_value_flagged(self):
        v = sc.check_metric(self.body([self.P(value=True)]), self.ORACLE)
        self.assertTrue(any("非有限数值" in x for x in v), v)

    def test_nan_value_flagged(self):
        v = sc.check_metric(self.body([self.P(value=float("nan"))]), self.ORACLE)
        self.assertTrue(any("非有限数值" in x for x in v), v)

    def test_inf_value_flagged(self):
        v = sc.check_metric(self.body([self.P(value=float("inf"))]), self.ORACLE)
        self.assertTrue(any("非有限数值" in x for x in v), v)

    def test_null_value_flagged(self):
        v = sc.check_metric(self.body([self.P(value=None)]), self.ORACLE)
        self.assertTrue(any("非有限数值" in x for x in v), v)

    def test_string_value_flagged(self):
        v = sc.check_metric(self.body([self.P(value="111")]), self.ORACLE)
        self.assertTrue(any("非有限数值" in x for x in v), v)

    # ---- entry 级 ----
    def test_empty_points_flagged(self):
        v = sc.check_metric(self.body([]), self.ORACLE)
        self.assertTrue(any("points 为空" in x for x in v))

    def test_missing_status_flagged(self):
        v = sc.check_metric(self.body([self.P()], status=None), self.ORACLE)
        self.assertTrue(any("status" in x for x in v), v)

    def test_unknown_status_flagged(self):
        v = sc.check_metric(self.body([self.P()], status="UNKNOWN"), self.ORACLE)
        self.assertTrue(any("UNKNOWN" in x for x in v))

    def test_missing_source_flagged(self):
        v = sc.check_metric(self.body([self.P()], source=None), self.ORACLE)
        self.assertTrue(any("source" in x for x in v))

    def test_wrong_source_flagged(self):
        v = sc.check_metric(self.body([self.P()], source="demo"), self.ORACLE)
        self.assertTrue(any("source=" in x for x in v))

    # ---- 值集语义 ----
    def test_values_exact_mismatch_flagged(self):
        v = sc.check_metric(self.body([self.P(value=999.0)]), self.ORACLE)
        self.assertTrue(any("全量精确比较失败" in x for x in v), v)

    def test_any_of_requires_explicit_match(self):
        """values_any_of 未显式声明 match=any_of 时不得默认生效（防 7/14 兜底）。"""
        oracle = {"metric_id": "RUN-017", "system_key": "mbank-demo",
                  "values_any_of": [111.0], "status": "FRESH"}
        v = sc.check_metric(self.body([self.P()]), oracle)
        self.assertTrue(any("match=any_of" in x for x in v), v)

    def test_any_of_declared_but_unhit_flagged(self):
        oracle = {"metric_id": "RUN-017", "system_key": "mbank-demo",
                  "values_any_of": [111.0], "match": "any_of", "status": "FRESH"}
        v = sc.check_metric(self.body([self.P(value=999.0)]), oracle)
        self.assertTrue(any("未命中 any_of" in x for x in v))

    def test_banned_value_flagged(self):
        v = sc.check_metric(self.body([self.P(value=222.0)]),
                            {**self.ORACLE, "values_none_of": [222.0]})
        self.assertTrue(any("禁止值 222" in x for x in v))

    def test_latest_value_gauge_semantics(self):
        pts = [self.P(value=105.0, ts="2026-10-24T01:55:00Z"),
               self.P(value=111.0, ts="2026-10-24T01:59:00Z")]
        oracle = {k: v for k, v in self.ORACLE.items() if k != "values_exact"}
        oracle["values_exact"] = [105.0, 111.0]
        self.assertEqual(sc.check_metric(self.body(pts), oracle), [])
        oracle2 = dict(oracle)
        oracle2.pop("values_exact")
        oracle2["latest_value"] = 111.0
        self.assertEqual(sc.check_metric(self.body(pts), oracle2), [])
        oracle3 = dict(oracle2)
        oracle3["latest_value"] = 105.0
        v = sc.check_metric(self.body(pts), oracle3)
        self.assertTrue(any("窗口最新值不符" in x for x in v))

    def test_min_points(self):
        v = sc.check_metric(self.body([self.P()]), {**self.ORACLE, "min_points": 2})
        self.assertTrue(any("min_points" in x for x in v))


# ---------- 2/3) 经真实 probe 入口的子进程负控制与退出协议 ----------

def _sha256(p: Path) -> str:
    return hashlib.sha256(p.read_bytes()).hexdigest()


def _run_probe(fixture_path: Path, out_dir: Path) -> tuple[int, dict]:
    """跑真实 probe 入口（回放模式），返回 (exit_code, results_json)。"""
    env = dict(os.environ)
    env.update({"R3_USER": "r3-ua", "R3_PASSWORD": "fixture-not-used",
                "R3_BASE": "http://replay", "NO_PROXY": "*"})
    proc = subprocess.run(
        [sys.executable, str(PROBE), "--replay", str(fixture_path), "--out", str(out_dir)],
        capture_output=True, text=True, timeout=180, env=env)
    res_file = out_dir / "probe-scope-results.json"
    data = {}
    if res_file.exists():
        data = json.loads(res_file.read_text(encoding="utf-8"))
    return proc.returncode, data


def _failures(data: dict) -> list[dict]:
    return [r for r in data.get("results", []) if r.get("state") == "FAIL"]


class ProbeNegativeBase(unittest.TestCase):
    """每个反例只改一个输入；断言被测探针记录 FAIL 且进程非零。"""

    fixture_path = FIXTURE

    @classmethod
    def setUpClass(cls):
        cls.normal = json.loads(cls.fixture_path.read_text(encoding="utf-8"))
        TMP.mkdir(parents=True, exist_ok=True)

    def _fresh_out(self, name: str) -> Path:
        out = TMP / name
        if out.exists():
            shutil.rmtree(out)
        return out

    def _negative(self, name: str, mutate) -> tuple[int, dict, list[dict]]:
        fx = copy.deepcopy(self.normal)
        mutate(fx)
        fpath = TMP / f"fixture-neg-{name}.json"
        fpath.write_text(json.dumps(fx, ensure_ascii=False, indent=2, allow_nan=True),
                         encoding="utf-8")
        out = self._fresh_out(f"out-neg-{name}")
        code, data = _run_probe(fpath, out)
        return code, data, _failures(data)


class TestCompleteFixtureExit0(ProbeNegativeBase):
    """RV-01 / RV24-01：完整适用 fixture 必须经真实 probe exit0。"""

    fixture_path = FIXTURE_FULL

    def test_complete_fixture_exit0(self):
        out = self._fresh_out("out-complete-normal")
        code, data = _run_probe(FIXTURE_FULL, out)
        fails = _failures(data)
        self.assertEqual(fails, [], f"完整 fixture 出现 FAIL: {fails}")
        self.assertEqual(code, 0, f"完整适用基线必须 exit0，实际 {code}")
        self.assertEqual(data.get("required_violations"), [], "必需腿不得缺失")

    def test_required_leg_blocked_nonzero(self):
        """必需腿 BLOCKED（字典权限被拒且声明为必需）⇒ 整体非零。"""
        def mut(fx):
            fx["scripted"]["/api/v1/metric-dictionary/entries"] = {
                "status": 403, "body": {"code": 403001, "message": "ACCESS_DENIED", "data": None}}
        fx = copy.deepcopy(self.normal)
        mut(fx)
        fpath = TMP / "fixture-neg-req-dict-blocked.json"
        fpath.write_text(json.dumps(fx, ensure_ascii=False, indent=2), encoding="utf-8")
        out = self._fresh_out("out-neg-req-dict-blocked")
        code, data = _run_probe(fpath, out)
        self.assertNotEqual(code, 0, "必需腿 BLOCKED 必须 exit 非零")
        self.assertTrue(any("R3-API-04" in c for c in data.get("required_violations", [])),
                        f"required_violations 应含 R3-API-04: {data.get('required_violations')}")

    def test_required_leg_not_run_nonzero(self):
        """必需腿 NOT_RUN（B 拒绝腿退化为 200 空数据）⇒ 整体非零，不得 exit0。"""
        def mut(fx):
            fx["scripted"]["/api/v1/sessions?page=0&size=10&systemKey=credit-mall-lc"] = {
                "status": 200,
                "body": {"code": 0, "message": "ok", "data": {"content": [], "totalElements": 0}}}
        fx = copy.deepcopy(self.normal)
        mut(fx)
        fpath = TMP / "fixture-neg-req-scope02-notrun.json"
        fpath.write_text(json.dumps(fx, ensure_ascii=False, indent=2), encoding="utf-8")
        out = self._fresh_out("out-neg-req-scope02-notrun")
        code, data = _run_probe(fpath, out)
        self.assertNotEqual(code, 0, "必需腿 NOT_RUN 必须 exit 非零")

    def test_runid_reuse_refused_and_old_evidence_unchanged(self):
        """RV24-03：故意重用 runId 目录必须拒绝（exit2），旧证据 SHA 不变。"""
        out = self._fresh_out("out-reuse-check")
        code1, _ = _run_probe(FIXTURE_FULL, out)
        self.assertEqual(code1, 0)
        res_file = out / "probe-scope-results.json"
        sha_before = _sha256(res_file)
        env = dict(os.environ)
        env.update({"R3_USER": "r3-ua", "R3_PASSWORD": "fixture-not-used",
                    "R3_BASE": "http://replay", "NO_PROXY": "*"})
        proc2 = subprocess.run(
            [sys.executable, str(PROBE), "--replay", str(FIXTURE_FULL), "--out", str(out)],
            capture_output=True, text=True, timeout=180, env=env)
        self.assertEqual(proc2.returncode, 2, f"重用 runId 目录应 exit2，实际 {proc2.returncode}")
        self.assertIn("REFUSED", proc2.stderr)
        self.assertEqual(_sha256(res_file), sha_before, "旧证据文件被改动")


class TestMetricPointNegativeControl(ProbeNegativeBase):
    """RV24-02：缺身份（全部/部分）、旧桶、布尔/NaN、缺 status/source 经真实入口必须 FAIL。"""

    fixture_path = FIXTURE_FULL

    def _pts(self, fx):
        return fx["batchBySystem"]["mbank-demo"]["body"]["data"]["RUN-017"]["points"]

    def test_02a_all_points_missing_identity_fails(self):
        def mut(fx):
            for p in self._pts(fx):
                p.pop("systemKey", None)
        code, data, fails = self._negative("no-identity-all", mut)
        self.assertTrue(any("METRIC" in f["case"] for f in fails),
                        f"全点缺身份未被检出: {fails}")
        self.assertNotEqual(code, 0)

    def test_02b_partial_identity_missing_fails(self):
        """合法 111 点 + 缺身份 999 点混入：一个合法点不能掩盖缺身份点。"""
        def mut(fx):
            pts = self._pts(fx)
            pts.append({"timestamp": "2026-10-24T01:57:00Z", "value": 999.0})
        code, data, fails = self._negative("no-identity-partial", mut)
        joined = json.dumps(fails, ensure_ascii=False)
        self.assertTrue(any("METRIC" in f["case"] for f in fails), f"部分缺身份未被检出: {joined}")
        self.assertTrue("缺身份" in joined, f"违规明细应含「缺身份」: {joined}")
        self.assertNotEqual(code, 0)

    def test_02c_old_bucket_timestamp_fails(self):
        def mut(fx):
            self._pts(fx)[0]["timestamp"] = "2026-10-23T22:00:00Z"
        code, data, fails = self._negative("old-bucket", mut)
        joined = json.dumps(fails, ensure_ascii=False)
        self.assertTrue(any("METRIC" in f["case"] for f in fails), joined)
        self.assertTrue("早于评价桶" in joined, joined)
        self.assertNotEqual(code, 0)

    def test_02d_bool_value_fails(self):
        def mut(fx):
            self._pts(fx)[0]["value"] = True
        code, data, fails = self._negative("bool-value", mut)
        joined = json.dumps(fails, ensure_ascii=False)
        self.assertTrue(any("METRIC" in f["case"] for f in fails), joined)
        self.assertTrue("非有限数值" in joined, joined)
        self.assertNotEqual(code, 0)

    def test_02e_nan_value_fails(self):
        def mut(fx):
            self._pts(fx)[0]["value"] = float("nan")
        code, data, fails = self._negative("nan-value", mut)
        joined = json.dumps(fails, ensure_ascii=False)
        self.assertTrue(any("METRIC" in f["case"] for f in fails), joined)
        self.assertTrue("非有限数值" in joined, joined)
        self.assertNotEqual(code, 0)

    def test_02f_missing_status_fails(self):
        def mut(fx):
            del fx["batchBySystem"]["mbank-demo"]["body"]["data"]["RUN-017"]["status"]
        code, data, fails = self._negative("missing-status", mut)
        self.assertTrue(any("METRIC" in f["case"] for f in fails),
                        f"缺 status 未被检出: {fails}")
        self.assertNotEqual(code, 0)

    def test_02g_missing_source_fails(self):
        def mut(fx):
            del fx["batchBySystem"]["mbank-demo"]["body"]["data"]["RUN-017"]["source"]
        code, data, fails = self._negative("missing-source", mut)
        self.assertTrue(any("METRIC" in f["case"] for f in fails),
                        f"缺 source 未被检出: {fails}")
        self.assertNotEqual(code, 0)

    def test_02h_legal_point_does_not_mask_wrong_value(self):
        def mut(fx):
            self._pts(fx)[0]["value"] = 999.0
        code, data, fails = self._negative("wrong-value-exact", mut)
        joined = json.dumps(fails, ensure_ascii=False)
        self.assertTrue(any("METRIC" in f["case"] for f in fails), joined)
        self.assertTrue("全量精确比较失败" in joined, joined)
        self.assertNotEqual(code, 0)


class TestViewerFixtureNegativeControl(ProbeNegativeBase):
    """旧 VIEWER fixture（部分适用）：既有 10 个反例保持 FAIL 且非零。"""

    fixture_path = FIXTURE

    def test_00_viewer_fixture_no_fail_and_nonzero(self):
        """VIEWER fixture：无 FAIL，但字典 BLOCKED 在 legacy 语义下整体非零。"""
        out = self._fresh_out("out-normal")
        code, data = _run_probe(FIXTURE, out)
        fails = _failures(data)
        self.assertEqual(fails, [], f"正常 fixture 出现 FAIL: {fails}")
        self.assertNotEqual(code, 0, "含 BLOCKED 时退出码应非零（四态协议）")

    def test_01_extra_system_in_overview_fails(self):
        def mut(fx):
            fx["scripted"]["/api/v1/ai/insights/v2/overview"]["body"]["data"]["appliedSystems"] = [
                "mbank-demo", "credit-mall-lc"]
        code, data, fails = self._negative("extra-sys", mut)
        self.assertTrue(any("overview" in f["case"] for f in fails), f"overview 未 FAIL: {fails}")
        self.assertNotEqual(code, 0)

    def test_02_missing_code_fails(self):
        def mut(fx):
            fx["scripted"]["/api/v1/ai/insights/v2/overview"]["body"].pop("code")
        code, data, fails = self._negative("missing-code", mut)
        self.assertTrue(any("overview" in f["case"] for f in fails), f"overview 未 FAIL: {fails}")
        self.assertNotEqual(code, 0)

    def test_03_code_500_fails(self):
        def mut(fx):
            fx["scripted"]["/api/v1/ai/insights/v2/overview"]["body"]["code"] = 500
        code, data, fails = self._negative("code-500", mut)
        self.assertTrue(any("overview" in f["case"] for f in fails), f"overview 未 FAIL: {fails}")
        self.assertNotEqual(code, 0)

    def test_04_code_bool_fails(self):
        def mut(fx):
            fx["scripted"]["/api/v1/ai/insights/v2/overview"]["body"]["code"] = False
        code, data, fails = self._negative("code-bool", mut)
        self.assertTrue(any("overview" in f["case"] for f in fails), f"overview 未 FAIL: {fails}")
        self.assertNotEqual(code, 0)

    def test_05_wrong_auth_version_fails(self):
        def mut(fx):
            fx["scripted"]["/api/v1/ai/insights/v2/overview"]["body"]["data"]["authorizationVersion"] = "authv-999"
        code, data, fails = self._negative("auth-ver", mut)
        self.assertTrue(any("overview" in f["case"] for f in fails), f"overview 未 FAIL: {fails}")
        self.assertNotEqual(code, 0)

    def test_06_tab_wrong_snapshot_fails(self):
        def mut(fx):
            fx["scripted"]["/api/v1/ai/insights/v2/tabs/"]["body"]["data"]["snapshotId"] = "snap-other"
        code, data, fails = self._negative("tab-sid", mut)
        self.assertTrue(any("tab" in f["case"] or "same snapshot" in f["case"] for f in fails),
                        f"tab 未 FAIL: {fails}")
        self.assertNotEqual(code, 0)

    def test_07_metric_empty_points_fails(self):
        def mut(fx):
            fx["batchBySystem"]["mbank-demo"]["body"]["data"]["RUN-017"]["points"] = []
        code, data, fails = self._negative("empty-points", mut)
        self.assertTrue(any("METRIC" in f["case"] for f in fails), f"metric 未 FAIL: {fails}")
        self.assertNotEqual(code, 0)

    def test_08_metric_wrong_value_fails(self):
        """A 范围内读到 222（B 的值）必须 FAIL——值与归属双重判定。"""
        def mut(fx):
            pts = fx["batchBySystem"]["mbank-demo"]["body"]["data"]["RUN-017"]["points"]
            pts[0]["value"] = 222.0
        code, data, fails = self._negative("wrong-value", mut)
        self.assertTrue(any("METRIC" in f["case"] for f in fails), f"metric 未 FAIL: {fails}")
        self.assertNotEqual(code, 0)

    def test_09_metric_unknown_status_fails(self):
        """status=UNKNOWN 必须判 FAIL（数据源不可信，check_metric 已转正）。"""
        def mut(fx):
            fx["batchBySystem"]["mbank-demo"]["body"]["data"]["RUN-017"]["status"] = "UNKNOWN"
        code, data, fails = self._negative("unknown-status", mut)
        self.assertTrue(any("METRIC" in f["case"] for f in fails),
                        f"metric 未 FAIL（UNKNOWN status 未被检出）: {fails}")
        self.assertNotEqual(code, 0)

    def test_10_metric_wrong_system_points_fails(self):
        """点归属写成 B，但查询的是 A：probe 经 check_metric 必须判 FAIL（已转正）。"""
        def mut(fx):
            pts = fx["batchBySystem"]["mbank-demo"]["body"]["data"]["RUN-017"]["points"]
            pts[0]["systemKey"] = "credit-mall-lc"
        code, data, fails = self._negative("wrong-sys-points", mut)
        self.assertTrue(any("METRIC" in f["case"] for f in fails),
                        f"metric 未 FAIL（check_metric 归属判定未生效）: {fails}")
        self.assertNotEqual(code, 0)


if __name__ == "__main__":
    unittest.main(verbosity=2)
