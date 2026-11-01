"""Run the actual frozen SDK/Redis component; preserve a nonzero failed durability verdict."""
import argparse
import hashlib
import json
from pathlib import Path
import psutil
import shutil
import socket
import subprocess
import sys
import time
import zipfile

def sha(path):
    with Path(path).open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()

def save(path, value):
    with path.open('x', encoding='utf-8') as stream:
        json.dump(value, stream, indent=2)

def run(args):
    out = args.evidence.resolve()
    out.mkdir(parents=True, exist_ok=False)
    assert sha(args.release / 'sut-manifest-experiment.json') == args.manifest_sha256, 'MANIFEST_DRIFT'
    assert sha(args.release / 'role-lock.json') == args.role_lock_sha256, 'ROLE_LOCK_DRIFT'
    manifest = json.loads((args.release / 'sut-manifest-experiment.json').read_text(encoding='utf-8'))
    lock = json.loads((args.release / 'role-lock.json').read_text(encoding='utf-8'))
    artifact = manifest['modules']['bank-transfer-agent-runtime']
    assert sha(artifact['path']) == artifact['sha256'], 'SOURCE_JAR_DRIFT'
    binary = lock['frozen_artifacts']['redis/redis-server.exe']
    assert sha(binary['path']) == binary['sha256'], 'REDIS_BINARY_DRIFT'
    source = Path(__file__).with_name('fixtures') / 'SdkTerminalPersistenceProbe.java'
    before = {str(p.resolve()): sha(p) for p in [Path(__file__), source]}
    save(out / 'source-before.json', before)
    for name in ['lib', 'classes', 'temp', 'redis', 'source']:
        (out / name).mkdir()
    for path in [Path(__file__),source]:
        shutil.copy2(path,out/'source'/path.name)
    with zipfile.ZipFile(artifact['path']) as jar:
        for name in jar.namelist():
            if name.startswith('BOOT-INF/lib/') and name.endswith('.jar'):
                (out / 'lib' / Path(name).name).write_bytes(jar.read(name))
    dependencies = ';'.join(p.as_posix() for p in sorted((out / 'lib').glob('*.jar')))
    classpath = dependencies
    compiled_class = None
    if args.runtime_build_proof is not None:
        assert args.runtime_build_proof_sha256 and sha(args.runtime_build_proof) == args.runtime_build_proof_sha256, 'RUNTIME_PROOF_DRIFT'
        proof = json.loads(args.runtime_build_proof.read_text(encoding='utf-8'))
        assert proof['actualExit'] == 0 and proof['sourceStable'], 'RUNTIME_BUILD_NOT_QUALIFIED'
        compiled_class = Path(proof['compiledRoot'])/'com/openjiuwen/service/app/controller/a2a/WriteThrottlingTaskStore.class'
        assert sha(compiled_class) == proof['compiledClassSha256'], 'RUNTIME_CLASS_DRIFT'
        classpath = Path(proof['compiledRoot']).as_posix()+';'+dependencies
    javac_args = ['-encoding', 'UTF-8', '-cp', '"' + classpath + '"', '-d',
                  '"' + (out / 'classes').as_posix() + '"', '"' + source.resolve().as_posix() + '"']
    (out / 'javac.args').write_text('\n'.join(javac_args), encoding='utf-8')
    start = time.time()
    with (out / 'compile.log').open('xb') as log:
        compile_result = subprocess.run([str(args.java_home / 'bin/javac.exe'), '@' + str(out / 'javac.args')],
                                        stdout=log, stderr=subprocess.STDOUT)
    save(out / 'compile-exit.json', {'actualExit': compile_result.returncode, 'elapsedSeconds': time.time()-start})
    if compile_result.returncode:
        return compile_result.returncode
    (out / 'logback.xml').write_text('<configuration><root level="OFF"/></configuration>', encoding='utf-8')
    with socket.socket() as free:
        free.bind(('127.0.0.1', 0))
        port = free.getsockname()[1]
    command = [binary['path'], '--bind', '127.0.0.1', '--port', str(port), '--dir', str(out / 'redis'),
               '--appendonly', 'yes', '--appendfsync', 'always', '--loglevel', 'warning']
    with (out / 'redis.log').open('xb') as log:
        redis = subprocess.Popen(command, stdout=log, stderr=subprocess.STDOUT,
                                 creationflags=subprocess.CREATE_NO_WINDOW)
    birth = psutil.Process(redis.pid).create_time()
    save(out / 'redis-owner.json', {'pid':redis.pid,'created':birth,'artifact':binary['path'],
                                  'artifactSha256':binary['sha256'],'port':port})
    exit_code = None
    try:
        deadline = time.monotonic()+10
        while True:
            assert redis.poll() is None, 'OWNED_REDIS_EXITED'
            try:
                with socket.create_connection(('127.0.0.1', port), timeout=.2):
                    break
            except OSError:
                if time.monotonic() > deadline:
                    raise TimeoutError('OWNED_REDIS_NOT_READY')
                time.sleep(.1)
        java_args = ['-Dfile.encoding=UTF-8', '-Djava.io.tmpdir='+(out/'temp').as_posix(),
                     '-Dlogback.configurationFile='+(out/'logback.xml').as_posix(), '-cp',
                     '"'+(out/'classes').as_posix()+';'+classpath+'"', 'SdkTerminalPersistenceProbe', str(port),
                     args.mode, '"'+(out/'result.json').as_posix()+'"']
        (out / 'java.args').write_text('\n'.join(java_args), encoding='utf-8')
        command = [str(args.java_home / 'bin/java.exe'), '@'+str(out/'java.args')]
        start = time.time()
        with (out / 'probe.log').open('xb') as log:
            result = subprocess.run(command, stdout=log, stderr=subprocess.STDOUT, timeout=30)
        exit_code = result.returncode
        save(out/'actual-exit.json', {'actualExit': exit_code, 'elapsedSeconds': time.time()-start, 'command': command})
        if compiled_class is not None:
            loaded = json.loads((out/'result.json').read_text(encoding='utf-8'))
            assert loaded['loadedStoreClassSha256'] == proof['compiledClassSha256'] == sha(compiled_class), 'LOADED_CLASS_MISMATCH'
    finally:
        if redis.poll() is None:
            assert abs(psutil.Process(redis.pid).create_time()-birth) < .001, 'REDIS_IDENTITY_CHANGED'
            with socket.create_connection(('127.0.0.1',port),timeout=2) as connection:
                connection.sendall(b'*2\r\n$8\r\nSHUTDOWN\r\n$6\r\nNOSAVE\r\n')
                try:
                    connection.recv(256)
                except ConnectionResetError:
                    # Windows Redis may reset the socket during an accepted SHUTDOWN.
                    # The held process must still exit below; a reset alone is no success.
                    pass
        redis_exit = redis.wait(timeout=10)
        after = {str(p.resolve()): sha(p) for p in [Path(__file__),source]}
        save(out/'source-and-process.json', {'sourceBefore':before,'sourceAfter':after,
             'sourceUnchanged':before==after,'sourceJarSha256':artifact['sha256'],
             'runtimeBuildProof':str(args.runtime_build_proof) if args.runtime_build_proof else None,
             'runtimeBuildProofSha256':args.runtime_build_proof_sha256,
             'redisArtifactSha256':binary['sha256'],'redisPid':redis.pid,'redisCreated':birth,
             'redisActualExit':redis_exit,'probeActualExit':exit_code})
    assert before == after, 'PROBE_SOURCE_DRIFT'
    print(json.dumps({'mode':args.mode,'actualExit':exit_code,'evidence':str(out)}))
    return exit_code

if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--release',type=Path,required=True)
    parser.add_argument('--manifest-sha256',required=True)
    parser.add_argument('--role-lock-sha256',required=True)
    parser.add_argument('--java-home',type=Path,required=True)
    parser.add_argument('--evidence',type=Path,required=True)
    parser.add_argument('--mode',choices=['healthy','reject-terminal'],required=True)
    parser.add_argument('--runtime-build-proof',type=Path)
    parser.add_argument('--runtime-build-proof-sha256')
    sys.exit(run(parser.parse_args()))
