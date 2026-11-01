"""ingest token 公共读取的 Python 合同测试（U 组）。

运行：
    python -m unittest discover -s test/observability -p test_ingest_token_support.py -v
"""

from __future__ import annotations

import importlib
import json
import os
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

import ingest_token_support as its  # noqa: E402

GOOD = "obs_" + "a1b2c3d4e5f6" * 4  # 长度 52
GOOD64 = "0123456789abcdef" * 4     # 长度 64


def make_repo(tmp: Path) -> Path:
    (tmp / "observability" / "backend" / "data").mkdir(parents=True, exist_ok=True)
    (tmp / "scripts").mkdir(parents=True, exist_ok=True)
    return tmp


class TestAssertValue(unittest.TestCase):
    def test_u01_accepts_visible_ascii(self):
        self.assertEqual(its.assert_token_value(GOOD), GOOD)
        self.assertEqual(its.assert_token_value(f"  {GOOD}  "), GOOD)

    def test_u02_accepts_64_hex(self):
        self.assertEqual(its.assert_token_value(GOOD64), GOOD64)

    def test_u03_rejects_too_short(self):
        with self.assertRaises(its.IngestTokenError) as ctx:
            its.assert_token_value("a" * 31)
        self.assertEqual(ctx.exception.code, its.ERR_INVALID)

    def test_u04_rejects_too_long(self):
        with self.assertRaises(its.IngestTokenError) as ctx:
            its.assert_token_value("a" * 513)
        self.assertEqual(ctx.exception.code, its.ERR_INVALID)

    def test_u05_rejects_empty_as_invalid(self):
        with self.assertRaises(its.IngestTokenError) as ctx:
            its.assert_token_value("")
        self.assertEqual(ctx.exception.code, its.ERR_INVALID)

    def test_u06_rejects_internal_space(self):
        with self.assertRaises(its.IngestTokenError) as ctx:
            its.assert_token_value("a" * 20 + " " + "b" * 20)
        self.assertEqual(ctx.exception.code, its.ERR_INVALID)

    def test_u07_rejects_control_chars(self):
        with self.assertRaises(its.IngestTokenError) as ctx:
            its.assert_token_value("a" * 20 + "\t" + "b" * 20)
        self.assertEqual(ctx.exception.code, its.ERR_INVALID)

    def test_u08_rejects_non_ascii(self):
        with self.assertRaises(its.IngestTokenError) as ctx:
            its.assert_token_value("a" * 20 + "中" + "b" * 20)
        self.assertEqual(ctx.exception.code, its.ERR_INVALID)


class TestReadFile(unittest.TestCase):
    def setUp(self):
        self.tmp = Path(tempfile.mkdtemp())
        self.repo = make_repo(self.tmp)
        self.shared = its.shared_token_path(self.repo)

    def write(self, data: bytes):
        self.shared.write_bytes(data)

    def test_u09_missing(self):
        with self.assertRaises(its.IngestTokenError) as ctx:
            its.resolve_ingest_token(self.repo)
        self.assertEqual(ctx.exception.code, its.ERR_MISSING)

    def test_u10_zero_bytes_is_empty(self):
        self.write(b"")
        with self.assertRaises(its.IngestTokenError) as ctx:
            its.resolve_ingest_token(self.repo)
        self.assertEqual(ctx.exception.code, its.ERR_EMPTY)

    def test_u11_whitespace_only_is_empty(self):
        self.write(b"   \r\n\t  ")
        with self.assertRaises(its.IngestTokenError) as ctx:
            its.resolve_ingest_token(self.repo)
        self.assertEqual(ctx.exception.code, its.ERR_EMPTY)

    def test_u12_bom_accepted(self):
        self.write(b"\xef\xbb\xbf" + GOOD.encode())
        self.assertEqual(its.resolve_ingest_token(self.repo), GOOD)

    def test_u13_invalid_utf8_is_encoding(self):
        self.write(b"\xff\xfe" + GOOD.encode())
        with self.assertRaises(its.IngestTokenError) as ctx:
            its.resolve_ingest_token(self.repo)
        self.assertEqual(ctx.exception.code, its.ERR_ENCODING)

    def test_u14_too_large_file(self):
        self.write(b"a" * 4097)
        with self.assertRaises(its.IngestTokenError) as ctx:
            its.resolve_ingest_token(self.repo)
        self.assertEqual(ctx.exception.code, its.ERR_INVALID)

    def test_u15_trailing_crlf_trimmed(self):
        self.write(GOOD.encode() + b"\r\n")
        self.assertEqual(its.resolve_ingest_token(self.repo), GOOD)

    def test_u16_shared_cannot_switch_source(self):
        other = self.tmp / "other.txt"
        other.write_text(GOOD, encoding="ascii")
        with self.assertRaises(its.IngestTokenError) as ctx:
            its.resolve_ingest_token(self.repo, token_file=other)
        self.assertEqual(ctx.exception.code, its.ERR_INVALID)

    def test_u17_owned_requires_under_tmp_test(self):
        with self.assertRaises(its.IngestTokenError) as ctx:
            its.owned_token_path(self.repo, self.tmp / "outside")
        self.assertEqual(ctx.exception.code, its.ERR_INVALID)

    def test_u18_owned_roundtrip(self):
        run_root = self.repo / "tmp" / "test" / "run1"
        owned = its.owned_token_path(self.repo, run_root)
        owned.parent.mkdir(parents=True, exist_ok=True)
        owned.write_text(GOOD64, encoding="ascii")
        self.assertEqual(its.resolve_ingest_token(self.repo, mode="owned", owned_run_root=run_root), GOOD64)

    def test_u19_error_message_has_no_secret(self):
        secret = "s3cr3t" + "x" * 40
        self.write((secret + " bad space").encode())
        with self.assertRaises(its.IngestTokenError) as ctx:
            its.resolve_ingest_token(self.repo)
        self.assertNotIn(secret, str(ctx.exception))
        self.assertNotIn(secret, ctx.exception.detail)


