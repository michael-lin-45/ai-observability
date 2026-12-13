import React from 'react';
import { render, screen, waitFor, act } from '@testing-library/react';
import { beforeEach, expect, test, vi } from 'vitest';

/** 模拟 `api/client.js` 已解包：成功时 resolve `data` 本体，业务失败时 reject（拦截器行为） */
const api = vi.hoisted(() => ({
  fetchInsightSnapshot: vi.fn(),
  refreshInsightSnapshot: vi.fn(),
}));
vi.mock('../../api/client', () => api);

import AppContext from '../AppContext';
import { InsightSnapshotProvider, useInsightSnapshot } from '../InsightSnapshotContext';

const snapshotData = (over = {}) => ({
  snapshotId: 'snap-2026-09-14.8-rules-1-24h-1',
  catalogVersion: '2026-09-14.8',
  sourceSha256: 'sha-7ab7fb43',
  ruleVersion: 'aiins-rules-2026-09-17.2',
  generatedAt: '2026-09-17T07:12:26Z',
  window: { range: '24h', from: '2026-09-16T07:10:00Z', to: '2026-09-17T07:10:00Z', step: '5m' },
  coverage: [{ metricId: 'RUN-001', value: 1, queryStatus: 'STALE' }],
  dataReadiness: {
    coverageNumerator: 1,
    coverageDenominator: 1,
    withValue: 1,
    stale: 1,
    fresh: 0,
    waiting: 0,
    ruleCount: 34,
    ruleDefined: 0,
    latestMetricAgeSeconds: 44963,
  },
  topInsights: [],
  tabSummaries: {},
  ...over,
});

/** 探针：只读挂点，把 Context 的关键字段暴露成可断言文本 */
const Probe = ({ id = 'p1' }) => {
  const s = useInsightSnapshot();
  return (
    <div data-testid={id}>
      <span data-testid={`${id}-loading`}>{String(s.loading)}</span>
      <span data-testid={`${id}-range`}>{s.range}</span>
      <span data-testid={`${id}-with-value`}>{s.dataReadiness ? s.dataReadiness.withValue : 'none'}</span>
      <span data-testid={`${id}-error`}>{s.error || 'none'}</span>
      <span data-testid={`${id}-notices`}>{s.notices.join('|')}</span>
      <span data-testid={`${id}-snapshot`}>{s.snapshotId || 'none'}</span>
      <span data-testid={`${id}-facts`}>{JSON.stringify({ refs: s.factEvidenceRefs, status: s.factEvidenceStatus })}</span>
    </div>
  );
};

const renderWithRange = (range, ids = ['p1']) =>
  render(
    <InsightSnapshotProvider range={range}>
      {ids.map((id) => (
        <Probe key={id} id={id} />
      ))}
    </InsightSnapshotProvider>
  );

beforeEach(() => {
  api.fetchInsightSnapshot.mockReset();
  api.refreshInsightSnapshot.mockReset();
});

test('真实Context将同一信封的事实引用和缺源状态传给所有消费点', async () => {
  const refs = [{ refId: 'fact-v1:' + 'a'.repeat(64), relation: 'WINDOW_CONTEXT' }];
  api.fetchInsightSnapshot.mockResolvedValue(snapshotData({ fact_evidence_refs: refs, factEvidenceStatus: 'TRUNCATED' }));
  renderWithRange('24h', ['tab1', 'tab2']);
  for (const id of ['tab1', 'tab2']) {
    await waitFor(() => expect(JSON.parse(screen.getByTestId(`${id}-facts`).textContent)).toEqual({ refs, status: 'TRUNCATED' }));
  }
});

test('七个 Tab 共享同一份快照：多个消费点只触发一次请求', async () => {
  api.fetchInsightSnapshot.mockResolvedValue(snapshotData());

  renderWithRange('24h', ['tab1', 'tab2', 'tab3']);

  await waitFor(() => expect(screen.getByTestId('tab3-with-value').textContent).toBe('1'));
  expect(api.fetchInsightSnapshot).toHaveBeenCalledTimes(1);
  // 同一快照 ID 被所有消费点共享
  for (const id of ['tab1', 'tab2', 'tab3']) {
    expect(screen.getByTestId(`${id}-snapshot`).textContent).toBe('snap-2026-09-14.8-rules-1-24h-1');
  }
});

test('时间窗取自顶栏：切换周期会带着新 range 重新取数', async () => {
  api.fetchInsightSnapshot.mockResolvedValue(snapshotData());
  const app = { state: { timeRange: '6h' }, dispatch: () => {} };

  const { rerender } = render(
    <AppContext.Provider value={app}>
      <InsightSnapshotProvider>
        <Probe />
      </InsightSnapshotProvider>
    </AppContext.Provider>
  );

  await waitFor(() => expect(api.fetchInsightSnapshot).toHaveBeenCalledWith(expect.objectContaining({ range: '6h' })));
  expect(screen.getByTestId('p1-range').textContent).toBe('6h');

  // 顶栏切到 1h
  app.state = { timeRange: '1h' };
  rerender(
    <AppContext.Provider value={app}>
      <InsightSnapshotProvider>
        <Probe />
      </InsightSnapshotProvider>
    </AppContext.Provider>
  );

  await waitFor(() => expect(api.fetchInsightSnapshot).toHaveBeenCalledWith(expect.objectContaining({ range: '1h' })));
  expect(api.fetchInsightSnapshot).toHaveBeenCalledTimes(2);
});

