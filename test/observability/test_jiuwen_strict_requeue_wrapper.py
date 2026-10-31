"""A02-W1 Python component contracts. Mocked Java runners are never end-to-end proof."""
import hashlib
from contextlib import closing, redirect_stderr, redirect_stdout
from concurrent.futures import ThreadPoolExecutor
import io
import importlib.util
import json
import os
from pathlib import Path
import sqlite3
import subprocess
import sys
import tempfile
import traceback
import unittest
from unittest import mock
import zipfile

ROOT = Path(__file__).resolve().parents[2]
SCRIPT = ROOT / "scripts/observability/requeue-jiuwen-outbox-copy.py"
BACKUP_PATH = ROOT / "scripts/observability/backup-jiuwen-outbox.py"
CLASS_ROOT = "com/openjiuwen/service/adapters/agentcore/ext/middleware/otel/session/"
COMMAND = CLASS_ROOT + "SessionOutboxRequeueCommand.class"
MAINTENANCE = CLASS_ROOT + "SessionOutboxMaintenance.class"
INTENT_KEYS = {"version", "entry", "sourceDatabase", "beforeManifestSha256", "workManifestSha256",
               "workDatabaseSha256", "commandClassSha256", "maintenanceClassSha256"}
FINAL_KEYS = {"version", "status", "workerAck", "planSha256", "intentSha256", "beforeManifestSha256",
              "workManifestSha256", "postManifestSha256", "childReceiptSha256", "commandClassSha256",
              "maintenanceClassSha256", "classpathManifestSha256", "childExit"}


def load(path, name):
    spec = importlib.util.spec_from_file_location(name, path)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def digest(value):
    return hashlib.sha256(value).hexdigest()


def encoded(value):
    return json.dumps(value, ensure_ascii=False, sort_keys=True, separators=(",", ":")).encode("utf-8")


def file_hash(path):
    return digest(path.read_bytes())


def tree_hash(path):
    return digest(encoded({p.relative_to(path).as_posix(): file_hash(p)
                           for p in sorted(path.rglob("*")) if p.is_file()}))


