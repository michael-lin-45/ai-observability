import { useI18n } from '../i18n/I18nProvider';
import { phrase } from '../i18n/phrases';
import React, { useState } from 'react';
import { useAuth } from '../security/AuthContext';
import AuthShell from './AuthShell';

export default function ChangePasswordPage() {
  useI18n();
  const auth = useAuth();
  const [oldPassword, setOldPassword] = useState('');
  const [newPassword, setNewPassword] = useState('');
  const [confirmPassword, setConfirmPassword] = useState('');
  const [error, setError] = useState('');
  const [submitting, setSubmitting] = useState(false);

  const submit = async (event) => {
    event.preventDefault();
    setError('');
    if (newPassword !== confirmPassword) {
      setError('两次输入的新密码不一致');
      return;
    }
    setSubmitting(true);
    try {
      await auth.changePassword(oldPassword, newPassword);
      // 改密后所有会话失效（含当前会话），口令不留存。
      setOldPassword('');
      setNewPassword('');
      setConfirmPassword('');
    } catch (changeError) {
      setError(changeError?.response?.status === 429
        ? '请求过于频繁，请稍后再试'
        : '密码修改失败，请检查原密码和新密码规则');
    } finally {
      setSubmitting(false);
    }
  };

  const field = (id, label, value, onChange, autoComplete) => (
    <div className="obs-auth__field">
      <label htmlFor={id}>{phrase(label)}</label>
      <div className="obs-auth__control">
        <input
          id={id}
          aria-label={phrase(label)}
          type="password"
          autoComplete={autoComplete}
          value={value}
          onChange={(event) => onChange(event.target.value)}
          disabled={submitting}
          required
        />
      </div>
    </div>
  );

  return (
    <AuthShell>
      <section className="obs-auth__card" aria-labelledby="change-password-title">
        <h1 className="obs-auth__title" id="change-password-title">{phrase("修改初始密码")}</h1>
        <p className="obs-auth__lede">{phrase("当前账号需要先设置新密码才能进入管理台。改密成功后所有会话会失效，请用新密码重新登录。")}</p>
        <form className="obs-auth__form" onSubmit={submit} noValidate>
          {field('old-password', '当前密码', oldPassword, setOldPassword, 'current-password')}
          {field('new-password', '新密码', newPassword, setNewPassword, 'new-password')}
          {field('confirm-password', '确认新密码', confirmPassword, setConfirmPassword, 'new-password')}
          <p className="obs-auth__hint">{phrase("新密码至少 8 个字符，且不得与用户名相同。")}</p>

          {error && (
            <div className="obs-auth__alert" id="change-password-error" role="alert">{phrase(error)}</div>
          )}

          <button
            className="obs-auth__submit"
            type="submit"
            disabled={submitting || !oldPassword || !newPassword || !confirmPassword}
          >
            {submitting ? phrase("提交中…") : phrase("修改密码")}
          </button>
        </form>
        <p className="obs-auth__meta">
          {phrase("新密码由你本人设定，管理员与你都看不到它；如遗忘请让超级管理员重置。")}
        </p>
      </section>
    </AuthShell>
  );
}
