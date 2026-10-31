"""Owned RESP proxy: disconnect only the original read-only money inspection, never forge a verdict."""
import copy
import hashlib
import json
import socket
import socketserver
import threading
import time

from jiuwen_restricted_recovery import require
from jiuwen_conditional_store_contract import frame,ClientBoundaryReset

INSPECT_SCRIPT=b"local raw = redis.call('GET', KEYS[1]); if not raw then return {false, -2} end; return {raw, redis.call('TTL', KEYS[1])}"
INSPECT_SHA=hashlib.sha256(INSPECT_SCRIPT).hexdigest()


def command_info(words):
    require(type(words) is list and words and all(type(x) is bytes for x in words),'MONEY_PROXY_COMMAND')
    command=words[0].upper().decode('ascii')
    money=[x for x in words[1:] if x.startswith(b'bank:money-execution:v1:')]
    value={'command':command,'kind':'MONEY_OTHER' if money or command in ('EVAL','EVALSHA','EVAL_RO','EVALSHA_RO','FCALL','FCALL_RO') else 'UNSUPPORTED'}
    if command=='PING' and len(words)==1:
        value.update(kind='OTHER',handshake='PING')
    if command=='CLIENT' and len(words)==4 and words[1].upper()==b'SETINFO' and words[2].upper() in (b'LIB-NAME',b'LIB-VER'):
        value.update(kind='OTHER',handshake='CLIENT_SETINFO',attribute=words[2].upper().decode('ascii'))
    if money:
        require(len(money)==1,'MONEY_PROXY_MULTIPLE_KEYS')
        value['keySha256']=hashlib.sha256(money[0]).hexdigest()
    if command=='EVAL' and len(words)>1:value['scriptSha256']=hashlib.sha256(words[1]).hexdigest()
    if len(words)==4 and words[:3]==[b'EVAL',INSPECT_SCRIPT,b'1'] and len(money)==1 and words[3]==money[0]:
        value['kind']='MONEY_READ'
    return value


def validate_transcript(value):
    require(type(value) is dict and type(value.get('schemaVersion')) is int and value['schemaVersion']==1,'MONEY_PROXY_SCHEMA')
    require(value.get('phases')==['HEALTHY','FAULT','RECOVERED'],'MONEY_PROXY_PHASES')
    require(value.get('closed') is True and value.get('threadStopped') is True
            and type(value.get('remainingHandlers')) is int and value['remainingHandlers']==0
            and type(value.get('port')) is int and 0<value['port']<65536 and value.get('errors')==[], 'MONEY_PROXY_EXIT')
    key=value.get('targetKeySha256')
    require(type(key) is str and len(key)==64 and all(x in '0123456789abcdef' for x in key)
            and value.get('inspectScriptSha256')==INSPECT_SHA,'MONEY_PROXY_TARGET')
    events=value.get('events');require(type(events) is list and bool(events),'MONEY_PROXY_NO_EVENTS')
    seen=set();order=[]
    for event in events:
        require(type(event) is dict and event.get('phase') in value['phases'] and event.get('kind') in ('MONEY_READ','OTHER')
                and type(event.get('command')) is str and bool(event['command']),'MONEY_PROXY_EVENT')
        require(all(type(event.get(field)) is bool for field in ('forwarded','clientReply','dropped')),'MONEY_PROXY_BOOL')
        order.append(value['phases'].index(event['phase']))
        target=event['kind']=='MONEY_READ'
        drop=target and event['phase']=='FAULT'
        require(event['forwarded'] is not drop and event['clientReply'] is not drop and event['dropped'] is drop,'MONEY_PROXY_WIRE_BOUNDARY')
        if target:
            require(event['command']=='EVAL' and event.get('keySha256')==key and event.get('scriptSha256')==INSPECT_SHA,'MONEY_PROXY_IDENTITY')
            seen.add(event['phase'])
        else:
            require(event['command']=='PING' and event.get('handshake')=='PING'
                    or event['command']=='CLIENT' and event.get('handshake')=='CLIENT_SETINFO'
                    and event.get('attribute') in ('LIB-NAME','LIB-VER'),'MONEY_PROXY_UNKNOWN_HANDSHAKE')
    require(seen==set(value['phases']),'MONEY_PROXY_MISSING_PHASE')
    require(order==sorted(order),'MONEY_PROXY_EVENT_ORDER')
    return True


