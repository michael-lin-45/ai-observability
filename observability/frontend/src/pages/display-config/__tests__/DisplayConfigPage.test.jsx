import React from 'react';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { beforeEach, describe, expect, test, vi } from 'vitest';
import DisplayConfigPage from '../DisplayConfigPage';

const { fetchMetricCatalog, save } = vi.hoisted(() => ({
  fetchMetricCatalog: vi.fn(),
  save: vi.fn(),
}));

const CONFIG = {
  schemaVersion: 1,
  version: 3,
  dashboard: {
    zones: [
      {
        id: 'diagnosis', kind: 'diagnosis', name: '诊断摘要', letter: null, hidden: false,
        cards: [
          { id: 'diag-a', title: '性能瓶颈', primary: { expr: 'RUN-003' }, secondary: [] },
          { id: 'diag-b', title: '交互深度', primary: { expr: 'USG-003' }, secondary: [] },
        ],
      },
      {
        id: 'A', kind: 'kpi', name: '系统健康', letter: 'A', hidden: false,
        cards: [{ id: 'a-uv', title: '访问用户量', primary: { expr: 'USG-001' }, secondary: [] }],
      },
    ],
  },
  monitor: { hiddenMetricIds: [], moduleOrderByDimension: {}, metricOrderByModule: {} },
};

const CATALOG = [
  { metricId: 'USG-001', displayName: '访问用户', dimension: 'D1', dimensionName: '使用', subDimension: '访问', status: 'AVAILABLE' },
  { metricId: 'USG-002', displayName: '页面访问', dimension: 'D1', dimensionName: '使用', subDimension: '访问', status: 'AVAILABLE' },
  { metricId: 'USG-009', displayName: '七日留存', dimension: 'D1', dimensionName: '使用', subDimension: '留存', status: 'WAITING_SOURCE' },
];

vi.mock('../../../api/client', () => ({ fetchMetricCatalog }));
vi.mock('../DisplayConfigContext', () => ({
  useDisplayConfig: () => ({ config: CONFIG, save }),
}));

beforeEach(() => {
  vi.clearAllMocks();
  fetchMetricCatalog.mockResolvedValue({ metrics: CATALOG });
});

describe('dashboard ordering controls', () => {
  test('moves modules and cards while disabling boundary actions', async () => {
    fetchMetricCatalog.mockReturnValue(new Promise(() => {}));
    render(<DisplayConfigPage />);

    expect(screen.getByRole('button', { name: '上移模块 诊断摘要' })).toBeDisabled();
    fireEvent.click(screen.getByRole('button', { name: '上移模块 系统健康' }));
    expect(screen.getByTestId('dashboard-zone-A').compareDocumentPosition(
      screen.getByTestId('dashboard-zone-diagnosis'),
    ) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();

    fireEvent.click(screen.getByRole('button', { name: '下移指标 性能瓶颈' }));
    expect(screen.getByTestId('dashboard-card-diag-b').compareDocumentPosition(
      screen.getByTestId('dashboard-card-diag-a'),
    ) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    expect(screen.getByRole('button', { name: '下移指标 性能瓶颈' })).toBeDisabled();
  });
});

describe('metric monitor ordering controls', () => {
  test('moving a metric does not toggle its visibility checkbox', async () => {
    render(<DisplayConfigPage />);
    fireEvent.click(screen.getByRole('tab', { name: '指标监控' }));

    const checkbox = await screen.findByRole('checkbox', { name: /USG-001/ });
    expect(checkbox).toBeChecked();
    fireEvent.click(screen.getByRole('button', { name: '下移指标 USG-001' }));

    expect(checkbox).toBeChecked();
  });

  test('moves second-level modules and disables ordering while search filters siblings', async () => {
    render(<DisplayConfigPage />);
    fireEvent.click(screen.getByRole('tab', { name: '指标监控' }));

    await screen.findByText('七日留存');
    fireEvent.click(screen.getByRole('button', { name: '上移二级模块 D1 留存' }));
    expect(screen.getByTestId('monitor-module-D1::留存').compareDocumentPosition(
      screen.getByTestId('monitor-module-D1::访问'),
    ) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();

    fireEvent.change(screen.getByPlaceholderText('搜索 ID / 名称'), { target: { value: '访问' } });
    await waitFor(() => expect(screen.getByRole('button', { name: '下移指标 USG-001' })).toBeDisabled());
    expect(screen.getByRole('button', { name: '下移二级模块 D1 访问' })).toBeDisabled();
  });
});
