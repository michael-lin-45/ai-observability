"""Exercise the delivered initializer without starting services or using a real config."""
import importlib.util
import os
from pathlib import Path
import secrets
import shutil
import tempfile
import unittest

DEPLOY = Path(__file__).resolve().parents[2] / "observability/deploy"
spec = importlib.util.spec_from_file_location("demo_init", DEPLOY / "bin/init-demo.py")
demo = importlib.util.module_from_spec(spec)
spec.loader.exec_module(demo)


class DemoSetupTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.file = self.root / "config/obs.env"
        self.file.parent.mkdir()
        self.template = self.root / "current/env/obs.env.example"
        self.template.parent.mkdir(parents=True)
        shutil.copyfile(DEPLOY / "env/obs.env.example", self.template)
        shutil.copyfile(self.template, self.file)
        (self.root / "data/h2").mkdir(parents=True)
        self.value = secrets.token_hex(10) + "!"

    def test_first_run_and_no_rotation(self):
        demo.initialize(self.root, lambda _: self.value)
        original = self.file.read_bytes()
        pairs = dict(row.split("=", 1) for row in original.decode().splitlines()
                     if row and not row.startswith("#"))
        self.assertEqual(pairs[demo.LOGIN], "admin")
        self.assertTrue(pairs[demo.INITIAL] == "'" + self.value + "'")
        self.assertTrue(len(pairs[demo.INGEST]) == 64 and pairs[demo.INGEST] != self.value)
        if os.name == "posix":
            self.assertEqual(self.file.stat().st_mode & 0o137, 0)
        with self.assertRaises(ValueError):
            demo.initialize(self.root, lambda _: self.fail("existing config must not prompt"))
        self.assertTrue(original == self.file.read_bytes())

    def test_rejects_unsafe_or_inconsistent_input(self):
        for x in ("", "short", self.value + "\n", self.value + "'", self.value + "$", "x" * 65):
            with self.assertRaises(ValueError):
                demo.initialize(self.root, lambda _: x)
        with self.assertRaises(ValueError):
            demo.initialize(self.root, lambda _: secrets.token_hex(10))
        self.assertTrue(self.file.read_bytes() == self.template.read_bytes())

    def test_existing_database(self):
        (self.root / "data/h2/observability.mv.db").touch()
        with self.assertRaises(ValueError):
            demo.initialize(self.root, lambda _: self.fail("must not initialize over an existing database"))

    def test_edit_during_prompt_is_preserved(self):
        def edit(_):
            self.file.write_bytes(b"# concurrent edit\n")
            return self.value

        with self.assertRaises(ValueError):
            demo.initialize(self.root, edit)
        self.assertTrue(self.file.read_bytes() == b"# concurrent edit\n")
        self.assertEqual(list(self.file.parent.iterdir()), [self.file])

    def test_no_duplicate_or_nonblank_template_field(self):
        base = self.template.read_text(encoding="utf-8")
        key = demo.INGEST + "="
        for text in (base + "\n" + key, base.replace(key, key + "value"), base.replace(key, "")):
            with self.assertRaises(ValueError):
                demo.render(text, self.value, self.value)


if __name__ == "__main__":
    unittest.main()
