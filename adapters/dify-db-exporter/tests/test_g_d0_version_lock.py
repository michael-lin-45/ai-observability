"""G-D0 的离线可判部分（73 §6「D0 前置」）。

G-D0 的完整判据是「一期 G1/G2 已过；`dify-v1` 草稿 profile 过 schema 校验（55 V9）；
Dify CE 1.17.1 compose 起且版本锁」。其中**「compose 起」需要真实例**，本轮 `NOT_RUN`；
但**版本锁与开关一致性是纯静态、可离线判定**的，而且正是最容易静默漂移的部分
（`MIGRATION_ENABLED` 漏设就曾让四张表永不创建）。

本文件只读仓内文件，不联网、不起容器。
"""

from __future__ import annotations

import re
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

COMPOSE = REPO / "demo" / "credit-mall-dify" / "docker-compose.dify.yml"
PROFILE = (
    REPO / "observability" / "backend" / "src" / "main" / "resources"
    / "semantic-mapping" / "dify-v1.yaml"
)


def _compose_text() -> str:
    return COMPOSE.read_text(encoding="utf-8")


def _image_tags(text: str) -> list[str]:
    return re.findall(r"^\s*image:\s*(\S+)\s*$", text, re.M)


class GD0VersionLockTest(unittest.TestCase):
    def test_the_compose_exists_and_pins_the_api_image(self):
        self.assertTrue(COMPOSE.exists(), f"missing {COMPOSE}")
        tags = _image_tags(_compose_text())
        self.assertIn("langgenius/dify-api:1.17.1", tags)

    def test_no_floating_tags(self):
        """版本锁的意义就在于没有 `latest` —— 漂了就等于没锁。"""
        for tag in _image_tags(_compose_text()):
            self.assertNotIn(":latest", tag, f"floating tag: {tag}")
            self.assertTrue(re.search(r":[\w.\-]+$", tag), f"untagged image: {tag}")

    def test_all_dify_images_share_one_patch_version(self):
        """api / worker / web 必须是同一个补丁版本，混版会出难查的行为差异。"""
        versions = {
            tag.rsplit(":", 1)[1]
            for tag in _image_tags(_compose_text())
            if tag.startswith("langgenius/dify-")
        }
        self.assertEqual(len(versions), 1, f"mixed Dify versions: {sorted(versions)}")
        self.assertEqual(versions.pop(), "1.17.1")

    def test_the_lock_range_admits_the_pinned_version(self):
        """`REQUIRES_DIFY` 必须放行 compose 钉的那个版本，否则导出器会自锁在门外。"""
        self.assertEqual(REQUIRES_DIFY, ">=1.17,<1.18")
        pinned = "1.17.1"
        major, minor = (int(x) for x in pinned.split(".")[:2])
        self.assertGreaterEqual((major, minor), (1, 17))
        self.assertLess((major, minor), (1, 18))


class GD0FlagConsistencyTest(unittest.TestCase):
    def test_the_expected_flags_match_what_the_compose_sets(self):
        """`DIFY_SERVER_FLAG_EXPECTED` 是导出器启动时断言的，必须与部署清单一致。"""
        text = _compose_text()
        for key, expected in DIFY_SERVER_FLAG_EXPECTED.items():
            found = re.findall(r"^\s*%s:\s*['\"]?([^'\"\s]+)['\"]?\s*$" % re.escape(key), text, re.M)
            self.assertTrue(found, f"{key} not set in the compose")
            for value in found:
                self.assertEqual(
                    value, expected,
                    f"{key}={value} in compose but the exporter asserts {expected}",
                )

    def test_the_default_sampling_rate_gotcha_is_still_asserted(self):
        """CE 默认 `OTEL_SAMPLING_RATE=0.1` 会丢 90% trace —— 断言不能松掉。"""
        problems = validate_server_flags({})
        self.assertTrue(any("ENABLE_OTEL" in p for p in problems))
        self.assertTrue(any("OTEL_SAMPLING_RATE" in p for p in problems))
        self.assertEqual(validate_server_flags(dict(DIFY_SERVER_FLAG_EXPECTED)), [])

    def test_migration_enabled_is_set_because_tables_are_never_created_without_it(self):
        """★ 1.17.x 的 entrypoint 只在它为 true 时才跑迁移；漏设则四表永不建。"""
        text = _compose_text()
        self.assertRegex(text, r"MIGRATION_ENABLED:\s*['\"]?true['\"]?")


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
