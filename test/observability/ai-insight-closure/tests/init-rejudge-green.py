"""INIT 绿轮重判（R127）：用**本轮真实绿 Surefire** + **上一轮真实红 Surefire** 做双向验证。

上一轮 `init-rejudge-real.py` 只证明"红轮被抓"；本轮 INIT 已修好，所以要同时回答两个问题：

  相 A（绿轮）：26 条腿是否都干净？——干净指"父原件层面无问题"，它们仍然**不可签**，
            因为没有 release/candidate 身份（verified 必须为 0）。
  相 B（红轮正控）：把**红原件**包成 PASS 包装件，消费者是否仍拒？——这一相是关键：
            如果绿轮把判据放松了，这里就抓不住伪造。必须仍然命中
            `parent-origin-class-not-clean`。

用法：
    python tests/init-rejudge-green.py --xml-dir <绿轮 surefire> --log <绿轮日志> \
        --red-xml-dir <红轮 surefire> --red-log <红轮日志> [--out <目录>]
"""
import argparse
import hashlib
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

RED_XML = os.path.join(REPO, 'tmp', 'test', 'maven-targets', 'observability-backend',
                       'target-20261030-075329', 'surefire-reports')
RED_LOG = os.path.join(REPO, 'tmp', 'test', 'h127-1031', 'init-surefire-1031.log')
DEFAULT_OUT = os.path.join(REPO, 'tmp', 'test', 'h127-1031', 'rejudge-green')

RED_LEGS = ('AIC-INIT-01.red-reproduced',
            'AIC-INIT-07.switch-off-no-alias',
            'AIC-INIT-09.failed-migration-not-ready')

IDENTITY_ONLY = {'pass-without-candidate-manifest', 'PASS-without-sourceSha',
                 'PASS-without-configSha', 'PASS-without-artifactSha'}


def write_json(p, obj):
    os.makedirs(os.path.dirname(p), exist_ok=True)
    io.open(p, 'w', encoding='utf-8', newline='\n').write(
        json.dumps(obj, ensure_ascii=False, indent=2) + '\n')
    return p


def sha256(p):
    h = hashlib.sha256()
    with open(p, 'rb') as fh:
        for chunk in iter(lambda: fh.read(1 << 20), b''):
            h.update(chunk)
    return h.hexdigest()


def emit(xml_dir, run_record, out_dir):
    p = subprocess.run([sys.executable, EMIT, 'init', '--xml-dir', xml_dir,
                        '--run-record', run_record, '--out', out_dir],
                       capture_output=True, text=True, cwd=REPO)
    if p.returncode != 0:
        raise SystemExit('emit failed: %s %s' % (p.stdout[-400:], p.stderr[-400:]))
    return json.loads(p.stdout.strip().splitlines()[-1])


def aggregate(legs_path, out_dir):
    subprocess.run([sys.executable, AGG, 'aggregate', legs_path, '--out', out_dir],
                   capture_output=True, text=True, cwd=REPO)
    return json.load(io.open(os.path.join(out_dir, 'leg-aggregation.json'), encoding='utf-8'))


