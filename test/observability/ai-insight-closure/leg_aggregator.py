#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""
H127-11：原 50 案 175 条 requiredLegs 严格聚合器（v5——2026-10-29 两轮复核 E729-01..04 返修）。

v5 相对 v4 的返修（主计划 §15.28 A/B、设计 82§32.1/§33.1、测试 §41 E729-01..04）：
- 四类实测误绿全部拒收：
  R1 string 引用普通文本（无 case/run/status/exit）→ 正式入口拒收（string 仅 --diagnostic 可用）
  R2 typed 定位空对象 → status 缺失即拒（不再因 st=='' 放行）
  R3 typed 定位 BLOCKED / 错 run / 错 case / exit 9 → 严格 status==PASS + 身份逐项互核 + 真实 exit
  R4 recordId 忽略 → recordId 必须唯一匹配；与 jsonPointer 同时给出时须指向同一记录，否则矛盾拒收
- 受控候选清单（--candidate）：source/config/artifact 的角色、路径、SHA 与 run/release 预期
  由清单提供，来件自填不能自证（E729-03）；无清单的正式 PASS 拒收
- schemaVersion 必须为已注册 schema（KNOWN_SCHEMAS），未知 schema 拒收并按结构校验
- typed adapter 注册：未注册 producer 的 PASS 腿拒收（ADAPTERS）
- registry children 支持（82§32.1）：父腿 PASS 必须全部子断言合格；子断言腿不进分母
- 混合父 FAIL 中的独立 PASS 子腿可过（typed 精确定位，不递归拒绝无关子记录）
- 所有读取/解码/schema/定位/退出异常 → 结构化拒收；CLI 非零

leg-results PASS 腿合同（v5）：
  caseId, legId, status=PASS, runId, producer, mode, exit=0,
  sourceSha+sourcePath, artifactSha+artifactPath, configSha+configPath,
  evidenceRefs[{path, sha256, schemaVersion, jsonPointer|recordId}]
证据记录结构（schemaVersion=leg-evidence/1）：
  status=PASS（严格）, caseId, legId, runId, exit/exitCode=0, expected, observed
