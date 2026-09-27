import React from 'react';
import { render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { beforeEach, expect, test, vi } from 'vitest';
import { AuthProvider } from '../AuthContext';
import RequireAuth from '../RequireAuth';
import RequirePermission from '../RequirePermission';

const api = vi.hoisted(() => ({ me: vi.fn(), getCsrf: vi.fn(), login: vi.fn(), changePassword: vi.fn(), logout: vi.fn() }));
vi.mock('../../api/security', () => api);

function renderAt(path, user) {
  if (user) {
    api.me.mockResolvedValue(user);
  }
  return render(
    <MemoryRouter initialEntries={[path]}>
      <AuthProvider>
        <Routes>
          <Route path="/login" element={<div data-testid="login" />} />
          <Route path="/change-password" element={<div data-testid="change-password" />} />
          <Route path="/forbidden" element={<div data-testid="forbidden" />} />
          <Route path="/settings" element={<RequirePermission permission="OBS_SETTINGS_READ"><div data-testid="settings" /></RequirePermission>} />
          <Route path="/dashboard" element={<RequireAuth><div data-testid="dashboard" /></RequireAuth>} />
        </Routes>
      </AuthProvider>
    </MemoryRouter>,
  );
}

beforeEach(() => vi.clearAllMocks());

test('anonymous protected route renders only login and preserves a safe return', async () => {
  api.me.mockRejectedValue({ response: { status: 401 } });
  renderAt('/dashboard', null);
  expect(await screen.findByTestId('login')).toBeInTheDocument();
  expect(screen.queryByTestId('dashboard')).not.toBeInTheDocument();
});

test('viewer direct unauthorized route renders forbidden and does not mount target', async () => {
  renderAt('/settings', { username: 'viewer', permissions: ['OBS_DASHBOARD_READ'] });
  expect(await screen.findByRole('alert')).toHaveTextContent('403 无权访问');
  expect(screen.queryByTestId('settings')).not.toBeInTheDocument();
});

test('must-change user cannot bypass change-password route', async () => {
  renderAt('/dashboard', { username: 'alice', mustChangePassword: true, permissions: ['OBS_DASHBOARD_READ'] });
  expect(await screen.findByTestId('change-password')).toBeInTheDocument();
  await waitFor(() => expect(screen.queryByTestId('dashboard')).not.toBeInTheDocument());
});
