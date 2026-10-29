#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""
H127-11：原 50 案 175 条 requiredLegs 严格聚合器（v4——2026-10-29 八轮终局复核返修）。

v2 修复（§34 H127-11 / 复核-1028）：
- PASS 硬门槛补齐：producer/mode 必填；exit 必须显式 int 0；evidenceRefs 每个引用
  必须指向【存在的文件】（相对仓根解析）；SHA 字段必须 64 位 hex；
  sourceSha/artifactSha/configSha 三件在 PASS 时必填
- CLI aggregate：存在 rejects / FAIL 时【退出码非零】——不再"仅 reject 列表却 exit 0"
- 统计仍由结果派生；授权外 8 例 EXTERNAL 分账

v3 修复（第二轮审核）：证据内容 status/verdict=FAIL 拒收；producer/mode 对合同校验；
artifactSha 与 artifactPath 内容绑定；缺 artifactPath 拒收。

v4 修复（复核-1029 §4 / 82§31.1，反例 C1~C7 见 tmp/test/p0-counterexamples.py）：
- 坏 JSON / 读取失败【拒收】，不再 catch 放行（C1）
- 证据 JSON 递归扫描嵌套 status/verdict，FAIL/ERROR 子记录拒收（C2）
- 证据顶层 runId/producer/exit 与腿条目互核，不一致拒收（C3/C7）
- sourceSha/configSha 必须有 sourcePath/configPath 内容绑定；全同字符占位 SHA 拒收；
  source/config 不得用无关联 jar SHA 充当（C4/C6）
- EXTERNAL 配置化（external-scope.json 可列纳验案）；EXTERNAL 案有真实 FAIL 腿
  时如实裁 FAIL，FAIL 不被 EXTERNAL 隐藏（C5）
- 输出 coverage/verified/rejected/missing/exceptions 分别计数；签收 exit 仅根据
  适用必需集合
- typed adapter 骨架：每种 producer 可挂专用校验，未注册 producer 走核心合同

leg-results.json 每条 PASS 腿的合同字段：
  caseId, legId, status=PASS, runId, producer, mode, exit=0,
  sourceSha+sourcePath, artifactSha+artifactPath, configSha+configPath,
  evidenceRefs[string 路径 或 {path, sha256, jsonPointer|recordId, schemaVersion}]
