import os
from pathlib import Path
import subprocess
import tempfile
import unittest
import jiuwen_platform_candidate_build as subject
from jiuwen_shadow_first_create import Rejected


class PlatformInputsTest(unittest.TestCase):
    def test_declared_compiler_output_is_not_copied_and_library_drift_still_rejects(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory); source = root / 'source'; (source / '.cache/tsc-node').mkdir(parents=True)
            (source / 'library.js').write_text('dependency')
            (source / '.cache/tsc-node/vite.config.js').write_text('old generated output')
            target = root / 'snapshot'
            record = subject.copy_dependencies(source, target, '.cache/tsc-node')
            self.assertFalse((target / '.cache/tsc-node').exists())
            self.assertIn('.cache/tsc-node/vite.config.js', record['originFiles'])
            (target / '.cache/tsc-node').mkdir(parents=True)
            (target / '.cache/tsc-node/vite.config.js').write_text('fresh compiler output')
            subject.verify_dependency(record)
            (target / 'library.js').write_text('tampered')
            with self.assertRaises(Rejected): subject.verify_dependency(record)
            (target / 'library.js').write_text('dependency')
            (target / 'unexpected.js').write_text('unexpected dependency')
            with self.assertRaises(Rejected): subject.verify_dependency(record)

    def test_single_fixture_copy_binds_tracked_bytes_and_rejects_dirty_input(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory); origin = root / 'origin'; origin.mkdir()
            (origin / 'fixture.bin').write_bytes(b'original\r\n')
            subprocess.run(['git', 'init', '-q', str(origin)], check=True)
            subprocess.run(['git', '-C', str(origin), 'add', '.'], check=True, capture_output=True)
            subprocess.run(['git', '-C', str(origin), '-c', 'user.name=owned', '-c',
                            'user.email=owned@example.invalid', 'commit', '-qm', 'owned'], check=True)
            revision = subject.gate.git(origin, 'rev-parse', 'HEAD'); target = root / 'copy/fixture.bin'
            record = subject.export_tracked_file(origin, revision, 'fixture.bin', target)
            self.assertEqual((origin / 'fixture.bin').read_bytes(), target.read_bytes())
            self.assertEqual(subject.gate.sha(target), record['files']['fixture.bin'])
            self.assertFalse(target.samefile(origin / 'fixture.bin'))
            with self.assertRaises(Rejected): subject.export_tracked_file(origin, revision, 'fixture.bin', target)
            (origin / 'fixture.bin').write_bytes(b'drift')
            with self.assertRaises(Rejected): subject.export_tracked_file(origin, revision, 'fixture.bin', root / 'dirty')

    def test_scoped_snapshot_preserves_bytes_and_ignores_unrelated_user_rules(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory); origin = root / 'origin'; source = origin / 'observability/backend'
            source.mkdir(parents=True); (source / 'pom.xml').write_bytes(b'<project/>\r\n')
            (origin / 'AGENTS.md').write_text('user rules')
            subprocess.run(['git', 'init', '-q', str(origin)], check=True)
            subprocess.run(['git', '-C', str(origin), 'add', '.'], check=True, capture_output=True)
            subprocess.run(['git', '-C', str(origin), '-c', 'user.name=owned', '-c',
                            'user.email=owned@example.invalid', 'commit', '-qm', 'owned'], check=True)
            revision = subject.gate.git(origin, 'rev-parse', 'HEAD')
            (origin / 'AGENTS.md').write_text('preserved user edit')
            target = root / 'snapshot'
            record = subject.export_tracked_subtree(origin, revision, 'observability/backend', target)
            self.assertEqual((source / 'pom.xml').read_bytes(), (target / 'pom.xml').read_bytes())
            self.assertEqual(subject.gate.sha(source / 'pom.xml'), record['files']['pom.xml'])
            self.assertFalse((source / 'pom.xml').samefile(target / 'pom.xml'))
            self.assertEqual('preserved user edit', (origin / 'AGENTS.md').read_text())
            with self.assertRaises(Rejected): subject.export_tracked_subtree(origin, revision, 'observability/backend', target)
            (source / 'pom.xml').write_text('dirty module')
            with self.assertRaises(Rejected): subject.export_tracked_subtree(origin, revision, 'observability/backend', root / 'dirty')

    def test_dependency_copy_is_create_only_and_includes_nested_packages(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory); source = root / 'source'; nested = source / 'one/node_modules/two'
            nested.mkdir(parents=True); (nested / 'index.js').write_text('owned dependency')
            target = root / 'copy'; record = subject.copy_dependencies(source, target)
            self.assertIn('one/node_modules/two/index.js', record['files'])
            self.assertFalse((nested / 'index.js').samefile(target / 'one/node_modules/two/index.js'))
            with self.assertRaises(Rejected): subject.copy_dependencies(source, target)


if __name__ == '__main__': unittest.main()
