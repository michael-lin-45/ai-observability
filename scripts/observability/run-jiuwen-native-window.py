"""Owned T11 window. Frozen launcher handles keys; commands/env remain in memory only.

Control uses create-only JSON files under data/control: id, action, roles. This
does not terminate unknown listeners, rebuild artifacts, or sign acceptance.
"""
import argparse
import datetime
import hashlib
import importlib.util
import json
import os
from pathlib import Path
import socket
import subprocess
import sys
import time

import psutil


def created(pid):
    return psutil.Process(pid).create_time()


def require_owned(owned, role):
    if role not in owned:
        raise RuntimeError('ROLE_NOT_OWNED')
    return owned[role]


def stop_owned(item, identity=created):
    child = item['process']
    if child.poll() is not None:
        return
    if identity(child.pid) != item['created']:
        raise RuntimeError('PROCESS_IDENTITY_CHANGED')
    child.terminate()
    child.wait(timeout=30)


def validate_control(data, owned):
    if not isinstance(data.get('id'), str) or not data['id'].isalnum():
        raise ValueError('CONTROL_ID_INVALID')
    roles = data.get('roles')
    if data.get('action') not in ('restart', 'stop', 'start'):
        raise ValueError('CONTROL_ACTION_INVALID')
    if not isinstance(roles, list) or not roles or any(not isinstance(r, str) for r in roles):
        raise ValueError('CONTROL_ROLES_INVALID')
    if len(set(roles)) != len(roles) or any(r not in owned for r in roles):
        raise ValueError('CONTROL_ROLES_INVALID')
    return roles


def digest(path):
    with Path(path).open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()


def listening(port):
    with socket.socket() as probe:
        probe.settimeout(.2)
        return probe.connect_ex(('127.0.0.1', port)) == 0


