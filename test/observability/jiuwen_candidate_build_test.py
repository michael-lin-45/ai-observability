import copy
import importlib.util
from pathlib import Path
import tempfile
import subprocess
import os
import json
import sys
import time
import psutil
import unittest
from unittest import mock

import jiuwen_candidate_build as subject
from jiuwen_shadow_first_create import Rejected


class SnapshotLauncherSourceTest(unittest.TestCase):
    def test_process_tree_rejects_stale_ppid_at_every_depth(self):
        class Process:
            def __init__(self,pid,birth,parent=None):self.pid=pid;self.birth=birth;self.parent=parent;self.nodes=[]
            def create_time(self):return self.birth
            def is_running(self):return True
            def ppid(self):return self.parent
            def name(self):return 'owned-fixture'
            def exe(self):return 'owned-fixture.exe'
            def children(self,recursive=False):
                self_test.assertFalse(recursive)
                return self.nodes
        self_test=self
        root=Process(1,100);child=Process(2,110,1);valid=Process(3,120,2)
        stale_direct=Process(4,90,1);stale_deep=Process(5,105,2)
        root.nodes=[child,stale_direct];child.nodes=[valid,stale_deep]
        table={p.pid:p for p in [root,child,valid,stale_direct,stale_deep]}
        with mock.patch.object(subject.psutil,'Process',side_effect=lambda pid:table[pid]):
            found,rejected=subject.owned_process_tree(root)
        self.assertEqual([2,3],[p.pid for p,_ in found])
        self.assertEqual({4,5},{r['pid'] for r in rejected})

    def test_process_tree_rejects_parent_reuse_during_enumeration(self):
        root=mock.Mock(pid=1);root.create_time.return_value=100
        root.is_running.return_value=True;replacement=mock.Mock()
        replacement.create_time.return_value=200;replacement.is_running.return_value=True
        root.children.return_value=[mock.Mock(pid=2)]
        with mock.patch.object(subject.psutil,'Process',side_effect=[root,replacement]):
            found,rejected=subject.owned_process_tree(root)
        self.assertEqual([],found);self.assertEqual([],rejected)

    def test_unreadable_ownership_preserves_real_exit_and_rejects_signoff(self):
        with tempfile.TemporaryDirectory() as directory:
            root=Path(directory)
            with mock.patch.object(subject,'owned_process_tree',side_effect=psutil.AccessDenied(pid=0)):
                with self.assertRaises(Rejected):
                    subject.owned_command([sys.executable,'-c','import time;time.sleep(.5)'],
                                          root,dict(os.environ),root/'stdout.log')
            actual=json.loads((root/'actual-exit.json').read_text())
            self.assertEqual(0,actual['actual_exit'])
            self.assertEqual(['OWNERSHIP_ACCESS_DENIED'],actual['cleanupErrors'])
            self.assertEqual([],actual['ownedStillRunning'])

    def test_endpoint_profile_is_manifest_bound_complete_unique_and_legacy_defaults_remain(self):
        spec = importlib.util.spec_from_file_location('owned_endpoint_launcher',
            subject.W / 'scripts/observability/start-jiuwen-consumer-native.py')
        launcher = importlib.util.module_from_spec(spec); spec.loader.exec_module(launcher)
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory); manifest = root / 'sut-manifest-experiment.json'
            manifest.write_text(json.dumps({'baseline': {}}))
            defaults = launcher.native_endpoints(root, 16381)
            self.assertEqual(9090, defaults['backend']); self.assertEqual(18200, defaults['intent'])
            profile = root / 'config/native-endpoints.json'; profile.parent.mkdir()
            ports = {**defaults, 'backend': 19090, 'collectorGrpc': 14317, 'collectorHttp': 14318, 'observability': 18765}
            def publish():
                profile.write_text(json.dumps(ports))
                manifest.write_text(json.dumps({'baseline': {'nativeEndpointProfile': {
                    'path': 'config/native-endpoints.json', 'sha256': subject.sha(profile)}}}))
            publish(); self.assertEqual(ports, launcher.native_endpoints(root, 16381))
            with self.assertRaises(RuntimeError): launcher.native_endpoints(root, 16382)
            profile.write_text('{}')
            with self.assertRaises(RuntimeError): launcher.native_endpoints(root, 16381)
            ports['backend'] = ports['gateway']; publish()
            with self.assertRaises(RuntimeError): launcher.native_endpoints(root, 16381)
            ports['backend'] = 19090; ports.pop('transfer'); publish()
            with self.assertRaises(RuntimeError): launcher.native_endpoints(root, 16381)

    def test_certifier_allows_only_committed_verifier_or_document_changes_and_preserves_user_rules(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory); relative = 'test/observability/jiuwen_candidate_build.py'
            tool = root / relative; tool.parent.mkdir(parents=True); tool.write_text('original verifier')
            (root / 'app.java').write_text('production'); (root / 'AGENTS.md').write_text('base rules')
            subprocess.run(['git', 'init', '-q', str(root)], check=True)
            subprocess.run(['git', '-C', str(root), 'add', '.'], check=True, capture_output=True)
            def commit(*names):
                subprocess.run(['git', '-C', str(root), '-c', 'user.name=owned', '-c', 'user.email=owned@example.invalid',
                                'commit', '-qm', 'owned', '--only', '--', *names], check=True)
            commit(relative, 'app.java', 'AGENTS.md'); original = subject.git(root, 'rev-parse', 'HEAD')
            (root / 'AGENTS.md').write_text('preserved user rules'); tool.write_text('verified recovery')
            commit(relative)
            config = {'sourceMode': 'snapshot', 'revisions': {'worktree': original},
                      'preservedUserRules': {'AGENTS.md': subject.sha(root / 'AGENTS.md')}}
            with mock.patch.object(subject, 'W', root):
                self.assertEqual(subject.git(root, 'rev-parse', 'HEAD'), subject.pin_certification_worktree(config, {relative}))
                (root / 'app.java').write_text('changed production'); commit('app.java')
                with self.assertRaises(Rejected): subject.pin_certification_worktree(config, {relative})
            self.assertEqual('preserved user rules', (root / 'AGENTS.md').read_text())

    def test_explicit_snapshot_lock_accepts_exact_sources_and_rejects_lock_or_source_drift(self):
        spec = importlib.util.spec_from_file_location('owned_snapshot_launcher',
            subject.W / 'scripts/observability/start-jiuwen-consumer-native.py')
        launcher = importlib.util.module_from_spec(spec); spec.loader.exec_module(launcher)
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory); release = root / 'release'; release.mkdir()
            revisions = {name: name + '-commit' for name in ('core', 'runtime', 'solution')}
            records = {}
            for name in revisions:
                tree = root / name; tree.mkdir(); (tree / 'pom.xml').write_text(name)
                records[name] = {'commit': revisions[name], 'scan': subject.source_manifest(tree)}
            lock = {'root': str(root), 'sourceMode': 'snapshot', 'revisions': revisions, 'sourceSnapshots': records}
            subject.write(release / 'source-lock.json', lock)
            baseline = {'sourceMode': 'snapshot', 'sourceLockSha256': subject.sha(release / 'source-lock.json'),
                        **{name + 'Commit': value for name, value in revisions.items()}}
            launcher.verify_sources(root, release / 'manifest.json', baseline)
            (root / 'runtime/pom.xml').write_text('tampered source')
            with self.assertRaisesRegex(RuntimeError, 'SNAPSHOT_SOURCE_MISMATCH'): launcher.verify_sources(root, release / 'manifest.json', baseline)
            (root / 'runtime/pom.xml').write_text('runtime')
            (release / 'source-lock.json').write_text('{}')
            with self.assertRaisesRegex(RuntimeError, 'SNAPSHOT_SOURCE_LOCK_HASH'): launcher.verify_sources(root, release / 'manifest.json', baseline)


