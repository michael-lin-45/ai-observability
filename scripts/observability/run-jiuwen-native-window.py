"""Owned T11 window. Frozen launcher handles keys; commands/env remain in memory only.

Control uses create-only JSON files under data/control: id, action, roles. This
does not terminate unknown listeners, rebuild artifacts, or sign acceptance.
"""
import argparse
import datetime
import hashlib
import importlib.util
import json
import math
import os
import re
from pathlib import Path
import socket
import subprocess
import sys
import tempfile
import time
import uuid

import psutil


MONEY_ROLES = ('intent', 'balance', 'transfer', 'wealth-advisor', 'wealth-purchase', 'general-assistant')
MONEY_SYSTEM = 'mobile-bank-jiuwen-java'
MONEY_PREPARE_PROFILE = 'consumer-transfer-money-v1'
MONEY_DISPATCH_PROFILE = 'consumer-transfer-dispatch-v1'
MONEY_DISPATCH_DECLARATION = 'isolated-original-sdk-v1'
BOOTSTRAP_KEYS = ('OBS_BOOTSTRAP_ADMIN_USERNAME', 'OBS_BOOTSTRAP_ADMIN_PASSWORD')
LEGACY_SDK_QUERY_PROPERTY = 'openjiuwen.service.query.legacy-sdk-stream-enabled'


def validate_money_shape(profile):
    expected = {'schema', 'profileId', 'system_key', 'enabled_roles',
                'manifest_sha256', 'role_lock_sha256', 'controller_sha256'}
    if (not isinstance(profile, dict) or set(profile) != expected
            or type(profile.get('schema')) is not int or profile['schema'] != 1
            or profile['profileId'] not in (MONEY_PREPARE_PROFILE, MONEY_DISPATCH_PROFILE)
            or profile['system_key'] != MONEY_SYSTEM or profile['enabled_roles'] != ['transfer']):
        raise RuntimeError('MONEY_PROFILE_INVALID')
    for key in ('manifest_sha256', 'role_lock_sha256', 'controller_sha256'):
        value = profile[key]
        if not isinstance(value, str) or len(value) != 64 or set(value) - set('0123456789abcdef'):
            raise RuntimeError('MONEY_PROFILE_INVALID')


def load_money_profile(path, release, controller):
    if path is None:
        return None
    try:
        def unique_keys(pairs):
            value = {}
            for key, item in pairs:
                if key in value:
                    raise ValueError('DUPLICATE_PROFILE_KEY')
                value[key] = item
            return value
        profile = json.loads(Path(path).read_text(encoding='utf-8'), object_pairs_hook=unique_keys)
    except (OSError, ValueError):
        raise RuntimeError('MONEY_PROFILE_INVALID') from None
    validate_money_shape(profile)
    if (profile['manifest_sha256'] != digest(Path(release) / 'sut-manifest-experiment.json')
            or profile['role_lock_sha256'] != digest(Path(release) / 'role-lock.json')
            or profile['controller_sha256'] != digest(controller)):
        raise RuntimeError('MONEY_PROFILE_BINDING_MISMATCH')
    return profile


def clean_money_environment(environment):
    blocked = {'springapplicationjson', 'javatooloptions', 'javaoptions', 'jdkjavaoptions',
               normalized_property(LEGACY_SDK_QUERY_PROPERTY)}
    return {key: value for key, value in environment.items()
            if normalized_property(key) not in blocked
            and not normalized_property(key).startswith('bankmoneyexecution')}


def validate_native_profiles(deployment, durable_profile, money_profile, endpoints):
    """An explicit deployment combination never substitutes for a funds permit."""
    if durable_profile is None:
        return
    for role in MONEY_ROLES:
        deployment.agent_properties(durable_profile, endpoints, role)
    if durable_profile['schema'] == 4:
        if money_profile is None:
            raise RuntimeError('RESTRICTED_TRANSFER_MONEY_PROFILE_REQUIRED')
        validate_money_shape(money_profile)
    elif money_profile is not None:
        raise RuntimeError('NO_MONEY_DURABLE_PROFILE_CONFLICT')


def legacy_sdk_query_arg(baseline, durable_profile, money_profile, fresh_database):
    selected = baseline.get('legacySdkQueryBridge')
    if selected is None:
        return None
    if (selected != 'readonly-root-v1' or not fresh_database or money_profile is not None
            or durable_profile is None or durable_profile.get('schema') != 3
            or durable_profile.get('inputSourceMode') != 'DELAY_REMOTE_FINAL_V2'):
        raise RuntimeError('LEGACY_SDK_QUERY_PROFILE_INVALID')
    return '--' + LEGACY_SDK_QUERY_PROPERTY + '=true'


