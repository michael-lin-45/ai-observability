"""Synthetic admission controls, never a real execution spec or EVT-10 signoff."""
import hashlib
import json
from pathlib import Path
import stat
import subprocess
import sys
import tempfile
import unittest
from jiuwen_evt10_evidence import check_frozen, freeze
from jiuwen_evt10_span_oracle import OracleFailure


class FrozenAdmissionTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.frozen = self.root / "frozen"
        self.manifest = self.root / "manifest.json"
        self.manifest.write_bytes(b'{"release":"unit-fixture"}')
        self.paths = [self.root / "current-spans.csv", self.root / "current-platform.json"]
        plan = {"schema_version":2,"trace_id":"1"*32,"unit":"epoch_ns", "phases":[["tool",1]],
                "expected_executions":[{"identity":"unit-only","attempt":1,"phase":"tool",
                                        "service":"unit-agent","instrumentation_scope":"unit-scope"}],
                "external_parent_ids":[]}
        freeze(json.dumps(plan).encode(), self.manifest.read_bytes(), "round-1", self.frozen, self.paths)
        self.anchor = hashlib.sha256((self.frozen / "freeze.json").read_bytes()).hexdigest()

    def check(self, **change):
        args = dict(directory=self.frozen,manifest_path=self.manifest,run_id="round-1",
                    forbidden=self.paths,freeze_sha256=self.anchor)
        args.update(change)
        return check_frozen(**args)

    def cli(self, output, **change):
        args = {"frozen-dir":str(self.frozen),"manifest":str(self.manifest),"run-id":"round-1",
                "freeze-sha256":self.anchor,"receipt":str(output)}
        args.update(change)
        command = [sys.executable, str(Path(__file__).with_name("jiuwen_evt10_evidence.py")), "check-frozen"]
        for k,v in args.items():command += ["--"+k,v]
        for path in self.paths:command += ["--platform-path",str(path)]
        return subprocess.run(command,capture_output=True)

    def test_valid_frozen_inputs_are_read_only_and_not_native_admission(self):
        before={p.name:p.read_bytes() for p in self.frozen.iterdir()}
        result=self.check()
        self.assertEqual(result["verdict"],"FROZEN_INPUTS_MATCH_SOURCE_REVIEW_REQUIRED")
        self.assertEqual(result["runId"],"round-1")
        self.assertEqual(before,{p.name:p.read_bytes() for p in self.frozen.iterdir()})
        self.assertIn("no native/five-round acceptance",result["scope"])

    def test_missing_frozen_directory_is_rejected_without_creating_it(self):
        missing=self.root/"missing"
        with self.assertRaisesRegex(OracleFailure,"directory missing"):
            self.check(directory=missing)
        self.assertFalse(missing.exists())

    def test_round_identity_mismatch_rejects_reusing_one_freeze_for_another_round(self):
        with self.assertRaisesRegex(OracleFailure,"wrong round"):
            self.check(run_id="round-2")

    def test_original_freeze_anchor_cannot_be_replaced_with_current_receipt(self):
        receipt=self.frozen/"freeze.json"
        value=json.loads(receipt.read_bytes());value["frozenAt"]="2026-11-08T00:00:00Z"
        receipt.write_text(json.dumps(value),encoding="utf-8")
        with self.assertRaisesRegex(OracleFailure,"receipt hash mismatch"):
            self.check()

    def test_changed_spec_is_rejected_before_use(self):
        path=self.frozen/"spec.json";path.chmod(stat.S_IWRITE)
        value=json.loads(path.read_bytes());value["trace_id"]="2"*32
        path.write_text(json.dumps(value),encoding="utf-8")
        with self.assertRaisesRegex(OracleFailure,"spec changed"):
            self.check()

    def test_changed_frozen_manifest_is_rejected(self):
        path=self.frozen/"release-manifest.json";path.chmod(stat.S_IWRITE);path.write_bytes(b'{}')
        with self.assertRaisesRegex(OracleFailure,"manifest changed"):
            self.check()

    def test_current_release_must_match_the_frozen_bytes(self):
        self.manifest.write_bytes(b'{"release":"different-unit-fixture"}')
        with self.assertRaisesRegex(OracleFailure,"current release differs"):
            self.check()

    def test_reanchored_receipt_cannot_repoint_to_foreign_inputs(self):
        path=self.frozen/"freeze.json";value=json.loads(path.read_bytes());value["specPath"]=str(self.root/"other.json")
        path.write_text(json.dumps(value),encoding="utf-8")
        anchor=hashlib.sha256(path.read_bytes()).hexdigest()
        with self.assertRaisesRegex(OracleFailure,"path binding mismatch"):
            self.check(freeze_sha256=anchor)

    def test_capture_paths_cannot_be_omitted_added_or_duplicated(self):
        for paths in [self.paths[:1],self.paths+[self.root/"extra.json"],self.paths+self.paths]:
            with self.subTest(paths=paths),self.assertRaisesRegex(OracleFailure,"path set differs"):
                self.check(forbidden=paths)

    def test_current_result_already_present_refuses_even_with_valid_freeze(self):
        self.paths[0].write_text("unit-current-result",encoding="utf-8")
        with self.assertRaisesRegex(OracleFailure,"result already exists"):
            self.check()

    def test_unrelated_pre_sql_does_not_mean_current_platform_result_was_read(self):
        (self.root/"pre-sql.csv").write_text("historical-baseline-only",encoding="utf-8")
        self.assertEqual(self.check()["verdict"],"FROZEN_INPUTS_MATCH_SOURCE_REVIEW_REQUIRED")

    def test_cli_success_is_create_only_and_failed_read_writes_no_gate_receipt(self):
        output=self.root/"gate.json";result=self.cli(output)
        self.assertEqual(result.returncode,0,result.stdout+result.stderr)
        before=output.read_bytes();self.assertEqual(self.cli(output).returncode,1);self.assertEqual(output.read_bytes(),before)
        missing=self.root/"not-written.json";result=self.cli(missing,**{"frozen-dir":str(self.root/"missing")})
        self.assertEqual(result.returncode,1);self.assertIn(b"REJECTED",result.stdout);self.assertFalse(missing.exists())

    def test_cli_cannot_add_gate_receipt_inside_frozen_input_directory(self):
        result=self.cli(self.frozen/"gate.json")
        self.assertEqual(result.returncode,1);self.assertFalse((self.frozen/"gate.json").exists())

    def test_invalid_anchor_shape_is_not_accepted_as_an_absence_or_zero_baseline(self):
        for anchor in ["", "0", "z"*64]:
            with self.subTest(anchor=anchor),self.assertRaisesRegex(OracleFailure,"original freeze hash"):
                self.check(freeze_sha256=anchor)


if __name__ == "__main__":
    unittest.main()
