"""Reproducible A02-W1 real Python CLI -> real Java integration on owned fixtures only.

Required arguments: --java (trusted executable), --classpath-json (ordered path
array), --output-directory (new directory). There is deliberately no database
argument. The internal child harness transparently observes real Popen processes;
it never supplies a simulated Java return value or a production fake flag.
"""
import argparse
from contextlib import closing
import hashlib
import importlib.util
import json
import os
from pathlib import Path
import runpy
import sqlite3
import stat
import subprocess
import sys
import zipfile

ROOT = Path(__file__).resolve().parents[2]
WRAPPER = ROOT / "scripts/observability/requeue-jiuwen-outbox-copy.py"
BACKUP = ROOT / "scripts/observability/backup-jiuwen-outbox.py"
SELF = Path(__file__).resolve()
CHILD_CONFIG_ENV = "R37_STRICT_REQUEUE_JAVA_CHILD_CONFIG"
CANARY = b"A02_W1_SYNTHETIC_BODY_CANARY"
SENTINEL_KEY = "R37_A02_DRIVER_PRESERVED_SENTINEL"
SENTINEL_VALUE = "owned-sentinel"
DANGEROUS_ENV = {"JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS", "_JAVA_OPTIONS", "CLASSPATH"}
TABLES = ("session_event_outbox", "session_event_sequence")
CLASS_ROOT = "com/openjiuwen/service/adapters/agentcore/ext/middleware/otel/session/"
COMMAND_CLASS = CLASS_ROOT.replace("/", ".") + "SessionOutboxRequeueCommand"
CLASS_FILES = {"commandClassSha256": CLASS_ROOT + "SessionOutboxRequeueCommand.class",
               "maintenanceClassSha256": CLASS_ROOT + "SessionOutboxMaintenance.class"}
ENTRY_FIELDS = ("producer", "sessionId", "turnId", "sequence", "eventId", "payloadSha256", "expectedStatus",
                "expectedReason", "oldAttempt", "oldCreatedAt", "oldNextAttemptAt", "oldLeaseUntil", "nowMs")
INTENT_FIELDS = {"version", "entry", "sourceDatabase", "beforeManifestSha256", "workManifestSha256",
                 "workDatabaseSha256", "commandClassSha256", "maintenanceClassSha256"}
FINAL_FIELDS = {"version", "status", "workerAck", "planSha256", "intentSha256", "beforeManifestSha256",
                "workManifestSha256", "postManifestSha256", "childReceiptSha256", "commandClassSha256",
                "maintenanceClassSha256", "classpathManifestSha256", "childExit"}


class DriverFailure(RuntimeError):
    pass


def require(condition, code):
    if not condition:
        raise DriverFailure(code)


def encoded(value):
    return json.dumps(value, ensure_ascii=False, sort_keys=True, separators=(",", ":"), allow_nan=False).encode("utf-8")


def sha(data):
    return hashlib.sha256(data).hexdigest()


def file_sha(path):
    result = hashlib.sha256()
    with path.open("rb") as stream:
        for block in iter(lambda: stream.read(1024*1024), b""):
            result.update(block)
    return result.hexdigest()


def write_new(path, data):
    with path.open("xb") as stream:
        stream.write(data); stream.flush(); os.fsync(stream.fileno())
    require(path.read_bytes() == data, "DRIVER_CREATE_READBACK_FAILED")


def write_json(path, value):
    write_new(path, encoded(value))


def safe_existing(path, directory=False):
    require(not os.fspath(path).startswith(("\\\\","//")),"DRIVER_REMOTE_PATH_REFUSED")
    path = Path(path).absolute()
    for component in list(reversed(path.parents)) + [path]:
        info = component.lstat()
        require(not stat.S_ISLNK(info.st_mode) and not (getattr(info, "st_file_attributes", 0) & 0x400), "DRIVER_LINK_REFUSED")
        if stat.S_ISREG(info.st_mode): require(info.st_nlink == 1, "DRIVER_HARDLINK_REFUSED")
        else: require(stat.S_ISDIR(info.st_mode), "DRIVER_FILE_KIND_REFUSED")
    require(path == path.resolve(strict=True), "DRIVER_PATH_ALIAS_REFUSED")
    require(path.is_dir() if directory else path.is_file(), "DRIVER_EXISTING_PATH_REQUIRED")
    return path


