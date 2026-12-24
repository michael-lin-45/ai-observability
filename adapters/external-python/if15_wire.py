
"""Narrow r2 OTLP metric projection. No arbitrary JSON or protobuf enters the sender."""

from datetime import datetime, timezone
from hashlib import sha256
import json
import struct


LONG_MAX = (1 << 63) - 1
METRIC = "gen_ai.client.token.usage"
UNIT = "{token}"
SCOPE = "m1"
MEDIA = {"json": "application/json", "proto": "application/x-protobuf"}


def json_bytes(value):
    return json.dumps(value, separators=(",", ":"), ensure_ascii=True, allow_nan=False).encode()


def digest(raw):
    return sha256(raw).hexdigest()


def attributes(items):
    return [{"key": key, "value": {"stringValue": value}} for key, value in items.items()]


def resource_metric(producer, tags, start, end, value):
    resource = {"service.name": producer, "producer.id": producer}
    point = dict(startTimeUnixNano=str(start), timeUnixNano=str(end),
                 asInt=str(value), attributes=attributes(tags))
    metric = dict(name=METRIC, unit=UNIT, sum=dict(
        dataPoints=[point], aggregationTemporality=1, isMonotonic=True))
    return dict(resource=dict(attributes=attributes(resource)),
                scopeMetrics=[dict(scope={"name": SCOPE}, metrics=[metric])])


def _instant(ns):
    seconds, fraction = divmod(ns, 10**9)
    base = datetime.fromtimestamp(seconds, timezone.utc).strftime("%Y-%m-%dT%H:%M:%S")
    if not fraction:
        return base + "Z"
    fraction_text = f"{fraction:09d}"
    return base + "." + (fraction_text[:3] if fraction % 10**6 == 0 else
                         fraction_text[:6] if fraction % 10**3 == 0 else fraction_text) + "Z"


def _r2_values(attributes):
    # OtlpMetricPayload.Value, serialized by the frozen Jackson configuration.
    return {key: dict(stringValue=value, intValue=None, doubleValue=None, boolValue=None)
            for key, value in sorted(attributes.items())}


def platform_digest(producer, tags, start, end, value):
    """Mirror only the independently checked r2 RUN-011/012 normalized counter fingerprint."""
    direction, model = tags["gen_ai.token.type"], tags["gen_ai.request.model"]
    metric_id = {"input": "RUN-011", "output": "RUN-012"}[direction]
    resource = {"service.name": producer, "producer.id": producer,
                "deployment.environment.name": "demo", "service.version": "1.0.0"}
    series = digest(json_bytes(["otlp-source-series-v1", _r2_values(resource), SCOPE,
                               None, METRIC, UNIT, _r2_values(tags)]))
    start_text, end_text = _instant(start), _instant(end)
    # Java Double.toString uses scientific notation from 10^7. Keep the supported
    # synthetic values below that threshold so integer text is unambiguous.
    material = "|".join((metric_id, METRIC, start_text, end_text, "raw",
                         str(value) + ".0", "", "", "", "", "", "[]", "[]",
                         "{gen_ai.token.type=" + direction + ", model=" + model + "}",
                         "COUNTER", "DELTA", "otlp", "FRESH", end_text))
    return digest((digest(material.encode()) + "|series|" + series).encode())


def _varint(number):
    result = bytearray()
    while number >= 128:
        result.append(128 | (number & 127))
        number >>= 7
    result.append(number)
    return bytes(result)


def _field(number, body):
    return _varint(number * 8 + 2) + _varint(len(body)) + body


def _string(number, value):
    return _field(number, value.encode("ascii"))


def _attrs(number, attributes):
    return b"".join(_field(number, _string(1, a["key"]) +
                            _field(2, _string(1, a["value"]["stringValue"])))
                    for a in attributes)


