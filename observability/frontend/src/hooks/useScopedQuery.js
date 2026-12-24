import { useMemo, useRef, useEffect, useCallback } from 'react';
import { useSystemScope } from '../context/SystemScopeContext';
import {
  isQueryableScope,
  resolveOperationScope,
  scopeKindForMode,
} from '../lib/systemScopeModel';

/**
 * 共享范围查询接线（87 P2 多系统 + 按操作权限校验，兼容 L8 §N.10.1 状态规则 2/5）。
 *
 * useScopedQuery(options) — 把共享范围状态机翻译成「查询参数 + 校验合同」：
 *   - all：请求省略 systemKey/systemKeys，expectedSystems = 当前操作可读 ∩ 汇总集合
 *   - single：显式 systemKey，expectedSystems = [key]
 *   - subset：显式 systemKeys（排序去重），expectedSystems = selectedSystemKeys
 *   - loading/none/selection-required：ready=false，调用方必须停业务查询
 *   - 跨页操作范围不匹配（如驾驶舱选 A+B 切到仅可读 A 的日志页，B16）：
 *     ready=false, mode='selection-required', selectionInvalidReason='OPERATION_SCOPE_MISMATCH'，
 *     不发查询、不静默扩大到 all
 *   - legacy（无 Provider 的隔离测试）：ready=true 但 validateScope=false，不参与校验
 *
 * fetchWithScopeValidation — 规则 5 + B11/B12 校验：
 *   - 每次 await 前后检查 isCurrent()，切换范围后迟到响应与迟到错误一律抛 AbortError 丢弃（B11）
 *   - 同时校验 applied_systems 与 access_revision / rollup_revision（B12）
 *   - 不符时先 refreshScope 再重试一次；仍不符抛 OBS_SCOPE_MISMATCH 拒呈现
 */

/** 集合相等即匹配（顺序无关）；任一侧非数组/数量不符/内容不符一律 fail closed。 */
export function scopeMatchesExpected(expectedSystems, appliedSystems) {
  if (!Array.isArray(expectedSystems) || !Array.isArray(appliedSystems)) return false;
  if (expectedSystems.length !== appliedSystems.length) return false;
  const expected = [...expectedSystems].sort();
  const applied = [...appliedSystems].sort();
  return expected.every((key, index) => key === applied[index]);
}

/** meta 兼容两种形态：client.js 归一后的 camelCase，或未经归一的 snake_case 原始响应。 */
function appliedSystemsOf(meta) {
  if (!meta || typeof meta !== 'object') return null;
  if (Array.isArray(meta.appliedSystems)) return meta.appliedSystems;
  if (Array.isArray(meta.applied_systems)) return meta.applied_systems;
  return null;
}

function readNumericField(meta, camelKey, snakeKey) {
  if (!meta || typeof meta !== 'object') return null;
  const raw = meta[camelKey] !== undefined ? meta[camelKey] : meta[snakeKey];
  if (raw === undefined || raw === null || raw === '') return null;
  const num = Number(raw);
  return Number.isFinite(num) ? num : null;
}

/** B12：当客户端与服务端均携带修订号时，校验 access_revision 与 rollup_revision 一致。 */
export function revisionMatchesExpected(expectedAccessRevision, expectedRollupRevision, meta) {
  if (!meta || typeof meta !== 'object') return true;
  if (Number.isFinite(expectedAccessRevision)) {
    const actualAccess = readNumericField(meta, 'accessRevision', 'access_revision');
    if (actualAccess !== null && actualAccess !== Number(expectedAccessRevision)) {
      return false;
    }
  }
  if (Number.isFinite(expectedRollupRevision)) {
    const actualRollup = readNumericField(meta, 'rollupRevision', 'rollup_revision');
    if (actualRollup !== null && actualRollup !== Number(expectedRollupRevision)) {
      return false;
    }
  }
  return true;
}

function normalizePermissions(options) {
  const list = [];
  if (typeof options?.permissionCode === 'string' && options.permissionCode.trim()) {
    list.push(options.permissionCode.trim());
  }
  if (Array.isArray(options?.requiredPermissions)) {
    for (const perm of options.requiredPermissions) {
      if (typeof perm === 'string' && perm.trim() && !list.includes(perm.trim())) {
        list.push(perm.trim());
      }
    }
  }
  return list;
}

