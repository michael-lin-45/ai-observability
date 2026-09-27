import React, { useState } from 'react';
import { useLocation, useNavigate } from 'react-router-dom';
import { useAuth } from '../security/AuthContext';
import { ROUTE_MANIFEST } from '../security/routeManifest';
import {
  currentBasename,
  getFirstAccessibleRoute,
  isRouteAccessible,
  sanitizeReturnPath,
} from '../security/permissionModel';

function statusMessage(error) {
  if (error?.response?.status === 429) return '请求过于频繁，请稍后再试';
  return '用户名或密码错误';
}

export default function LoginPage() {
  const auth = useAuth();
  const location = useLocation();
  const navigate = useNavigate();
  const [username, setUsername] = useState('');
  const [password, setPassword] = useState('');
  const [error, setError] = useState('');
  const [submitting, setSubmitting] = useState(false);
  const returnTo = new URLSearchParams(location.search).get('returnTo');

  const handleSubmit = async (event) => {
    event.preventDefault();
    setError('');
    setSubmitting(true);
    try {
      const user = await auth.login(username, password);
      const subject = {
        permissions: user?.permissions || auth.permissions || [],
        featureFlags: user?.featureFlags || auth.featureFlags || { aiInsights: false },
      };
      if (user?.mustChangePassword) {
        navigate('/change-password', { replace: true });
        return;
      }
      const safeReturn = sanitizeReturnPath(returnTo, currentBasename(), '');
      const targetRoute = ROUTE_MANIFEST.find((route) => route.path === safeReturn);
      const target = targetRoute && isRouteAccessible(targetRoute, subject)
        ? safeReturn
        : getFirstAccessibleRoute(ROUTE_MANIFEST, subject).path;
      navigate(target, { replace: true });
    } catch (submitError) {
      setError(statusMessage(submitError));
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <main style={{ minHeight: '100vh', display: 'grid', placeItems: 'center', padding: 24, background: '#f0f2f5' }}>
      <section aria-labelledby="login-title" style={{ width: 'min(100%, 420px)', background: '#fff', padding: 32, borderRadius: 12, boxShadow: '0 8px 30px rgba(0,0,0,.08)' }}>
        <h1 id="login-title">可观测管理台登录</h1>
        <p>请输入用户名和密码继续。</p>
        <form onSubmit={handleSubmit} noValidate>
          <label htmlFor="login-username">用户名</label>
          <input id="login-username" aria-label="用户名" autoComplete="username" value={username} onChange={(event) => setUsername(event.target.value)} required />
          <label htmlFor="login-password">密码</label>
          <input id="login-password" aria-label="密码" type="password" autoComplete="current-password" value={password} onChange={(event) => setPassword(event.target.value)} required />
          {error && <div role="alert" style={{ color: '#b42318', marginTop: 12 }}>{error}</div>}
          <button type="submit" disabled={submitting || !username || !password} style={{ marginTop: 16 }}>
            {submitting ? '登录中…' : '登录'}
          </button>
        </form>
      </section>
    </main>
  );
}
