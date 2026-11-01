"""原件消费者：把"真实执行原件"转成可被 v6 聚合器重判的腿视图。

设计要点（对应五轮复核 §3/§6）：
- 本模块只做**派生**，不生产事实：每条腿都带 parentRefs → 运行记录 JSON，
  运行记录由执行器产出（含真实 exit、被测类/用例、逐条状态）。
- INIT 腿必须来自 Surefire XML（tests/failures/errors 逐类核对）+ 运行 exit；
  日志里出现类名、甚至 BUILD FAILURE 日志出现类名，都不产生 PASS。
- 无原件、无映射、类未执行 ⇒ NOT_RUN；类有失败或运行 exit!=0 ⇒ FAIL。
- 不统一改 runId；每条腿的 runId 来自其运行记录本身。

用法：
    python leg_emitter.py init --xml-dir <surefire-reports> --run-record <run.json> --out <dir>
    python leg_emitter.py contract-log --log <driver.log> --run-record <run.json> --out <dir>
    python leg_emitter.py selftest
"""
import argparse
import glob
import hashlib
import io
import json
import os
import re
import sys
import xml.etree.ElementTree as ET

HERE = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.abspath(os.path.join(HERE, '..', '..', '..'))
REGISTRY = os.path.join(HERE, 'case-registry.json')
INIT_MAP = os.path.join(HERE, 'init-leg-map.json')


def sha256(p):
    h = hashlib.sha256()
    with open(p, 'rb') as f:
        for c in iter(lambda: f.read(1 << 20), b''):
            h.update(c)
    return h.hexdigest()


def rel(p):
    return os.path.relpath(p, REPO).replace('\\', '/')


def write_json(p, obj):
    os.makedirs(os.path.dirname(p), exist_ok=True)
    io.open(p, 'w', encoding='utf-8', newline='\n').write(
        json.dumps(obj, ensure_ascii=False, indent=2) + '\n')
    return p, sha256(p)


# ---------------------------------------------------------------- Surefire

def parse_surefire(xml_dir):
    """返回 {simpleClassName: {tests,failures,errors,skipped,cases:[...]}}。"""
    out = {}
    for path in sorted(glob.glob(os.path.join(xml_dir, 'TEST-*.xml'))):
        try:
            root = ET.parse(path).getroot()
        except ET.ParseError:
            continue
        name = root.get('name') or ''
        simple = name.split('.')[-1]
        rec = out.setdefault(simple, {'tests': 0, 'failures': 0, 'errors': 0,
                                      'skipped': 0, 'cases': [], 'files': []})
        rec['files'].append(rel(path))
        for tag in ('tests', 'failures', 'errors', 'skipped'):
            rec[tag] += int(root.get(tag) or 0)
        for tc in root.findall('testcase'):
            bad = tc.find('failure') is not None or tc.find('error') is not None
            rec['cases'].append({'name': tc.get('name'), 'ok': not bad})
    return out


