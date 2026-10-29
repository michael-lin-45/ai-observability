import copy
import unittest
from jiuwen_money_http import verdict

class MoneyHttpOracleTest(unittest.TestCase):
    def values(self):
        task={'id':'task','status':{'state':'TASK_STATE_FAILED','message':{'metadata':{'openjiuwen.error':{'code':'BANK_MONEY_EXECUTION_UNCERTAIN'}}}}}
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

if __name__=='__main__':unittest.main()

class FailureDescriptorMatrixTest(unittest.TestCase):
    def test_full_descriptor_fields_are_surfaced_and_typed(self):
        from jiuwen_money_http import failure_descriptor
        full = {'code': 'BANK_MONEY_EXECUTION_UNCERTAIN', 'schemaVersion': '1', 'numericCode': 32001, 'retryable': True}
        got = failure_descriptor({'status': {'message': {'metadata': {'openjiuwen.error': dict(full)}}}})
        self.assertEqual(got, full)
        minimal = failure_descriptor({'status': {'message': {'metadata': {'openjiuwen.error': {'code': 'REMOTE_UNAVAILABLE'}}}}})
        self.assertEqual(minimal, {'code': 'REMOTE_UNAVAILABLE'})
        self.assertIsNone(failure_descriptor({'status': {'message': {'metadata': {}}}}))
        self.assertIsNone(failure_descriptor({'status': {'message': {'metadata': {'openjiuwen.error': {'code': ''}}}}}))
        numeric_type = failure_descriptor({'status': {'message': {'metadata': {'openjiuwen.error': {'code': 'X', 'numericCode': '32001'}}}}})
        self.assertEqual(numeric_type['numericCode'], '32001')  # passthrough: caller asserts the type


if __name__ == '__main__':
    unittest.main()
