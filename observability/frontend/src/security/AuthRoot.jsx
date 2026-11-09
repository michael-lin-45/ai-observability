import React from 'react';
import { Navigate, useLocation } from 'react-router-dom';
import ConfigProvider from 'antd/es/config-provider';
import AppLayout from '../components/AppLayout';
import { AppProvider } from '../context/AppContext';
import { DisplayConfigProvider } from '../pages/display-config/DisplayConfigContext';
import ChangePasswordPage from '../pages/ChangePasswordPage';
import LoginPage from '../pages/LoginPage';
import antdTheme from '../theme/antdTheme';
import { useI18n } from '../i18n/I18nProvider';
import { useAuth } from './AuthContext';
import {
  currentBasename,
  getFirstAccessibleRoute,
  sanitizeReturnTarget,
} from './permissionModel';
import { ROUTE_MANIFEST } from './routeManifest';

/**
 * The authenticated application boundary. Business providers and the shell
 * are deliberately below AuthProvider's resolved state, so anonymous and
 * must-change sessions cannot fire protected provider effects or flash the
 * navigation chrome.
 */
export function AuthenticatedApplication() {
  const { antdLocale } = useI18n();
  return (
    <ConfigProvider theme={antdTheme} locale={antdLocale}>
      <AppProvider>
        <DisplayConfigProvider>
          <AppLayout />
        </DisplayConfigProvider>
      </AppProvider>
    </ConfigProvider>
  );
}

function firstAccessiblePath(auth) {
  return getFirstAccessibleRoute(ROUTE_MANIFEST, {
    user: auth.user,
    permissions: auth.permissions,
    featureFlags: auth.featureFlags,
    isLegacy: auth.isLegacy,
  }).path;
}

/**
 * Resolved authentication gate for the real browser entry point.
 *
 * Keep this component small and independently renderable: it is the only
 * place that decides whether the business provider stack may be mounted.
 */
export default function AuthRoot() {
  const auth = useAuth();
  const location = useLocation();

  if (auth.status === 'anonymous') {
    if (location.pathname === '/login') {
      return <LoginPage />;
    }
    // T5-D（§N.10.1 规则6）：返回地址保全白名单身份 query，不能只取 pathname 丢身份
    const returnTo = sanitizeReturnTarget(
      `${location.pathname}${location.search}`,
      currentBasename(),
      '/dashboard',
    );
    return <Navigate to={`/login?returnTo=${encodeURIComponent(returnTo)}`} replace />;
  }

  if (auth.status === 'mustChangePassword') {
    if (location.pathname === '/change-password') {
      return <ChangePasswordPage />;
    }
    return <Navigate to="/change-password" replace />;
  }

  if (auth.status === 'authenticated' && location.pathname === '/login') {
    return <Navigate to={firstAccessiblePath(auth)} replace />;
  }

  return <AuthenticatedApplication />;
}
