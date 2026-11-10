import React from 'react';
import { render, screen, fireEvent } from '@testing-library/react';
import { MemoryRouter, useLocation } from 'react-router-dom';
import { beforeEach, expect, test, vi } from 'vitest';
const auth = vi.hoisted(() => ({ value: null }));
vi.mock('../../api/client', async (original) => ({ ...await original(), fetchLogs: vi.fn() }));
vi.mock('../../security/AuthContext', () => ({ useOptionalAuth: () => auth.value, useAuth: () => auth.value }));
import { fetchLogs } from '../../api/client';
import { SystemScopeProvider } from '../../context/SystemScopeContext';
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