def wrap_claimed_pass(legs, out_dir):
    """把腿改成 PASS 包装件，但 evidenceRefs 仍指向**同一份真实父原件**。"""
    claimed, fdir = [], os.path.join(out_dir, 'legs-claimed')
    for leg in legs:
        body = {k: v for k, v in leg.items() if k != 'evidenceRefs'}
        body['status'] = 'PASS'
        body['exit'] = 0
        fp = write_json(os.path.join(fdir, '%s.%s.json' % (leg['caseId'], leg['legId'])), body)
        item = dict(body)
        item['evidenceRefs'] = [{'path': os.path.relpath(fp, REPO).replace('\\', '/'),
                                 'sha256': sha256(fp),
                                 'schemaVersion': 'leg-evidence/1',
                                 'recordId': body['recordId']}]
        claimed.append(item)
    return write_json(os.path.join(out_dir, 'legs-claimed-pass.json'), claimed)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--xml-dir', required=True, help='本轮绿轮的 surefire-reports')
    ap.add_argument('--log', required=True, help='本轮绿轮的 maven 日志')
    ap.add_argument('--red-xml-dir', default=RED_XML)
    ap.add_argument('--red-log', default=RED_LOG)
    ap.add_argument('--out', default=DEFAULT_OUT)
    a = ap.parse_args()
    os.makedirs(a.out, exist_ok=True)

    green_log = io.open(a.log, encoding='utf-8', errors='replace').read()
    assert 'BUILD SUCCESS' in green_log, '绿轮日志必须含 BUILD SUCCESS'
    assert 'Errors: 0' in green_log and 'Failures: 0' in green_log, '绿轮必须零失败零错误'

    # ---------- 相 A：绿轮 ----------
    run_green = write_json(os.path.join(a.out, 'run-green.json'),
                           {'runId': 'init-green-%s' % os.path.basename(a.xml_dir),
                            'exit': 0, 'kind': 'surefire', 'source': 'real-fresh-r127',
                            'logPath': os.path.relpath(a.log, REPO).replace('\\', '/')})
    emit_green = emit(a.xml_dir, run_green, os.path.join(a.out, 'green'))
    legs_green_p = os.path.join(a.out, 'green', 'legs.json')
    legs_green = json.load(io.open(legs_green_p, encoding='utf-8'))
    agg_green = aggregate(legs_green_p, os.path.join(a.out, 'agg-green'))

    parent_problems = {('%s.%s' % (l['caseId'], l['legId'])): (l.get('detail') or '')
                       for l in legs_green if 'parent-origin' in (l.get('detail') or '')}
    green_reasons = {}
    for r in agg_green.get('rejects') or []:
        green_reasons.setdefault('%s.%s' % (r.get('caseId'), r.get('legId')), []).extend(
            r.get('problems') or [])
    green_reason_kinds = {x.split(':')[0] for v in green_reasons.values() for x in v}

    # ---------- 相 B：红轮正控（伪造 PASS 必须仍被拒） ----------
    run_red = write_json(os.path.join(a.out, 'run-red.json'),
                         {'runId': 'init-red-%s' % os.path.basename(a.red_xml_dir),
                          'exit': 1, 'kind': 'surefire', 'source': 'real-fresh-1030',
                          'logPath': os.path.relpath(a.red_log, REPO).replace('\\', '/')})
    emit_red = emit(a.red_xml_dir, run_red, os.path.join(a.out, 'red'))
    legs_red = json.load(io.open(os.path.join(a.out, 'red', 'legs.json'), encoding='utf-8'))
    claimed_p = wrap_claimed_pass(legs_red, os.path.join(a.out, 'red'))
    agg_red = aggregate(claimed_p, os.path.join(a.out, 'agg-red-claimed'))
    red_by_leg = {}
    for r in agg_red.get('rejects') or []:
        red_by_leg.setdefault('%s.%s' % (r.get('caseId'), r.get('legId')), []).extend(
            r.get('problems') or [])

    # 关键强度修正（R127 冒烟发现的"误绿"口子）：只查 parent-origin 不够。
    # 单类绿轮会让 23 条腿变成 NOT_RUN，而它们同样"没有 parent-origin 问题"，
    # 于是旧检查会放行。必须逐腿要求 status==PASS（父原件层面真的跑过且干净），
    # 并要求映射里的 7 个类**都**在本轮执行（classesRun 对齐），否则一次
    # `-Dtest=单类` 的绿轮就能冒充 26 腿全绿。
    green_status = {}
    for leg in legs_green:
        green_status['%s.%s' % (leg['caseId'], leg['legId'])] = leg['status']
    not_pass = {k: v for k, v in green_status.items() if v != 'PASS'}
    mapped_classes = json.load(io.open(os.path.join(MOD, 'init-leg-map.json'),
                                       encoding='utf-8'))['classes']
    # classesRun 在父原件 run-record 里（emit 的 stdout 摘要只有 statuses）
    run_doc = json.load(io.open(emit_green['runRecord'], encoding='utf-8'))
    classes_run = run_doc.get('classesRun')

    checks = [
        ('A: 绿轮 26 腿逐条 status=PASS（父原件层面跑过且干净）',
         len(legs_green) == 26 and not not_pass),
        # 语义：映射里的 7 个类必须**都在本轮出现过**（全量跑 242 个类当然更好，
        # 不能反过来要求"恰好 7 个"——那会把一次正经全量 run 判成失败）。
        ('A: 映射内 %d 个类本轮都出现过（classesRun=%s）'
         % (len(mapped_classes), classes_run),
         set(mapped_classes) <= set(run_doc.get('classes') or {})),
        ('A: 无任何 parent-origin 问题', not parent_problems),
        ('A: 干净也不等于可签（verified=0，无 candidate 身份）',
         agg_green['stats']['verified'] == 0 and agg_green['stats']['passCases'] == 0),
        ('A: 绿轮被拒的唯一原因是身份缺失',
         green_reason_kinds <= IDENTITY_ONLY),
        ('B: 红轮伪造 PASS 仍被拒（verified=0）',
         agg_red['stats']['verified'] == 0),
        ('B: 3 条真红腿命中 parent-origin-class-not-clean',
         all(any('parent-origin-class-not-clean' in x for x in red_by_leg.get(k, []))
             for k in RED_LEGS)),
    ]
    failed = [n for n, ok in checks if not ok]
    print(json.dumps({
        'greenEmit': emit_green,
        'greenLegs': len(legs_green),
        'greenClassesRun': classes_run,
        'greenNotPass': not_pass,
        'greenParentProblems': parent_problems,
        'greenRejectReasonKinds': sorted(green_reason_kinds),
        'greenStats': {k: agg_green['stats'][k] for k in
                       ('verified', 'rejected', 'passCases', 'passLegs')},
        'redEmit': emit_red,
        'redClaimedStats': {k: agg_red['stats'][k] for k in ('verified', 'rejected', 'passCases')},
        'redLegProblems': {k: red_by_leg.get(k) for k in RED_LEGS},
        'checks': dict(checks),
        'verdict': 'PASS' if not failed else 'FAIL: ' + '; '.join(failed),
    }, ensure_ascii=False, indent=1))
    return 0 if not failed else 1


if __name__ == '__main__':
    sys.exit(main())
