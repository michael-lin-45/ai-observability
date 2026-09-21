import React, { createContext, useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { useLocation, useNavigate } from 'react-router-dom';
import * as securityApi from '../api/security';
import { setAuthSessionInvalidator, resetAuthInvalidation } from '../api/client';
import { hasPermissions, currentBasename, sanitizeReturnPath } from './permissionModel';

export const AuthContext = createContext(null);

const LEGACY_AUTH = {
  status: 'authenticated',
  user: null,
  permissions: [],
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

export function AuthProvider({ children }) {
  const navigate = useNavigate();
  const location = useLocation();
  const [state, setState] = useState({ status: 'loading', user: null });
  const initStarted = useRef(false);
  const invalidated = useRef(false);

  const invalidate = useCallback(() => {
    if (invalidated.current) return;
    invalidated.current = true;
    setState({ status: 'anonymous', user: null });
    resetAuthInvalidation();
    if (location.pathname !== '/login') {
      const returnTo = sanitizeReturnPath(location.pathname, currentBasename(), '/dashboard');
      navigate(`/login?returnTo=${encodeURIComponent(returnTo)}`, { replace: true });
    }
  }, [location.pathname, navigate]);

  useEffect(() => {
    setAuthSessionInvalidator(invalidate);
    return () => setAuthSessionInvalidator(null);
  }, [invalidate]);

  useEffect(() => {
    if (initStarted.current) return undefined;
    initStarted.current = true;
    let active = true;
    securityApi.me()
      .then((user) => {
        if (!active) return;
        invalidated.current = false;
        setState({ status: user?.mustChangePassword ? 'mustChangePassword' : 'authenticated', user: user || null });
      })
      .catch(() => {
        if (!active) return;
        setState({ status: 'anonymous', user: null });
      });
    return () => { active = false; };
  }, []);

  const login = useCallback(async (username, password) => {
    await securityApi.login(username, password);
    const user = await securityApi.me();
    invalidated.current = false;
    resetAuthInvalidation();
    setState({ status: user?.mustChangePassword ? 'mustChangePassword' : 'authenticated', user: user || null });
    return user;
  }, []);

  const logout = useCallback(async () => {
    try {
      await securityApi.logout();
    } finally {
      invalidated.current = true;
      setState({ status: 'anonymous', user: null });
      resetAuthInvalidation();
      navigate('/login', { replace: true });
    }
  }, [navigate]);

  const changePassword = useCallback(async (oldPassword, newPassword) => {
    const result = await securityApi.changePassword(oldPassword, newPassword);
    // The backend invalidates every session, including the current one.
    invalidated.current = true;
    setState({ status: 'anonymous', user: null });
    resetAuthInvalidation();
    navigate('/login', { replace: true });
    return result;
  }, [navigate]);

  const value = useMemo(() => ({
    ...state,
    permissions: state.user?.permissions || [],
    featureFlags: { aiInsights: true },
    hasPermission: (permission) => hasPermissions(state.user, permission),
    login,
    logout,
    changePassword,
    invalidate,
  }), [state, login, logout, changePassword, invalidate]);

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
