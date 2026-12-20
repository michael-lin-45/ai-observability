import React from 'react';
import { render, screen, waitFor, fireEvent, cleanup } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';

const state = vi.hoisted(() => ({ auth: null, scope: null }));
const api = vi.hoisted(() => ({ fetchNativeToolSource: vi.fn() }));
vi.mock('../../api/client', () => api);
vi.mock('../../security/AuthContext', () => ({ useAuth: () => state.auth }));
vi.mock('../../hooks/useScopedQuery', async () => ({
  ...await vi.importActual('../../hooks/useScopedQuery'), useScopedQuery: () => state.scope,
}));
import Preview from '../NativeToolSourcePreview';

const SYSTEM = 'mobile-bank-jiuwen-java';
function response(request, overrides = {}) {
  return { meta: { applied_systems: [SYSTEM] }, data: {
    version: 'bank-native-tool-source-v1', source: 'prometheus-tool-source-preview',
    rawMetricName: 'workbuddy_bank_jiuwen_tool_execution_count_total', systemKey: SYSTEM,
    producer: 'mobile-bank-jiuwen-java-workflow', scopeName: 'bank.native-execution',
    toolName: request.toolName, from: request.from, to: request.to, stepSeconds: 15,
    status: 'FRESH', includedInFormalAggregation: false, series: [], ...overrides,
  } };
}
beforeEach(() => {
  api.fetchNativeToolSource.mockReset();
  state.auth = { permissions: ['OBS_METRICS_READ'] };
  state.scope = { ready: true, systemKey: SYSTEM, scopeGeneration: 1,
    expectedSystems: [SYSTEM], isCurrent: generation => generation === state.scope.scopeGeneration,
    scope: { refreshScope: vi.fn() } };
  api.fetchNativeToolSource.mockImplementation(async request => response(request));
});
afterEach(cleanup);

test('existing diagnostic control stays explicit and does not fetch on mount', () => {
  render(<Preview />);
  expect(screen.getByRole('button', { name: '查询来源' })).toBeVisible();
  expect(api.fetchNativeToolSource).not.toHaveBeenCalled();
});

test('no metrics permission, other system, all-system or unresolved scope never reads', () => {
  state.auth.permissions = [];
  const view = render(<Preview />);
  expect(view.container).toBeEmptyDOMElement();
  state.auth.permissions = ['OBS_METRICS_READ'];
  for (const systemKey of ['other', undefined, SYSTEM]) {
    state.scope = { ...state.scope, systemKey, ready: systemKey !== SYSTEM };
    view.rerender(<Preview />);
    expect(view.container).toBeEmptyDOMElement();
  }
  expect(api.fetchNativeToolSource).not.toHaveBeenCalled();
});

test('renders original cumulative samples and observed reset without turn attribution', async () => {
  api.fetchNativeToolSource.mockImplementation(async request => response(request, { series: [{
    labels: { system_key: SYSTEM, instance: '127.0.0.1:9464' }, observedResets: 1,
    ownerBoundary: 'SHARED_OWNER_NOT_ISOLATED', samples: [
      { timestamp: '2026-11-26T17:17:30Z', value: 2 },
      { timestamp: '2026-11-26T17:17:45Z', value: 0 },
      { timestamp: '2026-11-26T17:18:00Z', value: 1 },
    ],
  }] }));
  render(<Preview />);
  fireEvent.click(screen.getByRole('button', { name: '查询来源' }));
  expect(await screen.findByText(/累计末值 1；观察到重置 1 次；共 3 个样点/)).toBeVisible();
  expect(screen.getByText(/不计入 AGT-020 正式聚合/)).toBeVisible();
  expect(screen.getByText(/未隔离系统实例/)).toBeVisible();
  expect(screen.getByText('2', { selector: 'td' })).toBeInTheDocument();
  expect(screen.getByText('0', { selector: 'td' })).toBeInTheDocument();
});

