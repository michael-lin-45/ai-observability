import React, {
  createContext, useCallback, useEffect, useMemo, useRef, useState,
} from 'react';
import { STANDARD_METRIC_RANGE_MS } from '../lib/metricDisplayWindow';
import { fetchAuthorizedSystems } from '../api/client';
import { useOptionalAuth } from '../security/AuthContext';
import {
  SYSTEM_SCOPE_CHANNEL,
  SYSTEM_SCOPE_FORBIDDEN,
  SYSTEM_SCOPE_UPDATED,
} from '../lib/systemScopeEvents';
import {
  isQueryableScope,
  normalizeUniqueSorted,
  requiredPermissionsForPath,
  resolveOperationScope,
  scopeKindForMode,
} from '../lib/systemScopeModel';

export {
  isQueryableScope,
  requiredPermissionsForPath,
  resolveOperationScope,
  scopeKindForMode,
};

/**
 * 共享系统范围状态机（87 P2 多系统授权与驾驶舱视图模板，兼容 L8 §N.10.1）。
 *
 * 数据来源：/auth/me 的 readableSystemKeys、rollupSystemKeys、systemScopeRevision、
 * effectiveSystemsByPermission、rollupSystemsByPermission、accessRevision、rollupRevision。
 *
 *   mode ∈ loading | all | single | subset | none | selection-required
 *   - loading            me 成功但缺/畸形范围字段 →「系统范围尚未就绪」，停业务查询
 *   - all                动态授权汇总集（readable ∩ rollup），请求省略 systemKey/systemKeys
 *   - single             显式选中单个可见系统（允许非汇总系统，B03），请求带 systemKey
 *   - subset             显式选中明确系统集合（手工快照，不随新增系统扩大，B04），请求带 systemKeys
 *   - none               零授权 →「尚未获系统授权」，不发假全集请求
 *   - selection-required 选中失效、无可汇总系统或跨页操作范围不匹配 → 提示重选，不自动扩大
 *
 * generation 单调递增：切账户、范围/权限修订变化、切系统、退出/401 都使旧
 * generation 失效；内容相同的重复 me 刷新不递增（查询不被无效失效）。
 */
export const ALL_AUTHORIZED = 'ALL_AUTHORIZED';

export const SystemScopeContext = createContext(null);
const RELOAD_SCOPE_KEY = 'obsScopeForReload';

const EMPTY_SCOPE = {
  identity: null,
  subject: null,
  mode: 'loading',
  selectedSystemKey: null,
  selectedSystemKeys: [],
  generation: 0,
  requireExplicitSelection: false,
};

function sameKeyList(a, b) {
  if (!Array.isArray(a) || !Array.isArray(b) || a.length !== b.length) return false;
  return a.every((item, idx) => item === b[idx]);
}

function serializePermMap(map) {
  if (!map || typeof map !== 'object') return '';
  return Object.keys(map)
    .sort()
    .map((perm) => `${perm}=${normalizeUniqueSorted(map[perm]).join(',')}`)
    .join(';');
}

/** 范围身份：主体 + 修订号 + 授权/汇总集合（含按操作映射），内容相同即视为同一代。 */
function scopeIdentity(user) {
  if (!user) return 'unauthenticated';
  const keys = Array.isArray(user.readableSystemKeys) ? user.readableSystemKeys : null;
  const subject = user.id ?? user.username ?? '';
  if (!keys) return `unscoped|${subject}`;
  const rollupPart = Array.isArray(user.rollupSystemKeys)
    ? `|rollup:${user.rollupSystemKeys.join('\u0000')}`
    : '';
  const revPart = `|ar:${user.accessRevision ?? ''}|rr:${user.rollupRevision ?? ''}`;
  const permPart = user.effectiveSystemsByPermission
    ? `|ep:${serializePermMap(user.effectiveSystemsByPermission)}`
    : '';
  const rollupPermPart = user.rollupSystemsByPermission
    ? `|rp:${serializePermMap(user.rollupSystemsByPermission)}`
    : '';
  return `${subject}|${user.systemScopeRevision ?? ''}|${keys.join('\u0000')}${rollupPart}${revPart}${permPart}${rollupPermPart}`;
}

function reloadScopeHint() {
  return typeof window === 'undefined' ? null : window.history.state?.[RELOAD_SCOPE_KEY];
}

