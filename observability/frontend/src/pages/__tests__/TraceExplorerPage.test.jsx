import React, { StrictMode } from 'react';
import { render, screen, waitFor } from '@testing-library/react';
import { beforeEach, expect, test, vi } from 'vitest';
import TraceExplorerPage from '../TraceExplorerPage';

const api = vi.hoisted(() => ({
  fetchTraces: vi.fn(),
  fetchTraceDetail: vi.fn(),
}));

vi.mock('../../api/client', () => api);
vi.mock('../../hooks/useGlobalRefresh', () => ({ default: () => {} }));
vi.mock('../../utils/nav', () => ({ on: () => () => {} }));
vi.mock('../../components/TraceTable', () => ({ default: () => <div data-testid="trace-table" /> }));
vi.mock('../../components/trace-detail/TraceDetailDrawer', () => ({
  default: ({ visible, trace }) => visible && trace ? <div data-testid="trace-drawer" /> : null,
}));

beforeEach(() => {
  api.fetchTraces.mockReset();
  api.fetchTraceDetail.mockReset();
  window.history.replaceState(null, '', '/trace?traceId=trace-1');
});

test('loads a deep-linked Trace detail without waiting for the list request', async () => {
  let resolveList;
  api.fetchTraces.mockImplementation(() => new Promise((resolve) => {
    resolveList = resolve;
  }));
  api.fetchTraceDetail.mockResolvedValue({ traceId: 'trace-1', spanTree: [] });

  render(<TraceExplorerPage />);

  await waitFor(() => expect(api.fetchTraces).toHaveBeenCalled());
  await waitFor(() => expect(api.fetchTraceDetail).toHaveBeenCalledWith('trace-1'), { timeout: 200 });

  resolveList({ content: [{ traceId: 'trace-1' }], totalElements: 1 });
  expect(await screen.findByTestId('trace-drawer')).toBeInTheDocument();
});

test('does not issue duplicate list requests during a StrictMode mount replay', async () => {
  window.history.replaceState(null, '', '/trace');
  api.fetchTraces.mockResolvedValue({ content: [], totalElements: 0 });

  render(
    <StrictMode>
      <TraceExplorerPage />
    </StrictMode>,
  );

  await waitFor(() => expect(api.fetchTraces).toHaveBeenCalled());
  expect(api.fetchTraces).toHaveBeenCalledTimes(1);
});
