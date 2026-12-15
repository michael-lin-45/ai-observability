import React, { useEffect } from 'react';
import { act, render, screen, waitFor } from '@testing-library/react';
import { beforeEach, describe, expect, test, vi } from 'vitest';

const displayConfigState = vi.hoisted(() => ({ config: null }));
const appState = vi.hoisted(() => ({ timeRange: '24h', demoMetricTimeRange: '7d' }));
const authState = vi.hoisted(() => ({ value: null }));

vi.mock('../../api/client', () => ({
  fetchMetricCatalog: vi.fn(),
  fetchMetricBatch: vi.fn(),
  fetchClockSkewRejections: vi.fn(),
}));
vi.mock('../display-config/DisplayConfigContext', () => ({
  useDisplayConfig: () => displayConfigState,
}));
vi.mock('../../context/AppContext', () => ({
  useAppContext: () => ({ state: appState, dispatch: () => {} }),
}));
vi.mock('../../security/AuthContext', () => ({
  useOptionalAuth: () => authState.value,
  useAuth: () => authState.value,
}));

import DashboardPage from '../DashboardPage';
import { SystemScopeProvider, useSystemScope } from '../../context/SystemScopeContext';
import { fetchClockSkewRejections, fetchMetricBatch, fetchMetricCatalog } from '../../api/client';

/**
 * L8 §N.10.1 规则1/2/5：大屏批量指标从共享范围取数 —
 * single 显式 key、all 省略 key；includeMeta=true 消费 meta；
 * expected applied systems 不符刷新一次仍不符拒呈现；无范围/零授权停业务查询。
 */

const CATALOG = [{
  metricId: 'USG-002',
  displayName: '智能体页面访问次数',
  instrument: 'COUNTER',
  semanticType: 'COUNT',
  unit: '1',
  displayUnit: '次',
}];

const CONFIG = {
  dashboard: {
    zones: [{
      id: 'Z1',
      kind: 'kpi',
      name: '访问与激活',
      color: '#1677ff',
      cards: [{ id: 'c1', title: '提问次数', primary: { expr: 'USG-002' }, secondary: [] }],
    }],
  },
};

const FRESH_POINTS = [{ timestamp: '2026-10-04T00:00:00Z', value: 42, tags: {} }];

const userFor = (keys) => ({
  id: 'u1',
  username: 'alice',
  ...(keys === null ? {} : { readableSystemKeys: keys, systemScopeRevision: 'rev-1' }),
});

/** 挂载即切到 single：模拟用户在顶栏选择单个系统 */
function SelectDriver({ systemKey }) {
  const scope = useSystemScope();
  useEffect(() => { scope.selectSystem(systemKey); }, [scope, systemKey]);
  return null;
}

beforeEach(() => {
  displayConfigState.config = CONFIG;
  appState.timeRange = '24h';
  appState.demoMetricTimeRange = '7d';
  vi.resetAllMocks();
  fetchMetricCatalog.mockResolvedValue(CATALOG);
  fetchClockSkewRejections.mockResolvedValue({ count: 0, sourceStatus: 'FRESH' });
  authState.value = { user: userFor(['mbank-demo', 'crm']), refreshMe: vi.fn() };
});

