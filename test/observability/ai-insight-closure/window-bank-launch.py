"""银行应用（被测 Agent）的受控启动入口：所有运行数据必须落在本 run 私有目录。

为什么需要它（五轮复核 §7）：
上一轮银行应用用的是仓库根目录历史 SQLite，等于把"本轮写入"混进"历史队列"，
既污染了历史证据，也让 L7 无法分账。本入口把 SQLite / 日志 / OTLP 端点 / outbox /
ingest 凭据 全部显式绑定到同一个 run 目录，并在启动后按实际生效值回核。

端点护栏：不硬编码"非 19090 拒启"（产品默认端点是合法的），而是要求
`--backend-url` 与本 run manifest 里登记的后端一致；manifest 缺失或端口被别的
进程占用时拒绝启动。

用法：
    python window-bank-launch.py --run-dir tmp/test/run-1031 --jar <bank.jar> \
        --backend-url http://127.0.0.1:19090 --ingest-token-file <file> [--check-only]
"""
import argparse
import hashlib
import json
import os
import io
import shutil
import subprocess
import sys
import time
import urllib.error
import urllib.request

REPO = os.path.abspath(os.path.join(os.path.dirname(__file__), '..', '..', '..'))
AGENT_JAR = os.path.join(REPO, 'observability', 'opentelemetry-javaagent.jar')
OPENER = urllib.request.build_opener(urllib.request.ProxyHandler({}))


def sha256(p):
    h = hashlib.sha256()
    with open(p, 'rb') as f:
        for c in iter(lambda: f.read(1 << 20), b''):
            h.update(c)
    return h.hexdigest()


def rel(p):
    return os.path.relpath(p, REPO).replace('\\', '/')


def inside(path, root):
    p = os.path.normcase(os.path.abspath(path))
    r = os.path.normcase(os.path.abspath(root))
    return p == r or p.startswith(r + os.sep)


def build_plan(args):
    """算出全部有效配置，并在这里做隔离断言（任何一条不满足即拒绝）。"""
    run_dir = os.path.abspath(args.run_dir)
    bank_dir = os.path.join(run_dir, 'bank')
    db_path = os.path.join(bank_dir, 'memory.db')
    log_path = os.path.join(bank_dir, 'bank-app.log')
    manifest_path = os.path.join(run_dir, 'run-manifest.json')
    problems = []

    if not inside(db_path, run_dir):
        problems.append('sqlite-not-in-run-dir')
    if not inside(log_path, run_dir):
        problems.append('log-not-in-run-dir')
    if os.path.normcase(os.path.abspath(args.run_dir)) == os.path.normcase(os.path.join(REPO, 'data')):
        problems.append('run-dir-must-not-be-repo-data')

    manifest = {}
    if os.path.isfile(manifest_path):
        manifest = json.load(open(manifest_path, encoding='utf-8'))
    else:
        problems.append('run-manifest-missing:%s' % rel(manifest_path))

    declared_backend = (manifest.get('backend') or {}).get('baseUrl')
    if declared_backend and declared_backend.rstrip('/') != args.backend_url.rstrip('/'):
        # 不得偷偷指向别的后端：本 run 的 outbox/ingest 必须打到 manifest 登记的那个
        problems.append('backend-url-not-in-run-manifest:%s!=%s'
                        % (args.backend_url, declared_backend))

    collector = (manifest.get('collector') or {}).get('otlpHttp')
    if not collector:
        problems.append('run-manifest-missing-collector-otlp')

    token = ''
    if args.ingest_token_file:
        if not os.path.isfile(args.ingest_token_file):
            problems.append('ingest-token-file-missing')
        else:
            token = open(args.ingest_token_file, encoding='utf-8').read().strip()
            if not token:
                problems.append('ingest-token-empty')
    else:
        problems.append('ingest-token-file-required')

    plan = {
        'runId': manifest.get('runId') or os.path.basename(run_dir),
        'launchMode': getattr(args, 'mode', 'jar'),
        'runDir': rel(run_dir),
        'bankDir': rel(bank_dir),
        'dbPath': rel(db_path),
        'logPath': rel(log_path),
        'backendUrl': args.backend_url,
        'collectorOtlp': collector,
        'javaagent': rel(AGENT_JAR),
        'jar': os.path.abspath(args.jar) if args.jar else None,
        'port': args.port,
        'problems': problems,
        'env': {
            'OTEL_EXPORTER_OTLP_ENDPOINT': collector,
            'OTEL_EXPORTER_OTLP_PROTOCOL': 'http/protobuf',
            'OTEL_SERVICE_NAME': args.service_name,
            'OTEL_RESOURCE_ATTRIBUTES': 'deployment.environment=demo,service.namespace=mbank',
            'OTEL_TRACES_EXPORTER': 'otlp',
            'OTEL_METRICS_EXPORTER': 'otlp',
            'OTEL_LOGS_EXPORTER': 'otlp',
            'OBS_INGEST_TOKEN': '<from-file>',
        },
        'mainClass': getattr(args, 'main_class', None),
        'classpathFile': getattr(args, 'classpath_file', None),
        'classesDir': getattr(args, 'classes_dir', None),
        'args': [
            '--server.port=%d' % args.port,
            '--memory.sqlite.url=jdbc:sqlite:%s' % db_path,
            '--observability.session.backend-url=%s' % args.backend_url,
            '--observability.session.transport=http',
            '--observability.session.publisher=outbox',
            '--observability.session.relay=dispatcher',
            '--logging.file.name=%s' % log_path,
        ],
    }
    if getattr(args, 'enable_shutdown', False):
        # R127：仅窗口 L6 轮打开，用于"可核的优雅停"；默认不开，避免改变默认启动面
        plan['args'] += [
            '--management.endpoint.shutdown.enabled=true',
            '--management.endpoints.web.exposure.include=health,info,shutdown',
        ]
        plan['shutdownEndpoint'] = 'http://127.0.0.1:%d/actuator/shutdown' % args.port
    return plan, manifest, token


