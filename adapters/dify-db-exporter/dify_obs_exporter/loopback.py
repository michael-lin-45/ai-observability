"""Explicitly enabled M1 loopback route, with separate short-lived read and write grants."""
from __future__ import annotations

from email.utils import parsedate_to_datetime
import http.client
import math
import re
import time
from urllib.parse import urlencode

from .dispatch import wire_library
from .reliable import Closed, Scope, number, require

MAX_RESPONSE = 65536
CREDENTIAL = re.compile(r"[A-Za-z0-9._~+/-]{1,510}={0,2}", re.ASCII)


def retry_after(value):
    if value is None:
        return 0
    if re.fullmatch(r"[0-9]{1,10}", value):
        return int(value)
    try:
        date = parsedate_to_datetime(value)
        if date.tzinfo is not None:
            return max(0, math.ceil(date.timestamp() - time.time()))
    except (ValueError, OverflowError, TypeError, OSError):
        pass
    return None  # Unknown server minimum forbids automatic retry.


class Loopback:
    """No proxy, redirect, automatic retry, arbitrary host, path or header injection."""
    def __init__(self, scope, send_port, read_port, *, credentials, enabled=False):
        require(enabled is True, "DISABLED")
        require(type(scope) is Scope and callable(credentials), "ROUTE_SCOPE")
        scope.validate()
        require(number(send_port, 1024, 65535) and number(read_port, 1024, 65535), "ROUTE_PORT")
        self.scope = scope
        self._send_port = send_port
        self._read_port = read_port
        self._credentials = credentials
        wire_library()

    def _grant(self):
        try:
            token, session = self._credentials()
        except Exception:
            raise Closed("AUTH_UNAVAILABLE") from None
        require(all(type(v) is str and CREDENTIAL.fullmatch(v) for v in (token, session))
                and token != session, "AUTH_CREDENTIALS")
        return token, session

    @staticmethod
    def _request(port, method, path, headers, body):
        conn = http.client.HTTPConnection("127.0.0.1", port, timeout=8)
        try:
            conn.request(method, path, headers=headers, body=body)
            with conn.getresponse() as response:
                delay = retry_after(response.getheader("Retry-After"))
                data = response.read(MAX_RESPONSE + 1) if response.status == 200 else b""
                return response.status, data, delay
        except http.client.HTTPException:
            raise OSError("TRANSPORT_UNKNOWN") from None
        finally:
            conn.close()

    def lookup(self, event):
        require(re.fullmatch("df-[a-p]{64}", event), "EVENT_ID")
        _, session = self._grant()
        query = urlencode(dict(system=self.scope.system, producer=self.scope.producer, event=event))
        try:
            status, raw, _ = self._request(
                self._read_port, "GET", "/api/v1/admin/m1/receipts?" + query,
                {"Cookie": "OBSSESSION=" + session, "Accept": "application/json"}, None)
        except OSError:
            raise Closed("QUERY_UNAVAILABLE") from None
        require(status not in (401, 403), "AUTH_DENIED")
        require(status == 200 and len(raw) <= MAX_RESPONSE, "QUERY_UNAVAILABLE")
        wire = wire_library()
        try:
            envelope = wire.parse_json(raw)
        except wire.InvalidResponse:
            raise Closed("QUERY_ENVELOPE") from None
        require(type(envelope) is dict and set(envelope) == {"data"}
                and type(envelope["data"]) is list and len(envelope["data"]) <= 64, "QUERY_ENVELOPE")
        return envelope["data"]

    def _submit(self, payload):
        token, _ = self._grant()
        return self._request(self._send_port, "POST", "/v1/metrics",
                             {"Authorization": "Bearer " + token, "Content-Type": "application/json",
                              "Accept": "application/json"}, payload)