describe('总览大屏共享范围接线', () => {
  test('DEMO 七天保留 24 小时以前的实值与来源时间，短窗切换后不残留', async () => {
    const day = 24 * 3600_000;
    const sourceUpdatedAt = new Date(Date.now() - 3 * day).toISOString();
    authState.value.featureFlags = { demoMetricWindow7d: true };
    const responseMeta = { applied_systems: ['crm', 'mbank-demo'], scope_kind: 'all' };
    fetchMetricBatch.mockImplementation(async ({ from, to }) => ({
      meta: responseMeta,
      data: {
        'USG-002': Date.parse(to) - Date.parse(from) === 7 * day
          ? { status: 'STALE', sourceUpdatedAt, points: [{ timestamp: sourceUpdatedAt, value: 42, tags: {} }] }
          : { status: 'NO_DATA', points: [] },
      },
    }));

    const view = render(<SystemScopeProvider><DashboardPage /></SystemScopeProvider>);
    expect(await screen.findByText('42')).toBeInTheDocument();
    expect(screen.getByText('数据陈旧')).toBeInTheDocument();
    expect(view.container.querySelector('time')).toHaveAttribute('datetime', sourceUpdatedAt);
    const weekly = fetchMetricBatch.mock.calls.at(-1)[0];
    expect(weekly).toEqual(expect.objectContaining({ step: '1h', includeMeta: true }));
    expect(weekly).not.toHaveProperty('displayWindow');
    expect(weekly).not.toHaveProperty('systemKey');
    expect(Date.parse(weekly.to) - Date.parse(weekly.from)).toBe(7 * day);
    expect(Date.parse(weekly.to) % 300_000).toBe(0);
    expect(Date.parse(weekly.from)).toBeLessThan(Date.parse(sourceUpdatedAt));
    expect(Date.parse(weekly.to) - Date.parse(sourceUpdatedAt)).toBeGreaterThan(day);

    appState.demoMetricTimeRange = '24h';
    view.rerender(<SystemScopeProvider><DashboardPage /></SystemScopeProvider>);
    expect(screen.queryByText('42')).not.toBeInTheDocument();
    await waitFor(() => expect(view.container.querySelector('[data-source-status="NO_DATA"]')).toHaveTextContent('暂无数据'));
    const short = fetchMetricBatch.mock.calls.at(-1)[0];
    expect(short).not.toHaveProperty('displayWindow');
    expect(Date.parse(short.to) - Date.parse(short.from)).toBe(day);
  });

  test('卸载后迟到的不符meta不得刷新me或重试旧查询', async () => {
    let finish;
    fetchMetricBatch.mockImplementation(() => new Promise((resolve) => { finish = resolve; }));
    const view = render(<SystemScopeProvider><DashboardPage /></SystemScopeProvider>);
    await waitFor(() => expect(fetchMetricBatch).toHaveBeenCalledTimes(1));
    view.unmount();
    await act(async () => { finish({ data: {}, meta: { applied_systems: ['other'] } }); });
    expect(authState.value.refreshMe).not.toHaveBeenCalled();
    expect(fetchMetricBatch).toHaveBeenCalledTimes(1);
  });
  test('single：batch 带 systemKey+includeMeta+signal，meta 一致呈现数据', async () => {
    fetchMetricBatch.mockResolvedValue({
      data: { 'USG-002': { status: 'FRESH', points: FRESH_POINTS } },
      meta: { applied_systems: ['crm'], scope_kind: 'single' },
    });

    render(
      <SystemScopeProvider>
        <SelectDriver systemKey="crm" />
        <DashboardPage />
      </SystemScopeProvider>,
    );

    expect(await screen.findByText('42')).toBeInTheDocument();
    // 初次挂载先以 all 发起、SelectDriver 生效后以 single 重发 ——
    // 断言「存在一次带 crm 范围的调用」而非依赖调用顺序竞态。
    expect(fetchMetricBatch).toHaveBeenCalledWith(expect.objectContaining({
      systemKey: 'crm',
      includeMeta: true,
      signal: expect.any(AbortSignal),
    }));
    expect(fetchClockSkewRejections).toHaveBeenCalledWith(expect.objectContaining({
      systemKey: 'crm',
      signal: expect.any(AbortSignal),
    }));
  });

  test('all：省略 systemKey（不出现空键），meta 与授权全集一致', async () => {
    fetchMetricBatch.mockResolvedValue({
      data: { 'USG-002': { status: 'FRESH', points: FRESH_POINTS } },
      meta: { applied_systems: ['crm', 'mbank-demo'], scope_kind: 'all' },
    });

    render(
      <SystemScopeProvider>
        <DashboardPage />
      </SystemScopeProvider>,
    );

    expect(await screen.findByText('42')).toBeInTheDocument();
    const batchCall = fetchMetricBatch.mock.calls.at(-1)[0];
    expect(batchCall.systemKey).toBeUndefined();
    expect('systemKey' in batchCall).toBe(false);
    expect(batchCall.includeMeta).toBe(true);
  });

  test('范围不符：刷新一次仍不符 → 拒呈现并显示受控「查询范围不一致」错误', async () => {
    fetchMetricBatch.mockResolvedValue({
      data: { 'USG-002': { status: 'FRESH', points: FRESH_POINTS } },
      meta: { applied_systems: ['ghost'] },
    });

    render(
      <SystemScopeProvider>
        <DashboardPage />
      </SystemScopeProvider>,
    );

    expect(await screen.findByText(/查询范围不一致/)).toBeInTheDocument();
    expect(screen.getByText('查询不可用')).toBeInTheDocument();
    // 不以客户端过滤冒充后端修复：数据不得呈现
    expect(screen.queryByText('42')).toBeNull();
    expect(fetchMetricBatch).toHaveBeenCalledTimes(2);
    expect(authState.value.refreshMe).toHaveBeenCalledTimes(1);
  });

  test('范围不符但刷新后一致：呈现第二次数据', async () => {
    let call = 0;
    fetchMetricBatch.mockImplementation(async () => {
      call += 1;
      return call === 1
        ? { data: { 'USG-002': { status: 'NO_DATA', points: [] } }, meta: { applied_systems: ['ghost'] } }
        : {
          data: { 'USG-002': { status: 'FRESH', points: FRESH_POINTS } },
          meta: { applied_systems: ['mbank-demo', 'crm'] },
        };
    });

    render(
      <SystemScopeProvider>
        <DashboardPage />
      </SystemScopeProvider>,
    );

    expect(await screen.findByText('42')).toBeInTheDocument();
    expect(fetchMetricBatch).toHaveBeenCalledTimes(2);
  });

  test('零授权（none）：停业务查询并提示，不发假全集请求、不把页面填 0', async () => {
    authState.value = {
      user: userFor([]), refreshMe: vi.fn(), featureFlags: { demoMetricWindow7d: true },
    };
    fetchMetricBatch.mockResolvedValue({ data: { 'USG-002': { status: 'FRESH', points: FRESH_POINTS } } });

    render(
      <SystemScopeProvider>
        <DashboardPage />
      </SystemScopeProvider>,
    );

    expect(await screen.findByText(/尚未获系统授权/)).toBeInTheDocument();
    expect(fetchMetricBatch).not.toHaveBeenCalled();
    expect(fetchClockSkewRejections).not.toHaveBeenCalled();
  });

  test('me 未携带范围字段（loading）：停业务查询并提示范围尚未就绪', async () => {
    authState.value = { user: userFor(null), refreshMe: vi.fn() };

    render(
      <SystemScopeProvider>
        <DashboardPage />
      </SystemScopeProvider>,
    );

    expect(await screen.findByText(/系统范围尚未就绪/)).toBeInTheDocument();
    expect(fetchMetricBatch).not.toHaveBeenCalled();
  });
});
