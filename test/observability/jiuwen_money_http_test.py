import copy
import unittest
from jiuwen_money_http import verdict

class MoneyHttpOracleTest(unittest.TestCase):
    def values(self):
        task={'id':'task','status':{'state':'TASK_STATE_FAILED','message':{'metadata':{'openjiuwen.error':{'schemaVersion':'1','code':'BANK_MONEY_EXECUTION_UNCERTAIN','retryable':False}}}}}
        waiting={'event_id':'one','event_type':'TURN_WAITING_USER','turn_id':'turn1','sequence':1,'status':'WAITING_USER','safe_projection':{}}
        failed={'event_id':'two','event_type':'TURN_FAILED','turn_id':'turn2','sequence':2,'status':'FAILED','safe_projection':{}}
        return task,[waiting,failed],[copy.deepcopy(waiting)]
    def test_real_failed_shape_passes(self):
        task,events,rows=self.values();verdict(task,events,rows,'BANK_MONEY_EXECUTION_UNCERTAIN')
    def test_completed_task_fails(self):
        task,events,rows=self.values();task['status']['state']='TASK_STATE_COMPLETED'
        with self.assertRaisesRegex(AssertionError,'NONFAILED'):verdict(task,events,rows,'BANK_MONEY_EXECUTION_UNCERTAIN')
    def test_wrong_failure_code_fails(self):
        task,events,rows=self.values()
        with self.assertRaisesRegex(AssertionError,'CODE_LOST'):verdict(task,events,rows,'BANK_MONEY_CAPTURE_REQUIRED')
    def test_success_hidden_in_actual_safe_projection_fails(self):
        task,events,rows=self.values();events[1]['safe_projection']={'business_result':{'operations':[{'outcome':'COMPLETED'}]}}
        with self.assertRaisesRegex(AssertionError,'BUSINESS_OPERATION'):verdict(task,events,rows,'BANK_MONEY_EXECUTION_UNCERTAIN')
    def test_reused_sequence_or_turn_fails(self):
        for field in ('sequence','turn_id'):
            task,events,rows=self.values();events[1][field]=events[0][field]
            with self.assertRaises(AssertionError):verdict(task,events,rows,'BANK_MONEY_EXECUTION_UNCERTAIN')
    def test_body_reentry_or_changed_waiting_fails(self):
        for change in ('body','waiting'):
            task,events,rows=self.values()
            if change=='body':rows.append({'event':'BODY_ENTER'})
            else:events[0]['safe_projection']={'changed':True}
            with self.assertRaises(AssertionError):verdict(task,events,rows,'BANK_MONEY_EXECUTION_UNCERTAIN')


    def test_actual_failure_path_cannot_be_replaced_by_an_unrelated_echo(self):
        task,events,rows=self.values();task['status']['message']['metadata']['openjiuwen.error']['code']='OTHER_FAILURE'
        task['echo']={'code':'BANK_MONEY_EXECUTION_UNCERTAIN'}
        with self.assertRaisesRegex(AssertionError,'CODE_LOST'):verdict(task,events,rows,'BANK_MONEY_EXECUTION_UNCERTAIN')

class MoneyHttpPreservationTest(unittest.TestCase):
    def test_changed_original_core_capture_or_permit_cannot_pass(self):
        import jiuwen_money_http as driver
        original={'corePending':True,'corePendingData':{'original':'tool'},'pendingCapture':{'original':'capture'}}
        permit={'state':'PREPARED','binding':'original'}
        for field in ('corePendingData','pendingCapture'):
            changed=copy.deepcopy(original);changed[field]={}
            with self.assertRaisesRegex(AssertionError,'STATE_CHANGED'):driver.refusal_state(original,changed,permit,permit,'binding')
        with self.assertRaisesRegex(AssertionError,'PERMIT_CHANGED'):driver.refusal_state(original,original,permit,{'state':'CONSUMED'},'snapshot')
    def test_http_completed_or_wrong_descriptor_cannot_hide_behind_failed_store(self):
        import jiuwen_money_http as driver
        payload={'id':'task','status':{'state':'TASK_STATE_COMPLETED','message':{'metadata':{'openjiuwen.error':{'code':'EXPECTED'}}}}}
        with self.assertRaisesRegex(AssertionError,'HTTP_TERMINAL'):driver.http_failure([{'result':payload}],'task','EXPECTED')
        payload['status']['state']='TASK_STATE_FAILED';payload['id']='other-task'
        with self.assertRaisesRegex(AssertionError,'HTTP_TASK'):driver.http_failure([{'result':payload}],'task','EXPECTED')

