import React, { useEffect } from 'react';
import { act, renderHook, waitFor } from '@testing-library/react';
import { beforeEach, describe, expect, test, vi } from 'vitest';

const authState = vi.hoisted(() => ({ value: null }));

vi.mock('../../../api/client', () => ({
  fetchMetricCatalog: vi.fn(),
  fetchMetricBatch: vi.fn(),
}));
vi.mock('../../../security/AuthContext', () => ({
  useOptionalAuth: () => authState.value,
  useAuth: () => authState.value,
}));

import useMetricMonitorData from '../useMetricMonitorData';
import { SystemScopeProvider, useSystemScope } from '../../../context/SystemScopeContext';
import { fetchMetricBatch, fetchMetricCatalog } from '../../../api/client';

/**
 * L8 §N.10.1：指标监控批量查询与大屏同一共享范围合同 —
 * systemKey/includeMeta/signal、generation 缓存代际、applied_systems 校验、
 * none/loading 停业务查询。
 */

const CATALOG = {
  catalogVersion: 'v1',
  metrics: [{ metricId: 'USG-002', displayName: 'PV', status: 'AVAILABLE' }],
};

const BATCH_DATA = { 'USG-002': { metricId: 'USG-002', points: [], status: 'FRESH' } };

const userFor = (keys) => ({
  id: 'u1',
  username: 'alice',
  ...(keys === null ? {} : { readableSystemKeys: keys, systemScopeRevision: 'rev-1' }),
});

function SelectDriver({ systemKey }) {
  const scope = useSystemScope();
  useEffect(() => { scope.selectSystem(systemKey); }, [scope, systemKey]);
  return null;
}

beforeEach(() => {
  vi.clearAllMocks();
  fetchMetricCatalog.mockResolvedValue(CATALOG);
  fetchMetricBatch.mockResolvedValue({
    data: BATCH_DATA,
    meta: { applied_systems: ['mbank-demo', 'crm'], scope_kind: 'all' },
  });
  authState.value = { user: userFor(['mbank-demo', 'crm']), refreshMe: vi.fn() };
});

function renderData(withDriver = false) {
  const wrapper = ({ children }) => (
    <SystemScopeProvider>
      {withDriver ? <SelectDriver systemKey="crm" /> : null}
      {children}
    </SystemScopeProvider>
  );
  return renderHook(() => useMetricMonitorData('24h'), { wrapper });
}

