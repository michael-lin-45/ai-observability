"""Read-only oracle for actual SDK terminal store faults; never supplies a business verdict."""
import json,hashlib,re
from jiuwen_restricted_recovery import require


def validate_snapshot(mode,sid,task,snapshot,root_pid):
    require(mode in ('before','after','healthy') and type(snapshot) is dict,'SDK_STORE_MODE')
    entry=snapshot['journal']['entry'];binding=json.loads(entry['binding']);event=json.loads(entry['event'])['statusUpdate']
    require(type(binding) is list and len(binding)==7 and binding[:5]==['mobile-bank-jiuwen-java','intent-bank-router',task,sid,sid] and binding[6]=='joint-root' and type(entry['generation']) is int and entry['generation']==2 and type(binding[5]) is str and bool(binding[5]),'SDK_STORE_BINDING')
    require(all(type(entry.get(k)) is str and re.fullmatch('[a-f0-9]{64}',entry[k]) for k in ['source','fingerprint']) and entry.get('checksum')==hashlib.sha1((entry['event']+entry['fingerprint']).encode()).hexdigest(),'SDK_STORE_JOURNAL_BYTES')
    require(event.get('metadata',{}).get('openjiuwen.internal.terminal-delivery')=={'generation':'2','sourceDigest':entry['source'],'version':'1'},'SDK_STORE_PRIVATE_MARKER')
    require(event['taskId']==task and event['contextId']==sid and event['status']['state']=='TASK_STATE_FAILED','SDK_STORE_FROZEN_FAILURE')
    actual=snapshot['task'];require(actual['id']==task and actual['contextId']==sid,'SDK_STORE_TASK_OWNER')
    writes=snapshot['writes'];require(bool(writes) and all(x['sid']==sid and x['task']==task and x['state']=='TASK_STATE_FAILED' and type(x['pid']) is int and x['pid']==root_pid for x in writes),'SDK_STORE_REAL_IO')
    if mode=='before':
        require(actual['status']['state'] in ('TASK_STATE_SUBMITTED','TASK_STATE_WORKING') and entry['state']=='SEALED','SDK_STORE_FALSE_DURABLE')
        require(any(x['phase']=='DROP_BEFORE' for x in writes) and not any(x['phase']=='RETURN' for x in writes),'SDK_STORE_BEFORE_FORWARDED')
    else:
        require(actual['status']['state']=='TASK_STATE_FAILED' and any(x['phase']=='RETURN' and type(x['reply']) is list and len(x['reply'])==2 and type(x['reply'][0]) is int and x['reply']==[1,'OK'] for x in writes),'SDK_STORE_WRITE_NOT_DURABLE')
        if mode=='after':require(any(x['phase']=='DROP_ACK' and type(x['reply']) is list and len(x['reply'])==2 and type(x['reply'][0]) is int and x['reply']==[1,'OK'] for x in writes),'SDK_STORE_ACK_NOT_DROPPED')
        else:require(not any(x['phase'].startswith('DROP') for x in writes),'SDK_STORE_HEALTHY_INJECTED')
    return True


def validate_stream_diagnostic(frames,request_id):
    require(type(frames) is list and bool(frames),'SDK_SSE_NO_FRAMES')
    require(all(type(x) is dict and x.get('jsonrpc')=='2.0' and type(x.get('id')) is str and x['id']==request_id for x in frames),'SDK_SSE_RPC_OWNER')
    errors=[x for x in frames if 'error' in x]
    require(len(errors)==1 and errors[0] is frames[-1] and set(errors[0])=={'jsonrpc','id','error'},'SDK_SSE_DIAGNOSTIC_COUNT_ORDER')
    error=errors[0]['error']
    require(type(error) is dict and set(error)=={'code','message'} and type(error['code']) is int and error['code']==-32603 and error['message']=='Internal error','SDK_SSE_DIAGNOSTIC_SHAPE')
    return error