def validate_dispatch_deployment(baseline, durable_profile, money_profile, fresh_database, resume_data):
    declaration = baseline.get('nativeTransferDispatch')
    enabled = money_profile is not None and money_profile['profileId'] == MONEY_DISPATCH_PROFILE
    if declaration is None and not enabled:
        return
    if (declaration != MONEY_DISPATCH_DECLARATION or not enabled or not fresh_database or resume_data
            or durable_profile is None or durable_profile.get('schema') != 4
            or baseline.get('nativeDatabaseMode') != 'fresh-isolated-v1'
            or baseline.get('legacySdkQueryBridge') is not None):
        raise RuntimeError('NATIVE_TRANSFER_DISPATCH_PROFILE_INVALID')


def clean_bootstrap_environment(environment):
    blocked = {normalized_property(key) for key in BOOTSTRAP_KEYS}
    return {key: value for key, value in environment.items() if normalized_property(key) not in blocked}


def database_launch_plan(database, data, fresh, resume, environment):
    database, data = Path(database), Path(data)
    file = database.with_suffix('.mv.db')
    url = 'jdbc:h2:file:' + database.resolve().as_posix() + ';MODE=MySQL;DATABASE_TO_LOWER=TRUE'
    if not fresh:
        if not file.is_file(): raise RuntimeError('OWNED_DATABASE_COPY_REQUIRED')
        return {'mode': 'EXISTING_OWNED_DATABASE', 'url': url + ';AUTO_SERVER=TRUE', 'bootstrap': {}}
    if (resume or database.suffix or not database.resolve().is_relative_to(data.resolve())
            or not database.name.replace('-', '').replace('_', '').isalnum()):
        raise RuntimeError('FRESH_DATABASE_OWNERSHIP_REQUIRED')
    for path in (database, *database.parents):
        if path.is_symlink() or (hasattr(path, 'is_junction') and path.is_junction()):
            raise RuntimeError('FRESH_DATABASE_LINKED_PATH')
    if file.exists() or any(database.parent.glob(database.name + '.*')):
        raise RuntimeError('FRESH_DATABASE_ALREADY_EXISTS')
    if any(not environment.get(key) for key in BOOTSTRAP_KEYS):
        raise RuntimeError('FRESH_DATABASE_BOOTSTRAP_REQUIRED')
    return {'mode': 'CREATE_FRESH_TEST_DATABASE', 'url': url,
            'bootstrap': {key: environment[key] for key in BOOTSTRAP_KEYS}}


def class_load_command(command, incarnation):
    if not re.fullmatch('[0-9a-f]{32}', incarnation) or command.count('-jar') != 1:
        raise RuntimeError('CLASS_LOAD_EVIDENCE_COMMAND_INVALID')
    managed = r'-Xlog:class\+load=info:file=class-load-[0-9a-f]{32}\.log:time,level,tags'
    result=[]
    for arg in command:
        if arg.startswith('-Xlog:'):
            if not re.fullmatch(managed,arg):raise RuntimeError('CLASS_LOAD_EVIDENCE_OVERRIDE')
        else:result.append(arg)
    name='class-load-'+incarnation+'.log'
    result.insert(result.index('-jar'),'-Xlog:class+load=info:file='+name+':time,level,tags')
    return result,name


def frozen_reranker_command(command, frozen):
    if len(command)<3 or Path(command[1]).name!='mock_reranker.py':
        raise RuntimeError('FROZEN_RERANKER_COMMAND_INVALID')
    result=list(command);result[1]=frozen['reranker/mock_reranker.py']['path'];return result


def normalized_property(name):
    return ''.join(char.lower() for char in name if char.isalnum())


def prepare_agent_launch(role, command, environment, profile):
    if profile is not None:
        validate_money_shape(profile)
    if (role not in MONEY_ROLES or command.count('-jar') != 1
            or command.index('-jar') + 1 >= len(command)
            or Path(command[command.index('-jar') + 1]).name != 'bank-' + role + '-agent-runtime-0.1.2.jar'):
        raise RuntimeError('MONEY_AGENT_ROLE_MISMATCH')
    for arg in command:
        name = arg[2:] if arg.startswith('--') or arg.lower().startswith('-d') else ''
        canonical = normalized_property(name.split('=', 1)[0])
        if canonical.startswith('bankmoneyexecution') or canonical == 'springapplicationjson':
            raise RuntimeError('MONEY_AGENT_OPTIONS_CONFLICT')
    enabled = profile is not None and role == 'transfer'
    result = list(command) + ['--bank.money-execution.enabled=' + str(enabled).lower()]
    if enabled:
        result += ['--bank.money-execution.system-key=' + MONEY_SYSTEM]
        if profile['profileId'] == MONEY_DISPATCH_PROFILE:
            result += ['--bank.money-execution.pending-projection.enabled=true',
                       '--bank.money-execution.decisions.enabled=true']
    return result, clean_money_environment(environment)