class TestRepoRoot(unittest.TestCase):
    def test_u20_import_has_no_side_effects(self):
        # 导入不应用网络/DB；此处仅确认模块可导入且无异常
        self.assertTrue(callable(its.resolve_ingest_token))

    def test_u21_locates_repo_root(self):
        root = its.repo_root_from(Path(__file__))
        self.assertTrue((root / "observability").is_dir())
        self.assertTrue((root / "scripts").is_dir())


class TestOwnedBoundary(unittest.TestCase):
    """U17 扩展：相邻目录、根等值、点段越界与 symlink 逃逸都必须失败关闭。"""

    def setUp(self):
        self.tmp = Path(tempfile.mkdtemp())
        self.repo = make_repo(self.tmp)
        (self.repo / "tmp" / "test").mkdir(parents=True, exist_ok=True)

    def assert_rejected(self, root: Path):
        with self.assertRaises(its.IngestTokenError) as ctx:
            its.owned_token_path(self.repo, root)
        self.assertEqual(ctx.exception.code, its.ERR_INVALID)

    def test_u17a_rejects_adjacent_prefix(self):
        self.assert_rejected(self.repo / "tmp" / "test-adjacent" / "x")

    def test_u17b_rejects_root_equal(self):
        self.assert_rejected(self.repo / "tmp" / "test")

    def test_u17c_rejects_dotdot_escape(self):
        self.assert_rejected(self.repo / "tmp" / "test" / ".." / "escape")

    def test_u17d_rejects_outside_path(self):
        self.assert_rejected(self.repo / "scripts" / "escape")

    def test_u17e_accepts_real_subdir(self):
        p = its.owned_token_path(self.repo, self.repo / "tmp" / "test" / "run-ok")
        self.assertTrue(str(p).endswith(str(Path("credentials") / "ingest-token.txt")))

    def test_u17f_symlink_escape_rejected(self):
        target = self.repo / "outside-real"
        target.mkdir(parents=True, exist_ok=True)
        link = self.repo / "tmp" / "test" / "link-escape"
        try:
            link.symlink_to(target, target_is_directory=True)
        except (OSError, NotImplementedError):
            self.skipTest("当前环境不允许创建目录符号链接")
        self.assert_rejected(link)




# ───────────────────────── 与 PS 共用的向量（TOK-U20 的 Python 侧） ─────────────────────────
VECTOR_FILE = Path(__file__).resolve().parent / "fixtures" / "ingest-token" / "value-vectors.json"


