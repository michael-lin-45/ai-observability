"""R35-E01..E04 oracle unit tests: strict time parsing, completeness negatives,
legal serial phases and duplicate/owner negatives. E05 (five live rounds) drives
this module against the platform rows separately."""
from __future__ import annotations

import unittest

from jiuwen_evt10_span_oracle import OracleFailure, oracle, parse_epoch


def span(span_id, phase, identity, start, end, owner='sdk', trace='trace-1'):
    return {'span_id': span_id, 'trace_id': trace, 'phase': phase, 'identity': identity,
            'start_time': start, 'end_time': end, 'owner': owner}


def good_round():
    return {'trace_id': 'trace-1', 'unit': 'epoch_ms',
            'phases': [('route', 1), ('summarise', 1), ('dispatch', 1)],
            'owner_field': 'owner', 'expected_owners': {'sdk'}}


def rows():
    return [span('s1', 'route', 'exec-1', 1000, 2000),
            span('s2', 'summarise', 'exec-2', 3000, 4000),
            span('s3', 'dispatch', 'exec-3', 2500, 2600)]


class ParseEpochTest(unittest.TestCase):
    def test_declared_units_convert_exactly_once(self):
        self.assertEqual(parse_epoch('1970-01-01T00:00:01Z', 'iso', 'f'), 1_000_000_000)
        self.assertEqual(parse_epoch(1.5, 'epoch_s', 'f'), 1_500_000_000)
        self.assertEqual(parse_epoch(1, 'epoch_ms', 'f'), 1_000_000)
        self.assertEqual(parse_epoch(7, 'epoch_ns', 'f'), 7)

    def test_missing_invalid_and_zero_fail_loudly(self):
        for value, unit in ((None, 'epoch_ms'), ('', 'epoch_ms'), ('garbage', 'epoch_ms'),
                            (0, 'epoch_ms'), (-5, 'epoch_s'), ('1970-01-01T00:00:00Z', 'iso'),
                            ('2026-10-30T00:00:00', 'iso'), (1, 'furlongs')):
            with self.subTest(value=value, unit=unit), self.assertRaises(OracleFailure):
                parse_epoch(value, unit, 'f')


class CompletenessTest(unittest.TestCase):
    def test_empty_trace_and_foreign_rows_fail(self):
        with self.assertRaises(OracleFailure):
            oracle(good_round(), [])
        with self.assertRaises(OracleFailure):
            oracle(good_round(), rows() + [span('x', 'route', 'e', 1, 2, trace='other-session')])

    def test_phase_count_mismatch_fails(self):
        short = rows()[:2]
        with self.assertRaises(OracleFailure):
            oracle(good_round(), short)


class SerialPhaseTest(unittest.TestCase):
    def test_legal_serial_and_nested_phases_pass(self):
        # summarise (3000-4000) runs after route; dispatch nests inside the gap.
        result = oracle(good_round(), rows())
        self.assertEqual(result['phases'], {'route': 1, 'summarise': 1, 'dispatch': 1})
        self.assertEqual(result['owners'], ['sdk'])

    def test_end_before_start_fails(self):
        bad = [span('s1', 'route', 'exec-1', 2000, 1000)]
        spec = {'trace_id': 'trace-1', 'unit': 'epoch_ms', 'phases': [('route', 1)],
                'owner_field': 'owner'}
        with self.assertRaises(OracleFailure):
            oracle(spec, bad)


class DuplicateTest(unittest.TestCase):
    def test_overlapping_duplicate_same_identity_fails(self):
        overlap = rows() + [span('s1b', 'route', 'exec-1', 1500, 2500)]
        with self.assertRaises(OracleFailure):
            oracle(good_round(), overlap)

    def test_repeated_identity_serial_fails(self):
        repeat = rows() + [span('s1b', 'route', 'exec-1', 5000, 6000)]
        with self.assertRaises(OracleFailure):
            oracle(good_round(), repeat)

    def test_double_exported_span_id_fails(self):
        mixed = rows() + [span('s2', 'summarise', 'exec-2b', 5000, 6000, owner='adapter')]
        with self.assertRaises(OracleFailure):
            oracle(good_round(), mixed)

    def test_expected_owner_set_mismatch_fails(self):
        spec = good_round()
        spec['expected_owners'] = {'adapter'}
        with self.assertRaises(OracleFailure):
            oracle(spec, rows())

    def test_multiple_producing_owners_are_legal_within_expected_set(self):
        spec = good_round()
        spec['phases'] = [('route', 1), ('summarise', 2), ('dispatch', 1)]
        spec['expected_owners'] = {'sdk', 'adapter'}
        mixed = rows() + [span('s4', 'summarise', 'exec-2b', 5000, 6000, owner='adapter')]
        result = oracle(spec, mixed)
        self.assertEqual(result['owners'], ['adapter', 'sdk'])


if __name__ == '__main__':
    unittest.main()
