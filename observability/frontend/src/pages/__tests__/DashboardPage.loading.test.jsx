import React from 'react';
import { render, screen, waitFor } from '@testing-library/react';
import { beforeEach, describe, expect, test, vi } from 'vitest';

const displayConfigState = vi.hoisted(() => ({ config: null }));
const appState = vi.hoisted(() => ({ timeRange: '24h' }));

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

import DashboardPage, { emptyTextForStatus } from '../DashboardPage';
import { fetchClockSkewRejections, fetchMetricBatch, fetchMetricCatalog } from '../../api/client';

/**
 * 总览大屏首屏：加载态 vs 真空态（0915 空态误导修复的页面级验证）
 *
 * 验收对照 `docs/reviews/观测站首屏慢与空态误导-诊断与修复方案-0915.md` §3.3：
 *   1. 首屏加载期间「暂无数据」出现次数 = 0
 *   4. 加载完成后的真实无数据仍显示「暂无数据」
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

function deferred() {
  let resolve;
  const promise = new Promise((r) => { resolve = r; });
  return { promise, resolve };
}

beforeEach(() => {
  displayConfigState.config = CONFIG;
  appState.timeRange = '24h';
  fetchMetricCatalog.mockReset();
  fetchMetricBatch.mockReset();
  fetchClockSkewRejections.mockReset();
  fetchMetricCatalog.mockResolvedValue(CATALOG);
  fetchClockSkewRejections.mockResolvedValue({ count: 0, sourceStatus: 'FRESH' });
});

describe('总览大屏首屏', () => {
  test('★ 首屏 batch 未返回期间：出现骨架，且「暂无数据」一次都不出现', async () => {
    const d = deferred();
    fetchMetricBatch.mockReturnValue(d.promise);

    render(<DashboardPage />);

    await waitFor(() => expect(screen.getAllByTestId('metric-card-skeleton').length).toBeGreaterThan(0));
    await waitFor(() => expect(fetchMetricBatch).toHaveBeenCalledTimes(1));

    // 核心断言：还在飞的时候，一个字都不能说成「暂无数据」
    expect(screen.queryAllByText('暂无数据')).toHaveLength(0);

    d.resolve({ 'USG-002': { status: 'NO_DATA', points: [] } });
    await waitFor(() => expect(screen.queryByTestId('metric-card-skeleton')).toBeNull());
  });

  test('★ 加载结束后确实无数据 ⇒ 仍显示「暂无数据」（真空态不被吃掉）', async () => {
    fetchMetricBatch.mockResolvedValue({ 'USG-002': { status: 'NO_DATA', points: [] } });

    render(<DashboardPage />);

    await waitFor(() => expect(screen.getAllByText('暂无数据').length).toBeGreaterThan(0));
    expect(screen.queryByTestId('metric-card-skeleton')).toBeNull();
  });

  test('加载结束、有真实值 ⇒ 渲染数值，不出现空态文案', async () => {
    fetchMetricBatch.mockResolvedValue({
      'USG-002': { status: 'FRESH', points: [{ timestamp: new Date().toISOString(), value: 42, tags: {} }] },
    });

    render(<DashboardPage />);

    await waitFor(() => expect(screen.getByText('42')).toBeInTheDocument());
    expect(screen.queryAllByText('暂无数据')).toHaveLength(0);
    expect(screen.queryByTestId('metric-card-skeleton')).toBeNull();
  });

  test('延迟卡显示持久台账剔除数，count 查询失败时不伪造为 0', async () => {
    displayConfigState.config = {
      dashboard: { zones: [{
        id: 'Z1', kind: 'kpi', name: 'AI 性能', color: '#1677ff',
        cards: [{ id: 'ttft', title: '模型首 Token 延迟', primary: { expr: 'RUN-004' }, secondary: [] }],
      }] },
    };
    fetchMetricCatalog.mockResolvedValue([{
      metricId: 'RUN-004', displayName: '模型首 Token 延迟', instrument: 'HISTOGRAM',
      semanticType: 'LATENCY', unit: 'ms', displayUnit: 'ms',
    }]);
    fetchMetricBatch.mockResolvedValue({
      'RUN-004': { status: 'FRESH', points: [{ timestamp: new Date().toISOString(), value: 1250, tags: {} }] },
    });
    fetchClockSkewRejections.mockResolvedValueOnce({ count: 12, sourceStatus: 'FRESH' });
    const view = render(<DashboardPage />);

    expect(await screen.findByTestId('metric-clock-skew-rejections')).toHaveTextContent('因时钟偏移剔除 12 条');
    view.unmount();

    fetchClockSkewRejections.mockRejectedValueOnce(new Error('ledger unavailable'));
    render(<DashboardPage />);
    await waitFor(() => expect(fetchClockSkewRejections).toHaveBeenCalledTimes(2));
    expect(screen.queryByTestId('metric-clock-skew-rejections')).toBeNull();
  });

  test('未拿到展示配置时不误报空数据，而是说明在加载配置', async () => {
    displayConfigState.config = null;
    fetchMetricBatch.mockResolvedValue({});

    render(<DashboardPage />);
    // 让挂载期的异步状态落定，避免 act() 噪音
    await waitFor(() => expect(fetchMetricCatalog).toHaveBeenCalled());

    expect(screen.getByText('正在加载展示配置…')).toBeInTheDocument();
    expect(screen.queryAllByText('暂无数据')).toHaveLength(0);
  });
});

describe('卡片空文案', () => {
  test('LOADING 有自己的文案，不借用「暂无数据」', () => {
    expect(emptyTextForStatus('LOADING')).not.toBe('暂无数据');
  });

  test('NO_DATA 与 EMPTY 仍是「暂无数据」口径（真空态文案不变）', () => {
    expect(emptyTextForStatus('NO_DATA')).toBe('暂无数据');
    expect(emptyTextForStatus('EMPTY')).toBe('暂无数据');
  });
});
