import copy
import unittest
from jiuwen_restricted_recovery import retained_wait_contract, ContractFailure

class RetainedWaitContractTest(unittest.TestCase):
    def sample(self):
        call={'id':'root-call','name':'intent_match','arguments':'{}'}
        state={'corePending':True,'corePendingData':{'interruptedTools':[{'toolCall':call}]}}
        member={'toolCallId':'root-call','remoteTaskId':'leaf-task','state':'INPUT_REQUIRED'}
        after=copy.deepcopy(state);after['shadow']={'metadata':{'_remote_batch':{'members':[member]}}}
        leaf={'corePending':True,'task':{'id':'leaf-task'}}
        return {key:copy.deepcopy(value) for key,value in dict(before=state,after=after,member=member,leaf_before=leaf,leaf_after=leaf).items()}
    def test_original_retained_shape(self):self.assertTrue(retained_wait_contract(self.sample()))
    def test_missing_or_nonbool_core_never_passes(self):
        for value in (None,False,1,'true'):
            s=self.sample();s['after']['corePending']=value
            with self.assertRaises(ContractFailure):retained_wait_contract(s)
    def test_empty_or_malformed_evidence_never_passes(self):
        for value in ({},None,[],{'before':{}},{'after':{}}):
            with self.assertRaises(ContractFailure):retained_wait_contract(value)
    def test_changed_call_or_arguments_never_passes(self):
        for field in ('id','arguments','name'):
            s=self.sample();s['after']['corePendingData']['interruptedTools'][0]['toolCall'][field]='changed'
            with self.assertRaises(ContractFailure):retained_wait_contract(s)
    def test_missing_shadow_or_changed_original_leaf_rejected(self):
        for what in ('shadow','leaf','member'):
            s=self.sample()
            if what=='shadow':s['after']['shadow']=None
            if what=='leaf':s['leaf_after']['task']['id']='changed'
            if what=='member':s['after']['shadow']['metadata']['_remote_batch']['members'][0]['remoteTaskId']='changed'
            with self.assertRaises(ContractFailure):retained_wait_contract(s)
    def test_completed_member_cannot_masquerade_as_wait(self):
        s=self.sample();s['after']['shadow']['metadata']['_remote_batch']['members'][0]['state']='COMPLETED'
        with self.assertRaises(ContractFailure):retained_wait_contract(s)

class RuntimeOverlayGateTest(unittest.TestCase):
    def setUp(self):
        import tempfile
        from pathlib import Path
        self.temp=tempfile.TemporaryDirectory();self.addCleanup(self.temp.cleanup)
        self.base=Path(self.temp.name);self.runtime=self.base/'runtime';self.runtime.mkdir()
        source=self.runtime/'Example.java';source.write_text('class Example {}')
        import hashlib,json
        files={str(source.relative_to(self.runtime)):hashlib.sha256(source.read_bytes()).hexdigest()}
        self.evidence=self.base/'run';self.evidence.mkdir();self.summary=self.evidence/'summary.json'
        self.value={'sourceRoot':str(self.runtime),'exit':0,'sourceStable':True,'sourceBefore':files,'sourceAfter':files,
                    'command':['mvn','-o','-pl','service/agent-service-app','-am','clean','test']}
        self.save()
    def save(self):
        import json
        self.summary.write_text(json.dumps(self.value))
    def test_no_report_build_is_rejected(self):
        from jiuwen_restricted_recovery import runtime_overlay
        import json
        (self.evidence/'report-map.json').write_text('{}')
        with self.assertRaises(ContractFailure):runtime_overlay(self.runtime,self.summary)
    def test_targeted_skip_and_undeclared_test_filter_are_rejected(self):
        from jiuwen_restricted_recovery import runtime_overlay
        for flag in ('-Dtest=OnlyOne','-DskipTests=false','-Dsurefire.excludes=OtherTest','-Pshort'):
            self.value['command'].insert(-2,flag);self.save()
            with self.assertRaises(ContractFailure):runtime_overlay(self.runtime,self.summary)
            self.value['command'].remove(flag)
    def test_false_bool_exit_or_source_drift_are_rejected(self):
        from jiuwen_restricted_recovery import runtime_overlay
        for change in ('exit','source','stable'):
            saved=copy.deepcopy(self.value)
            if change=='exit':self.value['exit']=False
            if change=='source':self.value['sourceAfter']={}
            if change=='stable':self.value['sourceStable']='true'
            self.save()
            with self.assertRaises(ContractFailure):runtime_overlay(self.runtime,self.summary)
            self.value=saved

    def test_spec_only_clean_cannot_borrow_stale_app_reports(self):
        import json
        from pathlib import Path
        from jiuwen_restricted_recovery import runtime_overlay
        names=[('service/agent-service-spec','com.openjiuwen.service.spec.dto.ServeRequestExternalTaskAdmissionSlotTest'),
               ('service/agent-service-app','com.openjiuwen.service.app.controller.a2a.A2AExternalTaskInputAdmissionTest'),
               ('service/agent-service-app','com.openjiuwen.service.app.orchestrator.RootSettlementReceiptWaitTest'),
               ('service/agent-service-app','com.openjiuwen.service.app.controller.a2a.A2AAgentExecutorTest'),
               ('service/agent-service-adapters/agent-service-adapters-common','declared.CommonTest')]
        archive=self.evidence/'reports';archive.mkdir();mapping={}
        for index,(module,name) in enumerate(names):
            original=self.runtime/module/'target/surefire-reports'/('TEST-'+str(index)+'.xml');original.parent.mkdir(parents=True,exist_ok=True)
            raw=('<testsuite name="'+name+'" tests="1" failures="0" errors="0" skipped="0"><testcase name="declared"/></testsuite>')
            original.write_text(raw);copy=archive/(str(index)+'.xml');copy.write_text(raw);mapping[str(copy)]=str(original.relative_to(self.runtime))
        for module in ['service/agent-service-spec','service/agent-service-app','service/agent-service-adapters/agent-service-adapters-common']:
            (self.runtime/module/'target/classes').mkdir(parents=True)
        api=self.runtime/'service/agent-service-spec/target/classes/com/openjiuwen/service/spec/spi/ExternalTaskInputAdmission.class'
        api.parent.mkdir(parents=True);api.write_bytes(b'declared fixture bytes')
        (self.evidence/'report-map.json').write_text(json.dumps(mapping))
        self.assertEqual(len(runtime_overlay(self.runtime,self.summary)),3)
        self.value['command'][self.value['command'].index('service/agent-service-app')]='service/agent-service-spec';self.save()
        with self.assertRaisesRegex(ContractFailure,'RUNTIME_REACTOR_SCOPE'):
            runtime_overlay(self.runtime,self.summary)

