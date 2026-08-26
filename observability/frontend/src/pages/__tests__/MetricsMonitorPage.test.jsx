import React from 'react';
import { render, screen, fireEvent, waitFor } from '@testing-library/react';
import { expect, test, vi } from 'vitest';
import MetricsMonitorPage from '../MetricsMonitorPage';

vi.mock('../../api/client', () => ({
  fetchMetricCatalog: vi.fn(),
  fetchRealtimeMetrics: vi.fn(),
  fetchGovernedMetric: vi.fn(),
}));

import {
  fetchMetricCatalog,
  fetchRealtimeMetrics,
  fetchGovernedMetric,
} from '../../api/client';

const SAMPLE_CATALOG = [
  {
    metricId: 'USG-002', canonicalMetricId: 'USG-002', displayName: '智能体页面访问次数 PV',
    canonicalName: 'ai.agent.access.page.count', dimension: 'D1', subDimension: '访问与激活',
    semanticType: 'COUNT', instrument: 'COUNTER', unit: '1', displayUnit: '次', status: 'AVAILABLE',
    implementationPriority: 'STANDARD', businessPriority: '高', definition: '按页面打开/切换事件计数。',
    numerator: '', denominator: '', aggregation: 'Sum', dataSource: '前端/网关/数仓', collection: 'FrontendBusinessEvent + SessionEvent', securityLevel: '内部',
  },
  {
    metricId: 'RUN-002', canonicalMetricId: 'RUN-002', displayName: '单轮交互全链路平均耗时',
    canonicalName: 'gen_ai.client.operation.duration', dimension: 'D2', subDimension: '端到端体验',
    semanticType: 'DURATION', instrument: 'TIMER', unit: 'ms', displayUnit: 'ms', status: 'AVAILABLE',
    implementationPriority: 'STANDARD', businessPriority: '高', definition: '服务收到请求到服务端最终响应完成。',
    numerator: '', denominator: '', aggregation: 'Percentile', dataSource: 'OTel', collection: 'GenAIObservation', securityLevel: '内部',
  },
  {
    metricId: 'QLT-003', canonicalMetricId: 'QLT-003', displayName: '意图识别准确率',
    canonicalName: 'ai.agent.intent.accuracy', dimension: 'D5', subDimension: '意图与输入理解',
    semanticType: 'RATIO', instrument: 'DERIVED', unit: '1', displayUnit: '%', status: 'WAITING_EVALUATION',
    implementationPriority: 'STANDARD', businessPriority: '高', definition: '需评测系统输出后计算。',
    numerator: '正确意图数', denominator: '评测样本数', aggregation: 'Ratio', dataSource: '评测系统', collection: 'EvaluationSystem', securityLevel: '内部',
  },
];

const SAMPLE_REALTIME = {
  requestCount: 1200,
  avgLatency: 685,
  errorRate: 0.0012,
  intentAccuracy: null,
  agentCallCount: 340,
};

function mockOk() {
  fetchMetricCatalog.mockResolvedValue(SAMPLE_CATALOG);
  fetchRealtimeMetrics.mockResolvedValue(SAMPLE_REALTIME);
  fetchGovernedMetric.mockImplementation((id) => Promise.resolve({
    metricId: id,
    // 序列让 delta ≈ +0.5%，kind=ok（绿"正常"），USG-002/RUN-002 均落入 tile 的"正常"label
    points: [
      { timestamp: new Date(Date.now() - 7200_000).toISOString(), value: 100 },
      { timestamp: new Date(Date.now() - 3600_000).toISOString(), value: 101 },
      { timestamp: new Date(Date.now()).toISOString(), value: 100.5 },
    ],
    status: 'FRESH',
    source: 'prometheus',
  }));
}

