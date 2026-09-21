import React, { useState } from 'react';
import { useAuth } from '../security/AuthContext';

export default function ChangePasswordPage() {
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
    } catch (changeError) {
      setError(changeError?.response?.status === 429 ? '请求过于频繁，请稍后再试' : '密码修改失败，请检查原密码和新密码规则');
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <main style={{ minHeight: '100vh', display: 'grid', placeItems: 'center', padding: 24, background: '#f0f2f5' }}>
      <section aria-labelledby="change-password-title" style={{ width: 'min(100%, 480px)', background: '#fff', padding: 32, borderRadius: 12 }}>
        <h1 id="change-password-title">首次登录请修改密码</h1>
        <p>当前账号需要修改密码后才能访问管理台。</p>
        <form onSubmit={submit} noValidate>
          <label htmlFor="old-password">当前密码</label>
          <input id="old-password" aria-label="当前密码" type="password" autoComplete="current-password" value={oldPassword} onChange={(event) => setOldPassword(event.target.value)} required />
          <label htmlFor="new-password">新密码</label>
          <input id="new-password" aria-label="新密码" type="password" autoComplete="new-password" value={newPassword} onChange={(event) => setNewPassword(event.target.value)} required />
          <label htmlFor="confirm-password">确认新密码</label>
          <input id="confirm-password" aria-label="确认新密码" type="password" autoComplete="new-password" value={confirmPassword} onChange={(event) => setConfirmPassword(event.target.value)} required />
          {error && <div role="alert" style={{ color: '#b42318', marginTop: 12 }}>{error}</div>}
          <button type="submit" disabled={submitting || !oldPassword || !newPassword || !confirmPassword} style={{ marginTop: 16 }}>
            {submitting ? '提交中…' : '修改密码'}
          </button>
        </form>
      </section>
    </main>
  );
}
