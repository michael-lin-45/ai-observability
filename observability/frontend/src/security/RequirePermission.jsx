import React from 'react';
import { Navigate } from 'react-router-dom';
import RequireAuth from './RequireAuth';
import ForbiddenPage from '../pages/ForbiddenPage';
import { useAuth } from './AuthContext';
import { getFirstAccessibleRoute, hasPermissions, isFeatureEnabled } from './permissionModel';
import { ROUTE_MANIFEST } from './routeManifest';

export default function RequirePermission({ children, permission, route, featureFlags }) {
  const auth = useAuth();
  const required = permission || route?.permission;
  const subject = {
    user: auth.user,
    permissions: auth.isLegacy ? null : auth.permissions,
    featureFlags: featureFlags || auth.featureFlags,
    isLegacy: auth.isLegacy,
  };
  const enabled = isFeatureEnabled(route, subject);
  const permitted = hasPermissions(subject, required);
  const fallback = getFirstAccessibleRoute(ROUTE_MANIFEST, subject).path;

  return (
    <RequireAuth>
      {!enabled ? <Navigate to={fallback} replace /> : null}
      {enabled && !permitted ? <ForbiddenPage /> : null}
      {enabled && permitted ? children : null}
    </RequireAuth>
  );
}
