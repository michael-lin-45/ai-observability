import React, { useEffect } from 'react';
import { render, screen, waitFor } from '@testing-library/react';
import { beforeEach, describe, expect, test, vi } from 'vitest';

/** 模拟 `api/client.js` 已解包：成功时 resolve `data` 本体（拦截器行为） */
const api = vi.hoisted(() => ({
  fetchInsightSnapshot: vi.fn(),
  refreshInsightSnapshot: vi.fn(),
  fetchInsightTab: vi.fn(),
}));
vi.mock('../../api/client', () => api);

const authState = vi.hoisted(() => ({ value: null }));
vi.mock('../../security/AuthContext', () => ({
  useOptionalAuth: () => authState.value,
  useAuth: () => authState.value,
}));

import { InsightSnapshotProvider, useInsightSnapshot } from '../InsightSnapshotContext';
import { SystemScopeProvider, useSystemScope } from '../SystemScopeContext';
import useInsightTabSlice from '../../hooks/useInsightTabSlice';

/**
 * L8 §N.10.1 规则4：统一快照与 Tab 切片从共享范围取数 —
 * single 显式 systemKey、generation 递增触发重取、零授权停查询、切片与快照同窗同范围。
 */

const snapshotData = (over = {}) => ({
  snapshotId: 'snap-1',
  catalogVersion: '2026-09-14.8',
  sourceSha256: 'sha-7ab7fb43',
  ruleVersion: 'aiins-rules-2026-09-17.2',
  generatedAt: '2026-09-17T07:12:26Z',
  window: { range: '24h', from: '2026-09-16T07:10:00Z', to: '2026-09-17T07:10:00Z', step: '5m' },
  coverage: [{ metricId: 'RUN-001', value: 1, queryStatus: 'STALE' }],
  dataReadiness: {
    coverageNumerator: 1, coverageDenominator: 1, withValue: 1, stale: 1, fresh: 0,
    waiting: 0, ruleCount: 34, ruleDefined: 0, latestMetricAgeSeconds: 44963,
  },
  topInsights: [],
  tabSummaries: {},
  ...over,
});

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

const SnapshotProbe = ({ id = 'p1' }) => {
  const s = useInsightSnapshot();
  return (
    <div data-testid={id}>
      <span data-testid={`${id}-snapshot`}>{s.snapshotId || 'none'}</span>
      <span data-testid={`${id}-error`}>{s.error || 'none'}</span>
      <span data-testid={`${id}-loading`}>{String(s.loading)}</span>
    </div>
  );
};

const TabProbe = ({ tabKey = 'quality' }) => {
  const slice = useInsightTabSlice(tabKey);
  return (
    <div>
      <span data-testid="tab-loading">{String(slice.loading)}</span>
      <span data-testid="tab-error">{slice.error || 'none'}</span>
    </div>
  );
};

const scopeTree = (children, systemKey) => (
  <SystemScopeProvider>
    {systemKey ? <SelectDriver systemKey={systemKey} /> : null}
    {children}
  </SystemScopeProvider>
);

beforeEach(() => {
  api.fetchInsightSnapshot.mockReset();
  api.refreshInsightSnapshot.mockReset();
  api.fetchInsightTab.mockReset();
  authState.value = { user: userFor(['mbank-demo', 'crm']), refreshMe: vi.fn() };
});

