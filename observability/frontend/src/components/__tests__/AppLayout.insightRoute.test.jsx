import React from 'react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { act, cleanup, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { AppProvider } from '../../context/AppContext';
import { setObsAiInsightsEnabled } from '../../lib/obsSettings';
import { setObsDisplayOptions } from '../../hooks/useObsDisplayOption';
import AppLayout from '../AppLayout';

const mocks = vi.hoisted(() => ({ fetchSettings: vi.fn() }));
const LAZY_ROUTE_TARGET_TIMEOUT_MS = 10000;

function findRouteTarget(testId) {
  return screen.findByTestId(testId, {}, { timeout: LAZY_ROUTE_TARGET_TIMEOUT_MS });
}

vi.mock('../../api/client', async (importOriginal) => {
  const actual = await importOriginal();
  return {
    ...actual,
    fetchSettings: mocks.fetchSettings,
    // HealthBadge 会在挂载时探活 4 个数据源，这里给确定性成功响应，避免真实网络请求。
    fetchHealth: vi.fn().mockResolvedValue({ status: 'UP' }),
    fetchMetricBatch: vi.fn().mockResolvedValue([]),
    fetchStorageConfig: vi.fn().mockResolvedValue({ redisStatus: 'connected' }),
    fetchTraceHealth: vi.fn().mockResolvedValue({ status: 'UP' }),
  };
});

// 只关心路由归属，不加载两个重页面（DashboardPage 会拉全量指标 + echarts）。
vi.mock('../../pages/DashboardPage', () => ({ default: () => <div data-testid="dashboard-page" /> }));
vi.mock('../../pages/AIInsightsPage', () => ({ default: () => <div data-testid="ai-insights-page" /> }));

vi.mock('../SourceGovernancePanel', () => ({ default: () => <div data-testid="source-governance-panel" /> }));

afterEach(() => { cleanup(); setObsDisplayOptions(null); });

beforeEach(() => {
  setObsAiInsightsEnabled(true);
  mocks.fetchSettings.mockReset();
});

function renderAt(path) {
  return render(
    <MemoryRouter initialEntries={[path]}>
      <AppProvider>
        <AppLayout />
      </AppProvider>
    </MemoryRouter>,
  );
}

test('开启时 /insight 正常渲染 AI 洞察页', async () => {
  mocks.fetchSettings.mockResolvedValue({ aiInsightsEnabled: true });

  renderAt('/insight');

  expect(await findRouteTarget('ai-insights-page')).toBeInTheDocument();
});

test('关闭时 /insight 直链被拦回总览大屏', async () => {
  mocks.fetchSettings.mockResolvedValue({ aiInsightsEnabled: false });
  // AppLayout is intentionally rendered without AuthProvider here, so this
  // isolated compatibility path reads the module-level flag directly.
  setObsAiInsightsEnabled(false);

  renderAt('/insight');

  expect(await findRouteTarget('dashboard-page')).toBeInTheDocument();
  await waitFor(() => {
    expect(screen.queryByTestId('ai-insights-page')).toBeNull();
  });
});

test('全局来源与诊断面板默认隐藏，开启后跨页面显示', async () => {
  renderAt('/insight');
  expect(await findRouteTarget('ai-insights-page')).toBeInTheDocument();
  expect(screen.queryByTestId('source-governance-panel')).not.toBeInTheDocument();
  act(() => setObsDisplayOptions({ showDiagnostics: true }));
  expect(screen.getByTestId('source-governance-panel')).toBeInTheDocument();
});
