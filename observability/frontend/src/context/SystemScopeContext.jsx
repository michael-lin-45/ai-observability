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

/**
 * L8 共享系统范围（§N.10.1 单元2）。
 *
 * 数据来源：/auth/me 的 readableSystemKeys + systemScopeRevision（经 AuthContext
 * normalizeUser 归一）。本 Context 只做"授权范围 → 共享选择状态"的状态机：
 *   mode ∈ loading | all | single | none | selection-required
 *   - loading            me 成功但缺/畸形范围字段 →「系统范围尚未就绪」，停业务查询
 *   - all                授权全集（不是全库），请求省略 systemKey
 *   - single             显式选中一个可见系统
 *   - none               零授权 →「尚未获系统授权」，不发假全集请求
 *   - selection-required 选中系统不再可见 → 提示重新选择，不自动扩大为全集
 *
 * generation 单调递增：切账户、范围 revision 变化、切系统、退出/401 都使旧
 * generation 失效；内容相同的重复 me 刷新不递增（查询不被无效失效）。
 */
export const ALL_AUTHORIZED = 'ALL_AUTHORIZED';

export const SystemScopeContext = createContext(null);
const RELOAD_SCOPE_KEY = 'obsScopeForReload';

const EMPTY_SCOPE = {
  identity: null,
  mode: 'loading',
  selectedSystemKey: null,
  generation: 0,
};

/** 范围身份：主体 + revision + 授权 key 集合（及启用汇总子集），内容相同即视为同一代。 */
function scopeIdentity(user) {
  if (!user) return 'unauthenticated';
  const keys = Array.isArray(user.readableSystemKeys) ? user.readableSystemKeys : null;
  const subject = user.id ?? user.username ?? '';
  if (!keys) return `unscoped|${subject}`;
  const rollupPart = Array.isArray(user.rollupSystemKeys)
    ? `|rollup:${user.rollupSystemKeys.join('\u0000')}`
    : '';
  return `${subject}|${user.systemScopeRevision ?? ''}|${keys.join('\u0000')}${rollupPart}`;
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
  const selectedSystemKey = sameSubject && typeof hint.systemKey === 'string' ? hint.systemKey : null;
  return advanceScope({ ...EMPTY_SCOPE, selectedSystemKey, requireExplicitSelection: true }, user);
}

/**
 * 纯函数：由 me 主体推导下一代范围状态（便于独立钉住状态规则）。
 * identity 未变化时原样返回（generation 不递增）。
 */
export function isQueryableScope(snap) {
  return snap?.mode === 'all'
    || (snap?.mode === 'single' && typeof snap.selectedSystemKey === 'string' && snap.selectedSystemKey !== '');
}

export function advanceScope(prev, user) {
  const identity = scopeIdentity(user);
  if (prev.identity === identity) return prev;

  const keys = Array.isArray(user?.readableSystemKeys) ? user.readableSystemKeys : null;
  const rollupKeys = Array.isArray(user?.rollupSystemKeys) ? user.rollupSystemKeys : null;
  const next = { ...prev, identity, generation: prev.generation + 1 };
  if (!user || !keys) {
    // 未登录或 me 未携带范围字段：fail closed，绝不沿用旧账户范围。
    return {
      ...next,
      mode: user ? 'loading' : 'none',
      selectedSystemKey: null,
      requireExplicitSelection: Boolean(user && prev.requireExplicitSelection),
    };
  }
  if (keys.length === 0 || (rollupKeys && rollupKeys.length === 0)) {
    return { ...next, mode: 'none', selectedSystemKey: null };
  }
  if (prev.selectedSystemKey && !keys.includes(prev.selectedSystemKey)) {
    // 选中系统不再可见：保留 stale key 供展示，但业务查询按 selection-required 拒绝。
    return { ...next, mode: 'selection-required' };
  }
  if (prev.selectedSystemKey && rollupKeys && !rollupKeys.includes(prev.selectedSystemKey)) {
    // 账号仍有授权，但该系统在设置中被移出计入汇总：回到全部授权系统汇总视图。
    return { ...next, mode: 'all', selectedSystemKey: null, requireExplicitSelection: false };
  }
  if (prev.selectedSystemKey) {
    return { ...next, mode: 'single', requireExplicitSelection: false };
  }
  if (prev.requireExplicitSelection) {
    return { ...next, mode: 'selection-required' };
  }
  return { ...next, mode: 'all', selectedSystemKey: null };
}

