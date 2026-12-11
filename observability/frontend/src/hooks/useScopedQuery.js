import { useMemo, useRef, useEffect, useCallback } from 'react';
import { isQueryableScope, useSystemScope } from '../context/SystemScopeContext';

/**
 * L8 共享范围查询接线（设计 72 §N.10.1 状态规则 2/5）。
 *
 * useScopedQuery — 把共享范围状态机翻译成「查询参数 + 校验合同」：
 *   - single：显式 systemKey，expectedSystems=[key]
 *   - all：请求省略 systemKey，expectedSystems=me 授权全集（≠全库）
 *   - loading/none/selection-required：ready=false，调用方必须停业务查询
 *   - legacy（无 Provider 的隔离测试）：ready=true 但 validateScope=false，不参与校验
 *
 * fetchWithScopeValidation — 规则 5「expected applied systems」校验：
 *   响应 meta 的 applied_systems 与期望不符时，先 refreshScope（拉新 me）再重试一次；
 *   仍不符则抛 OBS_SCOPE_MISMATCH 受控错误，**拒呈现**——
 *   绝不以客户端过滤冒充后端范围修复。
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

export function useScopedQuery() {
  const scope = useSystemScope();
  const {
    mode, selectedSystemKey, readableSystemKeys, rollupSystemKeys, generation, isLegacy,
  } = scope;
  const isSingle = mode === 'single'
    && typeof selectedSystemKey === 'string' && selectedSystemKey !== '';
  const ready = isLegacy === true || mode === 'all' || isSingle;
  const latest = useRef({ generation, ready });
  latest.current = { generation, ready };
  const mounted = useRef(true);
  useEffect(() => { mounted.current = true; return () => { mounted.current = false; }; }, []);
  const snapshotRef = scope.snapshotRef;
  const isCurrent = useCallback((captured) => {
    const snap = snapshotRef?.current;
    const readyNow = snap ? isQueryableScope(snap) : latest.current.ready;
    const generationNow = snap ? snap.generation : latest.current.generation;
    return mounted.current && readyNow && captured === generationNow;
  }, [snapshotRef]);
  /** 内容键：期望集合不变 ⇒ expectedSystems 引用不变（否则消费方 effect 会被无谓重触发） */
  const allKeys = mode === 'all'
    ? (Array.isArray(rollupSystemKeys) ? rollupSystemKeys : readableSystemKeys)
    : null;
  const expectedKey = isSingle
    ? selectedSystemKey
    : (Array.isArray(allKeys) ? allKeys.join('\u0000') : '');
  const expectedSystems = useMemo(() => expectedKey === '' ? [] : expectedKey.split('\u0000'), [expectedKey]);

  return useMemo(() => ({
    scope,
    mode,
    /** single 显式 key；all/不可用 mode 一律不带（all 请求省略 systemKey） */
    systemKey: isSingle ? selectedSystemKey : undefined,
    ready,
    scopeGeneration: generation,
    /** legacy（隔离测试）不参与 applied_systems 校验 */
    validateScope: isLegacy !== true,
    expectedSystems,
    isCurrent,
  }), [scope, mode, selectedSystemKey, expectedSystems, isSingle, ready, generation, isLegacy, isCurrent]);
}

/**
 * @param {() => Promise<object>} attempt 发起一次业务查询；includeMeta 时返回 { data, meta }
 * @param {object} options
 * @param {string[]} options.expectedSystems 期望的后端 applied_systems
 * @param {() => Promise<void>} [options.refreshScope] 范围不符时刷新 me 授权（拉新一次）
 * @param {boolean} [options.validate=true] legacy 时 false：不校验不重试，原样返回
 * @param {(result: object) => object|null} [options.metaOf] 从 result 取 meta；默认 result.meta
 */
export async function fetchWithScopeValidation(attempt, {
  expectedSystems,
  refreshScope,
  validate = true,
  metaOf,
  isCurrent,
} = {}) {
  const checkCurrent = () => {
    if (typeof isCurrent === 'function' && !isCurrent()) {
      const error = new Error('查询已因范围变更或页面卸载取消');
      error.name = 'AbortError';
      throw error;
    }
  };
  checkCurrent();
  if (validate !== true) {
    const result = await attempt();
    checkCurrent();
    return result;
  }
  const readMeta = typeof metaOf === 'function'
    ? metaOf
    : (result) => (result && typeof result === 'object' ? result.meta ?? null : null);

  let result = await attempt();
  checkCurrent();
  if (scopeMatchesExpected(expectedSystems, appliedSystemsOf(readMeta(result)))) {
    return result;
  }

  // 范围不符：刷新一次 me（授权可能刚变化），再重试一次
  if (typeof refreshScope === 'function') {
    await refreshScope();
  }
  checkCurrent();
  result = await attempt();
  checkCurrent();
  const applied = appliedSystemsOf(readMeta(result));
  if (scopeMatchesExpected(expectedSystems, applied)) {
    return result;
  }

  // 仍不符：受控失败，拒呈现（不以客户端过滤冒充后端修复）
  // 这是浏览器校验编号，不是服务端 request_id/traceId，不含账号或业务数据。
  const clientQueryId = `scope-${globalThis.crypto?.randomUUID?.()
    ?? `${Date.now().toString(36)}-${Math.random().toString(36).slice(2)}`}`;
  const err = new Error(`查询范围不一致：后端应用系统与当前共享范围不符，已停止呈现（OBS_SCOPE_MISMATCH；客户端校验编号 ${clientQueryId}）`);
  err.code = 'OBS_SCOPE_MISMATCH';
  err.clientQueryId = clientQueryId;
  err.expectedSystems = Array.isArray(expectedSystems) ? [...expectedSystems] : [];
  err.appliedSystems = Array.isArray(applied) ? [...applied] : [];
  throw err;
}
