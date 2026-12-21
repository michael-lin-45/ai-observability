"""Check the application DSL and compose against the actual exporter."""
import json
import re

import yaml

import os
import sys
import unittest
from pathlib import Path

PLATFORM = Path(os.environ["SPL_PLATFORM"])
APP = Path(os.environ["SPL_APP"])
sys.path.insert(0, str(PLATFORM / "adapters/dify-db-exporter"))

from dify_obs_exporter.config import DIFY_SERVER_FLAG_EXPECTED, REQUIRES_DIFY
from dify_obs_exporter.topology import to_graph_definition

COMPOSE = APP / "demo/credit-mall-dify/docker-compose.dify.yml"


def _compose_text() -> str:
    return COMPOSE.read_text(encoding="utf-8")


def _image_tags(text: str) -> list[str]:
    return re.findall(r"^\s*image:\s*(\S+)\s*$", text, re.M)


class JointDifyTest(unittest.TestCase):
    def test_image_compatible_with_exporter(self):
        self.assertEqual(REQUIRES_DIFY, ">=1.17,<1.18")
        tags = [t for t in _image_tags(_compose_text()) if t.startswith("langgenius/dify-")]
        self.assertTrue(tags)
        for tag in tags:
            self.assertEqual(tag.rsplit(":", 1)[-1], "1.17.1")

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

    def test_credit_mall_chatflow_becomes_platform_definition(self):
        raw = yaml.safe_load((APP / "demo" / "credit-mall-dify" / "chatflow.yml").read_text(encoding="utf-8"))
        converted = to_graph_definition(raw, "credit-mall-dify")
        definition = converted["definition"]
        labels = {node["id"]: node["label"] for node in definition["nodes"]}
        self.assertEqual(labels["kb"], "检索分期规则")
        branch = next(edge for edge in definition["edges"] if edge.get("from") == "branch" and "cond" in edge)
        self.assertEqual(branch["cond"], {"case_hit": "llm", "case_miss": "tool"})
        encoded = json.dumps(definition, ensure_ascii=False)
        self.assertNotIn("gpt-4o-mini", encoded)
        self.assertNotIn("你是信用卡商城助手", encoded)
        self.assertLessEqual(len(encoded), 8192)
