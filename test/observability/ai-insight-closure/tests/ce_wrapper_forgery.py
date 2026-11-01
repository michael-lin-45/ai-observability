"""五轮复核反例复现：全量 PASS 包装指向错 run / FAIL / exit9 的父原件。

用法：
    python test/observability/ai-insight-closure/tests/ce_wrapper_forgery.py [--out tmp/test/h127-1031/neg/wrapper-forgery]

期望（v6）：正式 CLI 拒收，exit != 0。若返回 exit 0，说明消费者仍在信任自报包装。
"""
import argparse
import hashlib
import io
import json
import os
import subprocess
import sys

REPO = os.path.abspath(os.path.join(os.path.dirname(__file__), '..', '..', '..', '..'))
AGG = os.path.join(REPO, 'test', 'observability', 'ai-insight-closure', 'leg_aggregator.py')
REG = os.path.join(REPO, 'test', 'observability', 'ai-insight-closure', 'case-registry.json')


def sha(p):
    h = hashlib.sha256()
    with open(p, 'rb') as f:
        for c in iter(lambda: f.read(1 << 20), b''):
            h.update(c)
    return h.hexdigest()


def rel(p):
    return os.path.relpath(p, REPO).replace('\\', '/')


def write(p, obj):
    os.makedirs(os.path.dirname(p), exist_ok=True)
    io.open(p, 'w', encoding='utf-8', newline='\n').write(
        json.dumps(obj, ensure_ascii=False, indent=2) + '\n')
    return p, sha(p)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--out', default=os.path.join(REPO, 'tmp', 'test', 'h127-1031', 'neg',
                                                  'wrapper-forgery'))
    ap.add_argument('--run-id', default='FORGED-RUN')
    args = ap.parse_args()
    out = args.out
    os.makedirs(out, exist_ok=True)

    registry = json.load(io.open(REG, encoding='utf-8'))
    cases = registry['cases'] if isinstance(registry, dict) else registry

    # 受控候选清单（内容无关，只要 sha 自洽）
    art, art_sha = write(os.path.join(out, 'artifact.json'), {'kind': 'artifact'})
    src, src_sha = write(os.path.join(out, 'source.json'), {'kind': 'source'})
    cfg, cfg_sha = write(os.path.join(out, 'config.json'), {'kind': 'config'})
    candidate = {
        'runId': args.run_id, 'releaseId': 'forged-release',
        'source': {'path': rel(src), 'sha256': src_sha},
        'config': {'path': rel(cfg), 'sha256': cfg_sha},
        'artifact': {'path': rel(art), 'sha256': art_sha},
    }
    cand_path, cand_sha = write(os.path.join(out, 'candidate.json'), candidate)

    # 唯一父原件：错 run + FAIL + exit9（复核反例）
    parent, parent_sha = write(os.path.join(out, 'parent-original-wrong.json'), {
        'runId': 'OTHER-RUN', 'exit': 9,
        'checks': [{'recordId': 'parent-1', 'status': 'FAIL', 'exit': 9,
                    'runId': 'OTHER-RUN', 'caseId': 'AIC-RUN-02',
                    'legId': 'ports-free', 'producer': 'runner', 'mode': 'Prepare'}]})
    parent_ref = {'path': rel(parent), 'sha256': parent_sha, 'locator': '/checks/0'}

    emitted, skipped = [], []
    idx = 0
    for case in cases:
        cid = case['caseId']
        producer = case.get('producer')
        modes = case.get('modes') or ['Prepare']
        legs = list(case.get('requiredLegs') or [])
        for kids in (case.get('children') or {}).values():
            legs.extend(kids)
        for lid in legs:
            if not producer:
                skipped.append({'caseId': cid, 'legId': lid, 'reason': 'no-producer'})
                continue
            idx += 1
            rid = 'forge-%03d' % idx
            wrapper = {
                'recordId': rid, 'caseId': cid, 'legId': lid, 'status': 'PASS',
                'runId': args.run_id, 'producer': producer, 'mode': modes[0],
                'exit': 0, 'expected': {'ok': True}, 'observed': {'ok': True},
                'sourceSha': src_sha, 'sourcePath': rel(src),
                'artifactSha': art_sha, 'artifactPath': rel(art),
                'configSha': cfg_sha, 'configPath': rel(cfg),
                'rawEvidence': [dict(parent_ref)],
            }
            p, s = write(os.path.join(out, 'wrappers', rid + '.json'), wrapper)
            wrapper['evidenceRefs'] = [{'path': rel(p), 'sha256': s,
                                        'schemaVersion': 'leg-evidence/1',
                                        'recordId': rid}]
            emitted.append(wrapper)

    legs_path, _ = write(os.path.join(out, 'leg-results.json'), emitted)
    proc = subprocess.run([sys.executable, AGG, 'aggregate', legs_path,
                           '--candidate', cand_path, '--out', os.path.join(out, 'agg')],
                          capture_output=True, text=True, cwd=REPO)
    agg_path = os.path.join(out, 'agg', 'leg-aggregation.json')
    agg = json.load(io.open(agg_path, encoding='utf-8')) if os.path.isfile(agg_path) else {}
    stats = agg.get('stats') or {}
    problems = {}
    for r in agg.get('rejects') or []:
        for p in (r.get('problems') or []):
            key = p.split(':')[0]
            problems[key] = problems.get(key, 0) + 1
    verdict = {
        'kind': 'ce-wrapper-forgery',
        'emitted': len(emitted), 'skipped': len(skipped),
        'cliExit': proc.returncode,
        'verified': stats.get('verified'), 'rejected': stats.get('rejected'),
        'passCases': stats.get('passCases'),
        'problemKinds': problems,
        'expectation': 'cliExit!=0 且 verified==0',
        'verdict': 'CAUGHT' if (proc.returncode != 0 and (stats.get('verified') or 0) == 0)
                   else 'FALSE_GREEN',
        'stdoutTail': (proc.stdout or '')[-600:],
        'stderrTail': (proc.stderr or '')[-400:],
    }
    write(os.path.join(out, 'ce-verdict.json'), verdict)
    print(json.dumps({k: verdict[k] for k in
                      ('emitted', 'cliExit', 'verified', 'rejected', 'problemKinds', 'verdict')},
                     ensure_ascii=False, indent=1))
    return 0 if verdict['verdict'] == 'CAUGHT' else 1


if __name__ == '__main__':
    sys.exit(main())