def _resource_proto(resource):
    scope, = resource["scopeMetrics"]
    metric, = scope["metrics"]
    point, = metric["sum"]["dataPoints"]
    # NumberDataPoint fixed64 times and oneof sfixed64 value, including explicit zero.
    number = struct.pack("<BQ BQ Bq", 0x11, int(point["startTimeUnixNano"]),
                         0x19, int(point["timeUnixNano"]), 0x31, int(point["asInt"]))
    number += _attrs(7, point["attributes"])
    counter = _field(1, number) + b"\x10\x01\x18\x01"
    metric_wire = _string(1, metric["name"]) + _string(3, metric["unit"]) + _field(7, counter)
    scope_wire = _field(1, _string(1, scope["scope"]["name"])) + _field(2, metric_wire)
    return _field(1, _field(1, _attrs(1, resource["resource"]["attributes"])) + _field(2, scope_wire))


def encode(resources, encoding):
    if encoding == "json":
        return json_bytes({"resourceMetrics": resources})
    if encoding == "proto":
        return b"".join(_resource_proto(resource) for resource in resources)
    raise ValueError("ENCODING")


class InvalidResponse(ValueError):
    pass


def parse_json(raw):
    def unique(pairs):
        result = dict(pairs)
        if len(result) != len(pairs):
            raise InvalidResponse("JSON_DUPLICATE")
        return result

    def invalid(_):
        raise InvalidResponse("JSON_NONFINITE")

    try:
        return json.loads(raw.decode("utf-8"), object_pairs_hook=unique, parse_constant=invalid)
    except (UnicodeError, ValueError, RecursionError):
        raise InvalidResponse("JSON_RESPONSE") from None


def _read_varint(raw, start):
    number = 0
    for shift in range(0, 70, 7):
        if start >= len(raw):
            break
        octet = raw[start]
        number |= (octet & 127) << shift
        start += 1
        if octet < 128 and number <= 2**64 - 1:
            return number, start
    raise InvalidResponse("PROTO_VARINT")


def _fields(raw, spec):
    pos = 0
    fields = {}
    while pos < len(raw):
        tag, pos = _read_varint(raw, pos)
        if tag not in spec or tag in fields:
            raise InvalidResponse("PROTO_FIELD")
        value, pos = _read_varint(raw, pos)
        if tag & 7 == 2:
            end = pos + value
            if end > len(raw):
                raise InvalidResponse("PROTO_LENGTH")
            value, pos = raw[pos:end], end
        fields[tag] = value
    return fields


def _partial(count, warning, size):
    if isinstance(count, str) and 1 <= len(count) <= 19 and count.isascii() and count.isdecimal():
        count = int(count)
    if type(count) is not int or not 0 <= count <= size or type(warning) is not str:
        raise InvalidResponse("PARTIAL_SUMMARY")
    return ("PARTIAL" if count else "WARNING" if warning else "UNKEYED", count, bool(warning))


def classify(status, body, encoding, size):
    """Transport summary is informational. Never return an acknowledgement."""
    if status in (401, 403):
        return "DENIED", None, False
    if status != 200:
        return "HTTP_OTHER", None, False
    try:
        if encoding == "proto":
            summary = _fields(_fields(body, {10}).get(10, b""), {8, 18})
            return _partial(summary.get(8, 0), summary.get(18, b"").decode(), size)
        obj = parse_json(body)
        if not isinstance(obj, dict):
            raise InvalidResponse("OTLP_ENVELOPE")
        if set(obj) <= {"partialSuccess"}:
            partial = obj.get("partialSuccess", {})
            if isinstance(partial, dict) and set(partial) <= {"rejectedDataPoints", "errorMessage"}:
                return _partial(partial.get("rejectedDataPoints", 0), partial.get("errorMessage", ""), size)
        if set(obj) <= {"code", "message", "data", "meta"} and type(obj.get("code")) is int and obj["code"] == 0:
            data = obj.get("data")
            if isinstance(data, dict):
                parsed, accepted, quarantined = (data.get(k) for k in ("parsed", "accepted", "quarantined"))
                if (all(type(n) is int for n in (parsed, accepted, quarantined))
                        and 0 <= quarantined <= parsed <= size and 0 <= accepted <= parsed):
                    return _partial(size - accepted, "", size)
        raise InvalidResponse("OTLP_ENVELOPE")
    except (InvalidResponse, UnicodeError):
        return "INVALID_SUMMARY", None, False