class MoneyReadFaultProxy:
    def __init__(self,truth_port,evidence,drop_limit=None):
        require(drop_limit is None or type(drop_limit) is int and 1<=drop_limit<=8,'MONEY_PROXY_DROP_LIMIT')
        self.evidence=evidence;self.lock=threading.Lock();self.events=[];self.errors=[]
        self.drop_limit=drop_limit;self.automatic_recovery=False
        self.phase='HEALTHY';self.phases=['HEALTHY'];self.target=None;self.closing=False;self.closed=False
        self.sockets=set();self.handlers=set();owner=self
        class Handler(socketserver.BaseRequestHandler):
            def handle(self):
                thread=threading.current_thread();backend=None
                with owner.lock:owner.handlers.add(thread);owner.sockets.add(self.request)
                try:
                    # A pooled connection may be idle throughout a JVM restart. Only
                    # an armed inspect command is a fault; owned close wakes this read.
                    self.request.settimeout(None)
                    backend=socket.create_connection(('127.0.0.1',truth_port),timeout=15)
                    with owner.lock:owner.sockets.add(backend)
                    with self.request.makefile('rb') as client,backend.makefile('rb') as source:
                        while True:
                            try:words,wire=frame(client,client_boundary=True)
                            except ClientBoundaryReset:return
                            if not wire:return
                            event=command_info(words)
                            with owner.lock:
                                event['phase']=owner.phase
                                drop=owner.phase=='FAULT' and event['kind']=='MONEY_READ' and event['keySha256']==owner.target
                                event.update(forwarded=False,clientReply=False,dropped=drop)
                                if drop:
                                    owner.events.append(event)
                                    if owner.drop_limit is not None and sum(e['dropped'] for e in owner.events)==owner.drop_limit:
                                        owner.phase='RECOVERED';owner.phases.append('RECOVERED');owner.automatic_recovery=True
                            if drop:
                                return
                            backend.sendall(wire);event['forwarded']=True
                            _,raw=frame(source);require(bool(raw),'MONEY_PROXY_BACKEND_EOF')
                            self.request.sendall(raw);event['clientReply']=True
                            with owner.lock:owner.events.append(event)
                except BaseException as failure:
                    with owner.lock:
                        if not owner.closing:owner.errors.append(type(failure).__name__)
                finally:
                    if backend is not None:backend.close()
                    with owner.lock:
                        owner.sockets.discard(self.request);owner.sockets.discard(backend);owner.handlers.discard(thread)
        class Server(socketserver.ThreadingTCPServer):
            allow_reuse_address=False
            daemon_threads=False
            block_on_close=False
        self.server=Server(('127.0.0.1',0),Handler);self.port=self.server.server_address[1]
        self.thread=threading.Thread(target=self.server.serve_forever,name='owned-money-read-proxy');self.thread.start()

    def arm(self,key):
        target=hashlib.sha256(key.encode()).hexdigest()
        with self.lock:
            require(self.phase=='HEALTHY' and self.target is None,'MONEY_PROXY_ARM_ONCE')
            require(any(e['kind']=='MONEY_READ' and e['keySha256']==target and e['forwarded'] and e['clientReply'] for e in self.events),'MONEY_PROXY_NO_HEALTHY_ORIGINAL_READ')
            self.target=target;self.phase='FAULT';self.phases.append('FAULT')

    def recover(self):
        with self.lock:
            require(self.drop_limit is None,'MONEY_PROXY_AUTO_RECOVERY_OWNS_TRANSITION')
            require(self.phase=='FAULT' and any(e['phase']=='FAULT' and e['dropped'] for e in self.events),'MONEY_PROXY_FAULT_NOT_HIT')
            self.phase='RECOVERED';self.phases.append('RECOVERED')

    def snapshot(self):
        with self.lock:
            value=dict(schemaVersion=1,targetKeySha256=self.target,inspectScriptSha256=INSPECT_SHA,
                phases=self.phases,events=self.events,errors=self.errors,closed=self.closed,
                threadStopped=not self.thread.is_alive(),remainingHandlers=len(self.handlers),port=self.port)
            if self.drop_limit is not None:value.update(dropLimit=self.drop_limit,automaticRecovery=self.automatic_recovery)
            return copy.deepcopy(value)

    def close(self):
        if self.closed:return
        with self.lock:self.closing=True;sockets=list(self.sockets)
        self.server.shutdown()
        for connection in sockets:
            try:connection.shutdown(socket.SHUT_RDWR)
            except OSError:pass
            connection.close()
        self.server.server_close();self.thread.join(timeout=10)
        deadline=time.monotonic()+10
        while True:
            with self.lock:handlers=list(self.handlers)
            if not handlers or time.monotonic()>=deadline:break
            for thread in handlers:thread.join(timeout=max(0,deadline-time.monotonic()))
        self.closed=True;value=self.snapshot()
        with self.evidence.open('x',encoding='utf-8') as out:json.dump(value,out,indent=2)
        require(value['threadStopped'] and value['remainingHandlers']==0 and not value['errors'],'MONEY_PROXY_NOT_CLEAN')