class TerminalTaskRefusalTest(unittest.TestCase):
    def test_exact_typed_refusal_only(self):
        from jiuwen_restricted_recovery import terminal_task_refusal
        self.assertTrue(terminal_task_refusal([{'jsonrpc':'2.0','id':'attempt','error':{'code':-32004,'message':'fixture'}}]))
    def test_no_refusal_unknown_codes_bool_or_event_never_pass(self):
        from jiuwen_restricted_recovery import terminal_task_refusal
        for frames in ([],[{}],[{'error':{'code':False}}],[{'error':{'code':'-32004'}}],
                       [{'error':{'code':-32001}}],[{'error':{'code':-32004}},{'result':{'id':'new-task'}}]):
            with self.assertRaises(ContractFailure):terminal_task_refusal(frames)

class LegacyFailureTest(unittest.TestCase):
    def test_real_sync_and_stream_contracts(self):
        from jiuwen_restricted_recovery import legacy_failure
        self.assertTrue(legacy_failure(500,{'type':'error','code':'AGENT_EXECUTION_FAILED','conversation_id':'sid'},'sid',False))
        self.assertTrue(legacy_failure(200,[{'type':'error','failure':{'code':'REMOTE_UNAVAILABLE','numericCode':None,'isRetryable':False}}],'sid',True))
    def test_false_complete_empty_bad_identity_and_untyped_failures_refused(self):
        from jiuwen_restricted_recovery import legacy_failure
        for status,value,stream in [(200,{},False),(500,{'type':'error','code':'AGENT_EXECUTION_FAILED','conversation_id':'other'},False),
                (200,[],True),(200,[{'type':'error'}],True),(200,[{'type':'error','failure':{'code':'REMOTE_UNAVAILABLE','isRetryable':False}}, {'type':'complete'}],True),
                (200,[{'type':'error','failure':{'code':'REMOTE_UNAVAILABLE','isRetryable':0}}],True)]:
            with self.assertRaises(ContractFailure):legacy_failure(status,value,'sid',stream)


