import React from 'react';
import { fireEvent, render, screen } from '@testing-library/react';
import { MemoryRouter, useNavigate } from 'react-router-dom';
import { beforeEach, expect, test, vi } from 'vitest';
import { AppProvider } from '../../context/AppContext';
import AppLayout, { TIME_OPTIONS } from '../AppLayout';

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

test('topbar time selector defaults to the 24h range', () => {
  renderLogsLayout();
  expect(screen.getByText('最近24小时')).toBeInTheDocument();
  expect(screen.queryByText('最近6小时')).not.toBeInTheDocument();
});
