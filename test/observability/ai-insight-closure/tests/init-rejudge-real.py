"""真实 INIT 原件重判：用本轮真实 Surefire XML + 真实运行退出码，交 v6 消费者判定。

背景（五轮复核 §3）：本轮 INIT 7 类 fresh 的真实结论是 BUILD FAILURE、1 个 error
（MbankAliasAppLifecycleGateTest#fullLifecycleOnSyntheticOldConfigLibrary，
H2 连接被拒：lifecycle.mv.db.mv.db 后缀重复 + File corrupted）。旧转换件按"日志里
出现类名"直接写 PASS；本脚本证明新消费者会把它判成 FAIL，且不签收任何无 release
manifest 的干净腿。

用法：
    python tests/init-rejudge-real.py [--xml-dir ...] [--log ...] [--out ...]
"""
import argparse
import io
import json
import os
import subprocess
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
MOD = os.path.abspath(os.path.join(HERE, '..'))
REPO = os.path.abspath(os.path.join(MOD, '..', '..', '..'))
AGG = os.path.join(MOD, 'leg_aggregator.py')
EMIT = os.path.join(MOD, 'leg_emitter.py')

DEFAULT_XML = os.path.join(
    REPO, 'tmp', 'test', 'maven-targets', 'observability-backend',
    'target-20261030-075329', 'surefire-reports')
DEFAULT_LOG = os.path.join(REPO, 'tmp', 'test', 'h127-1031', 'init-surefire-1031.log')
DEFAULT_OUT = os.path.join(REPO, 'tmp', 'test', 'h127-1031', 'rejudge-real')

# 本轮真实运行事实：BUILD FAILURE / Tests run: 40, Failures: 0, Errors: 1 / 13:42
REAL_EXIT = 1


def write_json(p, obj):
    os.makedirs(os.path.dirname(p), exist_ok=True)
    io.open(p, 'w', encoding='utf-8', newline='\n').write(
        json.dumps(obj, ensure_ascii=False, indent=2) + '\n')
    return p


