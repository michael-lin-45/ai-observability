import React from 'react';
import { act, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { beforeEach, describe, expect, test, vi } from 'vitest';
import { AuthProvider, useAuth } from '../AuthContext';

const api = vi.hoisted(() => ({
  getCsrf: vi.fn(),
  login: vi.fn(),
  me: vi.fn(),
  changePassword: vi.fn(),
  logout: vi.fn(),
}));

vi.mock('../../api/security', () => api);

function Probe() {
  const auth = useAuth();
  return (
    <div>
      <output data-testid="status">{auth.status}</output>
      <output data-testid="user">{auth.user?.username || ''}</output>
      <output data-testid="must-change">{String(!!auth.user?.mustChangePassword)}</output>
      <button onClick={() => auth.login('Alice', 'not-stored')}>login</button>
      <button onClick={() => auth.changePassword('old', 'new')}>change</button>
    </div>
  );
}

function renderProbe() {
  return render(
    <MemoryRouter>
      <AuthProvider>
        <Probe />
      </AuthProvider>
    </MemoryRouter>,
  );
}

beforeEach(() => {
  vi.clearAllMocks();
  api.getCsrf.mockResolvedValue({ token: 'csrf-not-a-real-secret', headerName: 'X-XSRF-TOKEN' });
  api.login.mockResolvedValue({});
  api.changePassword.mockResolvedValue({ changed: true });
  api.logout.mockResolvedValue({});
});

test('me 401 settles as anonymous without mounting authenticated state', async () => {
  api.me.mockRejectedValue({ response: { status: 401 } });
  renderProbe();

  expect(await screen.findByTestId('status')).toHaveTextContent('anonymous');
  expect(screen.getByTestId('user')).toHaveTextContent('');
});

test('successful login refreshes me and exposes authenticated permissions', async () => {
  api.me.mockResolvedValueOnce({ username: 'alice', permissions: ['OBS_DASHBOARD_READ'] })
    .mockResolvedValueOnce({ username: 'alice', permissions: ['OBS_DASHBOARD_READ'] });
  renderProbe();

  await screen.findByText('login');
  await act(async () => screen.getByText('login').click());

  expect(api.getCsrf).toHaveBeenCalledTimes(1);
  expect(api.login).toHaveBeenCalledWith('Alice', 'not-stored');
  expect(await screen.findByTestId('status')).toHaveTextContent('authenticated');
  expect(screen.getByTestId('user')).toHaveTextContent('alice');
  expect(window.localStorage.length).toBe(0);
  expect(window.sessionStorage.length).toBe(0);
});

test('must-change state is explicit and password change clears authentication', async () => {
  api.me.mockResolvedValueOnce({ username: 'alice', mustChangePassword: true, permissions: [] })
    .mockResolvedValueOnce({ username: 'alice', mustChangePassword: true, permissions: [] });
  renderProbe();

  expect(await screen.findByTestId('status')).toHaveTextContent('mustChangePassword');
  expect(screen.getByTestId('must-change')).toHaveTextContent('true');

  await act(async () => screen.getByText('change').click());
  await waitFor(() => expect(screen.getByTestId('status')).toHaveTextContent('anonymous'));
  expect(api.changePassword).toHaveBeenCalledWith('old', 'new');
});
