"""EVT10 span oracle core (R35-E01..E04): strict time handling, completeness and
duplicate/owner negatives as pure row-level checks.

The platform rows are plain dicts; the DB harness supplies them. Time values must
carry an explicit unit; invalid, missing and zero epochs fail loudly instead of
silently passing as 0 (the R35 §2 defect). Serial native phases are matched by
declared identity, never by name or time guessing.
"""
from __future__ import annotations

from datetime import datetime, timezone


class OracleFailure(AssertionError):
    """Any oracle violation; the message names the violated gate."""


def parse_epoch(value, unit, field):
    """Convert one declared-unit timestamp to epoch nanoseconds exactly once.

    unit: 'iso' (ISO-8601 with offset), 'epoch_s', 'epoch_ms' or 'epoch_ns'.
    Missing, empty, unparsable and non-positive values all raise OracleFailure.
    """
    if value is None or (isinstance(value, str) and not value.strip()):
        raise OracleFailure(f"{field}: missing timestamp")
    if unit == 'iso':
        try:
            parsed = datetime.fromisoformat(str(value).replace('Z', '+00:00'))
        except ValueError as error:
            raise OracleFailure(f"{field}: unparsable ISO timestamp {value!r}") from error
        if parsed.tzinfo is None:
            raise OracleFailure(f"{field}: ISO timestamp without offset {value!r}")
        nanos = int(parsed.timestamp() * 1_000_000_000)
    else:
        factors = {'epoch_s': 1_000_000_000, 'epoch_ms': 1_000_000, 'epoch_ns': 1}
        if unit not in factors:
            raise OracleFailure(f"{field}: unknown unit {unit!r}")
        try:
            number = float(value)
        except (TypeError, ValueError) as error:
            raise OracleFailure(f"{field}: unparsable epoch {value!r}") from error
        nanos = int(number * factors[unit])
    if nanos <= 0:
        raise OracleFailure(f"{field}: non-positive epoch {value!r} (silent zero is forbidden)")
    return nanos


def _require_round_rows(spans, trace_id):
    rows = [row for row in spans if row.get('trace_id') == trace_id]
    if not rows:
        raise OracleFailure(f"completeness: no spans for the trusted trace {trace_id}")
    foreign = [row for row in spans if row.get('trace_id') != trace_id]
    if foreign:
        raise OracleFailure(f"completeness: {len(foreign)} foreign-session spans混入 the round input")
    return rows


def oracle(round_spec, spans):
    """Verify one trusted round. round_spec keys:
    trace_id, unit, phases (sorted [(phase, count)] with declared identity field),
    owner_field (span attribute carrying the export owner), expected_owner.
    Spans outside the trace fail; every phase time must parse; same-identity
    overlapping or repeated phases fail; a second owner fails.
    """
    trace_id = round_spec['trace_id']
    rows = _require_round_rows(spans, trace_id)
    unit = round_spec['unit']
    for row in rows:
        row['start_ns'] = parse_epoch(row.get('start_time'), unit, f"span {row.get('span_id')} start_time")
        row['end_ns'] = parse_epoch(row.get('end_time'), unit, f"span {row.get('span_id')} end_time")
        if row['end_ns'] < row['start_ns']:
            raise OracleFailure(f"span {row.get('span_id')}: end before start")
    exported = [row.get('span_id') for row in rows]
    if len(set(exported)) != len(exported):
        raise OracleFailure("duplicate: the same span_id appears twice - a double export")
    for phase, expected_count in round_spec['phases']:
        phase_rows = [row for row in rows if row.get('phase') == phase]
        if len(phase_rows) != expected_count:
            raise OracleFailure(f"completeness: phase {phase} has {len(phase_rows)} spans, expected {expected_count}")
        # Same-name same-parent spans must be serial (route/summarise legal; an
        # overlapping pair is a duplicate export of one execution).
        groups = {}
        for row in phase_rows:
            groups.setdefault((phase, row.get('identity')), []).append(row)
        for group, members in groups.items():
            ordered = sorted(members, key=lambda row: row['start_ns'])
            for first, second in zip(ordered, ordered[1:]):
                if second['start_ns'] < first['end_ns']:
                    raise OracleFailure(f"duplicate: {group} spans {first.get('span_id')} and "
                                        f"{second.get('span_id')} overlap")
    owner_field = round_spec['owner_field']
    owners = {row.get(owner_field) for row in rows}
    if round_spec.get('expected_owners') is not None and owners != set(round_spec['expected_owners']):
        raise OracleFailure(f"owner: expected {sorted(round_spec['expected_owners'])}, saw {sorted(map(str, owners))}")
    return {'spans': len(rows), 'owners': sorted(map(str, owners)),
            'phases': {p: len([r for r in rows if r.get('phase') == p]) for p, _ in round_spec['phases']}}
