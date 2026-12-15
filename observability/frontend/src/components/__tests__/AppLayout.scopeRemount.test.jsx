import React from 'react';
import { act, render, screen, waitFor, fireEvent } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { beforeEach, expect, test, vi } from 'vitest';
import { AppProvider, useAppContext } from '../../context/AppContext';
import AppLayout from '../AppLayout';
import { sw } from '../../utils/nav';

/**
 * L8 §N.10.1 状态规则3：AppLayout 业务子树以 userId+generation 组合 key 重挂，
 * 壳层（顶栏/时间偏好/当前 URL）保留；规则1/2 的顶栏选择器呈现。
 */
const scopeState = vi.hoisted(() => ({ value: null }));
const authState = vi.hoisted(() => ({ value: null }));
const mounts = vi.hoisted(() => ({ session: 0, insight: 0 }));

vi.mock('../../context/SystemScopeContext', () => ({
  useSystemScope: () => scopeState.value,
  SystemScopeProvider: ({ children }) => children,
  ALL_AUTHORIZED: 'ALL_AUTHORIZED',
}));

vi.mock('../../security/AuthContext', async (importOriginal) => {
  const actual = await importOriginal();
  return {
    ...actual,
    useAuth: () => authState.value,
    useOptionalAuth: () => authState.value,
  };
});

vi.mock('../../api/client', async (importOriginal) => {
  const actual = await importOriginal();
  return {
    ...actual,
    fetchSettings: vi.fn().mockResolvedValue({}),
  };
});

vi.mock('../HealthBadge', () => ({ default: () => <span>health</span> }));
vi.mock('../../pages/AIInsightsPage', () => ({
  default: () => {
    React.useEffect(() => { mounts.insight += 1; }, []);
    return <div data-testid="insight-page">insights</div>;
  },
}));
vi.mock('../../pages/SessionViewerPage', () => ({
  default: () => {
    React.useEffect(() => { mounts.session += 1; }, []);
    return <div data-testid="session-page">sessions</div>;
  },
}));

const PERMISSIONS = ['OBS_DASHBOARD_READ', 'OBS_SESSION_READ', 'OBS_INSIGHT_READ'];

const authFor = (username) => ({
  status: 'authenticated',
  user: username ? { username, displayName: username, permissions: PERMISSIONS } : null,
  permissions: username ? PERMISSIONS : [],
  isLegacy: false,
  featureFlags: { aiInsights: true, redactUserData: false },
  hasPermission: () => true,
  login: vi.fn(),
  logout: vi.fn(),
  changePassword: vi.fn(),
  invalidate: vi.fn(),
  refreshMe: vi.fn(),
});

const scopeFor = (generation, over = {}) => ({
  mode: 'all',
  selectedSystemKey: null,
  readableSystemKeys: ['mbank-demo'],
  generation,
  isLegacy: false,
  selectSystem: vi.fn(),
  refreshScope: vi.fn(),
  ...over,
});

function wideMatchMedia(query) {
  return {
    matches: true,
    media: query,
    onchange: null,
    addListener: () => {},
    removeListener: () => {},
    addEventListener: () => {},
    removeEventListener: () => {},
    dispatchEvent: () => false,
  };
}

beforeEach(() => {
  // jsdom 无 matchMedia：不设则 useBreakpoint 走窄屏分支，顶栏时间选择器不渲染。
  window.matchMedia = wideMatchMedia;
  mounts.session = 0;
  mounts.insight = 0;
  authState.value = authFor('alice');
  scopeState.value = scopeFor(1);
});

test('洞察顶栏将账号操作和健康状态收进可展开菜单', async () => {
  render(<MemoryRouter initialEntries={['/insight']}><AppProvider><AppLayout /></AppProvider></MemoryRouter>);
  const menu = screen.getByTestId('insight-account-menu');
  expect(menu).not.toHaveAttribute('open');
  expect(menu.querySelector('summary')).toHaveTextContent('alice');
  fireEvent.click(menu.querySelector('summary'));
  expect(menu).toHaveAttribute('open');
  expect(menu).toHaveTextContent('health');
  expect(menu).not.toHaveTextContent('修改密码');
  expect(menu.querySelector('[aria-label="退出"]')).toBeInTheDocument();
});

