"""受控窗口的统一运行清单入口：先定 run 目录与端点，再起任何进程。

对应五轮复核 §7「正式 Owned 应给银行 SQLite、H2、日志、outbox、collector 文件和账号
都设 run 私有路径，启动后核实际生效，拒落历史源」以及 §8「窗口护栏应核端点与本 run
manifest 一致」。

用法：
    python window-run-init.py --run-id s2win-1031 --backend-url http://127.0.0.1:19090
    python window-run-init.py --run-id ... --check      # 只校验，不写
"""
import argparse
import json
import os
import sys
import time

REPO = os.path.abspath(os.path.join(os.path.dirname(__file__), '..', '..', '..'))
TMP = os.path.join(REPO, 'tmp', 'test')


def rel(p):
    return os.path.relpath(p, REPO).replace('\\', '/')


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--run-id', required=True)
    ap.add_argument('--backend-url', default='http://127.0.0.1:19090')
    ap.add_argument('--backend-port', type=int, default=19090)
    ap.add_argument('--management-port', type=int, default=19092)
    ap.add_argument('--collector-http', default='http://127.0.0.1:14318')
    ap.add_argument('--collector-grpc', default='http://127.0.0.1:14317')
    ap.add_argument('--collector-self', default='http://127.0.0.1:18887')
    ap.add_argument('--db-name', default=None)
    ap.add_argument('--check', action='store_true')
    args = ap.parse_args()

    run_dir = os.path.join(TMP, args.run_id)
    db_name = args.db_name or args.run_id.replace('-', '_')
    bank_dir = os.path.join(run_dir, 'bank')
    obs_dir = os.path.join(run_dir, 'obs')
    log_dir = os.path.join(run_dir, 'logs')
    ev_dir = os.path.join(run_dir, 'evidence')

    manifest = {
        'schemaVersion': 'run-manifest/1',
        'runId': args.run_id,
        'createdAt': time.strftime('%Y-%m-%dT%H:%M:%S%z'),
        'runDir': rel(run_dir),
        'backend': {
            'baseUrl': args.backend_url,
            'port': args.backend_port,
            'managementPort': args.management_port,
            'dbDir': rel(obs_dir),
            'dbName': db_name,
            'dbFile': rel(os.path.join(obs_dir, db_name + '.mv.db')),
        },
        'collector': {
            'otlpHttp': args.collector_http,
            'otlpGrpc': args.collector_grpc,
            'selfTelemetry': args.collector_self,
            'configDir': rel(obs_dir),
        },
        'bank': {
            'dir': rel(bank_dir),
            'sqlite': rel(os.path.join(bank_dir, 'memory.db')),
            'log': rel(os.path.join(bank_dir, 'bank-app.log')),
            'outboxTable': 'session_outbox',
        },
        'logs': rel(log_dir),
        'evidence': rel(ev_dir),
        'isolation': {
            'repoDataDirForbidden': True,
            'rule': '银行 SQLite / H2 / 日志 / outbox / collector 文件都必须在本 run 目录内；'
                    '指向 data/ 历史库的启动一律拒绝',
        },
    }

    if args.check:
        print(json.dumps({'verdict': 'CHECK', 'manifest': manifest}, ensure_ascii=False))
        return 0

    manifest_path = os.path.join(run_dir, 'run-manifest.json')
    if os.path.isfile(manifest_path):
        old = json.load(open(manifest_path, encoding='utf-8'))
        if old.get('runId') == args.run_id:
            print(json.dumps({'verdict': 'REFUSED',
                              'problems': ['run-dir-already-initialized:%s' % rel(manifest_path)]},
                             ensure_ascii=False))
            return 2
    for d in (bank_dir, obs_dir, log_dir, ev_dir):
        os.makedirs(d, exist_ok=True)
    with open(manifest_path, 'w', encoding='utf-8', newline='\n') as fh:
        json.dump(manifest, fh, ensure_ascii=False, indent=2)
    print(json.dumps({'verdict': 'INITIALIZED', 'manifest': rel(manifest_path),
                      'backend': manifest['backend']['baseUrl'],
                      'collector': manifest['collector']['otlpHttp'],
                      'bankSqlite': manifest['bank']['sqlite']}, ensure_ascii=False))
    return 0


if __name__ == '__main__':
    sys.exit(main())
