"""Owned actual money CONSUME before/after-reply-loss proxy. Never returns a synthetic Redis result."""
import copy
import hashlib
import json
import socket
import socketserver
import textwrap
import threading
import time
import uuid

from jiuwen_conditional_store_contract import frame,ClientBoundaryReset
from jiuwen_money_read_fault import command_info
from jiuwen_restricted_recovery import require

def digest(value):return hashlib.sha256(value).hexdigest()

def read_store_script(path):
    text=path.read_text(encoding='utf-8');marker='private static final String SCRIPT = """'
    require(text.count(marker)==1,'MONEY_SCRIPT_SOURCE')
    tail=text.split(marker,1)[1];require(tail.startswith('\n') and '""";' in tail,'MONEY_SCRIPT_TEXT_BLOCK')
    script=textwrap.dedent(tail[1:].split('""";',1)[0]).encode()
    require(script.startswith(b'local action = ARGV[1]\n') and script.endswith(b'return 1\n'),'MONEY_SCRIPT_BOUNDARIES')
    return script

def transition_info(words,script):
    connection=command_info(words)
    if connection['kind']=='OTHER':return connection
    value={'command':words[0].upper().decode('ascii'),'kind':'UNSUPPORTED'}
    if len(words)!=7 or words[:3]!=[b'EVAL',script,b'1']:return value
    require(words[3].startswith(b'bank:money-execution:v1:') and len(words[3])==len(b'bank:money-execution:v1:')+64
            and all(x in b'0123456789abcdef' for x in words[3].split(b':')[-1]),'MONEY_WRITE_KEY')
    require(words[4] in (b'PREPARE',b'VERIFY',b'CONSUME'),'MONEY_WRITE_ACTION')
    try:owner=words[6].decode('ascii');canonical=str(uuid.UUID(owner))
    except (ValueError,UnicodeError):require(False,'MONEY_WRITE_OWNER')
    require(canonical==owner,'MONEY_WRITE_OWNER')
    def pairs(xs):
        result={}
        for key,item in xs:require(key not in result,'MONEY_BINDING_DUPLICATE');result[key]=item
        return result
    try:binding=json.loads(words[5],object_pairs_hook=pairs)
    except (ValueError,UnicodeError) as error:raise AssertionError('MONEY_WRITE_BINDING_JSON') from error
    require(type(binding) is list and len(binding)==8 and all(type(binding[i]) is str and bool(binding[i]) for i in [0,1,2,3,4,5,7])
            and type(binding[6]) is int and binding[6]>=1 and binding[7]=='execute_transfer','MONEY_WRITE_BINDING')
    value.update(kind='MONEY_TRANSITION',action=words[4].decode(),keySha256=digest(words[3]),
                 scriptSha256=digest(script),bindingSha256=digest(words[5]),ownerSha256=digest(words[6]))
    return value

def validate_write_transcript(value,mode,script,key,binding):
    require(mode in ('before','after','healthy') and type(value) is dict and type(value.get('schemaVersion')) is int
            and value['schemaVersion']==1 and value.get('mode')==mode,'MONEY_WRITE_SCHEMA')
    phases=['HEALTHY'] if mode=='healthy' else ['HEALTHY','FAULT','RECOVERED']
    require(value.get('phases')==phases and value.get('closed') is True
            and value.get('threadStopped') is True and type(value.get('remainingHandlers')) is int
            and value['remainingHandlers']==0 and value.get('errors')==[] and type(value.get('port')) is int
            and 0<value['port']<65536,'MONEY_WRITE_CLEANUP')
    events=value.get('events');require(type(events) is list and bool(events),'MONEY_WRITE_NO_EVENTS')
    healthy=[];targets=[];order=[]
    for e in events:
        require(type(e) is dict and e.get('phase') in value['phases'] and e.get('kind') in ('OTHER','MONEY_TRANSITION'),'MONEY_WRITE_EVENT')
        require(all(type(e.get(k)) is bool for k in ('forwarded','clientReply','dropped')),'MONEY_WRITE_BOOL')
        order.append(e['phase'])
        if e['kind']=='OTHER':
            require(e.get('command')=='PING' and e.get('handshake')=='PING'
                    or e.get('command')=='CLIENT' and e.get('handshake')=='CLIENT_SETINFO'
                    and e.get('attribute') in ('LIB-NAME','LIB-VER'),'MONEY_WRITE_HANDSHAKE')
            require(e['forwarded'] and e['clientReply'] and not e['dropped'],'MONEY_WRITE_CONNECTION')
            continue
        require(e.get('command')=='EVAL' and e.get('scriptSha256')==digest(script) and e.get('keySha256')==digest(key.encode())
                and e.get('bindingSha256')==digest(binding),'MONEY_WRITE_ORIGINAL_BINDING')
        if e.get('action')=='CONSUME':
            require(bool(healthy),'MONEY_WRITE_CONSUME_BEFORE_PREPARE')
            if mode=='healthy':
                targets.append(e);require(e['phase']=='HEALTHY' and not e['dropped'] and e['forwarded'] and e['clientReply']
                    and type(e.get('backendReplyCode')) is int and e['backendReplyCode']==1,'MONEY_WRITE_HEALTHY_CONSUME')
                continue
            targets.append(e);require(e['phase']=='FAULT' and e['dropped'] and not e['clientReply'],'MONEY_WRITE_TARGET_PHASE')
            require(e['forwarded'] is (mode=='after'),'MONEY_WRITE_BOUNDARY')
            require(type(e.get('backendReplyCode')) is int and e['backendReplyCode']==1 if mode=='after'
                    else e.get('backendReplyCode') is None,'MONEY_WRITE_REAL_COMMIT')
        else:
            require(not targets,'MONEY_WRITE_TRANSITION_AFTER_CONSUME')
            require(e.get('action') in ('PREPARE','VERIFY') and e['phase']=='HEALTHY' and e['forwarded'] and e['clientReply'] and not e['dropped']
                    and type(e.get('backendReplyCode')) is int and e['backendReplyCode'] in (1,2),'MONEY_WRITE_HEALTHY_ORIGIN')
            if e['action']=='PREPARE':healthy.append(e)
    require(healthy and len(targets)==1 and order==sorted(order,key=value['phases'].index),'MONEY_WRITE_HEALTH_AND_ORDER')
    require(all(e.get('ownerSha256')==healthy[0].get('ownerSha256') for e in [*healthy,*targets])
            and type(healthy[0].get('ownerSha256')) is str and len(healthy[0]['ownerSha256'])==64,'MONEY_WRITE_ORIGINAL_OWNER')
    return True