test('sends only fixed tool system and a real 24-hour window, no arbitrary query or turn', async () => {
  render(<Preview />);
  fireEvent.change(screen.getByLabelText('来源工具'), { target: { value: 'recommend_wealth' } });
  fireEvent.change(screen.getByLabelText('来源时间窗'), { target: { value: '24' } });
  fireEvent.click(screen.getByRole('button', { name: '查询来源' }));
  await screen.findByText('本窗口没有来源样点');
  const request = api.fetchNativeToolSource.mock.calls[0][0];
  expect(Object.keys(request).sort()).toEqual(['from', 'signal', 'systemKey', 'to', 'toolName']);
  expect(request.systemKey).toBe(SYSTEM);
  expect(request.toolName).toBe('recommend_wealth');
  expect(Date.parse(request.to) - Date.parse(request.from)).toBe(86400000);
});

test('NO_DATA remains empty and does not manufacture a cumulative zero', async () => {
  api.fetchNativeToolSource.mockImplementation(async request => response(request, { status: 'NO_DATA' }));
  render(<Preview />); fireEvent.click(screen.getByRole('button', { name: '查询来源' }));
  await screen.findByText('本窗口没有来源样点');
  expect(screen.queryByText(/累计末值/)).toBeNull();
});

test('source unavailability is distinct from an empty successful source', async () => {
  api.fetchNativeToolSource.mockImplementation(async request => response(request, { status: 'UNAVAILABLE' }));
  render(<Preview />); fireEvent.click(screen.getByRole('button', { name: '查询来源' }));
  await screen.findByRole('alert');
  expect(screen.queryByText('本窗口没有来源样点')).toBeNull();
});

test('foreign response scope refreshes once then refuses any numeric display', async () => {
  api.fetchNativeToolSource.mockImplementation(async request => ({ ...response(request), meta: { applied_systems: ['other'] } }));
  render(<Preview />); fireEvent.click(screen.getByRole('button', { name: '查询来源' }));
  await screen.findByRole('alert');
  expect(state.scope.scope.refreshScope).toHaveBeenCalledTimes(1);
  expect(api.fetchNativeToolSource).toHaveBeenCalledTimes(2);
  expect(screen.queryByText(/累计末值/)).toBeNull();
});

test('wrong producer contract refuses data even with matching applied scope', async () => {
  api.fetchNativeToolSource.mockImplementation(async request => response(request, { producer: 'foreign' }));
  render(<Preview />); fireEvent.click(screen.getByRole('button', { name: '查询来源' }));
  await screen.findByRole('alert');
  expect(screen.queryByText('本窗口没有来源样点')).toBeNull();
});

test('scope revocation aborts and ignores a late source result', async () => {
  let resolve;
  api.fetchNativeToolSource.mockImplementationOnce(request => new Promise(done => { resolve = () => done(response(request)); }));
  const view = render(<Preview />); fireEvent.click(screen.getByRole('button', { name: '查询来源' }));
  const signal = api.fetchNativeToolSource.mock.calls[0][0].signal;
  state.scope = { ...state.scope, ready: false, scopeGeneration: 2 };
  view.rerender(<Preview />); resolve();
  await waitFor(() => expect(signal.aborted).toBe(true));
  expect(view.container).toBeEmptyDOMElement();
});

test('changing tool cancels an earlier query even if transport ignores abort', async () => {
  let resolve;
  api.fetchNativeToolSource.mockImplementationOnce(request => new Promise(done => { resolve = () => done(response(request)); }));
  render(<Preview />); fireEvent.click(screen.getByRole('button', { name: '查询来源' }));
  const signal = api.fetchNativeToolSource.mock.calls[0][0].signal;
  fireEvent.change(screen.getByLabelText('来源工具'), { target: { value: 'recommend_wealth' } });
  resolve();
  await waitFor(() => expect(signal.aborted).toBe(true));
  expect(screen.queryByText('本窗口没有来源样点')).toBeNull();
});