/** 全局 alertCount 探针：可读可写，钉住「generation 失效时 badge 清零」 */
const AlertProbe = () => {
  const { state, dispatch } = useAppContext();
  return (
    <div>
      <span data-testid="alert-count">{state.alertCount}</span>
      <span data-testid="app-time-range">{state.timeRange}</span>
      <button type="button" onClick={() => dispatch({ type: 'SET_ALERT_COUNT', payload: 7 })}>set7</button>
    </div>
  );
};

function tree() {
  return (
    <MemoryRouter initialEntries={['/session']}>
      <AppProvider>
        <AlertProbe />
        <AppLayout />
      </AppProvider>
    </MemoryRouter>
  );
}

test('generation 失效：业务子树重挂，壳层时间偏好与当前路由保留', async () => {
  const { rerender } = render(tree());
  expect(await screen.findByTestId('session-page')).toBeInTheDocument();
  await waitFor(() => expect(mounts.session).toBe(1));
  expect(screen.getByTestId('app-time-range')).toHaveTextContent('24h');
  expect(screen.queryByRole('combobox', { name: '时间范围' })).not.toBeInTheDocument();

  scopeState.value = scopeFor(2);
  rerender(tree());

  expect(await screen.findByTestId('session-page')).toBeInTheDocument();
  await waitFor(() => expect(mounts.session).toBe(2));
  // 壳层不重挂：时间偏好保留、顶栏/侧栏标题仍在、URL 仍是 /session（非指标页不重复渲染顶栏时间控件）
  expect(screen.getByTestId('app-time-range')).toHaveTextContent('24h');
  expect(screen.queryByRole('combobox', { name: '时间范围' })).not.toBeInTheDocument();
  expect(screen.getAllByText('会话回放').length).toBeGreaterThan(0);
});

test('同页新深链query使业务页面重新消费身份，而壳层保留', async () => {
  render(tree());
  await screen.findByTestId('session-page');
  await waitFor(() => expect(mounts.session).toBe(1));
  await act(async () => { sw('/session?sessionId=new&systemKey=mbank-demo&producer=p'); });
  await waitFor(() => expect(mounts.session).toBe(2));
  expect(screen.getByTestId('app-time-range')).toHaveTextContent('24h');
});

test('AI 洞察切换 Tab 或筛选 query 不重挂载整页，避免重复请求与转圈', async () => {
  render(
    <MemoryRouter initialEntries={['/insight']}>
      <AppProvider>
        <AppLayout />
      </AppProvider>
    </MemoryRouter>,
  );
  await screen.findByTestId('insight-page');
  await waitFor(() => expect(mounts.insight).toBe(1));
  await act(async () => { sw('/insight?tab=perf&perfDimension=llm'); });
  await act(async () => { sw('/insight?tab=token'); });
  expect(mounts.insight).toBe(1);
});

test('切换账号（userId 变化、generation 不变）：业务子树同样重挂', async () => {
  const { rerender } = render(tree());
  expect(await screen.findByTestId('session-page')).toBeInTheDocument();
  await waitFor(() => expect(mounts.session).toBe(1));

  authState.value = authFor('bob');
  rerender(tree());

  expect(await screen.findByTestId('session-page')).toBeInTheDocument();
  await waitFor(() => expect(mounts.session).toBe(2));
});

test('generation 失效：全局 alertCount 清零，不沿用前账户 badge', async () => {
  const { rerender } = render(tree());
  expect(await screen.findByTestId('session-page')).toBeInTheDocument();

  fireEvent.click(screen.getByText('set7'));
  await waitFor(() => expect(screen.getByTestId('alert-count').textContent).toBe('7'));

  scopeState.value = scopeFor(2);
  rerender(tree());

  await waitFor(() => expect(screen.getByTestId('alert-count').textContent).toBe('0'));
});

test('已登录顶栏渲染系统范围选择器', async () => {
  render(tree());
  expect(await screen.findByTestId('session-page')).toBeInTheDocument();
  expect(screen.getByRole('combobox', { name: '系统范围' })).toBeInTheDocument();
});

test('无用户主体（匿名壳层）：不渲染系统范围选择器', async () => {
  authState.value = authFor(null);
  render(tree());
  await waitFor(() => {
    expect(screen.queryByRole('combobox', { name: '系统范围' })).toBeNull();
  });
});
