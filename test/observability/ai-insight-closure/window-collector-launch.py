"""受控窗口的 collector 启动入口：配置与环境全部绑定到本 run 目录。

为什么单独一个入口（五轮复核 §7）：上一轮 collector 用的是仓库根
`observability/` 下的默认配置文件，导出的 otel-*.json 落在共享目录里，导致
"本轮采集"与"历史采集"混在一起，L8 无法分账。这里强制：

- 配置必须是 `collector-isolated.yaml`（端点 14317/14318、落盘走 `${env:AIC_EVIDENCE_DIR}`）；
- `AIC_EVIDENCE_DIR` 必须在本 run 目录内；
- `AIC_BACKEND_ENDPOINT` 必须与本 run manifest 的 `backend.baseUrl` 一致；
- 启动后核 14318/14317 真的在监听，并把 argv/pid/落盘目录写进 ledger。

用法：
    python window-collector-launch.py --run-dir tmp/test/h127-1031-win1 [--check-only]
"""
import argparse
import io
import json
import os
import subprocess
import sys
import time
import urllib.error
import urllib.request

REPO = os.path.abspath(os.path.join(os.path.dirname(__file__), '..', '..', '..'))
EXE = os.path.join(REPO, 'observability', 'otelcol-contrib.exe')
CFG = os.path.join(REPO, 'test', 'observability', 'ai-insight-closure',
                   'collector-isolated.yaml')
OPENER = urllib.request.build_opener(urllib.request.ProxyHandler({}))


def rel(p):
    return os.path.relpath(p, REPO).replace('\\', '/') if p else p


def inside(path, root):
    p = os.path.normcase(os.path.abspath(path))
    r = os.path.normcase(os.path.abspath(root))
    return p == r or p.startswith(r + os.sep)


def listening(port):
    """端口活性用 TCP 连接判定：14317 是 gRPC，用 HTTP GET 探会恒假。"""
    import socket
    try:
        with socket.create_connection(('127.0.0.1', port), timeout=2):
            return True
    except OSError:
        return False


def health_ready(port):
    """health_check 扩展在 19565；存在即代表 collector 自报 ready。"""
    try:
        with OPENER.open('http://127.0.0.1:%d/' % port, timeout=2) as r:
            return r.status == 200
    except Exception:  # noqa: BLE001
        return False


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--run-dir', required=True)
    ap.add_argument('--check-only', action='store_true')
    ap.add_argument('--token-file', default=None,
                    help='ingest 令牌文件（默认 <run>/credentials/ingest-token.txt）')
    ap.add_argument('--hold-seconds', type=int, default=0,
                    help='启动成功后原地保持的秒数；0=立即退出（子进程会被回收）')
    ap.add_argument('--wait-seconds', type=int, default=60)
    a = ap.parse_args()

    run_dir = os.path.abspath(a.run_dir)
    ev_dir = os.path.join(run_dir, 'evidence')
    log_path = os.path.join(run_dir, 'logs', 'collector.log')
    ledger = os.path.join(run_dir, 'logs', 'pid-ledger.jsonl')
    manifest_path = os.path.join(run_dir, 'run-manifest.json')

    token_file = a.token_file or os.path.join(run_dir, 'credentials', 'ingest-token.txt')
    token = ''
    problems = []
    if os.path.isfile(token_file):
        token = io.open(token_file, encoding='utf-8').read().strip()
    if not token:
        # 导出器配置里是 `Authorization: Bearer ${env:OBS_INGEST_TOKEN}`；
        # 空值会被后端判 Unauthenticated，而且 collector 侧表现为"永久错误、直接丢数据"，
        # L8 只会看到 sent=0/failed 暴涨，很难反推到"令牌没注入"。这里直接拒绝启动。
        problems.append('ingest-token-missing-or-empty:%s'
                        % os.path.relpath(token_file, REPO).replace('\\', '/'))
    if not os.path.isfile(manifest_path):
        problems.append('run-manifest-missing')
        manifest = {}
    else:
        manifest = json.load(open(manifest_path, encoding='utf-8'))
    if not os.path.isfile(EXE):
        problems.append('collector-binary-missing:%s' % rel(EXE))
    if not os.path.isfile(CFG):
        problems.append('collector-config-missing:%s' % rel(CFG))
    if not inside(ev_dir, run_dir):
        problems.append('evidence-dir-not-in-run-dir')
    backend = (manifest.get('backend') or {}).get('baseUrl')
    if not backend:
        problems.append('run-manifest-missing-backend')

    plan = {
        'runId': manifest.get('runId') or os.path.basename(run_dir),
        'exe': rel(EXE), 'config': rel(CFG),
        'evidenceDir': rel(ev_dir), 'log': rel(log_path),
        'backendEndpoint': backend,
        'tokenInjected': bool(token),
        'otlpHttp': (manifest.get('collector') or {}).get('otlpHttp'),
        'otlpGrpc': (manifest.get('collector') or {}).get('otlpGrpc'),
        'problems': problems,
    }
    if problems:
        print(json.dumps({'verdict': 'REFUSED', 'plan': plan}, ensure_ascii=False))
        return 2
    if a.check_only:
        print(json.dumps({'verdict': 'CHECK-ONLY-OK', 'plan': plan}, ensure_ascii=False))
        return 0

    os.makedirs(ev_dir, exist_ok=True)
    os.makedirs(os.path.dirname(log_path), exist_ok=True)
    env = dict(os.environ)
    env['AIC_EVIDENCE_DIR'] = ev_dir
    env['AIC_BACKEND_ENDPOINT'] = backend
    env['OBS_INGEST_TOKEN'] = token
    for k in ('HTTP_PROXY', 'HTTPS_PROXY', 'http_proxy', 'https_proxy',
              'ALL_PROXY', 'all_proxy'):
        env.pop(k, None)
    env['NO_PROXY'] = '*'
    env['no_proxy'] = '*'

    cmd = [EXE, '--config', CFG]
    out = open(log_path, 'a', encoding='utf-8')
    proc = subprocess.Popen(cmd, cwd=REPO, env=env, stdout=out, stderr=subprocess.STDOUT,
                            creationflags=getattr(subprocess, 'CREATE_NEW_PROCESS_GROUP', 0))
    with open(ledger, 'a', encoding='utf-8', newline='\n') as fh:
        fh.write(json.dumps({'event': 'collector-start', 'pid': proc.pid,
                             'createdAt': time.strftime('%Y-%m-%dT%H:%M:%S%z'),
                             'argv': cmd, 'runId': plan['runId'],
                             'evidenceDir': plan['evidenceDir'],
                             'backendEndpoint': backend,
                             'requestedBy': 'window-collector-launch'},
                            ensure_ascii=False) + '\n')

    ports = [14318, 14317]
    up = False
    deadline = time.time() + a.wait_seconds
    while time.time() < deadline:
        if all(listening(p) for p in ports):
            up = True
            break
        if proc.poll() is not None:
            break
        time.sleep(1)
    print(json.dumps({'verdict': 'UP' if up else 'NOT_UP', 'pid': proc.pid,
                      'ports': ports, 'selfHealth': health_ready(19565),
                      'log': plan['log'],
                      'evidenceDir': plan['evidenceDir']}, ensure_ascii=False))
    if up and getattr(a, 'hold_seconds', 0):
        # 常驻托管：让子进程在本次任务存活期内不被回收（L8/L7 取证期间必须在跑）
        try:
            time.sleep(a.hold_seconds)
        except KeyboardInterrupt:
            pass
    return 0 if up else 3


if __name__ == '__main__':
    sys.exit(main())