def redis_launch_command(binary, directory, port, profile):
    if profile is not None:
        validate_money_shape(profile)
    command = [str(binary), '--bind', '127.0.0.1', '--port', str(port),
               '--dir', str(directory), '--dbfilename', 'dump.rdb', '--appendonly', 'yes']
    if profile is not None:
        command += ['--appendfsync', 'always']
    return command


def created(pid):
    return psutil.Process(pid).create_time()


def require_owned(owned, role):
    if role not in owned:
        raise RuntimeError('ROLE_NOT_OWNED')
    return owned[role]


def process_evidence(item):
    code = item['process'].poll()
    return {'pid': item['process'].pid, 'created': item['created'],
            'state': 'RUNNING_AT_CHECK' if code is None else 'EXITED', 'exit_code': code}


def control_failure(error):
    # TimeoutExpired can include the entire command; never serialize arbitrary
    # exception text into a control receipt.
    codes = {'PROCESS_IDENTITY_CHANGED', 'ROLE_NOT_OWNED', 'ROLE_STILL_RUNNING',
             'ARTIFACT_CHANGED', 'OWNED_CHILD_EXITED'}
    if isinstance(error, RuntimeError) and str(error) in codes:
        return type(error).__name__ + ':' + str(error)
    return type(error).__name__


def stop_owned(item, identity=created):
    child = item['process']
    if child.poll() is not None:
        return dict(process_evidence(item), method='ALREADY_EXITED')
    if identity(child.pid) != item['created']:
        raise RuntimeError('PROCESS_IDENTITY_CHANGED')
    child.terminate()
    code = child.wait(timeout=30)
    return {'pid': child.pid, 'created': item['created'], 'state': 'EXITED',
            'exit_code': code, 'method': 'TERMINATED'}


def perform_control(request, owned, spawn, identity=created):
    """Report observations from held handles, including work before a partial failure.

    RUNNING_AT_CHECK is only an immediate poll, never application readiness. An
    action failure is cached by handle_control just like success; a retry must use
    a new ID rather than repeat already-completed work.
    """
    outcomes = []
    for role in request['roles']:
        item = require_owned(owned, role)
        row = {'role': role, 'action': request['action'], 'previous': process_evidence(item)}
        outcomes.append(row)
        try:
            if request['action'] in ('stop', 'restart'):
                row['previous'] = stop_owned(item, identity)
            if request['action'] in ('start', 'restart'):
                if item['process'].poll() is None:
                    raise RuntimeError('ROLE_STILL_RUNNING')
                if digest(item['artifact']) != item['sha256']:
                    raise RuntimeError('ARTIFACT_CHANGED')
                spawn(role, item['command'], item['cwd'], item['env'], item['artifact'])
                row['current'] = process_evidence(owned[role])
                if row['current']['exit_code'] is not None:
                    raise RuntimeError('OWNED_CHILD_EXITED')
            row['state'] = 'DONE'
        except Exception as error:
            if 'method' not in row['previous']:
                row['previous'] = process_evidence(item)
            # spawn registers the held Popen before publishing state. A publish
            # failure must still report the new instance and must not retry it.
            replacement = owned.get(role)
            if replacement is not None and replacement is not item:
                row['current'] = process_evidence(replacement)
            row.update(state='FAILED', reason=control_failure(error))
            return {'state': 'FAILED', 'outcomes': outcomes, 'reason': row['reason']}
    return {'state': 'DONE', 'outcomes': outcomes}


def validate_resume(state, manifest_sha, identity=created):
    if state.get('manifest_sha256') != manifest_sha:
        raise RuntimeError('RESUME_MANIFEST_MISMATCH')
    owners = [(state['supervisor_pid'], state['supervisor_created'])]
    owners += [(item['pid'], item['created']) for item in state['processes'].values()]
    for pid, timestamp in owners:
        try:
            if identity(pid) == timestamp:
                raise RuntimeError('PRIOR_OWNER_RUNNING')
        except (ProcessLookupError, psutil.NoSuchProcess):
            pass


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


def publish_json(path, payload):
    """Close a complete same-directory temporary file before publishing on Windows."""
    path = Path(path)
    if path.exists():
        raise FileExistsError(path)
    temporary = None
    try:
        with tempfile.NamedTemporaryFile(mode='w', encoding='utf-8', dir=path.parent,
                                         prefix='.' + path.name + '.', suffix='.tmp', delete=False) as stream:
            temporary = Path(stream.name)
            json.dump(payload, stream, allow_nan=False)
            stream.flush()
            os.fsync(stream.fileno())
        # Windows rename is atomic and refuses an existing destination.
        os.rename(temporary, path)
    finally:
        if temporary is not None and temporary.exists():
            temporary.unlink()


