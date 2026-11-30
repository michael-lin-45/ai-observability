import React from 'react';
import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { beforeEach, expect, test, vi } from 'vitest';
import { AppProvider } from '../../context/AppContext';
import AppLayout from '../../components/AppLayout';
import { AuthProvider } from '../AuthContext';
import AuthRoot from '../AuthRoot';
import { setObsAiInsightsEnabled } from '../../lib/obsSettings';

const api = vi.hoisted(() => ({
  me: vi.fn(),
  getCsrf: vi.fn(),
  login: vi.fn(),
  changePassword: vi.fn(),
  logout: vi.fn(),
}));
const settings = vi.hoisted(() => ({
  fetchSettings: vi.fn(),
  fetchDisplayConfig: vi.fn(),
  fetchHealth: vi.fn(),
  fetchMetricBatch: vi.fn(),
  fetchStorageConfig: vi.fn(),
  fetchTraceHealth: vi.fn(),
}));

const LAZY_ROUTE_TARGET_TIMEOUT_MS = 10000;

function findRouteTarget(testId) {
  return screen.findByTestId(testId, {}, { timeout: LAZY_ROUTE_TARGET_TIMEOUT_MS });
}

vi.mock('../../api/security', () => api);
vi.mock('../../api/client', async (importOriginal) => {
  const actual = await importOriginal();
  return {
    ...actual,
    fetchSettings: settings.fetchSettings,
    fetchDisplayConfig: settings.fetchDisplayConfig,
    fetchHealth: settings.fetchHealth,
    fetchMetricBatch: settings.fetchMetricBatch,
    fetchStorageConfig: settings.fetchStorageConfig,
    fetchTraceHealth: settings.fetchTraceHealth,
  };
});

vi.mock('../../pages/DashboardPage', () => ({ default: () => <div data-testid="dashboard-target" /> }));
vi.mock('../../pages/SessionViewerPage', () => ({ default: () => <div data-testid="session-target" /> }));
vi.mock('../../pages/SettingsPage', () => ({ default: () => <div data-testid="settings-target" /> }));
vi.mock('../../pages/display-config/DisplayConfigPage', () => ({ default: () => <div data-testid="display-config-target" /> }));
vi.mock('../../pages/AIInsightsPage', () => ({ default: () => <div data-testid="insight-target" /> }));
vi.mock('../../pages/security/UserManagementPage', () => ({ default: () => <div data-testid="user-management-target" /> }));
vi.mock('../../pages/security/RoleManagementPage', () => ({ default: () => <div data-testid="role-management-target" /> }));
vi.mock('../../pages/security/SecurityAuditPage', () => ({ default: () => <div data-testid="security-audit-target" /> }));
vi.mock('../../components/HealthBadge', () => ({ default: () => <span>health</span> }));

function renderAt(path, userOrPromise, onCommit = () => {}) {
  api.me.mockImplementation(() => userOrPromise);
  return render(
    <MemoryRouter initialEntries={[path]}>
      <AuthProvider>
        <AppProvider>
          <React.Profiler id="compat-entry" onRender={onCommit}>
            <AppLayout />
          </React.Profiler>
        </AppProvider>
      </AuthProvider>
    </MemoryRouter>,
  );
}

function renderRealEntryAt(path, userOrPromise, onCommit = () => {}) {
  api.me.mockImplementation(() => userOrPromise);
  return render(
    <MemoryRouter initialEntries={[path]}>
      <AuthProvider>
        <React.Profiler id="real-entry" onRender={onCommit}>
          <AuthRoot />
        </React.Profiler>
      </AuthProvider>
    </MemoryRouter>,
  );
}

beforeEach(() => {
  vi.clearAllMocks();
  setObsAiInsightsEnabled(true);
  settings.fetchSettings.mockResolvedValue({ aiInsightsEnabled: true });
  settings.fetchDisplayConfig.mockResolvedValue({});
  settings.fetchHealth.mockResolvedValue({ status: 'UP' });
  settings.fetchMetricBatch.mockResolvedValue([]);
  settings.fetchStorageConfig.mockResolvedValue({ redisStatus: 'connected' });
  settings.fetchTraceHealth.mockResolvedValue({ status: 'UP' });
});

