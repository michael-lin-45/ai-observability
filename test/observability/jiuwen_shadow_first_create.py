"""R37-C01: real coordinator + Redis I/O barriers; unchanged historical RED/current GREEN.

Uses owned random-port Redis and child JVMs only. Does not install artifacts or operate a
native window. Historical source is read from git, never patched or checked out in place.
"""
import argparse
import hashlib
import json
import os
from pathlib import Path
import subprocess
import uuid
import xml.etree.ElementTree as ET

from jiuwen_money_http import OwnedRedis

LEGACY_REVISION = '133690856a580bc27d3bd2a1c6f5a6e0fb7eeb13'
COORDINATOR_SOURCE = 'service/agent-service-app/src/main/java/com/openjiuwen/service/app/orchestrator/RemoteInvocationBatchCoordinator.java'
MAIN_CLASS = 'com.openjiuwen.service.app.orchestrator.FirstCreateProductionProcess'
PACKAGE = 'com/openjiuwen/service/app/orchestrator/'


class Rejected(AssertionError):
    pass


def require(value, code):
    if not value:
        raise Rejected(code)


def sha(path):
    return hashlib.sha256(Path(path).read_bytes()).hexdigest()


def dependency_snapshot(paths):
    """Re-enumerate the complete declared inputs, including directory entry sets."""
    result = {}
    for value in paths:
        root = Path(value).resolve()
        require(root.exists(), 'DEPENDENCY_MISSING')
        nodes = [root, *root.rglob('*')] if root.is_dir() else [root]
        for node in nodes:
            require(not node.is_symlink() and not (hasattr(node, 'is_junction') and node.is_junction()),
                    'LINKED_DEPENDENCY_TREE_UNSUPPORTED')
            if node.is_file(): result[str(node)] = sha(node)
            elif node.is_dir(): result[str(node)] = 'directory'
            else: raise Rejected('DEPENDENCY_NODE_UNSUPPORTED')
    return result


def normalize_classpath(raw, base):
    entries = []
    for part in raw.split(os.pathsep):
        if not part: continue  # Never introduce an implicit child working directory.
        path = Path(part)
        path = (Path(base) / path).resolve() if not path.is_absolute() else path.resolve()
        require(path.exists(), 'CLASSPATH_ENTRY_MISSING')
        if path not in entries: entries.append(path)
    require(bool(entries), 'CLASSPATH_EMPTY')
    return entries


def strict_json(raw):
    def pairs(values):
        result = {}
        for key, value in values:
            require(key not in result, 'DUPLICATE_JSON_KEY')
            result[key] = value
        return result
    try:
        return json.loads(raw, object_pairs_hook=pairs)
    except (ValueError, TypeError) as error:
        raise Rejected('INVALID_JSON') from error


def task_identity(raw, spec, writer):
    require(type(raw) is str and bool(raw), 'RAW_TASK_MISSING')
    envelope = strict_json(raw)
    require(type(envelope) is dict and set(envelope) == {'task'}, 'TASK_ENVELOPE')
    value = envelope['task']
    require(type(value) is dict and type(value.get('status')) is dict
            and type(value.get('metadata')) is dict, 'TASK_SHAPE')
    run = spec['run']
    require(value.get('id') == 'shadow:bank:parent-' + run, 'SHADOW_ID')
    require(value.get('contextId') == 'sid-' + run, 'CONTEXT_ID')
    require(value.get('status', {}).get('state') == 'TASK_STATE_INPUT_REQUIRED', 'SHADOW_STATUS')
    batch = value.get('metadata', {}).get('_remote_batch', {})
    require(type(batch) is dict, 'BATCH_SHAPE')
    require(batch.get('batchId') == 'batch-' + writer + '-' + run, 'BATCH_ID')
    require(batch.get('parentTaskId') == 'parent-' + run, 'PARENT_ID')
    require(batch.get('state') == 'WAITING_INPUT' and batch.get('resume') is True, 'BATCH_STATE')
    request = batch.get('request')
    require(type(request) is dict and request.get('conversationId') == 'sid-' + run
            and request.get('messages') == [{'role': 'user', 'content': 'request-' + writer}], 'REQUEST_IDENTITY')
    require(batch.get('inputBoundary') == {'version': '1', 'producer': 'r37-owned',
            'session_id': 'sid-' + run, 'turn_id': 'turn-' + writer + '-' + run}, 'INPUT_IDENTITY')
    members = batch.get('members')
    require(type(members) is list and len(members) == 1, 'MEMBER_COUNT')
    member = members[0]
    require(type(member) is dict, 'MEMBER_SHAPE')
    require(member.get('toolCallId') == 'call-' + writer and member.get('toolName') == 'a2a_delegate'
            and member.get('agentName') == 'leaf-' + writer and member.get('inputPrompt') == 'prompt-' + writer,
            'MEMBER_IDENTITY')
    return value


