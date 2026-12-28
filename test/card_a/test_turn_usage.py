import unittest
from turn_usage import attributes, reconcile


class TurnUsageTest(unittest.TestCase):
    control = dict(version=1, calls=2, reported=2, input=2000, output=240, dispatches=1)

    def test_receipts_are_disjoint(self):
        split = reconcile('a', [('a', 600)], [self.control], True, True)
        self.assertEqual(split, dict(control=2240, business=600, total=2840, control_calls=2))
        self.assertEqual(attributes(split)['ai.turn.total'], 2840)
        self.assertEqual(reconcile(None, [], [dict(self.control, dispatches=0)], True, True)['total'], 2240)

    def test_missing_or_ambiguous_is_not_zero(self):
        for receipts in ([], [self.control]*2, [{}], [None], [dict(self.control, reported=1)],
                         [dict(self.control, calls=True)], [dict(self.control, input=-1)],
                         [dict(self.control, output=2147483647)], [dict(self.control, dispatches=2)]):
            self.assertEqual(reconcile('a', [('a', 60)], receipts, True, True), {})
        for business in ([], [('b', 1)], [('a', 1)]*2):
            self.assertEqual(reconcile('a', business, [self.control], True, True), {})
        self.assertEqual(reconcile('a', [('a', 1)], [self.control], True, False), {})

    def test_failure_before_intent_requires_explicit_single_dispatch(self):
        def settle(usage, c=self.control, done=True, expected=True, domain=None):
            return reconcile(domain, usage, [c], expected, done, failed_domains={'a', 'b'})
        one = [('a', 600)]
        self.assertEqual(settle(one), dict(control=2240, business=600, total=2840, control_calls=2))
        for bad in ([], one * 2, [(None, 600)], [('unknown', 600)], [([], 600)]):
            self.assertEqual(settle(bad), {})
        for bad in (dict(dispatches=2), dict(dispatches=0), dict(reported=1)):
            self.assertEqual(settle(one, dict(self.control, **bad)), {})
        self.assertEqual(settle(one, done=False), {})
        self.assertEqual(settle(one, expected=False), {})
        self.assertEqual(settle(one, domain='b'), {})
        self.assertEqual(reconcile(None, one, [self.control], True, True), {})

    def test_zero_and_legacy(self):
        empty = dict(self.control, calls=0, reported=0, input=0, output=0)
        self.assertEqual(reconcile('a', [('a', 0)], [empty], True, True)['total'], 0)
        self.assertEqual(reconcile('a', [('a', 42)], [], False, True), {'total': 42})
        self.assertEqual(attributes({'total': 42}), {})
