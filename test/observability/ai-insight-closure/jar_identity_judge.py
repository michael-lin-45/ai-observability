#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""
H127-09：JAR 身份绑定校验器（离线判定）。

合同（82§25.3 / 测试§33 H127-09 / AGENTS §5.2）：
- 绑定依据=显式路径 + 预期 SHA256；**mtime/文件名不是证据**
- 预期 SHA 缺失 → FAIL；实际 SHA 与预期不符 → FAIL
- 候选路径不存在 → FAIL
- 记录体：path/sha256/bytes/buildLogRef/expectedShaRef；"最近目录+mtime 选 jar"被拒

输入 manifest：
{
  "candidates": [
    {"path": "tmp/test/maven-targets/…/x.jar", "expectedSha256": "…", "buildLogRef": "logs/build.log"}
  ]
}
"""
import hashlib
import io
import json
import os
import sys


def sha256(path):
    d = hashlib.sha256()
    with open(path, 'rb') as f:
        for chunk in iter(lambda: f.read(1 << 20), b''):
            d.update(chunk)
    return d.hexdigest()


def judge(manifest):
    problems = []
    verdicts = []
    candidates = manifest.get('candidates') or []
    if not candidates:
        return {'verdict': 'FAIL', 'problems': ['no-candidates'], 'candidates': []}
    for cand in candidates:
        rec = {'path': cand.get('path'), 'problems': []}
        path = cand.get('path')
        if not path or not os.path.isfile(path):
            rec['problems'].append('candidate-missing')
            rec['verdict'] = 'FAIL'
            verdicts.append(rec)
            continue
        expected = cand.get('expectedSha256')
        if not expected:
            rec['problems'].append('expected-sha-missing')  # 明确预期缺失=FAIL，不靠 mtime 兜底
        else:
            # v3 审核反例：来源标签必须在白名单（改名 self 也拒）；build log 必须真实含预期 SHA 且非 BUILD FAILURE
            src = str(cand.get('expectedShaSource', 'self-computed')).lower()
            ALLOWED = ('build-log', 'freeze-manifest', 'frozen-registry')
            if src not in ALLOWED:
                rec['problems'].append('expected-sha-source-not-allowed:%s' % src)
            else:
                actual = sha256(path)
                rec['sha256'] = actual
                rec['bytes'] = os.path.getsize(path)
                if actual.lower() != expected.lower():
                    rec['problems'].append('sha-mismatch')
        blref = cand.get('buildLogRef')
        if not blref:
            rec['problems'].append('build-log-ref-missing')
        elif not os.path.isfile(blref):
            # 审核反例：构建日志不存在（引用不存在的日志不能证构建输入）
            rec['problems'].append('build-log-file-missing')
        else:
            # v3 审核反例：日志内容必须含预期 SHA 且不得是 BUILD FAILURE
            blog_text = io.open(blref, encoding='utf-8', errors='replace').read()
            if 'BUILD FAILURE' in blog_text:
                rec['problems'].append('build-log-says-failure')
            if expected and expected.lower() not in blog_text.lower().replace('sha256=', ''):
                rec['problems'].append('build-log-lacks-expected-sha')
        rec['verdict'] = 'PASS' if not rec['problems'] else 'FAIL'
        if rec['problems']:
            problems.append(rec)
        verdicts.append(rec)
    ok = all(v['verdict'] == 'PASS' for v in verdicts)
    return {'verdict': 'PASS' if ok else 'FAIL', 'problems': problems, 'candidates': verdicts}


def _selftest():
    import tempfile
    ok = []

    def expect(name, cond):
        ok.append((name, cond))

    tmpdir = tempfile.mkdtemp()
    jar = os.path.join(tmpdir, 'app-0.1.0.jar')
    with open(jar, 'wb') as f:
        f.write(b'JAR-CONTENT-v1')
    good_sha = sha256(jar)
    blog = os.path.join(tmpdir, 'build.log')
    io.open(blog, 'w', encoding='utf-8').write('BUILD SUCCESS sha256=%s\n' % good_sha)

    # G1 SHA 匹配 → PASS
    r = judge({'candidates': [{'path': jar, 'expectedSha256': good_sha, 'expectedShaSource': 'build-log',
                               'buildLogRef': blog}]})
    expect('G1 sha-match-PASS', r['verdict'] == 'PASS')

    # R1 SHA 不符 → FAIL
    r = judge({'candidates': [{'path': jar, 'expectedSha256': 'f' * 64, 'expectedShaSource': 'build-log',
                               'buildLogRef': blog}]})
    expect('R1 sha-mismatch-FAIL', r['verdict'] == 'FAIL'
           and any('sha-mismatch' in c['problems'] for c in r['candidates']))

    # R2 预期 SHA 缺失 → FAIL（不靠 mtime/文件名兜底）
    r = judge({'candidates': [{'path': jar, 'buildLogRef': 'logs/b.log'}]})
    expect('R2 expected-sha-missing-FAIL', r['verdict'] == 'FAIL'
           and any('expected-sha-missing' in c['problems'] for c in r['candidates']))

    # R3 mtime 被触摸但内容未变 → 仍 PASS（SHA 是唯一依据）
    old = os.stat(jar).st_mtime
    os.utime(jar, (old + 9999, old + 9999))  # touch
    r = judge({'candidates': [{'path': jar, 'expectedSha256': good_sha, 'expectedShaSource': 'build-log',
                               'buildLogRef': blog}]})
    expect('R3 touch-same-sha-PASS', r['verdict'] == 'PASS')

    # V3 来源标签改名（self-renamed）→ FAIL
    r = judge({'candidates': [{'path': jar, 'expectedSha256': good_sha,
                               'expectedShaSource': 'computed-by-me-2026', 'buildLogRef': blog}]})
    expect('V3 renamed-self-source-FAIL', r['verdict'] == 'FAIL'
           and any('expected-sha-source-not-allowed' in str(pr) for c in r['candidates'] for pr in c['problems']))

    # V4 构建日志为 BUILD FAILURE → FAIL
    badlog = os.path.join(tmpdir, 'fail.log')
    io.open(badlog, 'w', encoding='utf-8').write('BUILD FAILURE sha256=%s\n' % good_sha)
    r = judge({'candidates': [{'path': jar, 'expectedSha256': good_sha,
                               'expectedShaSource': 'build-log', 'buildLogRef': badlog}]})
    expect('V4 build-failure-log-FAIL', r['verdict'] == 'FAIL'
           and any('build-log-says-failure' in c['problems'] for c in r['candidates']))

    # V5 日志不含预期 SHA → FAIL
    otherlog = os.path.join(tmpdir, 'other.log')
    io.open(otherlog, 'w', encoding='utf-8').write('BUILD SUCCESS sha256=%s\n' % ('9' * 64))
    r = judge({'candidates': [{'path': jar, 'expectedSha256': good_sha,
                               'expectedShaSource': 'build-log', 'buildLogRef': otherlog}]})
    expect('V5 log-lacks-expected-sha-FAIL', r['verdict'] == 'FAIL'
           and any('build-log-lacks-expected-sha' in c['problems'] for c in r['candidates']))

    # G4 独立来源预期 + 真实构建日志 → PASS
    r = judge({'candidates': [{'path': jar, 'expectedSha256': good_sha,
                               'expectedShaSource': 'build-log', 'buildLogRef': blog}]})
    expect('G4 independent-expected-with-log-PASS', r['verdict'] == 'PASS')

    # R4 内容被替换（同名同目录）→ SHA 变 → FAIL（mtime 骗不了）
    with open(jar, 'wb') as f:
        f.write(b'JAR-CONTENT-v2-TAMPERED')
    r = judge({'candidates': [{'path': jar, 'expectedSha256': good_sha, 'expectedShaSource': 'build-log',
                               'buildLogRef': blog}]})
    expect('R4 content-swap-FAIL', r['verdict'] == 'FAIL'
           and any('sha-mismatch' in c['problems'] for c in r['candidates']))

    # R5 候选不存在 → FAIL
    r = judge({'candidates': [{'path': os.path.join(tmpdir, 'nope.jar'),
                               'expectedSha256': good_sha, 'buildLogRef': 'b'}]})
    expect('R5 missing-candidate-FAIL', r['verdict'] == 'FAIL')

    # ===== v2 新增（2026-10-28 审核反例）=====
    # V1 预期 SHA 自算（expectedShaSource=self）→ FAIL
    r = judge({'candidates': [{'path': jar, 'expectedSha256': good_sha,
                               'expectedShaSource': 'self-computed', 'buildLogRef': blog}]})
    expect('V1 self-sourced-expected-FAIL', r['verdict'] == 'FAIL'
           and any('expected-sha-source-not-allowed' in str(pr) for c in r['candidates'] for pr in c['problems']))

    # V2 构建日志文件不存在 → FAIL
    r = judge({'candidates': [{'path': jar, 'expectedSha256': good_sha,
                               'expectedShaSource': 'build-log', 'buildLogRef': os.path.join(tmpdir, 'no.log')}]})
    expect('V2 build-log-missing-FAIL', r['verdict'] == 'FAIL'
           and any('build-log-file-missing' in c['problems'] for c in r['candidates']))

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
        result = judge(manifest)
        print(json.dumps(result, ensure_ascii=False, indent=2))
        return 0 if result['verdict'] == 'PASS' else 1
    print(__doc__)
    return 2


if __name__ == '__main__':
    sys.exit(main())
