import unittest
from openjiuwen.core.workflow import HttpComponentConfig, HttpRequestParamConfig
from openjiuwen_studio.core.executor.component.component_impl import http_request_comp as studio
from openjiuwen_studio.core.manager.convertor.components.http_request import _http_request_config_convert
from openjiuwen_studio.schemas.node import Node
from studio_track_a_fixture import make_workflow


class HttpCompatTest(unittest.IsolatedAsyncioTestCase):
    async def test_studio_timeout_reaches_actual_sdk_seconds_field(self):
        http = next(n for n in make_workflow("http://127.0.0.1:18281")["schema"]["nodes"] if n["type"] == "20")
        component = studio.HttpRequestComponent("http_test", _http_request_config_convert(Node.model_validate(http)))
        config = component._convert_to_core_config({}, None)
        self.assertEqual(config.request_params.timeout, 1)
        self.assertEqual(config.request_params.advanced_options.timeout, 1000)

    async def test_studio_does_not_turn_http_failure_into_success(self):
        with self.assertRaisesRegex(ValueError, "503"):
            studio.HttpRequestComponent._process_response({"ok": False, "statusCode": 503, "body": {"outcome": "FAILED"}})

    async def parse(self, content, content_type="application/json", status=200):
        component_class = getattr(studio, "_StudioHTTPRequestComponent", studio.CoreHTTPRequestComponent)
        executable = component_class(HttpComponentConfig(request_params=HttpRequestParamConfig(url="http://127.0.0.1:18281"))).to_executable()
        return await executable.process_response({"status_code": status, "headers": {"content-type": content_type}, "content": content, "url": "http://127.0.0.1:18281"})

    async def test_actual_sdk_decoded_json(self):
        self.assertEqual((await self.parse('{"synthetic":true}'))["body"], {"synthetic": True})

    async def test_actual_sdk_decoded_text(self):
        self.assertEqual((await self.parse("READ_ONLY_OK", "text/plain"))["body"], "READ_ONLY_OK")

    async def test_actual_sdk_bytes_and_failure_not_success(self):
        body = b'{"reason_code":"LOCAL_FIXTURE_HTTP_503"}'
        response = await self.parse(body, status=503)
        self.assertEqual(response["body"]["reason_code"], "LOCAL_FIXTURE_HTTP_503")
        self.assertFalse(response["ok"])

    async def test_actual_sdk_binary_preserved(self):
        self.assertEqual((await self.parse(b'\x00\xff', "application/octet-stream"))["body"], b'\x00\xff')


if __name__ == "__main__":
    unittest.main()
