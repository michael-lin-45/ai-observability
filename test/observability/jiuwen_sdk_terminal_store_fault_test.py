import copy,json,hashlib,unittest
from jiuwen_sdk_terminal_store_fault import validate_snapshot
from jiuwen_restricted_recovery import ContractFailure


def sample(mode):
    source='a'*64;fp='b'*64
    event=json.dumps({'taskId':'task','contextId':'sid','status':{'state':'TASK_STATE_FAILED'},'metadata':{'openjiuwen.internal.terminal-delivery':{'version':'1','generation':'2','sourceDigest':source}}})
    raw=json.dumps({'statusUpdate':json.loads(event)})
    entry=dict(binding=json.dumps(['mobile-bank-jiuwen-java','intent-bank-router','task','sid','sid','input','joint-root']),generation=2,event=raw,state='SEALED',source=source,fingerprint=fp,checksum=hashlib.sha1((raw+fp).encode()).hexdigest())
    marker=dict(sid='sid',task='task',pid=321,state='TASK_STATE_FAILED',phase='DROP_BEFORE',reply=None)
    writes=[marker]
    if mode!='before':
        writes=[dict(marker,phase='RETURN',reply=[1,'OK'])]
        if mode=='after':writes.append(dict(marker,phase='DROP_ACK',reply=[1,'OK']))
    return dict(journal={'entry':entry},task={'id':'task','contextId':'sid','status':{'state':'TASK_STATE_WORKING' if mode=='before' else 'TASK_STATE_FAILED'}},writes=writes)


class SdkStoreFaultTest(unittest.TestCase):
    def verify(self,mode,value):return validate_snapshot(mode,'sid','task',value,321)
    def test_three_windows_are_valid_separately(self):
        for mode in ['before','after','healthy']:self.assertTrue(self.verify(mode,sample(mode)))
    def test_before_is_neither_durable_nor_orphan_open(self):
        for mutate in ['failed','acked','open','returned','missing-drop']:
            v=sample('before')
            if mutate=='failed':v['task']['status']['state']='TASK_STATE_FAILED'
            elif mutate=='acked':v['journal']['entry']['state']='ACKNOWLEDGED'
            elif mutate=='open':v['journal']['entry']['state']='OPEN'
            elif mutate=='returned':v['writes'].append(dict(v['writes'][0],phase='RETURN',reply=[1,'OK']))
            else:v['writes'][0]['phase']='BEFORE'
            with self.subTest(mutate=mutate),self.assertRaises(ContractFailure):self.verify('before',v)
    def test_public_failed_cannot_replace_original_private_sealed_binding(self):
        for mutate in ['sid','input','owner','generation-bool','checksum','source','marker']:
            v=sample('after');e=v['journal']['entry']
            if mutate in ['sid','input','owner']:
                b=json.loads(e['binding']);b[3 if mutate=='sid' else 5 if mutate=='input' else 6]='foreign' if mutate!='input' else '';e['binding']=json.dumps(b)
            elif mutate=='generation-bool':e['generation']=True
            elif mutate=='checksum':e['checksum']='bad'
            elif mutate=='source':e['source']='c'*64
            else:
                event=json.loads(e['event']);event['statusUpdate']['metadata']['openjiuwen.internal.terminal-delivery']['generation']='1';e['event']=json.dumps(event);e['checksum']=hashlib.sha1((e['event']+e['fingerprint']).encode()).hexdigest()
            with self.subTest(mutate=mutate),self.assertRaises(ContractFailure):self.verify('after',v)
    def test_actual_writer_pid_and_original_task_are_required(self):
        for mutate in ['pid','pid-bool','task','context','no-io']:
            v=sample('after')
            if mutate=='pid':v['writes'][0]['pid']=322
            elif mutate=='pid-bool':v['writes'][0]['pid']=True
            elif mutate=='task':v['task']['id']='foreign'
            elif mutate=='context':v['task']['contextId']='foreign'
            else:v['writes']=[]
            with self.subTest(mutate=mutate),self.assertRaises(ContractFailure):self.verify('after',v)
    def test_after_loss_requires_real_typed_success_before_drop(self):
        for mutate in ['no-drop','reply-bool','reply-fail','not-written']:
            v=sample('after')
            if mutate=='no-drop':v['writes']=v['writes'][:1]
            elif mutate=='reply-bool':
                for x in v['writes']:x['reply']=[True,'OK']
            elif mutate=='reply-fail':v['writes'][0]['reply']=[0,'FENCED']
            else:v['task']['status']['state']='TASK_STATE_WORKING'
            with self.subTest(mutate=mutate),self.assertRaises(ContractFailure):self.verify('after',v)
    def test_healthy_does_not_hide_any_drop(self):
        v=sample('healthy');v['writes'].append(dict(v['writes'][0],phase='DROP_ACK'))
        with self.assertRaises(ContractFailure):self.verify('healthy',v)


class SseDiagnosticTest(unittest.TestCase):
    def sample(self):return [{'jsonrpc':'2.0','id':'request','result':{'statusUpdate':{'status':{'state':'TASK_STATE_WORKING'}}}}, {'jsonrpc':'2.0','id':'request','error':{'code':-32603,'message':'Internal error'}}]
    def verify(self,frames):
        from jiuwen_sdk_terminal_store_fault import validate_stream_diagnostic
        return validate_stream_diagnostic(frames,'request')
    def test_original_progress_and_one_diagnostic_are_valid(self):self.assertEqual(self.verify(self.sample())['code'],-32603)
    def test_wrong_request_or_type_never_belongs_to_current_call(self):
        for data in ['foreign',7,None]:
            v=self.sample();v[-1]['id']=data
            with self.subTest(data=data),self.assertRaises(ContractFailure):self.verify(v)
    def test_eof_duplicate_or_nonfinal_error_never_passes(self):
        for mode in ['none','duplicate','late-result','reversed','empty']:
            v=self.sample()
            if mode=='none':v=v[:1]
            elif mode=='duplicate':v.append(copy.deepcopy(v[-1]))
            elif mode=='late-result':v.append(copy.deepcopy(v[0]))
            elif mode=='reversed':v.reverse()
            else:v=[]
            with self.subTest(mode=mode),self.assertRaises(ContractFailure):self.verify(v)
    def test_diagnostic_is_not_fake_task_or_exception_data(self):
        for mode in ['result','data','message','code-bool','code-string','version']:
            v=self.sample()
            if mode=='result':v[-1]['result']={'status':{'state':'TASK_STATE_FAILED'}}
            elif mode=='data':v[-1]['error']['data']={'detail':'owned-local-details'}
            elif mode=='message':v[-1]['error']['message']='owned-local-details'
            elif mode=='code-bool':v[-1]['error']['code']=True
            elif mode=='code-string':v[-1]['error']['code']='-32603'
            else:v[-1]['jsonrpc']='1.0'
            with self.subTest(mode=mode),self.assertRaises(ContractFailure):self.verify(v)


if __name__=='__main__':unittest.main()