def read_control_result(path, expected_id):
    result = json.loads(Path(path).read_text(encoding='utf-8'))
    if not isinstance(result, dict) or result.get('id') != expected_id:
        raise RuntimeError('CONTROL_RESPONSE_ID_MISMATCH')
    return result


def validate_action_evidence(response, action, roles):
    """A client must not use a legacy bare DONE as actual exit evidence."""
    def valid_identity(record):
        return (isinstance(record, dict) and type(record.get('pid')) is int and record['pid'] > 0
                and type(record.get('created')) in (float, int) and math.isfinite(record['created'])
                and record['created'] > 0)
    rows = response.get('outcomes')
    if response.get('state') != 'DONE' or not isinstance(rows, list) or len(rows) != len(roles):
        raise RuntimeError('CONTROL_EVIDENCE_INVALID')
    for role, row in zip(roles, rows):
        if not isinstance(row, dict) or (row.get('role'), row.get('action'), row.get('state')) != (role, action, 'DONE'):
            raise RuntimeError('CONTROL_EVIDENCE_INVALID')
        previous = row.get('previous')
        if (not valid_identity(previous) or previous.get('state') != 'EXITED'
                or type(previous.get('exit_code')) is not int):
            raise RuntimeError('CONTROL_EVIDENCE_INVALID')
        if action in ('start', 'restart'):
            current = row.get('current')
            if (not valid_identity(current) or current.get('state') != 'RUNNING_AT_CHECK'
                    or 'exit_code' not in current or current['exit_code'] is not None
                    or (current['pid'], current['created']) == (previous['pid'], previous['created'])):
                raise RuntimeError('CONTROL_EVIDENCE_INVALID')
    return rows


def archive_request(path):
    path.rename(path.with_name(path.name + '.' + uuid.uuid4().hex + '.handled'))


def handle_control(path, owned, perform, completed):
    """A malformed/repeated/file-failed control must never tear down the window.

    Completed actions are cached before publishing their receipt. A failed receipt
    write can be retried without restarting the role a second time. This cache is
    process-local; it does not claim crash-safe exactly-once across supervisors.
    """
    try:
        request = json.loads(path.read_text(encoding='utf-8'))
        validate_control(request, owned)
        ident = request['id']
        if path.name != ident + '.request.json':
            raise ValueError('CONTROL_FILENAME_ID_MISMATCH')
        request_hash = hashlib.sha256(json.dumps(request, sort_keys=True, separators=(',', ':'),
                                                allow_nan=False).encode('utf-8')).hexdigest()
        result_path = path.with_name(ident + '.result.json')
        response = read_control_result(result_path, ident) if result_path.exists() else completed.get(ident)
        if response is not None and response.get('request_sha256') != request_hash:
            conflict = {'id': ident, 'state': 'FAILED', 'reason': 'CONTROL_ID_REUSE_CONFLICT'}
            try: archive_request(path)
            except OSError as error: conflict['archive_error'] = type(error).__name__
            return conflict
        if response is None:
            response = {'id': ident, 'request_file': path.name, 'request_sha256': request_hash}
            try:
                outcome = perform(request)
                # None remains supported for existing in-process action callbacks;
                # the production callback always supplies per-process evidence.
                response.update(outcome or {'state': 'DONE'})
            except Exception as error:
                response.update(state='FAILED', reason=control_failure(error))
            completed[ident] = dict(response)
        if not result_path.exists():
            publish_json(result_path, response)
        response = dict(response)
        try: archive_request(path)
        except OSError as error: response['archive_error'] = type(error).__name__
        return response
    except Exception as error:
        return {'state': 'FAILED', 'reason': 'CONTROL_FILE_ERROR', 'error_type': type(error).__name__}


def backend_frozen_ui_cors_args(lock, explicit_endpoints):
    if explicit_endpoints is None or lock['ui']['observability'].get('mode') != 'frozen-build':
        return []
    port = explicit_endpoints['observability']
    if type(port) is not int or not 1024 <= port <= 65535:
        raise RuntimeError('FROZEN_UI_ENDPOINT_PROFILE_INVALID')
    # The frozen proxy preserves the browser Origin. Admit only this window's loopback UI.
    return [f'--app.cors.allowed-origins=http://127.0.0.1:{port}']