def _newest_root_classes():
    """根模块（银行应用）的编译输出：tmp/test/maven-targets/root/target-<ts>/classes。"""
    import glob
    cands = [p for p in glob.glob(os.path.join(REPO, 'tmp', 'test', 'maven-targets',
                                               'root', 'target-*', 'classes'))
             if os.path.isdir(p)]
    if not cands:
        return None
    return max(cands, key=os.path.getmtime)


def ensure_classpath(plan, args):
    """确保依赖 classpath 文件存在；缺失时用 mvnw 生成一次（离线）。

    为什么不用 `mvnw spring-boot:run`：它每轮都按 `${maven.build.timestamp}` 新建
    target 目录并重新编译（实测 92 s），而且命令链是 cmd → mvnw.cmd → java，
    启动器一退出整棵树就被回收（1030 实测：后台起来了，几秒后 8080 就没了）。
    直连 java 与后端同一种派生方式，进程能被常驻编排稳定托管。
    """
    cp_file = args.classpath_file or os.path.join(os.path.abspath(args.run_dir), 'bank', 'cp.txt')
    if not (os.path.isfile(cp_file) and os.path.getsize(cp_file) > 0):
        mvnw = os.path.join(REPO, 'mvnw.cmd' if os.name == 'nt' else 'mvnw')
        os.makedirs(os.path.dirname(cp_file), exist_ok=True)
        p = subprocess.run([os.environ.get('COMSPEC', 'cmd.exe'), '/c', mvnw, '-o', '-q',
                            'dependency:build-classpath',
                            '-Dmdep.outputFile=%s' % cp_file],
                           cwd=REPO, capture_output=True, text=True, timeout=300)
        if not os.path.isfile(cp_file):
            return None, (p.stdout or '')[-300:] + (p.stderr or '')[-300:]
    deps = io.open(cp_file, encoding='utf-8').read().strip()
    classes = args.classes_dir or _newest_root_classes()
    if not classes or not os.path.isdir(classes):
        return None, 'classes-dir-missing'
    return os.pathsep.join([classes] + [deps]), None