class StrictCopyWrapperTest(unittest.TestCase):
    def setUp(self):
        self.assertTrue(SCRIPT.is_file(), "new strict copy wrapper capability is missing")
        self.wrapper = load(SCRIPT, "owned_strict_copy_wrapper")
        self.backup = load(BACKUP_PATH, "owned_strict_copy_backup")
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)
        self.source = self.root / "source.db"
        self.db = sqlite3.connect(self.source)
        self.addCleanup(self.db.close)
        self.db.execute("PRAGMA journal_mode=WAL")
        self.db.execute("PRAGMA wal_autocheckpoint=0")
        self.db.execute("CREATE TABLE session_event_outbox(event_id TEXT PRIMARY KEY,session_id TEXT NOT NULL,"
                        "sequence_no INTEGER NOT NULL,event_json TEXT NOT NULL,status TEXT NOT NULL,attempt INTEGER NOT NULL,"
                        "created_at INTEGER NOT NULL,next_attempt_at INTEGER NOT NULL,lease_until INTEGER NOT NULL,"
                        "last_error TEXT,UNIQUE(session_id,sequence_no))")
        self.db.execute("CREATE TABLE session_event_sequence(session_id TEXT PRIMARY KEY,last_sequence INTEGER NOT NULL)")
        body = json.dumps(dict(producer="owned-producer", session_id="owned-session", turn_id="owned-turn",
                               sequence=2, event_id="owned-event", private_body="sensitive-payload-marker"))
        self.entry = dict(producer="owned-producer", sessionId="owned-session", turnId="owned-turn", sequence=2,
                          eventId="owned-event", payloadSha256=digest(body.encode("utf-8")), expectedStatus="DEAD",
                          expectedReason="UNSUPPORTED_SCHEMA", oldAttempt=3, oldCreatedAt=100,
                          oldNextAttemptAt=200, oldLeaseUntil=30, nowMs=777)
        self.db.execute("INSERT INTO session_event_outbox VALUES(?,?,?,?,?,?,?,?,?,?)",
                        ("owned-event", "owned-session", 2, body, "DEAD", 3, 100, 200, 30, "UNSUPPORTED_SCHEMA"))
        self.db.execute("INSERT INTO session_event_sequence VALUES('owned-session', 2)")
        self.db.commit()
        self.source_bytes = {suffix: file_hash(Path(str(self.source)+suffix)) for suffix in ["", "-wal"]}
        approved = self.backup.seal(self.source, self.root / "approved-preview")
        self.plan = dict(version="outbox-copy-requeue-plan/v1", entry=dict(self.entry), sourceDatabase=str(self.source),
                         sourceTablesSha256=digest(encoded(approved["tables"])))
        self.plan_path = self.root / "external-plan.json"
        self.class_dir = self.root / "classes"
        for relative, data in [(COMMAND, b"owned-command-class"), (MAINTENANCE, b"owned-maintenance-class")]:
            path = self.class_dir / relative
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(data)
        self.classpath = dict(version="outbox-requeue-classpath/v1",
                              classpath=[dict(path=str(self.class_dir), sha256=tree_hash(self.class_dir))],
                              commandClassSha256=file_hash(self.class_dir/COMMAND),
                              maintenanceClassSha256=file_hash(self.class_dir/MAINTENANCE))
        self.cp_path = self.root / "external-classpath.json"
        self.run = self.root / "new-run"
        self.write_inputs()
        self.calls = []

    def write_inputs(self):
        self.plan_path.write_bytes(json.dumps(self.plan, ensure_ascii=False, indent=2).encode("utf-8"))
        self.cp_path.write_bytes(json.dumps(self.classpath, ensure_ascii=False, indent=2).encode("utf-8"))

    def invoke(self, runner=None, **overrides):
        args = dict(plan_file=self.plan_path, plan_sha256=file_hash(self.plan_path),
                    classpath_manifest=self.cp_path, classpath_manifest_sha256=file_hash(self.cp_path),
                    run_directory=self.run, java="owned-java")
        args.update(overrides)
        with mock.patch.object(self.wrapper.subprocess, "run", side_effect=runner or self.child):
            return self.wrapper.requeue_copy(**args)

    def child(self, command, **kwargs):
        self.calls.append(command)
        self.assertEqual(command[-3], CLASS_ROOT.replace("/", ".") + "SessionOutboxRequeueCommand")
        self.assertEqual(command[-2], str(self.run))
        intent_bytes = (self.run / "intent.json").read_bytes()
        self.assertEqual(command[-1], digest(intent_bytes))
        intent = json.loads(intent_bytes)
        self.assertEqual(set(intent), INTENT_KEYS)
        self.assertEqual(intent["entry"], self.entry)
        self.assertEqual((self.run/"plan.json").read_bytes(), self.plan_path.read_bytes())
        self.assertEqual((self.run/"classpath-manifest.json").read_bytes(), self.cp_path.read_bytes())
        with closing(sqlite3.connect(self.run/"work/root-outbox.db")) as db, db:
            db.execute("UPDATE session_event_outbox SET status='PENDING',next_attempt_at=?,lease_until=0,last_error=NULL "
                       "WHERE event_id=?", (self.entry["nowMs"], self.entry["eventId"]))
        receipt = dict(entry=dict(self.entry), oldAttempt=3, oldError="UNSUPPORTED_SCHEMA", oldCreatedAt=100,
                       oldNextAttemptAt=200, oldLeaseUntil=30, newStatus="PENDING", newNextAttemptAt=777, newLeaseUntil=0)
        child = dict(version="outbox-copy-requeue-child/v1", intentSha256=digest(intent_bytes), receipt=receipt,
                     commandClassSha256=self.classpath["commandClassSha256"],
                     maintenanceClassSha256=self.classpath["maintenanceClassSha256"])
        (self.run/"child-receipt.json").write_bytes(encoded(child))
        return subprocess.CompletedProcess(command, 0, stdout=b"untrusted-child-output", stderr=b"")

    def rejected(self, runner=None, uncertain=False, **kwargs):
        with self.assertRaises(self.wrapper.WrapperFailure) as caught:
            self.invoke(runner, **kwargs)
        self.assertEqual(str(caught.exception), "OUTBOX_COPY_REQUEUE_UNCERTAIN" if uncertain else "OUTBOX_COPY_REQUEUE_REJECTED")
        self.assertIsNone(caught.exception.__context__)
        self.assertIsNone(caught.exception.__cause__)
        return caught.exception

    def test_component_copy_is_sealed_verified_and_not_a_worker_ack(self):
        result = self.invoke()
        self.assertEqual(len(self.calls), 1)
        self.assertEqual(set(result), FINAL_KEYS)
        self.assertEqual(result["status"], "COPY_REQUEUED")
        self.assertEqual(result["workerAck"], "NOT_RUN")
        self.assertEqual(result["childExit"], 0)
        self.assertEqual(result["planSha256"], file_hash(self.plan_path))
        self.assertEqual(result["classpathManifestSha256"], file_hash(self.cp_path))
        self.assertEqual(json.loads((self.run/"receipt.json").read_bytes()), result)
        for directory in ["before", "work", "post"]:
            self.assertTrue((self.run/directory/"backup-manifest.json").is_file())
        self.assertEqual({suffix: file_hash(Path(str(self.source)+suffix)) for suffix in ["", "-wal"]}, self.source_bytes)
        with closing(sqlite3.connect(self.run/"before/root-outbox.db")) as before:
            self.assertEqual(before.execute("SELECT status,attempt,created_at FROM session_event_outbox").fetchone(), ("DEAD",3,100))
        with closing(sqlite3.connect(self.run/"post/root-outbox.db")) as post:
            self.assertEqual(post.execute("SELECT status,attempt,created_at,next_attempt_at,lease_until,last_error FROM session_event_outbox").fetchone(),
                             ("PENDING",3,100,777,0,None))
        for p in self.run.rglob("*.json"):
            self.assertNotIn("sensitive-payload-marker", p.read_text(encoding="utf-8"))

    def test_committed_wal_included_and_uncommitted_row_is_excluded(self):
        self.assertTrue(Path(str(self.source)+"-wal").is_file())
        self.db.execute("INSERT INTO session_event_sequence VALUES('uncommitted',999)")
        try:
            self.invoke()
            with closing(sqlite3.connect(self.run/"before/root-outbox.db")) as before:
                self.assertEqual(before.execute("SELECT COUNT(*) FROM session_event_sequence").fetchone()[0], 1)
        finally:
            self.db.rollback()

    def test_existing_run_and_seal_paths_are_never_reused(self):
        self.run.mkdir(); marker=self.run/"keep"; marker.write_bytes(b"keep")
        self.rejected()
        self.assertEqual(list(self.run.iterdir()), [marker])
        self.assertEqual(marker.read_bytes(), b"keep")
        self.assertEqual(self.calls, [])

    def test_plan_and_classpath_file_hash_parameters_are_required_bindings(self):
        for key in ["plan_sha256", "classpath_manifest_sha256"]:
            with self.subTest(key=key):
                self.rejected(**{key:"0"*64})
                self.assertFalse(self.run.exists())

    def test_plan_and_entry_exact_keys_types_and_now_are_not_filled(self):
        original = json.loads(json.dumps(self.plan))
        for mutation in ["unknown-plan", "missing-field", "unknown-entry", "bool", "float", "string", "negative", "overflow"]:
            self.plan = json.loads(json.dumps(original))
            if mutation == "unknown-plan": self.plan["unknown"] = True
            elif mutation == "missing-field": self.plan["entry"].pop("oldAttempt")
            elif mutation == "unknown-entry": self.plan["entry"]["extra"] = 1
            else: self.plan["entry"]["nowMs"] = {"bool":True,"float":1.0,"string":"777","negative":-1,"overflow":2**63}[mutation]
            self.write_inputs()
            with self.subTest(mutation=mutation):
                self.rejected(); self.assertFalse(self.run.exists())
        self.assertEqual(self.calls, [])

    def test_duplicate_keys_and_trailing_json_are_refused_before_any_copy(self):
        for raw in [b'{"version":"x","version":"x"}', self.plan_path.read_bytes()+b' {}']:
            self.plan_path.write_bytes(raw)
            self.rejected(); self.assertFalse(self.run.exists())

    def test_wrong_source_table_digest_cannot_create_intent_or_invoke_child(self):
        self.plan["sourceTablesSha256"] = "0"*64; self.write_inputs()
        self.rejected()
        self.assertEqual(self.calls, [])
        self.assertFalse((self.run/"intent.json").exists())

    def test_source_metadata_or_payload_mismatch_is_not_automatically_repaired(self):
        self.plan["entry"]["oldAttempt"] = 0; self.write_inputs()
        self.rejected()
        self.assertEqual(self.calls, [])

    def test_hardlinked_source_and_class_file_are_refused(self):
        alias = self.root/"source-alias.db"; os.link(self.source,alias)
        self.rejected(); self.assertFalse(self.run.exists())
        alias.unlink()
        alias = self.root/"class-alias.class"; os.link(self.class_dir/COMMAND,alias)
        self.rejected(); self.assertFalse(self.run.exists())

    def test_symlink_source_parent_and_path_alias_are_refused(self):
        alias = self.root/"source-link.db"
        os.symlink(self.source, alias)
        self.plan["sourceDatabase"] = str(alias); self.write_inputs()
        self.rejected(); self.assertFalse(self.run.exists())
        self.plan["sourceDatabase"] = str(self.source.parent)+"/../"+self.source.parent.name+"/"+self.source.name
        self.write_inputs(); self.rejected(); self.assertFalse(self.run.exists())

    def test_classpath_artifacts_and_loaded_class_hashes_are_bound(self):
        old = self.classpath["commandClassSha256"]
        self.classpath["commandClassSha256"]="0"*64; self.write_inputs()
        self.rejected(); self.assertFalse(self.run.exists())
        self.classpath["commandClassSha256"]=old
        (self.class_dir/"extra.txt").write_text("changed")
        self.write_inputs(); self.rejected(); self.assertFalse(self.run.exists())

    def test_classpath_separator_in_directory_name_cannot_expand_to_unsealed_paths(self):
        other=self.root/("semi"+os.pathsep+"colon")
        for relative in (COMMAND,MAINTENANCE):
            (other/relative).parent.mkdir(parents=True,exist_ok=True)
            (other/relative).write_bytes((self.class_dir/relative).read_bytes())
        self.classpath["classpath"]=[dict(path=str(other),sha256=tree_hash(other))]
        self.write_inputs();self.rejected();self.assertFalse(self.run.exists())

    def test_unc_alias_is_rejected_without_any_filesystem_probe(self):
        with mock.patch.object(self.wrapper.os.path,"lexists",return_value=False) as probe:
            with self.assertRaises(ValueError): self.wrapper._safe_path(r"\\unowned.invalid\share\source.db")
            probe.assert_not_called()

    @unittest.skipUnless(os.name=="nt", "Windows path alias contract")
    def test_windows_alternate_stream_and_trailing_dot_aliases_refuse(self):
        for suffix in ("::$DATA", ".", " "):
            self.plan["sourceDatabase"]=str(self.source)+suffix;self.write_inputs()
            with self.subTest(suffix=suffix): self.rejected();self.assertFalse(self.run.exists())

    def test_ordinary_jar_classpath_protocol_is_supported(self):
        jar=self.root/"owned.jar"
        with zipfile.ZipFile(jar,"w") as output:
            output.writestr(COMMAND,(self.class_dir/COMMAND).read_bytes())
            output.writestr(MAINTENANCE,(self.class_dir/MAINTENANCE).read_bytes())
        self.classpath["classpath"]=[dict(path=str(jar),sha256=file_hash(jar))]
        self.write_inputs(); self.invoke()

    def test_jar_manifest_class_path_cannot_add_an_unsealed_dependency(self):
        hidden=self.root/"hidden.jar"
        with zipfile.ZipFile(hidden,"w") as output:
            output.writestr("hidden/Dependency.class",b"owned-hidden-dependency")
        manifests=[
            b"Manifest-Version: 1.0\r\nClass-Path: hidden.jar\r\n\r\n",
            b"Manifest-Version: 1.0\r\ncLaSs-PaTh: \r\n hidden.jar\r\n\r\n",
            b"Manifest-Version: 1.0\r\nClass-Path: hid\r\n den.jar\r\n\r\n",
        ]
        for index,manifest in enumerate(manifests):
            self.run=self.root/("implicit-classpath-"+str(index))
            allowed=self.root/("allowed-"+str(index)+".jar")
            with zipfile.ZipFile(allowed,"w") as output:
                output.writestr("META-INF/MANIFEST.MF",manifest)
                output.writestr(COMMAND,(self.class_dir/COMMAND).read_bytes())
                output.writestr(MAINTENANCE,(self.class_dir/MAINTENANCE).read_bytes())
            self.classpath["classpath"]=[dict(path=str(allowed),sha256=file_hash(allowed))]
            self.write_inputs()
            with self.subTest(index=index):
                self.rejected();self.assertFalse(self.run.exists())
        self.assertEqual(self.calls,[])

    def test_versioned_command_or_maintenance_class_cannot_replace_approved_base_bytes(self):
        for index,target in enumerate((COMMAND,MAINTENANCE)):
            self.run=self.root/("versioned-target-"+str(index))
            allowed=self.root/("versioned-target-"+str(index)+".jar")
            with zipfile.ZipFile(allowed,"w") as output:
                output.writestr("META-INF/MANIFEST.MF",b"Manifest-Version: 1.0\r\nMulti-Release: true\r\n\r\n")
                output.writestr(COMMAND,(self.class_dir/COMMAND).read_bytes())
                output.writestr(MAINTENANCE,(self.class_dir/MAINTENANCE).read_bytes())
                output.writestr("META-INF/versions/17/"+target,b"owned-unapproved-versioned-target")
            self.classpath["classpath"]=[dict(path=str(allowed),sha256=file_hash(allowed))]
            self.write_inputs()
            with self.subTest(target=target):
                self.rejected();self.assertFalse(self.run.exists())
        self.assertEqual(self.calls,[])

    def test_normal_multi_release_dependency_without_target_override_is_allowed(self):
        dependency=self.root/"normal-multi-release.jar"
        with zipfile.ZipFile(dependency,"w") as output:
            output.writestr("META-INF/MANIFEST.MF",b"Manifest-Version: 1.0\r\nMulti-Release: true\r\n\r\n")
            output.writestr("normal/Dependency.class",b"owned-base-dependency")
            output.writestr("META-INF/versions/17/normal/Dependency.class",b"owned-versioned-dependency")
        self.classpath["classpath"].append(dict(path=str(dependency),sha256=file_hash(dependency)))
        self.write_inputs();self.invoke()

    def test_empty_folded_manifest_class_path_adds_no_dependency(self):
        dependency=self.root/"empty-class-path.jar"
        with zipfile.ZipFile(dependency,"w") as output:
            output.writestr("META-INF/MANIFEST.MF",b"Manifest-Version: 1.0\r\ncLaSs-PaTh: \r\n \r\n\r\n")
            output.writestr("normal/Dependency.class",b"owned-dependency")
        self.classpath["classpath"].append(dict(path=str(dependency),sha256=file_hash(dependency)))
        self.write_inputs();self.invoke()

    def test_jar_index_cannot_add_hidden_dependency_without_manifest_class_path(self):
        hidden=self.root/"index-hidden.jar"
        with zipfile.ZipFile(hidden,"w") as output:
            output.writestr("hidden/Dependency.class",b"owned-index-hidden-dependency")
        for index,member in enumerate(("META-INF/INDEX.LIST","meta-inf/index.list")):
            self.run=self.root/("jar-index-"+str(index))
            allowed=self.root/("index-allowed-"+str(index)+".jar")
            with zipfile.ZipFile(allowed,"w") as output:
                output.writestr("META-INF/MANIFEST.MF",b"Manifest-Version: 1.0\r\n\r\n")
                output.writestr(COMMAND,(self.class_dir/COMMAND).read_bytes())
                output.writestr(MAINTENANCE,(self.class_dir/MAINTENANCE).read_bytes())
                output.writestr(member,b"JarIndex-Version: 1.0\n\nindex-hidden.jar\nhidden\n\n")
            self.classpath["classpath"]=[dict(path=str(allowed),sha256=file_hash(allowed))]
            self.write_inputs()
            with self.subTest(member=member):
                self.rejected();self.assertFalse(self.run.exists())
        self.assertEqual(self.calls,[])

    def test_java_environment_is_a_clean_copy_and_parent_environment_is_unchanged(self):
        synthetic={"JaVa_ToOl_OpTiOnS":"-javaagent:Z:/A02_FAKE_AGENT_DO_NOT_LOAD.jar",
                   "JDK_JAVA_OPTIONS":"--patch-module=java.base=Z:/A02_FAKE_PATCH_DO_NOT_LOAD",
                   "_JAVA_OPTIONS":"-Xbootclasspath/a:Z:/A02_FAKE_BOOT_DO_NOT_LOAD",
                   "CLASSPATH":"Z:/A02_FAKE_CLASSPATH_DO_NOT_LOAD",
                   "A02_PRESERVED_ENV_SENTINEL":"owned-sentinel"}
        observed={}
        def observe(command,**kwargs):
            env=kwargs.get("env")
            observed["explicitCopy"]=type(env) is dict and env is not os.environ
            observed["clean"]=type(env) is dict and not any(key.upper() in {
                "JAVA_TOOL_OPTIONS","JDK_JAVA_OPTIONS","_JAVA_OPTIONS","CLASSPATH"} for key in env)
            observed["sentinelPreserved"]=type(env) is dict and env.get("A02_PRESERVED_ENV_SENTINEL")=="owned-sentinel"
            return self.child(command,**kwargs)
        with mock.patch.dict(os.environ,synthetic,clear=True):
            self.invoke(observe)
            self.assertTrue(all(os.environ.get(key)==value for key,value in synthetic.items()))
        self.assertTrue(observed["explicitCopy"] and observed["clean"] and observed["sentinelPreserved"])

    def test_fake_child_zero_with_unchanged_database_is_uncertain(self):
        def no_change(command, **kwargs):
            old=self.child(command, **kwargs)
            with closing(sqlite3.connect(self.run/"work/root-outbox.db")) as db, db:
                db.execute("UPDATE session_event_outbox SET status='DEAD',next_attempt_at=200,lease_until=30,last_error='UNSUPPORTED_SCHEMA'")
            return old
        self.rejected(no_change, uncertain=True)
        self.assertFalse((self.run/"receipt.json").exists())

    def test_child_receipt_tampering_is_uncertain(self):
        def wrong_receipt(command, **kwargs):
            result=self.child(command, **kwargs)
            p=self.run/"child-receipt.json"; body=json.loads(p.read_bytes());body["receipt"]["oldAttempt"]=0
            p.write_bytes(encoded(body));return result
        self.rejected(wrong_receipt, uncertain=True)
        self.assertFalse((self.run/"receipt.json").exists())

    def test_sequence_side_effects_are_detected(self):
        def changed(command, **kwargs):
            result=self.child(command, **kwargs)
            with closing(sqlite3.connect(self.run/"work/root-outbox.db")) as db, db:
                db.execute("UPDATE session_event_sequence SET last_sequence=999")
            return result
        self.rejected(changed, uncertain=True)

    def test_all_classpath_artifacts_are_rechecked_after_child(self):
        def changed(command, **kwargs):
            result=self.child(command, **kwargs); (self.class_dir/"extra.txt").write_bytes(b"changed");return result
        self.rejected(changed, uncertain=True)

    def test_commit_then_final_receipt_conflict_is_uncertain_and_never_overwritten(self):
        def conflict(command, **kwargs):
            result=self.child(command, **kwargs); (self.run/"receipt.json").write_bytes(b"preserve-me");return result
        self.rejected(conflict, uncertain=True)
        self.assertEqual((self.run/"receipt.json").read_bytes(), b"preserve-me")
        with closing(sqlite3.connect(self.run/"work/root-outbox.db")) as work:
            self.assertEqual(work.execute("SELECT status FROM session_event_outbox").fetchone()[0], "PENDING")
        self.rejected()
        self.assertEqual(len(self.calls), 1)

    def test_preintent_failure_never_leaks_payload_or_invokes_child(self):
        with mock.patch.object(self.wrapper,"seal",side_effect=ValueError("sensitive-payload-marker")):
            failure=self.rejected()
        self.assertNotIn("sensitive-payload-marker", "".join(traceback.format_exception(failure)))
        self.assertEqual(self.calls, [])

    def test_cli_does_not_normalize_away_dot_alias_before_validation(self):
        args=["--plan",str(self.plan_path.parent)+"/./"+self.plan_path.name,
              "--plan-sha256",file_hash(self.plan_path),"--classpath-manifest",str(self.cp_path),
              "--classpath-manifest-sha256",file_hash(self.cp_path),"--run-directory",str(self.run)]
        with mock.patch.object(self.wrapper.subprocess,"run",side_effect=self.child), redirect_stdout(io.StringIO()), redirect_stderr(io.StringIO()):
            result=self.wrapper.main(args)
        self.assertEqual(result,1)
        self.assertEqual(self.calls,[])
        self.assertFalse(self.run.exists())

    def test_postseal_cannot_change_a_bound_classpath_artifact_before_success(self):
        original=self.wrapper.seal
        def mutate(source,destination):
            result=original(source,destination)
            if destination.name == "post": (self.class_dir/"late-change.txt").write_bytes(b"changed")
            return result
        with mock.patch.object(self.wrapper,"seal",side_effect=mutate):
            self.rejected(uncertain=True)
        self.assertFalse((self.run/"receipt.json").exists())

    def test_child_exit_one_or_two_cannot_become_success(self):
        for exit_code in (1,2):
            self.run=self.root/("exit-"+str(exit_code))
            def failed(command, **kwargs):
                self.calls.append(command)
                return subprocess.CompletedProcess(command,exit_code,stdout=b"sensitive-payload-marker",stderr=b"raw-sql")
            self.rejected(failed,uncertain=True)
            self.assertFalse((self.run/"receipt.json").exists())

    def test_postseal_failure_after_commit_is_uncertain_and_keeps_pending_copy(self):
        original=self.wrapper.seal
        def fail_post(source,destination):
            if destination.name=="post": raise OSError("sensitive-payload-marker")
            return original(source,destination)
        with mock.patch.object(self.wrapper,"seal",side_effect=fail_post):
            failure=self.rejected(uncertain=True)
        self.assertNotIn("sensitive-payload-marker", "".join(traceback.format_exception(failure)))
        self.assertFalse((self.run/"receipt.json").exists())
        with closing(sqlite3.connect(self.run/"work/root-outbox.db")) as db:
            self.assertEqual(db.execute("SELECT status FROM session_event_outbox").fetchone()[0],"PENDING")

    def test_intent_file_conflict_is_a_prechild_refusal(self):
        original=self.wrapper._create_file
        def fail_intent(path,data):
            if path.name=="intent.json":
                path.write_bytes(b"preexisting-intent")
            return original(path,data)
        with mock.patch.object(self.wrapper,"_create_file",side_effect=fail_intent):
            self.rejected()
        self.assertEqual((self.run/"intent.json").read_bytes(),b"preexisting-intent")
        self.assertEqual(self.calls,[])

    def test_intent_fsync_failure_is_a_prechild_refusal(self):
        original=self.wrapper.os.fsync
        count=0
        def fsync(fd):
            nonlocal count
            count+=1
            if count==3: raise OSError("sensitive-payload-marker")
            return original(fd)
        with mock.patch.object(self.wrapper.os,"fsync",side_effect=fsync):
            failure=self.rejected()
        self.assertNotIn("sensitive-payload-marker", "".join(traceback.format_exception(failure)))
        self.assertEqual(self.calls,[])
        self.assertFalse((self.run/"receipt.json").exists())

    def test_final_receipt_fsync_failure_after_commit_is_uncertain(self):
        original=self.wrapper.os.fsync
        count=0
        def fsync(fd):
            nonlocal count
            count+=1
            if count==4: raise OSError("sensitive-payload-marker")
            return original(fd)
        with mock.patch.object(self.wrapper.os,"fsync",side_effect=fsync):
            failure=self.rejected(uncertain=True)
        self.assertNotIn("sensitive-payload-marker", "".join(traceback.format_exception(failure)))
        self.assertEqual(len(self.calls),1)
        with closing(sqlite3.connect(self.run/"work/root-outbox.db")) as db:
            self.assertEqual(db.execute("SELECT status FROM session_event_outbox").fetchone()[0],"PENDING")

    def test_preexisting_child_receipt_is_not_overwritten_or_invoked(self):
        original=self.wrapper.seal
        def reserve(source,destination):
            result=original(source,destination)
            if destination.name=="work": (self.run/"child-receipt.json").write_bytes(b"preserve-child")
            return result
        with mock.patch.object(self.wrapper,"seal",side_effect=reserve): self.rejected()
        self.assertEqual((self.run/"child-receipt.json").read_bytes(),b"preserve-child")
        self.assertEqual(self.calls,[])

    def test_schema_and_immutable_target_columns_cannot_change(self):
        for mode in ("index","attempt","extra-row"):
            self.run=self.root/("side-effect-"+mode)
            def changed(command, **kwargs):
                result=self.child(command,**kwargs)
                with closing(sqlite3.connect(self.run/"work/root-outbox.db")) as db, db:
                    if mode=="index": db.execute("CREATE INDEX unwanted_index ON session_event_outbox(attempt)")
                    elif mode=="attempt": db.execute("UPDATE session_event_outbox SET attempt=0")
                    else: db.execute("INSERT INTO session_event_sequence VALUES('unapproved-row',99)")
                return result
            self.rejected(changed,uncertain=True)
            self.assertFalse((self.run/"receipt.json").exists())

    def test_before_seal_mutation_is_uncertain(self):
        def changed(command,**kwargs):
            result=self.child(command,**kwargs)
            with closing(sqlite3.connect(self.run/"before/root-outbox.db")) as db, db:
                db.execute("UPDATE session_event_outbox SET attempt=999")
            return result
        self.rejected(changed,uncertain=True)

    def test_ancestor_symlink_is_refused(self):
        alias=self.root/"parent-link"
        os.symlink(self.root,alias,target_is_directory=True)
        self.plan["sourceDatabase"]=str(alias/"source.db");self.write_inputs()
        self.rejected();self.assertFalse(self.run.exists())

    def test_extra_persistent_table_is_refused_before_copy_and_child(self):
        self.db.execute("CREATE TABLE unapproved_table(value TEXT)");self.db.commit()
        self.rejected();self.assertFalse(self.run.exists());self.assertEqual(self.calls,[])

    def test_classpath_exact_schema_unknown_artifact_and_shadowed_class_refuse(self):
        initial=json.loads(json.dumps(self.classpath))
        for mode in ("extra-key","missing-hash","duplicate-entry","shadow-class","unknown-file"):
            self.classpath=json.loads(json.dumps(initial))
            if mode=="extra-key": self.classpath["extra"]=True
            elif mode=="missing-hash": self.classpath["classpath"][0].pop("sha256")
            elif mode=="duplicate-entry": self.classpath["classpath"].append(dict(self.classpath["classpath"][0]))
            elif mode=="shadow-class":
                other=self.root/"shadow"; (other/COMMAND).parent.mkdir(parents=True,exist_ok=True)
                (other/COMMAND).write_bytes((self.class_dir/COMMAND).read_bytes())
                self.classpath["classpath"].append(dict(path=str(other),sha256=tree_hash(other)))
            else:
                other=self.root/"unknown.txt";other.write_bytes(b"unknown")
                self.classpath["classpath"]=[dict(path=str(other),sha256=file_hash(other))]
            self.write_inputs()
            with self.subTest(mode=mode): self.rejected();self.assertFalse(self.run.exists())

    def test_same_run_concurrent_creation_has_only_one_component_winner(self):
        def attempt():
            try:
                return self.wrapper.requeue_copy(plan_file=self.plan_path,plan_sha256=file_hash(self.plan_path),
                    classpath_manifest=self.cp_path,classpath_manifest_sha256=file_hash(self.cp_path),run_directory=self.run)
            except self.wrapper.WrapperFailure as failure:
                return str(failure)
        with mock.patch.object(self.wrapper.subprocess,"run",side_effect=self.child), ThreadPoolExecutor(max_workers=2) as pool:
            results=list(pool.map(lambda _:attempt(),range(2)))
        self.assertEqual(sum(isinstance(result,dict) for result in results),1)
        self.assertEqual(results.count("OUTBOX_COPY_REQUEUE_REJECTED"),1)
        self.assertEqual(len(self.calls),1)

    def test_cli_missing_input_refuses_with_only_stable_code(self):
        result=subprocess.run([sys.executable,"-B",str(SCRIPT),"--plan",str(self.root/"missing")],
                              capture_output=True,text=True,encoding="utf-8")
        self.assertNotEqual(result.returncode,0)
        self.assertEqual(result.stdout, "")
        self.assertEqual(result.stderr.strip(), "OUTBOX_COPY_REQUEUE_REJECTED")


if __name__ == "__main__":
    unittest.main()
