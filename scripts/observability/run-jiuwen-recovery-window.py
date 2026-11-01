"""SHA-bound Root recovery deployment over the unchanged frozen window controller.

This entrypoint grants no funds permission. The original transfer-only money
profile, launcher, owner checks, and process/control receipts remain mandatory.
No commands, environment values, or credentials are written to the receipt.
"""
import argparse
import hashlib
import importlib.util
import json
from pathlib import Path
import sys

STAGES = ('runtime', 'ext', 'bank-common', 'a1', 'six-suts')
SYSTEM = 'mobile-bank-jiuwen-java'
PRODUCER = 'mobile-bank-jiuwen-java-e2e'
CONTROLLER = 'launcher/run-jiuwen-native-window.py'
HASHES = ('manifest_sha256', 'role_lock_sha256', 'output_attestation_sha256',
          'producer_summary_sha256', 'controller_sha256', 'overlay_sha256')
BLOCKED_PREFIXES = ('bankrestrictedrecovery', 'openjiuwenservicea2aoriginalwait',
                    'openjiuwenservicemiddlewareredis', 'openjiuwenservicemiddlewarecheckpointer',
                    'springconfig', 'springprofiles')


def require(condition, code):
    if not condition:
        raise RuntimeError(code)


def sha(path):
    with Path(path).open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()


def read_json(path):
    def unique(pairs):
        value = {}
        for key, item in pairs:
            require(key not in value, 'RECOVERY_DUPLICATE_JSON_KEY')
            value[key] = item
        return value
    return json.loads(Path(path).read_text(encoding='utf-8'), object_pairs_hook=unique)


def validate_shape(profile):
    fields = {'schema', 'profileId', 'system_key', 'producer', 'enabled_roles', 'redis_port', *HASHES}
    require(isinstance(profile, dict) and set(profile) == fields, 'RECOVERY_PROFILE_INVALID')
    require(type(profile['schema']) is int and profile['schema'] == 1
            and profile['profileId'] == 'consumer-restricted-recovery-v1'
            and profile['system_key'] == SYSTEM and profile['producer'] == PRODUCER
            and profile['enabled_roles'] == ['intent']
            and type(profile['redis_port']) is int and 1024 < profile['redis_port'] < 65536,
            'RECOVERY_PROFILE_INVALID')
    for key in HASHES:
        value = profile[key]
        require(isinstance(value, str) and len(value) == 64
                and not set(value) - set('0123456789abcdef'), 'RECOVERY_PROFILE_INVALID')


def load_profile(path, release, entrypoint):
    """Require original producer evidence; never manufacture a current snapshot."""
    try:
        require(path is not None, 'RECOVERY_PROFILE_REQUIRED')
        release = Path(release).resolve()
        require(not any((p / 'NOT_QUALIFIED.json').exists() for p in (release, release.parent)),
                'RECOVERY_CANDIDATE_NOT_QUALIFIED')
        profile = read_json(path)
        validate_shape(profile)
        evidence = release.parent / 'evidence'
        bindings = {'manifest_sha256': release / 'sut-manifest-experiment.json',
                    'role_lock_sha256': release / 'role-lock.json',
                    'output_attestation_sha256': release / 'output-attestation.json',
                    'producer_summary_sha256': evidence / 'build-summary.json',
                    'overlay_sha256': Path(entrypoint)}
        for key, file in bindings.items():
            require(profile[key] == sha(file), 'RECOVERY_PROFILE_BINDING_MISMATCH')
        manifest = read_json(bindings['manifest_sha256'])
        lock = read_json(bindings['role_lock_sha256'])
        controller = lock['frozen_artifacts'][CONTROLLER]
        require(profile['controller_sha256'] == controller['sha256'] == sha(controller['path']),
                'RECOVERY_CONTROLLER_BINDING_MISMATCH')
        summary = read_json(bindings['producer_summary_sha256'])
        digest = profile['output_attestation_sha256']
        require(summary['complete'] is True
                and summary['outputAttestationSha256'] == digest
                and summary['manifestSha256'] == profile['manifest_sha256']
                and summary['roleLockSha256'] == profile['role_lock_sha256']
                and manifest['baseline']['outputAttestationSha256'] == digest
                and lock['outputAttestationSha256'] == digest
                and sha(evidence / 'output-attestation.json') == digest,
                'RECOVERY_PRODUCER_BINDING_INVALID')
        snapshot = read_json(bindings['output_attestation_sha256'])
        require(type(snapshot['schema']) is int and snapshot['schema'] == 1
                and snapshot['capturePoint'] == 'after-five-successful-fresh-stages-before-freeze'
                and snapshot['compileWorktreeCommit'] == manifest['baseline']['worktreeCommit']
                and isinstance(snapshot['files'], dict) and bool(snapshot['files'])
                and snapshot['sourceAfterSha256'] == sha(evidence / 'all-source-after.json')
                and snapshot['stageResultSha256'] == {
                    phase: sha(evidence / phase / 'result.json') for phase in STAGES},
                'RECOVERY_OUTPUT_HISTORY_INVALID')
        return profile
    except (OSError, ValueError, KeyError, TypeError):
        raise RuntimeError('RECOVERY_INPUT_INVALID') from None


def load_controller(profile, release):
    validate_shape(profile)
    artifact = read_json(Path(release) / 'role-lock.json')['frozen_artifacts'][CONTROLLER]
    require(sha(artifact['path']) == artifact['sha256'] == profile['controller_sha256'],
            'RECOVERY_CONTROLLER_BINDING_MISMATCH')
    spec = importlib.util.spec_from_file_location('frozen_recovery_window_controller', artifact['path'])
    controller = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(controller)
    return controller


def normalized(value):
    return ''.join(c.lower() for c in value if c.isalnum())


