"""Deployment-only money opt-in: no live services or credentials."""
import copy
import importlib.util
import json
from pathlib import Path
import tempfile
import unittest

PATH=Path(__file__).resolve().parents[2]/'scripts/observability/run-jiuwen-native-window.py'


class MoneyProfileTest(unittest.TestCase):
    def setUp(self):
        spec=importlib.util.spec_from_file_location('money_window',PATH)
        self.m=importlib.util.module_from_spec(spec);spec.loader.exec_module(self.m)
        self.tmp=tempfile.TemporaryDirectory();self.addCleanup(self.tmp.cleanup);self.root=Path(self.tmp.name)
        (self.root/'sut-manifest-experiment.json').write_text('{}',encoding='utf-8')
        (self.root/'role-lock.json').write_text('{}',encoding='utf-8')
        self.controller=self.root/'controller.py';self.controller.write_text('# controlled',encoding='utf-8')
        self.profile={'schema':1,'profileId':'consumer-transfer-money-v1','system_key':'mobile-bank-jiuwen-java','enabled_roles':['transfer'],
            'manifest_sha256':self.m.digest(self.root/'sut-manifest-experiment.json'),
            'role_lock_sha256':self.m.digest(self.root/'role-lock.json'),'controller_sha256':self.m.digest(self.controller)}
        self.file=self.root/'money-profile.json';self.save(self.profile)

    def save(self,value):self.file.write_text(json.dumps(value),encoding='utf-8')
    def command(self,role):return ['java','-Xmx192m','-jar',str(self.root/('bank-'+role+'-agent-runtime-0.1.2.jar')),'--server.port=18202']

    def test_missing_profile_is_off_and_exact_profile_is_bound_to_all_three_hashes(self):
        self.assertIsNone(self.m.load_money_profile(None,self.root,self.controller))
        self.assertEqual(self.profile,self.m.load_money_profile(self.file,self.root,self.controller))
        for key in ('manifest_sha256','role_lock_sha256','controller_sha256'):
            bad={**self.profile,key:'0'*64};self.save(bad)
            with self.assertRaisesRegex(RuntimeError,'MONEY_PROFILE_BINDING_MISMATCH'):self.m.load_money_profile(self.file,self.root,self.controller)

    def test_closed_shape_namespace_and_transfer_only(self):
        for change in ({'schema':True},{'schema':2},{'enabled_roles':['intent']},{'enabled_roles':['transfer','balance']},
                       {'system_key':'untrusted-value'},{'unexpected':'value'},{'profileId':'other'}):
            self.save({**self.profile,**change})
            with self.assertRaisesRegex(RuntimeError,'MONEY_PROFILE_INVALID'):self.m.load_money_profile(self.file,self.root,self.controller)
        self.file.write_text('{malformed',encoding='utf-8')
        with self.assertRaisesRegex(RuntimeError,'MONEY_PROFILE_INVALID'):self.m.load_money_profile(self.file,self.root,self.controller)

    def test_durable_money_combination_requires_exact_explicit_new_profile(self):
        spec=importlib.util.spec_from_file_location('controlled_deployment',PATH.with_name('jiuwen-durable-deployment.py'))
        deployment=importlib.util.module_from_spec(spec);spec.loader.exec_module(deployment)
        ports={'reranker':18099, **{r:18200+i for i,r in enumerate(deployment.ROLES)},
               'gateway':18310,'backend':19090,'collectorGrpc':14317,'collectorHttp':14318,
               'collectorPrometheus':19464,'collectorHealth':23133,'collectorTelemetry':18887,
               'mobile':18478,'observability':18765,'redis':16381}
        self.m.validate_native_profiles(None,None,None,ports)
        self.m.validate_native_profiles(None,None,self.profile,ports)
        for args in [(),('BUSINESS_ARTIFACTS_V2',),('BUSINESS_ARTIFACTS_V2','DELAY_REMOTE_FINAL_V2',1000)]:
            old=deployment.public_profile(ports,'d'*64,*args)
            self.m.validate_native_profiles(deployment,old,None,ports)
            with self.assertRaisesRegex(RuntimeError,'NO_MONEY_DURABLE_PROFILE_CONFLICT'):
                self.m.validate_native_profiles(deployment,old,self.profile,ports)
        current=deployment.public_profile(ports,'d'*64,'BUSINESS_ARTIFACTS_V2','DELAY_REMOTE_FINAL_V2',1000,'BANK_PREPARED_V1')
        self.m.validate_native_profiles(deployment,current,self.profile,ports)
        with self.assertRaisesRegex(RuntimeError,'RESTRICTED_TRANSFER_MONEY_PROFILE_REQUIRED'):
            self.m.validate_native_profiles(deployment,current,None,ports)
        with self.assertRaisesRegex(RuntimeError,'MONEY_PROFILE_INVALID'):
            self.m.validate_native_profiles(deployment,current,{**self.profile,'enabled_roles':['intent']},ports)
        with self.assertRaises(RuntimeError):
            self.m.validate_native_profiles(deployment,{**current,'inputSourceMode':'PUBLIC_INPUT_REQUIRED'},self.profile,ports)

    def test_only_transfer_can_enable_and_default_is_explicitly_off(self):
        for role in ('intent','balance','transfer','wealth-advisor','wealth-purchase','general-assistant'):
            for profile in (None,self.profile):
                command=self.command(role);environment={'SAFE':'keep'}
                actual,env=self.m.prepare_agent_launch(role,command,environment,profile)
                enabled=profile is not None and role=='transfer'
                self.assertEqual([f'--bank.money-execution.enabled={str(enabled).lower()}'],[a for a in actual if a.startswith('--bank.money-execution.enabled=')])
                self.assertEqual(['--bank.money-execution.system-key=mobile-bank-jiuwen-java'] if enabled else [],[a for a in actual if a.startswith('--bank.money-execution.system-key=')])
                self.assertEqual(environment,env);self.assertEqual(self.command(role),command)

    def test_dispatch_requires_frozen_declaration_and_a_fresh_schema_four_window(self):
        profile = {**self.profile, 'profileId': self.m.MONEY_DISPATCH_PROFILE}
        self.save(profile)
        self.assertEqual(profile, self.m.load_money_profile(self.file, self.root, self.controller))
        baseline = {'nativeTransferDispatch': self.m.MONEY_DISPATCH_DECLARATION,
                    'nativeDatabaseMode': 'fresh-isolated-v1'}
        current = {'schema': 4}
        self.m.validate_dispatch_deployment(baseline, current, profile, True, False)
        self.m.validate_dispatch_deployment({}, current, self.profile, True, False)
        for arguments in (
                ({}, current, profile, True, False),
                (baseline, current, None, True, False),
                (baseline, current, self.profile, True, False),
                (baseline, {'schema': 3}, profile, True, False),
                (baseline, current, profile, False, False),
                (baseline, current, profile, True, True),
                ({**baseline, 'nativeDatabaseMode': 'owned-copy'}, current, profile, True, False),
                ({**baseline, 'legacySdkQueryBridge': 'readonly-root-v1'}, current, profile, True, False)):
            with self.subTest(arguments=arguments), self.assertRaisesRegex(RuntimeError, 'NATIVE_TRANSFER_DISPATCH_PROFILE_INVALID'):
                self.m.validate_dispatch_deployment(*arguments)

    def test_dispatch_flags_only_exist_on_the_owned_transfer_role(self):
        dispatch = {**self.profile, 'profileId': self.m.MONEY_DISPATCH_PROFILE}
        controlled = ['--bank.money-execution.pending-projection.enabled=true',
                      '--bank.money-execution.decisions.enabled=true']
        for role in self.m.MONEY_ROLES:
            for profile in (None, self.profile, dispatch):
                command, env = self.m.prepare_agent_launch(role, self.command(role),
                    {'BANK_MONEY_EXECUTION_DECISIONS_ENABLED': 'true'}, profile)
                self.assertEqual({}, env)
                self.assertEqual(controlled if role == 'transfer' and profile == dispatch else [],
                                 [arg for arg in command if arg in controlled])
        for flag in controlled:
            with self.assertRaisesRegex(RuntimeError, 'MONEY_AGENT_OPTIONS_CONFLICT'):
                self.m.prepare_agent_launch('transfer', self.command('transfer') + [flag], {}, dispatch)

    def test_inherited_money_and_json_jvm_injection_are_removed_without_echo(self):
        env={'BANK_MONEY_EXECUTION_ENABLED':'true','bank.money-execution.system-key':'wrong',
            'SPRING_APPLICATION_JSON':'private-config','JAVA_TOOL_OPTIONS':'private-config','_JAVA_OPTIONS':'private-config','JDK_JAVA_OPTIONS':'private-config','SAFE':'keep'}
        command,actual=self.m.prepare_agent_launch('intent',self.command('intent'),env,self.profile)
        self.assertEqual({'SAFE':'keep'},actual);self.assertIn('--bank.money-execution.enabled=false',command)
        self.assertIn('SPRING_APPLICATION_JSON',env)

    def test_conflicting_options_and_wrong_actual_jar_or_role_fail_before_spawn(self):
        for option in ('--bank.money-execution.enabled=true','-Dbank.money-execution.system-key=wrong','--spring.application.json=wrong'):
            with self.assertRaisesRegex(RuntimeError,'MONEY_AGENT_OPTIONS_CONFLICT'):
                self.m.prepare_agent_launch('transfer',self.command('transfer')+[option],{},self.profile)
        for role,cmd in [('intent',self.command('transfer')),('external',self.command('transfer'))]:
            with self.assertRaisesRegex(RuntimeError,'MONEY_AGENT_ROLE_MISMATCH'):self.m.prepare_agent_launch(role,cmd,{},self.profile)
        with self.assertRaisesRegex(RuntimeError,'MONEY_PROFILE_INVALID'):
            self.m.prepare_agent_launch('intent',self.command('intent'),{},{**self.profile,'enabled_roles':['intent']})

    def test_money_redis_requires_aof_always_and_default_retains_old_contract(self):
        guarded=self.m.redis_launch_command('owned-redis',self.root,16382,self.profile)
        legacy=self.m.redis_launch_command('owned-redis',self.root,16382,None)
        self.assertEqual('yes',guarded[guarded.index('--appendonly')+1]);self.assertEqual('always',guarded[guarded.index('--appendfsync')+1])
        self.assertNotIn('--appendfsync',legacy);self.assertEqual('owned-redis',guarded[0])

    def test_relaxed_property_aliases_cannot_survive_environment_or_command_filter(self):
        env={'BANK_MONEYEXECUTION_ENABLED':'true','bank.moneyExecution.enabled':'true',
             'spring.application.json':'private-config','SAFE':'keep'}
        _,actual=self.m.prepare_agent_launch('intent',self.command('intent'),env,self.profile)
        self.assertEqual({'SAFE':'keep'},actual)
        for option in ('--bank.moneyExecution.enabled=true','-DBANK_MONEYEXECUTION_ENABLED=true','--springApplicationJson=private-config'):
            with self.assertRaisesRegex(RuntimeError,'MONEY_AGENT_OPTIONS_CONFLICT'):
                self.m.prepare_agent_launch('intent',self.command('intent')+[option],{},self.profile)

    def test_duplicate_json_keys_are_rejected_even_when_last_value_is_valid(self):
        valid=json.dumps(self.profile)
        for key,value in [('enabled_roles',['intent']),('system_key','other'),('manifest_sha256','0'*64),
                          ('controller_sha256','0'*64),('role_lock_sha256','0'*64)]:
            text='{'+json.dumps(key)+':'+json.dumps(value)+','+valid[1:]
            self.file.write_text(text,encoding='utf-8')
            with self.assertRaisesRegex(RuntimeError,'MONEY_PROFILE_INVALID'):
                self.m.load_money_profile(self.file,self.root,self.controller)

    def test_owned_restart_keeps_exact_guarded_command_and_environment(self):
        command,environment=self.m.prepare_agent_launch('transfer',self.command('transfer'),{'SAFE':'keep'},self.profile)
        artifact=Path(command[command.index('-jar')+1]);artifact.write_bytes(b'owned-fixture')
        class Child:
            def __init__(self,pid):self.pid=pid;self.code=None
            def poll(self):return self.code
            def terminate(self):self.code=1
            def wait(self,timeout):return self.code
        owned={'transfer':{'process':Child(123),'created':1.0,'command':command,'env':environment,'cwd':self.root,
                           'artifact':str(artifact),'sha256':self.m.digest(artifact)}}
        captured=[]
        def spawn(role,actual,cwd,env,path):
            captured.append((list(actual),dict(env)))
            owned[role]={**owned[role],'process':Child(456),'created':2.0}
        result=self.m.perform_control({'roles':['transfer'],'action':'restart'},owned,spawn,identity=lambda pid:1.0)
        self.assertEqual('DONE',result['state']);self.assertEqual([(command,environment)],captured)
        self.assertEqual(1,result['outcomes'][0]['previous']['exit_code'])
        self.assertIsNone(result['outcomes'][0]['current']['exit_code'])


if __name__=='__main__':unittest.main()
