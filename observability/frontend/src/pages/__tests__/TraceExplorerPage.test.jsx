import React, { StrictMode } from 'react';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { beforeEach, expect, test, vi } from 'vitest';
import TraceExplorerPage from '../TraceExplorerPage';

const api = vi.hoisted(() => ({
  fetchTraces: vi.fn(),
  fetchTraceDetail: vi.fn(),
}));
const sw = vi.hoisted(() => vi.fn());

vi.mock('../../api/client', () => api);
vi.mock('../../hooks/useGlobalRefresh', () => ({ default: () => {} }));
vi.mock('../../utils/nav', () => ({ on: () => () => {}, sw }));
vi.mock('../../components/TraceTable', () => ({
  default: ({ onViewDetail }) => (
    <div data-testid="trace-table">
      <button type="button" onClick={() => onViewDetail({ traceId: 'manual-trace' })}>
        打开 Trace
      </button>
    </div>
  ),
}));
vi.mock('../../components/trace-detail/TraceDetailDrawer', () => ({
  default: ({ visible, trace, onClose }) => visible && trace ? (
    <div data-testid="trace-drawer">
      <span>{trace.traceId}</span>
      <button type="button" onClick={onClose}>关闭 Trace</button>
    </div>
  ) : null,
}));

beforeEach(() => {
  api.fetchTraces.mockReset();
  api.fetchTraceDetail.mockReset();
  sw.mockReset();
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
  await waitFor(() => expect(api.fetchTraceDetail).toHaveBeenCalledWith(
    'trace-1', { signal: expect.any(AbortSignal), includeProcess: true },
  ), { timeout: 200 });

  resolveList({ content: [{ traceId: 'trace-1' }], totalElements: 1 });
  expect(await screen.findByTestId('trace-drawer')).toBeInTheDocument();
});

test('a same-page hash targeting another Trace replaces the open detail', async () => {
  window.history.replaceState(null, '', '/trace?systemKey=bank#trace=prepare&view=wf&sel=first');
  api.fetchTraces.mockResolvedValue({ content: [], totalElements: 0 });
  api.fetchTraceDetail.mockImplementation(async (traceId) => ({
    traceId, systemKey: 'bank', spanTree: [],
  }));
  render(<TraceExplorerPage />);
  expect(await screen.findByText('prepare')).toBeInTheDocument();

  window.history.replaceState(null, '', '/trace?systemKey=bank#trace=confirm&view=wf&sel=second');
  fireEvent(window, new HashChangeEvent('hashchange'));
  expect(await screen.findByText('confirm')).toBeInTheDocument();
  expect(screen.queryByText('prepare')).not.toBeInTheDocument();
  expect(api.fetchTraceDetail.mock.calls.map(([id]) => id)).toEqual(['prepare', 'confirm']);

  window.history.replaceState(null, '', '/trace?systemKey=bank#trace=confirm&view=graph&sel=third');
  fireEvent(window, new PopStateEvent('popstate'));
  expect(api.fetchTraceDetail).toHaveBeenCalledTimes(2);
});

test('a same-page deep link with mismatched source scope clears the old Trace', async () => {
  window.history.replaceState(null, '', '/trace?systemKey=bank#trace=prepare&view=wf');
  api.fetchTraces.mockResolvedValue({ content: [], totalElements: 0 });
  api.fetchTraceDetail.mockResolvedValueOnce({ traceId: 'prepare', systemKey: 'bank', spanTree: [] });
  api.fetchTraceDetail.mockResolvedValueOnce({ traceId: 'confirm', systemKey: 'foreign', spanTree: [] });
  render(<TraceExplorerPage />);
  expect(await screen.findByText('prepare')).toBeInTheDocument();

  window.history.replaceState(null, '', '/trace?systemKey=bank#trace=confirm&view=wf');
  fireEvent(window, new PopStateEvent('popstate'));
  expect(await screen.findByText(/链路不存在或无权访问/)).toBeInTheDocument();
  expect(screen.queryByTestId('trace-drawer')).not.toBeInTheDocument();
});

