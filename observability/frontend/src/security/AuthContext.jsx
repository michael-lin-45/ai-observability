import React, { createContext, useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { useLocation, useNavigate } from 'react-router-dom';
import * as securityApi from '../api/security';
import { setAuthSessionInvalidator, resetAuthInvalidation } from '../api/client';
import { hasPermissions, currentBasename, sanitizeReturnPath } from './permissionModel';
import { AI_INSIGHTS_CHANGED, setObsAiInsightsEnabled } from '../lib/obsSettings';

export const AuthContext = createContext(null);

const LEGACY_AUTH = {
  status: 'authenticated',
  user: null,
  // Isolated pre-auth component tests render the shell without a provider.
  // Mark that compatibility path explicitly so it does not accidentally look
  // like a real zero-permission user.
  permissions: null,
  isLegacy: true,
  featureFlags: { aiInsights: true },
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
  return {
    ...user,
    // `/auth/me` is authoritative. Missing flags fail closed instead of
    // inheriting the old optimistic settings default.
    featureFlags: {
      aiInsights: user.featureFlags?.aiInsights === true,
    },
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
  const internalAiInsightsUpdate = useRef(false);
  stateRef.current = state;

  const setAuthoritativeAiInsights = useCallback((value) => {
    // setObsAiInsightsEnabled dispatches synchronously. Mark updates made
    // from an authoritative auth response so the listener below does not
    // turn its own mirror write into an endless /auth/me refresh loop.
    internalAiInsightsUpdate.current = true;
    try {
      setObsAiInsightsEnabled(value);
    } finally {
      internalAiInsightsUpdate.current = false;
    }
  }, []);

  const adoptUser = useCallback((user) => {
    const normalized = normalizeUser(user);
    setAuthoritativeAiInsights(normalized?.featureFlags?.aiInsights === true);
    setState({
      status: normalized?.mustChangePassword ? 'mustChangePassword' : 'authenticated',
      user: normalized,
    });
    return normalized;
  }, [setAuthoritativeAiInsights]);

  const invalidate = useCallback(() => {
    if (invalidated.current) return;
    invalidated.current = true;
    authGeneration.current += 1;
    requestGeneration.current += 1;
    setState({ status: 'anonymous', user: null });
    if (location.pathname !== '/login') {
      const returnTo = sanitizeReturnPath(location.pathname, currentBasename(), '/dashboard');
      navigate(`/login?returnTo=${encodeURIComponent(returnTo)}`, { replace: true });
    }
  }, [location.pathname, navigate]);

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
    // SettingsPage may change the flag after an authorized update. The
    // module event is only a refresh hint; /auth/me remains authoritative.
    const syncAiInsights = () => {
      if (internalAiInsightsUpdate.current || !stateRef.current.user || invalidated.current) return;
      void refreshAuthenticatedUser();
    };
    window.addEventListener(AI_INSIGHTS_CHANGED, syncAiInsights);
    return () => window.removeEventListener(AI_INSIGHTS_CHANGED, syncAiInsights);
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
        setAuthoritativeAiInsights(false);
        setState({ status: 'anonymous', user: null });
      });
    return () => { active = false; };
  }, [adoptUser, setAuthoritativeAiInsights]);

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
      setAuthoritativeAiInsights(false);
      setState({ status: 'anonymous', user: null });
      resetAuthInvalidation();
      navigate('/login', { replace: true });
    }
  }, [navigate, setAuthoritativeAiInsights]);

  const changePassword = useCallback(async (oldPassword, newPassword) => {
    const generation = ++authGeneration.current;
    requestGeneration.current += 1;
    const result = await securityApi.changePassword(oldPassword, newPassword);
    // The backend invalidates every session, including the current one.
    if (generation !== authGeneration.current) return result;
    invalidated.current = true;
    setAuthoritativeAiInsights(false);
    setState({ status: 'anonymous', user: null });
    resetAuthInvalidation();
    navigate('/login', { replace: true });
    return result;
  }, [navigate, setAuthoritativeAiInsights]);

  const value = useMemo(() => ({
    ...state,
    permissions: state.user?.permissions || [],
    featureFlags: state.user?.featureFlags || { aiInsights: false },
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

export function useAuth() {
  // Existing isolated component tests predate authentication and render
  // AppLayout without a provider. The running entry point always supplies one.
  return React.useContext(AuthContext) || LEGACY_AUTH;
}

export function useOptionalAuth() {
  return React.useContext(AuthContext);
}

export default AuthContext;
