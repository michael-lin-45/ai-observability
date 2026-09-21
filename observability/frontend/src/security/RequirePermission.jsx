import React from 'react';
import { Navigate } from 'react-router-dom';
import RequireAuth from './RequireAuth';
import ForbiddenPage from '../pages/ForbiddenPage';
import { useAuth } from './AuthContext';
import { hasPermissions, isFeatureEnabled } from './permissionModel';

export default function RequirePermission({ children, permission, route, featureFlags }) {
  const auth = useAuth();
  const required = permission || route?.permission;
  const subject = { user: auth.user, permissions: auth.permissions, featureFlags: featureFlags || auth.featureFlags };

  return (
    <RequireAuth>
      {!isFeatureEnabled(route, subject) ? <Navigate to="/dashboard" replace /> : null}
      {isFeatureEnabled(route, subject) && !hasPermissions(subject, required) ? <ForbiddenPage /> : null}
      {isFeatureEnabled(route, subject) && hasPermissions(subject, required) ? children : null}
    </RequireAuth>
  );
}
