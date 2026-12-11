import React, { createContext, useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { useLocation, useNavigate } from 'react-router-dom';
import * as securityApi from '../api/security';
import { setObsDisplayOptions } from '../hooks/useObsDisplayOption';
import { setAuthSessionInvalidator, resetAuthInvalidation } from '../api/client';
import { hasPermissions, currentBasename, sanitizeReturnTarget } from './permissionModel';
import {
  AI_INSIGHTS_CHANGED,
  OBS_REDACT_CHANGED,
  setObsAiInsightsEnabled,
  setObsRedactUserData,
} from '../lib/obsSettings';

export const AuthContext = createContext(null);

const LEGACY_AUTH = {
  status: 'authenticated',
  user: null,
  // Isolated pre-auth component tests render the shell without a provider.
  // Mark that compatibility path explicitly so it does not accidentally look
  // like a real zero-permission user.
  permissions: null,
  isLegacy: true,
  featureFlags: { aiInsights: true, redactUserData: false },
  hasPermission: () => true,
  login: async () => undefined,
  logout: async () => undefined,
  changePassword: async () => undefined,
  invalidate: () => undefined,
};

function isUnauthorized(error) {
  return error?.response?.status === 401 || error?.status === 401;
}

function normalizeUser(user) {
  if (!user) return null;
  const flags = user.featureFlags || {};
  return {
    ...user,
    // `/auth/me` is authoritative for every render-time flag. Missing flags fail closed instead
    // of inheriting the old optimistic settings default, and they are never re-read from the
    // full settings API (which VIEWER cannot call).
    featureFlags: {
      aiInsights: flags.aiInsights === true,
      redactUserData: flags.redactUserData === true,
      demoMetricWindow7d: flags.demoMetricWindow7d === true,
    },
    // L8（§N.10.1）：/auth/me 的授权范围投影。畸形数据 fail closed 为 undefined
    // （SystemScopeContext 按"系统范围尚未就绪"停业务查询），绝不伪装成有效范围。
    readableSystemKeys: Array.isArray(user.readableSystemKeys)
      ? user.readableSystemKeys
        .filter((key) => typeof key === 'string' && key.trim() !== '')
        .map((key) => key.trim())
      : undefined,
    rollupSystemKeys: Array.isArray(user.rollupSystemKeys)
      ? user.rollupSystemKeys
        .filter((key) => typeof key === 'string' && key.trim() !== '')
        .map((key) => key.trim())
      : undefined,
    systemScopeRevision: typeof user.systemScopeRevision === 'string' && user.systemScopeRevision
      ? user.systemScopeRevision
      : undefined,
  };
}

export function AuthProvider({ children }) {
  const navigate = useNavigate();
  const location = useLocation();
  const [state, setState] = useState({ status: 'loading', user: null });
  const initPromise = useRef(null);
  const invalidated = useRef(false);
  const authGeneration = useRef(0);
  const requestGeneration = useRef(0);
  const stateRef = useRef(state);
  const internalFlagUpdate = useRef(false);
  stateRef.current = state;

  const setAuthoritativeFlags = useCallback((flags) => {
    // The obsSettings mirror dispatches synchronously. Mark writes that originate from an
    // authoritative auth response so the listeners below do not turn their own mirror write
    // into an endless /auth/me refresh loop.
    internalFlagUpdate.current = true;
    try {
      setObsDisplayOptions(flags);
      setObsAiInsightsEnabled(flags?.aiInsights === true);
      setObsRedactUserData(flags?.redactUserData === true);
    } finally {
      internalFlagUpdate.current = false;
    }
  }, []);

  const clearAuthoritativeFlags = useCallback(() => setAuthoritativeFlags(null),
    [setAuthoritativeFlags]);

  const adoptUser = useCallback((user) => {
    const normalized = normalizeUser(user);
    setAuthoritativeFlags(user?.featureFlags);
    setState({
      status: normalized?.mustChangePassword ? 'mustChangePassword' : 'authenticated',
      user: normalized,
    });
    return normalized;
  }, [setAuthoritativeFlags]);

  const invalidate = useCallback(() => {
    if (invalidated.current) return;
    invalidated.current = true;
    authGeneration.current += 1;
    requestGeneration.current += 1;
    setObsDisplayOptions(null);
    setState({ status: 'anonymous', user: null });
    if (location.pathname !== '/login') {
      // T5-D（§N.10.1 规则6）：返回地址保全白名单身份 query，不能只取 pathname 丢身份
      const returnTo = sanitizeReturnTarget(
        `${location.pathname}${location.search}`,
        currentBasename(),
        '/dashboard',
      );
      navigate(`/login?returnTo=${encodeURIComponent(returnTo)}`, { replace: true });
    }
  }, [location.pathname, location.search, navigate]);

  const refreshAuthenticatedUser = useCallback(async () => {
    // The event only invalidates the mirror. Never copy its module-level
    // value into auth state; re-read the authoritative /auth/me DTO instead.
    const generation = authGeneration.current;
    const request = ++requestGeneration.current;
    try {
      const user = await securityApi.me();
      if (
        generation !== authGeneration.current
        || request !== requestGeneration.current
        || invalidated.current
      ) return null;
      return adoptUser(user);
    } catch (error) {
      if (
        generation === authGeneration.current
        && request === requestGeneration.current
        && !invalidated.current
        && isUnauthorized(error)
      ) {
        invalidate();
      }
      return null;
    }
  }, [adoptUser, invalidate]);

  useEffect(() => {
    if (typeof window === 'undefined') return undefined;
    // SettingsPage may change either flag after an authorized update. Both module events are only
    // refresh hints; /auth/me remains the single authoritative source for render-time flags.
    const syncAuthoritativeFlags = () => {
      if (internalFlagUpdate.current || !stateRef.current.user || invalidated.current) return;
      void refreshAuthenticatedUser();
    };
    window.addEventListener(AI_INSIGHTS_CHANGED, syncAuthoritativeFlags);
    window.addEventListener(OBS_REDACT_CHANGED, syncAuthoritativeFlags);
    return () => {
      window.removeEventListener(AI_INSIGHTS_CHANGED, syncAuthoritativeFlags);
      window.removeEventListener(OBS_REDACT_CHANGED, syncAuthoritativeFlags);
    };
  }, [refreshAuthenticatedUser]);

  useEffect(() => {
    setAuthSessionInvalidator(invalidate);
    return () => setAuthSessionInvalidator(null);
  }, [invalidate]);

  useEffect(() => {
    // React 18 StrictMode mounts effects twice in development. Reuse the
    // single request but attach the current lifecycle so the second mount is
    // still able to settle state after the first cleanup.
    if (!initPromise.current) {
      initPromise.current = {
        generation: authGeneration.current,
        request: ++requestGeneration.current,
        promise: securityApi.me(),
      };
    }
    const initialization = initPromise.current;
    let active = true;
    initialization.promise
      .then((user) => {
        if (
          !active
          || initialization.generation !== authGeneration.current
          || initialization.request !== requestGeneration.current
          || invalidated.current
        ) return;
        invalidated.current = false;
        adoptUser(user);
      })
      .catch(() => {
        if (
          !active
          || initialization.generation !== authGeneration.current
          || initialization.request !== requestGeneration.current
          || invalidated.current
        ) return;
        clearAuthoritativeFlags();
        setState({ status: 'anonymous', user: null });
      });
    return () => { active = false; };
  }, [adoptUser, clearAuthoritativeFlags]);

  const login = useCallback(async (username, password) => {
    const generation = ++authGeneration.current;
    invalidated.current = false;
    requestGeneration.current += 1;
    await securityApi.login(username, password);
    if (generation !== authGeneration.current || invalidated.current) return null;
    const request = ++requestGeneration.current;
    const user = await securityApi.me();
    if (generation !== authGeneration.current || request !== requestGeneration.current || invalidated.current) {
      return null;
    }
    resetAuthInvalidation();
    return adoptUser(user);
  }, [adoptUser]);

  const logout = useCallback(async () => {
    const generation = ++authGeneration.current;
    invalidated.current = true;
    requestGeneration.current += 1;
    try {
      await securityApi.logout();
    } finally {
      if (generation !== authGeneration.current) return;
      clearAuthoritativeFlags();
      setState({ status: 'anonymous', user: null });
      resetAuthInvalidation();
      navigate('/login', { replace: true });
    }
  }, [navigate, clearAuthoritativeFlags]);

  const changePassword = useCallback(async (oldPassword, newPassword) => {
    const generation = ++authGeneration.current;
    requestGeneration.current += 1;
    const result = await securityApi.changePassword(oldPassword, newPassword);
    // The backend invalidates every session, including the current one.
    if (generation !== authGeneration.current) return result;
    invalidated.current = true;
    clearAuthoritativeFlags();
    setState({ status: 'anonymous', user: null });
    resetAuthInvalidation();
    navigate('/login', { replace: true });
    return result;
  }, [navigate, clearAuthoritativeFlags]);

  const value = useMemo(() => ({
    ...state,
    permissions: state.user?.permissions || [],
    featureFlags: state.user?.featureFlags || { aiInsights: false, redactUserData: false },
    isLegacy: false,
    hasPermission: (permission) => hasPermissions(state.user, permission),
    login,
    logout,
    changePassword,
    invalidate,
    refreshMe: refreshAuthenticatedUser,
  }), [state, login, logout, changePassword, invalidate, refreshAuthenticatedUser]);

  if (state.status === 'loading') {
    return <div role="status" data-testid="auth-initializing" style={{ minHeight: '100vh', display: 'grid', placeItems: 'center' }}>正在验证登录状态…</div>;
  }

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

/**
 * 生产入口若真的漏挂了 AuthProvider，"没有主体"绝不能等于"什么都能干"。
 * LEGACY_AUTH 只保留给隔离组件测试（Vitest 的 MODE=test）：那些测试渲染 AppLayout/Sidebar
 * 时不挂 Provider，历史上就默认全放行，AUTH-D-057 修了谓词却没修这个入口默认值。
 */
const DENY_ALL_AUTH = {
  status: 'unauthenticated',
  user: null,
  permissions: [],
  isLegacy: false,
  featureFlags: {},
  hasPermission: () => false,
  login: async () => undefined,
  logout: async () => undefined,
  changePassword: async () => undefined,
  invalidate: () => undefined,
};

const ISOLATED_TEST_MODE = import.meta.env?.MODE === 'test';

/** 抽成纯函数是为了让"生产缺 Provider 时到底放行谁"这件事能被测试钉住。 */
export function authFallback(mode) {
  return mode === 'test' ? LEGACY_AUTH : DENY_ALL_AUTH;
}

export function useAuth() {
  return React.useContext(AuthContext) || authFallback(ISOLATED_TEST_MODE ? 'test' : 'production');
}

export function useOptionalAuth() {
  return React.useContext(AuthContext);
}

export default AuthContext;
