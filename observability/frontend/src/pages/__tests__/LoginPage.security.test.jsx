import React from 'react';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { expect, test, vi } from 'vitest';
import LoginPage from '../LoginPage';
import ChangePasswordPage from '../ChangePasswordPage';
import { I18nProvider } from '../../i18n/I18nProvider';
import { setActiveLocale } from '../../i18n/locale';
import { AuthContext } from '../../security/AuthContext';

function renderLogin(login = vi.fn().mockRejectedValue({ response: { status: 401 } })) {
  return render(
    <MemoryRouter initialEntries={['/login?returnTo=%2Fobs%2Fdashboard']}>
      <AuthContext.Provider value={{ status: 'anonymous', user: null, login }}>
        <LoginPage />
      </AuthContext.Provider>
    </MemoryRouter>,
  );
}

test('login 401 stays on form with generic error and no web storage credentials', async () => {
  const login = vi.fn().mockRejectedValue({ response: { status: 401 } });
  renderLogin(login);

  fireEvent.change(screen.getByLabelText('用户名'), { target: { value: 'alice' } });
  fireEvent.change(screen.getByLabelText('密码'), { target: { value: 'wrong-password' } });
  fireEvent.click(screen.getByRole('button', { name: '登录' }));

  expect(await screen.findByRole('alert')).toHaveTextContent('用户名或密码错误');
  expect(screen.getByLabelText('密码')).toHaveValue('wrong-password');
  expect(window.localStorage.length).toBe(0);
  expect(window.sessionStorage.length).toBe(0);
});

test('the public language selector localizes a rejected login without altering the submitted credentials', async () => {
  const login = vi.fn().mockRejectedValue({ response: { status: 401 } });
  const previousUrl = window.location.href;
  window.history.replaceState(null, '', '?lang=zh-CN');
  try {
    render(
      <I18nProvider>
        <MemoryRouter initialEntries={['/login']}>
          <AuthContext.Provider value={{ status: 'anonymous', user: null, login }}>
            <LoginPage />
          </AuthContext.Provider>
        </MemoryRouter>
      </I18nProvider>,
    );
    fireEvent.change(screen.getByRole('combobox', { name: '切换语言' }), { target: { value: 'en-US' } });
    expect(screen.getByRole('heading', { name: 'Sign in to the console' })).toBeVisible();
    fireEvent.change(screen.getByLabelText('Username'), { target: { value: 'demo-user' } });
    fireEvent.change(screen.getByLabelText('Password'), { target: { value: 'example-password' } });
    fireEvent.click(screen.getByRole('button', { name: 'Sign in' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('Incorrect username or password');
    expect(login).toHaveBeenCalledWith('demo-user', 'example-password');
  } finally {
    setActiveLocale('zh-CN');
    window.localStorage.removeItem('obs.locale');
    window.history.replaceState(null, '', previousUrl);
  }
});

test.each([
  [{ status: 401, data: { code: 401003 } }, /Account locked after too many failed attempts/],
  [{ status: 503 }, /Service temporarily unavailable/],
])('English sign-in preserves distinct failure reasons for %o', async (response, message) => {
  const login = vi.fn().mockRejectedValue({ response });
  const previousUrl = window.location.href;
  window.history.replaceState(null, '', '?lang=en-US');
  try {
    render(
      <I18nProvider>
        <MemoryRouter>
          <AuthContext.Provider value={{ status: 'anonymous', login }}>
            <LoginPage />
          </AuthContext.Provider>
        </MemoryRouter>
      </I18nProvider>,
    );
    fireEvent.change(screen.getByLabelText('Username'), { target: { value: 'demo-user' } });
    fireEvent.change(screen.getByLabelText('Password'), { target: { value: 'example-password' } });
    fireEvent.click(screen.getByRole('button', { name: 'Sign in' }));
    expect(await screen.findByRole('alert')).toHaveTextContent(message);
  } finally {
    setActiveLocale('zh-CN');
    window.localStorage.removeItem('obs.locale');
    window.history.replaceState(null, '', previousUrl);
  }
});

test('switching language preserves the initial password form and localizes validation', async () => {
  const changePassword = vi.fn();
  const previousUrl = window.location.href;
  window.history.replaceState(null, '', '?lang=zh-CN');
  try {
    render(
      <I18nProvider>
        <AuthContext.Provider value={{ changePassword }}>
          <ChangePasswordPage />
        </AuthContext.Provider>
      </I18nProvider>,
    );
    fireEvent.change(screen.getByLabelText('当前密码'), { target: { value: 'old-example' } });
    fireEvent.change(screen.getByLabelText('新密码'), { target: { value: 'example-input' } });
    fireEvent.change(screen.getByLabelText('确认新密码'), { target: { value: 'different-example' } });
    fireEvent.click(screen.getByRole('button', { name: '修改密码' }));
    expect(screen.getByRole('alert')).toHaveTextContent('两次输入的新密码不一致');
    fireEvent.change(screen.getByRole('combobox', { name: '切换语言' }), { target: { value: 'en-US' } });
    expect(screen.getByLabelText('New password')).toHaveValue('example-input');
    expect(screen.getByRole('alert')).toHaveTextContent('The new passwords do not match');
    expect(screen.getByText(/Use at least 8 characters/)).toBeVisible();
    expect(changePassword).not.toHaveBeenCalled();
  } finally {
    setActiveLocale('zh-CN');
    window.localStorage.removeItem('obs.locale');
    window.history.replaceState(null, '', previousUrl);
  }
});