def tree_files(directory):
    result = {}
    def visit(parent):
        with os.scandir(parent) as stream:
            children = sorted(stream, key=lambda item: item.name)
        for item in children:
            path = Path(item.path)
            safe_existing(path, directory=path.is_dir())
            if path.is_dir(): visit(path)
            else: result[path.relative_to(directory).as_posix()] = file_sha(path)
    visit(directory)
    return result


def build_classpath(paths):
    artifacts, found, seen = [], {key: [] for key in CLASS_FILES}, []
    for raw in paths:
        require(type(raw) is str and Path(raw).is_absolute(), "DRIVER_ABSOLUTE_CLASSPATH_REQUIRED")
        path = Path(raw)
        path = safe_existing(path, directory=path.is_dir())
        require(not any(path.samefile(other) for other in seen), "DRIVER_DUPLICATE_CLASSPATH")
        seen.append(path)
        if path.is_dir():
            files = tree_files(path); digest = sha(encoded(files))
            for key, relative in CLASS_FILES.items():
                if relative in files: found[key].append(files[relative])
        else:
            require(path.suffix.lower() == ".jar", "DRIVER_UNKNOWN_ARTIFACT")
            digest = file_sha(path)
            with zipfile.ZipFile(path) as archive:
                names = archive.namelist()
                for key, relative in CLASS_FILES.items():
                    require(names.count(relative) <= 1, "DRIVER_DUPLICATE_TARGET_ENTRY")
                    if relative in names: found[key].append(sha(archive.read(relative)))
        artifacts.append(dict(path=str(path), sha256=digest))
    for values in found.values(): require(len(values) == 1, "DRIVER_UNIQUE_TARGET_CLASS_REQUIRED")
    return dict(version="outbox-requeue-classpath/v1", classpath=artifacts,
                **{key: values[0] for key, values in found.items()})


def snapshot(database):
    with closing(sqlite3.connect(database.as_uri()+"?mode=ro", uri=True, timeout=0)) as db:
        db.execute("BEGIN")
        require(db.execute("PRAGMA quick_check").fetchall() == [("ok",)], "DRIVER_DATABASE_INTEGRITY")
        require(tuple(row[0] for row in db.execute("SELECT name FROM sqlite_master WHERE type='table' ORDER BY name")) == TABLES,
                "DRIVER_EXACT_TWO_TABLES")
        result = dict(schema=db.execute("SELECT type,name,tbl_name,rootpage,sql FROM sqlite_master ORDER BY type,name").fetchall())
        for table in TABLES:
            cursor = db.execute('SELECT * FROM "'+table+'"')
            columns = [column[0] for column in cursor.description]
            result[table] = sorted([dict(zip(columns, row)) for row in cursor.fetchall()], key=encoded)
        db.rollback()
    return result


def safe_snapshot(value):
    return {"schemaSha256": sha(encoded(value["schema"])),
            "tables": {table: dict(rows=len(value[table]), rowsSha256=sha(encoded(value[table]))) for table in TABLES}}


def physical_source(database):
    return {suffix or "main": dict(sha256=file_sha(Path(str(database)+suffix)),
                                    bytes=Path(str(database)+suffix).stat().st_size)
            for suffix in ("", "-wal") if Path(str(database)+suffix).is_file()}


def expected_after(before, entry):
    result = {"schema": before["schema"], "session_event_sequence": before["session_event_sequence"],
              "session_event_outbox": [dict(row) for row in before["session_event_outbox"]]}
    targets = [row for row in result["session_event_outbox"] if row["event_id"] == entry["eventId"]]
    require(len(targets) == 1, "DRIVER_ONE_TARGET_REQUIRED")
    targets[0].update(status="PENDING", next_attempt_at=entry["nowMs"], lease_until=0, last_error=None)
    result["session_event_outbox"].sort(key=encoded)
    return result