def ui_launch_spec(lock, key, port, data, endpoints=None):
    ui = lock['ui'][key]
    root = Path(ui['root'])
    if ui.get('mode') == 'frozen-build':
        script = Path(lock['frozen_artifacts']['launcher/serve-jiuwen-frozen-ui.mjs']['path'])
        node = lock['frozen_artifacts']['ui-runtime/node.exe']['path']
        module = Path(lock['frozen_trees']['ui-runtime']['root']) / 'vite/dist/node/index.js'
        command = [node, str(script), '--root', str(root.resolve()), '--vite-module', str(module.resolve()),
                   '--role', key, '--port', str(port)]
        if endpoints is not None:
            if any(type(endpoints[k]) is not int or not 1024 <= endpoints[k] <= 65535 for k in ('gateway', 'backend')):
                raise RuntimeError('FROZEN_UI_ENDPOINT_PROFILE_INVALID')
            command += ['--gateway', 'http://127.0.0.1:' + str(endpoints['gateway']),
                        '--observability', 'http://127.0.0.1:' + str(endpoints['backend'])]
        return (command, Path(data), script)
    if ui.get('mode') is not None:
        raise RuntimeError('UI_DEPLOYMENT_MODE_UNSUPPORTED')
    vite = root / 'node_modules/vite/bin/vite.js'
    return (['node', str(vite), '--host', '127.0.0.1', '--port', str(port), '--strictPort'], root, vite)


def verify_frozen_trees(lock):
    trees = list(lock.get('frozen_trees', {}).values())
    trees += [ui for ui in lock['ui'].values() if ui.get('mode') == 'frozen-build']
    for tree in trees:
        root = Path(tree['root'])
        actual = {}
        if root.is_symlink() or (hasattr(root, 'is_junction') and root.is_junction()):
            raise RuntimeError('FROZEN_TREE_LINKED')
        for path in root.rglob('*'):
            if path.is_symlink() or (hasattr(path, 'is_junction') and path.is_junction()):
                raise RuntimeError('FROZEN_TREE_LINKED')
            if path.is_file(): actual[path.relative_to(root).as_posix()] = digest(path)
        if not actual or actual != tree['files']:
            raise RuntimeError('FROZEN_TREE_DRIFT')


def native_window_endpoints(launcher, manifest, lock, redis_port):
    data = json.loads(Path(manifest).read_text(encoding='utf-8'))
    if data['baseline'].get('nativeEndpointProfile') is not None:
        if digest(manifest) != lock.get('candidateManifestSha256') or not hasattr(launcher, 'native_endpoints'):
            raise RuntimeError('NATIVE_ENDPOINT_PROFILE_LAUNCHER_OR_MANIFEST_MISMATCH')
        ports = launcher.native_endpoints(Path(manifest).parent, redis_port)
    elif hasattr(launcher, 'native_endpoints'):
        ports = launcher.native_endpoints(Path(manifest).parent, redis_port)
    else:
        ports = {'reranker': 18099, **{role: 18200 + i for i, role in enumerate(MONEY_ROLES)},
                 'gateway': 18310, 'backend': 9090, 'collectorGrpc': 4317, 'collectorHttp': 4318,
                 'collectorPrometheus': 9464, 'collectorHealth': 13133, 'collectorTelemetry': 8887,
                 'mobile': 18478, 'observability': 8765, 'redis': redis_port}
    expected = {*MONEY_ROLES, 'reranker', 'gateway', 'backend', 'collectorGrpc', 'collectorHttp',
                'collectorPrometheus', 'collectorHealth', 'collectorTelemetry', 'mobile', 'observability', 'redis'}
    if (set(ports) != expected or any(type(v) is not int or not 1024 <= v <= 65535 for v in ports.values())
            or len(set(ports.values())) != len(ports)):
        raise RuntimeError('NATIVE_ENDPOINT_SET_INVALID')
    return ports


def native_java(release, manifest):
    if manifest['baseline'].get('sourceMode') != 'snapshot':
        return Path('C:/Program Files/Java/jdk-17/bin/java.exe')
    source = Path(release) / 'source-lock.json'
    if digest(source) != manifest['baseline'].get('sourceLockSha256'):
        raise RuntimeError('NATIVE_JAVA_SOURCE_LOCK_MISMATCH')
    lock = json.loads(source.read_text(encoding='utf-8'))
    java = Path(lock['java'])
    if (java.name.lower() != 'java.exe' or not java.is_absolute()
            or digest(java) != lock['executableInputs'].get(str(java))):
        raise RuntimeError('NATIVE_JAVA_BINARY_MISMATCH')
    return java