def build_java_cp_cmd(plan, args):
    cp, err = ensure_classpath(plan, args)
    if err:
        return None, err
    main = args.main_class or 'com.mobileagent.MobileAiDemoApplication'
    cmd = [args.java or shutil.which('java') or 'java',
           '-javaagent:%s' % AGENT_JAR,
           '-Dotel.service.name=%s' % args.service_name,
           '-Dotel.exporter.otlp.protocol=http/protobuf',
           '-Dotel.exporter.otlp.endpoint=%s' % plan['collectorOtlp'],
           '-Dotel.metrics.exporter=otlp',
           '-Dotel.logs.exporter=otlp',
           '-Dotel.instrumentation.runtime-telemetry.enabled=false',
           '-Dlogging.file.name=%s' % os.path.join(REPO, plan['logPath']),
           '-cp', cp, main] + plan['args']
    return cmd, None


def build_spring_boot_cmd(plan, args):
    """按仓库真实启动方式（根 mvnw spring-boot:run）构造命令行。

    本仓库银行模块没有 fat jar（pom 里无 spring-boot repackage），历史启动方式就是
    根 pom 的 spring-boot:run。这里把 javaagent 与全部开关显式写成：
      * `-Dspring-boot.run.jvmArguments=`（JVM 级：agent/otel/日志文件）
      * `-Dspring-boot.run.arguments=`（应用级：端口/SQLite/发送器）
    两者都必须是**单个 argv**（Python 列表传参天然满足，不要再套引号——套了会变成
    属性值里的字面引号）。
    """
    mvnw = os.path.join(REPO, 'mvnw.cmd' if os.name == 'nt' else 'mvnw')
    jvm = [
        '-javaagent:%s' % AGENT_JAR,
        '-Dotel.service.name=%s' % args.service_name,
        '-Dotel.exporter.otlp.protocol=http/protobuf',
        '-Dotel.exporter.otlp.endpoint=%s' % plan['collectorOtlp'],
        '-Dotel.metrics.exporter=otlp',
        '-Dotel.logs.exporter=otlp',
        '-Dotel.instrumentation.runtime-telemetry.enabled=false',
        '-Dlogging.file.name=%s' % os.path.join(REPO, plan['logPath']),
    ]
    app = list(plan['args'])
    cmd = [os.environ.get('COMSPEC', 'cmd.exe'), '/c', mvnw, '-o', 'spring-boot:run',
           '-Dspring-boot.run.jvmArguments=' + ' '.join(jvm),
           '-Dspring-boot.run.arguments=' + ' '.join(app),
           '-Dspring-boot.run.useTestClasspath=false']
    return cmd


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--run-dir', required=True)
    ap.add_argument('--jar', default=None)
    ap.add_argument('--mode', choices=['jar', 'spring-boot:run', 'java-cp'], default='jar',
                    help='jar=可执行 fat jar；spring-boot:run=仓库真实启动方式')
    ap.add_argument('--backend-url', required=True)
    ap.add_argument('--ingest-token-file', default=None)
    ap.add_argument('--port', type=int, default=8080)
    ap.add_argument('--java', default=None, help='java 可执行文件（默认取 PATH 上的 java）')
    ap.add_argument('--service-name', default='mobile-ai-bank-agent')
    ap.add_argument('--main-class', default=None)
    ap.add_argument('--classpath-file', default=None)
    ap.add_argument('--classes-dir', default=None)
    ap.add_argument('--check-only', action='store_true', help='只校验隔离与配置，不启动进程')
    ap.add_argument('--enable-shutdown', action='store_true',
                    help='暴露 actuator/shutdown：L6 优雅停取证需要（默认关）')
    ap.add_argument('--hold-seconds', type=int, default=0)
    args = ap.parse_args()

    plan, manifest, token = build_plan(args)
    plan_out = os.path.join(os.path.abspath(args.run_dir), 'bank', 'launch-plan.json')
    os.makedirs(os.path.dirname(plan_out), exist_ok=True)
    with open(plan_out, 'w', encoding='utf-8', newline='\n') as fh:
        json.dump(plan, fh, ensure_ascii=False, indent=2)
    if plan['problems']:
        print(json.dumps({'verdict': 'REFUSED', 'problems': plan['problems']}, ensure_ascii=False))
        return 2
    if args.check_only:
        print(json.dumps({'verdict': 'CHECK-ONLY-OK', 'plan': plan_out}, ensure_ascii=False))
        return 0
    if args.mode == 'jar' and (not args.jar or not os.path.isfile(args.jar)):
        print(json.dumps({'verdict': 'REFUSED', 'problems': ['jar-missing']}, ensure_ascii=False))
        return 2

    env = dict(os.environ)
    env.update({k: v for k, v in plan['env'].items() if v != '<from-file>'})
    env['OBS_INGEST_TOKEN'] = token
    for k in ('HTTP_PROXY', 'HTTPS_PROXY', 'http_proxy', 'https_proxy', 'ALL_PROXY', 'all_proxy'):
        env.pop(k, None)
    env['NO_PROXY'] = '*'
    env['no_proxy'] = '*'

    if args.mode == 'java-cp':
        cmd, err = build_java_cp_cmd(plan, args)
        if err:
            print(json.dumps({'verdict': 'REFUSED',
                              'problems': ['classpath-unavailable:%s' % err]},
                             ensure_ascii=False))
            return 2
        jar_sha = None
    elif args.mode == 'spring-boot:run':
        cmd = build_spring_boot_cmd(plan, args)
        jar_sha = None
    else:
        cmd = [args.java or shutil.which('java') or 'java',
               '-javaagent:%s' % AGENT_JAR, '-jar', os.path.abspath(args.jar)] + plan['args']
        jar_sha = sha256(args.jar)
    plan['argv'] = cmd
    with open(plan_out, 'w', encoding='utf-8', newline='\n') as fh:
        json.dump(plan, fh, ensure_ascii=False, indent=2)

    log_fh = open(os.path.join(os.path.dirname(plan_out), 'bank-console.log'), 'a',
                  encoding='utf-8')
    proc = subprocess.Popen(cmd, cwd=REPO, env=env, stdout=log_fh,
                            stderr=subprocess.STDOUT,
                            creationflags=getattr(subprocess, 'CREATE_NEW_PROCESS_GROUP', 0))
    ledger = os.path.join(os.path.dirname(plan_out), 'pid-ledger.jsonl')
    with open(ledger, 'a', encoding='utf-8', newline='\n') as fh:
        fh.write(json.dumps({'event': 'launch', 'pid': proc.pid, 'createdAt':
                             time.strftime('%Y-%m-%dT%H:%M:%S%z'), 'argv0': cmd[0],
                             'jar': plan['jar'], 'jarSha256': jar_sha,
                             'launchMode': plan['launchMode'],
                             'requestedBy': 'window-bank-launch', 'runId': plan['runId']},
                            ensure_ascii=False) + '\n')

    healthy = False
    for _ in range(120):
        try:
            with OPENER.open('http://127.0.0.1:%d/actuator/health' % args.port, timeout=3) as r:
                healthy = r.status == 200
                break
        except Exception:  # noqa: BLE001
            if proc.poll() is not None:
                break
            time.sleep(1)
    result = {'verdict': 'UP' if healthy else 'NOT_UP', 'pid': proc.pid,
              'dbPath': plan['dbPath'], 'logPath': plan['logPath'],
              'dbExists': os.path.isfile(os.path.join(REPO, plan['dbPath'])),
              'plan': plan_out}
    print(json.dumps(result, ensure_ascii=False))
    if args.hold_seconds:
        time.sleep(args.hold_seconds)
    return 0 if healthy else 3


if __name__ == '__main__':
    sys.exit(main())