function validReloadRange(range) {
  return typeof range === 'string' && Object.hasOwn(STANDARD_METRIC_RANGE_MS, range);
}

function initialScope(user, hint) {
  if (!hint) return advanceScope(EMPTY_SCOPE, user);
  const subject = user?.id ?? user?.username;
  const sameSubject = subject != null && subject === hint.subject;
  if (sameSubject && hint.mode === 'all' && hint.systemKey === null && validReloadRange(hint.range)) {
    return advanceScope(EMPTY_SCOPE, user);
  }
  if (sameSubject && hint.mode === 'subset' && Array.isArray(hint.systemKeys) && hint.systemKeys.length > 0) {
    return advanceScope({
      ...EMPTY_SCOPE,
      mode: 'subset',
      selectedSystemKey: null,
      selectedSystemKeys: normalizeUniqueSorted(hint.systemKeys),
      requireExplicitSelection: true,
    }, user);
  }
  const selectedSystemKey = sameSubject && typeof hint.systemKey === 'string' ? hint.systemKey : null;
  return advanceScope({
    ...EMPTY_SCOPE,
    selectedSystemKey,
    selectedSystemKeys: selectedSystemKey ? [selectedSystemKey] : [],
    requireExplicitSelection: true,
  }, user);
}

/**
 * 纯函数：由 me 主体推导下一代范围状态（便于独立钉住状态规则）。
 * identity 未变化时原样返回（generation 不递增）。
 */
export function advanceScope(prev, user) {
  const identity = scopeIdentity(user);
  if (prev.identity === identity) return prev;

  const nextSubject = user ? (user.id ?? user.username ?? '') : null;
  const accountSwitched = prev.subject !== null && nextSubject !== null && prev.subject !== nextSubject;
  const keys = Array.isArray(user?.readableSystemKeys) ? user.readableSystemKeys : null;
  const rollupKeys = Array.isArray(user?.rollupSystemKeys) ? user.rollupSystemKeys : null;
  const effectiveRollup = rollupKeys ?? keys;
  const next = { ...prev, identity, subject: nextSubject, generation: prev.generation + 1 };

  if (!user || !keys) {
    // 未登录或 me 未携带范围字段：fail closed，绝不沿用旧账户范围。
    return {
      ...next,
      mode: user ? 'loading' : 'none',
      selectedSystemKey: null,
      selectedSystemKeys: [],
      requireExplicitSelection: Boolean(user && !accountSwitched && prev.requireExplicitSelection),
    };
  }
  if (keys.length === 0) {
    return {
      ...next,
      mode: 'none',
      selectedSystemKey: null,
      selectedSystemKeys: [],
      requireExplicitSelection: false,
    };
  }

  // B13：切换账号必须彻底清空原选择，绝不继承上一个账号的选中状态。
  if (accountSwitched) {
    if (effectiveRollup && effectiveRollup.length > 0) {
      return {
        ...next,
        mode: 'all',
        selectedSystemKey: null,
        selectedSystemKeys: [],
        requireExplicitSelection: false,
      };
    }
    return {
      ...next,
      mode: 'selection-required',
      selectedSystemKey: null,
      selectedSystemKeys: [],
      requireExplicitSelection: false,
    };
  }

  // B04 / B03：手工子集选择（subset）保持明确快照，不随新增系统自动扩大；
  // 只要子集中所有系统仍具授权（含非汇总系统），继续保持 subset；任一被撤则进入 selection-required。
  if (prev.mode === 'subset' && Array.isArray(prev.selectedSystemKeys) && prev.selectedSystemKeys.length > 0) {
    const allStillAuthorized = prev.selectedSystemKeys.every((k) => keys.includes(k));
    if (!allStillAuthorized) {
      return { ...next, mode: 'selection-required', selectedSystemKey: null };
    }
    return {
      ...next,
      mode: 'subset',
      selectedSystemKey: null,
      selectedSystemKeys: normalizeUniqueSorted(prev.selectedSystemKeys),
      requireExplicitSelection: false,
    };
  }

  // 单系统选择（含非汇总系统 B03）：仍在授权内则保持 single；被撤则进入 selection-required。
  if (prev.selectedSystemKey) {
    if (!keys.includes(prev.selectedSystemKey)) {
      return { ...next, mode: 'selection-required' };
    }
    return {
      ...next,
      mode: 'single',
      selectedSystemKey: prev.selectedSystemKey,
      selectedSystemKeys: [prev.selectedSystemKey],
      requireExplicitSelection: false,
    };
  }

  if (prev.requireExplicitSelection) {
    return { ...next, mode: 'selection-required' };
  }

  // B03：有授权系统但默认汇总集合为空 → 提示显式重选，不发无限制查询。
  if (effectiveRollup && effectiveRollup.length === 0) {
    return {
      ...next,
      mode: 'selection-required',
      selectedSystemKey: null,
      selectedSystemKeys: [],
      requireExplicitSelection: false,
    };
  }

  return {
    ...next,
    mode: 'all',
    selectedSystemKey: null,
    selectedSystemKeys: [],
    requireExplicitSelection: false,
  };
}