def load_native_deployment(release, manifest, lock, endpoints):
    data = json.loads(Path(manifest).read_text(encoding='utf-8'))
    declaration = data['baseline'].get('durablePushDeployment')
    if declaration is None and data['baseline'].get('nativeEndpointProfile') is None:
        return None, None
    if (not isinstance(declaration, dict)
            or set(declaration) != {'path', 'sha256', 'generatorSha256'}
            or declaration['path'] != 'config/durable-push-profile.json'
            or digest(manifest) != lock.get('candidateManifestSha256')
            or data['baseline'].get('nativeEndpointProfile') is None):
        raise RuntimeError('NATIVE_DEPLOYMENT_DECLARATION_INVALID')
    profile_path = Path(release) / declaration['path']
    helper = lock['frozen_artifacts']['launcher/jiuwen-durable-deployment.py']
    collector = lock['frozen_artifacts']['collector/config-demo.yaml']
    for path in (profile_path, profile_path.parent, Path(helper['path']), Path(collector['path'])):
        if (path.is_symlink() or (hasattr(path, 'is_junction') and path.is_junction())
                or not path.resolve().is_relative_to(Path(release).resolve())):
            raise RuntimeError('NATIVE_DEPLOYMENT_PATH_INVALID')
    if (digest(profile_path) != declaration['sha256']
            or digest(helper['path']) != helper['sha256']
            or helper['sha256'] != declaration['generatorSha256']
            or digest(collector['path']) != collector['sha256']):
        raise RuntimeError('NATIVE_DEPLOYMENT_HASH_MISMATCH')
    def unique(pairs):
        result = {}
        for key, value in pairs:
            if key in result: raise RuntimeError('NATIVE_DEPLOYMENT_DUPLICATE_KEY')
            result[key] = value
        return result
    profile = json.loads(profile_path.read_text(encoding='utf-8'), object_pairs_hook=unique)
    spec = importlib.util.spec_from_file_location('frozen_durable_deployment', helper['path'])
    module = importlib.util.module_from_spec(spec); spec.loader.exec_module(module)
    for role in MONEY_ROLES:
        module.agent_properties(profile, endpoints, role)
    module.validate_collector_configuration(json.loads(Path(collector['path']).read_text(encoding='utf-8'),
                                                     object_pairs_hook=unique), endpoints)
    return module, profile


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--release', type=Path, required=True)
    parser.add_argument('--data', type=Path, required=True)
    parser.add_argument('--workspace', type=Path, required=True)
    parser.add_argument('--closure', type=Path, required=True)
    parser.add_argument('--vault', type=Path, required=True)
    parser.add_argument('--database', type=Path, required=True)
    parser.add_argument('--fresh-database', action='store_true', help='create only a new database within this owned data directory')
    parser.add_argument('--redis-port', type=int, default=16381)
    parser.add_argument('--money-profile', type=Path, help='owned SHA-bound transfer-only deployment profile')
    parser.add_argument('--resume-data', action='store_true', help='reuse this owned data only after all prior owners stopped')
    args = parser.parse_args()
    money_profile = load_money_profile(args.money_profile, args.release, __file__)
    database_plan = database_launch_plan(args.database, args.data, args.fresh_database, args.resume_data, os.environ)
    args.data.mkdir(parents=True, exist_ok=True)
    control = args.data / 'control'
    control.mkdir(exist_ok=True)
    previous_state = args.data / 'supervisor-state.json'
    if previous_state.exists() and not args.resume_data:
        raise RuntimeError('SUPERVISOR_DATA_ALREADY_USED')
    lock = json.loads((args.release / 'role-lock.json').read_text(encoding='utf-8'))
    if money_profile is not None and 'redis/redis-server.exe' not in lock['frozen_artifacts']:
        raise RuntimeError('MONEY_PROFILE_REDIS_REQUIRED')
    manifest = args.release / 'sut-manifest-experiment.json'
    database_mode = json.loads(manifest.read_text(encoding='utf-8'))['baseline'].get('nativeDatabaseMode')
    if database_mode is not None:
        if database_mode != 'fresh-isolated-v1' or not args.fresh_database:
            if not (database_mode == 'fresh-isolated-v1' and args.resume_data and previous_state.exists()
                    and json.loads(previous_state.read_text(encoding='utf-8')).get('database', {}).get('origin') == 'CREATE_FRESH_TEST_DATABASE'):
                raise RuntimeError('NATIVE_DATABASE_MODE_MISMATCH')
    if args.resume_data:
        validate_resume(json.loads(previous_state.read_text(encoding='utf-8')), digest(manifest))
    for item in lock['frozen_artifacts'].values():
        if digest(item['path']) != item['sha256']:
            raise RuntimeError('SUPPORTING_ARTIFACT_DRIFT')
    verify_frozen_trees(lock)
    for ui in lock['ui'].values():
        for path, sha in ui['files'].items():
            if digest(Path(ui['root']) / path) != sha:
                raise RuntimeError('UI_INPUT_DRIFT')
    frozen = lock['frozen_artifacts']
    launcher_path = frozen['launcher/start-jiuwen-consumer-native.py']['path']
    spec = importlib.util.spec_from_file_location('frozen_native_launcher', launcher_path)
    launcher = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(launcher)
    endpoints = native_window_endpoints(launcher, manifest, lock, args.redis_port)
    deployment, durable_profile = load_native_deployment(args.release, manifest, lock, endpoints)
    validate_native_profiles(deployment, durable_profile, money_profile, endpoints)
    ports = list(endpoints.values())
    if any(listening(port) for port in ports):
        raise RuntimeError('PORT_OCCUPIED_NO_PROCESS_STOPPED')
    env = clean_bootstrap_environment(clean_money_environment(os.environ))
    manifest_data = json.loads(manifest.read_text(encoding='utf-8'))
    validate_dispatch_deployment(manifest_data['baseline'], durable_profile, money_profile,
                                 args.fresh_database, args.resume_data)
    legacy_query = legacy_sdk_query_arg(manifest_data['baseline'], durable_profile, money_profile, args.fresh_database)
    explicit_endpoints = endpoints if manifest_data['baseline'].get('nativeEndpointProfile') is not None else None
    java_path = native_java(args.release, manifest_data)
    env['JAVA_HOME'] = str(java_path.parent.parent)
    env['PATH'] = env['JAVA_HOME'] + '/bin;' + env['PATH']
    for key in ('JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'SPRING_PROFILES_ACTIVE', 'SERVER__PORT'):
        env.pop(key, None)
    env.update(OPENJIUWEN_SERVICE_MIDDLEWARE_CHECKPOINTER_TYPE='redis',
               OPENJIUWEN_SERVICE_MIDDLEWARE_REDIS_DEFAULT_HOST='127.0.0.1',
               OPENJIUWEN_SERVICE_MIDDLEWARE_REDIS_DEFAULT_PORT=str(args.redis_port))
    if deployment is not None:
        for role in MONEY_ROLES:
            deployment.prepare_agent_environment(durable_profile, endpoints, role, [], env)
    launcher_args = [launcher_path, '--manifest', str(manifest), '--data-dir', str(args.data / 'agents'),
                     '--closure-root', str(args.closure), '--vault-root', str(args.vault)]
    verification = subprocess.run([sys.executable, *launcher_args, '--verify-only'], env=env)
    if verification.returncode:
        raise RuntimeError('LAUNCHER_VERIFY_FAILED')
    if args.resume_data:
        previous_state.rename(args.data / ('supervisor-state.previous.' + uuid.uuid4().hex + '.json'))
    owned = {}
    state = {'release': str(args.release), 'manifest_sha256': digest(manifest),
             'supervisor_pid': os.getpid(), 'supervisor_created': created(os.getpid()),
             'supervisor_source_sha256': digest(__file__), 'processes': {}}
    state['database'] = {'path': str(args.database.resolve()), 'origin': 'CREATE_FRESH_TEST_DATABASE' if database_mode == 'fresh-isolated-v1' else database_plan['mode'],
                         'copiedFrom': None, 'requestedMode': database_plan['mode']}
    if money_profile is not None:
        state['money_profile'] = {'id': money_profile['profileId'], 'sha256': digest(args.money_profile),
                                  'enabled_roles': ['transfer'], 'system_key': MONEY_SYSTEM}
    if durable_profile is not None:
        state['durable_profile'] = {'id': durable_profile['profileId'], 'enableEpoch': durable_profile['enableEpoch'],
                                    'sha256': json.loads(manifest.read_text(encoding='utf-8'))['baseline']['durablePushDeployment']['sha256']}

    def publish():
        for role, item in owned.items():
            state['processes'][role] = {
                **process_evidence(item), 'artifact': item['artifact'],
                'artifact_sha256': item['sha256'], 'started_at': item['started_at']}
            state['processes'][role]['alive'] = state['processes'][role]['exit_code'] is None
            if item.get('class_load_log'):
                state['processes'][role]['class_load_log'] = item['class_load_log']
        temporary = args.data / 'state.next.json'
        temporary.write_text(json.dumps(state, indent=2), encoding='utf-8')
        temporary.replace(args.data / 'supervisor-state.json')

    def spawn(role, command, cwd, child_env, artifact):
        class_log=None
        if durable_profile is not None and '-jar' in command:
            command,name=class_load_command(command,uuid.uuid4().hex);class_log=str(Path(cwd)/name)
        log = args.data / (role + '.log')
        with log.open('ab') as output:
            proc = subprocess.Popen(command, cwd=cwd, env=child_env, stdout=output,
                                    stderr=subprocess.STDOUT,
                                    creationflags=subprocess.CREATE_NO_WINDOW | subprocess.DETACHED_PROCESS)
        owned[role] = {'process': proc, 'created': created(proc.pid), 'command': command,
                       'cwd': cwd, 'env': child_env, 'artifact': str(artifact), 'sha256': digest(artifact),
                       'started_at': datetime.datetime.now(datetime.timezone.utc).isoformat()}
        if class_log:owned[role]['class_load_log']=class_log
        publish()
        return proc

    real_subprocess = subprocess
    class CapturedLauncherProcesses:
        def __getattr__(self, key): return getattr(real_subprocess, key)
        def Popen(self, command, **kwargs):
            class_log=None
            if '-jar' in command:
                artifact = command[command.index('-jar') + 1]
                role = next(r for r in launcher.ROLES if Path(artifact).name == 'bank-' + r + '-agent-runtime-0.1.2.jar')
                command, child_env = prepare_agent_launch(role, command, kwargs['env'], money_profile)
                if deployment is not None:
                    child_env = deployment.prepare_agent_environment(durable_profile, endpoints, role, command, child_env)
                    command,name=class_load_command(command,uuid.uuid4().hex);class_log=str(Path(kwargs['cwd'])/name)
                if role == 'intent' and legacy_query is not None:
                    command = [*command, legacy_query]
                kwargs = dict(kwargs, env=child_env)
            else:
                if deployment is not None:command=frozen_reranker_command(command,frozen)
                artifact, role = command[1], 'reranker'
            proc = real_subprocess.Popen(command, **kwargs)
            owned[role] = {'process': proc, 'created': created(proc.pid), 'command': command,
                           'cwd': kwargs['cwd'], 'env': kwargs['env'], 'artifact': str(artifact),
                           'sha256': digest(artifact),
                           'started_at': datetime.datetime.now(datetime.timezone.utc).isoformat()}
            if class_log:owned[role]['class_load_log']=class_log
            publish()
            return proc
    launcher.subprocess = CapturedLauncherProcesses()
    java = env['JAVA_HOME'] + '/bin/java.exe'
    redis_dir = args.data / 'redis'
    redis_dir.mkdir(exist_ok=args.resume_data)
    redis = frozen.get('redis/redis-server.exe', {}).get('path', 'C:/Program Files/Redis/redis-server.exe')
    ingest_value = (args.vault / 'observability/backend/data/obs-ingest-token.txt').read_text(encoding='utf-8-sig').strip()
    try:
        spawn('redis', redis_launch_command(redis, redis_dir, args.redis_port, money_profile), args.data, env, redis)
        back = dict(env)
        # Only an absent, owned fresh DB receives bootstrap inputs; existing identities are never reset.
        back.update(database_plan['bootstrap'])
        args.database.parent.mkdir(parents=True, exist_ok=True)
        back['OBS_INGEST_TOKEN'] = ingest_value
        back.update(OBS_INGEST_SYSTEMS='mobile-bank-jiuwen-java',
                    OBS_RETENTION_DAYS='0', OBS_DEMO_SEED_BUSINESS_EVENTS='false',
                    OBS_METRIC_QUERY_SOURCE='sql', OBS_PROMETHEUS_ENABLED='false',
                    SPRING_DATASOURCE_URL=database_plan['url'])
        backend = frozen['backend']['path']
        if args.fresh_database:
            database_launch_plan(args.database, args.data, True, False, back)
        spawn('backend', [java, '-Xmx512m', '-XX:ActiveProcessorCount=2', '-Dfile.encoding=UTF-8', '-jar', backend,
                          '--server.port=' + str(endpoints['backend']), '--server.address=127.0.0.1',
                          *backend_frozen_ui_cors_args(lock, explicit_endpoints)], args.data, back, backend)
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
        spawn('gateway', [sys.executable, gateway, '--upstream', 'http://127.0.0.1:' + str(endpoints['intent']) + '/query', '--port', str(endpoints['gateway']),
                          '--system-key', 'mobile-bank-jiuwen-java', '--timeout', '210'], args.data, env, gateway)
        for role, port, key in [('mobile', endpoints['mobile'], 'mobile'), ('obsui', endpoints['observability'], 'observability')]:
            command, ui_cwd, marker = ui_launch_spec(lock, key, port, args.data, explicit_endpoints)
            ui_env = dict(env)
            if role == 'mobile': ui_env.update(VITE_BACKEND_PORT=str(endpoints['gateway']), VITE_API_PATH='/api/bank/chat', MSYS_NO_PATHCONV='1')
            spawn(role, command, ui_cwd, ui_env, marker)
        deadline = time.monotonic() + 120
        while not all(listening(port) for port in ports):
            if any(item['process'].poll() is not None for item in owned.values()):
                raise RuntimeError('OWNED_CHILD_EXITED')
            if time.monotonic() > deadline: raise RuntimeError('WINDOW_READY_TIMEOUT')
            time.sleep(.5)
        publish()
        print('T11_OWNED_WINDOW_READY', flush=True)
        completed = {}
        def perform(request):
            return perform_control(request, owned, spawn)
        while True:
            for path in sorted(control.glob('*.request.json')):
                try:
                    state['last_control'] = handle_control(path, owned, perform, completed)
                    publish()
                except Exception as error:
                    # A control/state file failure is local to the request, not a
                    # reason to execute the whole-window finally cleanup below.
                    print('CONTROL_FILE_FAILURE ' + type(error).__name__, flush=True)
            time.sleep(.2)
    finally:
        for item in reversed(list(owned.values())):
            stop_owned(item)


if __name__ == '__main__': main()
