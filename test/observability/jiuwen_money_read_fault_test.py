"""Owned money READ network transcript validation; not a production funds verdict."""
import copy
from contextlib import ExitStack
import hashlib
import socket
import socketserver
import tempfile
import threading
import time
import unittest
from pathlib import Path

import jiuwen_money_read_fault as subject
from jiuwen_restricted_recovery import ContractFailure


def sample():
    key='bank:money-execution:v1:'+'a'*64
    key_sha=hashlib.sha256(key.encode()).hexdigest()
    phases=['HEALTHY','FAULT','RECOVERED']
    events=[dict(phase=p,command='EVAL',kind='MONEY_READ',keySha256=key_sha,
                 scriptSha256=subject.INSPECT_SHA,forwarded=p!='FAULT',clientReply=p!='FAULT',dropped=p=='FAULT') for p in phases]
    return dict(schemaVersion=1,targetKeySha256=key_sha,inspectScriptSha256=subject.INSPECT_SHA,
                phases=phases,events=events,errors=[],closed=True,threadStopped=True,remainingHandlers=0,port=12345)


class MoneyReadTranscriptTest(unittest.TestCase):
    def test_finite_faults_switch_atomically_before_the_second_client_gets_eof(self):
        class Peer(socketserver.BaseRequestHandler):
            def handle(self):
                with self.request.makefile('rb') as stream:
                    while True:
                        words,wire=subject.frame(stream)
                        if not wire:return
                        self.request.sendall(b'*2\r\n$5\r\nowned\r\n:-1\r\n')
        class Server(socketserver.ThreadingTCPServer):allow_reuse_address=False
        key='bank:money-execution:v1:'+'a'*64
        words=[b'EVAL',subject.INSPECT_SCRIPT,b'1',key.encode()]
        wire=('*'+str(len(words))+'\r\n').encode()+b''.join(('$'+str(len(x))+'\r\n').encode()+x+b'\r\n' for x in words)
        with ExitStack() as resources:
            directory=resources.enter_context(tempfile.TemporaryDirectory());backend=Server(('127.0.0.1',0),Peer)
            thread=threading.Thread(target=backend.serve_forever);thread.start()
            def stop_backend():backend.shutdown();backend.server_close();thread.join(timeout=3);self.assertFalse(thread.is_alive())
            resources.callback(stop_backend)
            proxy=subject.MoneyReadFaultProxy(backend.server_address[1],Path(directory)/'wire.json',drop_limit=2);resources.callback(proxy.close)
            def read():
                with socket.create_connection(('127.0.0.1',proxy.port),timeout=3) as client:
                    with client.makefile('rb') as response:client.sendall(wire);return subject.frame(response)
            self.assertEqual(read()[0],[b'owned',-1]);deadline=time.monotonic()+3
            while not proxy.snapshot()['events']:
                self.assertLess(time.monotonic(),deadline);time.sleep(.001)
            proxy.arm(key)
            self.assertEqual(read(),(None,b''));self.assertEqual(proxy.snapshot()['phases'],['HEALTHY','FAULT'])
            with self.assertRaises(ContractFailure):proxy.recover()
            self.assertEqual(read(),(None,b''))
            self.assertEqual(proxy.snapshot()['phases'],['HEALTHY','FAULT','RECOVERED'])
            self.assertTrue(proxy.snapshot()['automaticRecovery'])
            self.assertEqual(read()[0],[b'owned',-1])
            proxy.close();self.assertTrue(subject.validate_transcript(proxy.snapshot()))
            self.assertEqual(sum(e['dropped'] for e in proxy.snapshot()['events']),2)

    def test_finite_fault_limit_rejects_invalid_types_without_starting_a_listener(self):
        for limit in [True,False,0,-1,2.0,'2',9]:
            with self.subTest(limit=limit),self.assertRaises(ContractFailure):subject.MoneyReadFaultProxy(1,Path('unused'),drop_limit=limit)

    def test_real_fault_boundary_and_healthy_reverse_shape(self):
        self.assertTrue(subject.validate_transcript(sample()))

    def test_event_order_including_handshakes_must_follow_real_phases(self):
        for mutation in ['reverse','recovery-before-fault','late-healthy-handshake']:
            bad=sample()
            if mutation=='reverse':bad['events'].reverse()
            elif mutation=='recovery-before-fault':bad['events'][1:]=reversed(bad['events'][1:])
            else:bad['events'].append(dict(phase='HEALTHY',kind='OTHER',command='PING',handshake='PING',forwarded=True,clientReply=True,dropped=False))
            with self.subTest(mutation=mutation),self.assertRaises(ContractFailure):subject.validate_transcript(bad)
        good=sample();good['events'].insert(1,copy.deepcopy(good['events'][0]))
        self.assertTrue(subject.validate_transcript(good),'multiple reads in a phase remain legal')

    def test_missing_health_fault_recovery_and_wrong_target_are_rejected(self):
        for phase in ['HEALTHY','FAULT','RECOVERED']:
            bad=sample();bad['events']=[x for x in bad['events'] if x['phase']!=phase]
            with self.subTest(phase=phase),self.assertRaises(ContractFailure):subject.validate_transcript(bad)
        for field in ['keySha256','scriptSha256']:
            bad=sample();bad['events'][1][field]='b'*64
            with self.subTest(field=field),self.assertRaises(ContractFailure):subject.validate_transcript(bad)

    def test_drop_cannot_be_forwarded_or_a_fake_reply(self):
        for field,value in [('dropped',False),('forwarded',True),('clientReply',True),('forwarded',0)]:
            bad=sample();bad['events'][1][field]=value
            with self.subTest(field=field,value=value),self.assertRaises(ContractFailure):subject.validate_transcript(bad)

    def test_non_target_drop_or_money_write_is_refused(self):
        for event in [dict(phase='FAULT',command='PING',kind='OTHER',forwarded=False,clientReply=False,dropped=True),
                      dict(phase='FAULT',command='EVAL',kind='MONEY_OTHER',forwarded=True,clientReply=True,dropped=False)]:
            bad=sample();bad['events'].append(event)
            with self.assertRaises(ContractFailure):subject.validate_transcript(bad)

    def test_errors_incomplete_cleanup_or_invalid_port_are_not_empty_success(self):
        for field,value in [('events',[]),('errors',['TimeoutError']),('closed',False),('threadStopped',False),
                            ('remainingHandlers',1),('remainingHandlers',False),('schemaVersion',True),('port',0),
                            ('phases',['FAULT','HEALTHY','RECOVERED'])]:
            bad=sample();bad[field]=value
            with self.subTest(field=field),self.assertRaises(ContractFailure):subject.validate_transcript(bad)

    def test_inspect_shape_is_exact_and_foreign_keys_are_distinct(self):
        words=[b'EVAL',subject.INSPECT_SCRIPT,b'1',b'bank:money-execution:v1:'+b'a'*64]
        self.assertEqual(subject.command_info(words)['kind'],'MONEY_READ')
        for changed in [words+[b'forged'],[b'EVAL',subject.INSPECT_SCRIPT,b'2',words[3]],
                        [b'EVAL',b'return 1',b'1',words[3]]]:
            self.assertEqual(subject.command_info(changed)['kind'],'MONEY_OTHER')
        self.assertEqual(subject.command_info([b'GET',b'a2a:task:owned'])['kind'],'UNSUPPORTED')

    def test_hidden_money_write_and_unknown_eval_cannot_hide_as_other(self):
        vectors=[[b'EVAL',b"return redis.call('SET','bank:money-execution:v1:foreign','CONSUMED')",b'0'],
                 [b'EVAL',b'return 1',b'0'],[b'EVALSHA',b'a'*40,b'0'],
                 [b'CLIENT',b'KILL',b'ID',b'7'],[b'SET',b'not-money',b'value']]
        for words in vectors:
            event=subject.command_info(words);event.update(phase='HEALTHY',forwarded=True,clientReply=True,dropped=False)
            transcript=sample();transcript['events'].append(event)
            with self.subTest(command=words[0]),self.assertRaises(ContractFailure):subject.validate_transcript(transcript)

    def test_other_kind_cannot_claim_unknown_handshake(self):
        for command in ['EVAL','CLIENT','SET']:
            transcript=sample();transcript['events'].append(dict(phase='HEALTHY',command=command,kind='OTHER',forwarded=True,clientReply=True,dropped=False))
            with self.subTest(command=command),self.assertRaises(ContractFailure):subject.validate_transcript(transcript)

    def test_actual_tcp_pool_idle_is_not_a_fault_then_target_drop_and_recover(self):
        class Peer(socketserver.BaseRequestHandler):
            def handle(self):
                with self.request.makefile('rb') as stream:
                    while True:
                        words,wire=subject.frame(stream)
                        if not wire:return
                        reply=b'*2\r\n$5\r\nowned\r\n:-1\r\n' if words[0]==b'EVAL' else b'+OK\r\n'
                        self.request.sendall(reply)
        class Server(socketserver.ThreadingTCPServer):allow_reuse_address=False
        def encode(words):
            return ('*'+str(len(words))+'\r\n').encode()+b''.join(('$'+str(len(x))+'\r\n').encode()+x+b'\r\n' for x in words)
        key='bank:money-execution:v1:'+'a'*64;read=encode([b'EVAL',subject.INSPECT_SCRIPT,b'1',key.encode()])
        with ExitStack() as resources:
            directory=resources.enter_context(tempfile.TemporaryDirectory())
            backend=Server(('127.0.0.1',0),Peer);thread=threading.Thread(target=backend.serve_forever);thread.start()
            def stop_backend():
                backend.shutdown();backend.server_close();thread.join(timeout=3)
                self.assertFalse(thread.is_alive())
            resources.callback(stop_backend)
            proxy=subject.MoneyReadFaultProxy(backend.server_address[1],Path(directory)/'wire.json')
            resources.callback(proxy.close)
            with socket.create_connection(('127.0.0.1',proxy.port),timeout=3) as client:
                with client.makefile('rb') as response:
                    client.sendall(read);self.assertEqual(subject.frame(response)[0],[b'owned',-1])
                    with proxy.lock:
                        accepted=[s for s in proxy.sockets if s.getsockname()[1]==proxy.port]
                        self.assertEqual(len(accepted),1)
                        self.assertIsNone(accepted[0].gettimeout(),'pooled idle client must wait until an actual command or owned shutdown')
                    # Receiving bytes can precede the proxy's following evidence
                    # append. Arm only after that actual observation is visible;
                    # a socket reply alone is not the recorded healthy preimage.
                    deadline=time.monotonic()+3
                    while not any(e.get('kind')=='MONEY_READ' and e.get('clientReply') for e in proxy.snapshot()['events']):
                        self.assertLess(time.monotonic(),deadline,'healthy wire observation was not recorded')
                        time.sleep(.001)
                    proxy.arm(key)
                    client.sendall(encode([b'PING']))
                    self.assertEqual(subject.frame(response)[0],b'OK')
                    client.sendall(read);self.assertEqual(subject.frame(response),(None,b''))
            proxy.recover()
            with socket.create_connection(('127.0.0.1',proxy.port),timeout=3) as client:
                with client.makefile('rb') as response:
                    client.sendall(read);self.assertEqual(subject.frame(response)[0],[b'owned',-1])
            proxy.close();self.assertTrue(subject.validate_transcript(proxy.snapshot()))



if __name__=='__main__':unittest.main()