def load_backup():
    spec = importlib.util.spec_from_file_location("strict_java_driver_fixed_backup", BACKUP)
    module = importlib.util.module_from_spec(spec); spec.loader.exec_module(module)
    return module


def fixture(output, backup):
    directory = output/"fixture"; directory.mkdir()
    source = directory/"root-outbox.db"
    db = sqlite3.connect(source)
    db.execute("PRAGMA journal_mode=WAL"); db.execute("PRAGMA wal_autocheckpoint=0")
    db.execute("CREATE TABLE session_event_outbox(event_id TEXT PRIMARY KEY,session_id TEXT NOT NULL,sequence_no INTEGER NOT NULL,"
               "event_json TEXT NOT NULL,status TEXT NOT NULL,attempt INTEGER NOT NULL,created_at INTEGER NOT NULL,"
               "next_attempt_at INTEGER NOT NULL,lease_until INTEGER NOT NULL,last_error TEXT,UNIQUE(session_id,sequence_no))")
    db.execute("CREATE TABLE session_event_sequence(session_id TEXT PRIMARY KEY,last_sequence INTEGER NOT NULL)")
    bodies = []
    for number in (1,2,3):
        bodies.append(encoded(dict(producer="owned-driver-producer", session_id="owned-driver-session", turn_id="owned-turn-"+str(number),
                                   event_id="owned-event-"+str(number), sequence=number,
                                   synthetic_body=CANARY.decode("ascii"))).decode("utf-8"))
    for number in (1,2):
        db.execute("INSERT INTO session_event_outbox VALUES(?,?,?,?,?,?,?,?,?,?)",
                   ("owned-event-"+str(number),"owned-driver-session",number,bodies[number-1],"DEAD",number+2,
                    100+number,200+number,30+number,"UNSUPPORTED_SCHEMA"))
    db.execute("INSERT INTO session_event_sequence VALUES('owned-driver-session',2)"); db.commit()
    with closing(sqlite3.connect(source.as_uri()+"?mode=ro",uri=True)) as reader:
        reader.execute("BEGIN"); tables = backup.table_evidence(reader); reader.rollback()
    entry = dict(producer="owned-driver-producer",sessionId="owned-driver-session",turnId="owned-turn-1",sequence=1,
                 eventId="owned-event-1",payloadSha256=sha(bodies[0].encode("utf-8")),expectedStatus="DEAD",
                 expectedReason="UNSUPPORTED_SCHEMA",oldAttempt=3,oldCreatedAt=101,oldNextAttemptAt=201,oldLeaseUntil=31,nowMs=9000)
    plan = dict(version="outbox-copy-requeue-plan/v1",entry=entry,sourceDatabase=str(source),sourceTablesSha256=sha(encoded(tables)))
    db.execute("INSERT INTO session_event_outbox VALUES(?,?,?,?,?,?,?,?,?,?)",
               ("owned-event-3","owned-driver-session",3,bodies[2],"DEAD",5,103,203,33,"UNSUPPORTED_SCHEMA"))
    db.execute("UPDATE session_event_sequence SET last_sequence=3")
    require(db.execute("SELECT COUNT(*) FROM session_event_outbox").fetchone()[0] == 3, "DRIVER_UNCOMMITTED_THIRD_ROW_MISSING")
    committed = snapshot(source)
    require(len(committed["session_event_outbox"]) == 2 and committed["session_event_sequence"][0]["last_sequence"] == 2,
            "DRIVER_UNCOMMITTED_DATA_VISIBLE")
    require(Path(str(source)+"-wal").is_file() and Path(str(source)+"-wal").stat().st_size > 0, "DRIVER_COMMITTED_WAL_REQUIRED")
    return db, source, plan, committed


def write_observed_log(path, data):
    data = data or b""
    if isinstance(data,str): data = data.encode("utf-8")
    write_new(path,data.replace(CANARY,b"[SYNTHETIC_BODY_REDACTED]"))
    return dict(sha256=sha(data),bodyCanaryObserved=CANARY in data)