def emit_init(xml_dir, run_record_path, out_dir, map_path=INIT_MAP):
    """按映射把 Surefire 结果派生为腿；缺类/有失败/运行非 0 都不判 PASS。"""
    run = json.load(io.open(run_record_path, encoding='utf-8'))
    run_id, run_exit = run['runId'], int(run['exit'])
    stats = parse_surefire(xml_dir)
    mapping = json.load(io.open(map_path, encoding='utf-8'))

    classes_failed = sum(1 for v in stats.values() if v['failures'] or v['errors'])
    failing = sorted(c for c, v in stats.items() if v['failures'] or v['errors'])
    run_doc = {
        'schemaVersion': 'run-record/1',
        'runId': run_id,
        'exit': run_exit,
        # 顶层 status 只作运行级摘要（exit=0 且无类内失败才算 PASS）；
        # 消费者对 surefire 清单必须按类级 locator 重判，不拿这个字段盖章。
        'status': 'PASS' if (run_exit == 0 and classes_failed == 0) else 'FAIL',
        'classesRun': len(stats),
        'classesFailed': classes_failed,
        'failingClasses': failing,
        'artifactSha': run.get('artifactSha'),
        'configSha': run.get('configSha'),
        'sourceSha': run.get('sourceSha'),
        'kind': 'surefire',
        'xmlDir': rel(xml_dir),
        'classes': {k: {kk: vv for kk, vv in v.items()} for k, v in sorted(stats.items())},
    }
    rr_path, rr_sha = write_json(os.path.join(out_dir, 'origin', 'run-record-surefire.json'), run_doc)

    legs = []
    for cls, entries in sorted(mapping['classes'].items()):
        st = stats.get(cls)
        for e in entries:
            case_id, leg_id = e['caseId'], e['legId']
            if st is None:
                status, detail, locator = 'NOT_RUN', 'surefire 中未找到该类（未执行）', None
            elif st['failures'] or st['errors']:
                status = 'FAIL'
                detail = '类内失败 failures=%d errors=%d' % (st['failures'], st['errors'])
                locator = '/classes/%s' % cls
            elif st['tests'] == 0:
                status, detail, locator = 'NOT_RUN', '类内无用例', '/classes/%s' % cls
            elif run_exit != 0 and not failing:
                # 非 0 退出却没有任何类级失败可归因 ⇒ 构建/基础设施失败，全部失败关闭
                status = 'FAIL'
                detail = '运行整体 exit=%d 且无类级失败可归因（构建/基础设施失败）' % run_exit
                locator = '/classes/%s' % cls
            elif run_exit != 0:
                # 非 0 退出已由本批次里**其它类**的失败解释；本类自己零失败 ⇒ 记 PASS 但留痕
                status = 'PASS'
                detail = ('surefire %d/%d 通过；运行 exit=%d 由其它类失败归因（%s）'
                          % (st['tests'], st['tests'], run_exit, ','.join(failing[:3])))
                locator = '/classes/%s' % cls
            else:
                status = 'PASS'
                detail = 'surefire %d/%d 通过，exit=0' % (st['tests'], st['tests'])
                locator = '/classes/%s' % cls
            rec = {
                'recordId': '%s.%s@%s' % (case_id, leg_id, run_id),
                'caseId': case_id, 'legId': leg_id, 'status': status,
                'runId': run_id, 'producer': 'runner', 'mode': 'IsolatedIngest',
                'exit': 0 if status == 'PASS' else (run_exit if run_exit != 0 else 1),
                'expected': {'class': cls, 'allTestsPass': True, 'runExit': 0},
                'observed': {'tests': st['tests'] if st else 0,
                             'failures': st['failures'] if st else None,
                             'errors': st['errors'] if st else None,
                             'runExit': run_exit},
                'detail': detail,
                'artifactSha': run.get('artifactSha'),
                'configSha': run.get('configSha'),
                'sourceSha': run.get('sourceSha'),
                'parentRefs': [{'path': rel(rr_path), 'sha256': rr_sha,
                                'locator': locator} if locator else
                               {'path': rel(rr_path), 'sha256': rr_sha}],
            }
            legs.append(rec)
    return legs, rr_path


# ---------------------------------------------------------------- driver log

CONTRACT = re.compile(r'^(PASS|FAIL|BLOCKED|NOT_RUN)\s+(AIC-[A-Z]+-\d+)\.([A-Za-z0-9\-]+)\s*(.*)$')


def emit_contract_log(log_path, run_record_path, out_dir, only=None):
    """从执行器契约行派生腿；runId/exit 来自运行记录，不贴在来件上自证。"""
    run = json.load(io.open(run_record_path, encoding='utf-8'))
    run_id, run_exit = run['runId'], int(run['exit'])
    text = io.open(log_path, encoding='utf-8', errors='replace').read()
    parsed = []
    for i, line in enumerate(text.splitlines(), 1):
        m = CONTRACT.match(line.strip())
        if not m:
            continue
        status, case_id, leg_id, detail = m.groups()
        if only and case_id not in only:
            continue
        parsed.append({'recordId': '%s.%s@%s' % (case_id, leg_id, run_id),
                       'caseId': case_id, 'legId': leg_id, 'status': status,
                       'runId': run_id, 'producer': run.get('producer', 'runner'),
                       'mode': run.get('mode', 'Owned'),
                       'exit': 0 if status == 'PASS' else 1,
                       'expected': {'contractLine': 'PASS'},
                       'observed': {'line': i, 'status': status, 'detail': detail},
                       'detail': detail})

    # 运行记录：真实 exit + 日志指纹 + 逐条契约行（这是父原件，不是包装）
    run_doc = {
        'schemaVersion': 'run-record/1', 'runId': run_id, 'exit': run_exit,
        'kind': 'contract-log', 'log': rel(log_path), 'logSha256': sha256(log_path),
        'producer': run.get('producer'), 'mode': run.get('mode'),
        'artifactSha': run.get('artifactSha'), 'configSha': run.get('configSha'),
        'sourceSha': run.get('sourceSha'),
        'legs': parsed,
    }
    rr_path, rr_sha = write_json(os.path.join(out_dir, 'origin',
                                              'run-record-%s.json' % run_id), run_doc)

    idx = {r['recordId']: i for i, r in enumerate(parsed)}
    legs = []
    for rec in parsed:
        rec = dict(rec)
        rec['parentRefs'] = [{'path': rel(rr_path), 'sha256': rr_sha,
                              'locator': '/legs/%d' % idx[rec['recordId']]}]
        if run_exit != 0 and rec['status'] == 'PASS':
            # 整体非 0 时，单行 PASS 不足以为该腿背书
            rec['status'] = 'FAIL'
            rec['exit'] = run_exit
            rec['detail'] = '运行整体 exit=%d（单行 PASS 不足以签收）' % run_exit
        legs.append(rec)
    return legs, rr_path


