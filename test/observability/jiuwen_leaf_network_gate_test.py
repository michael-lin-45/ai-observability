import concurrent.futures
import http.client
import hashlib
from http.server import BaseHTTPRequestHandler,ThreadingHTTPServer
from pathlib import Path
import tempfile
import threading
import unittest

from jiuwen_leaf_network_gate import LeafNetworkGate
from jiuwen_restricted_recovery import ContractFailure

class GateTest(unittest.TestCase):
 def exercise(self,close_held=False):
  seen=[]
  class Peer(BaseHTTPRequestHandler):
   def do_POST(self):
    body=self.rfile.read(int(self.headers['Content-Length']));seen.append(body)
    self.send_response(207);self.send_header('Content-Length',str(len(body)));self.end_headers();self.wfile.write(body)
   def log_message(self,*args):pass
  backend=ThreadingHTTPServer(('127.0.0.1',0),Peer);thread=threading.Thread(target=backend.serve_forever);thread.start()
  try:
   with tempfile.TemporaryDirectory() as td:
    gate=LeafNetworkGate(backend.server_port,Path(td)/'gate.json')
    def post(body):
     c=http.client.HTTPConnection('127.0.0.1',gate.port,timeout=5)
     try:
      c.request('POST','/a2a/',body,{'Content-Type':'application/json'});r=c.getresponse();return r.status,r.read()
     finally:c.close()
    try:
     self.assertEqual(post(b'first raw'),(207,b'first raw'));gate.arm()
     with self.assertRaises(ContractFailure):gate.arm()
     with concurrent.futures.ThreadPoolExecutor() as pool:
      future=pool.submit(post,b'held exact bytes');self.assertTrue(gate.arrived.wait(3));self.assertEqual(seen,[b'first raw'])
      self.assertFalse(future.done())
      if close_held:
       gate.close();self.assertEqual(future.result()[0],503);self.assertEqual(seen,[b'first raw'])
      else:
       gate.release();self.assertEqual(future.result(),(207,b'held exact bytes'));self.assertEqual(seen,[b'first raw',b'held exact bytes'])
       with self.assertRaises(ContractFailure):gate.release()
     gate.close();snap=gate.snapshot();self.assertTrue(snap['closed']);self.assertEqual(snap['remainingHandlers'],0);self.assertFalse(snap['errors'])
     self.assertEqual(sum(e['blocked'] for e in snap['events']),1)
    finally:gate.close()
  finally:backend.shutdown();backend.server_close();thread.join(3);self.assertFalse(thread.is_alive())
 def test_actual_backend_reply_is_seen_but_never_replied_to_client(self):
  seen=[]
  class Peer(BaseHTTPRequestHandler):
   def do_POST(self):
    raw=self.rfile.read(int(self.headers['Content-Length']));seen.append(raw);reply=b'actual-backend-committed'
    self.send_response(200);self.send_header('Content-Length',str(len(reply)));self.end_headers();self.wfile.write(reply)
   def log_message(self,*args):pass
  backend=ThreadingHTTPServer(('127.0.0.1',0),Peer);thread=threading.Thread(target=backend.serve_forever);thread.start()
  try:
   with tempfile.TemporaryDirectory() as td:
    gate=LeafNetworkGate(backend.server_port,Path(td)/'gate.json')
    def post():
     c=http.client.HTTPConnection('127.0.0.1',gate.port,timeout=5)
     try:c.request('POST','/a2a',b'original-confirm');return c.getresponse().read()
     finally:c.close()
    try:
     gate.arm(drop_after_response=True)
     with concurrent.futures.ThreadPoolExecutor() as pool:
      future=pool.submit(post);self.assertTrue(gate.arrived.wait(3));self.assertEqual(seen,[]);gate.release()
      with self.assertRaises(http.client.RemoteDisconnected):future.result()
     gate.close();event=gate.snapshot()['events'][0]
     self.assertEqual(seen,[b'original-confirm']);self.assertTrue(event['forwarded']);self.assertTrue(event['responseDropped']);self.assertFalse(event['clientReply'])
     self.assertEqual(event['responseSha256'],hashlib.sha256(b'actual-backend-committed').hexdigest())
     self.assertEqual((Path(td)/'gate-backend-response.bin').read_bytes(),b'actual-backend-committed')
     self.assertEqual((Path(td)/'gate-blocked-request.bin').read_bytes(),b'original-confirm')
    finally:gate.close()
  finally:backend.shutdown();backend.server_close();thread.join(3);self.assertFalse(thread.is_alive())
 def test_exact_wire_waits_until_operator_release(self):self.exercise()
 def test_owned_close_never_forwards_blocked_post(self):self.exercise(True)
 def test_invalid_backend_refused_before_listener(self):
  for p in [True,0,-1,65536,'80']:
   with self.subTest(port=p),self.assertRaises(ContractFailure):LeafNetworkGate(p,Path('unused'))



class LeafNetworkGateTest(unittest.TestCase):
 def exercise(self,phase):
  body=b'owned-transport-response-113';arrived=threading.Event();requests=[]
  class Handler(BaseHTTPRequestHandler):
   def log_message(self,*args):pass
   def do_POST(self):
    requests.append(self.rfile.read(int(self.headers['Content-Length'])));arrived.set()
    self.send_response(201);self.send_header('Content-Length',str(len(body)));self.end_headers();self.wfile.write(body)
  backend=ThreadingHTTPServer(('127.0.0.1',0),Handler);thread=threading.Thread(target=backend.serve_forever);thread.start()
  with tempfile.TemporaryDirectory() as folder:
   gate=LeafNetworkGate(backend.server_port,Path(folder)/'gate.json',pause_at=phase)
   def client():
    c=http.client.HTTPConnection('127.0.0.1',gate.port,timeout=10)
    try:c.request('POST','/relay',b'owned-request');r=c.getresponse();return r.status,r.read()
    finally:c.close()
   try:
    gate.arm()
    with concurrent.futures.ThreadPoolExecutor() as pool:
     future=pool.submit(client)
     try:
      self.assertTrue(gate.arrived.wait(5));self.assertFalse(future.done())
      self.assertEqual(arrived.is_set(),phase=='after-response')
      if phase=='after-response':
       self.assertEqual((Path(folder)/'gate-backend-response.bin').read_bytes(),body)
       self.assertEqual(gate.snapshot()['events'][0]['responseSha256'],hashlib.sha256(body).hexdigest())
     finally:gate.release()
     self.assertEqual(future.result(timeout=10),(201,body));self.assertEqual(requests,[b'owned-request'])
   finally:
    gate.close();backend.shutdown();backend.server_close();thread.join(5)
    self.assertFalse(thread.is_alive());self.assertEqual(gate.snapshot()['remainingHandlers'],0)
 def test_after_response_preserves_actual_bytes_and_waits_for_release(self):self.exercise('after-response')
 def test_invalid_phase_is_rejected_before_binding_a_listener(self):
  with self.assertRaisesRegex(AssertionError,'LEAF_GATE_PHASE'):LeafNetworkGate(1234,Path('unused'),pause_at='wrong')

if __name__=='__main__':unittest.main()