def wrapper_child(config_path):
    """Only this test process installs the transparent observer; production code stays untouched."""
    config = json.loads(Path(config_path).read_text(encoding="utf-8"))
    case = Path(config["caseDirectory"])
    require(file_sha(WRAPPER) == config["wrapperSha256"], "DRIVER_WRAPPER_SOURCE_CHANGED")
    original_popen = subprocess.Popen
    class ObservedPopen(original_popen):
        def __init__(self,args,*positional,**kwargs):
            require(isinstance(args,(list,tuple)) and len(args)==6 and args[0]==config["java"]
                    and args[-3]==COMMAND_CLASS and args[-2]==config["runDirectory"], "DRIVER_UNEXPECTED_SUBPROCESS")
            if config["reserveChildReceipt"]:
                write_new(Path(config["runDirectory"])/"child-receipt.json",b"TEST_CREATE_NEW_CONFLICT")
            self._driver_recorded=False; self._driver_timed_out=False
            environment=kwargs.get("env")
            self._driver_environment=dict(explicitCopy=type(environment) is dict,
                injectionKeysPresent=sorted(key.upper() for key in (environment if environment is not None else os.environ)
                                           if key.upper() in DANGEROUS_ENV),
                sentinelPreserved=environment is not None and environment.get(SENTINEL_KEY)==SENTINEL_VALUE)
            super().__init__(args,*positional,**kwargs)
            write_json(case/"java-start.json",dict(pid=self.pid,command=list(args),
                       publicKwargNames=sorted(key for key in kwargs if key!="env"),environmentChecks=self._driver_environment))
        def communicate(self,*args,**kwargs):
            try:
                stdout,stderr=super().communicate(*args,**kwargs)
            except subprocess.TimeoutExpired:
                self._driver_timed_out=True;raise
            if not self._driver_recorded and self.returncode is not None:
                self._driver_recorded=True
                output=write_observed_log(case/"java.stdout.log",stdout)
                error=write_observed_log(case/"java.stderr.log",stderr)
                write_json(case/"java-exit.json",dict(pid=self.pid,actualExit=self.returncode,timedOut=self._driver_timed_out,
                           stdout=output,stderr=error,environmentChecks=self._driver_environment))
            return stdout,stderr
    subprocess.Popen=ObservedPopen
    old_argv=sys.argv
    sys.argv=[str(WRAPPER),*config["wrapperArguments"]]
    code=1
    try:
        runpy.run_path(str(WRAPPER),run_name="__main__")
        code=0
    except SystemExit as exit_signal:
        code=exit_signal.code if type(exit_signal.code) is int else 1
    finally:
        subprocess.Popen=original_popen;sys.argv=old_argv
        write_json(case/"python-cli-exit.json",dict(pid=os.getpid(),actualExit=code,wrapperSha256=file_sha(WRAPPER)))
    return code