def oracle(report, spec, actual_exit):
    require(type(report) is dict and type(spec) is dict, 'REPORT_SHAPE')
    require(set(spec) == {'phase', 'preferred', 'run', 'pid', 'coordinatorSource', 'storeSource'}, 'SPEC_FIELDS')
    require(type(actual_exit) is int, 'EXIT_TYPE')
    require(spec['phase'] in ('legacy', 'current') and spec['preferred'] in ('A', 'B'), 'SPEC_SHAPE')
    require(type(report.get('schemaVersion')) is int and report['schemaVersion'] == 1, 'SCHEMA')
    require(report.get('run') == spec['run'] and report.get('preferred') == spec['preferred'], 'RUN_IDENTITY')
    require(type(report.get('pid')) is int and report['pid'] == spec['pid'], 'JVM_PID')
    for name in ('coordinatorSource', 'storeSource'):
        require(type(report.get(name)) is str and Path(report[name]).resolve() == Path(spec[name]).resolve(),
                'CODE_SOURCE_' + name)
    require(report.get('independentPools') is True, 'POOLS_NOT_INDEPENDENT')
    require(type(report.get('remoteCalls')) is int and report['remoteCalls'] == 0, 'UNEXPECTED_REMOTE_CALL')
    require(report.get('firstReadsRendezvoused') is True and report.get('createsRendezvoused') is True,
            'BARRIER_NOT_REACHED')
    legacy = spec['phase'] == 'legacy'
    preferred = spec['preferred']
    other = 'B' if preferred == 'A' else 'A'
    winner = other if legacy else preferred
    observations = report.get('observations', {})
    anchors = report.get('anchors', {})
    outcomes = report.get('outcomes', {})
    require(all(type(value) is dict for value in (observations, anchors, outcomes)), 'WRITER_SHAPE')
    require(set(observations) == set(anchors) == set(outcomes) == {'A', 'B'}, 'WRITER_SET')
    for writer in ('A', 'B'):
        seen = observations[writer]
        require(type(seen) is dict, 'OBSERVATION_SHAPE')
        reads = seen.get('nullReadsBeforeCreate')
        require(type(reads) is list and len(reads) == 2 and all(v is True for v in reads), 'READS_NOT_BOTH_ABSENT')
        require(type(seen.get('saveCalls')) is int and seen['saveCalls'] == (1 if legacy else 0), 'SAVE_BYPASS')
        require(type(seen.get('casNewCalls')) is int and seen['casNewCalls'] == (0 if legacy else 1), 'CAS_NEW_PATH')
        require(seen.get('casResult') is (None if legacy else writer == preferred), 'CAS_RESULT')
        task_identity(seen.get('attemptedRaw'), spec, writer)
        expected = {'kind': 'OK'} if legacy or writer == preferred else {
            'kind': 'FENCED', 'type': 'java.lang.IllegalStateException', 'code': 'REMOTE_BATCH_SHADOW_FENCED'}
        require(outcomes[writer] == expected, 'OUTCOME_NOT_EXACT')
        if legacy or writer == preferred:
            require(anchors[writer] == seen['attemptedRaw'], 'ADMITTED_ANCHOR_CHANGED')
        else:
            require(anchors[writer] is None, 'LOSER_ADOPTED_BASELINE')
    require(report.get('storedRaw') == observations[winner]['attemptedRaw'], 'WINNER_RAW_CHANGED')
    task_identity(report['storedRaw'], spec, winner)
    require(report.get('singleWinner') is (not legacy), 'SINGLE_WINNER_FLAG')
    require(report.get('verdict') == ('FIRST_CREATE_SINGLE_WINNER_VIOLATED' if legacy else 'SINGLE_WINNER'),
            'VERDICT')
    require(actual_exit == (3 if legacy else 0), 'WRONG_PROCESS_EXIT')
    return {'verdict': 'EXPECTED_HISTORICAL_RED' if legacy else 'PRODUCTION_FIRST_CREATE_PASS', 'winner': winner}


