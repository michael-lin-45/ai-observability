import copy
from pathlib import Path
import tempfile
import unittest
from unittest import mock

import jiuwen_candidate_build as subject
from jiuwen_shadow_first_create import Rejected


def stage():
    return {'actual_exit':0,'sourceStable':True,'requiredModules':['app'],'mustReport':['app'],
            'requiredSuites':['owned.Required'],'suites':[{'module':'app','suite':'owned.Required',
                'tests':2,'failures':0,'errors':0,'skipped':0,'skipCases':[],'xmlSha256':'a'*64}]}


class CandidateGateTest(unittest.TestCase):
    def test_weak_exit_zero_does_not_prove_any_tests_executed(self):
        bad=stage();bad['suites']=[]
        self.assertTrue(bad['actual_exit']==0 and bad['sourceStable'])
        with self.assertRaises(Rejected):subject.validate_stage(bad)

    def test_required_gate_skip_missing_or_failed_reports_are_rejected(self):
        for mutate in [lambda r:r['suites'][0].update(skipped=1,skipCases=['funding']),
                       lambda r:r['suites'][0].update(failures=1),lambda r:r['suites'][0].update(errors=1),
                       lambda r:r['suites'][0].update(tests=0),lambda r:r['suites'][0].update(suite='foreign'),
                       lambda r:r['suites'][0].update(module='foreign'),lambda r:r.update(sourceStable=False)]:
            bad=stage();mutate(bad)
            with self.assertRaises(Rejected):subject.validate_stage(bad)

    def test_counts_exit_and_source_flag_have_strict_types(self):
        for field,value in [('actual_exit',False),('sourceStable',1)]:
            bad=stage();bad[field]=value
            with self.assertRaises(Rejected):subject.validate_stage(bad)
        for field,value in [('tests',True),('failures',False),('errors',0.0),('skipped',-1)]:
            bad=stage();bad['suites'][0][field]=value
            with self.assertRaises(Rejected):subject.validate_stage(bad)

    def test_legal_optional_skip_is_reported_but_cannot_skip_required_gate(self):
        result=stage();result['suites'].append({'module':'app','suite':'owned.Optional','tests':1,
          'failures':0,'errors':0,'skipped':1,'skipCases':['virtual-thread'],'xmlSha256':'b'*64})
        subject.validate_stage(result)
        bad=copy.deepcopy(result);bad['suites'][1]['skipCases']=[]
        with self.assertRaises(Rejected):subject.validate_stage(bad)

    def test_input_resources_and_added_deleted_files_cannot_drift_unnoticed(self):
        with tempfile.TemporaryDirectory() as name:
            root=Path(name);source=root/'src/main/resources';source.mkdir(parents=True)
            resource=source/'application.yml';resource.write_text('value: initial')
            before=subject.source_manifest(root);resource.write_text('value: changed')
            self.assertNotEqual(before,subject.source_manifest(root))
            before=subject.source_manifest(root);extra=source/'new.txt';extra.write_text('new')
            self.assertNotEqual(before,subject.source_manifest(root))
            before=subject.source_manifest(root);extra.unlink();self.assertNotEqual(before,subject.source_manifest(root))
            nested=source/'target';nested.mkdir();(nested/'fixture.txt').write_text('source fixture')
            self.assertIn('src/main/resources/target/fixture.txt',subject.source_manifest(root))
            out=root/'target';out.mkdir();(out/'output.class').write_bytes(b'generated')
            self.assertNotIn('target/output.class',subject.source_manifest(root))

    def test_existing_closure_refused_before_any_git_or_writes(self):
        with tempfile.TemporaryDirectory() as name:
            args=mock.Mock(root=Path(name))
            with mock.patch.object(subject,'pin') as pin:
                with self.assertRaises(Rejected):subject.prepare(args)
                pin.assert_not_called()


if __name__=='__main__':unittest.main()
