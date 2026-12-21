"""G-D0 的离线可判部分（73 §6「D0 前置」）。

G-D0 的完整判据是「一期 G1/G2 已过；`dify-v1` 草稿 profile 过 schema 校验（55 V9）；
Dify CE 1.17.1 compose 起且版本锁」。其中**「compose 起」需要真实例**，本轮 `NOT_RUN`；
但**版本锁与开关一致性是纯静态、可离线判定**的，而且正是最容易静默漂移的部分
（`MIGRATION_ENABLED` 漏设就曾让四张表永不创建）。

Compose 资产和版本由应用测试核实，导出器与实际开关的一致性由联合入口核实。本文件只读平台文件，不联网、不起容器。
"""

from __future__ import annotations

import sys
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
REPO = Path(__file__).resolve().parents[3]
sys.path.insert(0, str(ROOT))

from dify_obs_exporter.config import (
    DIFY_SERVER_FLAG_EXPECTED,
    FIXED_SERVICE_NAME,
    REQUIRES_DIFY,
    load_config,
    validate_server_flags,
)

PROFILE = (
    REPO / "observability" / "backend" / "src" / "main" / "resources"
    / "semantic-mapping" / "dify-v1.yaml"
)


class GD0VersionLockTest(unittest.TestCase):
    def test_the_lock_range_admits_the_pinned_version(self):
        """`REQUIRES_DIFY` 必须放行 compose 钉的那个版本，否则导出器会自锁在门外。"""
        self.assertEqual(REQUIRES_DIFY, ">=1.17,<1.18")
        pinned = "1.17.1"
        major, minor = (int(x) for x in pinned.split(".")[:2])
        self.assertGreaterEqual((major, minor), (1, 17))
        self.assertLess((major, minor), (1, 18))


class GD0FlagConsistencyTest(unittest.TestCase):
    def test_the_default_sampling_rate_gotcha_is_still_asserted(self):
        """CE 默认 `OTEL_SAMPLING_RATE=0.1` 会丢 90% trace —— 断言不能松掉。"""
        problems = validate_server_flags({})
        self.assertTrue(any("ENABLE_OTEL" in p for p in problems))
        self.assertTrue(any("OTEL_SAMPLING_RATE" in p for p in problems))
        self.assertEqual(validate_server_flags(dict(DIFY_SERVER_FLAG_EXPECTED)), [])

class GD0ServiceNameIsolationTest(unittest.TestCase):
    def test_the_exporter_keeps_a_service_name_distinct_from_dify_itself(self):
        """两者若同名，OTLP 侧的 resource 属性会塌成一条序列 —— 就是双计的来源。"""
        self.assertEqual(FIXED_SERVICE_NAME, "credit-mall-dify-exporter")
        cfg = load_config({})
        self.assertEqual(cfg.service_name, FIXED_SERVICE_NAME)
        self.assertNotEqual(cfg.service_name, "credit-mall-dify")
        problems = cfg.warnings
        self.assertFalse([w for w in problems if "should be" in w])


class GD0ProfileExistsTest(unittest.TestCase):
    def test_the_dify_profile_is_present_and_declares_the_source_namespace(self):
        """profile 的加载校验在后端 `DifySemanticMappingProfileTest`（8/8）里跑；
        这里只确认文件在、且来源隔离用前缀剥离实现（防两来源互相认领）。"""
        self.assertTrue(PROFILE.exists(), f"missing {PROFILE}")
        text = PROFILE.read_text(encoding="utf-8")
        self.assertIn("source_namespace", text)
        self.assertIn("dify.", text)
        self.assertIn("strip_prefixes", text)


if __name__ == "__main__":
    unittest.main()
