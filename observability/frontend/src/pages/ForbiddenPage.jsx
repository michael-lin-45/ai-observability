import React from 'react';
import { useNavigate } from 'react-router-dom';
import { useAuth } from '../security/AuthContext';
import { ROUTE_MANIFEST } from '../security/routeManifest';
import { getFirstAccessibleRoute } from '../security/permissionModel';
import AuthShell from './AuthShell';

export default function ForbiddenPage() {
  const navigate = useNavigate();
  const auth = useAuth();
  const target = getFirstAccessibleRoute(ROUTE_MANIFEST, {
    permissions: auth.permissions,
    featureFlags: auth.featureFlags,
  }).path;

  return (
    <AuthShell>
      <section className="obs-auth__card" role="alert" aria-labelledby="forbidden-title">
        <p className="obs-auth__code">HTTP 403</p>
        {' '}
        <h1 className="obs-auth__title" id="forbidden-title">无权访问该页面</h1>
        <p className="obs-auth__lede">
          当前账号
          {auth.user?.displayName ? `「${auth.user.displayName}」` : ''}
          没有这个页面所需的权限。菜单里没有它，是因为权限由后端判定；直接输入地址同样会被后端拒绝。
        </p>
        <p className="obs-auth__hint">
          如果确实需要访问，请联系超级管理员，在「角色权限」里为你的角色授予对应权限；变更后需要重新登录。
        </p>
        <div className="obs-auth__actions">
          <button type="button" onClick={() => navigate(target, { replace: true })}>
            返回可访问页面
          </button>
          <button
            type="button"
            className="obs-auth__actions--primary"
            onClick={() => navigate('/login', { replace: true })}
          >
            换个账号登录
          </button>
        </div>
      </section>
    </AuthShell>
  );
}