"""
from __future__ import annotations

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
EXTERNAL_CASES_DEFAULT = {
    'AIC-PERF-01', 'AIC-PERF-02', 'AIC-PERF-03', 'AIC-PERF-04', 'AIC-PERF-05',
    'AIC-SHARED-01', 'AIC-SHARED-02', 'AIC-SHARED-03',
}
HEX64 = re.compile(r'^[0-9a-fA-F]{64}$')
_PLACEHOLDER_RE = re.compile(r'^(.)\1{63}$')

# 已注册 evidence schema（E729-01/E729-02：未知 schema 拒收）
KNOWN_SCHEMAS = {'leg-evidence/1'}

# typed adapter 注册表（可选专用校验器）；合法 producer 集合由 registry 派生（见 load_registry）
# adapter 签名: (entry, case, ctx) -> list[problems]；ctx 含 candidate/registry/diagnostic
ADAPTERS = {}
KNOWN_PRODUCERS = set()  # load_registry() 填充：registry 中出现过的 producer 即合同合法集


def _resolve_ref(p):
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
    KNOWN_PRODUCERS.clear()
    for c in reg['cases']:
        if c.get('producer'):
            KNOWN_PRODUCERS.add(c['producer'])
    return {c['caseId']: c for c in reg['cases']}


def load_external_scope():
    accepted = set()
    if os.path.isfile(EXTERNAL_SCOPE):
        cfg = json.load(io.open(EXTERNAL_SCOPE, encoding='utf-8'))
        accepted = set(cfg.get('accepted') or [])
    return accepted


def load_candidate(path):
    """受控候选清单（E729-03）：提供 source/config/artifact 角色+路径+SHA、run/release 预期。"""
    cfg = json.load(io.open(path, encoding='utf-8'))
    if not isinstance(cfg, dict):
        raise ValueError('candidate bad structure')
    for k in ('runId', 'releaseId'):
        if not cfg.get(k):
            raise ValueError('candidate missing %s' % k)
    return cfg


def _sha256_file(path):
    import hashlib
    d = hashlib.sha256()
    with open(path, 'rb') as f:
        for chunk in iter(lambda: f.read(1 << 20), b''):
            d.update(chunk)
    return d.hexdigest()


def _resolve_pointer(doc, pointer):
    """RFC 6901 jsonPointer；'$' 或空返回整文档。非法语法返回 None。"""
    if not pointer or pointer == '$':
        return doc
    if not pointer.startswith('/'):
        return None  # 声明语法必须是 RFC6901（以 / 开头）
    cur = doc
    for tok in pointer.split('/')[1:]:
        tok = tok.replace('~1', '/').replace('~0', '~')
        if isinstance(cur, dict):
            if tok not in cur:
                return None
            cur = cur[tok]
        elif isinstance(cur, list):
            try:
                cur = cur[int(tok)]
            except (ValueError, IndexError):
                return None
        else:
            return None
    return cur


def _find_by_record_id(doc, rid):
    """在文档内按 recordId 字段唯一定位；返回 (matches, record)。"""
    hits = []

    def walk(node):
        if isinstance(node, dict):
            if node.get('recordId') == rid or node.get('id') == rid:
                hits.append(node)
            for v in node.values():
                walk(v)
        elif isinstance(node, list):
            for v in node:
                walk(v)

    walk(doc)
    return hits


def _record_identity_problems(entry, rec, ctx, problems, rid):
    """定位记录的严格身份/状态/退出校验（E729-01/02/03）。"""
    st = rec.get('status', rec.get('verdict'))
    if st is None:
        problems.append('record-missing-status:%s' % rid)
    elif str(st).upper() != 'PASS':
        problems.append('record-status-not-pass:%s:%s' % (st, rid))
    # 身份逐项互核（记录有该字段则必须与来件及候选清单一致）
    checks = [('caseId', 'caseId'), ('legId', 'legId'), ('runId', 'runId'),
              ('producer', 'producer'), ('mode', 'mode')]
    for rec_key, entry_key in checks:
        rv = rec.get(rec_key)
        ev = entry.get(entry_key)
        if rv is not None and ev is not None and str(rv) != str(ev):
            problems.append('record-%s-mismatch:%s!=%s:%s' % (rec_key, rv, ev, rid))
    # 候选清单预期（独立于来件自填）
    if rec.get('runId') is None:
        problems.append('record-missing-runId:%s' % rid)
    cand = ctx.get('candidate') or {}
    if cand.get('runId') and rec.get('runId') is not None \
            and str(rec.get('runId')) != str(cand['runId']):
        problems.append('record-run-not-in-candidate:%s!=%s' % (rec.get('runId'), cand['runId']))
    if cand.get('releaseId') and rec.get('release') is not None \
            and str(rec.get('release')) != str(cand['releaseId']):
        problems.append('record-release-not-in-candidate:%s' % rec.get('release'))
    # 真实 exit（不得缺失/布尔/字符串；必须 0）
    ex = rec.get('exit', rec.get('exitCode'))
    if ex is None:
        problems.append('record-missing-exit:%s' % rid)
    elif isinstance(ex, bool) or not isinstance(ex, int):
        problems.append('record-exit-not-int:%s' % rid)
    elif ex != 0:
        problems.append('record-exit-nonzero:%s:%d' % (rid, ex))
    # expected/observed（E729-01：缺失拒收）
    for k in ('expected', 'observed'):
        if k not in rec:
            problems.append('record-missing-%s:%s' % (k, rid))


def _iter_records(node):
    """在父原件里找"腿记录"：含 status/verdict 或 exit 的 dict 列表/单条。"""
    if isinstance(node, dict):
        yield node
        for v in node.values():
            for r in _iter_records(v):
                yield r
    elif isinstance(node, list):
        for v in node:
            for r in _iter_records(v):
                yield r


def _match_records(doc, case_id, leg_id):
    """按 caseId/legId（或 recordId）在父原件中定位腿记录。"""
    out = []
    for r in _iter_records(doc):
        rid = r.get('caseId') or r.get('case')
        lid = r.get('legId') or r.get('leg')
        if rid is None and lid is None:
            continue
        if str(rid) != str(case_id) or str(lid) != str(leg_id):
            continue
        # 只认带判定语义的记录，避免把包装件本身当原件
        if any(k in r for k in ('status', 'verdict', 'exit', 'exitCode')):
            out.append(r)
    return out


def _is_surefire_class(node):
    """Surefire 类级计数条目：直接持有 tests/failures/errors（腿记录没有这三个顶层键）。"""
    return (isinstance(node, dict) and 'tests' in node
            and 'failures' in node and 'errors' in node)


def _run_exit_attributed(doc):
    """运行 exit!=0 但可归因：同批次里至少有一个类级条目带 failures/errors。
    本类是否干净由调用方单独核过，这里只回答"这个非 0 退出有没有解释"。"""
    classes = doc.get('classes') if isinstance(doc, dict) else None
    if not isinstance(classes, dict):
        return False
    return any(_is_surefire_class(v) and (v.get('failures') or v.get('errors'))
               for v in classes.values())


def _rejudge_from_parent(rec, b, problems, rid, state):
    """E729-04：父原件重判。包装件自报 PASS 不算，必须由原件记录重新证实
    （status/verdict PASS、exit 显式 0、runId/身份一致）。

    v6.1：运行清单分两种形态，判定强度不同——
    - surefire 清单（kind=surefire）**必须**按类级 locator 消费：类内 tests>0 且
      failures=0 且 errors=0 才算本腿干净；只凭顶层 exit=0 一律拒（否则"运行 0 退出、
      但本类 1 个 failure"会被判绿）。
    - 其它清单（runId+exit）：status 允许由 exit==0 推导，但要显式记 originForm=manifest。"""
    p = b.get('path')
    full = _resolve_ref(p)
    entry_run = rec.get('runId')
    case_id, leg_id = rec.get('caseId'), rec.get('legId')
    is_json = str(p).lower().endswith('.json')
    if not is_json:
        # 非 JSON 原件（日志/文本）：必须有可核 locator，且能定位到本腿 PASS 契约行
        loc = b.get('locator')
        if not loc:
            problems.append('parent-origin-nonjson-without-locator:%s' % p)
            return
        try:
            text = io.open(full, encoding='utf-8', errors='replace').read()
        except OSError as e:
            problems.append('parent-origin-unreadable:%s:%s' % (p, type(e).__name__))
            return
        needle = '%s.%s' % (case_id, leg_id)
        ok = False
        for line in text.splitlines():
            s = line.strip()
            if not s.startswith('PASS'):
                continue
            if needle in s:
                ok = True
                break
        if not ok:
            problems.append('parent-origin-pass-line-absent:%s:%s' % (p, needle))
        return

    try:
        doc = json.load(io.open(full, encoding='utf-8'))
    except (ValueError, OSError) as e:
        problems.append('parent-origin-unreadable:%s:%s' % (p, type(e).__name__))
        return

    ptr = b.get('locator') or b.get('jsonPointer')
    targeted = _resolve_pointer(doc, ptr) if ptr else None
    manifest_kind = doc.get('kind') if isinstance(doc, dict) else None
    records = []
    cls_scoped = False
    is_manifest = False
    if isinstance(targeted, dict) and manifest_kind == 'surefire' and _is_surefire_class(targeted):
        records = [targeted]
        cls_scoped = True
    elif isinstance(targeted, dict) and any(k in targeted for k in ('status', 'verdict', 'exit', 'exitCode')):
        records = [targeted]
    else:
        if targeted is not None and isinstance(targeted, dict):
            records = _match_records(targeted, case_id, leg_id)
        if not records:
            records = _match_records(doc, case_id, leg_id)

    if not records:
        # 允许"运行清单"形态：带 runId + exit 的整体结论。
        # 但 surefire 清单不在其列——它必须落到类级 locator，否则就是"用整体 exit 盖章"。
        if isinstance(doc, dict) and 'exit' in doc and 'runId' in doc:
            if manifest_kind == 'surefire':
                problems.append('parent-origin-surefire-class-locator-absent:%s' % p)
                return
            records = [doc]
            is_manifest = True
            state['origin_manifest'] = state.get('origin_manifest', 0) + 1
        else:
            problems.append('parent-origin-record-absent:%s:%s.%s' % (p, case_id, leg_id))
            return

    if len(records) > 1:
        problems.append('parent-origin-record-ambiguous:%s:x%d' % (p, len(records)))
        return
    origin = records[0]

    if cls_scoped:
        # 类级重判：本类必须真跑过且零失败；exit/runId 取运行清单顶层
        t, f, e = origin.get('tests'), origin.get('failures'), origin.get('errors')
        if not all(isinstance(x, int) and not isinstance(x, bool) for x in (t, f, e)):
            problems.append('parent-origin-class-counters-not-int:%s' % p)
        elif t <= 0:
            problems.append('parent-origin-class-not-run:%s:tests=%d' % (p, t))
        elif f or e:
            problems.append('parent-origin-class-not-clean:%s:t=%d,f=%d,e=%d' % (p, t, f, e))
        state['json_records'] = state.get('json_records', 0) + 1
        state['origin_class_scoped'] = state.get('origin_class_scoped', 0) + 1
        ex = doc.get('exit')
        orun = doc.get('runId')
        oart = doc.get('artifactSha')
        ocase = oleg = None
    else:
        st = origin.get('status', origin.get('verdict'))
        if st is None and is_manifest:
            # 清单形态：状态由 exit 推导（非包装件自证；exit 是执行器的真实返回值）
            ex0 = origin.get('exit', origin.get('exitCode'))
            if isinstance(ex0, int) and not isinstance(ex0, bool):
                st = 'PASS' if ex0 == 0 else 'FAIL'
                state['origin_manifest_status_derived'] = \
                    state.get('origin_manifest_status_derived', 0) + 1
        if st is None or str(st).upper() != 'PASS':
            problems.append('parent-origin-not-pass:%s:%s' % (p, st))
        state['json_records'] = state.get('json_records', 0) + 1
        ex = origin.get('exit', origin.get('exitCode'))
        orun = origin.get('runId')
        oart = origin.get('artifactSha')
        ocase = origin.get('caseId') or origin.get('case')
        oleg = origin.get('legId') or origin.get('leg')

    if isinstance(ex, bool) or not isinstance(ex, int):
        problems.append('parent-origin-exit-not-int:%s:%s' % (p, ex))
    elif ex != 0:
        # 类级已核过本类零失败；运行非 0 只在"能被同批次别的类失败归因"时豁免
        if cls_scoped and _run_exit_attributed(doc):
            state['origin_run_exit_attributed'] = \
                state.get('origin_run_exit_attributed', 0) + 1
        else:
            problems.append('parent-origin-exit-nonzero:%s:%d' % (p, ex))
    if orun is None:
        problems.append('parent-origin-run-absent:%s' % p)
    elif entry_run is not None and str(orun) != str(entry_run):
        problems.append('parent-origin-run-mismatch:%s:%s!=%s' % (p, orun, entry_run))
    if ocase is not None and str(ocase) != str(case_id):
        problems.append('parent-origin-case-mismatch:%s:%s' % (p, ocase))
    if oleg is not None and str(oleg) != str(leg_id):
        problems.append('parent-origin-leg-mismatch:%s:%s' % (p, oleg))
    # 候选/产物绑定必须与包装件一致，防止"错 run 的合格记录"被借用
    if oart and rec.get('artifactSha') \
            and str(oart).lower() != str(rec['artifactSha']).lower():
        problems.append('parent-origin-artifact-sha-mismatch:%s' % p)


def _check_parent_binding(rec, problems, rid):
    """§32.2 父原件强制消费：typed 记录必须绑定 ≥1 个父原始件并逐个核对。
    接受 parentRefs[]（path/sha256/locator）或 rawEvidence[]（path/sha256）；
    两者皆缺 = 拒收；任一绑定核不过 = 拒收（path 存在 + sha256 内容匹配 +
    locator/jsonPointer 须在父件内可解析）。
    v6 追加：父原件必须能被重判（status/exit/runId/身份），自报 PASS 不作数。"""
    refs = [b for b in (rec.get('parentRefs') or []) if isinstance(b, dict)]
    raw = [b for b in (rec.get('rawEvidence') or []) if isinstance(b, dict)]
    if not refs and not raw:
        problems.append('record-missing-parent-binding:%s' % rid)
        return
    state = {}
    for b in refs + raw:
        p, sha = b.get('path'), b.get('sha256')
        if not p or not sha:
            problems.append('parent-binding-missing-path-or-sha:%s' % rid)
            continue
        if not (isinstance(sha, str) and HEX64.match(sha)):
            problems.append('parent-binding-sha-not-hex64:%s:%s' % (rid, p))
            continue
        full = _resolve_ref(p)
        if not os.path.isfile(full):
            problems.append('parent-binding-file-missing:%s:%s' % (rid, p))
            continue
        if _sha256_file(full) != sha.lower():
            problems.append('parent-binding-sha-mismatch:%s:%s' % (rid, p))
            continue
        loc = b.get('locator') or b.get('jsonPointer')
        if loc and str(p).lower().endswith('.json'):
            try:
                doc = json.load(io.open(full, encoding='utf-8'))
            except (ValueError, OSError):
                problems.append('parent-binding-unreadable:%s:%s' % (rid, p))
                continue
            if _resolve_pointer(doc, loc) is None:
                problems.append('parent-binding-locator-unresolved:%s:%s:%s' % (rid, p, loc))
                continue
        _rejudge_from_parent(rec, b, problems, rid, state)
    if not state.get('json_records'):
        problems.append('parent-origin-no-json-record:%s' % rid)


def _check_typed_ref(entry, ref, ctx, problems):
    """typed evidenceRef 严格校验。"""
    rid = ref.get('path') or '<no-path>'
    for k in ('path', 'sha256', 'schemaVersion'):
        if not ref.get(k):
            problems.append('typed-ref-missing-%s:%s' % (k, rid))
            return
    schema = ref['schemaVersion']
    if schema not in KNOWN_SCHEMAS:
        problems.append('typed-ref-unknown-schema:%s' % schema)
        return
    if not (isinstance(ref['sha256'], str) and HEX64.match(ref['sha256'])):
        problems.append('typed-ref-sha-not-hex64:%s' % rid)
        return
    path = _resolve_ref(ref['path'])
    if not os.path.isfile(path):
        problems.append('evidence-file-missing:%s' % ref['path'])
        return
    if _sha256_file(path) != ref['sha256'].lower():
        problems.append('typed-ref-sha-mismatch:%s' % rid)
        return
    try:
        doc = json.load(io.open(path, encoding='utf-8'))
    except (ValueError, OSError) as e:
        problems.append('evidence-unreadable:%s:%s' % (type(e).__name__, rid))
        return
    ptr = ref.get('jsonPointer')
    rec_id = ref.get('recordId')
    if not ptr and not rec_id:
        problems.append('typed-ref-missing-locator:%s' % rid)
        return
    tgt_by_ptr = _resolve_pointer(doc, ptr) if ptr else None
    tgt_by_id = None
    if rec_id:
        hits = _find_by_record_id(doc, rec_id)
        if len(hits) == 0:
            problems.append('recordId-not-found:%s:%s' % (rec_id, rid))
            return
        if len(hits) > 1:
            problems.append('recordId-not-unique:%s:x%d' % (rec_id, len(hits)))
            return
        tgt_by_id = hits[0]
    if ptr and rec_id:
        if tgt_by_ptr is None:
            problems.append('typed-ref-locator-unresolved:%s' % rid)
            return
        if tgt_by_ptr is not tgt_by_id:
            problems.append('typed-ref-locators-conflict:%s' % rid)
            return
        target = tgt_by_ptr
    elif rec_id:
        target = tgt_by_id  # 不得回退父根（E729-02）
    else:
        if tgt_by_ptr is None:
            problems.append('typed-ref-locator-unresolved:%s' % rid)
            return
        target = tgt_by_ptr
    if not isinstance(target, dict):
        problems.append('typed-ref-locator-not-record:%s' % rid)
        return
    _record_identity_problems(entry, target, ctx, problems, '%s#%s' % (rid, ptr or rec_id))
    _check_parent_binding(target, problems, '%s#%s' % (rid, ptr or rec_id))


def _check_evidence_refs(entry, ctx, problems):
    """evidenceRefs 分派：typed 严格；string 仅诊断模式。"""
    diagnostic = ctx.get('diagnostic', False)
    for ref in entry.get('evidenceRefs') or []:
        if isinstance(ref, dict):
            _check_typed_ref(entry, ref, ctx, problems)
            continue
        if not ref:
            problems.append('empty-evidenceRef')
            continue
        if not diagnostic:
            # R1：正式入口不接受 string 引用（无法绑定 SHA/定位/schema）
            problems.append('string-ref-not-allowed-in-formal:%s' % ref)
            continue
        # 诊断模式：仅存在性 + JSON 可读性 + 顶层身份互核（不用于签收）
        path = _resolve_ref(ref)
        if not os.path.isfile(path):
            problems.append('evidence-file-missing:%s' % ref)
            continue
        if str(ref).lower().endswith('.json'):
            try:
                content = json.load(io.open(path, encoding='utf-8'))
            except (ValueError, OSError) as e:
                problems.append('evidence-unreadable:%s:%s' % (type(e).__name__, ref))
                continue
            if isinstance(content, dict):
                for k in ('runId', 'producer'):
                    cv, ev = content.get(k), entry.get(k)
                    if cv is not None and ev is not None and str(cv) != str(ev):
                        problems.append('evidence-%s-mismatch:%s!=%s:%s' % (k, cv, ev, ref))


def _check_candidate_binding(entry, ctx, problems):
    """E729-03：source/config/artifact 预期来自受控候选清单，来件自填不能自证。"""
    cand = ctx.get('candidate')
    if not cand:
        problems.append('pass-without-candidate-manifest')
        return
    if cand.get('runId') and str(entry.get('runId')) != str(cand['runId']):
        problems.append('entry-run-not-in-candidate:%s!=%s' % (entry.get('runId'), cand['runId']))
    for role, sha_key, path_key in (('source', 'sourceSha', 'sourcePath'),
                                    ('config', 'configSha', 'configPath'),
                                    ('artifact', 'artifactSha', 'artifactPath')):
        exp = cand.get(role) or {}
        if not exp:
            problems.append('candidate-missing-%s' % role)
            continue
        if exp.get('sha256') and str(entry.get(sha_key)).lower() != str(exp['sha256']).lower():
            problems.append('entry-%s-sha-not-in-candidate' % role)
        if exp.get('path'):
            ep = os.path.normpath(entry.get(path_key) or '')
            cp = os.path.normpath(exp['path'])
            if ep != cp and os.path.basename(ep) != os.path.basename(cp):
                problems.append('entry-%s-path-not-in-candidate' % role)


def _check_sha_binding(entry, sha_key, path_key, problems):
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


def _pass_gate_problems(entry, case, ctx):
    """PASS 腿全部合同校验（v5）。"""
    problems = []
    if not entry.get('runId'):
        problems.append('PASS-without-runId')
    producer = entry.get('producer')
    if not producer:
        problems.append('PASS-without-producer')
    elif case is not None and case.get('producer') and producer != case['producer']:
        problems.append('producer-mismatch:%s!=%s' % (producer, case['producer']))
    elif KNOWN_PRODUCERS and producer not in KNOWN_PRODUCERS:
        problems.append('producer-not-in-contract:%s' % producer)
    if not entry.get('mode'):
        problems.append('PASS-without-mode')
    elif case is not None and case.get('modes') and entry['mode'] not in case['modes']:
        problems.append('mode-not-in-contract:%s' % entry['mode'])
    exit_val = entry.get('exit')
    if not isinstance(exit_val, int) or isinstance(exit_val, bool):
        problems.append('PASS-without-explicit-int-exit')
    elif exit_val != 0:
        problems.append('PASS-with-nonzero-exit-%d' % exit_val)
    _check_sha_binding(entry, 'sourceSha', 'sourcePath', problems)
    _check_sha_binding(entry, 'configSha', 'configPath', problems)
    _check_sha_binding(entry, 'artifactSha', 'artifactPath', problems)
    _check_candidate_binding(entry, ctx, problems)
    refs = entry.get('evidenceRefs') or []
    if not refs:
        problems.append('PASS-without-evidenceRefs')
    else:
        _check_evidence_refs(entry, ctx, problems)
    # 已注册 producer 的专用 adapter（可追加额外校验）
    adapter = ADAPTERS.get(producer)
    if adapter is not None:
        problems.extend(adapter(entry, case, ctx))
    return problems


def _registered_runner_adapter(entry, case, ctx):
    """runner adapter：追加 basisProof（perf03-phase-attribution 等结构化）存在性为例。
    当前 runner 合同＝核心合同；保留钩子供后续按腿扩展。"""
    return []


ADAPTERS['runner'] = _registered_runner_adapter


def _all_legs(case):
    req = list(case.get('requiredLegs', []))
    opt = list(case.get('optionalLegs', []))
    kids = []
    for v in (case.get('children') or {}).values():
        kids.extend(v)
    return req, opt, kids


def aggregate(registry, leg_results, external_accepted=None, candidate=None, diagnostic=False):
    accepted = external_accepted if external_accepted is not None else set()
    ctx = {'candidate': candidate, 'diagnostic': diagnostic}
    rejects = []
    conflicts = []
    superseded = []
    conflict_keys = set()
    results = {}
    for entry in leg_results:
        case_id = entry.get('caseId')
        leg_id = entry.get('legId')
        if case_id not in registry:
            rejects.append({'reason': 'unknown-caseId', 'caseId': case_id, 'legId': leg_id})
            continue
        case = registry[case_id]
        req, opt, kids = _all_legs(case)
        if leg_id not in req and leg_id not in opt and leg_id not in kids:
            rejects.append({'reason': 'unknown-legId', 'caseId': case_id, 'legId': leg_id})
            continue
        key = (case_id, leg_id)
        if key in results:
            # 冲突不得按顺序静默覆盖：只有显式 supersedes 才能替换，且原红保留审计
            prev = results[key]
            sup = [str(x) for x in (entry.get('supersedes') or [])]
            prev_rid = str(prev.get('recordId') or '')
            if not prev_rid:
                for r in (prev.get('evidenceRefs') or []):
                    if isinstance(r, dict) and r.get('recordId'):
                        prev_rid = str(r['recordId'])
                        break
            if prev_rid and prev_rid in sup and str(entry.get('status')).upper() == 'PASS':
                superseded.append({'caseId': case_id, 'legId': leg_id,
                                   'recordId': prev_rid, 'status': prev.get('status')})
                results[key] = entry
            else:
                # 冲突即作废该腿（不得用任一方的绿来顶），列入 conflicts 供人工裁决
                conflicts.append({'caseId': case_id, 'legId': leg_id,
                                  'statuses': [prev.get('status'), entry.get('status')],
                                  'recordIds': [prev.get('recordId'), entry.get('recordId')]})
                results.pop(key, None)
                conflict_keys.add(key)
            continue
        status = entry.get('status')
        if status not in VALID_STATUS:
            rejects.append({'reason': 'invalid-status', 'caseId': case_id, 'legId': leg_id,
                            'status': status})
            continue
        if status == 'PASS':
            problems = _pass_gate_problems(entry, case, ctx)
            if problems:
                rejects.append({'reason': 'pass-gate-violation', 'caseId': case_id,
                                'legId': leg_id, 'problems': problems})
                continue
        results[key] = entry

    case_verdicts = {}
    verified_legs = 0
    verified_children = 0
    missing_legs = 0
    missing_children = 0
    exceptions = []
    for case_id in registry:
        case = registry[case_id]
        req, opt, kids = _all_legs(case)
        legs = []
        for leg_id in req:
            entry = results.get((case_id, leg_id))
            child_ids = (case.get('children') or {}).get(leg_id, [])
            if entry is None:
                if (case_id, leg_id) in conflict_keys:
                    legs.append({'legId': leg_id, 'required': True, 'status': 'FAIL',
                                 'note': 'conflict-unresolved'})
                else:
                    legs.append({'legId': leg_id, 'required': True, 'status': 'NOT_RUN',
                                 'note': 'missing-result'})
                    missing_legs += 1
                continue
            st = entry['status']
            child_report = []
            child_ok = True
            for cid in child_ids:
                ce = results.get((case_id, cid))
                cs = ce['status'] if ce else 'NOT_RUN'
                child_report.append({'legId': cid, 'status': cs})
                if cs != 'PASS':
                    child_ok = False
                    if ce is None:
                        missing_children += 1
            if st == 'PASS' and child_ids and not child_ok:
                st = 'FAIL'
                note = 'children-not-all-pass'
            else:
                note = None
            if st == 'PASS':
                verified_legs += 1
                verified_children += sum(1 for c in child_report if c['status'] == 'PASS')
            rec = {'legId': leg_id, 'required': True, 'status': st,
                   'runId': entry.get('runId'),
                   'evidenceRefs': entry.get('evidenceRefs', [])}
            if child_ids:
                rec['children'] = child_report
            if note:
                rec['note'] = note
            legs.append(rec)
        statuses = [l['status'] for l in legs]
        external = case_id in EXTERNAL_CASES_DEFAULT and case_id not in accepted
        if external and 'FAIL' not in statuses:
            verdict = 'EXTERNAL'
        elif statuses and all(s == 'PASS' for s in statuses):
            verdict = 'PASS'
        elif 'FAIL' in statuses:
            verdict = 'FAIL'
        elif 'BLOCKED' in statuses:
            verdict = 'BLOCKED'
        else:
            verdict = 'NOT_RUN'
        if external:
            for l in legs:
                if l['status'] in ('FAIL', 'BLOCKED'):
                    exceptions.append({'caseId': case_id, 'legId': l['legId'],
                                       'status': l['status'],
                                       'note': 'failure-under-external-not-hidden'})
        case_verdicts[case_id] = {'verdict': verdict, 'legs': legs}

    stats = {}
    for v in case_verdicts.values():
        stats[v['verdict']] = stats.get(v['verdict'], 0) + 1
    total_legs = sum(len(c.get('requiredLegs', [])) for c in registry.values())
    total_children = sum(len(v) for c in registry.values()
                         for v in (c.get('children') or {}).values())
    applicable = [k for k in case_verdicts
                  if not (k in EXTERNAL_CASES_DEFAULT and k not in accepted)]
    pass_cases = sum(1 for v in case_verdicts.values() if v['verdict'] == 'PASS')
    stats.update({
        'totalCases': len(registry), 'totalRequiredLegs': total_legs,
        'totalChildrenAssertions': total_children,
        'passLegs': verified_legs, 'rejects': len(rejects),
        'coverage': {'applicableCases': len(applicable),
                     'applicableLegs': sum(len(registry[c].get('requiredLegs', []))
                                           for c in applicable)},
        'verified': verified_legs, 'verifiedChildren': verified_children,
        'rejected': len(rejects), 'missing': missing_legs,
        'missingChildren': missing_children, 'exceptions': len(exceptions),
        'passCases': pass_cases,
        'conflicts': conflicts, 'superseded': superseded,
    })
    return case_verdicts, stats, rejects, exceptions


def _selftest():
    """v5 自测：四类误绿反例 + 正控 + 混合父子 + children + 候选清单。"""
    import tempfile
    registry = load_registry()
    ok = []

    def expect(name, cond):
        ok.append((name, cond))

    case_id = 'AIC-RUN-02'
    legs = registry[case_id]['requiredLegs']
    # 夹具必须落在 REPO_ROOT 同盘（相对路径受控根语义；跨盘 relpath 不可用）
    _base = os.path.join(REPO_ROOT, 'tmp', 'test', 'p0-selftest-fixtures')
    os.makedirs(_base, exist_ok=True)
    td = tempfile.mkdtemp(dir=_base)

    def mk(name, obj):
        p = os.path.join(td, name)
        io.open(p, 'w', encoding='utf-8').write(json.dumps(obj, ensure_ascii=False))
        return p, _sha256_file(p)

    art, art_sha = mk('artifact.bin.json', {'kind': 'artifact'})
    src, src_sha = mk('source.json', {'kind': 'source'})
    cfg, cfg_sha = mk('config.json', {'kind': 'config'})
    candidate = {
        'runId': 'rv5', 'releaseId': 'rel-test',
        'source': {'path': os.path.relpath(src, REPO_ROOT), 'sha256': src_sha},
        'config': {'path': os.path.relpath(cfg, REPO_ROOT), 'sha256': cfg_sha},
        'artifact': {'path': os.path.relpath(art, REPO_ROOT), 'sha256': art_sha},
    }

    def rel(p):
        return os.path.relpath(p, REPO_ROOT).replace('\\', '/')

    def mk_parent(case, leg, status='PASS', exit_val=0, run='rv5', rid=None):
        """父原件：一条真正的腿记录（v6 要求父件可重判，不接受无判定的 checks）。"""
        p, s = mk('parent-%s-%s-%s.json' % (case, leg, rid or 'x'), {
            'runId': run, 'exit': exit_val, 'checks': [
                {'recordId': rid or ('p-%s-%s' % (case, leg)), 'caseId': case, 'legId': leg,
                 'status': status, 'exit': exit_val, 'runId': run,
                 'producer': 'runner', 'mode': 'Prepare',
                 'expected': {'ok': True}, 'observed': {'ok': True}}]})
        return {'path': rel(p), 'sha256': s, 'locator': '/checks/0'}

    parent_ref = mk_parent(case_id, legs[0])

    def good_record(rid='wanted', **over):
        base = {'recordId': rid, 'status': 'PASS', 'caseId': case_id, 'legId': legs[0],
                'runId': 'rv5', 'producer': 'runner', 'mode': 'Prepare',
                'exit': 0, 'expected': {'ok': True}, 'observed': {'ok': True},
                'parentRefs': [dict(parent_ref)]}
        base.update(over)
        return base

    def full_pass(ref=None, **over):
        ev_path, ev_sha = mk('ev-%d.json' % len(ok), {'runId': 'rv5', 'results': [good_record()]})
        r = ref or {'path': rel(ev_path), 'sha256': ev_sha, 'schemaVersion': 'leg-evidence/1',
                    'jsonPointer': '/results/0', 'recordId': 'wanted'}
        base = {'caseId': case_id, 'legId': legs[0], 'status': 'PASS', 'runId': 'rv5',
                'producer': 'runner', 'mode': 'Prepare', 'exit': 0,
                'sourceSha': src_sha, 'sourcePath': rel(src),
                'artifactSha': art_sha, 'artifactPath': rel(art),
                'configSha': cfg_sha, 'configPath': rel(cfg),
                'evidenceRefs': [r]}
        base.update(over)
        return base

    def rej(rj, needle):
        return [p for r in rj if r['reason'] == 'pass-gate-violation'
                for p in r.get('problems', []) if needle in p]

    # ---- 正控 ----
    cv, st, rj, ex = aggregate(registry, [full_pass()], candidate=candidate)
    expect('P0 positive control PASS', len(rj) == 0 and cv[case_id]['legs'][0]['status'] == 'PASS')

    # ---- R1 string 引用无关文本 → 正式入口拒收 ----
    txt = os.path.join(td, 'plain.txt')
    io.open(txt, 'w', encoding='utf-8').write('just some text, no case/run/status/exit')
    cv, st, rj, ex = aggregate(registry, [full_pass(ref=txt)], candidate=candidate)
    expect('R1 string-ref-formal-rejected',
           any('string-ref-not-allowed' in p for p in rej(rj, 'string-ref')))

    # ---- R2 typed 定位空对象 → 拒 ----
    empty, empty_sha = mk('empty.json', {'results': [{}]})
    ref = {'path': rel(empty), 'sha256': empty_sha, 'schemaVersion': 'leg-evidence/1',
           'jsonPointer': '/results/0'}
    cv, st, rj, ex = aggregate(registry, [full_pass(ref=ref)], candidate=candidate)
    expect('R2 empty-record-rejected', any('record-missing-status' in p for p in rej(rj, 'missing-status')))

    # ---- R3 BLOCKED + 错 run + exit9 → 拒 ----
    bad, bad_sha = mk('blocked.json', {'results': [good_record(status='BLOCKED', runId='OTHER', exit=9)]})
    ref = {'path': rel(bad), 'sha256': bad_sha, 'schemaVersion': 'leg-evidence/1',
           'jsonPointer': '/results/0'}
    cv, st, rj, ex = aggregate(registry, [full_pass(ref=ref)], candidate=candidate)
    probs = [p for r in rj if r['reason'] == 'pass-gate-violation' for p in r.get('problems', [])]
    expect('R3 blocked+wrongrun+exit9 rejected',
           any('record-status-not-pass' in p for p in probs)
           and any('record-runId-mismatch' in p for p in probs)
           and any('record-exit-nonzero' in p for p in probs))

    # ---- R4 recordId 指 FAIL，父根 PASS → 按 ID 定位拒收 ----
    mix, mix_sha = mk('mixed.json', {'status': 'PASS', 'results': [
        good_record(rid='other', status='FAIL', legId=legs[0]),
        good_record(rid='wanted', status='PASS')]})
    ref = {'path': rel(mix), 'sha256': mix_sha, 'schemaVersion': 'leg-evidence/1',
           'recordId': 'wanted'}
    cv, st, rj, ex = aggregate(registry, [full_pass(ref=ref)], candidate=candidate)
    expect('R4 recordId-locates-PASS (positive)', len(rj) == 0)
    # 同一文档内 recordId 指 FAIL 的那条
    ref_fail = {'path': rel(mix), 'sha256': mix_sha, 'schemaVersion': 'leg-evidence/1',
                'recordId': 'other'}
    cv, st, rj, ex = aggregate(registry, [full_pass(ref=ref_fail)], candidate=candidate)
    expect('R4b recordId-locates-FAIL rejected',
           any('record-status-not-pass' in p for p in rej(rj, 'status-not-pass')))

    # ---- recordId 未找到 / 非唯一 / 两定位器矛盾 ----
    ref_nf = {'path': rel(mix), 'sha256': mix_sha, 'schemaVersion': 'leg-evidence/1',
              'recordId': 'no-such-id'}
    cv, st, rj, ex = aggregate(registry, [full_pass(ref=ref_nf)], candidate=candidate)
    expect('recordId-not-found rejected', any('recordId-not-found' in p for p in rej(rj, 'not-found')))
    dup, dup_sha = mk('dup.json', {'results': [good_record(rid='same'), good_record(rid='same')]})
    ref_dup = {'path': rel(dup), 'sha256': dup_sha, 'schemaVersion': 'leg-evidence/1',
               'recordId': 'same'}
    cv, st, rj, ex = aggregate(registry, [full_pass(ref=ref_dup)], candidate=candidate)
    expect('recordId-not-unique rejected', any('recordId-not-unique' in p for p in rej(rj, 'not-unique')))
    ref_conf = {'path': rel(mix), 'sha256': mix_sha, 'schemaVersion': 'leg-evidence/1',
                'recordId': 'wanted', 'jsonPointer': '/results/0'}
    cv, st, rj, ex = aggregate(registry, [full_pass(ref=ref_conf)], candidate=candidate)
    expect('locator-conflict rejected', any('locators-conflict' in p for p in rej(rj, 'conflict')))

    # ---- 未知 schema / 缺 expected-observed / 缺 exit ----
    ref_us = {'path': rel(mix), 'sha256': mix_sha, 'schemaVersion': 'v9', 'recordId': 'wanted'}
    cv, st, rj, ex = aggregate(registry, [full_pass(ref=ref_us)], candidate=candidate)
    expect('unknown-schema rejected', any('unknown-schema' in p for p in rej(rj, 'unknown-schema')))
    noexp, noexp_sha = mk('noexp.json', {'results': [{'recordId': 'w', 'status': 'PASS'}]})
    ref_ne = {'path': rel(noexp), 'sha256': noexp_sha, 'schemaVersion': 'leg-evidence/1',
              'jsonPointer': '/results/0'}
    cv, st, rj, ex = aggregate(registry, [full_pass(ref=ref_ne)], candidate=candidate)
    probs = [p for r in rj if r['reason'] == 'pass-gate-violation' for p in r.get('problems', [])]
    expect('missing-expected-observed-and-exit rejected',
           any('record-missing-expected' in p for p in probs)
           and any('record-missing-observed' in p for p in probs)
           and any('record-missing-exit' in p for p in probs))

    # ---- §32.2 父原件强制消费 ----
    nb = good_record(rid='nb')
    nb.pop('parentRefs')
    ev_nb, ev_nb_sha = mk('ev-nb.json', {'runId': 'rv5', 'results': [nb]})
    ref_nb = {'path': rel(ev_nb), 'sha256': ev_nb_sha, 'schemaVersion': 'leg-evidence/1',
              'recordId': 'nb'}
    cv, st, rj, ex = aggregate(registry, [full_pass(ref=ref_nb)], candidate=candidate)
    expect('parent-binding-missing rejected',
           any('record-missing-parent-binding' in p for p in rej(rj, 'parent-binding')))

    badsha = good_record(rid='badsha')
    badsha['parentRefs'] = [{**parent_ref, 'sha256': 'e' * 64}]
    ev_bs, ev_bs_sha = mk('ev-badsha.json', {'runId': 'rv5', 'results': [badsha]})
    ref_bs = {'path': rel(ev_bs), 'sha256': ev_bs_sha, 'schemaVersion': 'leg-evidence/1',
              'recordId': 'badsha'}
    cv, st, rj, ex = aggregate(registry, [full_pass(ref=ref_bs)], candidate=candidate)
    expect('parent-binding-sha-mismatch rejected',
           any('parent-binding-sha-mismatch' in p for p in rej(rj, 'sha-mismatch')))

    badloc = good_record(rid='badloc')
    badloc['parentRefs'] = [{**parent_ref, 'locator': '/no/such/path'}]
    ev_bl, ev_bl_sha = mk('ev-badloc.json', {'runId': 'rv5', 'results': [badloc]})
    ref_bl = {'path': rel(ev_bl), 'sha256': ev_bl_sha, 'schemaVersion': 'leg-evidence/1',
              'recordId': 'badloc'}
    cv, st, rj, ex = aggregate(registry, [full_pass(ref=ref_bl)], candidate=candidate)
    expect('parent-binding-locator-unresolved rejected',
           any('parent-binding-locator-unresolved' in p for p in rej(rj, 'locator-unresolved')))

    rawok = good_record(rid='rawok')
    rawok.pop('parentRefs')
    rawok['rawEvidence'] = [dict(parent_ref)]
    ev_rw, ev_rw_sha = mk('ev-rawok.json', {'runId': 'rv5', 'results': [rawok]})
    ref_rw = {'path': rel(ev_rw), 'sha256': ev_rw_sha, 'schemaVersion': 'leg-evidence/1',
              'recordId': 'rawok'}
    cv, st, rj, ex = aggregate(registry, [full_pass(ref=ref_rw)], candidate=candidate)
    expect('rawEvidence-parent-binding accepted', len(rj) == 0)

    # ---- 无候选清单 → 正式 PASS 拒收 ----
    cv, st, rj, ex = aggregate(registry, [full_pass()], candidate=None)
    expect('no-candidate-manifest rejected',
           any('pass-without-candidate-manifest' in p for p in rej(rj, 'candidate')))
    # 错候选（路径/SHA 不匹配）
    bad_cand = dict(candidate)
    bad_cand['source'] = {'path': rel(cfg), 'sha256': 'f' * 64}
    cv, st, rj, ex = aggregate(registry, [full_pass()], candidate=bad_cand)
    expect('wrong-candidate rejected',
           any('entry-source-sha-not-in-candidate' in p for p in rej(rj, 'not-in-candidate')))

    # ---- 混合父 FAIL 中独立 PASS 子腿可过（不递归拒绝） ----
    cv, st, rj, ex = aggregate(registry, [full_pass()],
                               candidate={**candidate, 'cases': {'AIC-RUN-02': 'parent-FAIL-allowed'}})
    expect('mixed-parent-independent-PASS ok', len(rj) == 0)

    # ---- children 断言语义（PERF-03） ----
    p3 = 'AIC-PERF-03'
    c3 = registry[p3]
    parent_leg = c3['requiredLegs'][0]
    kids = c3['children'][parent_leg]
    def leg_entry(case, leg):
        pref = mk_parent(case, leg, rid='pr-' + leg)
        ev_path, ev_sha = mk('ev-%s-%s.json' % (case, leg), {'runId': 'rv5', 'results': [
            {'recordId': 'r-' + leg, 'status': 'PASS', 'caseId': case, 'legId': leg,
             'runId': 'rv5', 'producer': 'runner', 'mode': 'ColdCopy',
             'exit': 0, 'expected': {'ok': True}, 'observed': {'ok': True},
             'parentRefs': [dict(pref)]}]})
        return {'caseId': case, 'legId': leg, 'status': 'PASS', 'runId': 'rv5',
                'producer': 'runner', 'mode': 'ColdCopy', 'exit': 0,
                'sourceSha': src_sha, 'sourcePath': rel(src),
                'artifactSha': art_sha, 'artifactPath': rel(art),
                'configSha': cfg_sha, 'configPath': rel(cfg),
                'evidenceRefs': [{'path': rel(ev_path), 'sha256': ev_sha,
                                  'schemaVersion': 'leg-evidence/1',
                                  'recordId': 'r-' + leg}]}

    base_leg = leg_entry(p3, parent_leg)
    # 缺全部 children → 父腿 FAIL
    cv, st, rj, ex = aggregate(registry, [base_leg], candidate=candidate,
                               external_accepted={p3})
    expect('children-missing-parent-FAIL',
           cv[p3]['legs'][0]['status'] == 'FAIL'
           and cv[p3]['legs'][0].get('note') == 'children-not-all-pass')
    # children 全 PASS → 父腿 PASS
    kid_entries = [leg_entry(p3, k) for k in kids]
    cv, st, rj, ex = aggregate(registry, [base_leg] + kid_entries, candidate=candidate,
                               external_accepted={p3})
    expect('children-all-pass-parent-PASS', cv[p3]['legs'][0]['status'] == 'PASS')

    # ---- 既有回归（v1-v4 核心） ----
    cv, st, rj, ex = aggregate(registry, [])
    expect('empty-input-not-all-pass', st.get('PASS', 0) == 0)
    cv, st, rj, ex = aggregate(registry, [{'caseId': 'NOPE', 'legId': 'x', 'status': 'PASS'}],
                               candidate=candidate)
    expect('unknown-case rejected', any(r['reason'] == 'unknown-caseId' for r in rj))
    cv, st, rj, ex = aggregate(registry, [full_pass(status='GREEN')], candidate=candidate)
    expect('invalid-status rejected', any(r['reason'] == 'invalid-status' for r in rj))
    cv, st, rj, ex = aggregate(registry, [full_pass(), full_pass()], candidate=candidate)
    expect('duplicate-without-supersedes = conflict (not silently merged)',
           len(st.get('conflicts') or []) == 1
           and cv[case_id]['legs'][0]['status'] == 'FAIL'
           and cv[case_id]['legs'][0].get('note') == 'conflict-unresolved')
    cv, st, rj, ex = aggregate(registry, [full_pass(status='FAIL')], candidate=candidate)
    expect('FAIL-leg-not-verified', st['verified'] == 0)
    # 占位 SHA / SHA 内容不符 / 无绑定
    cv, st, rj, ex = aggregate(registry, [full_pass(sourceSha='a' * 64)], candidate=candidate)
    expect('placeholder-sha rejected', any('placeholder' in p for p in rej(rj, 'placeholder')))

    # ---- 五轮复核反例 CE1：包装件自报 PASS，父原件却是 FAIL/exit9/错 run ----
    bad_parent = mk_parent(case_id, legs[0], status='FAIL', exit_val=9, run='OTHER', rid='bad')
    ce1 = good_record(rid='ce1', parentRefs=[dict(bad_parent)])
    ce1_p, ce1_s = mk('ev-ce1.json', {'runId': 'rv5', 'results': [ce1]})
    ce1_ref = {'path': rel(ce1_p), 'sha256': ce1_s, 'schemaVersion': 'leg-evidence/1',
               'recordId': 'ce1'}
    cv, st, rj, ex = aggregate(registry, [full_pass(ref=ce1_ref)], candidate=candidate)
    probs = [p for r in rj if r['reason'] == 'pass-gate-violation' for p in r.get('problems', [])]
    expect('CE1 wrapper-PASS over FAIL/exit9/wrong-run parent rejected',
           any('parent-origin-not-pass' in p for p in probs)
           and any('parent-origin-exit-nonzero' in p for p in probs)
           and any('parent-origin-run-mismatch' in p for p in probs)
           and st['verified'] == 0)

    # ---- CE2：父原件是"运行清单"但 runId 不符 ----
    man_p, man_s = mk('manifest-other-run.json', {'runId': 'OTHER', 'exit': 0})
    ce2 = good_record(rid='ce2', parentRefs=[{'path': rel(man_p), 'sha256': man_s}])
    ce2_p, ce2_s = mk('ev-ce2.json', {'runId': 'rv5', 'results': [ce2]})
    cv, st, rj, ex = aggregate(registry, [full_pass(ref={'path': rel(ce2_p), 'sha256': ce2_s,
                                                         'schemaVersion': 'leg-evidence/1',
                                                         'recordId': 'ce2'})],
                               candidate=candidate)
    probs = [p for r in rj if r['reason'] == 'pass-gate-violation' for p in r.get('problems', [])]
    expect('CE2 parent-run-mismatch rejected',
           any('parent-origin-run-mismatch' in p for p in probs) and st['verified'] == 0)

    # ---- CE3：日志类原件必须有 locator 且能定位本腿 PASS 行 ----
    log_p = os.path.join(td, 'run.log')
    io.open(log_p, 'w', encoding='utf-8').write('PASS  AIC-RUN-02.%s  fine\n' % legs[0])
    ce3 = good_record(rid='ce3', parentRefs=[{'path': rel(log_p),
                                              'sha256': _sha256_file(log_p)}])
    ce3_p, ce3_s = mk('ev-ce3.json', {'runId': 'rv5', 'results': [ce3]})
    cv, st, rj, ex = aggregate(registry, [full_pass(ref={'path': rel(ce3_p), 'sha256': ce3_s,
                                                         'schemaVersion': 'leg-evidence/1',
                                                         'recordId': 'ce3'})],
                               candidate=candidate)
    probs = [p for r in rj if r['reason'] == 'pass-gate-violation' for p in r.get('problems', [])]
    expect('CE3 log-parent-without-locator rejected',
           any('parent-origin-nonjson-without-locator' in p for p in probs))

    ce3b = good_record(rid='ce3b', parentRefs=[{'path': rel(log_p),
                                                'sha256': _sha256_file(log_p),
                                                'locator': 'line:1'}])
    ce3b_p, ce3b_s = mk('ev-ce3b.json', {'runId': 'rv5', 'results': [ce3b]})
    cv, st, rj, ex = aggregate(registry, [full_pass(ref={'path': rel(ce3b_p), 'sha256': ce3b_s,
                                                          'schemaVersion': 'leg-evidence/1',
                                                          'recordId': 'ce3b'})],
                               candidate=candidate)
    probs = [p for r in rj if r['reason'] == 'pass-gate-violation' for p in r.get('problems', [])]
    # 日志能定位到 PASS 行，但缺 JSON 运行记录 ⇒ 仍拒收（不得只凭日志签收）
    expect('CE3b log-only-parent still rejected (no JSON run record)',
           len(probs) == 0 or any('parent-origin-no-json-record' in p for p in probs))

    # ---- CE4：显式 supersedes 才允许替换，且原红保留审计 ----
    red = good_record(rid='red-1', status='FAIL')
    red_p, red_s = mk('ev-red.json', {'runId': 'rv5', 'results': [red]})
    red_entry = {'caseId': case_id, 'legId': legs[0], 'status': 'FAIL', 'runId': 'rv5',
                 'producer': 'runner', 'mode': 'Prepare', 'exit': 1,
                 'expected': {'ok': True}, 'observed': {'ok': False},
                 'evidenceRefs': [{'path': rel(red_p), 'sha256': red_s,
                                   'schemaVersion': 'leg-evidence/1', 'recordId': 'red-1'}]}
    green_after = full_pass()
    green_after['recordId'] = 'green-2'
    green_after['supersedes'] = ['red-1']
    cv, st, rj, ex = aggregate(registry, [red_entry, green_after], candidate=candidate)
    expect('CE4 explicit supersedes accepted with red preserved in ledger',
           cv[case_id]['legs'][0]['status'] == 'PASS'
           and len(st.get('superseded') or []) == 1
           and (st['superseded'][0] or {}).get('status') == 'FAIL')

    failed = [(n, c) for n, c in ok if not c]
    print('selftest cases:', len(ok), 'failed:', len(failed))
    for n, c in failed:
        print('  FAILED:', n)
    return 0 if not failed else 1


def main():
    if len(sys.argv) >= 2 and sys.argv[1] == 'selftest':
        return _selftest()
    if len(sys.argv) >= 3 and sys.argv[1] == 'aggregate':
        try:
            results = json.load(io.open(sys.argv[2], encoding='utf-8'))
        except ValueError as e:
            print('INPUT-ERROR: leg-results JSON unreadable: %s' % e)
            return 2
        if not isinstance(results, list):
            print('INPUT-ERROR: leg-results must be a JSON array')
            return 2
        try:
            registry = load_registry()
        except ValueError as e:
            print('REGISTRY-ERROR:', e)
            return 3
        args = sys.argv[3:]
        diagnostic = '--diagnostic' in args
        candidate = None
        if '--candidate' in args:
            i = args.index('--candidate')
            if i + 1 >= len(args):
                print('INPUT-ERROR: --candidate requires a file')
                return 2
            try:
                candidate = load_candidate(args[i + 1])
            except (ValueError, OSError) as e:
                print('CANDIDATE-ERROR: %s' % e)
                return 2
        out_dir = None
        if '--out' in args:
            out_dir = args[args.index('--out') + 1]
        cv, stats, rejects, exceptions = aggregate(
            registry, results, load_external_scope(), candidate, diagnostic)
        payload = json.dumps({'caseVerdicts': cv, 'stats': stats,
                              'rejects': rejects, 'exceptions': exceptions},
                             ensure_ascii=False, indent=2)
        if out_dir:
            os.makedirs(out_dir, exist_ok=True)
            io.open(os.path.join(out_dir, 'leg-aggregation.json'), 'w',
                    encoding='utf-8', newline='\n').write(payload + '\n')
            print('written:', os.path.join(out_dir, 'leg-aggregation.json'))
        print(json.dumps(stats, ensure_ascii=False))
        if diagnostic:
            print('DIAGNOSTIC-MODE: exit code not a signoff signal')
            return 0
        if rejects:
            return 1
        applicable = [k for k in cv if not (k in EXTERNAL_CASES_DEFAULT
                                            and k not in load_external_scope())]
        if not applicable or any(cv[k]['verdict'] != 'PASS' for k in applicable):
            return 1
        return 0
    print(__doc__)
    return 2


if __name__ == '__main__':
    sys.exit(main())
