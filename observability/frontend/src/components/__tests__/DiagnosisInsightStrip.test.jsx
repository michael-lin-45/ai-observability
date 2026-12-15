import { beforeEach, expect, test } from 'vitest';
import { render, screen } from '@testing-library/react';
import DiagnosisInsightStrip from '../dashboard/DiagnosisInsightStrip';
import { setObsAiInsightsEnabled } from '../../lib/obsSettings';

// 复位放在 beforeEach：afterEach 里改全局状态时组件仍挂载，会触发 act(...) 告警。
beforeEach(() => {
  setObsAiInsightsEnabled(true);
});

const BREACH_INSIGHT = {
  state: 'breach',
  severity: 'RISK',
  windowLabel: '近 6h',
  headline: '2 项超阈值，最紧急在 系统健康',
  detail: '',
  rows: [
    {
      metricId: 'REL-005', expr: 'REL-005', label: '服务异常报错率', status: 'RISK',
      valueText: '3%', thresholdText: '2%', comparator: '>', deviationPct: 50,
    },
    {
      metricId: 'RUN-003', expr: 'P95(RUN-003)', label: '首个可见内容', status: 'WARN',
      valueText: '900ms', thresholdText: '800ms', comparator: '>', deviationPct: 12,
    },
  ],
  overflow: 0,
};

const UNJUDGABLE_INSIGHT = {
  state: 'unjudgable',
  severity: 'UNKNOWN',
  windowLabel: '近 6h',
  headline: '诊断摘要暂不可判定',
  detail: '共 1 项未参与判定：1 项观察项，不做阈值判定。',
  rows: [],
  overflow: 0,
};

test('uses a tone dot plus a Chinese severity word instead of bare colour words', () => {
  render(<DiagnosisInsightStrip insight={BREACH_INSIGHT} />);
  expect(screen.getByText('高危')).toBeTruthy();
  expect(screen.getByText('预警')).toBeTruthy();
  expect(screen.queryByText('红')).toBeNull();
  expect(screen.queryByText('橙')).toBeNull();
});

test('shows the window label once, in the section header only', () => {
  render(<DiagnosisInsightStrip insight={UNJUDGABLE_INSIGHT} />);
  expect(screen.getAllByText('近 6h')).toHaveLength(1);
});

test('renders the reason breakdown from the headline and detail', () => {
  render(<DiagnosisInsightStrip insight={UNJUDGABLE_INSIGHT} />);
  expect(screen.getByText('诊断摘要暂不可判定')).toBeTruthy();
  expect(screen.getByText(/1 项观察项，不做阈值判定/)).toBeTruthy();
});

test('AI 洞察开启时保留「查看智能诊断 →」与行下钻（现状）', () => {
  setObsAiInsightsEnabled(true);
  render(<DiagnosisInsightStrip insight={{ ...BREACH_INSIGHT, overflow: 2 }} />);

  expect(screen.getByTestId('diagnosis-insight-deeplink')).toBeTruthy();
  expect(screen.getByTestId('diagnosis-overflow-deeplink')).toBeTruthy();
  expect(screen.getByTestId('diagnosis-row-REL-005').tagName).toBe('BUTTON');
});

test('AI 洞察关闭时隐藏全部下钻入口，诊断数据本身仍展示', () => {
  setObsAiInsightsEnabled(false);
  render(<DiagnosisInsightStrip insight={{ ...BREACH_INSIGHT, overflow: 2 }} />);

  // 入口消失
  expect(screen.queryByTestId('diagnosis-insight-deeplink')).toBeNull();
  expect(screen.queryByTestId('diagnosis-overflow-deeplink')).toBeNull();
  // 行退化为纯展示（不再是可点按钮）
  expect(screen.getByTestId('diagnosis-row-REL-005').tagName).toBe('DIV');
  // 数据仍在
  expect(screen.getByText('2 项超阈值，最紧急在 系统健康')).toBeTruthy();
  expect(screen.getByText('服务异常报错率')).toBeTruthy();
});

test('低于阈值告警显示「低 X%」且对小于 1% 的偏离保留两位小数不四舍五入为 0%', () => {
  const lowBreach = {
    ...BREACH_INSIGHT,
    rows: [
      {
        metricId: 'AGT-002', expr: 'AGT-002', label: 'Agent 执行成功率', status: 'RISK',
        valueText: '94.59%', thresholdText: '95%', comparator: '<', deviationPct: 0.4316,
      },
      {
        metricId: 'QLT-027', expr: 'QLT-027', label: '兜底拒答触发率', status: 'WARN',
        valueText: '6.13%', thresholdText: '6%', comparator: '>', deviationPct: 2.167,
      },
    ],
  };
  render(<DiagnosisInsightStrip insight={lowBreach} />);
  expect(screen.getByText('低 0.43%')).toBeTruthy();
  expect(screen.getByText('超 2%')).toBeTruthy();
});