def launch(case,run,plan_file,cp_file,java,conflict=False):
    case.mkdir()
    arguments=["--java",str(java),"--plan",str(plan_file),"--plan-sha256",file_sha(plan_file),
               "--classpath-manifest",str(cp_file),"--classpath-manifest-sha256",file_sha(cp_file),"--run-directory",str(run)]
    config=dict(caseDirectory=str(case),runDirectory=str(run),java=str(java),reserveChildReceipt=conflict,
                wrapperSha256=file_sha(WRAPPER),wrapperArguments=arguments)
    config_path=case/"launch.json";write_json(config_path,config)
    environment=dict(os.environ)
    environment[CHILD_CONFIG_ENV]=str(config_path)
    # Known nonexistent synthetic inputs must be removed by production, not by this harness.
    missing=case/"must-not-exist-agent.jar"
    require(not missing.exists(),"DRIVER_FAKE_AGENT_MUST_NOT_EXIST")
    environment.update(JAVA_TOOL_OPTIONS="-javaagent:"+str(missing),JDK_JAVA_OPTIONS="--patch-module=java.base="+str(missing),
                       _JAVA_OPTIONS="-Xbootclasspath/a:"+str(missing),CLASSPATH=str(missing))
    environment[SENTINEL_KEY]=SENTINEL_VALUE
    child=subprocess.Popen([sys.executable,"-B",str(SELF)],env=environment,stdout=subprocess.PIPE,stderr=subprocess.PIPE)
    try:
        stdout,stderr=child.communicate(timeout=90)
    except subprocess.TimeoutExpired:
        child.kill();stdout,stderr=child.communicate();write_observed_log(case/"python.stdout.log",stdout)
        write_observed_log(case/"python.stderr.log",stderr)
        write_json(case/"python-process.json",dict(pythonPid=child.pid,actualPythonExit=child.returncode,timedOut=True))
        raise DriverFailure("DRIVER_PYTHON_CLI_TIMEOUT") from None
    out=write_observed_log(case/"python.stdout.log",stdout);err=write_observed_log(case/"python.stderr.log",stderr)
    result=dict(pythonPid=child.pid,actualPythonExit=child.returncode,stdout=out,stderr=err,runDirectory=str(run),
                wrapperArgumentsSha256=sha(encoded(arguments)))
    write_json(case/"python-process.json",result)
    audit=case/"python-cli-exit.json"
    require(audit.is_file(),"DRIVER_PYTHON_MAIN_AUDIT_MISSING")
    internal=json.loads(audit.read_bytes())
    require(internal["pid"]==child.pid and internal["actualExit"]==child.returncode,"DRIVER_PYTHON_EXIT_MISMATCH")
    if (case/"java-start.json").is_file():
        require((case/"java-exit.json").is_file(),"DRIVER_JAVA_EXIT_AUDIT_MISSING")
        result["java"]=json.loads((case/"java-exit.json").read_bytes())
    require(not out["bodyCanaryObserved"] and not err["bodyCanaryObserved"],"DRIVER_BODY_LEAK_IN_PYTHON_OUTPUT")
    if "java" in result:
        observed=result["java"]
        require(not observed["stdout"]["bodyCanaryObserved"] and not observed["stderr"]["bodyCanaryObserved"],"DRIVER_BODY_LEAK_IN_JAVA_OUTPUT")
        checks=observed["environmentChecks"]
        require(checks["explicitCopy"] and not checks["injectionKeysPresent"] and checks["sentinelPreserved"],"DRIVER_JAVA_ENVIRONMENT_NOT_CLEAN")
    write_json(case/"observed-exits.json",result)
    return result