test('renders metric tiles with ids, values and honest waiting states', async () => {
  mockOk();
  render(<MetricsMonitorPage />);
  // 三个样本指标全部渲染
  await waitFor(() => expect(screen.getByText('USG-002')).toBeInTheDocument());
  expect(screen.getByText('RUN-002')).toBeInTheDocument();
  expect(screen.getByText('QLT-003')).toBeInTheDocument();
  // 命中数 = 3
  expect(screen.getByTestId('hit-count').textContent).toBe('3');
  // QLT-003（WAITING_EVALUATION）如实显示「待评测」，不渲染为 0 或正常
  expect(screen.getByText('待评测')).toBeInTheDocument();
  const qltTile = screen.getByText('QLT-003').closest('[data-testid="metric-tile"]');
  expect(qltTile.textContent).toContain('待评测');
  expect(qltTile.textContent).not.toContain('正常');
  // 有真实值的指标（USG-002、RUN-002）显示「正常」徽标（exact 匹配 tile 内 span；顶部 chip 文字"正常 78"不匹配）
  expect(screen.getAllByText('正常').length).toBe(2);
});

test('filters by dimension and shows sub-dimension chips', async () => {
  mockOk();
  render(<MetricsMonitorPage />);
  await waitFor(() => expect(screen.getByText('USG-002')).toBeInTheDocument());
  // antd Segmented 渲染含多个含"D2 运行性能"文本的元素（label + inner div），用 getAllByText[0]
  fireEvent.click(screen.getAllByText('D2 运行性能')[0]);
  await waitFor(() => expect(screen.getByTestId('hit-count').textContent).toBe('1'));
  expect(screen.queryByText('USG-002')).not.toBeInTheDocument();
  // 二级维度 chip「端到端体验」出现（卡片上也显示该文本 → 至少 1 处）
  expect(screen.getAllByText('端到端体验').length).toBeGreaterThan(0);
});

test('search matches name/id/definition and shows empty state when none match', async () => {
  mockOk();
  render(<MetricsMonitorPage />);
  await waitFor(() => expect(screen.getByText('USG-002')).toBeInTheDocument());
  // 按 metric_id 搜索
  fireEvent.change(screen.getByPlaceholderText('搜索指标名称 / ID / 口径'), { target: { value: 'RUN-002' } });
  await waitFor(() => expect(screen.getByTestId('hit-count').textContent).toBe('1'));
  // 按口径关键词搜索（QLT-003 的 definition 含「评测」）
  fireEvent.change(screen.getByPlaceholderText('搜索指标名称 / ID / 口径'), { target: { value: '评测系统' } });
  await waitFor(() => expect(screen.getByTestId('hit-count').textContent).toBe('1'));
  expect(screen.getByText('QLT-003')).toBeInTheDocument();
  // 无命中 → 空态文案
  fireEvent.change(screen.getByPlaceholderText('搜索指标名称 / ID / 口径'), { target: { value: '不存在的指标xyz' } });
  await waitFor(() => expect(screen.getByTestId('hit-count').textContent).toBe('0'));
  expect(screen.getByText(/没有命中指标/)).toBeInTheDocument();
});

test('delta uses four-quadrant semantics: latency up = red (bad)', async () => {
  mockOk();
  render(<MetricsMonitorPage />);
  await waitFor(() => expect(screen.getByText('RUN-002')).toBeInTheDocument());
  // RUN-002 dir=down，序列 100→120→110：环比 = (110-100)/100 = +10% → 升 = 坏 = 红
  const tile = screen.getByText('RUN-002').closest('[data-testid="metric-tile"]');
  const delta = tile.querySelector('[data-testid="metric-delta"]');
  expect(delta.style.color).toBe('rgb(207, 19, 34)');
  expect(delta.textContent).toContain('↑');
});

test('marks mock fallback when backend is unreachable', async () => {
  fetchMetricCatalog.mockRejectedValue(new Error('ECONNREFUSED'));
  fetchRealtimeMetrics.mockRejectedValue(new Error('ECONNREFUSED'));
  render(<MetricsMonitorPage />);
  await waitFor(() => expect(screen.getAllByText(/模拟数据/).length).toBeGreaterThan(0));
  expect(screen.getByText('数据加载失败')).toBeInTheDocument();
});
