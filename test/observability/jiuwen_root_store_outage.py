"""Actual whole-store outage entry contracts. No predicate grants execution or repairs state."""
from jiuwen_restricted_recovery import require,legacy_failure,legacy_clean_eof
from jiuwen_money_http import task_updates,http_failure
from jiuwen_confirmation_joint_recovery import task_state

def sdk_value(result):
    require(type(result) is dict,'OUTAGE_SDK_RESULT')
    wrapped=[key for key in ('task','statusUpdate','artifactUpdate') if key in result]
    require(not wrapped or len(wrapped)==1 and set(result)==set(wrapped),'OUTAGE_SDK_AMBIGUOUS_RESULT')
    value=result[wrapped[0]] if wrapped else result
    require(type(value) is dict,'OUTAGE_SDK_VALUE');return value


def classify(status,frames,sid,legacy,stream,expected_task,request_id,allowed_failures=('REMOTE_RECOVERY_UNCERTAIN',)):
    if legacy:
        if status==500 and not stream:
            legacy_failure(status,frames,sid,False)
            require('result' not in frames,'OUTAGE_ERROR_AND_RESULT')
            return {'kind':'failed','admitted':True,'task':None}
        if stream:
            require(status==200 and type(frames) is list and bool(frames),'OUTAGE_LEGACY_STREAM')
            if any(x.get('type')=='error' for x in frames):
                errors=[x for x in frames if x.get('type')=='error'];code=errors[0].get('failure',{}).get('code')
                require(code in allowed_failures,'OUTAGE_UNEXPECTED_FAILURE')
                legacy_failure(status,frames,sid,True,code)
                return {'kind':'failed','admitted':True,'task':None}
            legacy_clean_eof(frames)
            return {'kind':'completed','admitted':True,'task':None}
        require(status==200 and type(frames) is dict and frames.get('conversation_id')==sid
                and type(frames.get('result')) is dict and frames['result'].get('role')=='assistant'
                and type(frames['result'].get('content')) is str and bool(frames['result']['content'])
                and not frames['result'].get('_interrupt') and 'error' not in frames,'OUTAGE_LEGACY_SUCCESS')
        return {'kind':'completed','admitted':True,'task':None}
    require(status==200 and type(frames) is list and bool(frames)
            and all(type(x) is dict for x in frames),'OUTAGE_SDK_SHAPE')
    if any('error' in x for x in frames):
        require(len(frames)==1,'OUTAGE_PROTOCOL_MIXED_WITH_RESULT');value=frames[0]
        require(set(value)=={'jsonrpc','id','error'} and value['jsonrpc']=='2.0' and value['id']==request_id
                and type(value['error']) is dict and type(value['error'].get('code')) is int
                and value['error']['code']==-32603 and value['error'].get('message')=='Internal error','OUTAGE_PROTOCOL_ERROR')
        return {'kind':'protocol-rejected','admitted':False,'task':None}
    for frame in frames:
        require(frame.get('jsonrpc')=='2.0' and frame.get('id')==request_id,'OUTAGE_SDK_RESPONSE_OWNER')
        value=sdk_value(frame.get('result'))
        if 'status' in value:
            require(value.get('contextId')==sid,'OUTAGE_SDK_SESSION_OWNER')
        else:
            require('artifact' in value and ('contextId' not in value or value['contextId']==sid),'OUTAGE_SDK_ARTIFACT_OWNER')
    terminal=[x for x in task_updates(frames) if task_state(x) in ('failed','completed','canceled','input-required')]
    require(len(terminal)==1 and task_state(terminal[0]) in ('failed','completed'),'OUTAGE_SDK_SINGLE_TERMINAL')
    task=terminal[0]['id'];require(type(task) is str and bool(task) and (expected_task is None or task==expected_task),'OUTAGE_SDK_ORIGINAL_TASK')
    for frame in frames:
        value=sdk_value(frame['result'])
        require((value.get('id') or value.get('taskId'))==task,'OUTAGE_SDK_MIXED_TASKS')
    if task_state(terminal[0])=='failed':
        from jiuwen_money_http import failure_code
        code=failure_code(terminal[0]);require(code in allowed_failures,'OUTAGE_UNEXPECTED_FAILURE')
        http_failure(frames,task,code)
    return {'kind':task_state(terminal[0]),'admitted':True,'task':task}