def run_process(command, log, cwd=None):
    process = None
    primary = None
    cleanup_errors = []
    timed_out = False
    with log.open('wb') as stream:
        try:
            process = subprocess.Popen(command, cwd=cwd, stdout=stream, stderr=subprocess.STDOUT)
            try: process.wait(timeout=100)
            except subprocess.TimeoutExpired: timed_out = True
        except BaseException as failure:
            primary = failure
        finally:
            if process is not None:
                try:
                    if process.poll() is None:
                        process.terminate()
                        process.wait(timeout=10)
                except BaseException as failure:
                    cleanup_errors.append(type(failure).__name__)
                    try:
                        if process.poll() is None: process.kill()
                        process.wait(timeout=10)
                    except BaseException as secondary:
                        cleanup_errors.append(type(secondary).__name__)
            actual = {'pid': process.pid if process is not None else None,
                      'actual_exit': process.poll() if process is not None else None,
                      'timedOut': timed_out, 'primaryError': type(primary).__name__ if primary else None,
                      'cleanupErrors': cleanup_errors}
            actual['exitConfirmed'] = type(actual['actual_exit']) is int
            log.with_suffix('.exit.json').write_text(json.dumps(actual, indent=2), encoding='utf-8')
    if primary is not None: raise primary
    require(actual['exitConfirmed'], 'PROCESS_EXIT_UNCONFIRMED')
    require(not timed_out, 'PROCESS_TIMEOUT')
    require(not cleanup_errors, 'PROCESS_CLEANUP_FAILED')
    return actual


