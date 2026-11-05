import copy
import http.client
import json
import hashlib
import threading
import unittest
from pathlib import Path
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

from jiuwen_restricted_recovery import ContractFailure
from jiuwen_sdk_terminal_store_fault_test import sample
from jiuwen_terminal_response_fault import (
    DESCRIPTOR, ResponseRelay, require_qualified_inputs, terminal_frame, validate_client, validate_durable,
)


def task_frame(state='TASK_STATE_FAILED'):
    value = dict(id='task', contextId='sid', status=dict(
        state=state, message=dict(metadata={'openjiuwen.error': copy.deepcopy(DESCRIPTOR)})))
    return dict(jsonrpc='2.0', id='request', result=dict(task=value))


def snapshot():
    value = sample('healthy')
    value['journal']['entry']['state'] = 'ACKNOWLEDGED'
    value['task']['status']['message'] = dict(metadata={'openjiuwen.error': copy.deepcopy(DESCRIPTOR)})
    entry = value['journal']['entry']
    event = json.loads(entry['event'])
    event['statusUpdate']['status']['message'] = copy.deepcopy(value['task']['status']['message'])
    entry['event'] = json.dumps(event)
    entry['checksum'] = hashlib.sha1((entry['event']+entry['fingerprint']).encode()).hexdigest()
    return value