export function SystemScopeProvider({ children }) {
  const auth = useOptionalAuth();
  const user = auth?.user ?? null;
  // Callback identity must survive a content-identical me refresh, but the
  // callback must still consume the current account/auth implementation.
  const authRef = useRef(auth);
  const userRef = useRef(user);
  authRef.current = auth;
  userRef.current = user;

  const [reloadHint, setReloadHint] = useState(reloadScopeHint);
  const [state, setState] = useState(() => initialScope(user, reloadHint));
  // Do not render old scope for one commit while waiting for a passive effect to consume new me.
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
  // 业务查询在 React 重渲染之前就会读到这次刷新的结论，避免撤销后的校验重试再打一次列表。
  const snapshotRef = useRef(effectiveState);
  if (effectiveState.generation >= snapshotRef.current.generation) {
    snapshotRef.current = effectiveState;
  }
  const refreshInFlight = useRef(null);
  const keysRef = useRef(user?.readableSystemKeys);
  keysRef.current = user?.readableSystemKeys;
  const rollupRef = useRef(user?.rollupSystemKeys);
  rollupRef.current = user?.rollupSystemKeys;

  /**
   * 仅接受 ALL_AUTHORIZED 或当前可选 key；all 请求省略 systemKey，single 显式传 key。
   * 真实切换递增 generation（旧查询失效）；重复选择幂等不递增。
   */
  const selectSystem = useCallback((key) => {
    const prev = stateRef.current;
    const visible = Array.isArray(rollupRef.current) ? rollupRef.current : keysRef.current;
    if (key === ALL_AUTHORIZED) {
      if (prev.mode !== 'all' && Array.isArray(visible) && visible.length > 0) {
        setState({
          ...prev, mode: 'all', selectedSystemKey: null, generation: prev.generation + 1,
          requireExplicitSelection: false,
        });
        return true;
      }
      return prev.mode === 'all';
    }
    if (typeof key === 'string' && Array.isArray(visible) && visible.includes(key)) {
      if (prev.mode === 'single' && prev.selectedSystemKey === key) return true;
      setState({
        ...prev, mode: 'single', selectedSystemKey: key, generation: prev.generation + 1,
        requireExplicitSelection: false,
      });
      return true;
    }
    return false;
  }, []);

  // Store the range and selection on the same history entry for one explicit reload.
  const saveScopeForReload = useCallback((range) => {
    const current = stateRef.current;
    const { mode, selectedSystemKey } = current;
    const currentUser = userRef.current;
    const subject = currentUser?.id ?? currentUser?.username;
    const keepRange = subject != null && isQueryableScope(current) && validReloadRange(range);
    const preserveSelection = mode === 'single' || mode === 'selection-required';
    if (!keepRange && !preserveSelection && !reloadScopeHint()) return true;
    try {
      const historyState = { ...window.history.state };
      if (keepRange || preserveSelection) {
        historyState[RELOAD_SCOPE_KEY] = {
          subject, systemKey: selectedSystemKey,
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

  /** 授权撤销/窗口聚焦时对账：拉新 me，由 effect 重新推导范围与 generation。 */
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
    // 隔离组件测试的 legacy 主体没有 refreshMe：直接按当前主体重算一次。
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

  // An empty authorization set alone never proves that the installation is empty.
  const [directory, setDirectory] = useState(null);
  const canReadDirectory = auth?.status === 'authenticated'
    && auth.permissions?.includes('OBS_SETTINGS_READ');
  useEffect(() => {
    if (!canReadDirectory || !user) return undefined;
    const controller = new AbortController();
    fetchAuthorizedSystems(controller.signal).then(rows => {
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

  const value = useMemo(() => ({
    mode: effectiveState.mode,
    selectedSystemKey: effectiveState.selectedSystemKey,
    readableSystemKeys: Array.isArray(user?.readableSystemKeys) ? user.readableSystemKeys : [],
    rollupSystemKeys: Array.isArray(user?.rollupSystemKeys) ? user.rollupSystemKeys : null,
    emptyPlatform: user?.roles?.includes('SUPER_ADMIN') && user?.readableSystemKeys?.length === 0
      && systems?.length === 0,
    systemDisplays: {
      ...user?.systemDisplays,
      ...Object.fromEntries((systems || []).filter(row => row?.displayName && user?.readableSystemKeys?.includes(row.systemKey))
        .map(row => [row.systemKey, row.displayName])),
    },
    generation: effectiveState.generation,
    selectSystem,
    refreshScope,
    saveScopeForReload,
    reloadTimeRange,
    snapshotRef,
    isLegacy: false,
  }), [effectiveState, user, systems, selectSystem, refreshScope, saveScopeForReload, reloadTimeRange, snapshotRef]);

  return <SystemScopeContext.Provider value={value}>{children}</SystemScopeContext.Provider>;
}

// 隔离组件测试（无 Provider）与生产缺 Provider 的兜底，对齐 AuthContext 的
// LEGACY/DENY 双轨：测试模式保留旧的"all"兼容路径；生产缺 Provider fail closed。
const ISOLATED_TEST_MODE = import.meta.env?.MODE === 'test';

const LEGACY_SCOPE = {
  mode: 'all',
  selectedSystemKey: null,
  readableSystemKeys: [],
  generation: 0,
  isLegacy: true,
  selectSystem: () => false,
  refreshScope: async () => null,
};

const DENY_ALL_SCOPE = {
  mode: 'none',
  selectedSystemKey: null,
  readableSystemKeys: [],
  generation: 0,
  isLegacy: false,
  selectSystem: () => false,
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
