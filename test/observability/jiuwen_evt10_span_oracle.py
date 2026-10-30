"""R37 EVT10 v2 row oracle. Requires independently captured source and platform rows.

A passing row comparison is not proof that a native source collector was deployed.
The harness must freeze the execution manifest before reading the platform result.
"""
from collections import Counter
from datetime import datetime, timezone
from decimal import Decimal, InvalidOperation, localcontext
import re


class OracleFailure(AssertionError):
    """Malformed, incomplete or inconsistent evidence; never an empty success."""


def require(condition, message):
    if not condition:
        raise OracleFailure(message)


MAX_NS = 2**63 - 1
ISO = re.compile(r'^(\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2})(?:\.(\d{1,9}))?(Z|[+-]\d{2}:\d{2})$')


def parse_epoch(value, unit, field):
    """Exact positive signed-64-bit nanoseconds; reject precision loss and invalid units."""
    require(type(unit) is str, field + ': unit type')
    require(type(value) in (int, str, Decimal), field + ': timestamp type')
    require(not isinstance(value, str) or bool(value.strip()), field + ': missing timestamp')
    try:
        if unit == 'iso':
            match = ISO.fullmatch(str(value))
            require(match is not None, field + ': ISO timestamp requires offset and at most nine fraction digits')
            base, fraction, offset = match.groups()
            require(offset == 'Z' or (int(offset[1:3]) < 24 and int(offset[4:6]) < 60), field + ': invalid ISO offset')
            parsed = datetime.fromisoformat(base + ('+00:00' if offset == 'Z' else offset))
            delta = parsed.astimezone(timezone.utc) - datetime(1970, 1, 1, tzinfo=timezone.utc)
            nanos = (delta.days * 86400 + delta.seconds) * 1_000_000_000 + int((fraction or '').ljust(9, '0'))
        else:
            factors = {'epoch_s': 1_000_000_000, 'epoch_ms': 1_000_000, 'epoch_ns': 1}
            require(unit in factors, field + ': unknown unit')
            number = Decimal(str(value))
            require(number.is_finite(), field + ': nonfinite timestamp')
            require(0 < number <= MAX_NS, field + ': timestamp outside range')
            # Decimal's default precision would round a very small fractional tail.
            with localcontext() as context:
                context.prec = max(28, len(number.as_tuple().digits) + 12)
                nanos_value = number * factors[unit]
            require(nanos_value == nanos_value.to_integral_value(), field + ': subnanosecond precision')
            nanos = int(nanos_value)
    except (ValueError, OverflowError, InvalidOperation) as error:
        raise OracleFailure(field + ': invalid timestamp') from error
    require(0 < nanos <= MAX_NS, field + ': timestamp outside range')
    return nanos


SLOT_FIELDS = ('identity', 'attempt', 'phase', 'service')
EXEC_FIELDS = set(SLOT_FIELDS) | {'instrumentation_scope'}
SPEC_FIELDS = {'schema_version', 'trace_id', 'unit', 'phases', 'expected_executions', 'external_parent_ids'}


def slot(row):
    return tuple(row[field] for field in SLOT_FIELDS)


def text(value):
    return type(value) is str and bool(value.strip())


def validate_spec(spec):
    require(isinstance(spec, dict) and set(spec) == SPEC_FIELDS, 'spec: missing or unknown key; legacy owner inference rejected')
    require(type(spec['schema_version']) is int and spec['schema_version'] == 2, 'spec: unsupported version')
    require(text(spec['trace_id']), 'spec: trusted trace missing')
    require(spec['unit'] in ('iso', 'epoch_s', 'epoch_ms', 'epoch_ns'), 'spec: unit missing')
    phases = spec['phases']
    require(isinstance(phases, list) and bool(phases), 'spec: phases missing')
    counts = {}
    for pair in phases:
        require(isinstance(pair, (list, tuple)) and len(pair) == 2, 'spec: phase shape')
        phase, count = pair
        require(text(phase) and phase not in counts and type(count) is int and count > 0, 'spec: phase/count invalid')
        counts[phase] = count
    executions = spec['expected_executions']
    require(isinstance(executions, list) and bool(executions), 'spec: execution manifest missing')
    expected = {}
    for entry in executions:
        require(isinstance(entry, dict) and set(entry) == EXEC_FIELDS, 'spec: execution shape')
        require(all(text(entry[f]) for f in EXEC_FIELDS - {'attempt'}), 'spec: execution identity missing')
        require(type(entry['attempt']) is int and entry['attempt'] > 0, 'spec: attempt invalid')
        key = slot(entry)
        require(key not in expected, 'spec: duplicate execution')
        expected[key] = entry['instrumentation_scope']
    require(Counter(entry['phase'] for entry in executions) == counts, 'spec: phase counts differ from frozen execution manifest')
    external = spec['external_parent_ids']
    require(isinstance(external, list) and all(text(x) for x in external) and len(external) == len(set(external)), 'spec: external parent identities invalid')
    return counts, expected, set(external)


