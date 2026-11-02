"""Owned fixed-target HTTP relay; pause one POST before forwarding, never synthesize business results."""
import copy
import hashlib
import http.client
from http.server import BaseHTTPRequestHandler,ThreadingHTTPServer
import json
import threading
import time

from jiuwen_restricted_recovery import require

class LeafNetworkGate:
 def __init__(self,truth_port,evidence,pause_at="before-forward"):
  require(type(truth_port) is int and 0<truth_port<65536,'LEAF_GATE_PORT')
  require(pause_at in ('before-forward','after-response'),'LEAF_GATE_PHASE')
  self.pause_at=pause_at
  self.evidence=evidence;self.lock=threading.Lock();self.events=[];self.errors=[];self.handlers=set()
  self.drop_after_response=False;self.armed=False;self.claimed=False;self.released=False;self.closed=False;self.closing=False
  self.arrived=threading.Event();self.go=threading.Event();owner=self
  class Handler(BaseHTTPRequestHandler):
   def do_GET(self):self.relay()
   def do_POST(self):self.relay()
   def log_message(self,*args):pass
   def relay(self):
    thread=threading.current_thread()
    with owner.lock:owner.handlers.add(thread)
    connection=None
    try:
     size=int(self.headers.get('Content-Length','0'));require(0<=size<=1048576,'LEAF_GATE_LENGTH')
     body=self.rfile.read(size);require(len(body)==size,'LEAF_GATE_TRUNCATED')
     event=dict(method=self.command,path=self.path,requestSha256=hashlib.sha256(body).hexdigest(),requestBytes=len(body),blocked=False,forwarded=False,released=False,responseSha256=None,status=None,responseDropped=False,clientReply=False)
     try:
      rpc=json.loads(body);params=rpc.get('params',{});message=params.get('message',{})
      if rpc.get('jsonrpc')=='2.0' and isinstance(message,dict):
       event['rpcIdentity']=dict(method=rpc.get('method'),contextId=message.get('contextId'),taskId=message.get('taskId'),
          metadataSha256=hashlib.sha256(json.dumps(params.get('metadata'),sort_keys=True,separators=(',',':')).encode()).hexdigest())
     except (ValueError,AttributeError,TypeError):pass
     with owner.lock:
      require(not owner.closing,'LEAF_GATE_CLOSING')
      blocked=owner.armed and not owner.claimed and self.command=='POST'
      if blocked:owner.claimed=True;event['blocked']=True
      owner.events.append(event)
     if blocked and owner.pause_at=='before-forward':
      owner.arrived.set()
      released=owner.go.wait(25)
      with owner.lock:
       if not released or owner.closing:
        self.send_error(503,'owned gate aborted');event['status']=503;return
       require(owner.released,'LEAF_GATE_NOT_RELEASED');event['released']=True
     connection=http.client.HTTPConnection('127.0.0.1',truth_port,timeout=25)
     headers={k:v for k,v in self.headers.items() if k.lower() not in ['host','connection','transfer-encoding','content-length']}
     headers['Connection']='close';headers['Content-Length']=str(len(body))
     with owner.lock:event['forwarded']=True
     connection.request(self.command,self.path,body,headers);response=connection.getresponse();raw=response.read()
     with owner.lock:event.update(status=response.status,responseSha256=hashlib.sha256(raw).hexdigest())
     if blocked and owner.pause_at=='after-response':
      owner.evidence.with_name(owner.evidence.stem+'-blocked-request.bin').write_bytes(body)
      owner.evidence.with_name(owner.evidence.stem+'-backend-response.bin').write_bytes(raw)
      owner.arrived.set()
      released=owner.go.wait(25)
      with owner.lock:
       if not released or owner.closing:
        self.send_error(503,'owned response gate aborted');return
       require(owner.released,'LEAF_GATE_NOT_RELEASED');event['released']=True
     if blocked and owner.drop_after_response:
      owner.evidence.with_name(owner.evidence.stem+'-blocked-request.bin').write_bytes(body)
      owner.evidence.with_name(owner.evidence.stem+'-backend-response.bin').write_bytes(raw)
      with owner.lock:event['responseDropped']=True
      self.close_connection=True
      return
     self.send_response(response.status)
     for k,v in response.getheaders():
      if k.lower() not in ['content-length','connection','transfer-encoding']:self.send_header(k,v)
     self.send_header('Content-Length',str(len(raw)));self.send_header('Connection','close');self.end_headers();self.wfile.write(raw)
     with owner.lock:event['clientReply']=True
    except BaseException as error:
     with owner.lock:
      if not owner.closing:owner.errors.append(type(error).__name__)
    finally:
     if connection is not None:connection.close()
     with owner.lock:owner.handlers.discard(thread)
  class Server(ThreadingHTTPServer):
   allow_reuse_address=False
   daemon_threads=False
   block_on_close=False
  self.server=Server(('127.0.0.1',0),Handler);self.port=self.server.server_port
  self.thread=threading.Thread(target=self.server.serve_forever,name='owned-leaf-network-gate');self.thread.start()
 def arm(self,drop_after_response=False):
  require(type(drop_after_response) is bool,'LEAF_GATE_DROP_MODE')
  with self.lock:
   require(not self.armed and not self.closing,'LEAF_GATE_ARM_ONCE');self.armed=True;self.drop_after_response=drop_after_response
 def release(self):
  with self.lock:
   require(self.claimed and not self.released and not self.closing,'LEAF_GATE_RELEASE_ONCE');self.released=True;self.go.set()
 def snapshot(self):
  with self.lock:return copy.deepcopy(dict(events=self.events,errors=self.errors,closed=self.closed,threadStopped=not self.thread.is_alive(),remainingHandlers=len(self.handlers),port=self.port))
 def close(self):
  if self.closed:return
  with self.lock:self.closing=True;self.go.set()
  self.server.shutdown();self.server.server_close();self.thread.join(5)
  deadline=time.monotonic()+30
  while True:
   with self.lock:threads=list(self.handlers)
   if not threads or time.monotonic()>deadline:break
   for thread in threads:thread.join(max(0,deadline-time.monotonic()))
  self.closed=True;value=self.snapshot()
  with self.evidence.open('x',encoding='utf-8') as f:json.dump(value,f,indent=2)
  require(value['threadStopped'] and value['remainingHandlers']==0 and not value['errors'],'LEAF_GATE_EXIT')
