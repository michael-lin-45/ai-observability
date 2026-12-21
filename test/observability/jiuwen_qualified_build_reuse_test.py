import hashlib
import json
from pathlib import Path
import tempfile
import unittest
from unittest import mock
import xml.etree.ElementTree as ET
import zipfile
import jiuwen_candidate_build as gate
import jiuwen_qualified_build_reuse as subject
from jiuwen_shadow_first_create import Rejected


class QualifiedBuildReuseTest(unittest.TestCase):
    def test_historical_junit_extension_error_and_retry_markers_are_not_clean(self):
        # Roll-ups can report zero errors for an anonymous class-cleanup failure.
        with tempfile.TemporaryDirectory() as directory:
            xml = Path(directory) / 'TEST-owned.xml'
            suite = ET.Element('testsuite', name='owned', tests='1', failures='0', errors='0', skipped='0')
            case = ET.SubElement(suite, 'testcase', name='complete')

            def inspect():
                ET.ElementTree(suite).write(xml)
                return gate.inspect_report('app', xml)

            self.assertEqual(1, inspect()['tests'])
            case.set('name', '')
            ET.SubElement(case, 'error', message='Failed to close extension context')
            suite.set('flakes', '1')
            with self.assertRaisesRegex(Rejected, 'XML_CASE_COUNTER_MISMATCH'):
                inspect()
            case.clear()
            case.set('name', 'complete')
            with self.assertRaisesRegex(Rejected, 'XML_RETRY_EVIDENCE'):
                inspect()
            suite.set('flakes', '0')
            for tag in ('flakyFailure', 'flakyError', 'rerunFailure', 'rerunError'):
                with self.subTest(tag=tag):
                    retry = ET.SubElement(case, tag)
                    with self.assertRaisesRegex(Rejected, 'XML_RETRY_EVIDENCE'):
                        inspect()
                    case.remove(retry)
            case.set('name', '  ')
            with self.assertRaisesRegex(Rejected, 'XML_CASE_IDENTITY'):
                inspect()

    def test_same_classpath_jar_is_hashed_once_per_qualification_scan(self):
        with tempfile.TemporaryDirectory() as directory:
            base = Path(directory); origin = base / 'origin'; target = base / 'target'; phase = origin / 'phase'
            (origin / 'repository').mkdir(parents=True); (target / 'repository').mkdir(parents=True)
            jar = origin / 'repository/owned.jar'; jar.write_bytes(b'unchanged dependency')
            (target / 'repository/owned.jar').write_bytes(jar.read_bytes()); (phase / 'xml/owned').mkdir(parents=True)
            for index in range(2):
                suite = ET.Element('testsuite'); props = ET.SubElement(suite, 'properties')
                ET.SubElement(props, 'property', name='surefire.test.class.path', value=str(jar))
                ET.ElementTree(suite).write(phase / f'xml/owned/TEST-{index}.xml')
            original_sha = gate.sha; reads = {}
            def counted(path):
                key = Path(path).resolve(); reads[key] = reads.get(key, 0) + 1
                return original_sha(path)
            with mock.patch.object(gate, 'sha', side_effect=counted):
                result = subject.dependency_jars(phase, origin, target)
            self.assertEqual({'repository/owned.jar': original_sha(jar)}, result)
            self.assertEqual(1, reads[jar.resolve()])
            self.assertEqual(1, reads[(target / 'repository/owned.jar').resolve()])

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