test('周期复盘窗口 7d / 30d / 90d 直接透传不回落', async () => {
  api.fetchInsightSnapshot.mockResolvedValue(snapshotData());

  renderWithRange('7d');
  await waitFor(() => expect(api.fetchInsightSnapshot).toHaveBeenCalledWith(expect.objectContaining({ range: '7d' })));
  expect(screen.getByTestId('p1-range').textContent).toBe('7d');
});

test('非法周期回落 24h，并显式说明回落事实（不静默）', async () => {
  api.fetchInsightSnapshot.mockResolvedValue(snapshotData());

  renderWithRange('120d');

  await waitFor(() => expect(api.fetchInsightSnapshot).toHaveBeenCalledWith(expect.objectContaining({ range: '24h' })));
  expect(screen.getByTestId('p1-range').textContent).toBe('24h');
  await waitFor(() =>
    expect(screen.getByTestId('p1-notices').textContent).toContain('不在统一快照支持范围内')
  );
});

test('过期响应被丢弃：先发的慢响应不得覆盖后发的快响应', async () => {
  const resolvers = [];
  api.fetchInsightSnapshot.mockImplementation(
    () => new Promise((resolve) => resolvers.push(resolve))
  );

  const { rerender } = renderWithRange('24h');
  await waitFor(() => expect(resolvers).toHaveLength(1));

  // 顶栏切到 6h ⇒ 第二次请求（此时第一条仍在途）
  rerender(
    <InsightSnapshotProvider range="6h">
      <Probe />
    </InsightSnapshotProvider>
  );
  await waitFor(() => expect(resolvers).toHaveLength(2));

  // 后发的先回：带 withValue=7
  await act(async () => {
    resolvers[1](snapshotData({ dataReadiness: { ...snapshotData().dataReadiness, withValue: 7 } }));
  });
  await waitFor(() => expect(screen.getByTestId('p1-with-value').textContent).toBe('7'));

  // 先发的后回：带 withValue=44 —— 必须被丢弃
  await act(async () => {
    resolvers[0](snapshotData({ dataReadiness: { ...snapshotData().dataReadiness, withValue: 44 } }));
  });
  expect(screen.getByTestId('p1-with-value').textContent).toBe('7');
  expect(screen.getByTestId('p1-range').textContent).toBe('6h');
});

test('请求失败进入 error 态，且不把失败渲染成 0 或空数据', async () => {
  // api/client.js 在 code!==0 时 reject
  api.fetchInsightSnapshot.mockRejectedValue(new Error('不支持的洞察时间窗：7d'));

  renderWithRange('24h');

  await waitFor(() =>
    expect(screen.getByTestId('p1-error').textContent).toContain('不支持的洞察时间窗')
  );
  expect(screen.getByTestId('p1-with-value').textContent).toBe('none');
  expect(screen.getByTestId('p1-loading').textContent).toBe('false');
});

test('快照缺版本字段时不被当作健康数据：notices 非空且进入 error 态', async () => {
  api.fetchInsightSnapshot.mockResolvedValue(
    snapshotData({ catalogVersion: undefined, sourceSha256: undefined })
  );

  renderWithRange('24h');

  await waitFor(() =>
    expect(screen.getByTestId('p1-notices').textContent).toContain('缺少 catalogVersion')
  );
  expect(screen.getByTestId('p1-notices').textContent).toContain('缺少 sourceSha256');
  expect(screen.getByTestId('p1-error').textContent).not.toBe('none');
});

test('refresh 先重算再取数，并沿用同一时间窗', async () => {
  api.fetchInsightSnapshot.mockResolvedValue(snapshotData());
  api.refreshInsightSnapshot.mockResolvedValue({ refreshed: true });

  let ctx;
  const Capture = () => {
    ctx = useInsightSnapshot();
    return null;
  };
  render(
    <InsightSnapshotProvider range="6h">
      <Capture />
    </InsightSnapshotProvider>
  );

  await waitFor(() => expect(api.fetchInsightSnapshot).toHaveBeenCalledTimes(1));

  await act(async () => {
    await ctx.refresh();
  });

  expect(api.refreshInsightSnapshot).toHaveBeenCalledWith(expect.objectContaining({ range: '6h' }));
  expect(api.fetchInsightSnapshot).toHaveBeenCalledTimes(2);
});

test('loading 在首次加载与重取期间为 true，落定后为 false', async () => {
  const resolvers = [];
  api.fetchInsightSnapshot.mockImplementation(
    () => new Promise((resolve) => resolvers.push(resolve))
  );

  renderWithRange('24h');
  expect(screen.getByTestId('p1-loading').textContent).toBe('true');

  await act(async () => {
    resolvers[0](snapshotData());
  });

  await waitFor(() => expect(screen.getByTestId('p1-loading').textContent).toBe('false'));
});
