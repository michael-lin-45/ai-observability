import React from 'react';
import { fireEvent, render, screen, within } from '@testing-library/react';
import { MemoryRouter, useNavigate } from 'react-router-dom';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { AuthContext } from '../../security/AuthContext';
import { AppProvider } from '../../context/AppContext';
import { I18nProvider } from '../../i18n/I18nProvider';
import { setActiveLocale } from '../../i18n/locale';
import AppLayout, { METRIC_TIME_OPTIONS, TIME_OPTIONS } from '../AppLayout';

const demoFeature = vi.hoisted(() => ({ enabled: false }));
vi.mock('../../security/AuthContext', async (importOriginal) => {
  const actual = await importOriginal();
  return {
    ...actual,
    useAuth: () => {
      const auth = actual.useAuth();
      return { ...auth, featureFlags: { ...auth.featureFlags, demoMetricWindow7d: demoFeature.enabled } };
    },
  };
});

vi.mock('../HealthBadge', () => ({ default: () => <span>health</span> }));
vi.mock('../../pages/DashboardPage', () => ({ default: () => <div>dashboard-page</div> }));
vi.mock('../../pages/SessionViewerPage', () => ({ default: () => <div>session-page</div> }));
vi.mock('../../pages/TraceExplorerPage', () => ({ default: () => <div>trace-page</div> }));
vi.mock('../../pages/AIInsightsPage', () => ({ default: () => <div>insight-page</div> }));
vi.mock('../../pages/MetricsMonitorPage', () => ({ default: () => <div>catalog-page</div> }));
vi.mock('../../pages/LogViewerPage', () => ({ default: () => <div>logs-page</div> }));
vi.mock('../../pages/AlertRulesPage', () => ({ default: () => <div>alerts-page</div> }));
vi.mock('../../pages/SettingsPage', () => ({ default: () => <div>settings-page</div> }));
vi.mock('../../pages/display-config/DisplayConfigPage', () => ({ default: () => <div>display-config-page</div> }));
vi.mock('../../api/client', () => ({
  fetchSettings: vi.fn().mockResolvedValue({}),
}));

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
  window.matchMedia = wideMatchMedia;
  demoFeature.enabled = false;
});

afterEach(() => {
  localStorage.removeItem('obs.locale');
  setActiveLocale('zh-CN');
});

function renderLogsLayout() {
  return render(
    <MemoryRouter initialEntries={['/logs']}>
      <AppProvider>
        <AppLayout />
      </AppProvider>
    </MemoryRouter>,
  );
}

test('topbar refresh button dispatches global-refresh', () => {
  const spy = vi.fn();
  window.addEventListener('global-refresh', spy);
  renderLogsLayout();

  fireEvent.click(screen.getByRole('button', { name: '刷新' }));

  expect(spy).toHaveBeenCalledTimes(1);
  window.removeEventListener('global-refresh', spy);
});

test('topbar does not show P1 DEMO', () => {
  renderLogsLayout();
  expect(screen.queryByText('P1 DEMO')).not.toBeInTheDocument();
});

test('global time options match the governed batch query ranges', () => {
  expect(TIME_OPTIONS.map((option) => option.value)).toEqual(['30m', '1h', '6h', '24h']);
  expect(METRIC_TIME_OPTIONS.map((option) => option.value)).toEqual([
    '30m', '1h', '6h', '12h', '24h', '7d', '30d', '90d',
  ]);
});

function RouteControls() {
  const navigate = useNavigate();
  return (
    <>
      <button onClick={() => navigate('/catalog')}>Open metric monitor</button>
      <button onClick={() => navigate('/insight')}>Open insights</button>
      <button onClick={() => navigate('/dashboard')}>Open overview</button>
    </>
  );
}

test('DEMO range is shared by overview and metric monitor and remains local when switching to Insights', async () => {
  demoFeature.enabled = true;
  const { container } = render(<MemoryRouter initialEntries={['/dashboard']}><AppProvider>
    <RouteControls /><AppLayout />
  </AppProvider></MemoryRouter>);
  const selectedRange = () => container.querySelector('.app-topbar-time .ant-select-selection-item');

  expect(selectedRange()).toHaveTextContent('最近7天（DEMO）');
  fireEvent.mouseDown(screen.getByRole('combobox', { name: '时间范围' }));
  fireEvent.click(await screen.findByText('最近6小时'));
  fireEvent.click(screen.getByText('Open metric monitor'));
  expect(selectedRange()).toHaveTextContent('最近6小时');

  fireEvent.click(screen.getByText('Open insights'));
  expect(selectedRange()).toHaveTextContent('最近24小时');
  fireEvent.mouseDown(screen.getByRole('combobox', { name: '时间范围' }));
  expect(screen.queryByText('最近7天（DEMO）')).not.toBeInTheDocument();

  fireEvent.click(screen.getByText('Open overview'));
  expect(selectedRange()).toHaveTextContent('最近6小时');
});

