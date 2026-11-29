import React from 'react';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, test, vi } from 'vitest';
import { I18nProvider, useI18n } from '../../i18n/I18nProvider';
import { setActiveLocale } from '../../i18n/locale';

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

import DashboardPage from '../DashboardPage';
import { fetchClockSkewRejections, fetchMetricBatch, fetchMetricCatalog } from '../../api/client';

const V84_CONFIG = JSON.parse(
  readFileSync(resolve(process.cwd(), '../../test/observability/fixtures/display-config/display-config-v84-1795883242993.json'), 'utf8')
);

const CATALOG = [
  { metricId: 'USG-003', displayName: '智能体提问次数', dimension: 'D1', semanticType: 'COUNT', displayUnit: '次', targetStatus: 'ACTIVE', target: '>= 1', warningThreshold: '0', riskThreshold: '0', direction: '↑越高越好' },
  { metricId: 'USG-001', displayName: '智能体访问用户数 UV', dimension: 'D1', semanticType: 'COUNT', displayUnit: '人', targetStatus: 'ACTIVE', target: '>= 1', warningThreshold: '0', riskThreshold: '0', direction: '↑越高越好' },
  { metricId: 'REL-016', displayName: '接口总请求量', dimension: 'D4', semanticType: 'COUNT', displayUnit: '次', targetStatus: 'ACTIVE', target: '>= 1', warningThreshold: '0', riskThreshold: '0', direction: '↑越高越好' },
  { metricId: 'REL-001', displayName: '周期峰值TPS', dimension: 'D4', semanticType: 'RATE', displayUnit: 'req/s', targetStatus: 'ACTIVE', target: '<= 100', warningThreshold: '80', riskThreshold: '100', direction: '↓越低越好' },
  { metricId: 'AGT-002', displayName: '智能体执行成功率', dimension: 'D3', semanticType: 'RATIO', displayUnit: '%', target: '>= 99%', targetStatus: 'ACTIVE', warningThreshold: '98%', riskThreshold: '95%', direction: '↑越高越好' },
  { metricId: 'REL-005', displayName: '服务异常报错率', dimension: 'D4', semanticType: 'RATIO', displayUnit: '%', warningThreshold: '1%', riskThreshold: '5%', target: '< 1%', targetStatus: 'ACTIVE', direction: '↓越低越好' },
  { metricId: 'RUN-003', displayName: '首响时间 E2E', dimension: 'D2', semanticType: 'DURATION', unit: 'ms', displayUnit: '毫秒', target: '<= 2000ms', targetStatus: 'ACTIVE', warningThreshold: '2000', riskThreshold: '3000', direction: '↓越低越好' },
  { metricId: 'RUN-004', displayName: 'Model TTFT', dimension: 'D2', semanticType: 'DURATION', unit: 'ms', displayUnit: '毫秒', target: '<= 1000ms', targetStatus: 'ACTIVE', warningThreshold: '800', riskThreshold: '1500', direction: '↓越低越好' },
  { metricId: 'RUN-024', displayName: '单轮平均 Token', dimension: 'D2', semanticType: 'COUNT', displayUnit: 'tokens', target: '<= 2000', targetStatus: 'ACTIVE', warningThreshold: '1500', riskThreshold: '2000', direction: '↓越低越好' },
  { metricId: 'RUN-014', displayName: '周期总 Token', dimension: 'D2', semanticType: 'COUNT', displayUnit: 'tokens', target: '>= 1', targetStatus: 'ACTIVE', warningThreshold: '0', riskThreshold: '0', direction: '↑越高越好' },
  { metricId: 'QLT-011', displayName: 'RAG检索空结果占比', dimension: 'D5', semanticType: 'RATIO', displayUnit: '%', target: '< 5%', targetStatus: 'ACTIVE', warningThreshold: '5%', riskThreshold: '10%', direction: '↓越低越好' },
  { metricId: 'QLT-027', displayName: '兜底拒答触发率', dimension: 'D5', semanticType: 'RATIO', displayUnit: '%', target: '< 5%', targetStatus: 'ACTIVE', warningThreshold: '5%', riskThreshold: '10%', direction: '↓越低越好' },
  { metricId: 'QLT-022', displayName: '答案点踩数', dimension: 'D5', semanticType: 'COUNT', displayUnit: '条回答', target: '<= 10', targetStatus: 'ACTIVE', warningThreshold: '10', riskThreshold: '20', direction: '↓越低越好' },
  { metricId: 'QLT-021', displayName: '答案点赞数', dimension: 'D5', semanticType: 'COUNT', displayUnit: '条回答', target: '>= 1', targetStatus: 'ACTIVE', warningThreshold: '0', riskThreshold: '0', direction: '↑越高越好' },
  { metricId: 'BUS-017', displayName: '检索结果卡曝光次数', dimension: 'D6', semanticType: 'COUNT', displayUnit: '次', target: '>= 1', targetStatus: 'ACTIVE', warningThreshold: '0', riskThreshold: '0', direction: '↑越高越好' },
  { metricId: 'BUS-018', displayName: '跳转外链成功率', dimension: 'D6', semanticType: 'RATIO', displayUnit: '%', target: '>= 90%', targetStatus: 'ACTIVE', warningThreshold: '90%', riskThreshold: '80%', direction: '↑越高越好' },
  { metricId: 'BUS-009', displayName: '业务办理启动次数', dimension: 'D6', semanticType: 'COUNT', displayUnit: '次', target: '>= 1', targetStatus: 'ACTIVE', warningThreshold: '0', riskThreshold: '0', direction: '↑越高越好' },
  { metricId: 'BUS-012', displayName: '业务跳转点击次数', dimension: 'D6', semanticType: 'COUNT', displayUnit: '次', target: '>= 1', targetStatus: 'ACTIVE', warningThreshold: '0', riskThreshold: '0', direction: '↑越高越好' },
];