describe('指标监控共享范围接线', () => {
  test('切换时间范围后，新查询完成前不返回旧桶值或旧刷新时间', async () => {
    let finish;
    fetchMetricBatch.mockResolvedValueOnce({
      data: { 'USG-002': { ...BATCH_DATA['USG-002'], points: [{ value: 7 }] } },
      meta: { applied_systems: ['mbank-demo', 'crm'] },
    }).mockImplementationOnce(() => new Promise(resolve => { finish = resolve; }));
    const wrapper = ({ children }) => <SystemScopeProvider>{children}</SystemScopeProvider>;
    const { result, rerender } = renderHook(({ rangeKey }) => useMetricMonitorData(rangeKey), {
      wrapper, initialProps: { rangeKey: '24h' },
    });
    await waitFor(() => expect(result.current.results['USG-002']?.points[0].value).toBe(7));
    expect(result.current.lastRefresh).toBeInstanceOf(Date);

    rerender({ rangeKey: '30m' });
    await waitFor(() => expect(fetchMetricBatch).toHaveBeenCalledTimes(2));
    expect(result.current.loading).toBe(true);
    expect(result.current.results).toEqual({});
    expect(result.current.lastRefresh).toBeNull();

    await act(async () => { finish({
      data: { 'USG-002': { ...BATCH_DATA['USG-002'], status: 'NO_DATA' } },
      meta: { applied_systems: ['mbank-demo', 'crm'] },
    }); });
    expect(result.current.results['USG-002']).toMatchObject({ status: 'NO_DATA', points: [] });
  });

  test('从全部授权系统切到单系统时，旧范围指标值不在新范围回显', async () => {
    let finish;
    fetchMetricBatch.mockResolvedValueOnce({
      data: { 'USG-002': { ...BATCH_DATA['USG-002'], points: [{ value: 21 }] } },
      meta: { applied_systems: ['mbank-demo', 'crm'] },
    }).mockImplementationOnce(() => new Promise(resolve => { finish = resolve; }));
    const wrapper = ({ children }) => <SystemScopeProvider>{children}</SystemScopeProvider>;
    const { result } = renderHook(() => ({ ...useMetricMonitorData('24h'), selectSystem: useSystemScope().selectSystem }),
      { wrapper });
    await waitFor(() => expect(result.current.results['USG-002']?.points[0].value).toBe(21));

    act(() => { result.current.selectSystem('crm'); });
    await waitFor(() => expect(fetchMetricBatch).toHaveBeenLastCalledWith(expect.objectContaining({ systemKey: 'crm' })));
    expect(result.current.results).toEqual({});
    expect(result.current.lastRefresh).toBeNull();

    await act(async () => { finish({
      data: { 'USG-002': { ...BATCH_DATA['USG-002'], points: [{ value: 0 }] } },
      meta: { applied_systems: ['crm'] },
    }); });
    expect(result.current.results['USG-002']).toMatchObject({ status: 'FRESH', points: [{ value: 0 }] });
  });

  test('卸载后迟到的不符meta不得刷新me或重试旧查询', async () => {
    let finish;
    fetchMetricBatch.mockImplementation(() => new Promise((resolve) => { finish = resolve; }));
    const view = renderData(false);
    await waitFor(() => expect(fetchMetricBatch).toHaveBeenCalledTimes(1));
    view.unmount();
    await act(async () => { finish({ data: {}, meta: { applied_systems: ['other'] } }); });
    expect(authState.value.refreshMe).not.toHaveBeenCalled();
    expect(fetchMetricBatch).toHaveBeenCalledTimes(1);
  });
  test('single：批量查询带 systemKey+includeMeta+signal，meta 一致落结果', async () => {
    fetchMetricBatch.mockResolvedValue({
      data: BATCH_DATA,
      meta: { applied_systems: ['crm'], scope_kind: 'single' },
    });
    const { result } = renderData(true);

    await waitFor(() => expect(result.current.results['USG-002'].status).toBe('FRESH'));
    const call = fetchMetricBatch.mock.calls.at(-1)[0];
    expect(call.systemKey).toBe('crm');
    expect(call.includeMeta).toBe(true);
    expect(call.signal).toBeInstanceOf(AbortSignal);
  });

  test('all：省略 systemKey，meta 与授权全集一致', async () => {
    const { result } = renderData(false);

    await waitFor(() => expect(result.current.results['USG-002'].status).toBe('FRESH'));
    const call = fetchMetricBatch.mock.calls.at(-1)[0];
    expect(call.systemKey).toBeUndefined();
    expect('systemKey' in call).toBe(false);
    expect(call.includeMeta).toBe(true);
  });

  test('范围不符刷新一次仍不符：拒呈现，卡片全标 UNAVAILABLE 并给出受控错误', async () => {
    fetchMetricBatch.mockResolvedValue({
      data: BATCH_DATA,
      meta: { applied_systems: ['ghost'] },
    });
    const { result } = renderData(false);

    await waitFor(() => expect(result.current.error).toMatch(/查询范围不一致/));
    expect(result.current.results['USG-002'].status).toBe('UNAVAILABLE');
    expect(fetchMetricBatch).toHaveBeenCalledTimes(2);
    expect(authState.value.refreshMe).toHaveBeenCalledTimes(1);
  });

  test('零授权（none）：目录仍可加载，但批量查询停发并提示', async () => {
    authState.value = { user: userFor([]), refreshMe: vi.fn() };
    const { result } = renderData(false);

    await waitFor(() => expect(fetchMetricCatalog).toHaveBeenCalled());
    await waitFor(() => expect(result.current.error).toMatch(/尚未获系统授权/));
    expect(fetchMetricBatch).not.toHaveBeenCalled();
  });
});
