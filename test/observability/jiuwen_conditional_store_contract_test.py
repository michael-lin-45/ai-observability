"""R37-C03 rejects malformed/linkage/false-commit evidence; direct/discovery parity."""
import copy
import io
import base64
import hashlib
from pathlib import Path
import unittest
from unittest import mock

import jiuwen_conditional_store_contract as subject
from jiuwen_shadow_first_create import Rejected
from jiuwen_shadow_first_create_test import fixture as first_create_fixture


def binary_fixture():
    spec={'run':'owned','phase':'binary','sources':dict.fromkeys(['interface','store','wrapper','coordinator'],str(Path('owned').resolve()))}
    actual={'actual_exit':0,'pid':123}
    report={'schemaVersion':1,'pid':123,'run':'owned','phase':'binary','sources':spec['sources'],
            'interfaceDefault':True,'remoteCalls':0,'keys':[],'raw':{},'pttl':{},'cases':{}}
    for mode in ('direct','wrapper','coordinator'):
        report['cases'][mode]={'outcome':{'kind':'PERSISTENCE_FAILURE',
            'type':'org.a2aproject.sdk.server.tasks.TaskPersistenceException','unsupported':True},
            'saves':0,'creates':0 if mode=='direct' else 1,'storedRaw':None,'anchorRaw':None,
            'cacheContainsBeforeRead':False,'cachedRaw':'null'}
    return report,spec,actual


def fault_fixture(mode):
    report,spec,actual=binary_fixture();spec['phase']='fault';report['phase']='fault'
    native,_,_=first_create_fixture();raw=native['storedRaw']
    committed=mode in ('healthy','eval-after');healthy=mode=='healthy'
    item={'outcome':{'kind':'RETURN','value':True} if healthy else {'kind':'PERSISTENCE_FAILURE',
          'type':'org.a2aproject.sdk.server.tasks.TaskPersistenceException','unsupported':False},
          'attemptedRaw':raw,'anchorRaw':raw if healthy else None,'cacheContainsBeforeRead':healthy,
          'storedRaw':raw if committed else None,'cachedRaw':raw if committed else 'null','saves':0,'creates':1}
    report['cases']={'coordinator':item}
    task='a2a:task:shadow:bank:parent-owned'
    index='a2a:task-context:v1:'+base64.urlsafe_b64encode(b'sid-owned').decode().rstrip('=')+':shadow:bank:parent-owned'
    report['raw']=({index:'1'} if mode!='index-before' else {})
    if committed:report['raw'][task]=raw
    report['keys']=sorted(report['raw']);report['pttl']=dict.fromkeys(report['raw'],299000)
    report['healthyRetry']={'first':{'kind':'RETURN','value':not committed},'second':{'kind':'RETURN','value':False},'raw':raw}
    event={'command':'SETEX' if mode.startswith('index-') else 'EVAL','target':not healthy,'forwarded':healthy or mode.endswith('after'),
           'backendReply':':1\r\n' if committed else ('+OK\r\n' if mode=='index-after' else None),
           'clientReply':healthy,'dropped':not healthy}
    if event['command']=='EVAL':event.update(taskKey=task,payloadSha256=hashlib.sha256(raw.encode()).hexdigest())
    transcript={'mode':mode,'threadStopped':True,'errors':[],'events':[event]}
    return report,spec,actual,transcript