def verify_success(run,plan,cp,plan_file,cp_file,source_before):
    entry=plan["entry"];before=run/"before/root-outbox.db";work=run/"work/root-outbox.db";post=run/"post/root-outbox.db"
    require(snapshot(before)==source_before,"DRIVER_BEFORE_CHANGED")
    expected=expected_after(source_before,entry)
    require(snapshot(work)==expected and snapshot(post)==expected,"DRIVER_FULL_DATABASE_DIFFERENCE")
    require((run/"plan.json").read_bytes()==plan_file.read_bytes() and (run/"classpath-manifest.json").read_bytes()==cp_file.read_bytes(),
            "DRIVER_APPROVAL_BYTES_CHANGED")
    intent=json.loads((run/"intent.json").read_bytes());child=json.loads((run/"child-receipt.json").read_bytes())
    final=json.loads((run/"receipt.json").read_bytes())
    require(set(intent)==INTENT_FIELDS and intent["version"]=="outbox-copy-requeue-intent/v1"
            and intent["sourceDatabase"]==plan["sourceDatabase"] and set(intent["entry"])==set(ENTRY_FIELDS)
            and all(type(intent["entry"][key]) is type(entry[key]) and intent["entry"][key]==entry[key] for key in ENTRY_FIELDS),"DRIVER_INTENT_SCHEMA")
    require(set(child)=={"version","intentSha256","receipt","commandClassSha256","maintenanceClassSha256"},"DRIVER_CHILD_SCHEMA")
    require(child["version"]=="outbox-copy-requeue-child/v1" and child["receipt"]["entry"]==entry,"DRIVER_CHILD_ENTRY")
    require(set(final)==FINAL_FIELDS and final["version"]=="outbox-copy-requeue-receipt/v1" and final["status"]=="COPY_REQUEUED"
            and final["workerAck"]=="NOT_RUN" and type(final["childExit"]) is int and final["childExit"]==0,"DRIVER_FINAL_SCHEMA")
    bindings={"planSha256":file_sha(plan_file),"classpathManifestSha256":file_sha(cp_file),"intentSha256":file_sha(run/"intent.json"),
              "childReceiptSha256":file_sha(run/"child-receipt.json"),"beforeManifestSha256":file_sha(run/"before/backup-manifest.json"),
              "workManifestSha256":file_sha(run/"work/backup-manifest.json"),"postManifestSha256":file_sha(run/"post/backup-manifest.json")}
    for key,value in bindings.items(): require(final[key]==value,"DRIVER_FINAL_BINDING_MISMATCH")
    require(child["intentSha256"]==bindings["intentSha256"],"DRIVER_CHILD_INTENT_BINDING")
    require(intent["beforeManifestSha256"]==bindings["beforeManifestSha256"]
            and intent["workManifestSha256"]==bindings["workManifestSha256"],"DRIVER_INTENT_MANIFEST_BINDING")
    typed=dict(entry=entry,oldAttempt=entry["oldAttempt"],oldError=entry["expectedReason"],oldCreatedAt=entry["oldCreatedAt"],
               oldNextAttemptAt=entry["oldNextAttemptAt"],oldLeaseUntil=entry["oldLeaseUntil"],newStatus="PENDING",
               newNextAttemptAt=entry["nowMs"],newLeaseUntil=0)
    require(set(child["receipt"])==set(typed) and child["receipt"]==typed,"DRIVER_TYPED_RECEIPT_MISMATCH")
    for key,value in typed.items():
        if type(value) is int: require(type(child["receipt"][key]) is int,"DRIVER_TYPED_RECEIPT_NUMBER_TYPE")
    for key in CLASS_FILES: require(intent[key]==cp[key] and child[key]==cp[key] and final[key]==cp[key],"DRIVER_CLASS_BINDING")
    manifests={}
    for name in ("before","work","post"):
        manifest=json.loads((run/name/"backup-manifest.json").read_bytes())
        manifests[name]=manifest
        require(set(manifest)=={"version","tables","database_sha256"} and manifest["version"]==2
                and set(manifest["tables"])==set(TABLES),"DRIVER_SEAL_SCHEMA")
        if name!="work": require(manifest["database_sha256"]==file_sha(run/name/"root-outbox.db"),"DRIVER_SEAL_DATABASE_BINDING")
    require(manifests["before"]["tables"]==manifests["work"]["tables"]
            and sha(encoded(manifests["before"]["tables"]))==plan["sourceTablesSha256"]
            and intent["workDatabaseSha256"]==manifests["work"]["database_sha256"],"DRIVER_SOURCE_TABLE_SEAL_BINDING")
    return dict(status="COPY_REQUEUED",workerAck="NOT_RUN",expectedRows=2,targetFourColumnDeltaVerified=True,
                before=safe_snapshot(source_before),after=safe_snapshot(expected),bindings=bindings)