export function SystemScopeProvider({ children }) {
  const auth = useOptionalAuth();
  const user = auth?.user ?? null;
  const authRef = useRef(auth);
  const userRef = useRef(user);
  authRef.current = auth;
  userRef.current = user;

  const [reloadHint, setReloadHint] = useState(reloadScopeHint);
  const [state, setState] = useState(() => initialScope(user, reloadHint));
  const effectiveState = advanceScope(state, user);

  useEffect(() => {
    setState((prev) => advanceScope(prev, user));
  }, [user]);

  useEffect(() => {
    if (!reloadHint) return;
    setReloadHint(null);
    const historyState = { ...window.history.state };
    delete historyState[RELOAD_SCOPE_KEY];
    try {
      window.history.replaceState(historyState, '');
    } catch {
      // This document has already consumed the hint.
    }
  }, [reloadHint]);

  const stateRef = useRef(effectiveState);
  stateRef.current = effectiveState;
  const snapshotRef = useRef(effectiveState);
  if (effectiveState.generation >= snapshotRef.current.generation) {
    snapshotRef.current = effectiveState;
  }
  const refreshInFlight = useRef(null);
  const keysRef = useRef(user?.readableSystemKeys);
  keysRef.current = user?.readableSystemKeys;
  const rollupRef = useRef(user?.rollupSystemKeys);
  rollupRef.current = user?.rollupSystemKeys;

  /** 切回动态汇总（all）；若汇总集合为空但存在授权系统，进入 selection-required（B03）。 */
  const selectAll = useCallback(() => {
    const prev = stateRef.current;
    const readable = keysRef.current;
    if (!Array.isArray(readable) || readable.length === 0) return false;
    const effectiveRollup = Array.isArray(rollupRef.current) ? rollupRef.current : readable;
    if (effectiveRollup.length === 0) {
      if (prev.mode !== 'selection-required' || prev.selectedSystemKey !== null || prev.selectedSystemKeys.length > 0) {
        setState({
          ...prev,
          mode: 'selection-required',
          selectedSystemKey: null,
          selectedSystemKeys: [],
          generation: prev.generation + 1,
          requireExplicitSelection: false,
        });
      }
      return false;
    }
    if (prev.mode === 'all') return true;
    setState({
      ...prev,
      mode: 'all',
      selectedSystemKey: null,
      selectedSystemKeys: [],
      generation: prev.generation + 1,
      requireExplicitSelection: false,
    });
    return true;
  }, []);

  /**
   * 仅接受 ALL_AUTHORIZED 或当前授权可读 key（含非汇总系统，B03）。
   * 真实切换递增 generation（旧查询失效）；重复选择幂等不递增。
   */
  const selectSystem = useCallback((key) => {
    if (key === ALL_AUTHORIZED) {
      return selectAll();
    }
    const prev = stateRef.current;
    const readable = keysRef.current;
    if (typeof key === 'string' && Array.isArray(readable) && readable.includes(key)) {
      if (prev.mode === 'single' && prev.selectedSystemKey === key) return true;
      setState({
        ...prev,
        mode: 'single',
        selectedSystemKey: key,
        selectedSystemKeys: [key],
        generation: prev.generation + 1,
        requireExplicitSelection: false,
      });
      return true;
    }
    return false;
  }, [selectAll]);

  /**
   * 显式选择明确系统子集（subset 模式，B04）。
   * - 拒绝空集合与包含未授权系统的集合；
   * - 即使所选恰好等于当前全量系统，也保持 subset（新增系统 C 时不会自动扩大）。
   */
  const selectSubset = useCallback((keys) => {
    const sorted = normalizeUniqueSorted(keys);
    if (sorted.length === 0) return false;
    const readable = keysRef.current;
    if (!Array.isArray(readable) || !sorted.every((k) => readable.includes(k))) {
      return false;
    }
    const prev = stateRef.current;
    if (prev.mode === 'subset' && sameKeyList(prev.selectedSystemKeys, sorted)) {
      return true;
    }
    setState({
      ...prev,
      mode: 'subset',
      selectedSystemKey: null,
      selectedSystemKeys: sorted,
      generation: prev.generation + 1,
      requireExplicitSelection: false,
    });
    return true;
  }, []);

  const saveScopeForReload = useCallback((range) => {
    const current = stateRef.current;
    const { mode, selectedSystemKey, selectedSystemKeys } = current;
    const currentUser = userRef.current;
    const subject = currentUser?.id ?? currentUser?.username;
    const keepRange = subject != null && isQueryableScope(current) && validReloadRange(range);
    const preserveSelection = mode === 'single' || mode === 'subset' || mode === 'selection-required';
    if (!keepRange && !preserveSelection && !reloadScopeHint()) return true;
    try {
      const historyState = { ...window.history.state };
      if (keepRange || preserveSelection) {
        historyState[RELOAD_SCOPE_KEY] = {
          subject,
          systemKey: selectedSystemKey,
          ...(mode === 'subset' ? { mode: 'subset', systemKeys: selectedSystemKeys } : {}),
          ...(keepRange ? { mode, range } : {}),
        };
      } else {
        delete historyState[RELOAD_SCOPE_KEY];
      }
      window.history.replaceState(historyState, '');
      return true;
    } catch {
      return false;
    }
  }, []);

  const refreshScope = useCallback(async () => {
    const currentAuth = authRef.current;
    if (typeof currentAuth?.refreshMe === 'function') {
      if (!refreshInFlight.current) {
        refreshInFlight.current = Promise.resolve(currentAuth.refreshMe()).then((nextUser) => {
          if (!nextUser) return snapshotRef.current;
          const next = advanceScope(snapshotRef.current, nextUser);
          snapshotRef.current = next;
          stateRef.current = next;
          setState(next);
          return next;
        }).finally(() => {
          refreshInFlight.current = null;
        });
      }
      return refreshInFlight.current;
    }
    const next = advanceScope(snapshotRef.current, userRef.current);
    snapshotRef.current = next;
    stateRef.current = next;
    setState(next);
    return next;
  }, []);

  useEffect(() => {
    if (!user || typeof window === 'undefined') return undefined;
    const refresh = () => { void refreshScope().catch(() => {}); };
    window.addEventListener('focus', refresh);
    window.addEventListener(SYSTEM_SCOPE_FORBIDDEN, refresh);
    window.addEventListener(SYSTEM_SCOPE_UPDATED, refresh);
    let channel = null;
    if (typeof BroadcastChannel !== 'undefined') {
      try {
        channel = new BroadcastChannel(SYSTEM_SCOPE_CHANNEL);
        channel.onmessage = refresh;
      } catch {
        channel = null;
      }
    }
    return () => {
      window.removeEventListener('focus', refresh);
      window.removeEventListener(SYSTEM_SCOPE_FORBIDDEN, refresh);
      window.removeEventListener(SYSTEM_SCOPE_UPDATED, refresh);
      try {
        channel?.close();
      } catch {
        // ignore close errors
      }
    };
  }, [user, refreshScope]);

  const [directory, setDirectory] = useState(null);
  const canReadDirectory = auth?.status === 'authenticated'
    && auth.permissions?.includes('OBS_SETTINGS_READ');
  useEffect(() => {
    if (!canReadDirectory || !user) return undefined;
    const controller = new AbortController();
    fetchAuthorizedSystems(controller.signal).then((rows) => {
      if (!controller.signal.aborted && Array.isArray(rows)) setDirectory({ user, rows });
    }).catch(() => { /* Keep the authenticated snapshot on transient failures. */ });
    return () => controller.abort();
  }, [canReadDirectory, user]);
  const systems = canReadDirectory && directory?.user === user ? directory.rows : null;

  const subject = user?.id ?? user?.username;
  const reloadTimeRange = subject != null && subject === reloadHint?.subject
    && validReloadRange(reloadHint.range)
    && effectiveState.mode === reloadHint.mode && isQueryableScope(effectiveState)
    ? reloadHint.range : undefined;

  const resolveScopeForPermission = useCallback((permissionCodeOrList) => (
    resolveOperationScope(userRef.current, permissionCodeOrList)
  ), []);

  const value = useMemo(() => {
    const readableSystemKeys = Array.isArray(user?.readableSystemKeys) ? user.readableSystemKeys : [];
    const rollupSystemKeys = Array.isArray(user?.rollupSystemKeys) ? user.rollupSystemKeys : null;
    const expectedSystems = effectiveState.mode === 'all'
      ? (rollupSystemKeys ?? readableSystemKeys)
      : effectiveState.mode === 'single' && effectiveState.selectedSystemKey
        ? [effectiveState.selectedSystemKey]
        : effectiveState.mode === 'subset'
          ? effectiveState.selectedSystemKeys
          : [];
    return {
      mode: effectiveState.mode,
      scopeKind: scopeKindForMode(effectiveState.mode),
      selectedSystemKey: effectiveState.selectedSystemKey,
      selectedSystemKeys: effectiveState.selectedSystemKeys,
      expectedSystems,
      readableSystemKeys,
      rollupSystemKeys,
      effectiveSystemsByPermission: user?.effectiveSystemsByPermission,
      rollupSystemsByPermission: user?.rollupSystemsByPermission,
      systemScopeRevision: user?.systemScopeRevision,
      accessRevision: user?.accessRevision,
      rollupRevision: user?.rollupRevision,
      emptyPlatform: user?.roles?.includes('SUPER_ADMIN') && user?.readableSystemKeys?.length === 0
        && systems?.length === 0,
      systemDisplays: {
        ...user?.systemDisplays,
        ...Object.fromEntries((systems || [])
          .filter((row) => row?.displayName && user?.readableSystemKeys?.includes(row.systemKey))
          .map((row) => [row.systemKey, row.displayName])),
      },
      generation: effectiveState.generation,
      selectAll,
      resetToAll: selectAll,
      selectSystem,
      selectSubset,
      resolveScopeForPermission,
      refreshScope,
      saveScopeForReload,
      reloadTimeRange,
      snapshotRef,
      isLegacy: false,
    };
  }, [
    effectiveState,
    user,
    systems,
    selectAll,
    selectSystem,
    selectSubset,
    resolveScopeForPermission,
    refreshScope,
    saveScopeForReload,
    reloadTimeRange,
    snapshotRef,
  ]);

  return <SystemScopeContext.Provider value={value}>{children}</SystemScopeContext.Provider>;
}

