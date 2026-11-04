"""Reject false v2 acceptance without a loaded profile and primary terminal marker."""
import copy
import unittest
from jiuwen_bank_sdk_durable_push import (
    ARCHIVE_V1, ARCHIVE_V2, PROGRESS_KEY, require_archive_ready, require_archive_terminal,
)


class BankStreamArchiveContractTest(unittest.TestCase):
    def test_wrong_or_missing_loaded_profile_rejects(self):
        for ready in ({}, {'streamArchiveVersion': ARCHIVE_V1}):
            with self.assertRaisesRegex(Exception, 'BANK_ARCHIVE_PROFILE_NOT_LOADED'):
                require_archive_ready(ARCHIVE_V2, ready)
        require_archive_ready(ARCHIVE_V2, {'streamArchiveVersion': ARCHIVE_V2})

    def test_missing_open_or_wrong_version_terminal_rejects(self):
        for marker in (None, {'version': 'business-artifacts-v2', 'state': 'OPEN', 'frame': 'content'},
                       {'version': 'unknown', 'state': 'CLOSED'}):
            task = {'id': 'task', 'metadata': {PROGRESS_KEY: marker}}
            with self.assertRaisesRegex(Exception, 'BANK_ARCHIVE_TERMINAL_NOT_CLOSED'):
                require_archive_terminal(ARCHIVE_V2, task)

    def test_closed_primary_is_read_without_rewriting_unknown_body(self):
        task = {'id': 'task', 'metadata': {PROGRESS_KEY: {'version': 'business-artifacts-v2', 'state': 'CLOSED'},
                'future': {'nested': [True, 7, '7']}}, 'artifacts': [{'body': {'opaque': ['kept']}}]}
        before = copy.deepcopy(task)
        result = require_archive_terminal(ARCHIVE_V2, task)
        self.assertEqual(result['taskId'], 'task')
        self.assertEqual(task, before)

    def test_legacy_profile_does_not_require_new_marker(self):
        self.assertEqual(require_archive_terminal(ARCHIVE_V1, {'id': 'old'})['version'], ARCHIVE_V1)


if __name__ == '__main__':
    unittest.main()
