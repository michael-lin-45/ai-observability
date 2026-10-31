import unittest
from jiuwen_restricted_recovery_crash import crash_exit_contract, ContractFailure


class CrashExitContractTest(unittest.TestCase):
    def test_all_exact_owned_fault_exits(self):
        for point, code in [('before-append', 91), ('after-append', 92), ('after-rearm', 93)]:
            marker = dict(event='ROOT_CRASH_READY', point=point, pid=123, expectedExit=code)
            self.assertEqual(marker, crash_exit_contract(point, dict(actual_exit=code, owned_stop=False), [marker], 123))

    def test_marker_without_actual_crash_rejected(self):
        with self.assertRaises(ContractFailure):
            crash_exit_contract('before-append', dict(actual_exit=0, owned_stop=False),
                                [dict(event='ROOT_CRASH_READY', point='before-append', pid=123, expectedExit=91)], 123)

    def test_operator_stop_is_not_fault_evidence(self):
        with self.assertRaises(ContractFailure):
            crash_exit_contract('before-append', dict(actual_exit=91, owned_stop=True),
                                [dict(event='ROOT_CRASH_READY', point='before-append', pid=123, expectedExit=91)], 123)

    def test_missing_duplicate_wrong_pid_and_wrong_point_rejected(self):
        good = dict(event='ROOT_CRASH_READY', point='before-append', pid=123, expectedExit=91)
        for markers in ([], [good, good], [{**good, 'pid': 124}], [{**good, 'point': 'after-append'}]):
            with self.subTest(markers=markers), self.assertRaises(ContractFailure):
                crash_exit_contract('before-append', dict(actual_exit=91, owned_stop=False), markers, 123)


if __name__ == '__main__':
    unittest.main()
