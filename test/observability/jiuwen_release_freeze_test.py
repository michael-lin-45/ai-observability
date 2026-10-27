"""The release is an independent copy with exact embedded dependencies and a create-only destination."""
import importlib.util
import os
from pathlib import Path
import tempfile
import unittest
import zipfile

PATH = Path(__file__).resolve().parents[2] / "scripts/observability/freeze-jiuwen-consumer-release.py"
spec = importlib.util.spec_from_file_location("freeze_release", PATH)
module = importlib.util.module_from_spec(spec)
spec.loader.exec_module(module)


class ReleaseTest(unittest.TestCase):
    def setUp(self):
        self.owned = tempfile.TemporaryDirectory()
        self.addCleanup(self.owned.cleanup)
        self.root = Path(self.owned.name)
        self.demo = self.root / "demo"
        self.libs = {}
        for kind in module.LIBRARIES:
            p = self.root / (kind + ".jar")
            p.write_bytes((kind + "-controlled-library").encode())
            self.libs[kind] = p
        for role in module.ROLES:
            p = self.demo / (role + "-agent-runtime/target")
            p.mkdir(parents=True)
            with zipfile.ZipFile(p / ("bank-" + role + "-agent-runtime-0.1.2.jar"), "w") as jar:
                jar.writestr("role", role)
                for kind, (artifact, version) in module.LIBRARIES.items():
                    jar.writestr("BOOT-INF/lib/" + artifact + "-" + version + ".jar", self.libs[kind].read_bytes())

    def test_six_independent_copies_and_a_launcher_compatible_manifest(self):
        result = module.freeze(self.demo, self.root / "release", self.libs, {"sourceVersion": "0.1.16"})
        self.assertEqual(len(result["modules"]), 6)
        self.assertEqual(result["role"], "experiment")
        item = result["modules"]["bank-intent-agent-runtime"]
        copied = Path(item["path"])
        source = self.demo / "intent-agent-runtime/target/bank-intent-agent-runtime-0.1.2.jar"
        self.assertEqual(copied.read_bytes(), source.read_bytes())
        source.write_bytes(b"subsequent build")
        self.assertEqual(module.digest(copied), item["sha256"])

    def test_existing_release_is_refused(self):
        destination = self.root / "release"
        destination.mkdir()
        marker = destination / "keep"
        marker.write_bytes(b"original")
        with self.assertRaises(FileExistsError):
            module.freeze(self.demo, destination, self.libs, {})
        self.assertEqual(marker.read_bytes(), b"original")

    @unittest.skipUnless(os.name == 'nt', 'Windows release file attribute contract')
    def test_released_files_reject_an_in_place_overwrite(self):
        result = module.freeze(self.demo, self.root / 'release', self.libs, {})
        released = Path(result['modules']['bank-intent-agent-runtime']['path'])
        with self.assertRaises(PermissionError):
            with released.open('r+b') as stream:
                stream.write(b'overwrite')
        self.assertEqual(module.digest(released), result['modules']['bank-intent-agent-runtime']['sha256'])

    def test_a_stale_embedded_dependency_cannot_be_published(self):
        self.libs["app"].write_bytes(b"newer than embedded")
        destination = self.root / "release"
        with self.assertRaisesRegex(ValueError, "STALE_EMBEDDED_LIBRARY_app"):
            module.freeze(self.demo, destination, self.libs, {})
        self.assertFalse(destination.exists())


if __name__ == "__main__":
    unittest.main()