class MoneyConsumeFaultProxy:
    def __init__(self,truth_port,mode,script,evidence):
        require(mode in ('before','after','healthy'),'MONEY_WRITE_MODE')
        self.mode=mode;self.script=script;self.evidence=evidence;self.lock=threading.Lock()
        self.events=[];self.errors=[];self.phases=['HEALTHY'];self.phase='HEALTHY';self.key=None;self.binding=None
        self.prepare_sid=None;self.prepare_key=None;self.prepare_binding=None
        self.closed=False;self.closing=False;self.sockets=set();self.handlers=set();owner=self
        class Handler(socketserver.BaseRequestHandler):
            def handle(self):
                worker=threading.current_thread();backend=None
                with owner.lock:owner.sockets.add(self.request);owner.handlers.add(worker)
                try:
                    self.request.settimeout(None);backend=socket.create_connection(('127.0.0.1',truth_port),timeout=15)
                    with owner.lock:owner.sockets.add(backend)
                    with self.request.makefile('rb') as client,backend.makefile('rb') as source:
                        while True:
                            try:words,wire=frame(client,client_boundary=True)
                            except ClientBoundaryReset:return
                            if not wire:return
                            event=transition_info(words,script)
                            with owner.lock:
                                event['phase']=owner.phase
                                target=owner.phase=='FAULT' and event.get('action')=='CONSUME' and event.get('keySha256')==owner.key and event.get('bindingSha256')==owner.binding
                            if owner.prepare_sid is not None:
                                    target=owner.phase=='FAULT' and event.get('action')=='PREPARE' and json.loads(words[5])[2]==owner.prepare_sid
                                    if target:
                                        require(owner.prepare_key in (None,words[3].decode()) and owner.prepare_binding in (None,words[5].decode()),'MONEY_PREPARE_REBOUND')
                                        owner.prepare_key=words[3].decode();owner.prepare_binding=words[5].decode()
                            event.update(forwarded=False,clientReply=False,dropped=target,backendReplyCode=None)
                            if target and mode=='before':
                                with owner.lock:owner.events.append(event)
                                return
                            backend.sendall(wire);event['forwarded']=True
                            reply,raw=frame(source);require(bool(raw),'MONEY_WRITE_BACKEND_EOF')
                            if type(reply) is int:event['backendReplyCode']=reply
                            if target:
                                with owner.lock:owner.events.append(event)
                                return
                            self.request.sendall(raw);event['clientReply']=True
                            with owner.lock:owner.events.append(event)
                except BaseException as error:
                    with owner.lock:
                        if not owner.closing:owner.errors.append(type(error).__name__)
                finally:
                    if backend is not None:backend.close()
                    with owner.lock:owner.sockets.discard(self.request);owner.sockets.discard(backend);owner.handlers.discard(worker)
        class Server(socketserver.ThreadingTCPServer):
            allow_reuse_address=False;daemon_threads=False;block_on_close=False
        self.server=Server(('127.0.0.1',0),Handler);self.port=self.server.server_address[1]
        self.thread=threading.Thread(target=self.server.serve_forever,name='owned-money-consume-proxy');self.thread.start()
    def arm(self,key,binding):
        with self.lock:
            require(self.phase=='HEALTHY' and self.key is None,'MONEY_WRITE_ARM_ONCE')
            require(any(e.get('action')=='PREPARE' and e['keySha256']==digest(key.encode()) and e['bindingSha256']==digest(binding)
                        and e['forwarded'] and e['clientReply'] for e in self.events),'MONEY_WRITE_PREPARE_NOT_SEEN')
            self.key=digest(key.encode());self.binding=digest(binding);self.phase='FAULT';self.phases.append('FAULT')
    def arm_prepare(self,sid):
        with self.lock:
            require(self.phase=='HEALTHY' and self.key is None and self.prepare_sid is None and isinstance(sid,str) and bool(sid),'MONEY_PREPARE_ARM_ONCE')
            require(any(e.get('command')=='PING' and e['forwarded'] and e['clientReply'] for e in self.events),'MONEY_PREPARE_HEALTH_NOT_SEEN')
            require(not any(e.get('kind')=='MONEY_TRANSITION' for e in self.events),'MONEY_PREPARE_ALREADY_STARTED')
            self.prepare_sid=sid;self.phase='FAULT';self.phases.append('FAULT')
    def recover(self):
        with self.lock:
            require(self.phase=='FAULT' and sum(e['dropped'] for e in self.events)==1,'MONEY_WRITE_FAULT_NOT_HIT_ONCE')
            self.phase='RECOVERED';self.phases.append('RECOVERED')
    def snapshot(self):
        with self.lock:return copy.deepcopy(dict(schemaVersion=1,mode=self.mode,phases=self.phases,events=self.events,errors=self.errors,
            closed=self.closed,threadStopped=not self.thread.is_alive(),remainingHandlers=len(self.handlers),port=self.port))
    def prepare_target(self):
        with self.lock:return self.prepare_key,self.prepare_binding
    def close(self):
        if self.closed:return
        with self.lock:self.closing=True;sockets=list(self.sockets)
        self.server.shutdown()
        for connection in sockets:
            try:connection.shutdown(socket.SHUT_RDWR)
            except OSError:pass
            connection.close()
        self.server.server_close();self.thread.join(timeout=10);deadline=time.monotonic()+10
        while True:
            with self.lock:workers=list(self.handlers)
            if not workers or time.monotonic()>=deadline:break
            for worker in workers:worker.join(timeout=max(0,deadline-time.monotonic()))
        self.closed=True;value=self.snapshot()
        with self.evidence.open('x',encoding='utf-8') as out:json.dump(value,out,indent=2)
        require(value['threadStopped'] and value['remainingHandlers']==0 and not value['errors'],'MONEY_WRITE_PROXY_NOT_CLOSED')


