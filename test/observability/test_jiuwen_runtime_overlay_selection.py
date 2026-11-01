import unittest
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import patch
from jiuwen_restricted_recovery import select_verified_runtime, ContractFailure

class RuntimeSelectionTest(unittest.TestCase):
 def test_legacy_selection_is_not_relabelled_as_verified_current_runtime(self):
  cp=[Path('old-a'),Path('old-b')]
  with patch('jiuwen_restricted_recovery.runtime_overlay') as verify:
   self.assertEqual(select_verified_runtime(SimpleNamespace(runtime_worktree=None,runtime_build_summary=None),cp),cp)
   verify.assert_not_called()
 def test_partial_overlay_arguments_cannot_silently_fall_back(self):
  for a,b in [(Path('runtime'),None),(None,Path('summary'))]:
   with self.subTest(a=a,b=b),self.assertRaises(ContractFailure):select_verified_runtime(SimpleNamespace(runtime_worktree=a,runtime_build_summary=b),[Path('old')])
 def test_verified_target_precedes_old_jar_and_has_no_duplicate_entry(self):
  args=SimpleNamespace(runtime_worktree=Path('runtime'),runtime_build_summary=Path('summary'))
  target=[Path('target-spec'),Path('target-app')]
  with patch('jiuwen_restricted_recovery.runtime_overlay',return_value=target) as verify:
   self.assertEqual(select_verified_runtime(args,[Path('old'),*target]),[*target,Path('old')]);verify.assert_called_once_with(args.runtime_worktree,args.runtime_build_summary)
 def test_invalid_build_must_propagate_instead_of_reusing_old_private_jar(self):
  with patch('jiuwen_restricted_recovery.runtime_overlay',side_effect=ContractFailure('RUNTIME_TARGETED_OR_SKIPPED')):
   with self.assertRaisesRegex(ContractFailure,'RUNTIME_TARGETED_OR_SKIPPED'):select_verified_runtime(SimpleNamespace(runtime_worktree=Path('runtime'),runtime_build_summary=Path('summary')),[Path('old')])

if __name__=='__main__':unittest.main()
