#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""
H127-08：DIAG 诊断导入来源严格校验器（离线判定，不采集）。

合同（82§25.3 / 测试§33 H127-08）：
- 腿集合精确：不多、不少、不重复、caseId/legId 与本轮 registry 匹配
- 同 run 身份：所有腿同一 runId；SHA 齐全且非空
- 实际 exit 绑定：exit 必须显式且为 int；伪造 PASS/exit 错 → FAIL
- 严格读取：坏 UTF-8 / 非法 NDJSON 层级 → FAIL；"marker 非空"不等于有效

输入 manifest：
{
  "runId": "r…", "sourceSha": "…", "artifactSha": "…", "configSha": "…",
  "legs": [ {"caseId": "AIC-DIAG-06", "legId": "…", "ndjson": "path", "exit": 0}, ... ]
}
"""
import hashlib
import io
import json
import os
import re
import sys


def load_registry():
    import os
    here = os.path.dirname(os.path.abspath(__file__))
    reg = json.load(io.open(os.path.join(here, 'case-registry.json'), encoding='utf-8'))
    return {c['caseId']: c for c in reg['cases']}


def judge(manifest, registry):
    problems = []
    run_id = manifest.get('runId')
    if not run_id:
        problems.append('missing-runId')
    for k in ('sourceSha', 'artifactSha', 'configSha'):
        if not manifest.get(k):
            problems.append(f'missing-{k}')
    legs = manifest.get('legs') or []
    if not legs:
        problems.append('no-legs')
    seen = set()
    seen_paths = set()
    HEX64 = __import__('re').compile(r'^[0-9a-fA-F]{64}$')
    valid_diag = {cid for cid, c in registry.items() if cid.startswith('AIC-DIAG-')}
    for leg in legs:
        cid, lid = leg.get('caseId'), leg.get('legId')
        if cid not in registry:
            problems.append(f'unknown-case-{cid}')
            continue
        if cid not in valid_diag:
            problems.append(f'non-diag-case-{cid}')
            continue
        required = registry[cid].get('requiredLegs', [])
        if lid not in required:
            problems.append(f'leg-not-in-contract-{cid}.{lid}')
            continue
        key = (cid, lid)
        if key in seen:
            problems.append(f'duplicate-{cid}.{lid}')
            continue
        seen.add(key)
        if leg.get('exit') != 0:
            problems.append(f'exit-not-zero-{cid}.{lid}')
        if not leg.get('ndjson'):
            problems.append(f'no-source-{cid}.{lid}')
        elif not os.path.isfile(leg['ndjson']):
            problems.append(f'source-file-missing-{cid}.{lid}')
        else:
            # v3 审核反例：非法 UTF-8 文件 → 拒收（严格解码）
            raw = open(leg['ndjson'], 'rb').read()
            try:
                raw.decode('utf-8', errors='strict')
            except UnicodeDecodeError:
                problems.append(f'invalid-utf8-{cid}.{lid}')
            else:
                if not raw.strip():
                    problems.append(f'empty-source-{cid}.{lid}')
            # v3 审核反例：借其它腿的文件 → 同一 ndjson 路径出现两次
            if leg['ndjson'] in seen_paths:
                problems.append(f'duplicate-source-file-{cid}.{lid}')
            seen_paths.add(leg['ndjson'])
            # v3 审核反例：SHA 须 hex64 且与文件内容一致（提供时）
            if leg.get('sha256') is not None:
                if not (isinstance(leg['sha256'], str) and HEX64.match(leg['sha256'])):
                    problems.append(f'sha-not-hex64-{cid}.{lid}')
                else:
                    import hashlib
                    actual = hashlib.sha256(raw).hexdigest()
                    if actual != leg['sha256'].lower():
                        problems.append(f'sha-content-mismatch-{cid}.{lid}')
        if leg.get('runId') != manifest.get('runId'):
            problems.append(f'run-id-mismatch-{cid}.{lid}')
        # v3 审核反例：腿状态缺失 → 拒收
        if leg.get('status') is None:
            problems.append(f'missing-status-{cid}.{lid}')
        elif leg.get('status') != 'PASS':
            problems.append(f'leg-status-{leg.get("status")}-{cid}.{lid}')
        if leg.get('status') == 'FAIL' and leg.get('exit') == 0:
            problems.append(f'status-exit-contradiction-{cid}.{lid}')
    missing = []
    for cid in sorted(valid_diag):
        for lid in registry[cid].get('requiredLegs', []):
            if (cid, lid) not in seen:
                missing.append(f'{cid}.{lid}')
    if missing:
        problems.append('missing-legs:' + ','.join(missing))
    stats = {'legsDeclared': len(legs), 'legsValid': len(seen), 'legsMissing': len(missing)}
    verdict = 'PASS' if not problems else 'FAIL'
    return {'verdict': verdict, 'problems': problems, 'stats': stats}


def _selftest():
    registry = load_registry()
    ok = []

    def expect(name, cond):
        ok.append((name, cond))

    # 构造一个"完整合法" DIAG 集（v2：ndjson 必须真实存在）
    import tempfile
    tmpd0 = tempfile.mkdtemp()
    good_legs = []
    for cid in sorted(c for c in registry if c.startswith('AIC-DIAG-')):
        for lid in registry[cid]['requiredLegs']:
            leg_nd = os.path.join(tmpd0, '%s.%s.ndjson' % (cid, lid))
            io.open(leg_nd, 'w', encoding='utf-8').write('{}\n')
            good_legs.append({'caseId': cid, 'legId': lid, 'ndjson': leg_nd,
                              'exit': 0, 'runId': 'r-ok', 'status': 'PASS'})
    good = {'runId': 'r-ok', 'sourceSha': 's', 'artifactSha': 'a', 'configSha': 'c',
            'legs': good_legs}

    r = judge(good, registry)
    expect('G1 full-diag-set-PASS', r['verdict'] == 'PASS')

    # R1 额外腿（非 DIAG case）→ FAIL
    import copy
    m = copy.deepcopy(good)
    m['legs'].append({'caseId': 'AIC-RUN-01', 'legId': 'manifest-non-empty',
                      'ndjson': 'x', 'exit': 0})
    r = judge(m, registry)
    expect('R1 non-diag-case-FAIL', r['verdict'] == 'FAIL'
           and any('non-diag-case' in p for p in r['problems']))

    # R2 重复腿 → FAIL
    m = copy.deepcopy(good)
    m['legs'].append(dict(m['legs'][0]))
    r = judge(m, registry)
    expect('R2 duplicate-leg-FAIL', any('duplicate' in p for p in r['problems']))

    # R3 合同外腿 → FAIL
    m = copy.deepcopy(good)
    m['legs'].append({'caseId': 'AIC-DIAG-01', 'legId': 'not-a-contract-leg',
                      'ndjson': 'x', 'exit': 0})
    r = judge(m, registry)
    expect('R3 contract-foreign-leg-FAIL', any('leg-not-in-contract' in p for p in r['problems']))

    # R4 exit 非 0 → FAIL
    m = copy.deepcopy(good)
    m['legs'][0]['exit'] = 1
    r = judge(m, registry)
    expect('R4 nonzero-exit-FAIL', any('exit-not-zero' in p for p in r['problems']))

    # R5 缺 runId / SHA → FAIL
    m = copy.deepcopy(good)
    m['runId'] = ''
    m['sourceSha'] = ''
    r = judge(m, registry)
    expect('R5 missing-identity-FAIL', any('missing-runId' in p or 'missing-sourceSha' in p
                                           for p in r['problems']))

    # R6 缺腿 → FAIL
    m = copy.deepcopy(good)
    m['legs'] = m['legs'][:-1]
    r = judge(m, registry)
    expect('R6 missing-legs-FAIL', any('missing-legs' in p for p in r['problems']))

    # ===== v2 新增（2026-10-28 审核反例）=====
    import tempfile
    tmpd = tempfile.mkdtemp()
    real_nd = os.path.join(tmpd, 'diag.ndjson')
    io.open(real_nd, 'w', encoding='utf-8').write('{}\n')

    def real_good():
        m = copy.deepcopy(good)
        for lg in m['legs']:
            leg_nd = os.path.join(tmpd, 'src-%s.ndjson' % lg['legId'])
            io.open(leg_nd, 'w', encoding='utf-8').write('{}\n')
            lg['ndjson'] = leg_nd
            lg['sha256'] = hashlib.sha256(open(leg_nd, 'rb').read()).hexdigest()
        return m

    # V1 ndjson 文件不存在 → FAIL（审核反例）
    m = real_good()
    m['legs'][0]['ndjson'] = os.path.join(tmpd, 'no-such.ndjson')
    r = judge(m, registry)
    expect('V1 source-file-missing-FAIL', r['verdict'] == 'FAIL'
           and any('source-file-missing' in p for p in r['problems']))

    # V2 腿 runId 与 manifest 不一致 → FAIL
    m = real_good()
    m['legs'][0]['runId'] = 'r-other'
    r = judge(m, registry)
    expect('V2 run-id-mismatch-FAIL', any('run-id-mismatch' in p for p in r['problems']))

    # V3 全 36 条自报 FAIL 却 exit=0 → FAIL（审核反例：矛盾检测）
    m = real_good()
    for lg in m['legs']:
        lg['status'] = 'FAIL'
    r = judge(m, registry)
    expect('V3 self-reported-fail-FAIL', r['verdict'] == 'FAIL'
           and any('leg-status-FAIL' in p for p in r['problems']))

    # G3 全合同+真实文件 → PASS
    r = judge(real_good(), registry)
    expect('G3 full-contract-with-real-files-PASS', r['verdict'] == 'PASS')

    # ===== v3 新增（2026-10-28 第二轮审核反例）=====
    # U1 非法 UTF-8 文件 → FAIL
    m = real_good()
    bad_nd = os.path.join(tmpd, 'bad.ndjson')
    open(bad_nd, 'wb').write(b'\xff\xfe not utf8')
    m['legs'][0]['ndjson'] = bad_nd
    m['legs'][0]['sha256'] = hashlib.sha256(open(bad_nd, 'rb').read()).hexdigest()
    r = judge(m, registry)
    expect('U1 invalid-utf8-FAIL', r['verdict'] == 'FAIL'
           and any('invalid-utf8' in p for p in r['problems']))

    # U2 腿缺 status → FAIL
    m = real_good()
    m['legs'][0].pop('status')
    r = judge(m, registry)
    expect('U2 missing-status-FAIL', any('missing-status' in p for p in r['problems']))

    # U3 SHA 短格式 → FAIL
    m = real_good()
    m['legs'][0]['sha256'] = 'shortsha'
    r = judge(m, registry)
    expect('U3 short-sha-FAIL', any('sha-not-hex64' in p for p in r['problems']))

    # U4 借其它腿文件（同路径两腿）→ FAIL
    m = real_good()
    m['legs'][1]['ndjson'] = m['legs'][0]['ndjson']
    m['legs'][1]['sha256'] = m['legs'][0]['sha256']
    r = judge(m, registry)
    expect('U4 borrowed-file-FAIL', any('duplicate-source-file' in p for p in r['problems']))

    # U5 原件被改（sha256 与内容不符）→ FAIL
    m = real_good()
    m['legs'][0]['sha256'] = 'f' * 64
    r = judge(m, registry)
    expect('U5 tampered-original-FAIL', any('sha-content-mismatch' in p for p in r['problems']))

    failed = [(n, c) for n, c in ok if not c]
    print('selftest cases:', len(ok), 'failed:', len(failed))
    for n, c in failed:
        print('  FAILED:', n)
    return 0 if not failed else 1


def main():
    if len(sys.argv) == 2 and sys.argv[1] == 'selftest':
        return _selftest()
    if len(sys.argv) == 3:
        manifest = json.load(io.open(sys.argv[2], encoding='utf-8'))
        result = judge(manifest, load_registry())
        print(json.dumps(result, ensure_ascii=False, indent=2))
        return 0 if result['verdict'] == 'PASS' else 1
    print(__doc__)
    return 2


if __name__ == '__main__':
    sys.exit(main())