test.each([
  ['real entry', renderRealEntryAt, 'anonymous', '登录管理台'],
  ['compatibility entry', renderAt, 'anonymous', '登录管理台'],
  ['real entry', renderRealEntryAt, 'must-change', '修改初始密码'],
  ['compatibility entry', renderAt, 'must-change', '修改初始密码'],
])('%s never commits business chrome during redirect (case %#)', async (_entry, renderEntry, outcome, title) => {
  let resolveMe;
  let rejectMe;
  const pendingMe = new Promise((resolve, reject) => { resolveMe = resolve; rejectMe = reject; });
  const businessChromeCommits = [];
  renderEntry('/dashboard', pendingMe, () => {
    // Observe every committed DOM, not only the final page after Navigate settles.
    if (document.querySelector('.ant-layout')) businessChromeCommits.push(outcome);
  });
  expect(screen.getByTestId('auth-initializing')).toBeInTheDocument();
  expect(screen.queryByText(title)).not.toBeInTheDocument();

  await act(async () => {
    if (outcome === 'anonymous') rejectMe({ response: { status: 401 } });
    else resolveMe({ username: 'alice', mustChangePassword: true, permissions: ['OBS_DASHBOARD_READ'] });
  });

  expect(screen.getByText(title)).toBeInTheDocument();
  expect(businessChromeCommits).toEqual([]);
  expect(screen.queryByTestId('dashboard-target')).not.toBeInTheDocument();
});

test('real entry keeps anonymous me=401 outside every business provider and API probe', async () => {
  renderRealEntryAt('/dashboard', Promise.reject({ response: { status: 401 } }));

  expect(await screen.findByText('登录管理台')).toBeInTheDocument();
  expect(settings.fetchSettings).not.toHaveBeenCalled();
  expect(settings.fetchDisplayConfig).not.toHaveBeenCalled();
  expect(settings.fetchHealth).not.toHaveBeenCalled();
  expect(settings.fetchMetricBatch).not.toHaveBeenCalled();
  expect(screen.queryByText('监控')).not.toBeInTheDocument();
  expect(screen.queryByTestId('dashboard-target')).not.toBeInTheDocument();
});

test('real entry keeps must-change users outside every business provider and API probe', async () => {
  renderRealEntryAt('/dashboard', Promise.resolve({
    username: 'alice',
    mustChangePassword: true,
    permissions: ['OBS_DASHBOARD_READ'],
    featureFlags: { aiInsights: false },
  }));

  expect(await screen.findByText('修改初始密码')).toBeInTheDocument();
  expect(settings.fetchSettings).not.toHaveBeenCalled();
  expect(settings.fetchDisplayConfig).not.toHaveBeenCalled();
  expect(settings.fetchHealth).not.toHaveBeenCalled();
  expect(settings.fetchMetricBatch).not.toHaveBeenCalled();
  expect(screen.queryByText('监控')).not.toBeInTheDocument();
  expect(screen.queryByTestId('dashboard-target')).not.toBeInTheDocument();
});

test('authentication initialization never flashes shell or target page before me settles', async () => {
  let resolveMe;
  const me = new Promise((resolve) => { resolveMe = resolve; });
  renderAt('/dashboard', me);

  expect(screen.getByTestId('auth-initializing')).toBeInTheDocument();
  expect(screen.queryByTestId('dashboard-target')).not.toBeInTheDocument();
  expect(screen.queryByText('监控')).not.toBeInTheDocument();

  resolveMe({ username: 'alice', permissions: ['OBS_DASHBOARD_READ'] });
  expect(await findRouteTarget('dashboard-target')).toBeInTheDocument();
});

test('me 401 renders the login page only, without shell/sidebar/page flash', async () => {
  renderAt('/dashboard', Promise.reject({ response: { status: 401 } }));

  expect(await screen.findByText('登录管理台')).toBeInTheDocument();
  expect(screen.queryByText('监控')).not.toBeInTheDocument();
  expect(screen.queryByTestId('dashboard-target')).not.toBeInTheDocument();
});

test('viewer sees only permitted menu entries and no empty management group', async () => {
  renderAt('/dashboard', Promise.resolve({
    username: 'viewer',
    permissions: ['OBS_DASHBOARD_READ', 'OBS_SESSION_READ', 'OBS_DISPLAY_CONFIG_READ'],
  }));

  expect(await findRouteTarget('dashboard-target')).toBeInTheDocument();
  expect(screen.getByText('总览大屏')).toBeInTheDocument();
  expect(screen.queryByText('会话回放')).toBeInTheDocument();
  expect(screen.queryByText('指标展示配置')).not.toBeInTheDocument();
  expect(screen.queryByText('系统设置')).not.toBeInTheDocument();
  expect(screen.queryByText('管理')).not.toBeInTheDocument();
});

test('viewer with OBS_DISPLAY_CONFIG_READ gets 403 on /display-config without mounting page', async () => {
  renderAt('/display-config', Promise.resolve({
    username: 'viewer',
    permissions: ['OBS_DASHBOARD_READ', 'OBS_DISPLAY_CONFIG_READ'],
  }));

  expect(await screen.findByRole('alert')).toHaveTextContent('403 无权访问');
  expect(screen.queryByTestId('display-config-target')).not.toBeInTheDocument();
  expect(screen.queryByText('管理')).not.toBeInTheDocument();
});

