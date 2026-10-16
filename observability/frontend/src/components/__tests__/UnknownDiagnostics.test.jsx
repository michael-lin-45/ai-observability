import React from 'react';
import { render, screen, fireEvent, cleanup, waitFor, act } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import SourceGovernancePanel from '../SourceGovernancePanel';

const state = vi.hoisted(() => ({ auth: null, scope: { ready: false, scope: { refreshScope: () => {} } } }));
const api = vi.hoisted(() => ({ fetchSourceCapabilities: vi.fn(), fetchMetricRejections: vi.fn(), fetchUnknownObservations: vi.fn() }));
vi.mock('../../api/client', () => api);
vi.mock('../../security/AuthContext', () => ({ useAuth: () => state.auth }));
vi.mock('../../hooks/useScopedQuery', () => ({ useScopedQuery: () => state.scope, fetchWithScopeValidation: vi.fn() }));
const payload = { scope: 'UNATTRIBUTED_ONLY', snapshot: 'PERSISTED_ONLY', summary: {
  span_count: 26, log_count: 4, rejection_rows: 3, rejection_attempts: 35 }, top: [
  { source_name: 'openjiuwen.trace.id', reason: 'UNCLASSIFIED_KEY', count: 25, first_seen_at: '2026-10-14T02:50:44Z', last_seen_at: '2026-10-14T03:52:16Z' },
] };
beforeEach(() => {
  Object.values(api).forEach(fn => fn.mockReset());
  state.auth = { status: 'authenticated', user: { id: 1, authVersion: 1 }, permissions: ['OBS_ADMIN_DIAGNOSTICS'] };
  api.fetchUnknownObservations.mockResolvedValue(payload);
});
afterEach(cleanup);
function toggle(details, open) {
  details.open = open;
  fireEvent(details, new Event('toggle'));
}

test('independent diagnostic area lazily reads persisted aggregates without a business scope', async () => {
  render(<SourceGovernancePanel />);
  expect(api.fetchUnknownObservations).not.toHaveBeenCalled();
  toggle(screen.getByTestId('unknown-diagnostics'), true);
  expect(await screen.findByText('openjiuwen.trace.id')).toBeVisible();
  expect(screen.getByText('未分类属性键')).toBeVisible();
  expect(screen.getByText(/Span：26/)).toBeVisible();
  expect(screen.getByText(/仅持久快照/)).toBeVisible();
  expect(api.fetchUnknownObservations).toHaveBeenCalledWith({ signal: expect.any(AbortSignal) });
  expect(api.fetchSourceCapabilities).not.toHaveBeenCalled();
  expect(api.fetchMetricRejections).not.toHaveBeenCalled();
});

test('ordinary or anonymous user never sees the region and issues no UNKNOWN request', () => {
  state.auth.permissions = ['OBS_TRACE_READ'];
  const view = render(<SourceGovernancePanel />);
  expect(screen.queryByTestId('unknown-diagnostics')).toBeNull();
  state.auth.permissions = ['OBS_ADMIN_DIAGNOSTICS']; state.auth.status = 'anonymous';
  view.rerender(<SourceGovernancePanel />);
  expect(screen.queryByTestId('unknown-diagnostics')).toBeNull();
  expect(api.fetchUnknownObservations).not.toHaveBeenCalled();
});

test('revocation aborts the request and a late successful response cannot reappear', async () => {
  let finish;
  api.fetchUnknownObservations.mockImplementation(() => new Promise(resolve => { finish = resolve; }));
  const view = render(<SourceGovernancePanel />);
  toggle(screen.getByTestId('unknown-diagnostics'), true);
  await waitFor(() => expect(api.fetchUnknownObservations).toHaveBeenCalledTimes(1));
  const signal = api.fetchUnknownObservations.mock.calls[0][0].signal;
  state.auth.permissions = [];
  view.rerender(<SourceGovernancePanel />);
  await act(async () => finish(payload));
  expect(signal.aborted).toBe(true);
  expect(screen.queryByText('openjiuwen.trace.id')).toBeNull();
});

test('failed or malformed snapshot is unavailable not a healthy zero, closing and reopening retries', async () => {
  api.fetchUnknownObservations.mockRejectedValueOnce(new Error('network unavailable')).mockResolvedValueOnce({});
  render(<SourceGovernancePanel />);
  const details = screen.getByTestId('unknown-diagnostics');
  toggle(details, true);
  expect(await screen.findByRole('alert')).toHaveTextContent('诊断暂不可用');
  expect(screen.queryByText(/没有持久/)).toBeNull();
  toggle(details, false);
  toggle(details, true);
  await waitFor(() => expect(api.fetchUnknownObservations).toHaveBeenCalledTimes(2));
  expect(await screen.findByRole('alert')).toHaveTextContent('诊断暂不可用');
});