test('closing a deep-linked Trace clears its transient traceId filter and reloads the list', async () => {
  api.fetchTraces
    .mockResolvedValueOnce({ content: [{ traceId: 'trace-1' }], totalElements: 1 })
    .mockResolvedValueOnce({ content: [{ traceId: 'trace-2' }], totalElements: 1 });
  api.fetchTraceDetail.mockResolvedValue({ traceId: 'trace-1', spanTree: [] });

  render(<TraceExplorerPage />);

  await screen.findByTestId('trace-drawer');
  fireEvent.click(screen.getByRole('button', { name: '关闭 Trace' }));

  await waitFor(() => expect(api.fetchTraces).toHaveBeenCalledTimes(2));
  expect(api.fetchTraces.mock.calls[1][0]).toMatchObject({ traceId: '' });
  expect(window.location.search).toBe('');
  expect(screen.queryByTestId('trace-drawer')).toBeNull();
});

test('closing a Trace opened from Session Replay returns to that session detail', async () => {
  window.history.replaceState(
    null,
    '',
    '/trace?traceId=trace-1&returnTo=session&returnSessionId=session-1',
  );
  api.fetchTraces.mockResolvedValue({ content: [{ traceId: 'trace-1' }], totalElements: 1 });
  api.fetchTraceDetail.mockResolvedValue({ traceId: 'trace-1', spanTree: [] });

  render(<TraceExplorerPage />);

  await screen.findByTestId('trace-drawer');
  fireEvent.click(screen.getByRole('button', { name: '关闭 Trace' }));

  await waitFor(() => expect(sw).toHaveBeenCalledWith(
    '/session?restoreSessionId=session-1',
    { replace: true },
  ));
  expect(api.fetchTraces).toHaveBeenCalledTimes(1);
  expect(screen.queryByTestId('trace-drawer')).toBeNull();
});

test('preserves a Trace filter entered manually when closing its detail', async () => {
  window.history.replaceState(null, '', '/trace');
  api.fetchTraces.mockResolvedValue({ content: [{ traceId: 'manual-trace' }], totalElements: 1 });
  api.fetchTraceDetail.mockResolvedValue({ traceId: 'manual-trace', spanTree: [] });

  render(<TraceExplorerPage />);

  const traceFilter = await screen.findByPlaceholderText('trace.id');
  fireEvent.change(traceFilter, { target: { value: 'manual-trace' } });
  fireEvent.click(screen.getByRole('button', { name: '打开 Trace' }));
  await screen.findByTestId('trace-drawer');

  fireEvent.click(screen.getByRole('button', { name: '关闭 Trace' }));

  expect(screen.getByPlaceholderText('trace.id')).toHaveValue('manual-trace');
  expect(api.fetchTraces).toHaveBeenCalledTimes(1);
  expect(window.location.pathname).toBe('/trace');
  expect(window.location.search).toBe('');
});

test('StrictMode mount replay cancels the rehearsal request and leaves one active list query', async () => {
  window.history.replaceState(null, '', '/trace');
  api.fetchTraces.mockResolvedValue({ content: [], totalElements: 0 });

  render(
    <StrictMode>
      <TraceExplorerPage />
    </StrictMode>,
  );

  await waitFor(() => expect(api.fetchTraces).toHaveBeenCalled());
  expect(api.fetchTraces.mock.calls.filter(([params]) => !params.signal.aborted)).toHaveLength(1);
  await waitFor(() => expect(screen.queryByText('加载中...')).toBeNull());
});

test('keeps the current drawer mounted while loading the next authorized detail', async () => {
  let finish;
  api.fetchTraces.mockResolvedValue({ content: [], totalElements: 0 });
  api.fetchTraceDetail.mockResolvedValueOnce({ traceId: 'trace-1', spanTree: [] })
    .mockImplementationOnce(() => new Promise(resolve => { finish = resolve; }));
  render(<TraceExplorerPage />);
  const drawer = await screen.findByTestId('trace-drawer');
  fireEvent.click(screen.getByText('打开 Trace'));
  expect(screen.getByTestId('trace-drawer')).toBe(drawer);
  expect(drawer).toHaveTextContent('trace-1');
  finish({ traceId: 'manual-trace', spanTree: [] });
  await waitFor(() => expect(drawer).toHaveTextContent('manual-trace'));
  expect(screen.getByTestId('trace-drawer')).toBe(drawer);
});