def sha256(p):
    import hashlib
    h = hashlib.sha256()
    with open(p, 'rb') as f:
        for chunk in iter(lambda: f.read(1 << 20), b''):
            h.update(chunk)
    return h.hexdigest()


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--xml-dir', default=DEFAULT_XML)
    ap.add_argument('--log', default=DEFAULT_LOG)
    ap.add_argument('--out', default=DEFAULT_OUT)
    a = ap.parse_args()
    out = a.out
    os.makedirs(out, exist_ok=True)

    log_text = io.open(a.log, encoding='utf-8', errors='replace').read()
    assert 'BUILD FAILURE' in log_text, 'run log must record BUILD FAILURE'
    assert 'Errors: 1' in log_text, 'run log must record the single error'

    run = {'runId': 'init-surefire-20261030-075329', 'exit': REAL_EXIT,
           'kind': 'surefire', 'source': 'real-fresh-1030',
           'logPath': os.path.relpath(a.log, REPO).replace('\\', '/')}
    run_p = write_json(os.path.join(out, 'run.json'), run)

    p = subprocess.run([sys.executable, EMIT, 'init', '--xml-dir', a.xml_dir,
                        '--run-record', run_p, '--out', out],
                       capture_output=True, text=True, cwd=REPO)
    if p.returncode != 0:
        print('emit failed:', p.stdout[-500:], p.stderr[-500:])
        return 2
    emit_summary = json.loads(p.stdout.strip().splitlines()[-1])

    legs_p = os.path.join(out, 'legs.json')
    # 刻意不给 candidate manifest：无 release 身份时，干净腿也只能停在"不可签"
    ids = os.path.join(out, 'leg-ids.json')
    write_json(ids, [{'caseId': l['caseId'], 'legId': l['legId'],
                      'status': l['status'], 'detail': l['detail']}
                     for l in json.load(io.open(legs_p, encoding='utf-8'))])

    ap2 = subprocess.run([sys.executable, AGG, 'aggregate', legs_p,
                          '--out', os.path.join(out, 'agg')],
                         capture_output=True, text=True, cwd=REPO)
    doc = json.load(io.open(os.path.join(out, 'agg', 'leg-aggregation.json'),
                            encoding='utf-8'))
    stats = doc['stats']

    ini01 = ['AIC-INIT-01.red-reproduced', 'AIC-INIT-07.switch-off-no-alias',
             'AIC-INIT-09.failed-migration-not-ready']
    verdict_legs = {}
    for cid, v in doc['caseVerdicts'].items():
        if cid.startswith('AIC-INIT'):
            verdict_legs[cid] = v['verdict']

    # ---- 相 B：伪造包装——把 26 条腿改写为"PASS"包装件（父原件仍是真实 Surefire）----
    claimed = []
    fdir = os.path.join(out, 'legs-claimed')
    for l in json.load(io.open(legs_p, encoding='utf-8')):
        body = {k: v for k, v in l.items() if k != 'evidenceRefs'}
        body['status'] = 'PASS'
        body['exit'] = 0
        fp = write_json(os.path.join(fdir, '%s.%s.json' % (l['caseId'], l['legId'])), body)
        c = dict(body)
        c['evidenceRefs'] = [{'path': os.path.relpath(fp, REPO).replace('\\', '/'),
                              'sha256': sha256(fp), 'schemaVersion': 'leg-evidence/1',
                              'recordId': body['recordId']}]
        claimed.append(c)
    claimed_p = write_json(os.path.join(out, 'legs-claimed-pass.json'), claimed)
    subprocess.run([sys.executable, AGG, 'aggregate', claimed_p,
                    '--out', os.path.join(out, 'agg-claimed')],
                   capture_output=True, text=True, cwd=REPO)
    doc2 = json.load(io.open(os.path.join(out, 'agg-claimed', 'leg-aggregation.json'),
                             encoding='utf-8'))
    by_leg = {}
    for r in (doc2.get('rejects') or []):
        key = '%s.%s' % (r.get('caseId'), r.get('legId'))
        by_leg.setdefault(key, []).extend(r.get('problems') or [])

    identity_only = {'pass-without-candidate-manifest', 'PASS-without-sourceSha',
                     'PASS-without-configSha', 'PASS-without-artifactSha'}
    clean_keys = [k for k in by_leg if k not in ini01]
    clean_reasons = {x.split(':')[0] for k in clean_keys for x in by_leg[k]}

    checks = []
    checks.append(('phase A: no case signed PASS without release manifest',
                   stats['verified'] == 0 and stats['passCases'] == 0))
    checks.append(('phase A: the 3 red cases are FAIL',
                   all(verdict_legs.get(c) == 'FAIL'
                       for c in ('AIC-INIT-01', 'AIC-INIT-07', 'AIC-INIT-09'))))
    checks.append(('phase B: all 26 claimed-PASS legs rejected',
                   doc2['stats']['verified'] == 0 and len(by_leg) == 26))
    checks.append(('phase B: claimed PASS over real failing class rejected (3 legs)',
                   all(any('parent-origin-class-not-clean' in x for x in by_leg.get(k, []))
                       for k in ini01)))
    checks.append(('phase B: the 23 genuinely-clean legs blocked only by identity',
                   clean_reasons <= identity_only and len(clean_keys) == 23))

    failed = [n for n, c in checks if not c]
    print(json.dumps({
        'emit': emit_summary,
        'statsA': {k: stats[k] for k in ('verified', 'rejected', 'passCases', 'passLegs')},
        'initVerdicts': verdict_legs,
        'statsB': {k: doc2['stats'][k] for k in ('verified', 'rejected', 'passCases')},
        'redLegs': {k: by_leg.get(k) for k in ini01},
        'cleanRejectReasons': sorted(clean_reasons),
        'checks': dict(checks),
        'verdict': 'PASS' if not failed else 'FAIL: ' + '; '.join(failed),
    }, ensure_ascii=False, indent=1))
    return 0 if not failed else 1


if __name__ == '__main__':
    sys.exit(main())
