import React from 'react';
import { fireEvent, render, screen } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { beforeEach, expect, test, vi } from 'vitest';
import { AppProvider } from '../../context/AppContext';
import AppLayout, { TIME_OPTIONS } from '../AppLayout';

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

test('topbar time selector defaults to the 24h range', () => {
  renderLogsLayout();
  expect(screen.getByText('最近24小时')).toBeInTheDocument();
  expect(screen.queryByText('最近6小时')).not.toBeInTheDocument();
});
