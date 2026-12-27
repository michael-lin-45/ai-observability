import { useI18n } from '../i18n/I18nProvider';
import { phrase } from '../i18n/phrases';
import React, { useState } from 'react';
import { useLocation, useNavigate } from 'react-router-dom';
import { useAuth } from '../security/AuthContext';
import { ROUTE_MANIFEST } from '../security/routeManifest';
import AuthShell from './AuthShell';
import {
  currentBasename,
  getFirstAccessibleRoute,
  isRouteAccessible,
  sanitizeReturnPath,
} from '../security/permissionModel';

function statusMessage(error) {
  if (error?.response?.status === 429) return '请求过于频繁，请稍后再试';
  if (error?.response?.status === 403) return '登录请求校验失败，请刷新页面后重试';
  // 2026-12-13 主人产品决定：锁定不再与密码错共用文案（后端 401003/ACCOUNT_LOCKED）
  if (error?.response?.data?.code === 401003) return '账号已锁定：失败次数过多，请约 15 分钟后再试或联系管理员解锁';
  // 后端不在/网关错误时不要再冒充"密码错"（12-13 重启窗口实测误导排查）
  if (!error?.response || error?.response?.status >= 500) return '服务暂时不可用，请稍后再试';
  return '用户名或密码错误';
}

export default function LoginPage() {
  useI18n();
  const auth = useAuth();
  const location = useLocation();
  const navigate = useNavigate();
  const [username, setUsername] = useState('');
  const [password, setPassword] = useState('');
  const [showPassword, setShowPassword] = useState(false);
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
      // 口令只留在提交前的组件状态里；成功后立即清空，不等卸载回收。
      setPassword('');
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
    <AuthShell>
      <section className="obs-auth__card" aria-labelledby="login-title">
        <h1 className="obs-auth__title" id="login-title">{phrase("登录管理台")}</h1>
        <p className="obs-auth__lede">{phrase("请使用已分配的企业账号登录。账号无权限的页面不会出现在菜单中，直接访问会被后端拒绝。")}</p>
        <form className="obs-auth__form" onSubmit={handleSubmit} noValidate>
          <div className="obs-auth__field">
            <label htmlFor="login-username">{phrase("用户名")}</label>
            <div className="obs-auth__control">
              <input
                id="login-username"
                aria-label={phrase("用户名")}
                name="username"
                autoComplete="username"
                placeholder={phrase("登录账号")}
                value={username}
                onChange={(event) => setUsername(event.target.value)}
                disabled={submitting}
                required
              />
            </div>
          </div>

          <div className="obs-auth__field">
            <label htmlFor="login-password">{phrase("密码")}</label>
            <div className="obs-auth__control obs-auth__control--with-action">
              <input
                id="login-password"
                aria-label={phrase("密码")}
                name="password"
                type={showPassword ? 'text' : 'password'}
                autoComplete="current-password"
                placeholder={phrase("登录密码")}
                value={password}
                onChange={(event) => setPassword(event.target.value)}
                disabled={submitting}
                aria-describedby={error ? 'login-error' : undefined}
                required
              />
              <button
                type="button"
                className="obs-auth__reveal"
                aria-label={showPassword ? phrase("隐藏密码") : phrase("显示密码")}
                aria-pressed={showPassword}
                onClick={() => setShowPassword((visible) => !visible)}
              >
                <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.9" aria-hidden="true">
                  {showPassword ? (
                    <>
                      <path d="M3 3l18 18" />
                      <path d="M10.6 5.2A9.9 9.9 0 0 1 12 5c5.5 0 9 6 9 6a17 17 0 0 1-2.4 3.2" />
                      <path d="M6.3 7.4A16.6 16.6 0 0 0 3 11s3.5 6 9 6a9.4 9.4 0 0 0 3.6-.7" />
                      <path d="M9.9 10.5a2.4 2.4 0 0 0 3.3 3.3" />
                    </>
                  ) : (
                    <>
                      <path d="M3 11s3.5-6 9-6 9 6 9 6a16.9 16.9 0 0 1-9 6 16.9 16.9 0 0 1-9-6z" />
                      <circle cx="12" cy="11" r="2.6" />
                    </>
                  )}
                </svg>
              </button>
            </div>
          </div>

          {error && (
            <div className="obs-auth__alert" id="login-error" role="alert">{phrase(error)}</div>
          )}

          <button className="obs-auth__submit" type="submit" disabled={submitting || !username || !password}>
            {submitting ? phrase("登录中…") : phrase("登录")}
          </button>
        </form>
        <p className="obs-auth__meta">
          {phrase("首次登录或管理员重置密码后需先修改密码。忘记或锁定时联系超级管理员，在「用户管理」中解锁或重置。")}
        </p>
      </section>
    </AuthShell>
  );
}