def validate_prepare_transcript(value,mode,script,key,binding):
    require(mode in ('before','after') and type(value) is dict and type(value.get('schemaVersion')) is int and value['schemaVersion']==1 and value.get('mode')==mode,'MONEY_PREPARE_SCHEMA')
    require(value.get('phases')==['HEALTHY','FAULT','RECOVERED'] and value.get('closed') is True and value.get('threadStopped') is True
            and type(value.get('remainingHandlers')) is int and value['remainingHandlers']==0 and value.get('errors')==[]
            and type(value.get('port')) is int and 0<value['port']<65536,'MONEY_PREPARE_CLEANUP')
    healthy=[];targets=[];order=[]
    events=value.get('events');require(type(events) is list and bool(events),'MONEY_PREPARE_EVENTS')
    for e in events:
        require(type(e) is dict and e.get('phase') in value['phases'] and e.get('kind') in ('OTHER','MONEY_TRANSITION'),'MONEY_PREPARE_EVENT')
        require(all(type(e.get(k)) is bool for k in ('forwarded','clientReply','dropped')),'MONEY_PREPARE_BOOL')
        order.append(value['phases'].index(e['phase']))
        if e['kind']=='OTHER':
            require(e.get('command')=='PING' and e.get('handshake')=='PING' or e.get('command')=='CLIENT' and e.get('handshake')=='CLIENT_SETINFO' and e.get('attribute') in ('LIB-NAME','LIB-VER'),'MONEY_PREPARE_HANDSHAKE')
            require(e['forwarded'] and e['clientReply'] and not e['dropped'],'MONEY_PREPARE_CONNECTION')
            if e['phase']=='HEALTHY' and e['command']=='PING':healthy.append(e)
            continue
        require(e.get('command')=='EVAL' and e.get('action')=='PREPARE' and e.get('scriptSha256')==digest(script)
                and e.get('keySha256')==digest(key.encode()) and e.get('bindingSha256')==digest(binding),'MONEY_PREPARE_ORIGINAL')
        require(healthy and e['phase']=='FAULT' and e['dropped'] and not e['clientReply'] and e['forwarded'] is (mode=='after'),'MONEY_PREPARE_WINDOW')
        require(type(e.get('backendReplyCode')) is int and e['backendReplyCode']==1 if mode=='after' else e.get('backendReplyCode') is None,'MONEY_PREPARE_ACK')
        require(type(e.get('ownerSha256')) is str and len(e['ownerSha256'])==64,'MONEY_PREPARE_OWNER')
        targets.append(e)
    require(healthy and len(targets)==1 and order==sorted(order),'MONEY_PREPARE_HEALTH_ORDER')
    return True
