"""受控窗口常驻编排：一条命令把 collector / 后端 / 银行起在本 run 私有目录里，并**保持存活**。

为什么需要常驻（本机实测规律）：本工具会话里派生给「后台任务」的进程，会在该任务结束时
被连带回收（PowerShell 会话结束回收子进程的同一条规律）。上一轮把后端与 collector 放在
两个短任务里，任务一结束 java.exe 就消失，端口只剩 TIME_WAIT。因此窗口必须由一个
常驻父进程托管整条进程树，测试步骤再作为独立进程去打它。

用法：
    python window-services.py --run-dir tmp/test/h127-1031-win1 --hold-seconds 5400
    python window-services.py --run-dir ... --probe-only     # 只核健康，不起进程

产物：<run>/logs/window-services.json（逐阶段结果）+ <run>/logs/window-services.stdout
"""
import argparse
import json
import os
import socket
import subprocess
import sys
import time
import urllib.error
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.abspath(os.path.join(HERE, '..', '..', '..'))
OPENER = urllib.request.build_opener(urllib.request.ProxyHandler({}))


def port_open(port):
    try:
        with socket.create_connection(('127.0.0.1', port), timeout=2):
            return True
    except OSError:
        return False


def health(url, timeout=3):
    try:
        with OPENER.open(url, timeout=timeout) as r:
            return r.status
    except urllib.error.HTTPError as e:
        return e.code
    except Exception:  # noqa: BLE001
        return None


def run(cmd, log_path, timeout=600):
    os.makedirs(os.path.dirname(log_path), exist_ok=True)
    t0 = time.time()
    with open(log_path, 'w', encoding='utf-8', newline='\n') as fh:
        fh.write('$ ' + ' '.join(cmd) + '\n')
        fh.flush()
        try:
            p = subprocess.run(cmd, cwd=REPO, stdout=fh, stderr=subprocess.STDOUT,
                               timeout=timeout)
            rc = p.returncode
        except subprocess.TimeoutExpired:
            rc = -9
            fh.write('\n[TIMEOUT] %ds\n' % timeout)
    return {'cmd': cmd, 'exit': rc, 'seconds': round(time.time() - t0, 1),
            'log': os.path.relpath(log_path, REPO).replace('\\', '/')}


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--run-dir', required=True)
    ap.add_argument('--hold-seconds', type=int, default=5400)
    ap.add_argument('--probe-only', action='store_true')
    ap.add_argument('--skip-collector', action='store_true')
    ap.add_argument('--skip-bank', action='store_true')
    a = ap.parse_args()

    run_dir = os.path.abspath(a.run_dir)
    logs = os.path.join(run_dir, 'logs')
    ev = os.path.join(run_dir, 'evidence')
    os.makedirs(logs, exist_ok=True)
    token = os.path.join(run_dir, 'credentials', 'ingest-token.txt')
    report_path = os.path.join(logs, 'window-services.json')
    report = {'runDir': os.path.relpath(run_dir, REPO).replace('\\', '/'),
              'startedAt': time.strftime('%Y-%m-%dT%H:%M:%S%z'), 'stages': []}

    def probe():
        return {'api19090': health('http://127.0.0.1:19090/actuator/health'),
                'mgmt19092': health('http://127.0.0.1:19092/actuator/health'),
                'bank8080': health('http://127.0.0.1:8080/actuator/health'),
                'otlp14318': port_open(14318), 'otlp14317': port_open(14317),
                'ui8765': health('http://127.0.0.1:8765/')}

    if a.probe_only:
        print(json.dumps({'probe': probe()}, ensure_ascii=False))
        return 0

    # 1) collector
    if not a.skip_collector:
        if port_open(14318) and port_open(14317):
            report['stages'].append({'stage': 'collector', 'skipped': 'already-listening'})
        else:
            r = run([sys.executable, os.path.join(HERE, 'window-collector-launch.py'),
                     '--run-dir', run_dir, '--wait-seconds', '60'],
                    os.path.join(logs, 'stage-collector.log'))
            report['stages'].append(dict(r, stage='collector'))

    # 2) backend
    # 注意：19090/actuator/health 需要鉴权（无凭据是 401），不能拿 200 当"已启动"，
    # 否则每次重启编排都会误判成"后端没起"并去抢已被占用的端口。用端口活性判定。
    if not port_open(19090):
        jar = os.environ.get('AIC_BACKEND_JAR')
        if not jar:
            report['stages'].append({'stage': 'backend', 'error': 'AIC_BACKEND_JAR not set'})
            print(json.dumps(report, ensure_ascii=False, indent=1))
            return 2
        r = run([sys.executable, os.path.join(HERE, 'window-backend-launch.py'),
                 '--jar', jar, '--run-id', os.path.basename(run_dir),
                 '--db-dir', os.path.join(run_dir, 'obs'),
                 '--db-name', os.path.basename(run_dir).replace('-', '_'),
                 '--port', '19090', '--mgmt-port', '19092',
                 '--evidence-dir', ev, '--ingest-token-file', token,
                 '--wait-seconds', '420'],
                os.path.join(logs, 'stage-backend.log'), timeout=600)
        report['stages'].append(dict(r, stage='backend'))
    else:
        report['stages'].append({'stage': 'backend', 'skipped': 'already-up'})

    # 3) bank（仓库真实启动方式：根 mvnw spring-boot:run）
    if not a.skip_bank:
        if port_open(8080):
            report['stages'].append({'stage': 'bank', 'skipped': 'already-up'})
        else:
            r = run([sys.executable, os.path.join(HERE, 'window-bank-launch.py'),
                     '--run-dir', run_dir, '--backend-url', 'http://127.0.0.1:19090',
                     '--ingest-token-file', token, '--port', '8080',
                     '--mode', 'spring-boot:run'],
                    os.path.join(logs, 'stage-bank.log'), timeout=900)
            report['stages'].append(dict(r, stage='bank'))

    report['probeAfterStart'] = probe()
    with open(report_path, 'w', encoding='utf-8', newline='\n') as fh:
        json.dump(report, fh, ensure_ascii=False, indent=2)
    print(json.dumps({'report': os.path.relpath(report_path, REPO).replace('\\', '/'),
                      'probe': report['probeAfterStart']}, ensure_ascii=False))

    # 4) 常驻托管：进程树随本进程一起存活
    deadline = time.time() + a.hold_seconds
    stop_file = os.path.join(logs, 'window.stop')
    while time.time() < deadline:
        if os.path.isfile(stop_file):
            break
        time.sleep(15)
        try:
            with open(report_path, 'r', encoding='utf-8') as fh:
                rep = json.load(fh)
            rep['lastProbe'] = probe()
            rep['lastProbeAt'] = time.strftime('%Y-%m-%dT%H:%M:%S%z')
            with open(report_path, 'w', encoding='utf-8', newline='\n') as fh:
                json.dump(rep, fh, ensure_ascii=False, indent=2)
        except Exception:  # noqa: BLE001
            pass
    print('[hold] released at %s' % time.strftime('%Y-%m-%dT%H:%M:%S%z'))
    return 0


if __name__ == '__main__':
    sys.exit(main())
