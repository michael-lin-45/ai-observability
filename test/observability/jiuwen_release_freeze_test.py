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
    A1_REFERENCE_ROLES = {'intent','balance','transfer','wealth-purchase'}
    CHANGED_LIBRARIES = {'agentcore': ('agent-service-adapters-agentcore','0.1.3'),
                         'spec': ('agent-service-spec','0.1.3'),
                         'common': ('agent-service-adapters-common','0.1.3'),
                         'business_result': ('business-result','0.1.2')}

    def changed_library_fixture(self, kind):
        artifact,version=self.CHANGED_LIBRARIES[kind]
        if kind not in self.libs:
            library=self.root/(kind+'.jar')
            library.write_bytes((kind+'-controlled-library').encode())
            self.libs[kind]=library
            for role in module.ROLES:
                if kind=='business_result' and role not in self.A1_REFERENCE_ROLES:continue
                path=self.demo/(role+'-agent-runtime/target')/('bank-'+role+'-agent-runtime-0.1.2.jar')
                with zipfile.ZipFile(path,'a') as jar:
                    jar.writestr('BOOT-INF/lib/'+artifact+'-'+version+'.jar',library.read_bytes())
        return artifact,version

    def test_each_changed_dependency_is_compared_to_its_current_artifact(self):
        for kind in self.CHANGED_LIBRARIES:
            with self.subTest(kind=kind):
                self.changed_library_fixture(kind)
                original=self.libs[kind].read_bytes()
                try:
                    self.libs[kind].write_bytes(b'new source output missing from the SUT')
                    with self.assertRaisesRegex(ValueError,'STALE_EMBEDDED_LIBRARY_'+kind):
                        module.freeze(self.demo,self.root/('release-stale-'+kind),self.libs,{})
                    self.assertFalse((self.root/('release-stale-'+kind)).exists())
                finally:self.libs[kind].write_bytes(original)

    def test_each_changed_dependency_requires_exactly_one_embedded_copy(self):
        for kind in self.CHANGED_LIBRARIES:
            artifact,version=self.changed_library_fixture(kind)
            path=self.demo/'intent-agent-runtime/target/bank-intent-agent-runtime-0.1.2.jar'
            original=path.read_bytes()
            try:
                for shape in ('missing','duplicate'):
                    with self.subTest(kind=kind,shape=shape):
                        import io
                        with zipfile.ZipFile(io.BytesIO(original)) as src,zipfile.ZipFile(path,'w') as dest:
                            for name in src.namelist():
                                if name!='BOOT-INF/lib/'+artifact+'-'+version+'.jar':dest.writestr(name,src.read(name))
                            if shape=='duplicate':
                                for suffix in ('first','second'):
                                    dest.writestr('BOOT-INF/lib/'+artifact+'-'+suffix+'.jar',self.libs[kind].read_bytes())
                        with self.assertRaisesRegex(ValueError,'EMBEDDED_LIBRARY_CARDINALITY_'+kind):
                            module.freeze(self.demo,self.root/('release-'+kind+'-'+shape),self.libs,{})
                        self.assertFalse((self.root/('release-'+kind+'-'+shape)).exists())
            finally:path.write_bytes(original)

    def test_spec_extension_is_owned_separately_from_runtime_spec(self):
        for role in module.ROLES:
            path=self.demo/(role+'-agent-runtime/target')/('bank-'+role+'-agent-runtime-0.1.2.jar')
            with zipfile.ZipFile(path,'a') as jar:
                jar.writestr('BOOT-INF/lib/agent-service-spec-ext-0.1.2.jar',b'independent spec extension')
        manifest=module.freeze(self.demo,self.root/'with-spec-extension',self.libs,{})
        self.assertEqual(6,len(manifest['modules']))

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
                    if kind=='business_result' and role not in self.A1_REFERENCE_ROLES:continue
                    jar.writestr("BOOT-INF/lib/" + artifact + "-" + version + ".jar", self.libs[kind].read_bytes())

    def test_explicit_five_observation_consumers_preserve_the_general_assistant_exclusion(self):
        path=self.demo/'wealth-advisor-agent-runtime/target/bank-wealth-advisor-agent-runtime-0.1.2.jar'
        with zipfile.ZipFile(path,'a') as jar:
            jar.writestr('BOOT-INF/lib/business-result-0.1.2.jar',self.libs['business_result'].read_bytes())
        roles=[r for r in module.ROLES if r!='general-assistant']
        result=module.freeze(self.demo,self.root/'release-five',self.libs,{'businessResultRoles':roles})
        for role in module.ROLES:
            value=result['modules']['bank-'+role+'-agent-runtime']['embedded']['business_result']
            self.assertEqual(module.digest(self.libs['business_result']) if role in roles else None,value)

    def test_explicit_role_matrix_is_a_fixed_versioned_contract(self):
        for roles in [None,True,[],['intent'],module.ROLES,list(self.A1_REFERENCE_ROLES)+['unknown'],
                      ['intent','balance','transfer','wealth-purchase','wealth-advisor'],
                      ['intent','balance','transfer','wealth-purchase','wealth-purchase']]:
            with self.subTest(roles=roles),self.assertRaises(ValueError):
                module.freeze(self.demo,self.root/'invalid-profile',self.libs,{'businessResultRoles':roles})
            self.assertFalse((self.root/'invalid-profile').exists())

    def test_a1_is_required_only_by_the_four_declared_consumer_roles(self):
        self.changed_library_fixture('business_result')
        result=module.freeze(self.demo,self.root/'release-profile',self.libs,{})
        for role in module.ROLES:
            value=result['modules']['bank-'+role+'-agent-runtime']['embedded']['business_result']
            if role in self.A1_REFERENCE_ROLES:self.assertEqual(module.digest(self.libs['business_result']),value)
            else:self.assertIsNone(value)

    def test_an_undeclared_a1_consumer_is_not_silently_accepted(self):
        self.changed_library_fixture('business_result')
        path=self.demo/'wealth-advisor-agent-runtime/target/bank-wealth-advisor-agent-runtime-0.1.2.jar'
        with zipfile.ZipFile(path,'a') as jar:
            jar.writestr('BOOT-INF/lib/business-result-0.1.2.jar',self.libs['business_result'].read_bytes())
        with self.assertRaisesRegex(ValueError,'UNEXPECTED_BUSINESS_RESULT_ROLE'):
            module.freeze(self.demo,self.root/'undeclared',self.libs,{})
        self.assertFalse((self.root/'undeclared').exists())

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
