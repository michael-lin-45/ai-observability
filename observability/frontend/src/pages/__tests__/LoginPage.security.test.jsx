import React from 'react';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { expect, test, vi } from 'vitest';
import LoginPage from '../LoginPage';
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