class MoneyHttpSdkShapeTest(unittest.TestCase):
    def test_public_sdk_stream_status_update_retains_original_task(self):
        from jiuwen_money_http import task_updates
        frames=[{'result':{'statusUpdate':{'taskId':'original-task','status':{'state':'TASK_STATE_INPUT_REQUIRED'}}}}]
        self.assertEqual(task_updates(frames),[{'id':'original-task','status':{'state':'TASK_STATE_INPUT_REQUIRED'}}])

class MoneyHttpCleanupTest(unittest.TestCase):
    def test_failed_redis_setup_stops_the_actual_owned_process(self):
        import jiuwen_money_http as driver
        import tempfile,subprocess,sys
        from pathlib import Path
        from unittest.mock import patch
        children=[];real_popen=subprocess.Popen
        def spawn(*args,**kwargs):
            child=real_popen([sys.executable,'-c','import time;time.sleep(60)'],stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)
            children.append(child);return child
        def reply(port,*parts):
            if parts[0]=='PING':return 'PONG'
            if parts[0]=='INFO':return ('process_id:'+str(children[0].pid)).encode()
            return [b'appendfsync',b'everysec']
        with tempfile.TemporaryDirectory() as path:
            try:
                with patch.object(driver.subprocess,'Popen',side_effect=spawn),patch.object(driver,'redis',side_effect=reply):
                    with self.assertRaisesRegex(AssertionError,'AOF_MODE'):driver.OwnedRedis(Path(path),'unused-owned-fixture')
                self.assertIsNotNone(children[0].poll(),'constructor leaked owned process')
            finally:
                for child in children:
                    if child.poll() is None:child.terminate()
                    child.wait(timeout=10)
    def test_summary_write_failure_cannot_skip_actual_owned_children_cleanup(self):
        import jiuwen_money_http as driver
        import tempfile,subprocess,sys
        from pathlib import Path
        from types import SimpleNamespace
        from unittest.mock import patch
        children=[subprocess.Popen([sys.executable,'-c','import time;time.sleep(60)'],stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL) for _ in range(2)]
        def stop(index):
            if children[index].poll() is None:children[index].terminate()
            children[index].wait(timeout=10)
        class Server:
            port=123
            def close(self,root):stop(0)
        class Node:
            def await_ready(self):raise RuntimeError('OWNED_READY_FAILURE')
            def stop(self):stop(1)
        original=Path.write_text
        def fail_summary(path,*args,**kwargs):
            if path.name=='summary.json':raise OSError('OWNED_DISK_FAILURE')
            return original(path,*args,**kwargs)
        with tempfile.TemporaryDirectory() as directory:
            args=SimpleNamespace(evidence=Path(directory),redis='unused',module=Path(directory),java='unused')
            try:
                with patch.object(driver,'OwnedRedis',return_value=Server()),patch.object(driver,'Node',return_value=Node()),patch.object(Path,'write_text',fail_summary):
                    with self.assertRaises(OSError):driver.run_case(args,'consume-query',Path(directory)/'none')
                self.assertTrue(all(child.poll() is not None for child in children),'summary failure leaked owned children')
            finally:
                stop(0);stop(1)

