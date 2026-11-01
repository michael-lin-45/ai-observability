import copy
import importlib.util
import os
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
import json
import hashlib
import types
import io
import contextlib
import subprocess
import sys

ROOT=Path(__file__).resolve().parents[2]
SPEC=importlib.util.spec_from_file_location('trace_recovery_overlay',ROOT/'scripts/observability/run-jiuwen-trace-recovery-window.py')
OVERLAY=importlib.util.module_from_spec(SPEC);SPEC.loader.exec_module(OVERLAY)

class TraceRecoveryLaunchTest(unittest.TestCase):
    def setUp(self):
        self.temp=tempfile.TemporaryDirectory();self.addCleanup(self.temp.cleanup)
        self.folder=Path(self.temp.name);self.backend=self.folder/'backend.jar';self.backend.write_bytes(b'bound-backend')
        self.binding=self.folder/'root.json';self.binding.write_text('{}')

    def test_only_the_bound_backend_gets_the_three_explicit_flags(self):
        command=['java','-jar',str(self.backend),'--server.port=19091']
        actual,env=OVERLAY.prepare_process(command,{},self.backend,self.binding,'a'*64)
        self.assertIn('--observability.trace.root-fact-binding.enabled=true',actual)
        self.assertIn('--observability.trace.root-fact-binding.file='+str(self.binding),actual)
        self.assertIn('--observability.trace.root-fact-binding.sha256='+'a'*64,actual)
        self.assertEqual(command,['java','-jar',str(self.backend),'--server.port=19091'])
        agent=['java','-jar',str(self.folder/'agent.jar')]
        clean,_=OVERLAY.prepare_process(agent,{},self.backend,self.binding,'a'*64)
        self.assertEqual(clean,agent)

    def test_inherited_binding_and_jvm_spring_overrides_are_removed_for_all_children(self):
        dirty={'OBSERVABILITY_TRACE_ROOT_FACT_BINDING_ENABLED':'true','JAVA_TOOL_OPTIONS':'untrusted',
               'JDK_JAVA_OPTIONS':'untrusted','_JAVA_OPTIONS':'untrusted','SPRING_APPLICATION_JSON':'untrusted',
               'SPRING_CONFIG_IMPORT':'untrusted','SPRING_PROFILES_ACTIVE':'untrusted','OBS_INGEST_TOKEN':'preserved'}
        for command in [['java','-jar',str(self.backend)],['node','vite.js']]:
            _,actual=OVERLAY.prepare_process(command,dirty,self.backend,self.binding,'a'*64)
            self.assertEqual(actual,{'OBS_INGEST_TOKEN':'preserved'})
        self.assertIn('JAVA_TOOL_OPTIONS',dirty)

    def test_preexisting_direct_binding_options_are_not_silently_overwritten(self):
        for option in ['--observability.trace.root-fact-binding.enabled=false','-Dobservability.trace.root-fact-binding.file=other']:
            with self.subTest(option=option),self.assertRaises(RuntimeError):
                OVERLAY.prepare_process(['java',option,'-jar',str(self.backend)],{},self.backend,self.binding,'a'*64)

    def test_closed_shape_requires_the_fixed_domain_and_real_integer_schema(self):
        for profile in [{},{'schemaVersion':True},{'schemaVersion':1,'profileId':'other'}]:
            with self.subTest(profile=profile),self.assertRaises(RuntimeError):OVERLAY.validate_shape(profile)

    def descriptor(self,label='case'):
        folder=self.folder/label;folder.mkdir();release=folder/'release';release.mkdir()
        self.backend=folder/'backend.jar';self.backend.write_bytes(b'bound-backend')
        sha=lambda p:hashlib.sha256(p.read_bytes()).hexdigest()
        base=folder/'base.py';base.write_text("def install(*args): pass\ndef bind_receipt(*args): pass\ndef main(argv): print('DECLARED_BASE_VERIFY_ONLY')\n")
        self.binding=folder/'root.json';self.binding.write_text(json.dumps({'schemaVersion':1,'systemKey':'mobile-bank-jiuwen-java',
                'rootServiceName':'intent-bank-router','sessionProducer':'mobile-bank-jiuwen-java-e2e','entryProfileId':'consumer-restricted-recovery-v1'}))
        manifest=release/'sut-manifest-experiment.json';manifest.write_text('{}')
        lock=release/'role-lock.json';lock.write_text(json.dumps({'frozen_artifacts':{'backend':{'path':str(self.backend),'sha256':sha(self.backend)}}}))
        recovery=folder/'recovery.json';recovery.write_text(json.dumps({'overlay_sha256':sha(base)}))
        money=folder/'money.json';money.write_text('{}')
        profile={'schemaVersion':1,'profileId':'bank-trace-root-fact-binding-v1','systemKey':'mobile-bank-jiuwen-java',
            'entryProfileId':'consumer-restricted-recovery-v1','overlaySha256':sha(Path(OVERLAY.__file__)),
            'baseOverlay':{'path':str(base),'sha256':sha(base)},'rootBinding':{'path':str(self.binding),'sha256':sha(self.binding)},
            'manifestSha256':sha(manifest),'roleLockSha256':sha(lock),'recoveryProfileSha256':sha(recovery),
            'moneyProfileSha256':sha(money),'backendSha256':sha(self.backend)}
        file=folder/'deployment.json';file.write_text(json.dumps(profile))
        return file,sha(file),release,recovery,money,Path(OVERLAY.__file__)

    def test_exact_declared_inputs_return_the_bound_backend(self):
        args=self.descriptor();binding=OVERLAY.load_deployment(*args)
        self.assertEqual(binding.get('backend'),self.backend.resolve())

    def test_changed_binding_inputs_or_unqualified_candidate_are_refused(self):
        for variant in ['digest','manifest','money','recovery','backend','not-qualified','duplicate','extra']:
            with self.subTest(variant=variant):
                args=list(self.descriptor(variant));file,digest,release,recovery,money,entry=args
                if variant=='digest':args[1]='0'*64
                if variant=='manifest':(release/'sut-manifest-experiment.json').write_text('{"changed":true}')
                if variant=='money':money.write_text('{"changed":true}')
                if variant=='recovery':recovery.write_text('{"changed":true}')
                if variant=='backend':self.backend.write_bytes(b'changed')
                if variant=='not-qualified':(release/'NOT_QUALIFIED.json').write_text('{}')
                if variant in ['duplicate','extra']:
                    raw=file.read_text().replace('"schemaVersion": 1','"schemaVersion": 1, "schemaVersion": 1' if variant=='duplicate' else '"schemaVersion": 1, "override": true')
                    file.write_text(raw);args[1]=hashlib.sha256(file.read_bytes()).hexdigest()
                with self.assertRaises(RuntimeError):OVERLAY.load_deployment(*args)

    def test_foreign_or_malformed_root_profile_is_not_an_authorized_pair(self):
        for variant in ['foreign-producer','bool-schema','extra','duplicate']:
            with self.subTest(variant=variant):
                args=list(self.descriptor(variant));file=args[0];raw=self.binding.read_text()
                if variant=='foreign-producer':raw=raw.replace('mobile-bank-jiuwen-java-e2e','foreign-source')
                if variant=='bool-schema':raw=raw.replace('"schemaVersion": 1','"schemaVersion": true')
                if variant=='extra':raw=raw.replace('"schemaVersion": 1','"schemaVersion": 1, "extra": true')
                if variant=='duplicate':raw=raw.replace('"schemaVersion": 1','"schemaVersion": 1, "schemaVersion": 1')
                self.binding.write_text(raw);profile=json.loads(file.read_text());profile['rootBinding']['sha256']=hashlib.sha256(self.binding.read_bytes()).hexdigest()
                file.write_text(json.dumps(profile));args[1]=hashlib.sha256(file.read_bytes()).hexdigest()
                with self.assertRaises(RuntimeError):OVERLAY.load_deployment(*args)

    def test_controlled_restart_reapplies_the_backend_binding_once(self):
        binding=OVERLAY.load_deployment(*self.descriptor())
        calls=[]
        class Process:
            def __init__(self,pid):self.pid=pid;self.code=None
            def poll(self):return self.code
            def terminate(self):self.code=1
            def wait(self,timeout=None):return self.code
        def popen(command,**kwargs):calls.append((command,kwargs));return Process(101)
        controller=types.SimpleNamespace(subprocess=types.SimpleNamespace(Popen=popen),
                clean_money_environment=lambda env:dict(env),__file__='original-controller.py')
        OVERLAY.install_controller(controller,binding)
        spec=importlib.util.spec_from_file_location('original_native_control',ROOT/'scripts/observability/run-jiuwen-native-window.py')
        original=importlib.util.module_from_spec(spec);spec.loader.exec_module(original)
        command=['java','-jar',str(self.backend)];env={'OBSERVABILITY_TRACE_ROOT_FACT_BINDING_ENABLED':'false'}
        item={'process':Process(100),'created':42,'command':command,'env':env,'cwd':str(self.folder),
              'artifact':str(self.backend),'sha256':hashlib.sha256(self.backend.read_bytes()).hexdigest()}
        owned={'backend':item}
        def spawn(role,cmd,cwd,child_env,artifact):
            process=controller.subprocess.Popen(cmd,cwd=cwd,env=child_env)
            owned[role]={**item,'process':process,'created':43}
        result=original.perform_control({'action':'restart','roles':['backend']},owned,spawn,identity=lambda pid:42)
        self.assertEqual(result['state'],'DONE');self.assertEqual(len(calls),1)
        self.assertEqual(calls[0][0].count('--observability.trace.root-fact-binding.enabled=true'),1)
        self.assertNotIn('OBSERVABILITY_TRACE_ROOT_FACT_BINDING_ENABLED',calls[0][1]['env'])
        self.assertEqual(controller.__file__,'original-controller.py')
        self.assertEqual(command,['java','-jar',str(self.backend)])

    def test_profile_mutation_before_a_later_spawn_is_refused(self):
        binding=OVERLAY.load_deployment(*self.descriptor());calls=[]
        controller=types.SimpleNamespace(subprocess=types.SimpleNamespace(Popen=lambda *a,**k:calls.append(a)),clean_money_environment=lambda env:dict(env))
        OVERLAY.install_controller(controller,binding);self.binding.write_text('{"changed":true}')
        with self.assertRaises(RuntimeError):controller.subprocess.Popen(['java','-jar',str(self.backend)],env={})
        self.assertEqual(calls,[])

    def entry_args(self,args,digest=None):
        file,expected,release,recovery,money,entry=args
        return ['--trace-binding-deployment',str(file),'--trace-binding-deployment-sha256',digest or expected,
                '--release',str(release),'--recovery-profile',str(recovery),'--money-profile',str(money),
                '--data',str(self.folder/'never-created'),'--database',str(self.folder/'never-opened'),'--verify-only']

    def test_verify_only_delegates_to_declared_base_without_creating_data(self):
        output=io.StringIO();args=self.descriptor()
        with contextlib.redirect_stdout(output):OVERLAY.main(self.entry_args(args))
        self.assertIn('DECLARED_BASE_VERIFY_ONLY',output.getvalue())
        self.assertFalse((self.folder/'never-created').exists())

    def test_real_entry_rejects_bad_digest_before_loading_base(self):
        with self.assertRaises(RuntimeError):OVERLAY.main(self.entry_args(self.descriptor(),digest='0'*64))

    def test_profile_paths_are_absolute_in_the_closed_shape(self):
        args=self.descriptor();profile=json.loads(args[0].read_text())
        for key in ['baseOverlay','rootBinding']:
            mutated=json.loads(json.dumps(profile));mutated[key]['path']='relative-file'
            with self.subTest(key=key),self.assertRaises(RuntimeError):OVERLAY.validate_shape(mutated)

    def test_original_resume_comparison_includes_new_binding_and_rejects_changes(self):
        binding=OVERLAY.load_deployment(*self.descriptor())
        spec=importlib.util.spec_from_file_location('original_recovery_receipt',ROOT/'scripts/observability/run-jiuwen-recovery-window.py')
        base=importlib.util.module_from_spec(spec);spec.loader.exec_module(base)
        inputs={'schema':1,'database':str(self.folder/'db')};data=self.folder/'receipt-data'
        composed=OVERLAY.receipt_inputs(inputs,binding)
        self.assertIn('trace_root_fact_binding',composed)
        base.bind_receipt(data,composed,False);base.bind_receipt(data,composed,True)
        changed=dict(binding,descriptorSha256='f'*64)
        with self.assertRaises(RuntimeError):base.bind_receipt(data,OVERLAY.receipt_inputs(inputs,changed),True)
        with self.assertRaises(RuntimeError):base.bind_receipt(data,inputs,True)

    def test_cli_does_not_echo_arbitrary_base_exception_text(self):
        for error_type in ['RuntimeError','ValueError','OSError']:
            with self.subTest(error_type=error_type):
                args=list(self.descriptor(error_type));file=args[0];profile=json.loads(file.read_text());base=Path(profile['baseOverlay']['path'])
                base.write_text("def install(*args): pass\ndef bind_receipt(*args): pass\ndef main(argv): raise "+error_type+"('PRIVATE_RUNTIME_DETAIL')\n")
                digest=hashlib.sha256(base.read_bytes()).hexdigest();profile['baseOverlay']['sha256']=digest
                args[3].write_text(json.dumps({'overlay_sha256':digest}));profile['recoveryProfileSha256']=hashlib.sha256(args[3].read_bytes()).hexdigest()
                file.write_text(json.dumps(profile));args[1]=hashlib.sha256(file.read_bytes()).hexdigest()
                process=subprocess.run([sys.executable,OVERLAY.__file__,*self.entry_args(args)],capture_output=True)
                self.assertEqual(process.returncode,1);self.assertNotIn(b'PRIVATE_RUNTIME_DETAIL',process.stderr)
                self.assertIn(b'TRACE_RECOVERY_WINDOW_FAILED',process.stderr)

    def test_complete_descriptor_rejects_one_mutated_field_at_the_file_entry(self):
        def forbid_spawn(*args, **kwargs):
            raise AssertionError('DESCRIPTOR_CASE_SPAWNED')
        with patch('subprocess.Popen', forbid_spawn):
            positive = self.descriptor('complete-positive')
            legal = json.loads(positive[0].read_text())
            self.assertEqual(OVERLAY.KEYS, set(legal))
            binding = OVERLAY.load_deployment(*positive)
            self.assertEqual(binding.get('backend'), self.backend.resolve())
            mutations = [
                ('schemaVersion', True), ('schemaVersion', False), ('schemaVersion', 1.0),
                ('schemaVersion', '1'), ('schemaVersion', None),
                ('profileId', 'other-profile'), ('profileId', True),
                ('systemKey', 'other-system'), ('systemKey', 1),
                ('entryProfileId', 'other-entry'), ('entryProfileId', None)]
            for index, (field, value) in enumerate(mutations):
                with self.subTest(field=field, value=value):
                    args = list(self.descriptor('mut-%02d-%s' % (index, field)))
                    file = args[0]
                    previous_sha = args[1]
                    original = json.loads(file.read_text())
                    self.assertEqual(OVERLAY.KEYS, set(original))
                    mutated = copy.deepcopy(original)
                    mutated[field] = value
                    file.write_text(json.dumps(mutated))
                    args[1] = hashlib.sha256(file.read_bytes()).hexdigest()
                    loaded = json.loads(file.read_text())
                    self.assertEqual(OVERLAY.KEYS, set(loaded))
                    self.assertIs(type(loaded[field]), type(value))
                    self.assertNotEqual(previous_sha, args[1])
                    for key in OVERLAY.KEYS:
                        if key != field:
                            self.assertEqual(original[key], loaded[key])
                    with self.assertRaises(RuntimeError) as caught:
                        OVERLAY.load_deployment(*args)
                    self.assertEqual('TRACE_DEPLOY_INPUT_INVALID', str(caught.exception))
            reloaded = OVERLAY.load_deployment(*positive)
            self.assertEqual(binding['descriptorSha256'], reloaded['descriptorSha256'])

if __name__=='__main__':unittest.main()
