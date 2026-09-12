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
