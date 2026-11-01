"""端到端正控：Surefire XML → leg_emitter → 正式聚合 CLI → 26 条 INIT 腿可被重判为 PASS。

同时是负控：把其中一类改成 1 个 failure 后，同一链路必须给出 FAIL（而不是 26 条全绿）。
"""
import hashlib
import io
import json
import os
import shutil
import subprocess
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
MOD = os.path.join(HERE, '..')
REPO = os.path.abspath(os.path.join(MOD, '..', '..', '..'))
AGG = os.path.join(MOD, 'leg_aggregator.py')
EMIT = os.path.join(MOD, 'leg_emitter.py')
MAP = os.path.join(MOD, 'init-leg-map.json')


def sha(p):
    h = hashlib.sha256()
    with open(p, 'rb') as f:
        for c in iter(lambda: f.read(1 << 20), b''):
            h.update(c)
    return h.hexdigest()


def write(p, obj):
    os.makedirs(os.path.dirname(p), exist_ok=True)
    io.open(p, 'w', encoding='utf-8', newline='\n').write(
        json.dumps(obj, ensure_ascii=False, indent=2) + '\n')
    return p, sha(p)


def write_surefire(d, cls, tests, failures):
    cases = []
    for i in range(tests):
        name = 'm%d' % i
        if i < failures:
            cases.append('<testcase name="%s" classname="%s"><failure message="boom"/></testcase>'
                         % (name, cls))
        else:
            cases.append('<testcase name="%s" classname="%s"/>' % (name, cls))
    xml = ('<testsuite name="%s" tests="%d" failures="%d" errors="0" skipped="0">%s</testsuite>'
           % (cls, tests, failures, ''.join(cases)))
    io.open(os.path.join(d, 'TEST-%s.xml' % cls), 'w', encoding='utf-8').write(xml)


def run_case(name, failing_cls=None, run_exit=None):
    base = os.path.join(REPO, 'tmp', 'test', 'h127-1031', 'e2e', name)
    if os.path.isdir(base):
        shutil.rmtree(base)
    xml_dir = os.path.join(base, 'surefire')
    os.makedirs(xml_dir)
    mapping = json.load(io.open(MAP, encoding='utf-8'))
    for cls in mapping['classes']:
        write_surefire(xml_dir, cls, 3, 1 if cls == failing_cls else 0)

    art, art_sha = write(os.path.join(base, 'artifact.json'), {'k': 'a'})
    src, src_sha = write(os.path.join(base, 'source.json'), {'k': 's'})
    cfg, cfg_sha = write(os.path.join(base, 'config.json'), {'k': 'c'})
    if run_exit is None:
        run_exit = 1 if failing_cls else 0
    run = {'runId': 'e2e-' + name, 'exit': run_exit,
           'artifactSha': art_sha, 'configSha': cfg_sha, 'sourceSha': src_sha}
    run_p, _ = write(os.path.join(base, 'run.json'), run)

    proc = subprocess.run([sys.executable, EMIT, 'init', '--xml-dir', xml_dir,
                           '--run-record', run_p, '--out', base],
                          capture_output=True, text=True, cwd=REPO)
    if proc.returncode != 0:
        print('emit failed:', proc.stdout[-400:], proc.stderr[-400:])
        return None
    legs = json.load(io.open(os.path.join(base, 'legs.json'), encoding='utf-8'))
    # evidenceRefs 由 emitter.materialize 产出；这里只补候选绑定字段（不改 runId/exit）
    for leg in legs:
        leg.update({'sourceSha': src_sha, 'sourcePath': os.path.relpath(src, REPO).replace('\\', '/'),
                    'artifactSha': art_sha, 'artifactPath': os.path.relpath(art, REPO).replace('\\', '/'),
                    'configSha': cfg_sha, 'configPath': os.path.relpath(cfg, REPO).replace('\\', '/')})
    assert all(leg.get('evidenceRefs') for leg in legs), 'emitter must materialize evidenceRefs'
    legs_p, _ = write(os.path.join(base, 'legs-wrapped.json'), legs)
    cand = {'runId': run['runId'], 'releaseId': 'e2e',
            'source': {'path': os.path.relpath(src, REPO).replace('\\', '/'), 'sha256': src_sha},
            'config': {'path': os.path.relpath(cfg, REPO).replace('\\', '/'), 'sha256': cfg_sha},
            'artifact': {'path': os.path.relpath(art, REPO).replace('\\', '/'), 'sha256': art_sha}}
    cand_p, _ = write(os.path.join(base, 'candidate.json'), cand)

    ap = subprocess.run([sys.executable, AGG, 'aggregate', legs_p, '--candidate', cand_p,
                         '--out', os.path.join(base, 'agg')],
                        capture_output=True, text=True, cwd=REPO)
    doc = json.load(io.open(os.path.join(base, 'agg', 'leg-aggregation.json'), encoding='utf-8'))
    stats = doc['stats']
    init_pass = sorted(k for k, v in doc['caseVerdicts'].items()
                       if k.startswith('AIC-INIT') and v['verdict'] == 'PASS')
    init_other = {k: v['verdict'] for k, v in doc['caseVerdicts'].items()
                  if k.startswith('AIC-INIT') and v['verdict'] != 'PASS'}
    return {'cliExit': ap.returncode, 'verified': stats['verified'],
            'rejected': stats['rejected'], 'passCases': stats['passCases'],
            'initPass': init_pass, 'initOther': init_other}


def main():
    green = run_case('green')
    # 负控 A：单类 1 failure、运行 exit=1（可由该类归因）⇒ 只有该类 9 条腿 FAIL
    red = run_case('one-red', failing_cls='MbankResourceAliasMigrationTest')
    # 负控 B：全部类干净但运行 exit=1（无类级失败可归因）⇒ 构建/基础设施失败，全红
    unattributed = run_case('unattributed', run_exit=1)
    ok = (green and green['verified'] == 26 and green['rejected'] == 0
          and len(green['initPass']) == 9)
    red_ok = (red and red['verified'] == 17 and red['rejected'] == 0
              and 'AIC-INIT-03' in red['initOther'])
    un_ok = (unattributed and unattributed['verified'] == 0
             and len(unattributed['initOther']) == 9)
    verdict = ('PASS' if (ok and red_ok and un_ok)
               else 'FAIL-green' if not ok
               else 'FAIL-red' if not red_ok else 'FAIL-unattributed')
    print(json.dumps({'green': green, 'oneRed': red, 'unattributed': unattributed,
                      'verdict': verdict}, ensure_ascii=False, indent=1))
    return 0 if (ok and red_ok and un_ok) else 1


if __name__ == '__main__':
    sys.exit(main())