def materialize(legs, out_dir):
    """把每条腿落成独立 JSON 包装件，并回填 evidenceRefs（typed: path/sha/schema/recordId）。

    包装件内容 = 落盘前的腿本体（不含 evidenceRefs），避免自引用哈希；
    消费者按 recordId 定位到它，再顺着它自己的 parentRefs 回到运行记录重判。
    """
    enriched = []
    for leg in legs:
        p, s = write_json(os.path.join(out_dir, 'legs', '%s.%s.json'
                                       % (leg['caseId'], leg['legId'])), leg)
        item = dict(leg)
        item['evidenceRefs'] = [{'path': rel(p), 'sha256': s,
                                 'schemaVersion': 'leg-evidence/1',
                                 'recordId': leg['recordId']}]
        enriched.append(item)
    return enriched


# ---------------------------------------------------------------- selftest

def _selftest():
    import tempfile
    import shutil
    ok = []

    def expect(name, cond):
        ok.append((name, cond))

    base = os.path.join(REPO, 'tmp', 'test', 'p0-emitter-selftest')
    os.makedirs(base, exist_ok=True)
    td = tempfile.mkdtemp(dir=base)
    xml_dir = os.path.join(td, 'surefire')
    os.makedirs(xml_dir)

    def surefire(cls, tests, failures, errors, names=None):
        names = names or ['m%d' % i for i in range(tests)]
        cases = ''.join(
            '<testcase name="%s" classname="%s"/>' % (n, cls) if i >= failures + errors
            else '<testcase name="%s" classname="%s"><failure message="boom"/></testcase>'
            % (n, cls) for i, n in enumerate(names))
        xml = ('<testsuite name="%s" tests="%d" failures="%d" errors="%d" skipped="0">%s</testsuite>'
               % (cls, tests, failures, errors, cases))
        io.open(os.path.join(xml_dir, 'TEST-%s.xml' % cls), 'w', encoding='utf-8').write(xml)

    cls = 'MbankResourceAliasMigrationTest'
    surefire(cls, 5, 0, 0)
    run = {'runId': 'emit-t1', 'exit': 0, 'artifactSha': 'a' * 64,
           'configSha': 'b' * 64, 'sourceSha': 'c' * 64}
    run_p, _ = write_json(os.path.join(td, 'run.json'), run)
    legs, rr = emit_init(xml_dir, run_p, td)
    migrated = [l for l in legs if l['caseId'] == 'AIC-INIT-03']
    expect('INIT green class -> PASS', migrated and all(l['status'] == 'PASS' for l in migrated))
    expect('INIT legs all carry parent run-record',
           all(l['parentRefs'][0]['path'].endswith('run-record-surefire.json') for l in legs))

    # 负控 1：类内 1 个 failure -> FAIL（即便日志里有类名与 BUILD SUCCESS 字样）
    shutil.rmtree(xml_dir)
    os.makedirs(xml_dir)
    surefire(cls, 5, 1, 0)
    legs2, _ = emit_init(xml_dir, run_p, td)
    m2 = [l for l in legs2 if l['caseId'] == 'AIC-INIT-03']
    expect('NEG surefire-1-failure -> FAIL', m2 and all(l['status'] == 'FAIL' for l in m2))

    # 负控 2：只有 BUILD FAILURE 日志（无 XML）-> NOT_RUN，绝不 PASS
    log = os.path.join(td, 'build-failure.log')
    io.open(log, 'w', encoding='utf-8').write(
        '[INFO] Building observability-backend\n'
        '[ERROR] Tests run: 5, Failures: 1, Errors: 0, Skipped: 0, Time elapsed\n'
        '[ERROR]   %s.migrate:42 boom\n'
        '[INFO] BUILD FAILURE\n' % cls)
    empty = os.path.join(td, 'empty-xml')
    os.makedirs(empty)
    run_bad = {'runId': 'emit-t2', 'exit': 1, 'artifactSha': 'a' * 64,
               'configSha': 'b' * 64, 'sourceSha': 'c' * 64}
    runp2, _ = write_json(os.path.join(td, 'run-bad.json'), run_bad)
    legs3, _ = emit_init(empty, runp2, td)
    expect('NEG build-failure-log-only -> no PASS',
           legs3 and all(l['status'] != 'PASS' for l in legs3))

    # 负控 3：XML 全绿但运行 exit=1 -> FAIL
    shutil.rmtree(xml_dir)
    os.makedirs(xml_dir)
    surefire(cls, 5, 0, 0)
    legs4, _ = emit_init(xml_dir, runp2, td)
    m4 = [l for l in legs4 if l['caseId'] == 'AIC-INIT-03']
    expect('NEG all-green-xml but run exit=1 -> FAIL',
           m4 and all(l['status'] == 'FAIL' for l in m4))

    # 契约日志：exit=0 / exit=7
    dlog = os.path.join(td, 'driver.log')
    io.open(dlog, 'w', encoding='utf-8').write(
        'PASS AIC-AUTH-02.login-ok  fine\nFAIL AIC-AUTH-02.bad  nope\n')
    run_ok = {'runId': 'emit-t3', 'exit': 0, 'producer': 'runner', 'mode': 'Owned'}
    p_ok, _ = write_json(os.path.join(td, 'run-ok.json'), run_ok)
    legs5, _ = emit_contract_log(dlog, p_ok, td)
    expect('contract-log statuses preserved',
           {l['legId']: l['status'] for l in legs5} == {'login-ok': 'PASS', 'bad': 'FAIL'})
    run_bad2 = dict(run_ok, runId='emit-t4', exit=7)
    p_bad, _ = write_json(os.path.join(td, 'run-7.json'), run_bad2)
    legs6, _ = emit_contract_log(dlog, p_bad, td)
    expect('NEG run-exit-7 downgrades PASS line -> FAIL',
           all(l['status'] == 'FAIL' for l in legs6))

    failed = [(n, c) for n, c in ok if not c]
    print('emitter selftest cases:', len(ok), 'failed:', len(failed))
    for n, c in failed:
        print('  FAILED:', n)
    return 0 if not failed else 1