class TerminalResponseTest(unittest.TestCase):
    def test_qualification_rejects_missing_added_changed_and_empty_sets(self):
        root = Path('owned-qualification-fixture').resolve()
        old = {str(root): 'directory', str(root/'Required.class'): 'abc',
               str(root/'nested'): 'directory', str(root/'nested/Inner.class'): 'def'}
        require_qualified_inputs(dict(old), dict(old, unrelated='ignored'), [root])
        for mode in ['missing-class', 'missing-directory', 'added', 'changed', 'empty']:
            value = dict(old)
            if mode == 'missing-class': del value[str(root/'Required.class')]
            elif mode == 'missing-directory': del value[str(root/'nested')]
            elif mode == 'added': value[str(root/'Extra.class')] = 'extra'
            elif mode == 'changed': value[str(root/'Required.class')] = 'foreign'
            else: value = {}
            with self.subTest(mode=mode), self.assertRaises(ContractFailure):
                require_qualified_inputs(value, old, [root])

    def test_original_durable_source_and_single_real_write_are_required(self):
        self.assertTrue(validate_durable(snapshot(), 'sid', 'task', 321))
        for mode in ['sealed', 'working', 'pid', 'fake-return', 'twice', 'wrong-descriptor']:
            value = snapshot()
            if mode == 'sealed': value['journal']['entry']['state'] = 'SEALED'
            elif mode == 'working': value['task']['status']['state'] = 'TASK_STATE_WORKING'
            elif mode == 'pid': value['writes'][0]['pid'] = 999
            elif mode == 'fake-return': value['writes'][0]['reply'] = [True, 'OK']
            elif mode == 'twice': value['writes'].append(copy.deepcopy(value['writes'][0]))
            else: value['task']['status']['message']['metadata']['openjiuwen.error']['retryable'] = 0
            with self.subTest(mode=mode), self.assertRaises(ContractFailure):
                validate_durable(value, 'sid', 'task', 321)

    def test_public_failed_never_replaces_private_source_or_identity(self):
        for mode in ['checksum', 'owner', 'empty-input', 'marker', 'no-writes']:
            value = snapshot()
            if mode == 'checksum': value['journal']['entry']['checksum'] = 'bad'
            elif mode in ('owner', 'empty-input'):
                binding = json.loads(value['journal']['entry']['binding'])
                binding[6 if mode == 'owner' else 5] = 'foreign' if mode == 'owner' else ''
                value['journal']['entry']['binding'] = json.dumps(binding)
            elif mode == 'marker': value['journal']['entry']['source'] = 'c' * 64
            else: value['writes'] = []
            with self.subTest(mode=mode), self.assertRaises(ContractFailure):
                validate_durable(value, 'sid', 'task', 321)

    def test_terminal_frame_keeps_original_request_task_context_and_descriptor(self):
        self.assertTrue(terminal_frame(task_frame(), 'request', 'task', 'sid'))
        for mode in ['request', 'task', 'context', 'descriptor', 'fake-cancel', 'fake-complete']:
            frame = task_frame()
            if mode == 'request': frame['id'] = 'foreign'
            elif mode == 'task': frame['result']['task']['id'] = 'foreign'
            elif mode == 'context': frame['result']['task']['contextId'] = 'foreign'
            elif mode == 'descriptor': frame['result']['task']['status']['message']['metadata']['openjiuwen.error']['retryable'] = 0
            else: frame['result']['task']['status']['state'] = 'TASK_STATE_CANCELED' if mode == 'fake-cancel' else 'TASK_STATE_COMPLETED'
            with self.subTest(mode=mode), self.assertRaises(ContractFailure):
                terminal_frame(frame, 'request', 'task', 'sid')

    def test_client_eof_and_terminal_are_distinct(self):
        validate_client([], True, 'request', 'task', 'sid')
        validate_client([task_frame()], False, 'request', 'task', 'sid')
        for frames, dropped in [([], False), ([task_frame()], True), ([task_frame(), task_frame()], False)]:
            with self.subTest(dropped=dropped), self.assertRaises(ContractFailure):
                validate_client(frames, dropped, 'request', 'task', 'sid')

    def transport(self, stream, drop, refuse_proof=False):
        payload = dict(jsonrpc='2.0', id='request', method='SendStreamingMessage' if stream else 'SendMessage',
                       params=dict(message=dict(taskId='task', contextId='sid')))
        body = (b'event:jsonrpc\ndata:' + json.dumps(task_frame('TASK_STATE_WORKING')).encode() + b'\n\n'
                + b'event:jsonrpc\ndata:' + json.dumps(task_frame()).encode() + b'\n\n') if stream else json.dumps(task_frame()).encode()
        class Upstream(BaseHTTPRequestHandler):
            def log_message(self, *args): pass
            def do_POST(self):
                self.rfile.read(int(self.headers['Content-Length']))
                self.send_response(200)
                self.send_header('Content-Type', 'text/event-stream' if stream else 'application/json')
                self.send_header('Content-Length', str(len(body)))
                self.end_headers()
                self.wfile.write(body)
        server = ThreadingHTTPServer(('127.0.0.1', 0), Upstream)
        thread = threading.Thread(target=server.serve_forever)
        thread.start()
        observed = []
        def observe():
            if refuse_proof: raise ContractFailure('OWNED_NO_DURABILITY')
            observed.append(True)
            return dict(source='unit transport stub only')
        relay = ResponseRelay(server.server_port, payload, stream, drop, observe)
        client = http.client.HTTPConnection('127.0.0.1', relay.port, timeout=3)
        try:
            client.request('POST', '/a2a/', json.dumps(payload).encode(), {'Content-Type': 'application/json'})
            raw = client.getresponse().read()
            if refuse_proof:
                self.assertTrue(relay.errors)
                self.assertFalse(relay.rows[0]['dropped'])
                self.assertEqual(relay.withheld, b'')
            else:
                self.assertEqual(observed, [True])
                self.assertEqual(relay.rows[0]['dropped'], drop)
                self.assertEqual(raw, relay.forwarded)
                self.assertEqual(raw + relay.withheld, body)
        finally:
            client.close()
            try:
                if refuse_proof:
                    with self.assertRaises(ContractFailure): relay.close()
                else: relay.close()
            finally:
                server.shutdown(); server.server_close(); thread.join(3)

    def test_real_tcp_query_forward_and_drop_preserve_original_bytes(self):
        for drop in (False, True):
            with self.subTest(drop=drop): self.transport(False, drop)

    def test_real_tcp_stream_forward_and_drop_preserve_original_frames(self):
        for drop in (False, True):
            with self.subTest(drop=drop): self.transport(True, drop)

    def test_missing_authority_cannot_be_recorded_as_a_valid_cut(self):
        self.transport(True, True, refuse_proof=True)


if __name__ == '__main__':
    unittest.main()
