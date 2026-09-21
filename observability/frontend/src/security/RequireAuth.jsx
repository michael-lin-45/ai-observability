import React from 'react';
import { Navigate, useLocation } from 'react-router-dom';
import { useAuth } from './AuthContext';
import { currentBasename, sanitizeReturnPath } from './permissionModel';

export default function RequireAuth({ children, allowMustChange = false }) {
  const auth = useAuth();
  const location = useLocation();

  if (auth.status === 'loading') {
    return <div role="status" data-testid="auth-route-loading">正在验证登录状态…</div>;
  }
  if (auth.status === 'anonymous') {
    const returnTo = sanitizeReturnPath(location.pathname, currentBasename(), '/dashboard');
    return <Navigate to={`/login?returnTo=${encodeURIComponent(returnTo)}`} replace />;
  }
  if (auth.status === 'mustChangePassword' && !allowMustChange && location.pathname !== '/change-password') {
    return <Navigate to="/change-password" replace />;
  }
  return children;
}