def argfile(path, words):
    def quote(word):
        word = str(word).replace('\\', '/')
        require('"' not in word and '\n' not in word and '\r' not in word, 'ARGFILE_UNSAFE_VALUE')
        return '"' + word + '"'
    path.write_text('\n'.join(quote(word) for word in words) + '\n', encoding='utf-8')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('module', 'runtime-source', 'java', 'redis', 'evidence'):
        parser.add_argument('--' + name, type=Path, required=True)
    args = parser.parse_args()
    for name in ('module', 'runtime_source', 'java', 'redis', 'evidence'):
        setattr(args, name, getattr(args, name).resolve())
    out = args.evidence
    out.mkdir(parents=True, exist_ok=False)
    summary = {'complete': False, 'scope': 'R37-C01 production boundary only; C02/C03/C04 not signed', 'cases': {}}
    save = lambda: (out / 'summary.json').write_text(json.dumps(summary, indent=2), encoding='utf-8')
    save()
    try:
        xml = ET.parse(args.module / 'target/surefire-reports/TEST-com.bankdemo.jiuwen.result.BankConfirmationRecoveryProcessTest.xml').getroot()
        props = {p.get('name'): p.get('value') for p in xml.find('properties')}
        cp = props.get('surefire.test.class.path') or props.get('java.class.path')
        require(bool(cp), 'CLASSPATH_MISSING')
        entries = normalize_classpath(cp, args.module)
        summary['classpathEmptyEntriesRemoved'] = sum(not value for value in cp.split(os.pathsep))
        summary['classpath'] = [str(path) for path in entries]
        cp = os.pathsep.join(str(path) for path in entries)
        require(all(p.exists() for p in entries), 'CLASSPATH_ENTRY_MISSING')
        import zipfile
        jars = []
        for path in entries:
            if path.suffix == '.jar':
                with zipfile.ZipFile(path) as archive:
                    if PACKAGE + 'RemoteInvocationBatchCoordinator.class' in archive.namelist(): jars.append(path)
        require(len(jars) == 1, 'PRODUCTION_APP_JAR_NOT_UNIQUE')
        app = jars[0].resolve()
        summary['productionApp'] = {'path': str(app), 'sha256': sha(app)}
        old_source = subprocess.check_output(['git', '-C', str(args.runtime_source), 'show', LEGACY_REVISION + ':' + COORDINATOR_SOURCE])
        old_dir = out / 'legacy-source'; old_dir.mkdir()
        old_file = old_dir / 'RemoteInvocationBatchCoordinator.java'; old_file.write_bytes(old_source)
        require(b'synchronized (this)' in old_source, 'HISTORICAL_LOCK_MISSING')
        summary['legacy'] = {'revision': LEGACY_REVISION, 'sourceSha256': sha(old_file)}
        harness = args.module / 'src/test/java/com/openjiuwen/service/app/orchestrator/FirstCreateProductionProcess.java'
        sources = [Path(__file__).resolve(), Path(__file__).with_name('jiuwen_money_http.py').resolve(),
                   Path(__file__).with_name('jiuwen_shadow_first_create_test.py').resolve(),
                   Path(__file__).with_name('jiuwen_confirmation_joint_recovery.py').resolve(), harness,
                   args.runtime_source / COORDINATOR_SOURCE, old_file]
        fingerprint = lambda: dependency_snapshot(sources + entries)
        summary['before'] = fingerprint(); save()
        compiled = {}
        parameters = {}
        for name, source in [('harness', harness), ('legacy', old_file),
                             ('current-proof', args.runtime_source / COORDINATOR_SOURCE)]:
            classes = out / (name + '-classes'); classes.mkdir()
            params = out / (name + '-javac.args')
            argfile(params, ['-parameters', '-g', '-encoding', 'UTF-8', '--release', '17',
                             '-cp', cp, '-d', classes, source])
            parameters[str(params)] = sha(params)
            actual = run_process([str(args.java.with_name('javac.exe')), '@' + str(params)], out / (name + '-javac.log'))
            require(sha(params) == parameters[str(params)], 'COMPILER_PARAMETERS_DRIFT')
            require(actual['actual_exit'] == 0, 'FRESH_' + name.upper() + '_COMPILE_FAILED')
            compiled[name] = classes
        # Bind the current production JAR to the checked source, not just two independent hashes.
        proof = {}
        with zipfile.ZipFile(app) as archive:
            for path in compiled['current-proof'].rglob('*.class'):
                entry = path.relative_to(compiled['current-proof']).as_posix()
                original = archive.read(entry)
                require(original == path.read_bytes(), 'CURRENT_COORDINATOR_SOURCE_ARTIFACT_MISMATCH')
                proof[entry] = hashlib.sha256(original).hexdigest()
        require(bool(proof), 'CURRENT_COORDINATOR_PROOF_EMPTY')
        summary['currentSourceArtifactProof'] = proof
        # The historical coordinator is the only application override. Record all fresh class bytes.
        summary['freshClasses'] = {str(p): sha(p) for directory in compiled.values() for p in directory.rglob('*.class')}
        summary['freshOutputs'] = dependency_snapshot(compiled.values())
        for phase, preferred in [('legacy', 'A'), ('current', 'A'), ('current', 'B')]:
            name = phase + '-' + preferred; case = out / name; case.mkdir(); run = uuid.uuid4().hex
            server = None
            try:
                server = OwnedRedis(case, args.redis)
                loaded_source = compiled['legacy'] if phase == 'legacy' else app
                spec = {'phase': phase, 'preferred': preferred, 'run': run,
                        'coordinatorSource': str(loaded_source), 'storeSource': str(app)}
                paths = ([str(compiled['legacy'])] if phase == 'legacy' else []) + [str(compiled['harness']), cp]
                params = case / 'java.args'
                argfile(params, ['-cp', os.pathsep.join(paths), MAIN_CLASS, str(server.port), preferred, run,
                                 case / 'observed.json', loaded_source, app])
                parameters[str(params)] = sha(params)
                actual = run_process([str(args.java), '@' + str(params)], case / 'jvm.log', args.module)
                require(sha(params) == parameters[str(params)], 'JVM_PARAMETERS_DRIFT')
                spec['pid'] = actual['pid']; (case / 'spec.json').write_text(json.dumps(spec, indent=2), encoding='utf-8')
                report = strict_json((case / 'observed.json').read_text(encoding='utf-8'))
                verdict = oracle(report, spec, actual['actual_exit'])
                (case / 'verdict.json').write_text(json.dumps(verdict, indent=2), encoding='utf-8')
                summary['cases'][name] = {**verdict, 'actual': actual, 'reportSha256': sha(case / 'observed.json')}
                print(name + ' ' + verdict['verdict'], flush=True)
            finally:
                if server is not None: server.close(case)
        summary['after'] = fingerprint()
        require(summary['before'] == summary['after'], 'SOURCE_OR_DEPENDENCY_DRIFT')
        require(summary['freshOutputs'] == dependency_snapshot(compiled.values()),
                'COMPILED_CLASS_DRIFT')
        require(parameters == {path: sha(path) for path in parameters}, 'GENERATED_PARAMETERS_DRIFT')
        summary['parameterFiles'] = parameters
        summary['complete'] = True
    finally:
        save()


if __name__ == '__main__':
    main()