def stage():
    return {'actual_exit':0,'sourceStable':True,'requiredModules':['app'],'mustReport':['app'],
            'requiredSuites':['owned.Required'],'suites':[{'module':'app','suite':'owned.Required',
                'tests':2,'failures':0,'errors':0,'skipped':0,'skipCases':[],'xmlSha256':'a'*64}]}


def certification_fixture():
    modules={'runtime':['spec','common','agentcore','app'],'ext':['ext'],'bank-common':['common'],'a1':['a1'],
        'six-suts':['bank-demo-common']+[r+'-agent-runtime' for r in subject.ROLES]}
    required={
        'runtime':['com.openjiuwen.service.app.controller.a2a.ConditionalTaskStoreCompatibilityTest','com.openjiuwen.service.app.controller.a2a.RedisTaskStoreFirstCreateRealRedisTest'],
        'a1':['com.bankdemo.jiuwen.result.BankRootStreamClosureProcessTest','com.bankdemo.jiuwen.result.BankModelFailureRailTest','com.bankdemo.jiuwen.result.BankConfirmationRecoveryProcessTest','com.openjiuwen.service.app.orchestrator.BankBusinessResultHttpVerticalTest'],
        'six-suts':['com.openjiuwen.example.bankintent.intent.runtime.'+name for name in ('BankRestrictedRecoveryCompositionTest','BankRestrictedRecoveryRedisCompositionTest','IntentAgentCompositionRootProfileTest')]}
    summary={'complete':False,'scope':'C04 artifact gate only; native NOT_RUN','stages':{},'outputAttestationSha256':'c'*64}
    for phase, names in modules.items():
        must=['bank-demo-common','intent-agent-runtime'] if phase=='six-suts' else names
        owner={'runtime':'app','a1':'a1','six-suts':'intent-agent-runtime'}.get(phase,names[0])
        rows=[{'module':n,'suite':'owned.'+phase+'.'+n,'tests':1,'failures':0,'errors':0,'skipped':0,'skipCases':[],'xmlSha256':'a'*64} for n in must]
        rows += [{'module':owner,'suite':name,'tests':1,'failures':0,'errors':0,'skipped':0,'skipCases':[],'xmlSha256':'b'*64} for name in required.get(phase,[])]
        summary['stages'][phase]={'actual_exit':0,'sourceStable':True,'requiredModules':names,'mustReport':must,'requiredSuites':required.get(phase,[]),'suites':rows}
    return summary


