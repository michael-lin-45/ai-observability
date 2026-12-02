import { renderHook, waitFor } from '@testing-library/react';
import { beforeEach, expect, test, vi } from 'vitest';
import useMetricMonitorData from '../useMetricMonitorData';

vi.mock('../../../api/client', () => ({
  fetchMetricCatalog: vi.fn(),
  fetchMetricBatch: vi.fn(),
}));

import { fetchMetricBatch, fetchMetricCatalog } from '../../../api/client';

beforeEach(() => {
  vi.clearAllMocks();
  fetchMetricCatalog.mockResolvedValue({
    catalogVersion: 'v1',
    metrics: [{
      metricId: 'USG-002',
      displayName: 'PV',
      status: 'AVAILABLE',
    }],
  });
  fetchMetricBatch.mockResolvedValue({
    'USG-002': { metricId: 'USG-002', points: [], status: 'FRESH' },
  });
});

test('re-queries the batch when global-refresh is dispatched', async () => {
  renderHook(() => useMetricMonitorData('6h'));

  await waitFor(() => expect(fetchMetricBatch).toHaveBeenCalledTimes(1));

  window.dispatchEvent(new CustomEvent('global-refresh'));

  await waitFor(() => expect(fetchMetricBatch).toHaveBeenCalledTimes(2));
});

test('retains a linked evidence window when the global clock refreshes and releases it on request', async () => {
  const fixedWindow = { from: '2026-12-01T11:55:00.000Z', to: '2026-12-01T12:55:00.000Z', step: '5m' };
  const { rerender } = renderHook(({ window }) => useMetricMonitorData('24h', window), {
    initialProps: { window: fixedWindow },
  });

  await waitFor(() => expect(fetchMetricBatch).toHaveBeenCalledTimes(1));
  expect(fetchMetricBatch.mock.calls[0][0]).toMatchObject(fixedWindow);

  window.dispatchEvent(new CustomEvent('global-refresh'));
  await waitFor(() => expect(fetchMetricBatch).toHaveBeenCalledTimes(2));
  expect(fetchMetricBatch.mock.calls[1][0]).toMatchObject(fixedWindow);

  rerender({ window: null });
  await waitFor(() => expect(fetchMetricBatch).toHaveBeenCalledTimes(3));
  const moving = fetchMetricBatch.mock.calls[2][0];
  expect(Date.parse(moving.to) - Date.parse(moving.from)).toBe(24 * 60 * 60 * 1000);
});