test('direct unauthorized route renders 403 without mounting target or calling its API', async () => {
  renderAt('/settings', Promise.resolve({ username: 'viewer', permissions: ['OBS_DASHBOARD_READ'] }));

  expect(await screen.findByRole('alert')).toHaveTextContent('403 无权访问');
  expect(screen.queryByTestId('settings-target')).not.toBeInTheDocument();
});

test('viewer cannot deep-link to an admin route and its target is not mounted', async () => {
  renderAt('/admin/users', Promise.resolve({ username: 'viewer', permissions: ['OBS_DASHBOARD_READ'] }));

  expect(await screen.findByRole('alert')).toHaveTextContent('403 无权访问');
  expect(screen.queryByTestId('dashboard-target')).not.toBeInTheDocument();
  expect(screen.queryByRole('menuitem', { name: '用户管理' })).not.toBeInTheDocument();
  expect(screen.queryByTestId('settings-target')).not.toBeInTheDocument();
  expect(screen.queryByTestId('user-management-target')).not.toBeInTheDocument();
});

test('admin permission deep-links to the implemented Task 6 user route', async () => {
  renderRealEntryAt('/admin/users', Promise.resolve({
    username: 'admin',
    permissions: ['OBS_DASHBOARD_READ', 'OBS_USER_READ'],
    featureFlags: { aiInsights: false },
  }));

  expect(await findRouteTarget('user-management-target')).toBeInTheDocument();
  expect(screen.queryByTestId('dashboard-target')).not.toBeInTheDocument();
  expect(screen.queryByTestId('settings-target')).not.toBeInTheDocument();
});

test('root chooses the first accessible implemented route, not a hard-coded dashboard', async () => {
  renderAt('/', Promise.resolve({ username: 'viewer', permissions: ['OBS_SESSION_READ'] }));

  expect(await findRouteTarget('session-target')).toBeInTheDocument();
  expect(screen.queryByTestId('dashboard-target')).not.toBeInTheDocument();
});

test('must-change users are forced to change password and successful change returns to login', async () => {
  api.changePassword.mockResolvedValue({ changed: true });
  renderAt('/dashboard', Promise.resolve({ username: 'alice', mustChangePassword: true, permissions: ['OBS_DASHBOARD_READ'] }));

  expect(await screen.findByText('修改初始密码')).toBeInTheDocument();
  fireEvent.change(screen.getByLabelText('当前密码'), { target: { value: 'fixture-old' } });
  fireEvent.change(screen.getByLabelText('新密码'), { target: { value: 'fixture-new' } });
  fireEvent.change(screen.getByLabelText('确认新密码'), { target: { value: 'fixture-new' } });
  fireEvent.click(screen.getByRole('button', { name: '修改密码' }));

  await waitFor(() => expect(screen.getByText('登录管理台')).toBeInTheDocument());
  expect(api.changePassword).toHaveBeenCalledWith('fixture-old', 'fixture-new');
  expect(screen.queryByTestId('dashboard-target')).not.toBeInTheDocument();
});

test('must-change user visiting /login is redirected to change-password', async () => {
  renderRealEntryAt('/login', Promise.resolve({
    username: 'alice',
    mustChangePassword: true,
    permissions: ['OBS_DASHBOARD_READ'],
    featureFlags: { aiInsights: false },
  }));

  expect(await screen.findByText('修改初始密码')).toBeInTheDocument();
  expect(screen.queryByText('登录管理台')).not.toBeInTheDocument();
});

test('authenticated user visiting /login is redirected to the first accessible page', async () => {
  renderRealEntryAt('/login', Promise.resolve({
    username: 'viewer',
    permissions: ['OBS_SESSION_READ'],
    featureFlags: { aiInsights: false },
  }));

  expect(await findRouteTarget('session-target')).toBeInTheDocument();
  expect(screen.queryByText('登录管理台')).not.toBeInTheDocument();
});

test('forbidden action returns to the first accessible route and preserves authentication', async () => {
  renderAt('/settings', Promise.resolve({ username: 'viewer', permissions: ['OBS_SESSION_READ'] }));

  const forbidden = await screen.findByRole('alert');
  expect(forbidden).toHaveTextContent('403 无权访问');
  fireEvent.click(screen.getByRole('button', { name: '返回可访问页面' }));
  expect(await findRouteTarget('session-target')).toBeInTheDocument();
  expect(screen.queryByText('登录管理台')).not.toBeInTheDocument();
});

test('AI insights requires both setting flag and permission', async () => {
  setObsAiInsightsEnabled(true);
  settings.fetchSettings.mockResolvedValue({ aiInsightsEnabled: true });
  renderAt('/insight', Promise.resolve({
    username: 'analyst',
    permissions: ['OBS_DASHBOARD_READ', 'OBS_INSIGHT_READ'],
    featureFlags: { aiInsights: false },
  }));

  expect(await findRouteTarget('dashboard-target')).toBeInTheDocument();
  expect(screen.queryByTestId('insight-target')).not.toBeInTheDocument();
});
