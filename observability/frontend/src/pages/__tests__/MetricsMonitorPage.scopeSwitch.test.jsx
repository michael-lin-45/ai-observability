import React from 'react';
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, describe, expect, test, vi } from 'vitest';
import MetricsMonitorPage from '../MetricsMonitorPage';
import { AppProvider } from '../../context/AppContext';
import { SystemScopeContext, ALL_AUTHORIZED } from '../../context/SystemScopeContext';
import { fetchMetricBatch, fetchMetricCatalog } from '../../api/client';

vi.mock('../../hooks/useECharts', () => ({
  default: () => ({ chartRef: { current: null }, initChart: () => null, setOption: () => {} }),
}));

vi.mock('../../api/client', () => ({
  fetchMetricCatalog: vi.fn(),
  fetchMetricBatch: vi.fn(),
}));

vi.mock('../display-config/DisplayConfigContext', () => ({
  useDisplayConfig: () => ({ config: null }),
}));

afterEach(() => {
  cleanup();
  vi.clearAllMocks();
});

const AGT_002 = {
  metricId: 'AGT-002',
  canonicalMetricId: 'AGT-002',
  displayName: 'Agent 执行成功率',
  dimension: 'D3',
  subDimension: 'Agent Run',
  semanticType: 'RATIO',
  instrument: 'DERIVED',
  unit: '1',
  displayUnit: '%',
  status: 'AVAILABLE',
  implementationPriority: 'STANDARD',
  aggregation: 'Ratio',
  targetStatus: 'ACTIVE',
  warningThreshold: '97%',
  riskThreshold: '95%',
  direction: '↑越高越好',
  definition: '成功结束 Run 数除以已开始 Run 数。',
};

function ScopeHarness({ children }) {
  const [selectedSystemKey, setSelectedSystemKey] = React.useState(null);
  const [generation, setGeneration] = React.useState(1);
  const selectSystem = React.useCallback((key) => {
    setSelectedSystemKey(key === ALL_AUTHORIZED ? null : key);
    setGeneration((g) => g + 1);
    return true;
  }, []);
  const value = React.useMemo(() => ({
    mode: selectedSystemKey ? 'single' : 'all',
    selectedSystemKey,
    readableSystemKeys: ['sys-a', 'sys-b'],
    rollupSystemKeys: ['sys-a', 'sys-b'],
    systemDisplays: { 'sys-a': '系统 A', 'sys-b': '系统 B' },
    generation,
    selectSystem,
    refreshScope: async () => null,
    isLegacy: false,
  }), [selectedSystemKey, generation, selectSystem]);
  return (
    <AppProvider>
      <SystemScopeContext.Provider value={value}>{children}</SystemScopeContext.Provider>
    </AppProvider>
  );
}

describe('MetricsMonitorPage detail modal system scope switcher', () => {
  test('switches system scope inside detail modal and updates threshold status from RISK to OK', async () => {
    fetchMetricCatalog.mockResolvedValue({
      catalogVersion: 'v10-test',
      metrics: [AGT_002],
    });
    fetchMetricBatch.mockImplementation(async ({ systemKey }) => {
      if (systemKey === 'sys-a') {
        return {
          data: {
            'AGT-002': {
              metricId: 'AGT-002',
              status: 'FRESH',
              thresholdStatus: 'OK',
              source: 'settled-turn-push-v1',
              freshnessSeconds: 30,
              sourceUpdatedAt: '2026-12-14T09:00:00Z',
              points: [{ timestamp: '2026-12-14T09:00:00Z', value: 1.0, count: 20, systemKey: 'sys-a' }],
            },
          },
          meta: { applied_systems: ['sys-a'] },
        };
      }
      return {
        data: {
          'AGT-002': {
            metricId: 'AGT-002',
            status: 'FRESH',
            thresholdStatus: 'RISK',
            source: 'scoped-derived',
            freshnessSeconds: 30,
            sourceUpdatedAt: '2026-12-14T09:00:00Z',
            points: [
              { timestamp: '2026-12-14T09:00:00Z', value: 1.0, count: 20, systemKey: 'sys-a' },
              { timestamp: '2026-12-14T09:00:00Z', value: 0.8, count: 20, systemKey: 'sys-b' },
            ],
          },
        },
        meta: { applied_systems: ['sys-a', 'sys-b'] },
      };
    });

    render(
      <ScopeHarness>
        <MetricsMonitorPage />
      </ScopeHarness>,
    );

    const tile = await screen.findByTestId('metric-tile');
    await waitFor(() => expect(tile).toHaveTextContent('90.00'));
    fireEvent.click(tile);

    const modalBody = await screen.findByTestId('detail-modal-body');
    expect(within(modalBody).getByText('90.00')).toBeInTheDocument();
    expect(within(modalBody).getAllByText('RISK').length).toBeGreaterThan(0);

    const selectEl = screen.getByTestId('detail-modal-system-scope-select');
    const combobox = within(selectEl).getByRole('combobox');
    fireEvent.mouseDown(combobox);
    const optionA = await screen.findByTitle('系统 A');
    fireEvent.click(optionA);

    await waitFor(() => expect(within(screen.getByTestId('detail-modal-body')).getByText('100.00')).toBeInTheDocument());
    expect(within(screen.getByTestId('detail-modal-body')).getAllByText('OK').length).toBeGreaterThan(0);
    expect(fetchMetricBatch).toHaveBeenLastCalledWith(expect.objectContaining({ systemKey: 'sys-a' }));
  });
});
