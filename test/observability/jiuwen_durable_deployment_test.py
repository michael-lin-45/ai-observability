import importlib.util
import os
from pathlib import Path
import unittest
import copy
import base64
import json


PLATFORM = Path(__file__).resolve().parents[2]
if not os.environ.get('SPL_APP'):
    raise RuntimeError('Run J-jiuwen-deployment with --app pointing to the independent application checkout')
APP = Path(os.environ['SPL_APP']).resolve(strict=True)
if APP == PLATFORM or not (APP / 'demo').is_dir() or (APP / 'observability').exists():
    raise RuntimeError('Expected independent application source')
PATH = APP / 'scripts/observability/jiuwen-durable-deployment.py'


class DurableDeploymentTest(unittest.TestCase):
    def setUp(self):
        spec = importlib.util.spec_from_file_location('owned_durable_deployment', PATH)
        self.m = importlib.util.module_from_spec(spec); spec.loader.exec_module(self.m)
        self.ports = {'reranker': 18099, **{role: 18200+i for i,role in enumerate(self.m.ROLES)},
                      'gateway':18310,'backend':19090,'collectorGrpc':14317,'collectorHttp':14318,
                      'collectorPrometheus':19464,'collectorHealth':23133,'collectorTelemetry':18887,
                      'mobile':18478,'observability':18765,'redis':16381}

    def test_root_and_leaf_configs_use_production_binding_and_distinct_controlled_references(self):
        profile = self.m.public_profile(self.ports, 'a'*64)
        root = self.m.agent_properties(profile, self.ports, 'intent')['openjiuwen']['service']['a2a']
        self.assertEqual('ROOT', root['terminal-delivery']['profile'])
        self.assertEqual(['127.0.0.1'], root['callback-allowed-hosts'])
        self.assertEqual('RECEIVER', root['durable-push']['role'])
        self.assertFalse(root['durable-push']['require-callback'])
        self.assertEqual('deploymentDurablePushBindings', root['durable-push']['bindings-ref'])
        target = root['durable-push']['deployment']['targets'][0]
        self.assertEqual('intent-bank-router', target['local']['agent'])
        self.assertEqual(5, len(target['pairs']))
        self.assertEqual(10, len(target['key-environment-by-reference-and-id']))
        self.assertEqual(5, len(target['credential-environment-by-reference']))
        self.assertEqual(15, len(self.m.required_environment(profile, self.ports, 'intent')))
        for role in self.m.ROLES[1:]:
            props = self.m.agent_properties(profile, self.ports, role)
            self.assertNotIn('bank', props)
            a2a = props['openjiuwen']['service']['a2a']; leaf = a2a['durable-push']['deployment']['targets'][0]
            self.assertTrue(a2a['terminal-delivery']['recovery']['enabled'])
            self.assertEqual('SDK_ONLY', a2a['terminal-delivery']['profile'])
            self.assertEqual('SENDER', a2a['durable-push']['role'])
            self.assertTrue(a2a['durable-push']['require-callback'])
            self.assertEqual(1, len(leaf['pairs'])); pair = leaf['pairs'][0]
            self.assertEqual(leaf['local'], pair['sender'])
            self.assertEqual('http://127.0.0.1:18200/a2a/push-notifications/callback', pair['receiver']['callback-uri'])
            self.assertNotEqual(pair['receiver']['request-key-ref'], pair['receiver']['receipt-key-ref'])
            self.assertEqual(3, len(self.m.required_environment(profile, self.ports, role)))

    def test_profile_cannot_select_other_system_epoch_endpoint_or_unknown_property(self):
        profile = self.m.public_profile(self.ports, 'a'*64)
        for mutation in ({**profile,'systemKey':'other'}, {**profile,'enableEpoch':'bad'},
                         {**profile,'unknown':True}, {**profile,'schema':True},
                         {**profile,'terminalBudgetMillis':5000.0}):
            with self.assertRaises(RuntimeError): self.m.agent_properties(mutation,self.ports,'intent')
        changed={**self.ports,'backend':19091}
        with self.assertRaises(RuntimeError): self.m.agent_properties(profile,changed,'intent')
        with self.assertRaises(RuntimeError): self.m.agent_properties(profile,self.ports,'unknown')

    def test_archive_v2_is_explicit_and_bound_for_every_role(self):
        legacy = self.m.public_profile(self.ports, 'a'*64)
        self.assertNotIn('streamArchiveVersion', legacy)
        self.assertNotIn('stream-archive-version', self.m.agent_properties(legacy,self.ports,'intent')['openjiuwen']['service']['a2a'])
        profile = self.m.public_profile(self.ports, 'b'*64, 'BUSINESS_ARTIFACTS_V2')
        self.assertEqual(2, profile['schema'])
        self.assertEqual('jiuwen-p02-139', profile['realm'])
        for role in self.m.ROLES:
            a2a = self.m.agent_properties(profile,self.ports,role)['openjiuwen']['service']['a2a']
            self.assertEqual('BUSINESS_ARTIFACTS_V2', a2a['stream-archive-version'])
            self.assertEqual(profile['realm'], a2a['durable-push']['deployment']['targets'][0]['local']['realm'])
            names = self.m.required_environment(profile,self.ports,role)
            self.assertTrue(all(n.startswith('JIUWEN_PUSH_139_') for n in names))
        for bad in ('ALL_ARTIFACTS_V1', 'business-artifacts-v2', '', True):
            with self.assertRaises(RuntimeError): self.m.public_profile(self.ports,'b'*64,bad)
        for changes in ({'streamArchiveVersion':'ALL_ARTIFACTS_V1'}, {'schema':1}, {'realm':'other'}):
            with self.assertRaises(RuntimeError): self.m.agent_properties({**profile,**changes},self.ports,'intent')

    def test_archive_configuration_cannot_be_overridden_by_command_or_environment(self):
        profile = self.m.public_profile(self.ports,'b'*64,'BUSINESS_ARTIFACTS_V2')
        env = {n:('Bearer fixture' if n.endswith('_AUTHORIZATION') else base64.urlsafe_b64encode(b'x'*32).decode().rstrip('='))
               for n in self.m.required_environment(profile,self.ports,'intent')}
        env['OPENJIUWEN_SERVICE_A2A_STREAM_ARCHIVE_VERSION']='ALL_ARTIFACTS_V1'
        result=self.m.prepare_agent_environment(profile,self.ports,'intent',['java','-jar','bank.jar'],env)
        self.assertNotIn('OPENJIUWEN_SERVICE_A2A_STREAM_ARCHIVE_VERSION', result)
        self.assertEqual('BUSINESS_ARTIFACTS_V2',json.loads(result['SPRING_APPLICATION_JSON'])['openjiuwen']['service']['a2a']['stream-archive-version'])
        with self.assertRaises(RuntimeError):
            self.m.prepare_agent_environment(profile,self.ports,'intent',['java','--openjiuwen.service.a2a.stream-archive-version=ALL_ARTIFACTS_V1'],env)

    def test_source_v2_is_explicit_root_only_and_preserves_old_profiles(self):
        for archive in (None, 'BUSINESS_ARTIFACTS_V2'):
            old = self.m.public_profile(self.ports, 'a'*64, archive)
            self.assertNotIn('inputSourceMode', old)
            self.assertNotIn('otel', self.m.agent_properties(old,self.ports,'intent')['openjiuwen']['service'])
        profile=self.m.public_profile(self.ports,'b'*64,'BUSINESS_ARTIFACTS_V2','DELAY_REMOTE_FINAL_V2',1000)
        self.assertEqual(3,profile['schema'])
        for role in self.m.ROLES:
            service=self.m.agent_properties(profile,self.ports,role)['openjiuwen']['service']
            self.assertEqual('BUSINESS_ARTIFACTS_V2',service['a2a']['stream-archive-version'])
            self.assertTrue(all(n.startswith('JIUWEN_PUSH_141_') for n in self.m.required_environment(profile,self.ports,role)))
            if role=='intent':
                self.assertEqual({'source-mode':'DELAY_REMOTE_FINAL_V2','diagnostic-budget':'1000ms'},service['otel']['session-events']['input-turns'])
            else:self.assertNotIn('otel',service)

    def test_source_v2_requires_valid_explicit_archive_mode_and_budget(self):
        for archive,mode,budget in [(None,'DELAY_REMOTE_FINAL_V2',1000),('BUSINESS_ARTIFACTS_V2','LEGACY',1000),
                                    ('BUSINESS_ARTIFACTS_V2',None,1000),('BUSINESS_ARTIFACTS_V2','DELAY_REMOTE_FINAL_V2',None),
                                    *[('BUSINESS_ARTIFACTS_V2','DELAY_REMOTE_FINAL_V2',v) for v in (0,-1,True,1.0,86400001)]]:
            with self.subTest(archive=archive,mode=mode,budget=budget), self.assertRaises(RuntimeError):
                self.m.public_profile(self.ports,'b'*64,archive,mode,budget)
        profile=self.m.public_profile(self.ports,'b'*64,'BUSINESS_ARTIFACTS_V2','DELAY_REMOTE_FINAL_V2',1000)
        for change in ({'unknown':True},{'schema':2},{'diagnosticBudgetMillis':True},{'realm':'other'}):
            with self.assertRaises(RuntimeError):self.m.agent_properties({**profile,**change},self.ports,'intent')

    def test_source_mode_and_diagnostic_budget_cannot_be_overridden(self):
        profile=self.m.public_profile(self.ports,'b'*64,'BUSINESS_ARTIFACTS_V2','DELAY_REMOTE_FINAL_V2',1000)
        env={n:('Bearer fixture' if n.endswith('_AUTHORIZATION') else base64.urlsafe_b64encode(b'x'*32).decode().rstrip('='))
             for n in self.m.required_environment(profile,self.ports,'intent')}
        for name in ('OPENJIUWEN_SERVICE_OTEL_SESSION_EVENTS_INPUT_TURNS_SOURCE_MODE',
                     'OPENJIUWEN_SERVICE_OTEL_SESSION_EVENTS_INPUTTURNS_DIAGNOSTICBUDGET'):
            env[name]='external'
        result=self.m.prepare_agent_environment(profile,self.ports,'intent',[],env)
        self.assertFalse(any(n in result for n in env if n.startswith('OPENJIUWEN_')))
        self.assertEqual('1000ms',json.loads(result['SPRING_APPLICATION_JSON'])['openjiuwen']['service']['otel']['session-events']['input-turns']['diagnostic-budget'])
        for arg in ('--openjiuwen.service.otel.session-events.input-turns.source-mode=LEGACY',
                    '-Dopenjiuwen.service.otel.sessionEvents.inputTurns.diagnosticBudget=1d'):
            with self.assertRaises(RuntimeError):self.m.prepare_agent_environment(profile,self.ports,'intent',[arg],env)

    def test_restricted_transfer_is_explicit_and_root_only_without_granting_money(self):
        profile = self.m.public_profile(self.ports, 'c'*64, 'BUSINESS_ARTIFACTS_V2',
                                      'DELAY_REMOTE_FINAL_V2', 1000, 'BANK_PREPARED_V1')
        self.assertEqual(4, profile['schema'])
        for role in self.m.ROLES:
            props = self.m.agent_properties(profile, self.ports, role)
            enabled = role == 'intent'
            self.assertEqual({'restricted-recovery': {'enabled': enabled}}, props['bank'])
            self.assertNotIn('money-execution', props['bank'])
            service = props['openjiuwen']['service']
            expected = {'enabled': enabled}
            if enabled: expected.update({'system-key': self.m.SYSTEM, 'producer': self.m.OWNER})
            self.assertEqual(expected, service['a2a']['original-wait'])
            self.assertEqual('BUSINESS_ARTIFACTS_V2', service['a2a']['stream-archive-version'])
            self.assertTrue(all(n.startswith('JIUWEN_PUSH_142_') for n in self.m.required_environment(profile,self.ports,role)))
            self.assertEqual(enabled, 'otel' in service)
        for args in [(None,None,None,'BANK_PREPARED_V1'),
                     ('BUSINESS_ARTIFACTS_V2',None,None,'BANK_PREPARED_V1'),
                     ('BUSINESS_ARTIFACTS_V2','DELAY_REMOTE_FINAL_V2',1000,'PUBLIC_INPUT_REQUIRED')]:
            with self.assertRaises(RuntimeError): self.m.public_profile(self.ports,'c'*64,*args)
        for change in ({'schema':3},{'realm':'jiuwen-p02-141'}, {'unexpected':True},
                       {'restrictedRecoveryVersion':True}):
            with self.assertRaises(RuntimeError):self.m.agent_properties({**profile,**change},self.ports,'intent')

    def test_recovery_override_aliases_are_rejected_or_removed_for_every_role(self):
        profile = self.m.public_profile(self.ports, 'c'*64, 'BUSINESS_ARTIFACTS_V2',
                                      'DELAY_REMOTE_FINAL_V2', 1000, 'BANK_PREPARED_V1')
        for role in self.m.ROLES:
            env={n:('Bearer fixture' if n.endswith('_AUTHORIZATION') else base64.urlsafe_b64encode(b'x'*32).decode().rstrip('='))
                 for n in self.m.required_environment(profile,self.ports,role)}
            env.update(BANK_RESTRICTEDRECOVERY_ENABLED='true',OPENJIUWEN_SERVICE_A2A_ORIGINALWAIT_PRODUCER='untrusted')
            actual=self.m.prepare_agent_environment(profile,self.ports,role,[],env)
            self.assertNotIn('BANK_RESTRICTEDRECOVERY_ENABLED',actual)
            self.assertNotIn('OPENJIUWEN_SERVICE_A2A_ORIGINALWAIT_PRODUCER',actual)
            for arg in ('--bank.restrictedRecovery.enabled=true','-Dopenjiuwen.service.a2a.originalWait.enabled=true'):
                with self.assertRaises(RuntimeError):self.m.prepare_agent_environment(profile,self.ports,role,[arg],env)

    def test_native_model_follows_current_config_with_explicit_override(self):
        path=PLATFORM / 'scripts/observability/start-jiuwen-consumer-native.py'
        spec=importlib.util.spec_from_file_location('native_model_config',path)
        module=importlib.util.module_from_spec(spec);spec.loader.exec_module(module)
        value='${CHAT_MODEL:sensenova-6.8-flash-lite}'
        self.assertEqual('sensenova-6.8-flash-lite',module.configured_model_name(value,environment={}))
        self.assertEqual('configured',module.configured_model_name(value,environment={'CHAT_MODEL':'configured'}))
        self.assertEqual('runtime',module.configured_model_name(value,environment={'MODEL_NAME':'runtime'}))
        self.assertEqual('explicit',module.configured_model_name(value,'explicit',{'MODEL_NAME':'runtime'}))
        for bad in (None,'',' '):
            with self.assertRaises(RuntimeError):module.configured_model_name(bad,environment={})

    def test_collector_config_retargets_all_listeners_and_export_without_changing_pipelines(self):
        source={'receivers':{'otlp':{'protocols':{'grpc':{'endpoint':'0.0.0.0:4317'},'http':{'endpoint':'0.0.0.0:4318'}}}},
                'exporters':{'otlp_http/json_backend':{'endpoint':'http://127.0.0.1:9090','headers':{'Authorization':'controlled-reference'}},'prometheus':{'endpoint':'127.0.0.1:9464'}},
                'extensions':{'health_check':{'endpoint':'127.0.0.1:13133'}},
                'processors':{'transform':{'preserved':'processor'}},
                'service':{'pipelines':{'traces':{'preserved':True}},'telemetry':{'metrics':{'readers':[{'pull':{'exporter':{'prometheus':{'host':'127.0.0.1','port':8887}}}}]}}}}
        before=copy.deepcopy(source)
        config=self.m.collector_configuration(source,self.ports)
        self.assertEqual(before,source)
        self.assertEqual(source['processors'],config['processors'])
        self.assertEqual(source['service']['pipelines'],config['service']['pipelines'])
        self.assertEqual(source['exporters']['otlp_http/json_backend']['headers'],config['exporters']['otlp_http/json_backend']['headers'])
        self.assertEqual('127.0.0.1:14317',config['receivers']['otlp']['protocols']['grpc']['endpoint'])
        self.assertEqual('127.0.0.1:14318',config['receivers']['otlp']['protocols']['http']['endpoint'])
        self.assertEqual('http://127.0.0.1:19090',config['exporters']['otlp_http/json_backend']['endpoint'])
        self.assertEqual('127.0.0.1:19464',config['exporters']['prometheus']['endpoint'])
        self.assertEqual('127.0.0.1:23133',config['extensions']['health_check']['endpoint'])
        self.assertEqual(18887,config['service']['telemetry']['metrics']['readers'][0]['pull']['exporter']['prometheus']['port'])
        self.m.validate_collector_configuration(config,self.ports)
        config['exporters']['otlp_http/json_backend']['endpoint']='http://127.0.0.1:9090'
        with self.assertRaises(RuntimeError): self.m.validate_collector_configuration(config,self.ports)

    def test_environment_requires_real_key_inputs_and_cannot_override_money_or_durable_options(self):
        profile=self.m.public_profile(self.ports,'b'*64)
        names=self.m.required_environment(profile,self.ports,'intent')
        env={n:('Bearer fixture' if n.endswith('_AUTHORIZATION') else base64.urlsafe_b64encode(b'x'*32).decode().rstrip('=')) for n in names}
        env['OPENJIUWEN_SERVICE_A2A_DURABLE_PUSH_ROLES_INTENT_BANK_ROUTER']='BOTH'
        original=dict(env)
        command=['java','-jar','bank-intent-agent-runtime-0.1.2.jar','--bank.money-execution.enabled=false']
        result=self.m.prepare_agent_environment(profile,self.ports,'intent',command,env)
        self.assertEqual(original,env)
        self.assertNotIn('OPENJIUWEN_SERVICE_A2A_DURABLE_PUSH_ROLES_INTENT_BANK_ROUTER',result)
        self.assertNotIn('bank',json.loads(result['SPRING_APPLICATION_JSON']))
        self.assertEqual('RECEIVER',json.loads(result['SPRING_APPLICATION_JSON'])['openjiuwen']['service']['a2a']['durable-push']['role'])
        key_name=next(n for n in names if n.endswith('_REQUEST_K1'))
        for bad in ({}, {**env,key_name:'sensitive-invalid-value'}, {**env,'SPRING_APPLICATION_JSON':'{}'}):
            with self.assertRaises(RuntimeError) as error:
                self.m.prepare_agent_environment(profile,self.ports,'intent',command,bad)
            self.assertNotIn('sensitive-invalid-value',str(error.exception))
        for arg in ('--openjiuwen.service.a2a.durable-push.enabled=false','-Dopenjiuwen.service.a2a.terminal-delivery.enabled=false',
                    '--openjiuwen.service.a2a.callback-allowed-hosts=*'):
            with self.assertRaises(RuntimeError): self.m.prepare_agent_environment(profile,self.ports,'intent',command+[arg],env)


if __name__ == '__main__': unittest.main()
