import React, { useState } from 'react';
import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { beforeEach, expect, test, vi } from 'vitest';
import TraceExplorerPage from '../TraceExplorerPage';
import { dispatchGlobalRefresh } from '../../lib/pageRefresh';

const api = vi.hoisted(() => ({ fetchTraces: vi.fn(), fetchTraceDetail: vi.fn() }));
const scope = vi.hoisted(() => ({ value: null }));
vi.mock('../../api/client', () => api);
vi.mock('../../utils/nav', () => ({ on: () => () => {}, sw: vi.fn() }));
vi.mock('../../context/SystemScopeContext', () => ({ useSystemScope: () => scope.value }));
vi.mock('../../components/TraceTable', () => ({ default: () => <div>Trace list</div> }));
vi.mock('../../components/trace-detail/TraceDetailDrawer', () => ({
  default: ({ visible, trace, onClose, graphExportAccess }) => {
    const [tab, setTab] = useState('waterfall');
    return visible && trace ? (
      <div role="dialog" aria-label="Trace detail">
        <span>{trace.traceId}</span>
        <span>{trace.spanTree.length} spans</span>
        <button onClick={() => setTab('graph')}>Graph view</button>
        <span>{tab}</span>
        <button onClick={onClose}>Close detail</button>
        <button onClick={() => { void graphExportAccess?.revalidate(new AbortController().signal); }}>Verify export</button>
      </div>
    ) : null;
  },
}));

function detail(count = 1, systems = ['bank']) {
  return { traceId: 'late-trace', systemKey: systems[0], systemKeys: systems,
    spanTree: Array.from({ length: count }, (_, index) => ({ spanId: String(index) })) };
}

beforeEach(() => {
  scope.value = { mode: 'all', generation: 1, readableSystemKeys: ['bank'],
    isLegacy: false, refreshScope: vi.fn() };
  api.fetchTraces.mockReset().mockResolvedValue({
    data: { content: [], totalElements: 0 }, meta: { appliedSystems: ['bank'] },
  });
  api.fetchTraceDetail.mockReset().mockResolvedValue(detail());
  window.history.replaceState(null, '', '/trace?traceId=late-trace&systemKey=bank');
});

test('the existing global refresh retries an initially missing deep-linked detail', async () => {
  api.fetchTraceDetail.mockRejectedValueOnce({ response: { status: 404 } });
  render(<TraceExplorerPage />);
  await screen.findByText(/链路不存在或无权访问/);
  act(dispatchGlobalRefresh);
  await waitFor(() => expect(api.fetchTraceDetail).toHaveBeenCalledTimes(2));
  expect(await screen.findByRole('dialog', { name: 'Trace detail' })).toHaveTextContent('late-trace');
});

test('refresh displays newly arrived spans without resetting the open view', async () => {
  api.fetchTraceDetail.mockResolvedValueOnce(detail(1)).mockResolvedValueOnce(detail(3));
  render(<TraceExplorerPage />);
  await screen.findByRole('dialog');
  fireEvent.click(screen.getByRole('button', { name: 'Graph view' }));
  act(dispatchGlobalRefresh);
  await screen.findByText('3 spans');
  expect(screen.getByRole('dialog')).toHaveTextContent('graph');
});

test('closing during a refresh aborts the request and discards its late result', async () => {
  let complete;
  api.fetchTraceDetail.mockResolvedValueOnce(detail()).mockImplementationOnce(() => new Promise((resolve) => {
    complete = resolve;
  }));
  render(<TraceExplorerPage />);
  await screen.findByRole('dialog');
  act(dispatchGlobalRefresh);
  await waitFor(() => expect(api.fetchTraceDetail).toHaveBeenCalledTimes(2));
  const signal = api.fetchTraceDetail.mock.calls[1][1].signal;
  fireEvent.click(screen.getByRole('button', { name: 'Close detail' }));
  expect(signal.aborted).toBe(true);
  await act(async () => complete(detail(3)));
  expect(screen.queryByRole('dialog')).toBeNull();
  const listRequests = api.fetchTraces.mock.calls.length;
  act(dispatchGlobalRefresh);
  await waitFor(() => expect(api.fetchTraces).toHaveBeenCalledTimes(listRequests + 1));
  expect(api.fetchTraceDetail).toHaveBeenCalledTimes(2);
});

test('a refreshed detail with a different actual system clears the open drawer', async () => {
  api.fetchTraceDetail.mockResolvedValueOnce(detail()).mockResolvedValueOnce(detail(2, ['other']));
  render(<TraceExplorerPage />);
  await screen.findByRole('dialog');
  act(dispatchGlobalRefresh);
  await screen.findByText(/链路不存在或无权访问/);
  expect(screen.queryByRole('dialog')).toBeNull();
});

test('scope revocation cancels refresh and prevents later events from reusing its target', async () => {
  let complete;
  api.fetchTraceDetail.mockResolvedValueOnce(detail()).mockImplementationOnce(() => new Promise((resolve) => {
    complete = resolve;
  }));
  const view = render(<TraceExplorerPage />);
  await screen.findByRole('dialog');
  act(dispatchGlobalRefresh);
  await waitFor(() => expect(api.fetchTraceDetail).toHaveBeenCalledTimes(2));
  const signal = api.fetchTraceDetail.mock.calls[1][1].signal;
  scope.value = { ...scope.value, mode: 'none', generation: 2, readableSystemKeys: [] };
  view.rerender(<TraceExplorerPage />);
  expect(signal.aborted).toBe(true);
  await act(async () => complete(detail(3)));
  act(dispatchGlobalRefresh);
  expect(screen.queryByRole('dialog')).toBeNull();
  expect(api.fetchTraceDetail).toHaveBeenCalledTimes(2);
});