const ISOLATED_TEST_MODE = import.meta.env?.MODE === 'test';

const LEGACY_SCOPE = {
  mode: 'all',
  scopeKind: 'AUTHORIZED_SET',
  selectedSystemKey: null,
  selectedSystemKeys: [],
  expectedSystems: [],
  readableSystemKeys: [],
  rollupSystemKeys: null,
  generation: 0,
  isLegacy: true,
  selectAll: () => false,
  resetToAll: () => false,
  selectSystem: () => false,
  selectSubset: () => false,
  resolveScopeForPermission: () => ({ visibleKeys: [], rollupKeys: [], operationScoped: false }),
  refreshScope: async () => null,
};

const DENY_ALL_SCOPE = {
  mode: 'none',
  scopeKind: 'NONE',
  selectedSystemKey: null,
  selectedSystemKeys: [],
  expectedSystems: [],
  readableSystemKeys: [],
  rollupSystemKeys: null,
  generation: 0,
  isLegacy: false,
  selectAll: () => false,
  resetToAll: () => false,
  selectSystem: () => false,
  selectSubset: () => false,
  resolveScopeForPermission: () => ({ visibleKeys: [], rollupKeys: [], operationScoped: false }),
  refreshScope: async () => null,
};

/** 抽成纯函数是为了让"生产缺 Provider 时到底放行什么"能被测试钉住。 */
export function scopeFallback(mode) {
  return mode === 'test' ? LEGACY_SCOPE : DENY_ALL_SCOPE;
}

export function useSystemScope() {
  return React.useContext(SystemScopeContext)
    || scopeFallback(ISOLATED_TEST_MODE ? 'test' : 'production');
}

export default SystemScopeContext;
