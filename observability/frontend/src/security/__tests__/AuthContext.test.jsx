import React from 'react';
import { act, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { beforeEach, describe, expect, test, vi } from 'vitest';
import { AuthProvider, authFallback, useAuth } from '../AuthContext';
import { hasPermissions } from '../permissionModel';
import { setObsAiInsightsEnabled } from '../../lib/obsSettings';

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
      <output data-testid="ai-insights-flag">{String(auth.featureFlags?.aiInsights)}</output>
      <output data-testid="demo-metric-window-flag">{String(auth.featureFlags?.demoMetricWindow7d)}</output>
      <output data-testid="scope-keys">{(auth.user?.readableSystemKeys ?? []).join(',')}</output>
      <output data-testid="scope-revision">{auth.user?.systemScopeRevision || ''}</output>
      <button onClick={() => auth.login('Alice', 'fixture-password')}>login</button>
      <button onClick={() => auth.logout()}>logout</button>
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

function renderStrictProbe() {
  return render(
    <React.StrictMode>
      <MemoryRouter>
        <AuthProvider>
          <Probe />
        </AuthProvider>
      </MemoryRouter>
    </React.StrictMode>,
  );
}

beforeEach(() => {
  vi.clearAllMocks();
  api.getCsrf.mockResolvedValue({ token: 'csrf-fixture', headerName: 'X-XSRF-TOKEN' });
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

test('StrictMode effect replay still settles the shared auth initialization', async () => {
  let resolveMe;
  api.me.mockReturnValue(new Promise((resolve) => { resolveMe = resolve; }));
  renderStrictProbe();

  resolveMe({ username: 'alice', permissions: ['OBS_DASHBOARD_READ'] });
  expect(await screen.findByTestId('status')).toHaveTextContent('authenticated');
  expect(api.me).toHaveBeenCalledTimes(1);
});

test('successful login refreshes me and exposes authenticated permissions', async () => {
  api.me.mockResolvedValueOnce({ username: 'alice', permissions: ['OBS_DASHBOARD_READ'] })
    .mockResolvedValueOnce({ username: 'alice', permissions: ['OBS_DASHBOARD_READ'] });
  renderProbe();

  await screen.findByText('login');
  await act(async () => screen.getByText('login').click());

  expect(api.login).toHaveBeenCalledWith('Alice', 'fixture-password');
  expect(await screen.findByTestId('status')).toHaveTextContent('authenticated');
  expect(screen.getByTestId('user')).toHaveTextContent('alice');
  expect(window.localStorage.length).toBe(0);
  expect(window.sessionStorage.length).toBe(0);
});

test.each([[true, 'true'], [undefined, 'false'], ['true', 'false']])(
  'projects a boolean DEMO window capability from authenticated me (value %s)',
  async (demoMetricWindow7d, expected) => {
    api.me.mockReset();
    api.me.mockResolvedValue({ username: 'alice', featureFlags: { demoMetricWindow7d } });
    renderProbe();
    await waitFor(() => expect(screen.getByTestId('status')).toHaveTextContent('authenticated'));
    expect(screen.getByTestId('demo-metric-window-flag')).toHaveTextContent(expected);
  },
);

test('stale AI insight event from an invalidated session cannot overwrite a newer authoritative me flag', async () => {
  api.me.mockResolvedValueOnce({
    username: 'alice',
    permissions: ['OBS_DASHBOARD_READ'],
    featureFlags: { aiInsights: true },
  });
  renderProbe();

  expect(await screen.findByTestId('status')).toHaveTextContent('authenticated');
  expect(screen.getByTestId('ai-insights-flag')).toHaveTextContent('true');

  await act(async () => screen.getByText('logout').click());
  expect(screen.getByTestId('status')).toHaveTextContent('anonymous');

  api.me.mockResolvedValueOnce({
    username: 'bob',
    permissions: ['OBS_DASHBOARD_READ'],
    featureFlags: { aiInsights: false },
  });
  await act(async () => screen.getByText('login').click());
  expect(await screen.findByTestId('user')).toHaveTextContent('bob');
  expect(screen.getByTestId('ai-insights-flag')).toHaveTextContent('false');

  // A's settings request resolves after logout and broadcasts its old value.
  api.me.mockResolvedValue({
    username: 'bob',
    permissions: ['OBS_DASHBOARD_READ'],
    featureFlags: { aiInsights: false },
  });
  await act(async () => setObsAiInsightsEnabled(true));
  await waitFor(() => expect(screen.getByTestId('ai-insights-flag')).toHaveTextContent('false'));
  expect(api.me).toHaveBeenCalledTimes(3);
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

test('L8 范围投影：me 的 readableSystemKeys 归一为非空字符串集合，revision 原样保留', async () => {
  // clearAllMocks 不清 mockResolvedValueOnce 队列：先 reset 防止吃到前序测试残留的 must-change 响应。
  api.me.mockReset();
  api.me.mockResolvedValue({
    username: 'alice',
    permissions: ['OBS_DASHBOARD_READ'],
    readableSystemKeys: ['mbank-demo', 42, '  crm  ', ''],
    systemScopeRevision: 'rev-1',
  });
  renderProbe();

  expect(await screen.findByTestId('status')).toHaveTextContent('authenticated');
  expect(screen.getByTestId('scope-keys')).toHaveTextContent('mbank-demo,crm');
  expect(screen.getByTestId('scope-revision')).toHaveTextContent('rev-1');
});

test('L8 范围投影：畸形范围字段 fail closed 为空，不被伪装成有效范围', async () => {
  api.me.mockReset();
  api.me.mockResolvedValue({
    username: 'alice',
    permissions: ['OBS_DASHBOARD_READ'],
    readableSystemKeys: 'mbank-demo',
    systemScopeRevision: 123,
  });
  renderProbe();

  expect(await screen.findByTestId('status')).toHaveTextContent('authenticated');
  expect(screen.getByTestId('scope-keys')).toHaveTextContent('');
  expect(screen.getByTestId('scope-revision')).toHaveTextContent('');
});

describe('AuthContext fallback without a provider (AUTH-D-068)', () => {
  test('production fallback denies everything instead of inheriting the legacy allow-all', () => {
    const fallback = authFallback('production');
    expect(fallback.isLegacy).toBe(false);
    expect(fallback.hasPermission('OBS_DASHBOARD_READ')).toBe(false);
    expect(hasPermissions(fallback, ['OBS_DASHBOARD_READ'])).toBe(false);
    expect(hasPermissions(fallback, [])).toBe(true);
  });

  test('only the isolated-test mode keeps the legacy subject that pre-auth component tests rely on', () => {
    const legacy = authFallback('test');
    expect(legacy.isLegacy).toBe(true);
    expect(authFallback('development').isLegacy).toBe(false);
  });
});