def normalize(rows, spec, expected, external, origin):
    require(isinstance(rows, list) and bool(rows), origin + ': missing rows')
    ids, slots, normalized = set(), set(), {}
    required = EXEC_FIELDS | {'trace_id', 'span_id', 'parent_span_id', 'start_time', 'end_time', 'status_code'}
    for row in rows:
        require(isinstance(row, dict) and required <= set(row), origin + ': incomplete row')
        require(row['trace_id'] == spec['trace_id'], origin + ': foreign trace')
        require(all(text(row[f]) for f in required - {'attempt', 'parent_span_id', 'start_time', 'end_time'}), origin + ': identity missing')
        require(type(row['attempt']) is int and row['attempt'] > 0, origin + ': attempt invalid')
        require(row['parent_span_id'] is None or text(row['parent_span_id']), origin + ': parent invalid')
        require(row['status_code'] in ('UNSET', 'OK', 'ERROR'), origin + ': status invalid')
        require(row['span_id'] not in ids, origin + ': duplicate span_id')
        ids.add(row['span_id'])
        key = slot(row)
        require(key not in slots, origin + ': duplicate execution (serial or overlapping)')
        slots.add(key)
        require(key in expected, origin + ': undeclared execution')
        require(row['instrumentation_scope'] == expected[key], origin + ': instrumentation owner changed')
        start = parse_epoch(row['start_time'], spec['unit'], origin + ': start')
        end = parse_epoch(row['end_time'], spec['unit'], origin + ': end')
        require(end >= start, origin + ': end before start')
        normalized[row['span_id']] = (row['trace_id'], row['parent_span_id'], key,
                                      row['instrumentation_scope'], start, end, row['status_code'])
    # Cycle/orphan checks are structural only; cross-process clocks need not nest.
    for sid in normalized:
        path = set()
        current = sid
        while current in normalized:
            require(current not in path, origin + ': parent cycle')
            path.add(current)
            current = normalized[current][1]
        require(current is None or current in external, origin + ': orphan parent')
    require(slots == set(expected), origin + ': missing executions or truncated page')
    return normalized


def oracle(round_spec, spans, source_spans=None):
    """Compare all frozen execution slots and exact source/platform span identities.

    instrumentation_scope identifies the instrumenter; service identifies the agent.
    Source rows are mandatory. Missing raw source evidence fails instead of inferring
    it from service names, unique span IDs, or collector aggregate counters.
    """
    counts, expected, external = validate_spec(round_spec)
    require(source_spans is not None, 'source: raw SDK export evidence missing')
    platform = normalize(spans, round_spec, expected, external, 'platform')
    source = normalize(source_spans, round_spec, expected, external, 'source')
    missing, extra = set(source) - set(platform), set(platform) - set(source)
    changed = [sid for sid in set(platform) & set(source) if platform[sid] != source[sid]]
    require(not missing and not extra and not changed, 'source/platform: identity or content difference')
    return {'scope': 'row_level_comparison_only', 'spans': len(platform),
            'services': sorted({row['service'] for row in spans}),
            'instrumentation_scopes': sorted(set(expected.values())), 'phases': counts,
            'source_platform_delta': {'missing': 0, 'extra': 0, 'changed': 0}}


def main(argv=None):
    import argparse
    import hashlib
    import json
    from pathlib import Path
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('spec', 'platform', 'source', 'output'):
        parser.add_argument('--' + name, type=Path, required=True)
    args = parser.parse_args(argv)
    result = {'scope': 'row_level_comparison_only', 'verdict': 'REJECTED', 'inputs': {}}
    def object_pairs(pairs):
        value = {}
        for key, item in pairs:
            require(key not in value, 'JSON: duplicate key')
            value[key] = item
        return value
    try:
        inputs = {}
        for name in ('spec', 'platform', 'source'):
            path = getattr(args, name)
            raw = path.read_bytes()
            result['inputs'][name] = {'sha256': hashlib.sha256(raw).hexdigest()}
            inputs[name] = json.loads(raw.decode('utf-8'), object_pairs_hook=object_pairs, parse_float=Decimal,
                                      parse_constant=lambda _: require(False, 'JSON: nonfinite constant'))
        result['comparison'] = oracle(inputs['spec'], inputs['platform'], inputs['source'])
        result['verdict'] = 'ROW_COMPARISON_PASS'
    except (OracleFailure, OSError, ValueError) as error:
        # Controlled messages have no row body, model content or secret values.
        result['failure_type'] = type(error).__name__
        if isinstance(error, OracleFailure):
            result['reason'] = str(error)
    with args.output.open('x', encoding='utf-8') as stream:
        json.dump(result, stream, ensure_ascii=False, indent=2)
    print(result['verdict'])
    return 0 if result['verdict'] == 'ROW_COMPARISON_PASS' else 1


if __name__ == '__main__':
    raise SystemExit(main())