class ActualRuntimeClassStampTest(unittest.TestCase):
    def test_six_current_runtime_classes_and_both_spec_sources_are_verified(self):
        import tempfile,hashlib
        from pathlib import Path
        from jiuwen_restricted_recovery import verify_runtime_classes,RUNTIME_CLASS_MODULES
        with tempfile.TemporaryDirectory() as root:
            runtime=Path(root);loaded={}
            for name,module in RUNTIME_CLASS_MODULES.items():
                classes=runtime/module/'target/classes';p=classes/Path(*name.split('.')).with_suffix('.class');p.parent.mkdir(parents=True,exist_ok=True);p.write_bytes(name.encode())
                loaded[name]={'source':classes.as_uri()+'/', 'sha256':hashlib.sha256(p.read_bytes()).hexdigest()}
            self.assertIsNone(verify_runtime_classes(runtime,{'loadedClasses':loaded}))
            java_urls={name:{**stamp,'source':stamp['source'].replace('file:///','file:/')} for name,stamp in loaded.items()}
            self.assertIsNone(verify_runtime_classes(runtime,{'loadedClasses':java_urls}))
            first=next(iter(loaded)); original=loaded[first]
            for changed in ({**original,'sha256':'f'*64},{**original,'source':(runtime/'foreign').as_uri()+'/'}, {**original,'extra':True}):
                altered={**loaded,first:changed}
                with self.assertRaises(ContractFailure):verify_runtime_classes(runtime,{'loadedClasses':altered})
            with self.assertRaises(ContractFailure):verify_runtime_classes(runtime,{'loadedClasses':dict(list(loaded.items())[:3])})

if __name__=='__main__':unittest.main()

class HeldRearmContractTest(unittest.TestCase):
    sample=RetainedWaitContractTest.sample
    def held_sample(self):
        import hashlib
        s=self.sample();s['before']['corePendingData']['interruptedTools'][0]['toolCall']['name']='a2a_delegate'
        s['after']['corePendingData']['interruptedTools'][0]['toolCall']['name']='a2a_delegate'
        state=dict(version='1',phase='REARMED',originDigest='a'*64,waitDigest='b'*64,batchId='batch',continuationId='continuation',attempt=1,
                   owner='owner',executionId='execution',failure=dict(code='REMOTE_UNAVAILABLE',isRetryable=False),preparedObserved=True)
        receipt=dict(event_id='c'*64,sequence=2,snapshot_digest='d'*64)
        original=dict(anchor={'batchId':'batch'},rootArgumentDigest='e'*64)
        s['frozenRecoveryOrigin']=original;s['member'].update(businessResultBinding={'signed':'original'},businessResultEnvelope={'mac':'original'},dispatchOperationId='dispatch')
        s['after']['corePendingData']['interruptedTools'][0]['request']={'context':{'_interrupt_kind':'remote_failure_hold','executionId':'execution'}}
        metadata=s['after']['shadow']['metadata'];batch=metadata['_remote_batch'];batch.update(recoveryOrigin=copy.deepcopy(original),recoveryWait={'digest':'b'*64})
        batch['members']=[copy.deepcopy(s['member'])];batch['members'][0]['state']='INPUT_REQUIRED'
        metadata.update(_restricted_recovery_hold=state,_root_input_settlement_receipt=receipt,
                        _restricted_recovery_audit={'hold':{**state,'phase':'HELD','preparedObserved':False},'receipt':copy.deepcopy(receipt),
                          'continuation':dict(state='COMPLETED',batchId='batch',continuationId='continuation',attempt=1,owner='owner',executionId='execution')})
        s['events']=[{'event_type':'TURN_WAITING_USER'},dict(event_type='TURN_FAILED',status='FAILED',event_id='c'*64,sequence=2)]
        return s
    def test_actual_hold_and_failed_receipt(self):
        from jiuwen_restricted_recovery import held_rearm_contract
        self.assertTrue(held_rearm_contract(self.held_sample()))
    def test_old_hold_or_missing_execution_is_not_current(self):
        from jiuwen_restricted_recovery import held_rearm_contract
        for context in ({'_interrupt_kind':'a2a_delegate'},{'_interrupt_kind':'remote_failure_hold'},
                        {'_interrupt_kind':'remote_failure_hold','executionId':'old-execution'}):
            s=self.held_sample();s['after']['corePendingData']['interruptedTools'][0]['request']['context']=context
            with self.assertRaises(ContractFailure):held_rearm_contract(s)
    def test_missing_audit_receipt_or_active_claim_is_not_rearmed(self):
        from jiuwen_restricted_recovery import held_rearm_contract
        for what in ('audit','receipt','claim','member','origin','continuation'):
            s=self.held_sample();m=s['after']['shadow']['metadata']
            if what=='audit':m.pop('_restricted_recovery_audit')
            if what=='receipt':m['_root_input_settlement_receipt']['event_id']='wrong'
            if what=='claim':m['_core_resume_claim']={'owner':'old'}
            if what=='member':m['_remote_batch']['members'][0]['businessResultEnvelope']={'mac':'new'}
            if what=='origin':m['_remote_batch']['recoveryOrigin']={'changed':True}
            if what=='continuation':m['_restricted_recovery_audit']['continuation']['executionId']='old'
            with self.assertRaises(ContractFailure):held_rearm_contract(s)