class FailureDescriptorMatrixTest(unittest.TestCase):
    def task(self, value):
        return {'id':'original','status':{'state':'TASK_STATE_FAILED',
                'message':{'metadata':{'openjiuwen.error':value}}}}

    def test_existing_http_path_must_not_ignore_malformed_numeric_field(self):
        from jiuwen_money_http import http_failure
        bad={'schemaVersion':'1','code':'BANK_MONEY_EXECUTION_UNCERTAIN',
             'numericCode':'181001','retryable':False}
        with self.assertRaises(AssertionError):
            http_failure([{'result':self.task(bad)}],'original','BANK_MONEY_EXECUTION_UNCERTAIN')

    def test_all_encoded_fields_present_and_optional_numeric_absent(self):
        from jiuwen_money_http import assert_descriptor
        for value in ({'schemaVersion':'1','code':'MODEL_CALL_FAILED','numericCode':181001,'retryable':False},
                      {'schemaVersion':'1','code':'BANK_MONEY_EXECUTION_UNCERTAIN','retryable':False}):
            with self.subTest(value=value):
                self.assertEqual(assert_descriptor(self.task(value), value), value)

    def test_each_bad_field_is_rejected_in_http_and_owned_state(self):
        from jiuwen_money_http import assert_descriptor, http_failure
        good={'schemaVersion':'1','code':'MODEL_CALL_FAILED','numericCode':181001,'retryable':False}
        mutations={'schemaVersion':[None,1,'2'], 'code':[None,1,'',' ',True],
                   'numericCode':[None,True,'181001',181001.0,2**31],
                   'retryable':[None,'false',0,True]}
        for field, values in mutations.items():
            for value in values:
                bad=dict(good);bad[field]=value
                with self.subTest(field=field,value=value):
                    with self.assertRaises(AssertionError):assert_descriptor(self.task(bad),good)
                    with self.assertRaises(AssertionError):http_failure([{'result':self.task(bad)}],'original','MODEL_CALL_FAILED',good)
            bad=dict(good);bad.pop(field)
            with self.subTest(missing=field),self.assertRaises(AssertionError):
                assert_descriptor(self.task(bad),good)
        for bad in (None, [], 'raw failure', dict(good, message='private-text')):
            with self.subTest(shape=type(bad).__name__),self.assertRaises(AssertionError):
                assert_descriptor(self.task(bad),good)

    def test_success_controls_reject_any_error_extension(self):
        from jiuwen_money_http import assert_no_descriptor
        for state in ('TASK_STATE_INPUT_REQUIRED','TASK_STATE_COMPLETED'):
            task={'id':'original','status':{'state':state,'message':{'metadata':{}}}}
            assert_no_descriptor(task)
            for bad in ({},None,{'code':'ANY'}):
                task['status']['message']['metadata']['openjiuwen.error']=bad
                with self.subTest(state=state,bad=bad),self.assertRaises(AssertionError):assert_no_descriptor(task)

    def test_numeric_http_case_rejects_wrong_owned_task_or_completed_state(self):
        import tempfile
        from pathlib import Path
        from types import SimpleNamespace
        from unittest.mock import patch
        import jiuwen_money_http as driver
        good={'schemaVersion':'1','code':'MODEL_CALL_FAILED','numericCode':181001,'retryable':False}
        class Server:
            port=1
            def close(self,root):pass
        class Node:
            def await_ready(self):return {}
            def stop(self):pass
        for field,value in [('id','wrong-task'),('state','TASK_STATE_COMPLETED')]:
            original=self.task(dict(good))
            owned=copy.deepcopy(original)
            if field=='id':owned['id']=value
            else:owned['status']['state']=value
            with self.subTest(field=field),tempfile.TemporaryDirectory() as directory:
                args=SimpleNamespace(evidence=Path(directory),redis='unused',module=Path(directory),java='unused')
                with patch.object(driver,'OwnedRedis',return_value=Server()),patch.object(driver,'Node',return_value=Node()), \
                     patch.object(driver,'send',return_value=('wire',[{'result':original}])), \
                     patch.object(driver,'request',return_value={'task':owned}), \
                     patch.object(driver,'await_events',return_value=[{'event_type':'TURN_FAILED'}]), \
                     patch.object(driver,'redis',return_value=[]):
                    with self.assertRaisesRegex(AssertionError,'OWNED_TASK'):
                        driver.run_case(args,'core-error-query',Path(directory)/'unused')

    def test_one_unittest_entry_at_end_includes_every_class(self):
        import ast
        from pathlib import Path
        tree=ast.parse(Path(__file__).read_text(encoding='utf-8'))
        mains=[node for node in tree.body if isinstance(node,ast.If)
               and '__name__' in ast.unparse(node.test)]
        self.assertEqual(len(mains),1,'duplicate main skips later test classes')
        self.assertIs(tree.body[-1],mains[0])


if __name__ == '__main__':
    unittest.main()