class TestSharedVectors(unittest.TestCase):
    """同一份 value-vectors.json：PS 与 Python 必须给出相同的归一结果与错误码。"""

    def setUp(self):
        self.tmp = Path(tempfile.mkdtemp())
        self.repo = make_repo(self.tmp)
        self.shared = its.shared_token_path(self.repo)
        self.vectors = json.loads(VECTOR_FILE.read_text(encoding="utf-8"))["vectors"]

    def test_all_vectors_match_ps_expectations(self):
        checked = 0
        for v in self.vectors:
            if "hex" in v:
                self.shared.write_bytes(bytes.fromhex(v["hex"]))
            elif "text" in v:
                self.shared.write_text(v["text"], encoding="utf-8")
            else:
                continue
            if v["expect"] == "ok":
                self.assertEqual(its.resolve_ingest_token(self.repo), v["expectValue"], v["id"])
            else:
                with self.assertRaises(its.IngestTokenError, msg=v["id"]) as ctx:
                    its.resolve_ingest_token(self.repo)
                self.assertEqual(ctx.exception.code, v["expect"], v["id"])
            checked += 1
        self.assertGreaterEqual(checked, 20)


# ───────────────────── M09~M15 探针的凭据调用合同（TOK-M03 / M04 的 Python 侧） ─────────────────────
PROBE_MODULES = [
    ("grf03_grf06_probe_fixtures", "ingest_token"),
    ("grf07_definition_hash_readback", None),          # 调用点在 main() 内，只能做源码合同
    ("sec03_unregistered_producer_ledger", "ingest_token"),
    ("sec06_sec07_cross_system_scope", "token"),
    ("jiuwen_java_row10_cross_system_probe", None),
    ("otlp_json_naming_probe", "read_bearer"),
    ("otlp_slow_body_probe", None),
]


class TestProbeContracts(unittest.TestCase):
    """都走公共函数、不再读旧文件、导入不触网（网络在导入期已被禁掉）。"""

    def test_modules_route_through_public_reader(self):
        for name, accessor in PROBE_MODULES:
            mod = importlib.import_module(name)
            src = Path(mod.__file__).read_text(encoding="utf-8")
            self.assertIn("resolve_ingest_token", src, name)
            self.assertNotIn("ingest.local", src.replace("ingest.local.txt 已退役", ""), name)
            if accessor is None:
                continue
            called = {}

            def fake(repo_root, **kw):
                called["repo"] = repo_root
                called["kw"] = kw
                return "MARK" + "x" * 40

            original = mod.resolve_ingest_token
            mod.resolve_ingest_token = fake
            try:
                if accessor == "read_bearer":
                    out = mod.read_bearer(Path("ignored.txt"))
                else:
                    out = getattr(mod, accessor)()
            finally:
                mod.resolve_ingest_token = original
            self.assertTrue(str(out).startswith("MARK"), f"{name} 必须走公共读取")
            self.assertIn("repo", called, name)


class TestNoLegacyFallback(unittest.TestCase):
    """只放旧文件、canonical 缺失时，所有 Python 读取入口都必须失败（TOK-M04）。"""

    def test_all_readers_fail_when_canonical_missing(self):
        tmp = Path(tempfile.mkdtemp())
        repo = make_repo(tmp)
        (repo / "observability" / "backend" / "data" / "ingest.local.txt").write_text(
            "LEGACY" + "y" * 44, encoding="ascii")
        failures = 0
        for name, accessor in PROBE_MODULES:
            if accessor is None:
                continue
            mod = importlib.import_module(name)
            saved = mod.REPO
            mod.REPO = repo
            try:
                with self.assertRaises((its.IngestTokenError, SystemExit), msg=name) as ctx:
                    if accessor == "read_bearer":
                        mod.read_bearer(repo / "observability/backend/data/ingest.local.txt")
                    else:
                        getattr(mod, accessor)()
            finally:
                mod.REPO = saved
            exc = ctx.exception
            code = str(getattr(exc, "code", None) or exc)
            if accessor == "read_bearer":
                # 显式把旧文件当 token_file 传入：必须被「禁换源」拒绝，绝不能读它
                self.assertTrue("INGEST_TOKEN_INVALID" in code or "INGEST_TOKEN_MISSING" in code, name)
            else:
                self.assertIn("INGEST_TOKEN_MISSING", code, name)
            failures += 1
        self.assertGreaterEqual(failures, 4)


if __name__ == "__main__":
    unittest.main(verbosity=2)
