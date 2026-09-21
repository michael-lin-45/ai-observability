import React from 'react';
import { useNavigate } from 'react-router-dom';
import { useAuth } from '../security/AuthContext';
import { ROUTE_MANIFEST } from '../security/routeManifest';
import { getFirstAccessibleRoute } from '../security/permissionModel';

export default function ForbiddenPage() {
  const navigate = useNavigate();
  const auth = useAuth();
  const target = getFirstAccessibleRoute(ROUTE_MANIFEST, {
    permissions: auth.permissions,
    featureFlags: auth.featureFlags,
  }).path;

  return (
    <main role="alert" aria-labelledby="forbidden-title" style={{ padding: 32 }}>
      <h1 id="forbidden-title">403 无权访问</h1>
      <p>当前账号没有访问该页面的权限。</p>
      <button type="button" onClick={() => navigate(target, { replace: true })}>返回可访问页面</button>
    </main>
  );
}