export function useScopedQuery(options = {}) {
  const scope = useSystemScope();
  const {
    mode,
    selectedSystemKey,
    selectedSystemKeys,
    readableSystemKeys,
    rollupSystemKeys,
    effectiveSystemsByPermission,
    rollupSystemsByPermission,
    accessRevision,
    rollupRevision,
    generation,
    isLegacy,
  } = scope;

  const permKey = normalizePermissions(options).join('\u0000');
  const perms = useMemo(() => (permKey === '' ? [] : permKey.split('\u0000')), [permKey]);

  const opScope = useMemo(
    () => resolveOperationScope({
      readableSystemKeys,
      rollupSystemKeys,
      effectiveSystemsByPermission,
      rollupSystemsByPermission,
    }, perms),
    [readableSystemKeys, rollupSystemKeys, effectiveSystemsByPermission, rollupSystemsByPermission, perms],
  );

  const allowedKey = opScope.visibleKeys.join('\u0000');
  const allowedSystemsForPage = useMemo(
    () => (allowedKey === '' ? [] : allowedKey.split('\u0000')),
    [allowedKey],
  );

  const selectedList = Array.isArray(selectedSystemKeys) ? selectedSystemKeys : [];
  const isSingleRaw = mode === 'single'
    && typeof selectedSystemKey === 'string' && selectedSystemKey !== '';
  const isSubsetRaw = mode === 'subset' && selectedList.length > 0;

  let effectiveMode = mode;
  let ready = false;
  let selectionInvalidReason = null;
  let rawExpected = [];

  if (isLegacy === true) {
    effectiveMode = 'all';
    ready = true;
    rawExpected = [];
  } else if (mode === 'loading' || mode === 'none' || mode === 'selection-required') {
    effectiveMode = mode;
    ready = false;
    rawExpected = [];
  } else if (opScope.operationScoped && opScope.visibleKeys.length === 0) {
    effectiveMode = 'none';
    ready = false;
    selectionInvalidReason = 'NO_OPERATION_SYSTEMS';
    rawExpected = [];
  } else if (isSingleRaw) {
    if (opScope.operationScoped && !opScope.visibleKeys.includes(selectedSystemKey)) {
      effectiveMode = 'selection-required';
      ready = false;
      selectionInvalidReason = 'OPERATION_SCOPE_MISMATCH';
      rawExpected = [];
    } else {
      effectiveMode = 'single';
      ready = true;
      rawExpected = [selectedSystemKey];
    }
  } else if (isSubsetRaw) {
    if (opScope.operationScoped && !selectedList.every((k) => opScope.visibleKeys.includes(k))) {
      effectiveMode = 'selection-required';
      ready = false;
      selectionInvalidReason = 'OPERATION_SCOPE_MISMATCH';
      rawExpected = [];
    } else {
      effectiveMode = 'subset';
      ready = true;
      rawExpected = selectedList;
    }
  } else if (mode === 'all') {
    if (opScope.rollupKeys.length === 0 && opScope.visibleKeys.length > 0) {
      effectiveMode = 'selection-required';
      ready = false;
      selectionInvalidReason = 'EMPTY_ROLLUP';
      rawExpected = [];
    } else {
      effectiveMode = 'all';
      ready = true;
      rawExpected = opScope.rollupKeys;
    }
  }

  const latest = useRef({ generation, ready });
  latest.current = { generation, ready };
  const mounted = useRef(true);
  useEffect(() => {
    mounted.current = true;
    return () => { mounted.current = false; };
  }, []);

  const snapshotRef = scope.snapshotRef;
  const isCurrent = useCallback((captured) => {
    const snap = snapshotRef?.current;
    const snapReady = snap ? isQueryableScope(snap) : latest.current.ready;
    const readyNow = latest.current.ready && snapReady;
    const generationNow = snap ? snap.generation : latest.current.generation;
    return mounted.current && readyNow && captured === generationNow;
  }, [snapshotRef]);

  /** 内容键：期望集合不变 ⇒ expectedSystems / systemKeys / scopeParams 引用不变 */
  const expectedKey = rawExpected.join('\u0000');
  const expectedSystems = useMemo(
    () => (expectedKey === '' ? [] : expectedKey.split('\u0000')),
    [expectedKey],
  );

  const systemKey = ready && effectiveMode === 'single' ? selectedSystemKey : undefined;
  const systemKeys = ready && effectiveMode === 'subset' ? expectedSystems : undefined;
  const scopeParams = useMemo(() => {
    if (!ready) return {};
    if (effectiveMode === 'single' && systemKey) return { systemKey };
    if (effectiveMode === 'subset' && systemKeys && systemKeys.length > 0) return { systemKeys };
    return {};
  }, [ready, effectiveMode, systemKey, systemKeys]);

  const scopeKind = ready ? scopeKindForMode(effectiveMode) : 'NONE';

  return useMemo(() => ({
    scope,
    mode: effectiveMode,
    scopeKind,
    scopeParams,
    /** single 显式 key；all/subset/不可用 mode 一律不带（永不同时带 systemKey 与 systemKeys） */
    systemKey,
    /** subset 显式排序数组；其余 mode 为 undefined */
    systemKeys,
    ready,
    selectionInvalidReason,
    allowedSystemsForPage,
    scopeGeneration: generation,
    /** legacy（隔离测试）不参与 applied_systems 校验 */
    validateScope: isLegacy !== true,
    expectedSystems,
    expectedAccessRevision: accessRevision,
    expectedRollupRevision: rollupRevision,
    refreshScope: scope.refreshScope,
    isCurrent,
  }), [
    scope,
    effectiveMode,
    scopeKind,
    scopeParams,
    systemKey,
    systemKeys,
    ready,
    selectionInvalidReason,
    allowedSystemsForPage,
    generation,
    isLegacy,
    expectedSystems,
    accessRevision,
    rollupRevision,
    isCurrent,
  ]);
}