function sample(metricId, values, opts = {}) {
  return {
    metricId,
    points: values.map((value, i) => ({
      timestamp: new Date(Date.now() - (values.length - i) * 300_000).toISOString(),
      value,
    })),
    status: opts.status || 'FRESH',
    source: 'prometheus',
    sourceUpdatedAt: new Date().toISOString(),
    freshnessSeconds: 2,
    thresholdStatus: opts.thresholdStatus || 'OK',
  };
}

function mockV84Batch() {
  return {
    'USG-003': sample('USG-003', [100, 120, 145]),
    'USG-001': sample('USG-001', [30, 35, 42]),
    'REL-016': sample('REL-016', [200, 240, 280]),
    'REL-001': sample('REL-001', [1.2, 1.5, 1.8]),
    'AGT-002': sample('AGT-002', [99.5, 99.7, 99.8]),
    'REL-005': sample('REL-005', [0.005, 0.06, 0.08], { thresholdStatus: 'RISK' }),
    'RUN-003': sample('RUN-003', [1100, 1200, 1300]),
    'RUN-004': sample('RUN-004', [400, 420, 450]),
    'RUN-024': sample('RUN-024', [480, 500, 520]),
    'RUN-014': sample('RUN-014', [15000, 16000, 18000]),
    'QLT-011': sample('QLT-011', [0.01, 0.012, 0.014]),
    'QLT-027': sample('QLT-027', [0.008, 0.009, 0.01]),
    'QLT-022': sample('QLT-022', [2, 1, 3]),
    'QLT-021': sample('QLT-021', [20, 22, 25]),
    'BUS-017': sample('BUS-017', [18, 22, 26]),
    'BUS-018': sample('BUS-018', [94.0, 95.0, 96.0]),
    'BUS-009': sample('BUS-009', [10, 12, 15]),
    'BUS-012': sample('BUS-012', [14, 16, 18]),
  };
}

function LocaleToggle() {
  const { locale, setLocale } = useI18n();
  return (
    <button
      type="button"
      data-testid="toggle-locale"
      onClick={() => setLocale(locale === 'zh-CN' ? 'en-US' : 'zh-CN')}
    >
      {locale}
    </button>
  );
}

beforeEach(() => {
  displayConfigState.config = V84_CONFIG;
  appState.timeRange = '24h';
  fetchMetricCatalog.mockResolvedValue(CATALOG);
  fetchMetricBatch.mockResolvedValue(mockV84Batch());
  fetchClockSkewRejections.mockResolvedValue({ count: 0, sourceStatus: 'FRESH' });
  localStorage.clear();
  localStorage.setItem('obs.locale', 'zh-CN');
  setActiveLocale('zh-CN');
});

afterEach(() => {
  localStorage.clear();
  setActiveLocale('zh-CN');
});

describe('DashboardPage schemaVersion 2 (v84 config)', () => {
  test('renders diagnosis summary, visible zones A/B/C/D (omits hidden E), primary/secondary metrics, sparklines and breach alerts, and switches locale', async () => {
    const { container } = render(
      <I18nProvider>
        <LocaleToggle />
        <DashboardPage />
      </I18nProvider>
    );

    // 等待样本加载完成：诊断区、A/B/C/D 可见区及 A/B/C/D 卡片主副指标就位
    await waitFor(() => {
      expect(screen.getByTestId('diagnosis-insight-strip')).toHaveAttribute('data-loading', '0');
      expect(screen.getByText('系统健康')).toBeInTheDocument();
    });

    // 隐藏分区 E 不渲染，跳过字母顺序
    expect(screen.queryByText('知识检索')).not.toBeInTheDocument();

    // 中文分区分区名称
    expect(screen.getByText('系统健康')).toBeInTheDocument();
    expect(screen.getByText('AI 性能')).toBeInTheDocument();
    expect(screen.getByText('语义质量')).toBeInTheDocument();
    expect(screen.getByText('业务效果')).toBeInTheDocument();

    // 卡片主指标、副指标及趋势曲线
    const cardADau = screen.getByTitle('智能体提问次数');
    expect(cardADau).toHaveTextContent('365');
    expect(cardADau).toHaveTextContent('访问用户量(UV)');
    expect(cardADau).toHaveTextContent('107');
    expect(container.querySelectorAll('[data-testid="card-spark-block"]').length).toBeGreaterThanOrEqual(9);
    expect(container.querySelectorAll('[data-testid^="card-spark-"]').length).toBeGreaterThanOrEqual(9);

    // 诊断告警反映 REL-005 RISK
    expect(screen.getByTestId('diagnosis-insight-strip').textContent).toMatch(/超阈值|高危|服务异常报错率/);

    // 切换到英文 en-US，检查分区名、卡片别名、告警及隐藏状态保持
    fireEvent.click(screen.getByTestId('toggle-locale'));
    await waitFor(() => {
      expect(screen.getByText('System health')).toBeInTheDocument();
      expect(screen.getByText('AI performance')).toBeInTheDocument();
      expect(screen.getByText('Answer quality')).toBeInTheDocument();
      expect(screen.getByText('Business outcomes')).toBeInTheDocument();
    });
    const cardADauEn = screen.getByTitle('Questions submitted');
    expect(cardADauEn).toHaveTextContent('365');
    expect(cardADauEn).toHaveTextContent('Agent visitors (UV)');
    expect(cardADauEn).toHaveTextContent('107');
    expect(screen.getByTestId('diagnosis-insight-strip').textContent).toMatch(/exceed|threshold|Service error rate/i);
    expect(screen.queryByText('Knowledge retrieval')).not.toBeInTheDocument();
  });
});