class ContractOracleTest(unittest.TestCase):
    def test_controlled_binary_all_paths_and_no_writes(self):
        report,spec,actual=binary_fixture();subject.binary_oracle(report,spec,actual)
        for mutate in [lambda r:r.update(interfaceDefault=False),lambda r:r.update(keys=['task']),
                       lambda r:r['cases']['wrapper'].update(saves=1),lambda r:r['cases']['coordinator'].update(anchorRaw='admitted'),
                       lambda r:r['cases']['direct'].update(storedRaw='persisted'),
                       lambda r:r['cases']['wrapper'].update(cacheContainsBeforeRead=True),
                       lambda r:r['cases']['coordinator']['outcome'].update(unsupported=False)]:
            bad=copy.deepcopy(report);mutate(bad)
            with self.assertRaises(Rejected):subject.binary_oracle(bad,spec,actual)

    def test_linkage_is_red_not_a_controlled_failure(self):
        report,spec,actual=binary_fixture();report['interfaceDefault']=False;actual['actual_exit']=3
        for item in report['cases'].values():item['outcome']={'kind':'UNCONTROLLED','type':'java.lang.AbstractMethodError','unsupported':False}
        subject.binary_oracle(report,spec,actual,red=True)
        with self.assertRaises(Rejected):subject.binary_oracle(report,spec,actual)

    def test_wrong_identity_source_pid_exit_rejected(self):
        report,spec,actual=binary_fixture()
        for key,value in [('pid',124),('run','foreign'),('remoteCalls',1),('phase','fault')]:
            bad={**report,key:value}
            with self.assertRaises(Rejected):subject.binary_oracle(bad,spec,actual)
        bad=copy.deepcopy(report);bad['sources']['interface']='wrong'
        # The spec is independent from the report despite this fixture's initial shared map.
        spec=copy.deepcopy(spec);spec['sources']=dict.fromkeys(spec['sources'],str(Path('owned').resolve()))
        with self.assertRaises(Rejected):subject.binary_oracle(bad,spec,actual)
        with self.assertRaises(Rejected):subject.binary_oracle(report,spec,{'actual_exit':1,'pid':123})

    def test_resp_exact_preservation_and_truncation(self):
        raw=b'*3\r\n$5\r\nSETEX\r\n$1\r\nk\r\n$1\r\n1\r\n'
        value,wire=subject.frame(io.BytesIO(raw));self.assertEqual(raw,wire);self.assertEqual([b'SETEX',b'k',b'1'],value)
        for bad in [b'$4\r\nabc',b'*2\r\n+OK\r\n',b'+OK',b'$-2\r\n',b'?bad\r\n']:
            with self.assertRaises(Rejected):subject.frame(io.BytesIO(bad))

    def test_reset_at_new_client_command_only_is_a_normal_disconnect(self):
        stream=mock.Mock();stream.read.side_effect=ConnectionResetError()
        with self.assertRaises(subject.ClientBoundaryReset):subject.frame(stream,client_boundary=True)
        with self.assertRaises(ConnectionResetError):subject.frame(stream)
        stream=mock.Mock();stream.read.return_value=b'$';stream.readline.side_effect=ConnectionResetError()
        with self.assertRaises(ConnectionResetError):subject.frame(stream,client_boundary=True)

    def test_all_real_fault_shapes_and_healthy_countercase(self):
        for mode in ('index-before','index-after','eval-before','eval-after','healthy'):
            report,spec,actual,transcript=fault_fixture(mode)
            with self.subTest(mode=mode):subject.fault_oracle(report,spec,actual,transcript,mode)

    def test_missing_ack_drop_or_wrong_boundary_is_not_fault_proof(self):
        for mode in ('index-before','index-after','eval-before','eval-after'):
            for mutate in [lambda t:t.update(events=[]),lambda t:t.update(threadStopped=False),lambda t:t.update(errors=['OSError']),
                           lambda t:t['events'][0].update(target=False),lambda t:t['events'][0].update(dropped=False),
                           lambda t:t['events'][0].update(clientReply=True),lambda t:t['events'][0].update(command='GET'),
                           lambda t:t['events'][0].update(forwarded=not mode.endswith('after'))]:
                report,spec,actual,transcript=fault_fixture(mode);mutate(transcript)
                with self.subTest(mode=mode),self.assertRaises(Rejected):subject.fault_oracle(report,spec,actual,transcript,mode)

    def test_commit_unknown_is_not_no_commit_or_success_and_retry_cannot_overwrite(self):
        for mutate in [lambda r:r['cases']['coordinator'].update(anchorRaw='admitted'),
                       lambda r:r['cases']['coordinator'].update(cacheContainsBeforeRead=True),
                       lambda r:r['cases']['coordinator'].update(outcome={'kind':'RETURN','value':True}),
                       lambda r:r['healthyRetry'].update(first={'kind':'RETURN','value':True}),
                       lambda r:r['healthyRetry'].update(raw='different'),lambda r:r.update(keys=[]),
                       lambda r:r['raw'].clear()]:
            report,spec,actual,transcript=fault_fixture('eval-after');mutate(report)
            with self.assertRaises(Rejected):subject.fault_oracle(report,spec,actual,transcript,'eval-after')

    def test_index_identity_and_lua_payload_binding(self):
        for mode in ('index-after','eval-after','healthy'):
            report,spec,actual,transcript=fault_fixture(mode)
            index=next(k for k in report['raw'] if k.startswith('a2a:task-context:'))
            report['raw'][index+'foreign']=report['raw'].pop(index);report['keys']=sorted(report['raw'])
            with self.assertRaises(Rejected):subject.fault_oracle(report,spec,actual,transcript,mode)
        for field in ('payloadSha256','taskKey','backendReply'):
            report,spec,actual,transcript=fault_fixture('eval-after');transcript['events'][0][field]='wrong'
            with self.assertRaises(Rejected):subject.fault_oracle(report,spec,actual,transcript,'eval-after')

    def test_bool_int_substitutions_cannot_satisfy_healthy_contract(self):
        mutations=[lambda r:r.update(schemaVersion=True),lambda r:r['cases']['coordinator']['outcome'].update(value=1),
                   lambda r:r['cases']['coordinator'].update(saves=False),lambda r:r['cases']['coordinator'].update(creates=True),
                   lambda r:r['healthyRetry']['first'].update(value=0),lambda r:r['healthyRetry']['second'].update(value=0)]
        for index,mutate in enumerate(mutations):
            report,spec,actual,transcript=fault_fixture('healthy');mutate(report)
            with self.subTest(vector=index),self.assertRaises(Rejected):subject.fault_oracle(report,spec,actual,transcript,'healthy')

    def test_bool_int_substitutions_cannot_satisfy_binary_contract(self):
        for mode in ('direct','wrapper','coordinator'):
            report,spec,actual=binary_fixture();report['cases'][mode]['outcome']['unsupported']=1
            with self.subTest(mode=mode),self.assertRaises(Rejected):subject.binary_oracle(report,spec,actual)

    def test_index_setex_integer_reply_cannot_prove_a_committed_index(self):
        report,spec,actual,transcript=fault_fixture('index-after')
        transcript['events'][0]['backendReply']=':0\r\n'
        with self.assertRaises(Rejected):subject.fault_oracle(report,spec,actual,transcript,'index-after')


if __name__=='__main__':unittest.main()