describe('统一快照共享范围接线', () => {
  test('single：快照请求带 systemKey+signal，快照落定共享', async () => {
    api.fetchInsightSnapshot.mockImplementation(async ({ systemKey }) => snapshotData({ appliedSystems: systemKey ? [systemKey] : ['mbank-demo', 'crm'] }));

    render(scopeTree(
      <InsightSnapshotProvider><SnapshotProbe /></InsightSnapshotProvider>,
      'crm',
    ));

    await waitFor(() => expect(screen.getByTestId('p1-snapshot').textContent).toBe('snap-1'));
    expect(api.fetchInsightSnapshot).toHaveBeenCalledWith(expect.objectContaining({
      range: '24h',
      systemKey: 'crm',
      signal: expect.any(AbortSignal),
    }));
  });

  test('切系统：generation 递增触发快照以新 systemKey 重取', async () => {
    api.fetchInsightSnapshot.mockImplementation(async ({ systemKey }) => snapshotData({ appliedSystems: systemKey ? [systemKey] : ['mbank-demo', 'crm'] }));

    const view = (systemKey) => scopeTree(
      <InsightSnapshotProvider><SnapshotProbe /></InsightSnapshotProvider>,
      systemKey,
    );
    const { rerender } = render(view('mbank-demo'));
    await waitFor(() => expect(api.fetchInsightSnapshot).toHaveBeenCalledWith(
      expect.objectContaining({ systemKey: 'mbank-demo' }),
    ));
    const callsBeforeSwitch = api.fetchInsightSnapshot.mock.calls.length;

    rerender(view('crm'));

    await waitFor(() => expect(api.fetchInsightSnapshot).toHaveBeenLastCalledWith(
      expect.objectContaining({
        systemKey: 'crm',
        signal: expect.any(AbortSignal),
      }),
    ));
    expect(api.fetchInsightSnapshot.mock.calls.length).toBeGreaterThan(callsBeforeSwitch);
  });

  test('零授权（none）：不发快照请求，受控提示尚未获系统授权', async () => {
    authState.value = { user: userFor([]), refreshMe: vi.fn() };

    render(scopeTree(<InsightSnapshotProvider><SnapshotProbe /></InsightSnapshotProvider>));

    await waitFor(() =>
      expect(screen.getByTestId('p1-error').textContent).toContain('尚未获系统授权'));
    expect(api.fetchInsightSnapshot).not.toHaveBeenCalled();
  });

  test('Tab 切片随共享范围：fetchInsightTab 带 systemKey+signal+同窗 snapshotId', async () => {
    api.fetchInsightSnapshot.mockImplementation(async ({ systemKey }) => snapshotData({ appliedSystems: systemKey ? [systemKey] : ['mbank-demo', 'crm'] }));
    api.fetchInsightTab.mockResolvedValue({ snapshotId: 'snap-1', tabKey: 'quality', metrics: [], appliedSystems: ['crm'] });

    render(scopeTree(
      <InsightSnapshotProvider><TabProbe tabKey="quality" /></InsightSnapshotProvider>,
      'crm',
    ));

    await waitFor(() => expect(api.fetchInsightTab).toHaveBeenCalled());
    const [tabKey, opts] = api.fetchInsightTab.mock.calls.at(-1);
    expect(tabKey).toBe('quality');
    expect(opts).toEqual(expect.objectContaining({
      systemKey: 'crm',
      signal: expect.any(AbortSignal),
      snapshotId: 'snap-1',
    }));
  });

  test('快照范围错配刷新me一次后仍拒呈现，不泄漏snapshotId', async () => {
    api.fetchInsightSnapshot.mockResolvedValue(snapshotData({ appliedSystems: ['mbank-demo', 'crm', 'ghost'] }));
    render(scopeTree(<InsightSnapshotProvider><SnapshotProbe /></InsightSnapshotProvider>));
    await waitFor(() => expect(screen.getByTestId('p1-error')).toHaveTextContent('OBS_SCOPE_MISMATCH'));
    expect(screen.getByTestId('p1-snapshot')).toHaveTextContent('none');
    expect(authState.value.refreshMe).toHaveBeenCalledTimes(1);
    expect(api.fetchInsightSnapshot).toHaveBeenCalledTimes(2);
  });

  test('共享快照正确但Tab范围错配，同窗ID不能代替范围核验', async () => {
    api.fetchInsightSnapshot.mockResolvedValue(snapshotData({ appliedSystems: ['mbank-demo', 'crm'] }));
    api.fetchInsightTab.mockResolvedValue({ snapshotId: 'snap-1', tabKey: 'quality', metrics: [], appliedSystems: ['ghost'] });
    render(scopeTree(<InsightSnapshotProvider><TabProbe /></InsightSnapshotProvider>));
    await waitFor(() => expect(screen.getByTestId('tab-error')).toHaveTextContent('OBS_SCOPE_MISMATCH'));
  });

  test('卸载快照Provider取消在途请求', async () => {
    api.fetchInsightSnapshot.mockImplementation(() => new Promise(() => {}));
    const { unmount } = render(scopeTree(<InsightSnapshotProvider><SnapshotProbe /></InsightSnapshotProvider>));
    await waitFor(() => expect(api.fetchInsightSnapshot).toHaveBeenCalled());
    const signal = api.fetchInsightSnapshot.mock.calls.at(-1)[0].signal;
    unmount();
    expect(signal.aborted).toBe(true);
  });
});
