import hashlib
import json
from pathlib import Path
import tempfile
import unittest
import zipfile
import jiuwen_candidate_build as gate
import jiuwen_qualified_build_reuse as subject
from jiuwen_shadow_first_create import Rejected


class QualifiedBuildReuseTest(unittest.TestCase):
    def test_whole_stage_refuses_targeted_commands_changed_xml_or_nonzero_exit(self):
        with tempfile.TemporaryDirectory() as directory:
            phase = Path(directory); xml = phase / 'xml/owned'; xml.mkdir(parents=True)
            report = xml / 'TEST-owned.xml'
            report.write_text('<testsuite name="owned" tests="1" failures="0" errors="0" skipped="0"><testcase name="whole"/></testsuite>')
            (phase / 'maven.log').write_text('whole completed')
            actual = {'actual_exit': 0, 'primaryError': None, 'cleanupErrors': [], 'ownedStillRunning': [],
                      'ownedIdentities': [], 'command': ['owned-maven', '-o', 'clean', 'install']}
            gate.write(phase / 'actual-exit.json', actual)
            row = {**actual, 'sourceStable': True, 'requiredModules': ['owned'], 'mustReport': ['owned'],
                   'requiredSuites': ['owned'], 'suites': [gate.inspect_report('owned', report)],
                   'logSha256': gate.sha(phase / 'maven.log')}
            gate.write(phase / 'result.json', row)
            subject.read_successful_stage(phase, row, 'owned-maven')
            report.write_text(report.read_text().replace('name="whole"', 'name="changed"'))
            with self.assertRaises(Rejected): subject.read_successful_stage(phase, row, 'owned-maven')
            report.write_text(report.read_text().replace('name="changed"', 'name="whole"'))
            for command, exit_code in [(['owned-maven', '-Dtest=owned', 'clean', 'install'], 0),
                                       (['owned-maven', '-o', 'clean', 'install'], 1)]:
                altered = {**actual, 'command': command, 'actual_exit': exit_code}
                (phase / 'actual-exit.json').write_text(json.dumps(altered))
                altered_row = {**row, **altered}; (phase / 'result.json').write_text(json.dumps(altered_row))
                with self.assertRaises(Rejected): subject.read_successful_stage(phase, altered_row, 'owned-maven')

    def test_backend_jar_requires_recorded_outer_class_and_embedded_dependency_bytes(self):
        with tempfile.TemporaryDirectory() as directory:
            jar = Path(directory) / 'owned.jar'
            with zipfile.ZipFile(jar, 'w') as z:
                z.writestr('BOOT-INF/classes/pkg/Owned.class', b'compiled class')
                z.writestr('BOOT-INF/lib/owned.jar', b'embedded bytes')
            row = {'artifact': str(jar), 'sha256': gate.sha(jar),
                   'classesResources': {'pkg/Owned.class': hashlib.sha256(b'compiled class').hexdigest()},
                   'embeddedDependencies': {'BOOT-INF/lib/owned.jar': hashlib.sha256(b'embedded bytes').hexdigest()}}
            subject.verify_backend_artifact(row)
            row['classesResources']['pkg/Owned.class'] = '0' * 64
            with self.assertRaises(Rejected): subject.verify_backend_artifact(row)
            row['classesResources']['pkg/Owned.class'] = hashlib.sha256(b'compiled class').hexdigest()
            row['embeddedDependencies']['BOOT-INF/lib/owned.jar'] = '0' * 64
            with self.assertRaises(Rejected): subject.verify_backend_artifact(row)


if __name__ == '__main__': unittest.main()