"""
import io
import json
import os
import re
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
REPO_ROOT = os.path.abspath(os.path.join(HERE, '..', '..', '..'))
REGISTRY = os.path.join(HERE, 'case-registry.json')
EXTERNAL_SCOPE = os.path.join(HERE, 'external-scope.json')
VALID_STATUS = {'PASS', 'FAIL', 'NOT_RUN', 'BLOCKED'}
# 复核-1029 §4：授权状态来自明确范围记录，不硬编码排除；FAIL 不能被 EXTERNAL 隐藏
EXTERNAL_CASES_DEFAULT = {
    'AIC-PERF-01', 'AIC-PERF-02', 'AIC-PERF-03', 'AIC-PERF-04', 'AIC-PERF-05',
    'AIC-SHARED-01', 'AIC-SHARED-02', 'AIC-SHARED-03',
}
HEX64 = re.compile(r'^[0-9a-fA-F]{64}$')
# 占位 SHA：单字符全量重复（复核实测 24 条 configSha=64a）
_PLACEHOLDER_RE = re.compile(r'^(.)\1{63}$')
_BAD_SUB_STATUS = {'FAIL', 'ERROR'}


def _resolve_ref(p):
    """相对路径解析：REPO_ROOT 优先；干净导出树（无 test/ 前缀层）回退 HERE 同名文件。
    找不到时返回 REPO_ROOT 拼接结果，由上层如实报 missing（fail-closed 语义不变）。
    干净树复跑（D729-08）：selftest 的 reg_rel/sourcePath/configPath/artifactPath/
    evidenceRefs 在导出树内按 basename 回退到随树拷贝的 case-registry.json。"""
    if os.path.isabs(p):
        return p
    full = os.path.join(REPO_ROOT, p)
    if os.path.isfile(full):
        return full
    local = os.path.join(HERE, os.path.basename(p))
    if os.path.isfile(local):
        return local
    return full


def load_registry():
    reg = json.load(io.open(REGISTRY, encoding='utf-8'))
    if not isinstance(reg, dict) or not isinstance(reg.get('cases'), list) or not reg['cases']:
        raise ValueError('registry bad structure')
    return {c['caseId']: c for c in reg['cases']}


def load_external_scope():
    """外部授权范围配置化：external-scope.json 的 accepted 案按真实结果参加准出。
    文件不存在时维持默认 EXTERNAL 集合（不改变既有分账行为）。"""
    accepted = set()
    if os.path.isfile(EXTERNAL_SCOPE):
        cfg = json.load(io.open(EXTERNAL_SCOPE, encoding='utf-8'))
        accepted = set(cfg.get('accepted') or [])
    return accepted


def _sha256_file(path):
    import hashlib
    d = hashlib.sha256()
    with open(path, 'rb') as f:
        for chunk in iter(lambda: f.read(1 << 20), b''):
            d.update(chunk)
    return d.hexdigest()


def _iter_status_leaves(node, path='$'):
    """递归产出 (path, key, value)：所有名为 status/verdict 的字段。"""
    if isinstance(node, dict):
        for k, v in node.items():
            if k in ('status', 'verdict') and isinstance(v, (str, int)):
                yield ('%s.%s' % (path, k), str(v).upper())
            else:
                yield from _iter_status_leaves(v, '%s.%s' % (path, k))
    elif isinstance(node, list):
        for i, v in enumerate(node):
            yield from _iter_status_leaves(v, '%s[%d]' % (path, i))


def _resolve_pointer(doc, pointer):
    """极简 JSON Pointer（RFC 6901 / 前导）解析；解析失败返回 None。"""
    if not pointer or pointer == '$':
        return doc
    cur = doc
    for tok in pointer.lstrip('$/').split('/'):
        tok = tok.replace('~1', '/').replace('~0', '~')
        try:
            cur = cur[int(tok)] if isinstance(cur, list) else cur[tok]
        except (KeyError, IndexError, ValueError, TypeError):
            return None
    return cur


def _check_sha_binding(entry, sha_key, path_key, problems):
    """SHA 必须有同名 path 绑定且内容一致；全同字符占位 SHA 拒收（v4 C4/C6）。"""
    v = entry.get(sha_key)
    if not v:
        problems.append('PASS-without-%s' % sha_key)
        return
    if not (isinstance(v, str) and HEX64.match(v)):
        problems.append('%s-not-hex64' % sha_key)
        return
    if _PLACEHOLDER_RE.match(v):
        problems.append('%s-placeholder' % sha_key)
        return
    p = entry.get(path_key)
    if not p:
        problems.append('PASS-without-%s' % path_key)
        return
    full = _resolve_ref(p)
    if not os.path.isfile(full):
        problems.append('%s-missing:%s' % (path_key, p))
        return
    if _sha256_file(full) != v.lower():
        problems.append('%s-content-mismatch' % sha_key)


def _check_evidence_refs(entry, problems):
    """v4：每个 evidenceRef 读取/解码/定位失败均不可转空成功（82§31.1）。
    string 形式 = 整文件扫描（嵌套 FAIL 拒收 + run/producer/exit 互核）；
    dict 形式 = path+sha256+jsonPointer|recordId+schemaVersion 精确定位记录。"""
    for ref in entry.get('evidenceRefs') or []:
        if isinstance(ref, dict):
            _check_typed_ref(entry, ref, problems)
            continue
        if not ref:
            problems.append('empty-evidenceRef')
            continue
        path = _resolve_ref(ref)
        if not os.path.isfile(path):
            problems.append('evidence-file-missing:%s' % ref)
            continue
        if not ref.lower().endswith('.json'):
            continue
        try:
            content = json.load(io.open(path, encoding='utf-8'))
        except (ValueError, OSError) as e:
            # v4 C1：坏 JSON/读取失败拒收，不再 pass
            problems.append('evidence-unreadable:%s:%s' % (type(e).__name__, ref))
            continue
        # v4 C2：嵌套子记录 FAIL/ERROR 拒收（fail-closed：无定位能力的 string 引用
        # 只允许整体干净文件；带 FAIL 子记录的父文档须用 dict+jsonPointer 定位 PASS 腿）
        for spath, val in _iter_status_leaves(content):
            if val in _BAD_SUB_STATUS:
                problems.append('evidence-content-not-pass:nested=%s:%s@%s' % (val, ref, spath))
        # v4 C3/C7：证据顶层 runId/producer/exit 与腿条目互核
        if isinstance(content, dict):
            er = content.get('runId')
            if er is not None and entry.get('runId') and str(er) != str(entry['runId']):
                problems.append('evidence-run-mismatch:%s!=%s:%s' % (er, entry['runId'], ref))
            ep = content.get('producer')
            if ep is not None and entry.get('producer') and str(ep) != str(entry['producer']):
                problems.append('evidence-producer-mismatch:%s!=%s:%s' % (ep, entry['producer'], ref))
            ee = content.get('exit')
            if isinstance(ee, int) and not isinstance(ee, bool) and entry.get('exit') is not None:
                if ee != entry['exit']:
                    problems.append('evidence-exit-mismatch:%s!=%s:%s' % (ee, entry['exit'], ref))


def _check_typed_ref(entry, ref, problems):
    """dict 形式 evidenceRef：path+sha256+定位（jsonPointer|recordId）+schemaVersion。"""
    rid = ref.get('path') or '<no-path>'
    for k in ('path', 'sha256', 'schemaVersion'):
        if not ref.get(k):
            problems.append('typed-ref-missing-%s:%s' % (k, rid))
            return
    if not (ref.get('jsonPointer') or ref.get('recordId')):
        problems.append('typed-ref-missing-locator:%s' % rid)
        return
    path = _resolve_ref(ref['path'])
    if not os.path.isfile(path):
        problems.append('evidence-file-missing:%s' % ref['path'])
        return
    if _sha256_file(path) != str(ref['sha256']).lower():
        problems.append('typed-ref-sha-mismatch:%s' % rid)
        return
    try:
        doc = json.load(io.open(path, encoding='utf-8'))
    except (ValueError, OSError) as e:
        problems.append('evidence-unreadable:%s:%s' % (type(e).__name__, rid))
        return
    target = _resolve_pointer(doc, ref.get('jsonPointer'))
    if target is None:
        problems.append('typed-ref-locator-unresolved:%s' % rid)
        return
    if not isinstance(target, dict):
        problems.append('typed-ref-locator-not-record:%s' % rid)
        return
    st = str(target.get('status', target.get('verdict', ''))).upper()
    if st in _BAD_SUB_STATUS or st == 'NOT_RUN':
        problems.append('evidence-content-not-pass:located=%s:%s' % (st, rid))
    # 定位记录的 case/leg/run 与 expected 互核（清单提供的 expected 优先于来件自填）
    for ek, lk in (('caseId', 'expectedCaseId'), ('legId', 'expectedLegId'), ('runId', 'expectedRunId')):
        if ref.get(lk) and str(target.get(ek)) != str(ref[lk]):
            problems.append('typed-ref-%s-mismatch:%s!=%s:%s' % (ek, target.get(ek), ref[lk], rid))


def _pass_gate_problems(entry, case=None):
    """PASS 腿的来源/原件/退出码合同校验（v4：82§31.1 原件消费者合同）。"""
    problems = []
    if not entry.get('runId'):
        problems.append('PASS-without-runId')
    producer = entry.get('producer')
    if not producer:
        problems.append('PASS-without-producer')
    elif case is not None and case.get('producer') and producer != case['producer']:
        problems.append('producer-mismatch:%s!=%s' % (producer, case['producer']))
    if not entry.get('mode'):
        problems.append('PASS-without-mode')
    elif case is not None and case.get('modes') and entry['mode'] not in case['modes']:
        problems.append('mode-not-in-contract:%s' % entry['mode'])
    exit_val = entry.get('exit')
    if not isinstance(exit_val, int) or isinstance(exit_val, bool):
        problems.append('PASS-without-explicit-int-exit')
    elif exit_val != 0:
        problems.append('PASS-with-nonzero-exit-%d' % exit_val)
    # v4：三 SHA 全部要求内容绑定 + 占位拒收（C4/C6：source/config 不得用无关联 SHA 充当）
    _check_sha_binding(entry, 'sourceSha', 'sourcePath', problems)
    _check_sha_binding(entry, 'configSha', 'configPath', problems)
    _check_sha_binding(entry, 'artifactSha', 'artifactPath', problems)
    refs = entry.get('evidenceRefs') or []
    if not refs:
        problems.append('PASS-without-evidenceRefs')
    else:
        _check_evidence_refs(entry, problems)
    return problems


# typed adapter 骨架（82§31.1）：未注册 producer 走核心合同；专用 adapter 后续按需挂载
ADAPTERS = {}


def aggregate(registry, leg_results, external_accepted=None):
    accepted = external_accepted if external_accepted is not None else set()
    rejects = []
    results = {}
    for entry in leg_results:
        case_id = entry.get('caseId')
        leg_id = entry.get('legId')
        if case_id not in registry:
            rejects.append({'reason': 'unknown-caseId', 'caseId': case_id, 'legId': leg_id})
            continue
        case = registry[case_id]
        required = case.get('requiredLegs', [])
        optional = case.get('optionalLegs', [])
        if leg_id not in required and leg_id not in optional:
            rejects.append({'reason': 'unknown-legId', 'caseId': case_id, 'legId': leg_id})
            continue
        key = (case_id, leg_id)
        if key in results:
            rejects.append({'reason': 'duplicate-leg', 'caseId': case_id, 'legId': leg_id})
            continue
        status = entry.get('status')
        if status not in VALID_STATUS:
            rejects.append({'reason': 'invalid-status', 'caseId': case_id, 'legId': leg_id,
                            'status': status})
            continue
        if status == 'PASS':
            adapter = ADAPTERS.get(entry.get('producer'), _pass_gate_problems)
            problems = adapter(entry, case)
            if problems:
                rejects.append({'reason': 'pass-gate-violation', 'caseId': case_id,
                                'legId': leg_id, 'problems': problems})
                continue
        results[key] = entry

    case_verdicts = {}
    verified_legs = 0
    missing_legs = 0
    for case_id in registry:
        case = registry[case_id]
        required = case.get('requiredLegs', [])
        legs = []
        for leg_id in required:
            entry = results.get((case_id, leg_id))
            if entry is None:
                legs.append({'legId': leg_id, 'required': True, 'status': 'NOT_RUN',
                             'note': 'missing-result'})
                missing_legs += 1
            else:
                if entry['status'] == 'PASS':
                    verified_legs += 1
                legs.append({'legId': leg_id, 'required': True, 'status': entry['status'],
                             'runId': entry.get('runId'),
                             'evidenceRefs': entry.get('evidenceRefs', [])})
        statuses = [l['status'] for l in legs]
        external = case_id in EXTERNAL_CASES_DEFAULT and case_id not in accepted
        if external and 'FAIL' not in statuses:
            # v4 C5：EXTERNAL 案存在真实 FAIL 腿时如实裁 FAIL，不被 EXTERNAL 隐藏
            verdict = 'EXTERNAL'
        elif statuses and all(s == 'PASS' for s in statuses):
            verdict = 'PASS'
        elif 'FAIL' in statuses:
            verdict = 'FAIL'
        elif 'BLOCKED' in statuses:
            verdict = 'BLOCKED'
        else:
            verdict = 'NOT_RUN'
        case_verdicts[case_id] = {'verdict': verdict, 'legs': legs}

    stats = {}
    for v in case_verdicts.values():
        stats[v['verdict']] = stats.get(v['verdict'], 0) + 1
    total_legs = sum(len(c.get('requiredLegs', [])) for c in registry.values())
    pass_legs = sum(1 for v in case_verdicts.values() for l in v['legs'] if l['status'] == 'PASS')
    n_external = sum(1 for k, v in case_verdicts.items()
                     if k in EXTERNAL_CASES_DEFAULT and k not in accepted)
    # v4：coverage/verified/rejected/missing/exceptions 分别计数（82§31.1）
    stats.update({'totalCases': len(registry), 'totalRequiredLegs': total_legs,
                  'passLegs': pass_legs, 'rejects': len(rejects),
                  'rejected': len(rejects),
                  'coverage': {'verifiedLegs': verified_legs, 'totalRequiredLegs': total_legs},
                  'verified': verified_legs, 'missing': missing_legs,
                  'exceptions': n_external})
    return case_verdicts, stats, rejects


def _selftest():
    registry = load_registry()
    ok = []

    def expect(name, cond):
        ok.append((name, cond))

    case_id = 'AIC-RUN-02'
    legs = registry[case_id]['requiredLegs']

    # 既有 9 项（v1）
    cv, st, rj = aggregate(registry, [
        {'caseId': case_id, 'legId': legs[0], 'status': 'PASS', 'runId': 'r1',
         'evidenceRefs': ['x.json']}])
    expect('R1 missing-leg-not-PASS', cv[case_id]['verdict'] != 'PASS')
    cv, st, rj = aggregate(registry, [
        {'caseId': 'AIC-NOPE-99', 'legId': 'w', 'status': 'PASS', 'runId': 'r',
         'evidenceRefs': ['x.json']}])
    expect('R2 unknown-caseId-rejected', any(r['reason'] == 'unknown-caseId' for r in rj))
    cv, st, rj = aggregate(registry, [
        {'caseId': 'AIC-RUN-01', 'legId': legs[0], 'status': 'PASS', 'runId': 'r',
         'evidenceRefs': ['x.json']}])
    expect('R3 cross-case-leg-rejected', any(r['reason'] == 'unknown-legId' for r in rj))
    cv, st, rj = aggregate(registry, [
        {'caseId': case_id, 'legId': legs[0], 'status': 'PASS', 'runId': '', 'evidenceRefs': ['x.json']}])
    expect('R4 pass-without-runId-rejected', any(r['reason'] == 'pass-gate-violation' for r in rj))
    cv, st, rj = aggregate(registry, [
        {'caseId': case_id, 'legId': legs[0], 'status': 'PASS', 'runId': 'r', 'evidenceRefs': []}])
    expect('R5 pass-without-evidence-rejected', any(r['reason'] == 'pass-gate-violation' for r in rj))
    cv, st, rj = aggregate(registry, [
        {'caseId': case_id, 'legId': legs[0], 'status': 'GREEN', 'runId': 'r', 'evidenceRefs': ['x.json']}])
    expect('R6 invalid-status-rejected', any(r['reason'] == 'invalid-status' for r in rj))
    cv, st, rj = aggregate(registry, [])
    expect('R8 external-not-PASS', cv['AIC-PERF-01']['verdict'] == 'EXTERNAL'
           and st.get('PASS', 0) == 0)

    # ===== v2 新增（2026-10-28 审核反例，修复前误绿）=====
    def full_pass(**over):
        reg_rel = 'test/observability/ai-insight-closure/case-registry.json'
        reg_abs = _resolve_ref(reg_rel)
        reg_sha = _sha256_file(reg_abs)
        base = {'caseId': case_id, 'legId': legs[0], 'status': 'PASS', 'runId': 'rv2',
                'producer': 'runner', 'mode': 'Prepare', 'exit': 0,
                'sourceSha': reg_sha, 'sourcePath': reg_rel,
                'artifactSha': reg_sha, 'configSha': reg_sha, 'configPath': reg_rel,
                'artifactPath': reg_rel,
                'evidenceRefs': [reg_rel]}
        base.update(over)
        return base

    # R9 证据文件不存在 → 拒收（审核反例 1）
    cv, st, rj = aggregate(registry, [full_pass(evidenceRefs=['no/such/evidence-file.json'])])
    expect('R9 evidence-file-missing-rejected',
           any(r['reason'] == 'pass-gate-violation'
               and any('evidence-file-missing' in p for p in r['problems']) for r in rj))

    # R10 SHA 非 hex64 → 拒收（审核反例 2）
    cv, st, rj = aggregate(registry, [full_pass(sourceSha='shortsha')])
    expect('R10 bad-sha-rejected',
           any(any('sourceSha-not-hex64' in p for p in r['problems'])
               for r in rj if r['reason'] == 'pass-gate-violation'))

    # R11 exit=9 → 拒收（审核反例 3）
    cv, st, rj = aggregate(registry, [full_pass(exit=9)])
    expect('R11 exit9-rejected',
           any(any('PASS-with-nonzero-exit-9' in p for p in r['problems'])
               for r in rj if r['reason'] == 'pass-gate-violation'))

    # R12 缺 producer/mode → 拒收
    cv, st, rj = aggregate(registry, [full_pass(producer='', mode='')])
    expect('R12 missing-producer-mode-rejected',
           any(any('without-producer' in p or 'without-mode' in p for p in r['problems'])
               for r in rj if r['reason'] == 'pass-gate-violation'))

    # G2 全合同字段齐 + 证据真实存在 → 腿可 PASS（案仍需全腿）
    cv, st, rj = aggregate(registry, [full_pass()])
    expect('G2 full-contract-leg-accepted', len(rj) == 0
           and cv[case_id]['legs'][0]['status'] == 'PASS')

    # ===== v3 新增（2026-10-28 第二轮审核反例）=====
    # W1 证据原件内容实际 FAIL（status=FAIL）→ 拒收
    import tempfile
    td = tempfile.mkdtemp()
    ev = os.path.join(td, 'ev.json')
    io.open(ev, 'w', encoding='utf-8').write(json.dumps({'status': 'FAIL'}))
    cv, st, rj = aggregate(registry, [full_pass(evidenceRefs=[ev])])
    expect('W1 evidence-content-FAIL-rejected',
           any(any('evidence-content-not-pass' in p for p in r['problems'])
               for r in rj if r['reason'] == 'pass-gate-violation'))

    # W2 producer 与合同不一致 → 拒收
    cv, st, rj = aggregate(registry, [full_pass(producer='someone-else')])
    expect('W2 producer-mismatch-rejected',
           any(any('producer-mismatch' in p for p in r['problems'])
               for r in rj if r['reason'] == 'pass-gate-violation'))

    # W3 mode 不在合同 modes → 拒收
    cv, st, rj = aggregate(registry, [full_pass(mode='BogusMode')])
    expect('W3 mode-not-in-contract-rejected',
           any(any('mode-not-in-contract' in p for p in r['problems'])
               for r in rj if r['reason'] == 'pass-gate-violation'))

    # W4 artifactSha 与文件实际内容不符 → 拒收（v4：非占位异值 SHA）
    cv, st, rj = aggregate(registry, [full_pass(artifactSha='e' * 63 + 'f')])
    expect('W4 sha-content-mismatch-rejected',
           any(any('artifactSha-content-mismatch' in p for p in r['problems'])
               for r in rj if r['reason'] == 'pass-gate-violation'))

    # W4b 全同字符占位 SHA → 拒收（复核-1029：24 条 configSha=64a）
    cv, st, rj = aggregate(registry, [full_pass(configSha='c' * 64)])
    expect('W4b placeholder-sha-rejected',
           any(any('configSha-placeholder' in p for p in r['problems'])
               for r in rj if r['reason'] == 'pass-gate-violation'))

    # W5 缺 artifactPath（SHA 无文件绑定）→ 拒收
    fp = full_pass()
    fp.pop('artifactPath')
    cv, st, rj = aggregate(registry, [fp])
    expect('W5 sha-without-file-binding-rejected',
           any(any('without-artifactPath' in p for p in r['problems'])
               for r in rj if r['reason'] == 'pass-gate-violation'))

    # W6 完整性退出语义：空输入 → 拒收 0 但 aggregate 返回后 main 判非零（此处验 verdict 层）
    cv, st, rj = aggregate(registry, [])
    expect('W6 empty-input-not-all-pass', st.get('PASS', 0) == 0
           and sum(1 for k, v in cv.items() if v['verdict'] == 'PASS') == 0)

    # ===== v4 新增（复核-1029 §4 反例 C1~C7，修复前全部误绿）=====
    reg_rel = 'test/observability/ai-insight-closure/case-registry.json'
    reg_sha = _sha256_file(_resolve_ref(reg_rel))
    # V1 坏 JSON 引用 → 拒收（不再 catch 放行）
    td2 = tempfile.mkdtemp()
    bad_json = os.path.join(td2, 'bad.json')
    io.open(bad_json, 'w', encoding='utf-8').write('{not-valid-json!!')
    cv, st, rj = aggregate(registry, [full_pass(evidenceRefs=[bad_json])])
    expect('V1 unreadable-evidence-rejected',
           any(any('evidence-unreadable' in p for p in r['problems'])
               for r in rj if r['reason'] == 'pass-gate-violation'))

    # V2 嵌套子记录 status=FAIL → 拒收
    nested = os.path.join(td2, 'nested.json')
    io.open(nested, 'w', encoding='utf-8').write(json.dumps(
        {'verdict': 'PASS', 'subResults': [{'name': 'step1', 'status': 'FAIL'}]}))
    cv, st, rj = aggregate(registry, [full_pass(evidenceRefs=[nested])])
    expect('V2 nested-FAIL-rejected',
           any(any('evidence-content-not-pass:nested=FAIL' in p for p in r['problems'])
               for r in rj if r['reason'] == 'pass-gate-violation'))

    # V3 证据 runId/producer 与腿声明不一致 → 拒收
    mismatch = os.path.join(td2, 'mismatch.json')
    io.open(mismatch, 'w', encoding='utf-8').write(json.dumps(
        {'status': 'PASS', 'runId': 'run-OTHER'}))
    cv, st, rj = aggregate(registry, [full_pass(evidenceRefs=[mismatch])])
    expect('V3 evidence-run-mismatch-rejected',
           any(any('evidence-run-mismatch' in p for p in r['problems'])
               for r in rj if r['reason'] == 'pass-gate-violation'))

    # V4 父文档 exit=9 与腿填 0 不一致 → 拒收
    parent9 = os.path.join(td2, 'parent9.json')
    io.open(parent9, 'w', encoding='utf-8').write(json.dumps(
        {'status': 'PASS', 'runId': 'rv2', 'exit': 9}))
    cv, st, rj = aggregate(registry, [full_pass(evidenceRefs=[parent9])])
    expect('V4 evidence-exit-mismatch-rejected',
           any(any('evidence-exit-mismatch' in p for p in r['problems'])
               for r in rj if r['reason'] == 'pass-gate-violation'))

    # V5 缺 sourcePath/configPath 绑定 → 拒收（SHA 无关联来源充当）
    fp5 = full_pass()
    fp5.pop('sourcePath'); fp5.pop('configPath')
    cv, st, rj = aggregate(registry, [fp5])
    expect('V5 sha-without-source-config-binding-rejected',
           any(any('without-sourcePath' in p or 'without-configPath' in p
                   for p in r['problems'])
               for r in rj if r['reason'] == 'pass-gate-violation'))

    # V6 EXTERNAL 案有真实 FAIL 腿 → 如实裁 FAIL（不被 EXTERNAL 隐藏）
    ext_case = 'AIC-PERF-03'
    ext_leg = registry[ext_case]['requiredLegs'][0]
    cv, st, rj = aggregate(registry, [
        {'caseId': ext_case, 'legId': ext_leg, 'status': 'FAIL', 'runId': 'r',
         'evidenceRefs': ['x.json']}])
    expect('V6 external-FAIL-not-hidden', cv[ext_case]['verdict'] == 'FAIL')

    # V7 外部授权配置化：accepted 案按真实结果参加准出（empty→NOT_RUN 非 EXTERNAL）
    cv, st, rj = aggregate(registry, [], external_accepted={'AIC-PERF-01'})
    expect('V7 accepted-external-joins-applicable',
           cv['AIC-PERF-01']['verdict'] == 'NOT_RUN')

    # V8 typed evidenceRef：path+sha256+jsonPointer+schemaVersion 定位 PASS 记录 → 接受
    typed_ref = {'path': reg_rel, 'sha256': reg_sha, 'jsonPointer': '$',
                 'schemaVersion': 'leg-evidence/1'}
    cv, st, rj = aggregate(registry, [full_pass(evidenceRefs=[typed_ref])])
    expect('V8 typed-ref-located-pass-accepted', len(rj) == 0)

    # V9 typed evidenceRef：定位到 FAIL 记录 → 拒收
    bad_typed = {'path': nested, 'sha256': _sha256_file(nested),
                 'jsonPointer': '/subResults/0', 'schemaVersion': 'leg-evidence/1'}
    cv, st, rj = aggregate(registry, [full_pass(evidenceRefs=[bad_typed])])
    expect('V9 typed-ref-located-FAIL-rejected',
           any(any('evidence-content-not-pass:located=FAIL' in p for p in r['problems'])
               for r in rj if r['reason'] == 'pass-gate-violation'))

    # V10 typed evidenceRef：sha 与文件不符 → 拒收（不以任意相同 hex64 自证）
    bad_sha_ref = {'path': reg_rel, 'sha256': '0' * 63 + '1', 'jsonPointer': '$',
                   'schemaVersion': 'leg-evidence/1'}
    cv, st, rj = aggregate(registry, [full_pass(evidenceRefs=[bad_sha_ref])])
    expect('V10 typed-ref-sha-mismatch-rejected',
           any(any('typed-ref-sha-mismatch' in p for p in r['problems'])
               for r in rj if r['reason'] == 'pass-gate-violation'))

    # V11 stats 五计数齐备
    cv, st, rj = aggregate(registry, [full_pass()])
    for k in ('coverage', 'verified', 'rejected', 'missing', 'exceptions'):
        expect('V11-stats-has-%s' % k, k in st)

    failed = [(n, c) for n, c in ok if not c]
    print('selftest cases:', len(ok), 'failed:', len(failed))
    for n, c in failed:
        print('  FAILED:', n)
    return 0 if not failed else 1


def main():
    if len(sys.argv) >= 2 and sys.argv[1] == 'selftest':
        return _selftest()
    if len(sys.argv) >= 3 and sys.argv[1] == 'aggregate':
        results = json.load(io.open(sys.argv[2], encoding='utf-8'))
        try:
            registry = load_registry()
        except ValueError as e:
            print('REGISTRY-ERROR:', e)
            return 3
        cv, stats, rejects = aggregate(registry, results,
                                       external_accepted=load_external_scope())
        out = {'caseVerdicts': cv, 'stats': stats, 'rejects': rejects}
        payload = json.dumps(out, ensure_ascii=False, indent=2)
        if len(sys.argv) > 3:
            io.open(os.path.join(sys.argv[3], 'leg-aggregation.json'), 'w',
                    encoding='utf-8', newline='\n').write(payload + '\n')
            print('written:', os.path.join(sys.argv[3], 'leg-aggregation.json'))
        print(json.dumps(stats, ensure_ascii=False))
        # v4 完整性退出码：拒收/FAIL/未达全部适用案 PASS（含空输入）→ 非零
        # 适用集合 = 非（默认 EXTERNAL 且未获准纳验）——accepted 案按真实结果参加
        accepted = load_external_scope()
        applicable = [v for k, v in cv.items()
                      if not (k in EXTERNAL_CASES_DEFAULT and k not in accepted)]
        if rejects or stats.get('FAIL', 0) > 0:
            return 1
        if not applicable or any(v['verdict'] != 'PASS' for v in applicable):
            return 1
        return 0
    print(__doc__)
    return 2


if __name__ == '__main__':
    sys.exit(main())