def clean_environment(environment, original_cleaner):
    return {k: v for k, v in original_cleaner(environment).items()
            if not normalized(k).startswith(BLOCKED_PREFIXES)}


def prepare_launch(role, command, environment, profile, money, original_prepare):
    validate_shape(profile)
    require(money is not None, 'RECOVERY_TRANSFER_MONEY_PROFILE_REQUIRED')
    for arg in command:
        key = arg[2:].split('=', 1)[0] if arg.startswith('--') or arg.lower().startswith('-d') else ''
        require(not normalized(key).startswith(BLOCKED_PREFIXES), 'RECOVERY_AGENT_OPTIONS_CONFLICT')
    result, env = original_prepare(role, command, environment, money)
    # original_prepare also verifies actual role/JAR and the original money shape.
    enabled = str(role == 'intent').lower()
    result += ['--bank.restricted-recovery.enabled=' + enabled,
               '--openjiuwen.service.a2a.original-wait.enabled=' + enabled,
               '--openjiuwen.service.middleware.checkpointer.type=redis',
               '--openjiuwen.service.middleware.redis.default.host=127.0.0.1',
               '--openjiuwen.service.middleware.redis.default.port=' + str(profile['redis_port'])]
    if role == 'intent':
        result += ['--openjiuwen.service.a2a.original-wait.system-key=' + SYSTEM,
                   '--openjiuwen.service.a2a.original-wait.producer=' + PRODUCER]
    # Clear inherited aliases, then restore exactly the approved domain. Do not
    # strip the controller's deliberate Redis settings without replacing them.
    env = {k: v for k, v in env.items() if not normalized(k).startswith(BLOCKED_PREFIXES)}
    env.update(OPENJIUWEN_SERVICE_MIDDLEWARE_CHECKPOINTER_TYPE='redis',
               OPENJIUWEN_SERVICE_MIDDLEWARE_REDIS_DEFAULT_HOST='127.0.0.1',
               OPENJIUWEN_SERVICE_MIDDLEWARE_REDIS_DEFAULT_PORT=str(profile['redis_port']))
    return result, env


def install(controller, profile):
    """Keep module/source identity and the original money loader unchanged."""
    original_cleaner, original_prepare = controller.clean_money_environment, controller.prepare_agent_launch
    controller.clean_money_environment = lambda env: clean_environment(env, original_cleaner)
    controller.prepare_agent_launch = lambda role, command, env, money: prepare_launch(
        role, command, env, profile, money, original_prepare)


def bind_receipt(data, receipt, resume):
    path = Path(data) / 'deployment-inputs.json'
    if resume:
        require(path.is_file() and read_json(path) == receipt, 'RECOVERY_RESUME_BINDING_MISMATCH')
    else:
        require(not Path(data).exists(), 'RECOVERY_DATA_ALREADY_USED')
        Path(data).mkdir(parents=True)
        with path.open('x', encoding='utf-8') as stream:
            json.dump(receipt, stream, indent=2)


def main(argv=None):
    values = list(sys.argv[1:] if argv is None else argv)
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--recovery-profile', type=Path, required=True)
    parser.add_argument('--release', type=Path, required=True)
    parser.add_argument('--data', type=Path, required=True)
    parser.add_argument('--database', type=Path, required=True)
    parser.add_argument('--money-profile', type=Path, required=True)
    parser.add_argument('--redis-port', type=int, required=True)
    parser.add_argument('--resume-data', action='store_true')
    parser.add_argument('--verify-only', action='store_true')
    args, _ = parser.parse_known_args(values)
    profile = load_profile(args.recovery_profile, args.release, __file__)
    require(args.redis_port == profile['redis_port'], 'RECOVERY_REDIS_PORT_MISMATCH')
    controller = load_controller(profile, args.release)
    controller.load_money_profile(args.money_profile, args.release, controller.__file__)
    require(args.database.with_suffix('.mv.db').is_file(), 'RECOVERY_OWNED_DATABASE_COPY_REQUIRED')
    # All supporting binaries and candidate JARs remain source-hash bound before
    # any process. The original controller/launcher repeat their own full checks.
    lock = read_json(args.release / 'role-lock.json')
    manifest = read_json(args.release / 'sut-manifest-experiment.json')
    for artifact in [*lock['frozen_artifacts'].values(), *manifest['modules'].values()]:
        require(sha(artifact['path']) == artifact['sha256'], 'RECOVERY_ARTIFACT_DRIFT')
    if args.verify_only:
        print('RECOVERY_DEPLOYMENT_INPUTS_VERIFIED_NATIVE_NOT_RUN', flush=True)
        return
    receipt = {'schema': 1, 'entrypoint': str(Path(__file__).resolve()),
               'profile_sha256': sha(args.recovery_profile), 'money_profile_sha256': sha(args.money_profile),
               'bindings': profile, 'data': str(args.data.resolve()),
               'database': str(args.database.resolve()),
               'frozen_controller': str(Path(controller.__file__).resolve())}
    bind_receipt(args.data, receipt, args.resume_data)
    install(controller, profile)
    # Strip only this overlay's options; the base parses every remaining option.
    delegated = []
    index = 0
    while index < len(values):
        value = values[index]
        if value == '--recovery-profile': index += 2; continue
        if value.startswith('--recovery-profile='): index += 1; continue
        if value == '--verify-only': index += 1; continue
        delegated.append(value)
        index += 1
    saved = sys.argv
    try:
        sys.argv = [controller.__file__, *delegated]
        controller.main()
    finally:
        sys.argv = saved


if __name__ == '__main__':
    try:
        main()
    except RuntimeError as error:
        # Only stable, locally defined error codes; never dump commands or env.
        print('RECOVERY_WINDOW_FAILED ' + str(error), file=sys.stderr)
        raise SystemExit(1)
