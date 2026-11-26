import React from 'react';
import { render, screen, waitFor, fireEvent, cleanup } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';

const state = vi.hoisted(() => ({ auth: null, scope: null }));
const api = vi.hoisted(() => ({ fetchSourceCapabilities: vi.fn(), fetchMetricRejections: vi.fn(), fetchUnknownObservations: vi.fn(), fetchNativeToolSource: vi.fn() }));
vi.mock('../../api/client', () => api);
vi.mock('../../security/AuthContext', () => ({ useAuth: () => state.auth }));
vi.mock('../../hooks/useScopedQuery', async () => {
  const actual = await vi.importActual('../../hooks/useScopedQuery');
  return { ...actual, useScopedQuery: () => state.scope };
});
let Panel;
beforeEach(async () => {
  Object.values(api).forEach(fn => fn.mockReset());
  state.auth = { status: 'authenticated', isLegacy: false, permissions: ['OBS_METRICS_READ'] };
  state.scope = { ready: true, systemKey: 'source-a', scopeGeneration: 1, validateScope: true,
    expectedSystems: ['source-a'], isCurrent: generation => generation === state.scope.scopeGeneration,
    scope: { refreshScope: vi.fn() } };
  api.fetchSourceCapabilities.mockResolvedValue({ applied_systems: ['source-a'], rows: [{ system_key: 'source-a',
    features: { metrics: { status: 'WAITING_SOURCE', reason: 'UPSTREAM_SIGNAL_ABSENT' },
      topology: { status: 'NOT_IMPLEMENTED', reason: 'QUERY_NOT_CONNECTED' } } }] });
  api.fetchMetricRejections.mockResolvedValue({ applied_systems: ['source-a'], rows: [] });
  const imported = import('../SourceGovernancePanel.jsx');
  await expect(imported, 'actual common source panel must exist').resolves.toHaveProperty('default');
  Panel = (await imported).default;
});
afterEach(cleanup);
test('bank source preview is nested in existing capability panel and remains click-to-read', async () => {
  const bank = 'mobile-bank-jiuwen-java';
  state.scope = { ...state.scope, systemKey: bank, expectedSystems: [bank] };
  api.fetchSourceCapabilities.mockResolvedValue({ applied_systems: [bank], rows: [],
    native_tool_source_preview: 'bank-native-tool-source-v1' });
  api.fetchNativeToolSource.mockImplementation(async request => ({ meta: { applied_systems: [bank] }, data: {
    version: 'bank-native-tool-source-v1', systemKey: bank,
    producer: 'mobile-bank-jiuwen-java-workflow', scopeName: 'bank.native-execution',
    toolName: request.toolName, includedInFormalAggregation: false, status: 'NO_DATA', series: [],
  } }));
  render(<Panel />); fireEvent.click(screen.getByText('来源与能力状态'));
  expect(await screen.findByRole('region', { name: 'Demo 工具计数来源' })).toBeVisible();
  expect(api.fetchNativeToolSource).not.toHaveBeenCalled();
  fireEvent.click(screen.getByRole('button', { name: '查询来源' }));
  expect(await screen.findByText('本窗口没有来源样点')).toBeVisible();
  expect(api.fetchNativeToolSource).toHaveBeenCalledTimes(1);
});
test('explicit source gap and topology reason are visible without fabricating a numeric zero', async () => {
  render(<Panel />);
  fireEvent.click(screen.getByText('来源与能力状态'));
  expect(await screen.findByText('UPSTREAM_SIGNAL_ABSENT')).toBeVisible();
  expect(screen.getByText('QUERY_NOT_CONNECTED')).toBeVisible();
  expect(screen.getByText('WAITING_SOURCE')).toBeVisible();
  expect(screen.queryByText('0')).toBeNull();
  expect(api.fetchMetricRejections).not.toHaveBeenCalled();
});
test('admin sees authorized-source UNMAPPED top-N without making UNKNOWN a business system', async () => {
  state.auth.permissions.push('OBS_ADMIN_DIAGNOSTICS');
  state.scope.systemKey = undefined;
  api.fetchMetricRejections.mockResolvedValue({ applied_systems: ['source-a'], rows: [
    { system_key: 'source-a', source_metric_name: 'vendor.unmapped', reason: 'UNMAPPED', count_value: 17 },
    { system_key: 'source-a', source_metric_name: 'not-unmapped', reason: 'NAME_MISMATCH', count_value: 20 }] });
  render(<Panel />); fireEvent.click(screen.getByText('来源与能力状态'));
  expect(await screen.findByText('vendor.unmapped')).toBeVisible();
  expect(screen.getByText('17')).toBeVisible();
  expect(screen.queryByRole('region', { name: '来源 UNKNOWN' })).toBeNull();
  expect(api.fetchUnknownObservations).not.toHaveBeenCalled();
  expect(screen.queryByText('not-unmapped')).toBeNull();
});
test('zero scope and missing business-read permission issue no capability or diagnostics request', () => {
  state.scope.ready = false;
  const view = render(<Panel />);
  expect(api.fetchSourceCapabilities).not.toHaveBeenCalled();
  state.scope.ready = true; state.auth.permissions = ['OBS_ADMIN_DIAGNOSTICS'];
  view.rerender(<Panel />);
  expect(api.fetchSourceCapabilities).not.toHaveBeenCalled();
  expect(api.fetchMetricRejections).not.toHaveBeenCalled();
});
test('scope change aborts and discards an old successful response even when transport ignores abort', async () => {
  let resolveOld;
  api.fetchSourceCapabilities.mockImplementationOnce(() => new Promise(resolve => { resolveOld = resolve; }));
  const view = render(<Panel />);
  await waitFor(() => expect(api.fetchSourceCapabilities).toHaveBeenCalledTimes(1));
  const signal = api.fetchSourceCapabilities.mock.calls[0][0].signal;
  state.scope = { ...state.scope, ready: false, scopeGeneration: 2 };
  view.rerender(<Panel />);
  resolveOld({ applied_systems: ['source-a'], rows: [{ system_key: 'secret-old-source', features: {} }] });
  await waitFor(() => expect(signal.aborted).toBe(true));
  expect(screen.queryByText('secret-old-source')).toBeNull();
});
test('scope mismatch is visibly unavailable and is never rendered as an empty healthy result', async () => {
  api.fetchSourceCapabilities.mockResolvedValue({ applied_systems: ['foreign-system'], rows: [] });
  render(<Panel />); fireEvent.click(screen.getByText('来源与能力状态'));
  expect(await screen.findByText('来源状态暂不可用')).toBeVisible();
  expect(state.scope.scope.refreshScope).toHaveBeenCalledTimes(1);
});
test('unpublished source duration displays its actual disposition and waiting readiness, never a number', async () => {
  api.fetchSourceCapabilities.mockResolvedValue({ applied_systems: ['source-a'], rows: [], metric_dispositions: {
    'openjiuwen-v1': [{ name: 'jiuwenclaw.request.duration', unit: 's', disposition: 'WAITING_CATALOG_ID', readiness: 'WAITING_SOURCE' }],
  } });
  render(<Panel />); fireEvent.click(screen.getByText('来源与能力状态'));
  expect(await screen.findByText('jiuwenclaw.request.duration')).toBeVisible();
  expect(screen.getByText('WAITING_CATALOG_ID')).toBeVisible();
  expect(screen.getByText('WAITING_SOURCE')).toBeVisible();
  expect(screen.queryByText('0')).toBeNull();
});
test('capability failure cannot erase an independently successful diagnostics result or claim no records', async () => {
  state.auth.permissions.push('OBS_ADMIN_DIAGNOSTICS');
  api.fetchSourceCapabilities.mockRejectedValue(new Error('source temporarily unavailable'));
  api.fetchMetricRejections.mockResolvedValue({ applied_systems: ['source-a'], rows: [
    { system_key: 'source-a', source_metric_name: 'preserved.unmapped', reason: 'UNMAPPED', count_value: 9 },
  ] });
  render(<Panel />); fireEvent.click(screen.getByText('来源与能力状态'));
  expect(await screen.findByText('来源状态暂不可用')).toBeVisible();
  expect(screen.queryByText('当前授权范围没有未映射记录')).toBeNull();
  expect(screen.getByText('preserved.unmapped')).toBeVisible();
});