test('removes an open trace on a new authorization generation even when the list remains ready', async () => {
  const view = render(<TraceExplorerPage />);
  await screen.findByRole('dialog');
  api.fetchTraces.mockResolvedValue({ data: { content: [], totalElements: 0 }, meta: { appliedSystems: ['other'] } });
  scope.value = { ...scope.value, generation: 2, readableSystemKeys: ['other'] };
  view.rerender(<TraceExplorerPage />);
  expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
});

test('export re-reads the opened object in its original scope and closes the drawer on denial', async () => {
  api.fetchTraceDetail.mockResolvedValueOnce(detail()).mockRejectedValueOnce({ response: { status: 404 } });
  render(<TraceExplorerPage />);
  fireEvent.click(await screen.findByRole('button', { name: 'Verify export' }));
  await waitFor(() => expect(api.fetchTraceDetail).toHaveBeenCalledTimes(2));
  expect(api.fetchTraceDetail.mock.calls[1]).toEqual([
    'late-trace', { signal: expect.any(AbortSignal), systemKey: 'bank' },
  ]);
  await screen.findByText(/链路不存在或无权访问/);
  expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
});

test('a successful response for a narrower trace cannot authorize the old multi-system image', async () => {
  window.history.replaceState(null, '', '/trace?traceId=late-trace');
  scope.value = { ...scope.value, readableSystemKeys: ['bank', 'other'] };
  api.fetchTraces.mockResolvedValue({ data: { content: [], totalElements: 0 }, meta: { appliedSystems: ['bank', 'other'] } });
  api.fetchTraceDetail.mockResolvedValueOnce(detail(1, ['bank', 'other'])).mockResolvedValueOnce(detail(1, ['bank']));
  render(<TraceExplorerPage />);
  fireEvent.click(await screen.findByRole('button', { name: 'Verify export' }));
  await screen.findByText(/链路不存在或无权访问/);
  expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
});

test('overlapping global refresh events share the existing in-flight guard', async () => {
  let complete;
  api.fetchTraceDetail.mockResolvedValueOnce(detail()).mockImplementationOnce(() => new Promise((resolve) => {
    complete = resolve;
  }));
  render(<TraceExplorerPage />);
  await screen.findByRole('dialog');
  act(dispatchGlobalRefresh);
  await waitFor(() => expect(api.fetchTraceDetail).toHaveBeenCalledTimes(2));
  act(dispatchGlobalRefresh);
  expect(api.fetchTraceDetail).toHaveBeenCalledTimes(2);
  await act(async () => complete(detail(2)));
  await screen.findByText('2 spans');
});

test('ordinary list refresh has no detail request', async () => {
  window.history.replaceState(null, '', '/trace');
  render(<TraceExplorerPage />);
  await waitFor(() => expect(api.fetchTraces).toHaveBeenCalledTimes(1));
  act(dispatchGlobalRefresh);
  await waitFor(() => expect(api.fetchTraces).toHaveBeenCalledTimes(2));
  expect(api.fetchTraceDetail).not.toHaveBeenCalled();
});

test('refresh reuses an identical list request that is already loading the first page', async () => {
  window.history.replaceState(null, '', '/trace');
  let complete;
  api.fetchTraces.mockImplementationOnce(() => new Promise((resolve) => {
    complete = resolve;
  }));
  render(<TraceExplorerPage />);
  await waitFor(() => expect(api.fetchTraces).toHaveBeenCalledTimes(1));
  const [{ signal }] = api.fetchTraces.mock.calls[0];

  act(dispatchGlobalRefresh);
  expect(api.fetchTraces).toHaveBeenCalledTimes(1);
  expect(signal.aborted).toBe(false);
  expect(api.fetchTraceDetail).not.toHaveBeenCalled();

  await act(async () => complete({
    data: { content: [], totalElements: 0 },
    meta: { appliedSystems: ['bank'] },
  }));
  act(dispatchGlobalRefresh);
  await waitFor(() => expect(api.fetchTraces).toHaveBeenCalledTimes(2));
});

test('a changed query or authorization generation supersedes the pending list request', async () => {
  window.history.replaceState(null, '', '/trace');
  const pending = [];
  api.fetchTraces.mockImplementation(() => new Promise(resolve => pending.push(resolve)));
  const view = render(<TraceExplorerPage />);
  await waitFor(() => expect(api.fetchTraces).toHaveBeenCalledTimes(1));
  fireEvent.change(screen.getByPlaceholderText('user.id'), { target: { value: 'another-user' } });
  fireEvent.click(screen.getByRole('button', { name: '查询' }));
  await waitFor(() => expect(api.fetchTraces).toHaveBeenCalledTimes(2));
  expect(api.fetchTraces.mock.calls[0][0].signal.aborted).toBe(true);
  expect(api.fetchTraces.mock.calls[1][0].userId).toBe('another-user');

  scope.value = { ...scope.value, generation: 2 };
  view.rerender(<TraceExplorerPage />);
  await waitFor(() => expect(api.fetchTraces).toHaveBeenCalledTimes(3));
  expect(api.fetchTraces.mock.calls[1][0].signal.aborted).toBe(true);
  expect(api.fetchTraces.mock.calls[2][0].signal.aborted).toBe(false);
  await act(async () => {
    for (const resolve of pending) {
      resolve({ data: { content: [], totalElements: 0 }, meta: { appliedSystems: ['bank'] } });
    }
  });
});