class CandidateGateTest(unittest.TestCase):
    def test_unrelated_markdown_is_preserved_but_code_and_rule_drift_still_stop(self):
        with tempfile.TemporaryDirectory() as name:
            root=Path(name);subprocess.run(['git','init','-q',str(root)],check=True)
            (root/'AGENTS.md').write_text('initial rules')
            subprocess.run(['git','-C',str(root),'add','AGENTS.md'],check=True)
            subprocess.run(['git','-C',str(root),'-c','user.name=owned','-c','user.email=owned@example.invalid','commit','-qm','initial'],check=True)
            initial=subject.git(root,'rev-parse','HEAD');(root/'AGENTS.md').write_text('preserved user rules')
            docs=root/'docs/plans/unrelated';docs.mkdir(parents=True);(docs/'review.md').write_text('other writer document')
            with mock.patch.object(subject,'W',root):
                with self.assertRaises(Rejected):subject.worktree_rule_inputs()
                rules=subject.worktree_rule_inputs(['docs/plans/unrelated'])
                self.assertEqual({'AGENTS.md':subject.sha(root/'AGENTS.md')},rules)
                (docs/'script.py').write_text('unrelated executable code')
                with self.assertRaises(Rejected):subject.worktree_rule_inputs(['docs/plans/unrelated'])
                (docs/'script.py').unlink()
                config={'sourceMode':'snapshot','preservedUserRules':rules,'preservedDocumentPrefixes':['docs/plans/unrelated'],
                        'revisions':{'worktree':initial}}
                subprocess.run(['git','-C',str(root),'add','docs/plans/unrelated/review.md'],check=True)
                subprocess.run(['git','-C',str(root),'-c','user.name=owned','-c','user.email=owned@example.invalid','commit','-qm','docs only'],check=True)
                subject.pin_build_worktree(config)
                (root/'code.py').write_text('changed code')
                subprocess.run(['git','-C',str(root),'add','code.py'],check=True)
                subprocess.run(['git','-C',str(root),'-c','user.name=owned','-c','user.email=owned@example.invalid','commit','-qm','code input changed'],check=True)
                with self.assertRaises(Rejected):subject.pin_build_worktree(config)
            self.assertEqual('other writer document',(docs/'review.md').read_text())
    def test_runtime_reuse_requires_successful_full_phase_and_exact_source_outputs(self):
        self.assertTrue(hasattr(subject, 'runtime_reuse_inputs'), 'reuse must validate the closed Runtime phase explicitly')
        with tempfile.TemporaryDirectory() as name:
            root = Path(name); old = root / 'old'; new = root / 'new'
            for base in (old, new):
                (base / 'runtime').mkdir(parents=True); (base / 'runtime/Owned.java').write_text('owned source')
                (base / 'repository').mkdir()
            executable = root / 'owned-tool'; executable.write_text('owned executable')
            revisions = {'runtime': 'a' * 40, 'core': 'b' * 40}
            config = {'root': str(new), 'revisions': revisions, 'coreSha256': 'c' * 64,
                      'java': str(executable), 'maven': str(executable), 'redis': str(executable),
                      'unsupportedRedis': {'path': str(executable), 'sha256': subject.sha(executable)},
                      'executableInputs': {str(executable): subject.sha(executable)}}
            origin_config = {**config, 'root': str(old), 'revisions': {**revisions, 'worktree': 'd' * 40}}
            subject.write(old / 'preflight.json', origin_config)
            phase = old / 'evidence/runtime'; phase.mkdir(parents=True)
            before = subject.source_manifest(old / 'runtime')
            subject.write(phase / 'source-before.json', before); subject.write(phase / 'source-after.json', before)
            modules = ('spec', 'common', 'agentcore', 'app'); suites = []
            for module in modules:
                folder = phase / 'xml' / module; folder.mkdir(parents=True)
                xml = folder / 'TEST-owned.xml'; xml.write_text('<testsuite name="owned.' + module
                    + '" tests="1" failures="0" errors="0" skipped="0"><testcase name="owned"/></testsuite>')
                suites.append({'module': module, 'suite': 'owned.' + module, 'tests': 1, 'failures': 0,
                               'errors': 0, 'skipped': 0, 'skipCases': [], 'xmlSha256': subject.sha(xml)})
            (phase / 'maven.log').write_text('owned full Runtime build')
            result = {'actual_exit': 0, 'sourceStable': True, 'requiredModules': list(modules), 'mustReport': list(modules),
                      'requiredSuites': [], 'suites': suites, 'logSha256': subject.sha(phase / 'maven.log')}
            subject.write(phase / 'result.json', result)
            subject.write(old / 'evidence/build-summary.json', {'complete': False, 'stages': {'runtime': result}})
            actual = {'actual_exit': 0, 'primaryError': None, 'cleanupErrors': [], 'ownedStillRunning': [],
                      'ownedIdentities': [], 'command': [str(executable), '-pl',
                          'service/agent-service-app,service/agent-service-adapters/agent-service-adapters-agentcore',
                          '-am', 'clean', 'install']}
            subject.write(phase / 'actual-exit.json', actual)
            original_exit_bytes = (phase / 'actual-exit.json').read_bytes()
            for module in subject.OUTPUT_MODULES[:4]:
                target = old / module / 'target'; (target / 'classes').mkdir(parents=True)
                (target / 'classes/Owned.class').write_bytes(b'owned compiled bytes')
                (target / 'owned.jar').write_bytes(b'owned packaged bytes')
            record = subject.runtime_reuse_inputs(new, config, old)
            self.assertEqual(8, len(record['outputs']))
            self.assertFalse(record['originalPipelineComplete'])
            (new / 'runtime/Owned.java').write_text('changed source')
            with self.assertRaises(Rejected): subject.runtime_reuse_inputs(new, config, old)
            (new / 'runtime/Owned.java').write_text('owned source')
            actual['command'].insert(1, '-Dtest=OnlyOne')
            (phase / 'actual-exit.json').write_text(json.dumps(actual))
            with self.assertRaises(Rejected): subject.runtime_reuse_inputs(new, config, old)
            actual['command'].remove('-Dtest=OnlyOne'); actual['actual_exit'] = 1
            (phase / 'actual-exit.json').write_text(json.dumps(actual))
            with self.assertRaises(Rejected): subject.runtime_reuse_inputs(new, config, old)
            actual['actual_exit'] = 0; (phase / 'actual-exit.json').write_bytes(original_exit_bytes)
            config['runtimeReuse'] = record
            changed = old / subject.OUTPUT_MODULES[0] / 'target/classes/Owned.class'
            changed.write_bytes(b'modified after qualification capture')
            with self.assertRaises(Rejected): subject.materialize_runtime_reuse(new, config)
            changed.write_bytes(b'owned compiled bytes')
            reused = subject.materialize_runtime_reuse(new, config)
            self.assertEqual(result, reused)
            self.assertEqual(record['outputs'], subject.runtime_reuse_inputs(new, config, old)['outputs'])
            copied = new / subject.OUTPUT_MODULES[0] / 'target/classes/Owned.class'
            self.assertFalse(changed.samefile(copied))
            for path in new.rglob('*'):
                if path.is_file(): path.chmod(0o666)
    def test_frozen_tree_copies_all_inputs_and_refuses_overwrite(self):
        self.assertTrue(hasattr(subject, 'freeze_tree'), 'complete UI/tool inputs must be copied, not referenced')
        with tempfile.TemporaryDirectory() as name:
            root = Path(name); source = root / 'source'; source.mkdir()
            (source / 'index.html').write_text('owned asset')
            (source / 'nested').mkdir(); (source / 'nested/module.js').write_text('owned dependency')
            target = root / 'release'
            record = subject.freeze_tree(source, target)
            self.assertEqual({'index.html', 'nested/module.js'}, set(record['files']))
            self.assertFalse((source / 'index.html').samefile(target / 'index.html'))
            (source / 'index.html').write_text('later development')
            self.assertEqual('owned asset', (target / 'index.html').read_text())
            with self.assertRaises(Rejected): subject.freeze_tree(source, target)
            for path in target.rglob('*'):
                if path.is_file(): path.chmod(0o666)
    def test_tracked_snapshot_is_real_copy_with_no_worktree_and_rejects_reentry_or_drift(self):
        self.assertTrue(hasattr(subject, 'export_source_snapshot'), 'candidate needs a source snapshot entrypoint')
        with tempfile.TemporaryDirectory() as name:
            root = Path(name); origin = root / 'origin'; origin.mkdir()
            subprocess.run(['git', 'init', '-q', str(origin)], check=True)
            (origin / 'pom.xml').write_bytes(b'<project/>\r\n')
            subprocess.run(['git', '-C', str(origin), 'add', '.'], check=True)
            subprocess.run(['git', '-C', str(origin), '-c', 'user.name=owned', '-c',
                            'user.email=owned@example.invalid', 'commit', '-qm', 'owned snapshot'], check=True)
            before = subject.git(origin, 'worktree', 'list', '--porcelain')
            target = root / 'snapshot'
            record = subject.export_source_snapshot(origin, target)
            self.assertEqual(before, subject.git(origin, 'worktree', 'list', '--porcelain'))
            self.assertEqual((origin / 'pom.xml').read_bytes(), (target / 'pom.xml').read_bytes())
            self.assertFalse((origin / 'pom.xml').samefile(target / 'pom.xml'))
            self.assertFalse((target / '.git').exists())
            self.assertEqual(subject.sha(origin / 'pom.xml'), record['files']['pom.xml'])
            with self.assertRaises(Rejected): subject.export_source_snapshot(origin, target)
            (origin / 'pom.xml').write_text('changed')
            with self.assertRaises(Rejected): subject.export_source_snapshot(origin, root / 'dirty-copy')

    def test_native_root_wiring_real_redis_gate_cannot_be_implicitly_skipped(self):
        redis='-Dfeat037.redis.executable=owned-redis.exe'
        value=subject.six_sut_stage(Path('owned-demo'),['intent-agent-runtime'],redis)
        with self.subTest(contract='owned Redis executable reaches actual Maven phase'):
            self.assertIn(redis,value[2])
        with self.subTest(contract='composition suites cannot silently become optional'):
            required={'com.openjiuwen.example.bankintent.intent.runtime.'+name for name in (
                'BankRestrictedRecoveryCompositionTest','BankRestrictedRecoveryRedisCompositionTest',
                'IntentAgentCompositionRootProfileTest')}
            self.assertTrue(required.issubset(set(value[4])))

    @unittest.skipUnless(os.name=='nt','Windows filesystem boundary')
    def test_real_long_source_path_is_hashed_instead_of_becoming_missing(self):
        with tempfile.TemporaryDirectory() as name:
            root=Path(name);folder=root
            while len(str(folder))<240:folder=folder/('source-segment-'+'x'*20)
            long_file=folder/('input-'+'x'*50+'.java')
            extended=Path('\\\\?\\'+str(long_file))
            extended.parent.mkdir(parents=True);extended.write_bytes(b'owned-long-source-input')
            self.assertGreater(len(str(long_file)),260)
            try:
                try:manifest=subject.source_manifest(root)
                except (OSError,Rejected) as error:self.fail('EXISTING_LONG_SOURCE_MUST_BE_HASHED: '+type(error).__name__)
                self.assertEqual(subject.sha(extended),manifest[long_file.relative_to(root).as_posix()])
                with self.subTest(contract='other artifact hash calls use the same long-path identity'):
                    try:self.assertEqual(subject.sha(extended),subject.sha(long_file))
                    except OSError as error:self.fail('LONG_ARTIFACT_HASH_FAILED: '+type(error).__name__)
                report=extended.parent/('TEST-'+('suite-name-'*6)+'.xml')
                report.write_text('<testsuite name="owned" tests="1" failures="0" errors="0" skipped="0"><testcase name="owned"/></testsuite>')
                with self.subTest(contract='long report roots cannot become a silent empty suite'):
                    rows=subject.read_reports({'owned':folder},root/'archive')
                    self.assertEqual(1,len(rows));self.assertEqual(1,rows[0]['tests'])
            finally:
                # Only created files and empty parents; never a recursive computed delete.
                owned=Path('\\\\?\\'+str(root));extended.unlink();parent=extended.parent
                if 'report' in locals() and report.exists():report.unlink()
                while parent!=owned:
                    self.assertTrue(parent.is_relative_to(owned));parent.rmdir();parent=parent.parent


    def test_external_carrier_is_git_exact_and_required_at_build_boundaries(self):
        with tempfile.TemporaryDirectory() as name:
            root=Path(name);repo=root/'repo';repo.mkdir();target=root/'closure';target.mkdir()
            subprocess.run(['git','init','-q',str(repo)],check=True)
            (repo/'.gitattributes').write_text('* text eol=crlf\n')
            relative='test/observability/fixtures/BankRootStreamClosureCarrier.java'
            source=repo/relative;source.parent.mkdir(parents=True);source.write_bytes(b'owned\r\ncarrier\r\n')
            subprocess.run(['git','-C',str(repo),'add','.'],check=True,stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)
            subprocess.run(['git','-C',str(repo),'-c','user.name=owned','-c','user.email=owned@example.invalid','commit','-qm','owned fixture'],check=True)
            revision=subject.git(repo,'rev-parse','HEAD')
            fixtures=subject.export_build_fixtures(repo,revision,target)
            self.assertEqual(b'owned\ncarrier\n',(target/relative).read_bytes())
            subject.verify_build_fixtures(target,fixtures)
            with self.subTest(fault='missing fixture declaration'),self.assertRaises(Rejected):subject.verify_build_fixtures(target,{})
            (target/relative).write_bytes(b'changed')
            with self.subTest(fault='carrier drift'),self.assertRaises(Rejected):subject.verify_build_fixtures(target,fixtures)
            changed=copy.deepcopy(fixtures);changed[relative]['sha256']=subject.sha(target/relative)
            with self.subTest(fault='coordinated file and SHA cannot borrow the original Git blob'),self.assertRaises(Rejected):
                subject.verify_build_fixtures(target,changed)
            (target/relative).unlink()
            with self.subTest(fault='carrier missing'),self.assertRaises(Rejected):subject.verify_build_fixtures(target,fixtures)

    def test_current_observation_role_shape_is_bound_to_source_poms(self):
        with tempfile.TemporaryDirectory() as name:
            demo=Path(name)
            for role in subject.ROLES:
                p=demo/(role+'-agent-runtime/pom.xml');p.parent.mkdir()
                dep='<dependency><groupId>com.bankdemo.jiuwen</groupId><artifactId>business-result</artifactId><version>0.1.2</version></dependency>'
                p.write_text('<project xmlns="http://maven.apache.org/POM/4.0.0"><dependencies>'+
                    (dep if role!='general-assistant' else '')+'</dependencies></project>')
            self.assertEqual([r for r in subject.ROLES if r!='general-assistant'],subject.validated_observation_roles(demo))
            p=demo/'general-assistant-agent-runtime/pom.xml';p.write_text((demo/'wealth-advisor-agent-runtime/pom.xml').read_text())
            with self.assertRaises(Rejected):subject.validated_observation_roles(demo)
            p.write_text('<project xmlns="http://maven.apache.org/POM/4.0.0"><dependencies/></project>')
            p=demo/'wealth-advisor-agent-runtime/pom.xml';p.write_text('<project xmlns="http://maven.apache.org/POM/4.0.0"><dependencies/></project>')
            with self.assertRaises(Rejected):subject.validated_observation_roles(demo)

    def test_certification_requires_all_same_batch_successful_stages(self):
        value=certification_fixture()
        self.assertEqual(set(value['stages']),set(subject.certification_stages(value)))
        mutations=[lambda x:x['stages'].pop('a1'),lambda x:x.update(complete=True),
            lambda x:x['stages']['a1'].update(actual_exit=1),lambda x:x['stages']['runtime'].update(sourceStable=False),
            lambda x:x['stages']['six-suts'].update(requiredSuites=[]),
            lambda x:x['stages']['a1']['suites'][0].update(failures=1),
            lambda x:x['stages']['six-suts']['suites'][-1].update(skipped=1,skipCases=['disabled']),
            lambda x:x['stages']['runtime'].update(requiredModules=['app'],mustReport=['app'])]
        for mutate in mutations:
            changed=copy.deepcopy(value);mutate(changed)
            with self.subTest(mutation=mutate),self.assertRaises(Rejected):subject.certification_stages(changed)

    def test_snapshot_certification_keeps_current_runtime_and_deployment_suites_required(self):
        value = certification_fixture()
        required = {'runtime': [
            'com.openjiuwen.service.app.controller.a2a.push.DurablePushHttpDeliveryTest',
            'com.openjiuwen.service.app.controller.a2a.push.DurablePushRuntimeTest',
            'com.openjiuwen.service.app.hosting.HostedDurablePushTest'],
            'ext': ['com.openjiuwen.service.adapters.agentcore.ext.autoconfigure.DurablePushDeploymentAutoConfigurationTest']}
        for name, names in required.items():
            row = value['stages'][name]; row['requiredSuites'].extend(names)
            for suite in names:
                row['suites'].append({**row['suites'][0], 'module': 'app' if name == 'runtime' else 'ext', 'suite': suite})
        self.assertEqual(set(value['stages']), set(subject.certification_stages(value, 'snapshot')))
        value['stages']['ext']['suites'] = [r for r in value['stages']['ext']['suites'] if r['suite'] not in required['ext']]
        with self.assertRaises(Rejected): subject.certification_stages(value, 'snapshot')

    def test_certify_cli_rejects_an_incomplete_batch_without_creating_a_release(self):
        with tempfile.TemporaryDirectory() as name:
            root=Path(name);(root/'evidence').mkdir()
            (root/'preflight.json').write_text(json.dumps({'root':str(root)}))
            summary=certification_fixture();summary['stages'].pop('a1')
            original=root/'evidence/build-summary.json';original.write_text(json.dumps(summary));before=original.read_bytes()
            r=subprocess.run([sys.executable,str(Path(subject.__file__)),'certify','--root',str(root),
                '--certificate-dir',str(root/'certificate')],capture_output=True)
            self.assertNotEqual(0,r.returncode)
            self.assertIn(b'CERTIFICATION_FRESH_STAGE_SET_INCOMPLETE',r.stderr)
            self.assertEqual(before,original.read_bytes());self.assertFalse((root/'release').exists())
            self.assertFalse((root/'certificate').exists())

    def test_original_tool_provenance_accepts_only_exact_git_or_uniform_checkout_eol(self):
        raw=b'owned source\nsecond line\n'
        self.assertEqual('git-blob',subject.original_tool_materialization(raw,subject.hashlib.sha256(raw).hexdigest()))
        self.assertEqual('git-blob-with-CRLF',subject.original_tool_materialization(raw,
            subject.hashlib.sha256(raw.replace(b'\n',b'\r\n')).hexdigest()))
        for bad in [subject.hashlib.sha256(raw+b'changed').hexdigest(),True,'not-a-digest']:
            with self.subTest(value=bad),self.assertRaises(Rejected):subject.original_tool_materialization(raw,bad)

    def test_current_consistency_without_a_producer_output_record_is_not_eligible(self):
        for value in [None,True,'bad','A'*64]:
            summary=certification_fixture()
            if value is None:summary.pop('outputAttestationSha256')
            else:summary['outputAttestationSha256']=value
            with self.subTest(digest=value),self.assertRaises(Rejected):subject.certification_stages(summary)

    def test_producer_snapshot_fences_coordinated_output_replacement_and_proof_drift(self):
        with tempfile.TemporaryDirectory() as name:
            root=Path(name);(root/'evidence').mkdir()
            for module in subject.OUTPUT_MODULES:
                classes=root/module/'target/classes';classes.mkdir(parents=True)
                (classes/'Owned.class').write_bytes(b'original-class');(classes/'owned-resource.txt').write_bytes(b'original-resource')
                (classes.parent/'owned.jar').write_bytes(b'original-jar')
            repo=root/'repository';repo.mkdir();(repo/'owned.jar').write_bytes(b'installed-original')
            for phase in subject.CERT_STAGES:
                p=root/'evidence'/phase;p.mkdir();(p/'result.json').write_text('{}')
            (root/'evidence/all-source-after.json').write_text('{}')
            config={'revisions':{'worktree':'1'*40}};digest=subject.capture_output_attestation(root,config)
            summary={'outputAttestationSha256':digest}
            subject.verify_output_attestation(root,summary,config)
            self.assertEqual(13,len(subject.OUTPUT_MODULES))
            (root/'release').mkdir();subject.copy_output_attestation(root)
            self.assertFalse((root/'release/output-attestation.json').samefile(root/'evidence/output-attestation.json'))
            self.assertEqual(digest,subject.sha(root/'release/output-attestation.json'))
            target=root/subject.OUTPUT_MODULES[0]/'target'
            (target/'classes/Owned.class').write_bytes(b'replaced-class');(target/'owned.jar').write_bytes(b'replaced-jar')
            with self.subTest(fault='coordinated class and jar'),self.assertRaises(Rejected):subject.verify_output_attestation(root,summary,config)
            (target/'classes/Owned.class').write_bytes(b'original-class');(target/'owned.jar').write_bytes(b'original-jar')
            (target/'classes/owned-resource.txt').write_bytes(b'replaced-resource')
            with self.subTest(fault='resource'),self.assertRaises(Rejected):subject.verify_output_attestation(root,summary,config)
            (target/'classes/owned-resource.txt').write_bytes(b'original-resource');(target/'classes/new.class').write_bytes(b'extra')
            with self.subTest(fault='added output'),self.assertRaises(Rejected):subject.verify_output_attestation(root,summary,config)
            (target/'classes/new.class').unlink();(repo/'owned.jar').write_bytes(b'replaced-repository')
            with self.subTest(fault='installed library'),self.assertRaises(Rejected):subject.verify_output_attestation(root,summary,config)
            (repo/'owned.jar').write_bytes(b'installed-original');(root/'evidence/runtime/result.json').write_text('{"changed":true}')
            with self.subTest(fault='stage binding'),self.assertRaises(Rejected):subject.verify_output_attestation(root,summary,config)
            (root/'evidence/runtime/result.json').write_text('{}');(root/'evidence/all-source-after.json').write_text('{"changed":true}')
            with self.subTest(fault='source binding'),self.assertRaises(Rejected):subject.verify_output_attestation(root,summary,config)
            (root/'evidence/all-source-after.json').write_text('{}')
            subject.verify_output_attestation(root,summary,config)
            (target/'owned.jar').unlink()
            with self.subTest(fault='missing jar'),self.assertRaises(Rejected):subject.verify_output_attestation(root,summary,config)
            (target/'owned.jar').write_bytes(b'original-jar');(target/'classes/Owned.class').unlink()
            with self.subTest(fault='empty class set'),self.assertRaises(Rejected):subject.verify_output_attestation(root,summary,config)
            linked=target/'classes/Owned.class';linked.symlink_to(repo/'owned.jar')
            with self.subTest(fault='linked output'),self.assertRaises(Rejected):subject.verify_output_attestation(root,summary,config)
            linked.unlink();linked.write_bytes(b'original-class')
            subject.verify_output_attestation(root,summary,config)
            proof=root/'evidence/output-attestation.json';proof.write_bytes(proof.read_bytes()+b' ')
            with self.subTest(fault='proof bytes'),self.assertRaises(Rejected):subject.verify_output_attestation(root,summary,config)

    def test_pinned_template_cannot_change_or_lose_its_preflight_digest(self):
        with tempfile.TemporaryDirectory() as name:
            template=Path(name)/'role-lock.json';original={'frozen_artifacts':{'backend':{'source':'owned-original'}}}
            template.write_text(json.dumps(original));config={'templateLock':str(template),'templateLockSha256':subject.sha(template)}
            self.assertEqual(original,subject.load_pinned_template(config))
            with self.subTest(fault='missing digest'), self.assertRaises(Rejected):subject.load_pinned_template({'templateLock':str(template)})
            template.write_text(json.dumps({'frozen_artifacts':{'backend':{'source':'foreign'}}}))
            with self.subTest(fault='template changed'), self.assertRaises(Rejected):subject.load_pinned_template(config)


    def test_required_module_must_have_executed_success_not_only_skips(self):
        bad=stage();bad['requiredSuites']=[];bad['suites'][0].update(tests=2,skipped=2,skipCases=['one','two'])
        with self.assertRaises(Rejected):subject.validate_stage(bad)

    def test_missing_unreadable_or_linked_source_trees_cannot_be_empty_success(self):
        with tempfile.TemporaryDirectory() as name:
            root=Path(name)
            with self.assertRaises(Rejected):subject.source_manifest(root/'missing')
            (root/'pom.xml').write_text('owned')
            def unreadable(*a,**kw):
                if kw.get('onerror'):kw['onerror'](PermissionError('owned traversal failure'))
                return iter([])
            with mock.patch.object(subject.os,'walk',side_effect=unreadable):
                with self.assertRaises(Rejected):subject.source_manifest(root)
            outside=root/'outside';outside.mkdir();(outside/'secret-source.txt').write_text('synthetic')
            source=root/'source';source.mkdir();(source/'pom.xml').write_text('owned')
            (source/'linked').symlink_to(outside,target_is_directory=True)
            with self.assertRaises(Rejected):subject.source_manifest(source)

    def test_inherited_build_selection_and_spring_injection_are_not_passed_on(self):
        with tempfile.TemporaryDirectory() as name:
            root=Path(name);(root/'evidence').mkdir();source=root/'source';source.mkdir();(source/'pom.xml').write_text('owned')
            captured={};failure=OSError('owned startup stops before executing anything')
            def launch(*a,**kw):captured.update(kw['env']);raise failure
            injection={'MAVEN_ARGS':'-Dtest=OnlyOne','MAVEN_OPTS':'-DskipTests=true','SPRING_APPLICATION_JSON':'{"owned":"synthetic"}',
                       'SPRING_CONFIG_LOCATION':'synthetic','OPENJIUWEN_SERVICE_MIDDLEWARE_CHECKPOINTER_TYPE':'redis'}
            # Rebuilding the process environment drops empty Git config values on Windows.
            # Inject into the mapping read by run_stage without clearing the parent environment.
            with mock.patch.object(subject.os, 'environ', {**os.environ, **injection}), \
                    mock.patch.object(subject.subprocess, 'Popen', side_effect=launch):
                with self.assertRaises(OSError):subject.run_stage('owned',source,['clean','test'],{'root':str(root),'java':sys.executable,'maven':'not-started'}, {'app':'.'},[])
            self.assertTrue(all(key not in captured for key in injection if key != 'MAVEN_OPTS'))
            self.assertEqual('-Dfile.encoding=UTF-8', captured['MAVEN_OPTS'])

    def test_wait_failure_reaps_real_owned_grandchild_and_preserves_primary(self):
        with tempfile.TemporaryDirectory() as name:
            root=Path(name);(root/'evidence').mkdir();source=root/'source';source.mkdir();(source/'pom.xml').write_text('owned')
            marker=root/'grandchild.pid';parents=[];children=[];real_popen=subprocess.Popen;primary=KeyboardInterrupt()
            code='import subprocess,sys,time,pathlib; p=subprocess.Popen([sys.executable,"-c","import time;time.sleep(30)"]);pathlib.Path(sys.argv[1]).write_text(str(p.pid));time.sleep(30)'
            def launch(*a,**kw):
                parent=real_popen([sys.executable,'-c',code,str(marker)],**{k:v for k,v in kw.items() if k!='cwd'},cwd=source)
                parents.append(parent);deadline=time.monotonic()+5
                while not marker.exists() and time.monotonic()<deadline:time.sleep(.01)
                self.assertTrue(marker.exists());child=psutil.Process(int(marker.read_text()));children.append((child,child.create_time()))
                real_wait=parent.wait;count=0
                def wait(*a,**kw):
                    nonlocal count
                    count+=1
                    if count==1:raise primary
                    return real_wait(*a,**kw)
                parent.wait=wait;return parent
            try:
                with mock.patch.object(subject.subprocess,'Popen',side_effect=launch):
                    with self.assertRaises(KeyboardInterrupt) as caught:subject.run_stage('owned',source,['clean','test'],{'root':str(root),'java':sys.executable,'maven':'not-started'},{'app':'.'},[])
                self.assertIs(primary,caught.exception)
                self.assertFalse(children[0][0].is_running(),'MAVEN_PARENT_EXIT_MUST_NOT_LEAVE_ITS_JVM_SUBTREE_RUNNING')
            finally:
                for child,created in children:
                    if child.is_running() and child.create_time()==created:child.kill();child.wait(timeout=5)
                for parent in parents:
                    if parent.poll() is None:parent.kill()
                    parent.wait(timeout=5)

    def test_xml_counter_cannot_claim_nonexistent_testcases(self):
        with tempfile.TemporaryDirectory() as name:
            root=Path(name);reports=root/'reports';reports.mkdir()
            (reports/'TEST-owned.xml').write_text('<testsuite name="owned" tests="2" failures="0" errors="0" skipped="0"/>')
            with self.assertRaises(Rejected):subject.read_reports({'app':reports},root/'archive')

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

    def test_export_uses_git_blob_bytes_despite_checkout_eol_rules(self):
        with tempfile.TemporaryDirectory() as name:
            root=Path(name);repo=root/'repo';repo.mkdir()
            subprocess.run(['git','init','-q',str(repo)],check=True)
            (repo/'module').mkdir();(repo/'.gitattributes').write_text('* text eol=crlf\n')
            (repo/'module/pom.xml').write_bytes(b'first\r\nsecond\r\n')
            subprocess.run(['git','-C',str(repo),'add','.'],check=True,stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)
            subprocess.run(['git','-C',str(repo),'-c','user.name=owned','-c','user.email=owned@example.invalid','commit','-qm','owned fixture'],check=True)
            revision=subject.git(repo,'rev-parse','HEAD');export=root/'export'
            origin=subject.export_git_blobs(repo,revision,'module',export)
            self.assertEqual(b'first\nsecond\n',(export/'pom.xml').read_bytes())
            self.assertEqual(subject.sha(export/'pom.xml'),origin['pom.xml']['sha256'])
            with self.assertRaises(Rejected):subject.export_git_blobs(repo,revision,'module',export)


if __name__=='__main__':unittest.main()
