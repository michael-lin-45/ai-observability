import hashlib
import json
import os
from pathlib import Path
import secrets
import subprocess
import sys
import tempfile
from unittest.mock import patch
import unittest

SCRIPTS = Path(__file__).resolve().parents[2] / 'scripts/observability'
sys.path.insert(0, str(SCRIPTS))
from private_local_file import require_private, write_private


class LocalFileTest(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory(prefix='owned [测试] ')
        self.addCleanup(directory.cleanup)
        self.root = Path(directory.name)

    def test_private_binary_no_overwrite_and_links(self):
        f = self.root / 'service-pair-keys.local.json'
        sample = secrets.token_bytes(128)
        write_private(f, sample)
        require_private(f)
        with self.assertRaises(FileExistsError):
            write_private(f, b'no')
        self.assertTrue(f.read_bytes() == sample)
        self.assertEqual(list(self.root.iterdir()), [f])
        os.link(f, self.root / 'alias')
        with self.assertRaises(PermissionError):
            require_private(f)

    def test_new_file_failure_leaves_previous_material_intact(self):
        target = self.root / 'current'
        write_private(target, b'original')
        with patch.object(Path, 'replace', side_effect=PermissionError):
            with self.assertRaises(PermissionError):
                write_private(target, b'new', replace=True)
        self.assertEqual(list(self.root.iterdir()), [target])
        self.assertEqual(target.read_bytes(), b'original')

    def test_unrestricted_material_is_not_reused_or_rewritten(self):
        f = self.root / 'previous'
        f.write_bytes(b'old')
        if os.name != 'nt':
            f.chmod(0o644)
        with self.assertRaises(PermissionError):
            require_private(f)
        self.assertEqual(f.read_bytes(), b'old')

    def prepare(self, *options):
        return subprocess.run([sys.executable, '-B', str(SCRIPTS / 'p09_c11_prepare.py'),
                               '--out-dir', str(self.root), *options], capture_output=True, timeout=70)

    def test_catalog_and_material_match_after_creation_reuse_and_force(self):
        f = self.root / 'tokens.json'
        old = None
        for options in [[], [], ['--force']]:
            result = self.prepare(*options)
            self.assertEqual(result.returncode, 0, result.stderr.decode(errors='replace')[-250:])
            require_private(f)
            raw = json.loads(f.read_bytes())
            if old:
                self.assertEqual(old != raw, bool(options))
            old = raw
            rows = json.loads((self.root / 'catalog.json').read_bytes())
            self.assertEqual(len(rows), 4)
            digests = {row['digest'] for row in rows}
            for name, value in raw.items():
                self.assertEqual(hashlib.sha256(value.encode()).hexdigest() in digests, name != 'unknown')
                self.assertFalse(value.encode() in result.stdout + result.stderr)
                self.assertFalse(any(value.encode() in x.read_bytes() for x in self.root.glob('*.json') if x != f))

        (self.root / 'catalog.json').write_bytes(b'[]')
        self.assertNotEqual(self.prepare().returncode, 0)

    def test_partial_not_reported_present(self):
        (self.root / 'catalog.json').write_bytes(b'[]')
        self.assertNotEqual(self.prepare().returncode, 0)
        self.assertFalse((self.root / 'tokens.json').exists())


if __name__ == '__main__':
    unittest.main()