def main(argv=None):
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--java",required=True,type=Path)
    parser.add_argument("--classpath-json",required=True,type=Path)
    parser.add_argument("--output-directory",required=True,type=Path)
    args=parser.parse_args(argv)
    output=args.output_directory.absolute()
    require(not os.path.lexists(output),"DRIVER_OUTPUT_MUST_BE_NEW")
    safe_existing(output.parent,directory=True);output.mkdir(parents=False,exist_ok=False)
    summary=dict(version="outbox-real-java-driver/v1",driverPid=os.getpid(),cases=[],workerAck="NOT_RUN",failures=[])
    writer=None;source=None;committed=None;source_image=None;paths=None;code_before=None;artifact_before=None
    try:
        java=safe_existing(args.java);cp_input=safe_existing(args.classpath_json)
        paths=json.loads(cp_input.read_text(encoding="utf-8"))
        require(type(paths) is list and paths,"DRIVER_ORDERED_CLASSPATH_ARRAY_REQUIRED")
        sources=[SELF,WRAPPER,BACKUP,java,cp_input]
        code_before={str(path):file_sha(path) for path in sources};summary["sourceBefore"]=code_before
        artifact_before=build_classpath(paths);summary["artifactsBefore"]=artifact_before
        cp_file=output/"reviewed-classpath-manifest.json";write_json(cp_file,artifact_before)
        backup=load_backup();writer,source,plan,committed=fixture(output,backup)
        source_image=physical_source(source)
        summary["fixtureBefore"]=dict(physical=source_image,committed=safe_snapshot(committed),writerRows=3,writerSequence=3)
        plan_file=output/"reviewed-plan.json";write_json(plan_file,plan)
        cases=output/"cases";cases.mkdir()
        positive_run=cases/"positive-run"
        positive=launch(cases/"positive",positive_run,plan_file,cp_file,java)
        summary["cases"].append(dict(name="positive",**positive))
        require(positive["actualPythonExit"]==0 and positive.get("java",{}).get("actualExit")==0,"DRIVER_POSITIVE_EXIT")
        summary["positiveVerification"]=verify_success(positive_run,plan,artifact_before,plan_file,cp_file,committed)
        positive_files=tree_files(positive_run)
        repeated=launch(cases/"existing-run",positive_run,plan_file,cp_file,java)
        summary["cases"].append(dict(name="existing-run",**repeated))
        require(repeated["actualPythonExit"]==1 and "java" not in repeated and tree_files(positive_run)==positive_files,"DRIVER_EXISTING_RUN_NOT_REFUSED")
        for field in ENTRY_FIELDS:
            directory=cases/("wrong-entry-"+field);directory.mkdir()
            bad=json.loads(json.dumps(plan));old=bad["entry"][field]
            bad["entry"][field]=(-1 if field=="nowMs" else old+1) if type(old) is int else ("0"*64 if field=="payloadSha256" else old+"_WRONG")
            bad_plan=directory/"plan.json";write_json(bad_plan,bad)
            observed=launch(directory/"observation",directory/"run",bad_plan,cp_file,java)
            summary["cases"].append(dict(name="wrong-entry-"+field,**observed))
            require(observed["actualPythonExit"]==1 and "java" not in observed,"DRIVER_WRONG_ENTRY_REACHED_JAVA")
        for field in CLASS_FILES:
            directory=cases/("wrong-class-"+field);directory.mkdir()
            bad=json.loads(json.dumps(artifact_before));bad[field]="0"*64
            bad_cp=directory/"classpath.json";write_json(bad_cp,bad)
            observed=launch(directory/"observation",directory/"run",plan_file,bad_cp,java)
            summary["cases"].append(dict(name="wrong-class-"+field,**observed))
            require(observed["actualPythonExit"]==1 and "java" not in observed,"DRIVER_WRONG_CLASS_REACHED_JAVA")
        directory=cases/"wrong-owned-extra-jar";directory.mkdir()
        extra=directory/"owned-extra.jar"
        with zipfile.ZipFile(extra,"x") as archive: archive.writestr("fixture/Unrelated.class",b"owned-extra-not-executed")
        bad=json.loads(json.dumps(artifact_before));bad["classpath"].append(dict(path=str(extra),sha256="0"*64))
        bad_cp=directory/"classpath.json";write_json(bad_cp,bad)
        observed=launch(directory/"observation",directory/"run",plan_file,bad_cp,java)
        summary["cases"].append(dict(name="wrong-owned-extra-jar",**observed))
        require(observed["actualPythonExit"]==1 and "java" not in observed,"DRIVER_BAD_ARTIFACT_REACHED_JAVA")
        conflict_run=cases/"committed-conflict-run"
        observed=launch(cases/"committed-conflict",conflict_run,plan_file,cp_file,java,conflict=True)
        summary["cases"].append(dict(name="committed-conflict",**observed))
        require(observed["actualPythonExit"]==2 and observed.get("java",{}).get("actualExit")==2,"DRIVER_EXPECTED_REAL_COMMIT_UNCERTAIN")
        require((conflict_run/"child-receipt.json").read_bytes()==b"TEST_CREATE_NEW_CONFLICT" and not (conflict_run/"receipt.json").exists(),
                "DRIVER_CONFLICT_RECEIPT_WAS_REPLACED")
        require(snapshot(conflict_run/"before/root-outbox.db")==committed and snapshot(conflict_run/"work/root-outbox.db")==expected_after(committed,plan["entry"]),
                "DRIVER_CONFLICT_DID_NOT_KEEP_COMMITTED_COPY")
        summary["conflictVerification"]=dict(operationStatus="UNCERTAIN",workCommitted=True,finalReceiptAbsent=True,automaticRetry=False,workerAck="NOT_RUN")
    except Exception as failure:
        summary["failures"].append(str(failure) if isinstance(failure,DriverFailure) else "DRIVER_UNEXPECTED_FAILURE")
    finally:
        if writer is not None:
            try:
                after=snapshot(source);image=physical_source(source)
                summary["fixtureAfterOperations"]=dict(physical=image,committed=safe_snapshot(after))
                summary["fixtureStableDuringOperations"]=after==committed and image==source_image
                if not summary["fixtureStableDuringOperations"]: summary["failures"].append("DRIVER_SOURCE_CHANGED_DURING_OPERATIONS")
                backup.seal(source,output/"final-source-seal")
            except Exception:
                summary["failures"].append("DRIVER_SOURCE_FINAL_AUDIT_FAILED")
            finally:
                try:
                    writer.rollback()
                except Exception:
                    summary["failures"].append("DRIVER_FIXTURE_ROLLBACK_FAILED")
                finally:
                    writer.close()
            try:
                closed=snapshot(source)
                summary["fixtureAfterWriterClose"]=dict(physical=physical_source(source),committed=safe_snapshot(closed),uncommittedThirdRowRolledBack=True)
                if closed!=committed: summary["failures"].append("DRIVER_SOURCE_LOGICAL_CLOSE_DRIFT")
            except Exception:
                summary["failures"].append("DRIVER_SOURCE_CLOSE_AUDIT_FAILED")
        if code_before is not None:
            try:
                summary["sourceAfter"]={path:file_sha(Path(path)) for path in code_before}
                summary["sourceStable"]=summary["sourceAfter"]==code_before
                if not summary["sourceStable"]: summary["failures"].append("DRIVER_EXECUTED_SOURCE_CHANGED")
                summary["artifactsAfter"]=build_classpath(paths)
                summary["artifactsStable"]=summary["artifactsAfter"]==artifact_before
                if not summary["artifactsStable"]: summary["failures"].append("DRIVER_REAL_ARTIFACTS_CHANGED")
            except Exception:
                summary["failures"].append("DRIVER_ARTIFACT_FINAL_AUDIT_FAILED")
    for path in output.rglob("*"):
        if path.is_file() and path.suffix in (".json",".log",".txt") and CANARY in path.read_bytes():
            summary["failures"].append("DRIVER_BODY_CANARY_IN_AUDIT_ARTIFACT")
    summary["pythonProcesses"]={str(path.parent.relative_to(output)):json.loads(path.read_bytes()) for path in output.rglob("python-process.json")}
    summary["javaProcesses"]={str(path.parent.relative_to(output)):json.loads(path.read_bytes()) for path in output.rglob("java-exit.json")}
    summary["gateExit"]=0 if not summary["failures"] else 1
    summary["status"]="PASS" if summary["gateExit"]==0 else "FAIL"
    write_json(output/"summary.json",summary)
    print("STRICT_REQUEUE_JAVA_DRIVER_"+summary["status"])
    return summary["gateExit"]


if __name__=="__main__":
    try:
        internal=os.environ.get(CHILD_CONFIG_ENV)
        result=wrapper_child(internal) if internal else main()
    except Exception:
        print("STRICT_REQUEUE_JAVA_DRIVER_REFUSED",file=sys.stderr)
        result=1
    raise SystemExit(result)
