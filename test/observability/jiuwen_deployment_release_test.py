import importlib.util
import json
from pathlib import Path
import tempfile
import unittest

PATH=Path(__file__).with_name('jiuwen_deployment_release.py')


class DeploymentReleaseTest(unittest.TestCase):
    def setUp(self):
        spec=importlib.util.spec_from_file_location('deployment_release',PATH)
        self.m=importlib.util.module_from_spec(spec);spec.loader.exec_module(self.m)

    def test_copy_requires_expected_bytes_and_refuses_existing_target(self):
        with tempfile.TemporaryDirectory() as directory:
            root=Path(directory);source=root/'source';source.write_bytes(b'qualified')
            target=root/'new/frozen'
            with self.assertRaises(RuntimeError):self.m.copy_exact(source,target,'0'*64)
            self.assertFalse(target.exists())
            self.m.copy_exact(source,target,self.m.sha(source))
            self.assertEqual(b'qualified',target.read_bytes());self.assertFalse(target.samefile(source))
            with self.assertRaises(FileExistsError):self.m.copy_exact(source,target,self.m.sha(source))

    def test_parent_requires_successful_independent_certificate_and_original_hashes(self):
        with tempfile.TemporaryDirectory() as directory:
            base=Path(directory);(base/'source-lock.json').write_text('{}')
            manifest={'baseline':{'sourceLockSha256':self.m.sha(base/'source-lock.json')}}
            (base/'sut-manifest-experiment.json').write_text(json.dumps(manifest));(base/'role-lock.json').write_text('{}')
            cert=base/'certificate.json';record={'complete':True,'manifestSha256':self.m.sha(base/'sut-manifest-experiment.json'),'roleLockSha256':self.m.sha(base/'role-lock.json')}
            cert.write_text(json.dumps(record));self.m.qualified_parent(base,cert)
            cert.write_text(json.dumps({**record,'complete':False}))
            with self.assertRaises(RuntimeError):self.m.qualified_parent(base,cert)
            cert.write_text(json.dumps(record));(base/'role-lock.json').write_text('{"drift":true}')
            with self.assertRaises(RuntimeError):self.m.qualified_parent(base,cert)


if __name__=='__main__':unittest.main()
