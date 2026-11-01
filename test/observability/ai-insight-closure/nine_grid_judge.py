#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""
H127-04：指标九格精确持久化判定器（v2——2026-10-28 审核返修）。

v2 修复（§34 H127-04 / 复核-1028）：
- 正向 metrics 必须提供【本格精确身份】（identityScope='exact' + identity 列/值），
  仅给全库计数（identityScope 缺省/total）→ FAIL
- 任何格 queryExit 非 0 / queryError 非空 → FAIL（SQL 42001 等错误必须被消费）
- 六负格每格必须有：具体身份（列+值）、可执行 SQL 原件、payloadSha、
  baselineTakenAt <= sentAt（时间序）、httpStatus 严格 401（403 代 401 → FAIL）
- 六负格缺身份/缺原件/缺摘要 → FAIL（不再接受"独立身份计数"这类模糊描述）
- CLI judge：任何 FAIL → 退出码非零

每格合同字段：
  正格：httpStatus, identity{column,value,scope:exact}, rawCount(int>=1),
        rawQuery(可执行 SQL), queryExit=0, payloadSha, exit=0
  负格：httpStatus=401, identity{column,value}, rawBaseline(int), rawAfter(int),
        rawQuery, queryExit=0, payloadSha, baselineTakenAt<=sentAt, exit=0