test.each([
  ['zh-CN', '时间范围', '近7天 DEMO', '最近7天（DEMO）', '最近24小时'],
  ['en-US', 'Time range', '7d DEMO', 'Last 7 days (DEMO)', 'Last 24 hours'],
])('DEMO selection uses compact visible copy with the full accessible and menu label in %s', async (
  locale, controlName, compact, full, daily,
) => {
  demoFeature.enabled = true;
  localStorage.setItem('obs.locale', locale);
  const { container } = render(<I18nProvider><MemoryRouter initialEntries={['/dashboard']}><AppProvider>
    <AppLayout />
  </AppProvider></MemoryRouter></I18nProvider>);
  const selectedRange = () => container.querySelector('.app-topbar-time .ant-select-selection-item');
  const selected = within(selectedRange());
  expect(selected.getByText(compact)).toHaveAttribute('aria-hidden', 'true');
  expect(selected.getByText(full)).toHaveClass('app-topbar-time-label-full');
  expect(selected.getByTitle(full)).toBeInTheDocument();

  fireEvent.mouseDown(screen.getByRole('combobox', { name: controlName }));
  expect(await screen.findByText(full, { selector: '.ant-select-item-option-content' })).toBeInTheDocument();
  fireEvent.click(await screen.findByText(daily, { selector: '.ant-select-item-option-content' }));
  expect(selectedRange()).toHaveTextContent(daily);
  expect(within(selectedRange()).queryByText(compact)).not.toBeInTheDocument();
  expect(selectedRange().querySelector('.app-topbar-time-label-compact')).not.toBeInTheDocument();
});

test('narrow English DEMO toolbar keeps the full 24-hour label in the menu and accessible text', async () => {
  window.matchMedia = (query) => ({ ...wideMatchMedia(query), matches: query.includes('max-width') });
  demoFeature.enabled = true;
  localStorage.setItem('obs.locale', 'en-US');
  const { container } = render(<I18nProvider><MemoryRouter initialEntries={['/dashboard']}><AppProvider>
    <AppLayout />
  </AppProvider></MemoryRouter></I18nProvider>);
  const selector = screen.getByRole('combobox', { name: 'Time range' });
  const selectedRange = () => container.querySelector('.app-topbar-time .ant-select-selection-item');

  fireEvent.mouseDown(selector);
  fireEvent.click(await screen.findByText('Last 24 hours', { selector: '.ant-select-item-option-content' }));
  const selected = within(selectedRange());
  expect(selected.getByText('Last 24h')).toHaveAttribute('aria-hidden', 'true');
  expect(selected.getByText('Last 24 hours')).toHaveClass('app-topbar-time-label-full');
  expect(selected.getByTitle('Last 24 hours')).toBeInTheDocument();

  fireEvent.mouseDown(selector);
  fireEvent.click(await screen.findByText('Last 6 hours', { selector: '.ant-select-item-option-content' }));
  expect(selectedRange()).toHaveTextContent('Last 6 hours');
  expect(selectedRange().querySelector('.app-topbar-time-label-compact')).not.toBeInTheDocument();
});

test('topbar time selector defaults to the 24h range on metric/insight pages and hides on query/admin pages', () => {
  const { container, unmount } = render(
    <MemoryRouter initialEntries={['/dashboard']}>
      <AppProvider>
        <AppLayout />
      </AppProvider>
    </MemoryRouter>,
  );
  expect(container.querySelector('.app-topbar-time')).toBeInTheDocument();
  expect(screen.getByText('最近24小时')).toBeInTheDocument();
  expect(screen.queryByText('最近6小时')).not.toBeInTheDocument();
  unmount();

  for (const route of ['/session', '/trace', '/logs', '/settings']) {
    const view = render(
      <MemoryRouter initialEntries={[route]}>
        <AppProvider>
          <AppLayout />
        </AppProvider>
      </MemoryRouter>,
    );
    expect(view.container.querySelector('.app-topbar-time')).not.toBeInTheDocument();
    view.unmount();
  }
});

test.each([true, false])('会话回放使用与视口匹配的顶栏控件（窄屏=%s）', (narrow) => {
  if (narrow) {
    window.matchMedia = (query) => ({ ...wideMatchMedia(query), matches: query.includes('max-width') });
  }
  const { container } = render(
    <MemoryRouter initialEntries={['/session?sessionId=example']}>
      <AuthContext.Provider value={{
        status: 'authenticated',
        user: { id: 'fixture-viewer', displayName: 'Fixture Viewer' },
        featureFlags: {},
        hasPermission: () => true,
      }}>
        <AppProvider><AppLayout /></AppProvider>
      </AuthContext.Provider>
    </MemoryRouter>,
  );
  const header = container.querySelector('.app-topbar');
  if (narrow) {
    expect(header).toHaveClass('app-topbar--compact-controls');
    const account = within(header).getByTestId('insight-account-menu');
    expect(within(account).getByText('Fixture Viewer')).toBeInTheDocument();
    expect(account.querySelector('button[aria-label="退出"]')).toBeInTheDocument();
    expect(within(header).queryByRole('combobox', { name: '时间范围' })).not.toBeInTheDocument();
  } else {
    expect(header).not.toHaveClass('app-topbar--compact-controls');
    expect(within(header).queryByTestId('insight-account-menu')).not.toBeInTheDocument();
    expect(within(header).getByText('Fixture Viewer')).toBeInTheDocument();
    expect(within(header).getByRole('button', { name: '退出' })).toBeInTheDocument();
    expect(within(header).queryByRole('combobox', { name: '时间范围' })).not.toBeInTheDocument();
  }
});
