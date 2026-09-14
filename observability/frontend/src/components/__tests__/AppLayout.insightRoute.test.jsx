import React from 'react';
import { beforeEach, expect, test, vi } from 'vitest';
import { render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { AppProvider } from '../../context/AppContext';
import { setObsAiInsightsEnabled } from '../../lib/obsSettings';
import AppLayout from '../AppLayout';

const mocks = vi.hoisted(() => ({ fetchSettings: vi.fn() }));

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

  expect(await screen.findByTestId('ai-insights-page')).toBeInTheDocument();
});

test('关闭时 /insight 直链被拦回总览大屏', async () => {
  mocks.fetchSettings.mockResolvedValue({ aiInsightsEnabled: false });

  renderAt('/insight');

  expect(await screen.findByTestId('dashboard-page')).toBeInTheDocument();
  await waitFor(() => {
    expect(screen.queryByTestId('ai-insights-page')).toBeNull();
  });
});