"""
import io
import json
import sys
from datetime import datetime

SIGNALS = ('traces', 'logs', 'metrics')


def _parse_iso(v):
    """ISO 解析：必须带时区（审核反例：无时区/截断时区视为非法）。返回 aware datetime 或 None。"""
    s = str(v or '').strip()
    if len(s) < 20 or s[-1] in ('Z', 'z'):
        if s.endswith('Z') or s.endswith('z'):
            s = s[:-1] + '+00:00'
        else:
            return None  # 无时区=非法
    try:
        dt = datetime.fromisoformat(s)
    except ValueError:
        return None
    return dt if dt.tzinfo else None


def _time_ok(baseline_taken_at, sent_at):
    """baseline 必须早于等于投送；两者都必须是带时区合法 ISO；归一 UTC 比较。"""
    b = _parse_iso(baseline_taken_at)
    s = _parse_iso(sent_at)
    if b is None or s is None:
        return False
    return b <= s


def judge(cells):
    verdicts = {}
    problems = []
    for name, c in cells.items():
        v = {'cell': name, 'problems': []}
        is_pos = name.endswith('-pos')
        if not isinstance(c, dict):
            v['problems'].append('cell-not-object')
            v['verdict'] = 'FAIL'
            verdicts[name] = v
            problems.append(v)
            continue
        # 通用：查询错误必须消费
        if c.get('queryExit') is not None and c.get('queryExit') != 0:
            v['problems'].append('query-exit-%s' % c.get('queryExit'))
        if c.get('queryError'):
            v['problems'].append('query-error:%s' % str(c.get('queryError'))[:60])
        if not c.get('rawQuery'):
            v['problems'].append('missing-rawQuery')
        else:
            rq = str(c['rawQuery']).strip().upper()
            # 审核反例：说明文字冒充 SQL → 拒
            if not (rq.startswith('SELECT') or rq.startswith('WITH')) or ' FROM ' not in rq:
                v['problems'].append('rawQuery-not-SQL')
        if c.get('queryExit') is None:
            v['problems'].append('missing-queryExit')  # 审核反例：缺 queryExit → 拒
        if not c.get('payloadSha'):
            v['problems'].append('missing-payloadSha')
        ident = c.get('identity') or {}
        if not (isinstance(ident, dict) and ident.get('column') and ident.get('value')):
            v['problems'].append('missing-identity')

        if is_pos:
            if c.get('httpStatus') not in (200, 202):
                v['problems'].append('pos-http-%s' % c.get('httpStatus'))
            # v3：scope 必须是"已定位到持久化行"，且不得只是自填标签——
            # 判定器自己要求 rawCount 恰为 1，并在 identityChecks 存在时逐项复核。
            if ident.get('scope') != 'persisted-row':
                v['problems'].append('identity-not-persisted-row-scope')
            raw = c.get('rawCount')
            if not isinstance(raw, int) or isinstance(raw, bool):
                v['problems'].append('rawCount-not-int')
            elif raw != 1:
                # 0 = 没落库；>1 = 身份不唯一（别格/别窗样本冒领）⇒ 都不是本格证据
                v['problems'].append('pos-rawCount-not-exactly-1:%d' % raw)
            if c.get('responseJsonOk') is not True:
                v['problems'].append('pos-response-not-json')
            for chk_name, chk in (c.get('identityChecks') or {}).items():
                if chk.get('count') != 1:
                    v['problems'].append('identity-check-%s-count-%s' % (chk_name, chk.get('count')))
                if chk.get('queryExit') != 0:
                    v['problems'].append('identity-check-%s-query-exit-%s'
                                         % (chk_name, chk.get('queryExit')))
            if c.get('exit') != 0:
                v['problems'].append('nonzero-exit')
        else:
            if c.get('httpStatus') != 401:
                v['problems'].append('neg-http-%s(expect-401)' % c.get('httpStatus'))
            base, after = c.get('rawBaseline'), c.get('rawAfter')
            if not isinstance(base, int) or isinstance(base, bool) or \
               not isinstance(after, int) or isinstance(after, bool):
                v['problems'].append('raw-baseline-or-after-not-int')
            elif after != base:
                v['problems'].append('neg-raw-diff-%d' % (after - base))
            if not _time_ok(c.get('baselineTakenAt'), c.get('sentAt')):
                v['problems'].append('baseline-not-before-send')
            if c.get('exit') != 0:
                v['problems'].append('nonzero-exit')
        v['verdict'] = 'PASS' if not v['problems'] else 'FAIL'
        if v['problems']:
            problems.append(v)
        verdicts[name] = v

    required = {'%s-%s' % (s, k) for s in SIGNALS for k in ('pos', 'neg-none', 'neg-wrong')}
    for m in sorted(required - set(cells)):
        verdicts[m] = {'cell': m, 'verdict': 'FAIL', 'problems': ['cell-not-executed']}
        problems.append(verdicts[m])
    stats = {'cells': len(verdicts),
             'PASS': sum(1 for v in verdicts.values() if v['verdict'] == 'PASS'),
             'FAIL': sum(1 for v in verdicts.values() if v['verdict'] == 'FAIL')}

    # 审核反例：跨格重复身份 → 相关格降 FAIL（stats 派生重算）
    seen_ids = {}
    for name, c in cells.items():
        ident = (c.get('identity') or {}) if isinstance(c, dict) else {}
        key = (str(ident.get('column')), str(ident.get('value')))
        if key != ('None', 'None'):
            if key in seen_ids:
                for nm in (name, seen_ids[key]):
                    rec = verdicts.get(nm)
                    if rec and rec['verdict'] == 'PASS':
                        rec['problems'].append('duplicate-identity:%s' % name)
                        rec['verdict'] = 'FAIL'
            else:
                seen_ids[key] = name
    stats['PASS'] = sum(1 for v in verdicts.values() if v['verdict'] == 'PASS')
    stats['FAIL'] = sum(1 for v in verdicts.values() if v['verdict'] == 'FAIL')
    return verdicts, stats, problems


def _selftest():
    ok = []

    def expect(name, cond):
        ok.append((name, cond))

    def pos(sig='traces', **over):
        base = {'httpStatus': 200,
                'identity': {'column': 'operation_name', 'value': 'pos-' + sig,
                             'scope': 'persisted-row'},
                'rawCount': 1, 'rawQuery': 'SELECT COUNT(*) FROM spans WHERE operation_name=pos-' + sig,
                'queryExit': 0, 'payloadSha': 'a' * 16, 'exit': 0,
                'responseJsonOk': True}
        base.update(over)
        return base

    def neg(sig='traces', tok='none', **over):
        base = {'httpStatus': 401,
                'identity': {'column': 'operation_name', 'value': 'neg-%s-%s' % (tok, sig)},
                'rawBaseline': 0, 'rawAfter': 0,
                'rawQuery': 'SELECT COUNT(*) FROM spans WHERE operation_name=neg-%s-%s' % (tok, sig),
                'queryExit': 0, 'payloadSha': 'b' * 16,
                'baselineTakenAt': '2026-10-28T09:00:00+08:00', 'sentAt': '2026-10-28T09:01:00+08:00',
                'exit': 0}
        base.update(over)
        return base

    def grid(**cell_over):
        cells = {}
        for s in SIGNALS:
            ov_p = cell_over.get('%s-pos' % s, {})
            ov_p.pop('sig', None)
            cells['%s-pos' % s] = pos(s, **ov_p)
            for k in ('neg-none', 'neg-wrong'):
                key = '%s-%s' % (s, k)
                ov = dict(cell_over.get(key, {}))
                ov.pop('sig', None)
                ov.pop('tok', None)
                cells[key] = neg(s, k.split('-')[1], **ov)
        return cells

    # G1 全合同九格 → 9 PASS
    v, st, p = judge(grid())
    expect('G1 full-contract-9PASS', st['PASS'] == 9 and st['FAIL'] == 0)

    # R1 正向 metrics 只给全库计数（无 scope=exact）→ FAIL（审核反例）
    v, st, p = judge(grid(**{'metrics-pos': {'identity': {'column': 'metric_id', 'value': 'RUN-011'}}}))
    expect('R1 metric-whole-db-count-FAIL',
           v['metrics-pos']['verdict'] == 'FAIL'
           and any(pr.startswith('identity-not-persisted-row-scope')
                   for pr in v['metrics-pos']['problems']))

    # R2 六负格查询 exit=9 → FAIL（审核反例）
    bad = dict(neg(), queryExit=9)
    v, st, p = judge(grid(**{'traces-neg-none': bad}))
    expect('R2 neg-query-exit9-FAIL', v['traces-neg-none']['verdict'] == 'FAIL')

    # R3 SQL 42001 错误值未消费 → FAIL（审核反例：数值查询记录 SQL 错误）
    v, st, p = judge(grid(**{'metrics-pos': pos(queryError='Syntax error [42001-232]')}))
    expect('R3 query-error-consumed-FAIL', v['metrics-pos']['verdict'] == 'FAIL'
           and any(pr.startswith('query-error') for pr in v['metrics-pos']['problems']))

    # R4 负格缺身份/缺载荷摘要 → FAIL（审核反例；显式剔除默认字段）
    cells4 = grid()
    bad4 = cells4['logs-neg-wrong']
    bad4.pop('identity')
    bad4.pop('payloadSha')
    cells4['logs-neg-wrong'] = bad4
    v, st, p = judge(cells4)
    expect('R4 neg-missing-identity-sha-FAIL', v['logs-neg-wrong']['verdict'] == 'FAIL')

    # R5 baseline 晚于投送 → FAIL（审核反例）
    v, st, p = judge(grid(**{'traces-neg-none': neg(baselineTakenAt='2026-10-28T09:05:00+08:00',
                                                    sentAt='2026-10-28T09:01:00+08:00')}))
    expect('R5 baseline-after-send-FAIL', v['traces-neg-none']['verdict'] == 'FAIL')

    # R6 403 代 401 → FAIL（审核反例）
    v, st, p = judge(grid(**{'traces-neg-none': neg(httpStatus=403)}))
    expect('R6 403-for-401-FAIL', v['traces-neg-none']['verdict'] == 'FAIL')

    # R7 整格缺执行 → FAIL
    cells = grid()
    cells.pop('metrics-neg-wrong')
    v, st, p = judge(cells)
    expect('R7 missing-cell-FAIL', v['metrics-neg-wrong']['verdict'] == 'FAIL')

    # R8 负向落库 → FAIL
    v, st, p = judge(grid(**{'logs-neg-none': neg(rawAfter=3)}))
    expect('R8 neg-landed-FAIL', v['logs-neg-none']['verdict'] == 'FAIL')

    # ===== v4 新增（2026-10-30 五轮复核反例）=====
    # CE-A：目标指标没落库、别的同窗样本让总数 +1 ⇒ 声称 rawCount=2 仍 PASS 就是误绿
    v, st, p = judge(grid(**{'metrics-pos': pos('metrics', rawCount=2)}))
    expect('CE-A rawCount!=1 (borrowed sample) FAIL',
           v['metrics-pos']['verdict'] == 'FAIL'
           and any(pr.startswith('pos-rawCount-not-exactly-1')
                   for pr in v['metrics-pos']['problems']))
    # CE-B：HTTP 200 但正文不是 JSON ⇒ 不得通过
    v, st, p = judge(grid(**{'traces-pos': pos('traces', responseJsonOk=False)}))
    expect('CE-B HTTP200 non-JSON body FAIL',
           v['traces-pos']['verdict'] == 'FAIL'
           and 'pos-response-not-json' in v['traces-pos']['problems'])
    # CE-C：固定标签没命中 ⇒ 不是本格落库
    v, st, p = judge(grid(**{'metrics-pos': pos('metrics', identityChecks={
        'fixedTag': {'count': 0, 'queryExit': 0}})}))
    expect('CE-C fixedTag miss FAIL',
           v['metrics-pos']['verdict'] == 'FAIL'
           and any(pr.startswith('identity-check-fixedTag')
                   for pr in v['metrics-pos']['problems']))

    # ===== v3 新增（2026-10-28 第二轮审核反例）=====
    # V1 缺 queryExit → FAIL
    v, st, p = judge(grid(**{'traces-pos': pos(sig='traces', queryExit=None)}))
    expect('V1 missing-queryExit-FAIL', v['traces-pos']['verdict'] == 'FAIL')

    # V2 说明文字冒充 SQL → FAIL
    v, st, p = judge(grid(**{'logs-pos': pos(sig='logs', rawQuery='negative logs/none: independent identity count')}))
    expect('V2 prose-not-SQL-FAIL', v['logs-pos']['verdict'] == 'FAIL')

    # V3 六负重复身份（neg-none 与 neg-wrong 同身份）→ 相关格 FAIL
    cells_dup = grid()
    cells_dup['traces-neg-wrong']['identity'] = dict(cells_dup['traces-neg-none']['identity'])
    v, st, p = judge(cells_dup)
    expect('V3 duplicate-identity-FAIL',
           v['traces-neg-wrong']['verdict'] == 'FAIL'
           and any('duplicate-identity' in x for x in v['traces-neg-wrong']['problems']))

    # V4 非法时间（zzz）→ FAIL
    v, st, p = judge(grid(**{'metrics-neg-none': neg(sig='metrics', tok='none',
                                                     baselineTakenAt='zzz')}))
    expect('V4 illegal-time-FAIL', v['metrics-neg-none']['verdict'] == 'FAIL')

    # V5 时区截断（naive 时间）→ FAIL（审核反例：无时区基线晚于投送也能过）
    v, st, p = judge(grid(**{'traces-neg-wrong': neg(sig='traces', tok='wrong',
                                                     baselineTakenAt='2026-10-28T09:05:00',
                                                     sentAt='2026-10-28T09:01:00+08:00')}))
    expect('V5 naive-time-FAIL', v['traces-neg-wrong']['verdict'] == 'FAIL')

    # V6 ISO 带时区且反序 → FAIL（对照 V5：带时区才比较）
    v, st, p = judge(grid(**{'traces-neg-wrong': neg(sig='traces', tok='wrong',
                                                     baselineTakenAt='2026-10-28T09:05:00+08:00',
                                                     sentAt='2026-10-28T09:01:00+08:00')}))
    expect('V6 tz-aware-reversed-FAIL', v['traces-neg-wrong']['verdict'] == 'FAIL')

    failed = [(n, c) for n, c in ok if not c]
    print('selftest cases:', len(ok), 'failed:', len(failed))
    for n, c in failed:
        print('  FAILED:', n)
    return 0 if not failed else 1


def main():
    if len(sys.argv) >= 2 and sys.argv[1] == 'selftest':
        return _selftest()
    if len(sys.argv) >= 3 and sys.argv[1] == 'judge':
        data = json.load(io.open(sys.argv[2], encoding='utf-8'))
        v, stats, problems = judge(data['cells'])
        print(json.dumps({'verdicts': v, 'stats': stats, 'problems': problems},
                         ensure_ascii=False, indent=2))
        return 0 if stats['FAIL'] == 0 and stats['cells'] == 9 else 1
    print(__doc__)
    return 2


if __name__ == '__main__':
    sys.exit(main())
