import React from 'react';
import { render, screen, fireEvent, waitFor } from '@testing-library/react';
import { MemoryRouter, useLocation } from 'react-router-dom';
import { beforeEach, expect, test, vi } from 'vitest';
const auth = vi.hoisted(() => ({ value: null }));
vi.mock('../../api/client', async (original) => ({ ...await original(), fetchLogs: vi.fn() }));
vi.mock('../../security/AuthContext', () => ({ useOptionalAuth: () => auth.value, useAuth: () => auth.value }));
import { fetchLogs } from '../../api/client';
import { SystemScopeProvider, useSystemScope } from '../../context/SystemScopeContext';
import { GLOBAL_REFRESH_EVENT } from '../../lib/pageRefresh';
import LogViewerPage from '../LogViewerPage';

function Location() { const location = useLocation(); return <output data-testid="location">{location.pathname + location.search + location.hash}</output>; }
function show(rows) {
  fetchLogs.mockResolvedValue({ content: rows, totalElements: rows.length, applied_systems: ['a', 'b'] });
  return render(<SystemScopeProvider><MemoryRouter initialEntries={['/logs']}><LogViewerPage /><Location /></MemoryRouter></SystemScopeProvider>);
}
beforeEach(() => {
  vi.clearAllMocks();
  auth.value = { user: { id: 'log-viewer', readableSystemKeys: ['a', 'b'], systemScopeRevision: 'r1' }, refreshMe: vi.fn() };
});

test('a persisted row ID cannot establish the source event sequence', async () => {
  show([{ id: 83, level: 'INFO', message: 'no-sequence', systemKey: 'a' }]);
  expect(await screen.findByLabelText('日志记录 ID 83')).toHaveTextContent('#83');
  expect(screen.getByText('当前列表未提供来源事件序号，无法逐条核验源事件。')).toBeInTheDocument();
});

test('an empty result has no missing sequence notice', async () => {
  show([]);
  await screen.findByText('暂无日志数据');
  expect(screen.queryByText(/未提供来源事件序号/)).not.toBeInTheDocument();
});

test('identical logs display their own persisted row IDs without inventing missing ones', async () => {
  const same = { timestamp: '2025-10-09T08:53:20.000Z', level: 'INFO', message: 'same-body', systemKey: 'a' };
  show([{ ...same, id: 41 }, { ...same, id: 42 }, same]);
  expect(await screen.findAllByText(/same-body/)).toHaveLength(3);
  expect(screen.getByLabelText('日志记录 ID 41')).toHaveTextContent('#41');
  expect(screen.getByLabelText('日志记录 ID 42')).toHaveTextContent('#42');
  expect(screen.getAllByLabelText(/^日志记录 ID /)).toHaveLength(2);
  expect(screen.queryByRole('button', { name: /查看Trace/ })).not.toBeInTheDocument();
});

test('log Trace navigation preserves the row identity in a merged scope', async () => {
  show([{ id: 1, message: 'row-b', systemKey: 'b', traceId: 'trace/with?chars' }]);
  fireEvent.click(await screen.findByRole('button', { name: '查看Trace trace/with?chars' }));
  expect(screen.getByTestId('location')).toHaveTextContent('/trace?traceId=trace%2Fwith%3Fchars&systemKey=b');
});

test('log Trace navigation selects the span carried by the log row', async () => {
  show([{ id: 6, message: 'tool log', systemKey: 'b', traceId: 'trace/with?chars', spanId: 'child/span' }]);
  fireEvent.click(await screen.findByRole('button', { name: '查看Trace trace/with?chars' }));
  expect(screen.getByTestId('location')).toHaveTextContent('/trace?systemKey=b#trace=trace%2Fwith%3Fchars&view=wf&sel=child%2Fspan');
});

test('direct replay navigation keeps all three identities, never just the shared session id', async () => {
  show([{ id: 2, message: 'row-b', systemKey: 'b', producer: 'producer&b', sessionId: 'shared/session' }]);
  fireEvent.click(await screen.findByRole('button', { name: '查看会话 shared/session' }));
  expect(screen.getByTestId('location')).toHaveTextContent('/session?sessionId=shared%2Fsession&systemKey=b&producer=producer%26b');
});

test('missing producer or system never manufactures replay identity from the selected scope', async () => {
  show([{ id: 3, message: 'no-producer', systemKey: 'a', sessionId: 'shared' }, { id: 4, message: 'no-system', producer: 'p', sessionId: 'shared', traceId: 't' }]);
  await screen.findByText(/no-producer/);
  expect(screen.queryByRole('button', { name: /查看会话/ })).not.toBeInTheDocument();
  expect(screen.queryByRole('button', { name: /查看Trace/ })).not.toBeInTheDocument();
});

test('unknown vendor code is visible without an INFO or 200 success inference', async () => {
  show([{ id: 5, message: 'vendor-log', systemKey: 'a', level: 'INFO', responseCode: 'vendor-X42', responseCodeStatus: 'UNKNOWN' }]);
  expect(await screen.findByLabelText('响应码状态 UNKNOWN')).toHaveTextContent('未知');
  expect(screen.getByLabelText('响应码状态 UNKNOWN')).toHaveTextContent('vendor-X42');
  expect(screen.queryByText(/成功|失败/)).not.toBeInTheDocument();
});

