import importlib.util
import io
from pathlib import Path
import unittest

class RestartProtocolTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        path=Path(__file__).with_name('jiuwen_native_recovery_restart.py')
        spec=importlib.util.spec_from_file_location('restart',path)
        cls.m=importlib.util.module_from_spec(spec);spec.loader.exec_module(cls.m)

    def test_loading_is_the_only_retryable_server_error(self):
        with self.assertRaises(self.m.RedisLoading): self.m.read_reply(io.BytesIO(b'-LOADING Redis is loading data\r\n'))
        for raw in [b'-NOAUTH private-placeholder\r\n',b'-ERR malformed command\r\n',b'-LOADING_OTHER no\r\n']:
            with self.assertRaisesRegex(RuntimeError,'^REDIS_ERROR$'): self.m.read_reply(io.BytesIO(raw))

    def test_real_reply_shapes_and_truncated_reply_fail_closed(self):
        self.assertEqual([b'key',1,'OK'],self.m.read_reply(io.BytesIO(b'*3\r\n$3\r\nkey\r\n:1\r\n+OK\r\n')))
        for raw in [b'',b'+OK',b'$4\r\nxy',b'$-2\r\n',b'?unknown\r\n']:
            with self.subTest(raw=raw),self.assertRaises(RuntimeError): self.m.read_reply(io.BytesIO(raw))

    def test_bounded_loading_retries_but_auth_failure_does_not(self):
        values=iter([self.m.RedisLoading('REDIS_LOADING'),{'key':'same'}]);sleeps=[]
        def read():
            v=next(values)
            if isinstance(v,Exception): raise v
            return v
        self.assertEqual({'key':'same'},self.m.wait_snapshot(read,1,clock=lambda:0,sleep=sleeps.append))
        self.assertEqual([.1],sleeps)
        def auth(): raise RuntimeError('REDIS_ERROR')
        with self.assertRaisesRegex(RuntimeError,'^REDIS_ERROR$'):self.m.wait_snapshot(auth,1,clock=lambda:0,sleep=sleeps.append)
        self.assertEqual([.1],sleeps)

    def test_loading_timeout_remains_failure(self):
        def read():raise self.m.RedisLoading('REDIS_LOADING')
        with self.assertRaises(self.m.RedisLoading):self.m.wait_snapshot(read,1,clock=lambda:2,sleep=lambda _:self.fail('expired wait'))

if __name__=='__main__':unittest.main()