def registry_ready(log_text, offset, agents):
    """Only this root incarnation's discovered remotes count as dependency readiness."""
    fresh = log_text[offset:]
    return all("Discovered remote agent '" + agent + "'" in fresh for agent in agents)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--release', type=Path, required=True)
    parser.add_argument('--data', type=Path, required=True)
    parser.add_argument('--workspace', type=Path, required=True)
    parser.add_argument('--closure', type=Path, required=True)
    parser.add_argument('--vault', type=Path, required=True)
    parser.add_argument('--database', type=Path, required=True)
    parser.add_argument('--redis-port', type=int, default=16381)
    args = parser.parse_args()
    if not args.database.with_suffix('.mv.db').is_file():
        raise RuntimeError('OWNED_DATABASE_COPY_REQUIRED')
    args.data.mkdir(parents=True, exist_ok=True)
    control = args.data / 'control'
    control.mkdir(exist_ok=True)
    if (args.data / 'supervisor-state.json').exists():
        raise RuntimeError('SUPERVISOR_DATA_ALREADY_USED')
    lock = json.loads((args.release / 'role-lock.json').read_text(encoding='utf-8'))
    manifest = args.release / 'sut-manifest-experiment.json'
    for item in lock['frozen_artifacts'].values():
        if digest(item['path']) != item['sha256']:
            raise RuntimeError('SUPPORTING_ARTIFACT_DRIFT')
    for ui in lock['ui'].values():
        for path, sha in ui['files'].items():
            if digest(Path(ui['root']) / path) != sha:
                raise RuntimeError('UI_INPUT_DRIFT')
    ports = [18099, *range(18200, 18206), 18310, 18478, 9090, 4317, 4318, 8765, args.redis_port]
    if any(listening(port) for port in ports):
        raise RuntimeError('PORT_OCCUPIED_NO_PROCESS_STOPPED')
    frozen = lock['frozen_artifacts']
    launcher_path = frozen['launcher/start-jiuwen-consumer-native.py']['path']
    spec = importlib.util.spec_from_file_location('frozen_native_launcher', launcher_path)
    launcher = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(launcher)
    env = dict(os.environ)
    env['JAVA_HOME'] = 'C:/Program Files/Java/jdk-17'
    env['PATH'] = env['JAVA_HOME'] + '/bin;' + env['PATH']
    for key in ('JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'SPRING_PROFILES_ACTIVE', 'SERVER__PORT'):
        env.pop(key, None)
    env.update(OPENJIUWEN_SERVICE_MIDDLEWARE_CHECKPOINTER_TYPE='redis',
               OPENJIUWEN_SERVICE_MIDDLEWARE_REDIS_DEFAULT_HOST='127.0.0.1',
               OPENJIUWEN_SERVICE_MIDDLEWARE_REDIS_DEFAULT_PORT=str(args.redis_port))
    launcher_args = [launcher_path, '--manifest', str(manifest), '--data-dir', str(args.data / 'agents'),
                     '--closure-root', str(args.closure), '--vault-root', str(args.vault)]
    verification = subprocess.run([sys.executable, *launcher_args, '--verify-only'], env=env)
    if verification.returncode:
        raise RuntimeError('LAUNCHER_VERIFY_FAILED')
    owned = {}
    state = {'release': str(args.release), 'manifest_sha256': digest(manifest),
             'supervisor_pid': os.getpid(), 'supervisor_created': created(os.getpid()), 'processes': {}}

    def publish():
        for role, item in owned.items():
            state['processes'][role] = {
                'pid': item['process'].pid, 'created': item['created'],
                'alive': item['process'].poll() is None, 'artifact': item['artifact'],
                'artifact_sha256': item['sha256'], 'started_at': item['started_at']}
        temporary = args.data / 'state.next.json'
        temporary.write_text(json.dumps(state, indent=2), encoding='utf-8')
        temporary.replace(args.data / 'supervisor-state.json')

    def spawn(role, command, cwd, child_env, artifact):
        log = args.data / (role + '.log')
        with log.open('ab') as output:
            proc = subprocess.Popen(command, cwd=cwd, env=child_env, stdout=output,
                                    stderr=subprocess.STDOUT,
                                    creationflags=subprocess.CREATE_NO_WINDOW | subprocess.DETACHED_PROCESS)
        owned[role] = {'process': proc, 'created': created(proc.pid), 'command': command,
                       'cwd': cwd, 'env': child_env, 'artifact': str(artifact), 'sha256': digest(artifact),
                       'started_at': datetime.datetime.now(datetime.timezone.utc).isoformat()}
        publish()
        return proc

    real_subprocess = subprocess
    class CapturedLauncherProcesses:
        def __getattr__(self, key): return getattr(real_subprocess, key)
        def Popen(self, command, **kwargs):
            if '-jar' in command:
                artifact = command[command.index('-jar') + 1]
                role = next(r for r in launcher.ROLES if Path(artifact).name == 'bank-' + r + '-agent-runtime-0.1.2.jar')
            else:
                artifact, role = command[1], 'reranker'
            proc = real_subprocess.Popen(command, **kwargs)
            owned[role] = {'process': proc, 'created': created(proc.pid), 'command': command,
                           'cwd': kwargs['cwd'], 'env': kwargs['env'], 'artifact': str(artifact),
                           'sha256': digest(artifact),
                           'started_at': datetime.datetime.now(datetime.timezone.utc).isoformat()}
            publish()
            return proc
    launcher.subprocess = CapturedLauncherProcesses()
    java = env['JAVA_HOME'] + '/bin/java.exe'
    redis_dir = args.data / 'redis'
    redis_dir.mkdir()
    redis = 'C:/Program Files/Redis/redis-server.exe'
    ingest_value = (args.vault / 'observability/backend/data/obs-ingest-token.txt').read_text(encoding='utf-8-sig').strip()
    try:
        spawn('redis', [redis, '--bind', '127.0.0.1', '--port', str(args.redis_port),
                        '--dir', str(redis_dir), '--dbfilename', 'dump.rdb', '--appendonly', 'yes'], args.data, env, redis)
        back = dict(env)
        # Existing credentials stay in the copied DB. No bootstrap/reset values are supplied.
        back['OBS_INGEST_TOKEN'] = ingest_value
        back.update(OBS_INGEST_SYSTEMS='mobile-bank-jiuwen-java',
                    OBS_RETENTION_DAYS='0', OBS_DEMO_SEED_BUSINESS_EVENTS='false',
                    OBS_METRIC_QUERY_SOURCE='sql', OBS_PROMETHEUS_ENABLED='false',
                    SPRING_DATASOURCE_URL='jdbc:h2:file:' + args.database.as_posix() + ';MODE=MySQL;DATABASE_TO_LOWER=TRUE;AUTO_SERVER=TRUE')
        backend = frozen['backend']['path']
        spawn('backend', [java, '-Xmx512m', '-XX:ActiveProcessorCount=2', '-Dfile.encoding=UTF-8', '-jar', backend,
                          '--server.port=9090', '--server.address=127.0.0.1'], args.data, back, backend)
        col = dict(env)
        col['OBS_INGEST_TOKEN'] = ingest_value
        collector = frozen['collector/otelcol-contrib.exe']['path']
        spawn('collector', [collector, '--config', frozen['collector/config-demo.yaml']['path']], args.data, col, collector)
        saved_env, saved_argv = dict(os.environ), sys.argv
        try:
            os.environ.clear(); os.environ.update(env)
            sys.argv = launcher_args
            launcher.main()
        finally:
            sys.argv = saved_argv
            os.environ.clear(); os.environ.update(saved_env)
        gateway = frozen['gateway/gateway.py']['path']
        spawn('gateway', [sys.executable, gateway, '--upstream', 'http://127.0.0.1:18200/query', '--port', '18310',
                          '--system-key', 'mobile-bank-jiuwen-java', '--timeout', '210'], args.data, env, gateway)
        for role, port, key in [('mobile', 18478, 'mobile'), ('obsui', 8765, 'observability')]:
            root = Path(lock['ui'][key]['root'])
            vite = root / 'node_modules/vite/bin/vite.js'
            ui_env = dict(env)
            if role == 'mobile': ui_env.update(VITE_BACKEND_PORT='18310', VITE_API_PATH='/api/bank/chat', MSYS_NO_PATHCONV='1')
            spawn(role, ['node', str(vite), '--host', '127.0.0.1', '--port', str(port), '--strictPort'], root, ui_env, vite)
        deadline = time.monotonic() + 120
        while not all(listening(port) for port in ports):
            if any(item['process'].poll() is not None for item in owned.values()):
                raise RuntimeError('OWNED_CHILD_EXITED')
            if time.monotonic() > deadline: raise RuntimeError('WINDOW_READY_TIMEOUT')
            time.sleep(.5)
        publish()
        print('T11_OWNED_WINDOW_READY', flush=True)
        while True:
            for path in sorted(control.glob('*.request.json')):
                response = {'request_file': path.name}
                try:
                    request = json.loads(path.read_text(encoding='utf-8'))
                    roles = validate_control(request, owned)
                    response['id'] = request['id']
                    for role in roles:
                        item = require_owned(owned, role)
                        if request['action'] in ('stop', 'restart'): stop_owned(item)
                        if request['action'] in ('start', 'restart'):
                            if item['process'].poll() is None: raise RuntimeError('ROLE_STILL_RUNNING')
                            if digest(item['artifact']) != item['sha256']: raise RuntimeError('ARTIFACT_CHANGED')
                            spawn(role, item['command'], item['cwd'], item['env'], item['artifact'])
                    response['state'] = 'DONE'
                except Exception as error:
                    response.update(state='FAILED', reason=type(error).__name__ + ':' + str(error))
                publish()
                result = path.with_name(path.name.replace('.request.json', '.result.json'))
                with result.open('x', encoding='utf-8') as stream: json.dump(response, stream)
                path.rename(path.with_suffix('.handled'))
            time.sleep(.2)
    finally:
        for item in reversed(list(owned.values())):
            stop_owned(item)


if __name__ == '__main__': main()