function makeAbortError() {
  const error = new Error('查询已因范围变更或页面卸载取消');
  error.name = 'AbortError';
  return error;
}

/**
 * @param {() => Promise<object>} attempt 发起一次业务查询；includeMeta 时返回 { data, meta }
 * @param {object} options
 * @param {string[]} options.expectedSystems 期望的后端 applied_systems
 * @param {number} [options.expectedAccessRevision] 期望的后端 access_revision
 * @param {number} [options.expectedRollupRevision] 期望的后端 rollup_revision
 * @param {() => Promise<void>} [options.refreshScope] 范围或修订不符时刷新 me 授权（拉新一次）
 * @param {boolean} [options.validate=true] legacy 时 false：不校验不重试，原样返回
 * @param {(result: object) => object|null} [options.metaOf] 从 result 取 meta；默认 result.meta
 * @param {() => boolean} [options.isCurrent] 检查当前请求代次是否仍有效
 */
export async function fetchWithScopeValidation(attempt, {
  expectedSystems,
  expectedAccessRevision,
  expectedRollupRevision,
  refreshScope,
  validate = true,
  metaOf,
  isCurrent,
} = {}) {
  const checkCurrent = () => {
    if (typeof isCurrent === 'function' && !isCurrent()) {
      throw makeAbortError();
    }
  };

  const runAttempt = async () => {
    try {
      const value = await attempt();
      checkCurrent();
      return value;
    } catch (err) {
      // B11：旧代请求的迟到错误在范围切换后必须静默丢弃（转为 AbortError），不得覆盖新范围结果。
      checkCurrent();
      throw err;
    }
  };

  checkCurrent();
  if (validate !== true) {
    return runAttempt();
  }
  const readMeta = typeof metaOf === 'function'
    ? metaOf
    : (result) => (result && typeof result === 'object' ? result.meta ?? null : null);

  const isMetaValid = (meta) => (
    scopeMatchesExpected(expectedSystems, appliedSystemsOf(meta))
    && revisionMatchesExpected(expectedAccessRevision, expectedRollupRevision, meta)
  );

  let result = await runAttempt();
  let meta = readMeta(result);
  if (isMetaValid(meta)) {
    return result;
  }

  // 范围或修订不符（B12）：刷新一次 me（授权可能刚变化），再重试一次
  if (typeof refreshScope === 'function') {
    try {
      await refreshScope();
    } catch {
      checkCurrent();
    }
  }
  checkCurrent();
  result = await runAttempt();
  meta = readMeta(result);
  if (isMetaValid(meta)) {
    return result;
  }

  // 仍不符：受控失败，拒呈现（不以客户端过滤冒充后端修复）
  // 这是浏览器校验编号，不是服务端 request_id/traceId，不含账号或业务数据。
  const applied = appliedSystemsOf(meta);
  const clientQueryId = `scope-${globalThis.crypto?.randomUUID?.()
    ?? `${Date.now().toString(36)}-${Math.random().toString(36).slice(2)}`}`;
  const err = new Error(`查询范围不一致：后端应用系统或权限修订与当前共享范围不符，已停止呈现（OBS_SCOPE_MISMATCH；客户端校验编号 ${clientQueryId}）`);
  err.code = 'OBS_SCOPE_MISMATCH';
  err.clientQueryId = clientQueryId;
  err.expectedSystems = Array.isArray(expectedSystems) ? [...expectedSystems] : [];
  err.appliedSystems = Array.isArray(applied) ? [...applied] : [];
  err.expectedAccessRevision = expectedAccessRevision ?? null;
  err.actualAccessRevision = readNumericField(meta, 'accessRevision', 'access_revision');
  throw err;
}