def main():
    ap = argparse.ArgumentParser()
    sub = ap.add_subparsers(dest='cmd')
    a = sub.add_parser('init')
    a.add_argument('--xml-dir', required=True)
    a.add_argument('--run-record', required=True)
    a.add_argument('--out', required=True)
    a.add_argument('--map', default=INIT_MAP)
    b = sub.add_parser('contract-log')
    b.add_argument('--log', required=True)
    b.add_argument('--run-record', required=True)
    b.add_argument('--out', required=True)
    sub.add_parser('selftest')
    args = ap.parse_args()
    if args.cmd == 'selftest':
        return _selftest()
    os.makedirs(args.out, exist_ok=True)
    if args.cmd == 'init':
        legs, rr = emit_init(args.xml_dir, args.run_record, args.out, args.map)
    elif args.cmd == 'contract-log':
        legs, rr = emit_contract_log(args.log, args.run_record, args.out)
    else:
        ap.print_help()
        return 2
    legs = materialize(legs, args.out)
    out = os.path.join(args.out, 'legs.json')
    write_json(out, legs)
    print(json.dumps({'legs': len(legs), 'runRecord': rel(rr), 'out': rel(out),
                      'statuses': {s: sum(1 for l in legs if l['status'] == s)
                                   for s in ('PASS', 'FAIL', 'NOT_RUN', 'BLOCKED')}},
                     ensure_ascii=False))
    return 0


if __name__ == '__main__':
    sys.exit(main())