test('changing the log scope restarts pagination and drops the previous total while loading', async () => {
  function SelectSystem() {
    const { selectSystem } = useSystemScope();
    return <button type="button" onClick={() => selectSystem('b')}>选择系统 B</button>;
  }
  let resolveSystemB;
  const systemB = new Promise(resolve => { resolveSystemB = resolve; });
  fetchLogs.mockImplementation(({ systemKey, page }) => {
    if (systemKey === 'b') return systemB;
    return Promise.resolve({ content: [{ id: page + 1, message: `combined page ${page + 1}`, systemKey: 'a' }],
      totalElements: 101, applied_systems: ['a', 'b'] });
  });
  render(<SystemScopeProvider><MemoryRouter initialEntries={['/logs']}>
    <SelectSystem /><LogViewerPage />
  </MemoryRouter></SystemScopeProvider>);

  fireEvent.click(await screen.findByRole('button', { name: '下一页' }));
  await screen.findByText(/combined page 2/);
  expect(fetchLogs).toHaveBeenLastCalledWith(expect.objectContaining({ page: 1 }));

  fireEvent.click(screen.getByRole('button', { name: '选择系统 B' }));
  await waitFor(() => expect(fetchLogs).toHaveBeenLastCalledWith(expect.objectContaining({ systemKey: 'b', page: 0 })));
  expect(screen.queryByText('共 101 条')).not.toBeInTheDocument();
  expect(screen.queryByText('共 0 条')).not.toBeInTheDocument();
  expect(screen.queryByRole('button', { name: '下一页' })).not.toBeInTheDocument();
  resolveSystemB({ content: [{ id: 3, message: 'system B row', systemKey: 'b' }],
    totalElements: 1, applied_systems: ['b'] });
  await screen.findByText(/system B row/);
  expect(screen.getByText('共 1 条')).toBeInTheDocument();
  expect(screen.queryByText(/combined page/)).not.toBeInTheDocument();
});

test('refresh and paging keep the submitted Trace ID while the search field is edited', async () => {
  fetchLogs.mockImplementation(({ traceId, page }) => Promise.resolve({
    content: [{ id: page + 1, message: `page ${page} for ${traceId || 'all'}`, systemKey: 'a' }],
    totalElements: 101, applied_systems: ['a', 'b'],
  }));
  render(<SystemScopeProvider><MemoryRouter><LogViewerPage /></MemoryRouter></SystemScopeProvider>);

  await screen.findByText(/page 0 for all/);
  const traceField = screen.getByPlaceholderText('trace.id');
  fireEvent.change(traceField, { target: { value: 'submitted' } });
  fireEvent.click(screen.getByRole('button', { name: '查询' }));
  await screen.findByText(/page 0 for submitted/);

  fireEvent.change(traceField, { target: { value: 'draft' } });
  const callsBeforeRefresh = fetchLogs.mock.calls.length;
  fireEvent(window, new CustomEvent(GLOBAL_REFRESH_EVENT));
  expect(fetchLogs).toHaveBeenCalledTimes(callsBeforeRefresh + 1);
  await waitFor(() => expect(fetchLogs).toHaveBeenLastCalledWith(expect.objectContaining({ traceId: 'submitted', page: 0 })));
  await screen.findByText(/page 0 for submitted/);
  fireEvent.click(screen.getByRole('button', { name: '下一页' }));
  await screen.findByText(/page 1 for submitted/);
  expect(fetchLogs).toHaveBeenLastCalledWith(expect.objectContaining({ traceId: 'submitted', page: 1 }));
  expect(traceField).toHaveValue('draft');
});

test('submitting a new Trace ID hides the previous result and pagination until its response arrives', async () => {
  let resolveSearch;
  const result = new Promise(resolve => { resolveSearch = resolve; });
  fetchLogs.mockImplementation(({ traceId }) => traceId ? result : Promise.resolve({
    content: [{ id: 1, message: 'previous rows', systemKey: 'a' }],
    totalElements: 101, applied_systems: ['a', 'b'],
  }));
  render(<SystemScopeProvider><MemoryRouter><LogViewerPage /></MemoryRouter></SystemScopeProvider>);
  await screen.findByText(/previous rows/);
  fireEvent.change(screen.getByPlaceholderText('trace.id'), { target: { value: 'new-trace' } });
  fireEvent.click(screen.getByRole('button', { name: '查询' }));

  expect(fetchLogs).toHaveBeenLastCalledWith(expect.objectContaining({ traceId: 'new-trace', page: 0 }));
  expect(screen.queryByText('共 101 条')).not.toBeInTheDocument();
  expect(screen.queryByRole('button', { name: '下一页' })).not.toBeInTheDocument();
  resolveSearch({ content: [], totalElements: 0, applied_systems: ['a', 'b'] });
  expect(await screen.findByText('暂无日志数据')).toBeInTheDocument();
  expect(screen.getByText('共 0 条')).toBeInTheDocument();
});

test('navigating with ?traceId= pre-fills trace.id and queries filtered logs', async () => {
  fetchLogs.mockResolvedValue({
    content: [{ id: 9, message: 'failed timeout', systemKey: 'a', level: 'ERROR', traceId: 'trace-fail-9' }],
    totalElements: 1,
    applied_systems: ['a', 'b'],
  });
  render(
    <SystemScopeProvider>
      <MemoryRouter initialEntries={['/logs?traceId=trace-fail-9']}>
        <LogViewerPage />
      </MemoryRouter>
    </SystemScopeProvider>,
  );
  await waitFor(() => expect(fetchLogs).toHaveBeenCalledWith(expect.objectContaining({ traceId: 'trace-fail-9', page: 0 })));
  expect(screen.getByPlaceholderText('trace.id')).toHaveValue('trace-fail-9');
  expect(await screen.findByText(/failed timeout/)).toBeInTheDocument();
});
