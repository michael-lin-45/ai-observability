import unittest
from jiuwen_restricted_recovery_owner import admission_contract, ContractFailure


class AdmissionContractTest(unittest.TestCase):
    def rows(self):
        return [dict(event='ROOT_ADMISSION_READY', pid=pid, sid='sid', expectedDigest='a'*64) for pid in [1, 2]] + [
            dict(event='ROOT_ADMISSION_CAS', pid=1, sid='sid', won=True),
            dict(event='ROOT_ADMISSION_CAS', pid=2, sid='sid', won=False)]

    def test_same_baseline_and_single_winner(self):
        self.assertEqual(1, admission_contract(self.rows(), [1, 2], 'sid')['winners'])

    def test_missing_duplicate_and_wrong_pid_rejected(self):
        for rows in [[], self.rows()[:-1], self.rows()+[self.rows()[0]],
                     [{**row, 'pid': 3} for row in self.rows()]]:
            with self.subTest(rows=rows), self.assertRaises(ContractFailure):
                admission_contract(rows, [1, 2], 'sid')

    def test_different_expected_cannot_prove_race(self):
        rows = self.rows()
        rows[1]['expectedDigest'] = 'b'*64
        with self.assertRaises(ContractFailure):
            admission_contract(rows, [1, 2], 'sid')

    def test_two_winners_zero_winners_and_untyped_boolean_rejected(self):
        for first, second in [(True, True), (False, False), (1, False), (True, 'false')]:
            rows = self.rows()
            rows[2]['won'], rows[3]['won'] = first, second
            with self.subTest(first=first, second=second), self.assertRaises(ContractFailure):
                admission_contract(rows, [1, 2], 'sid')


if __name__ == '__main__':
    unittest.main()
