import React from 'react';
import { describe, it, expect, afterEach } from 'vitest';
import { render, screen, fireEvent, cleanup } from '@testing-library/react';
import {
  CUMULATIVE_SELECTED_PERIOD_RATIOS,
  formatAggregationReason,
  formatCoverageBadge,
  isServerGovernedMultiSystem,
  reduceMetricResult,
  toMetricView,
} from '../pages/metric-monitor/metricMonitorModel';
import {
  buildDiagnosisInsight,
  collectCockpitScanItems,
} from '../pages/display-config/diagnosisInsight';
import { buildSamples } from '../pages/display-config/evaluateDashboard';
import CrossSystemCoverageBadge from '../components/metrics/CrossSystemCoverageBadge';
import { I18nProvider } from '../i18n/I18nProvider';
import { setActiveLocale } from '../i18n/locale';

afterEach(() => {
  cleanup();
  setActiveLocale('zh-CN');
});

const RUN_004_ENTRY = {
  metricId: 'RUN-004',
  displayName: '模型首Token时延 TTFT',
  unit: 'ms',
  displayUnit: 'ms',
  instrument: 'TIMER',
  semanticType: 'LATENCY',
  direction: '越低越好',
  targetStatus: 'ACTIVE',
  warningThreshold: '100',
  riskThreshold: '150',
};

const USG_001_ENTRY = {
  metricId: 'USG-001',
  displayName: '活跃用户数 UV',
  unit: '人',
  displayUnit: '人',
  instrument: 'GAUGE',
  semanticType: 'DISTINCT_COUNT',
  aggregation: 'distinct',
  direction: '越高越好',
  targetStatus: 'ACTIVE',
  warningThreshold: '100',
  riskThreshold: '50',
};

const REL_016_ENTRY = {
  metricId: 'REL-016',
  displayName: '接口总请求量',
  unit: '次',
  displayUnit: '次',
  instrument: 'COUNTER',
  semanticType: 'COUNT',
  aggregation: 'sum',
  direction: '仅观察',
};

const SYSTEM_DISPLAYS = {
  A: '手机银行',
  B: '信用卡',
};

const SYSTEM_DISPLAYS_EN = {
  A: 'Mobile Bank',
  B: 'Credit Card',
};

describe('P3 metricMonitorModel: server-governed multi-system reduction', () => {
  it('detects server-governed multi-system results only when both ruleVersion and coverage exist', () => {
    expect(isServerGovernedMultiSystem({ ruleVersion: '87.1', coverage: 'FULL' })).toBe(true);
    expect(isServerGovernedMultiSystem({ coverage: 'FULL' })).toBe(false);
    expect(isServerGovernedMultiSystem({ ruleVersion: '87.1' })).toBe(false);
    expect(isServerGovernedMultiSystem(null)).toBe(false);
  });

  it('uses authoritative server aggregatedValue for FULL coverage without secondary point re-merging', () => {
    const result = {
      metricId: 'REL-016',
      status: 'FRESH',
      coverage: 'FULL',
      ruleVersion: '87.1',
      aggregationMethod: 'SUM',
      aggregatedValue: 1100,
      partialValue: null,
      contributingSystems: ['A', 'B'],
      missingSystems: {},
      perSystemValues: {
        A: { value: 1000, status: 'FRESH' },
        B: { value: 100, status: 'FRESH' },
      },
      // Deliberately conflicting raw points to prove frontend does NOT re-sum them
      points: [
        { timestamp: '2026-12-24T10:00:00Z', value: 9999, system_key: 'A' },
        { timestamp: '2026-12-24T10:00:00Z', value: 8888, system_key: 'B' },
      ],
    };

    const reduced = reduceMetricResult(REL_016_ENTRY, result);
    expect(reduced.serverGoverned).toBe(true);
    expect(reduced.coverage).toBe('FULL');
    expect(reduced.value).toBe(1100);
    expect(reduced.partialValue).toBeNull();
    expect(reduced.contributingSystems).toEqual(['A', 'B']);
    expect(reduced.status).toBe('FRESH');
  });

  it('handles C06 PARTIAL coverage for RUN-004 (180ms): value stays null, partialValue=180, bilingual badge accurate', () => {
    const result = {
      metricId: 'RUN-004',
      status: 'FRESH',
      coverage: 'PARTIAL',
      ruleVersion: '87.1',
      aggregationMethod: 'SAMPLE_H',
      aggregatedValue: null,
      partialValue: 180,
      contributingSystems: ['A'],
      missingSystems: { B: 'MISSING_SAMPLES' },
      perSystemValues: {
        A: { value: 180, status: 'FRESH', count: 10, sum: 1800, p50: 150, p95: 180, p99: 180 },
        B: { value: null, status: 'NO_DATA' },
      },
      reason: 'MISSING_SAMPLES',
      thresholdStatus: 'RISK',
      points: [{ timestamp: '2026-12-24T10:00:00Z', value: 180, count: 10, sum: 1800, system_key: 'A' }],
    };

    const reduced = reduceMetricResult(RUN_004_ENTRY, result);
    expect(reduced.coverage).toBe('PARTIAL');
    expect(reduced.value).toBeNull();
    expect(reduced.partialValue).toBe(180);
    expect(reduced.contributingSystems).toEqual(['A']);
    expect(reduced.missingSystems).toEqual({ B: 'MISSING_SAMPLES' });
    expect(reduced.reason).toBe('MISSING_SAMPLES');
    expect(reduced.status).toBe('FRESH');

    const zhBadge = formatCoverageBadge(reduced, 2, SYSTEM_DISPLAYS, 'zh-CN');
    expect(zhBadge.label).toBe('部分样本 · 1/2 · 手机银行');
    expect(zhBadge.detail).toContain('信用卡（缺样本）');

    const enBadge = formatCoverageBadge(reduced, 2, SYSTEM_DISPLAYS_EN, 'en-US');
    expect(enBadge.label).toBe('Partial · 1/2 · Mobile Bank');
    expect(enBadge.detail).toContain('Credit Card: Missing samples');

    // toMetricView must keep current null and exclude from health counts
    const view = toMetricView(RUN_004_ENTRY, result);
    expect(view.current).toBeNull();
    expect(view.classification.includeInHealth).toBe(false);
    expect(view.classification.thresholdState).toBe('UNKNOWN');
  });

  it('handles SPLIT_ONLY reasons (DECISION_REQUIRED, INCOMPATIBLE_DEFINITION, MISSING_UNIFIED_IDENTITY with perSystemSumHint, MISSING_OPERAND, UNREGISTERED_AGGREGATION_RULE)', () => {
    const cases = [
      ['DECISION_REQUIRED', '口径待确认 · 仅分列', 'Definition pending · Split only'],
      ['INCOMPATIBLE_DEFINITION', '口径冲突 · 仅分列', 'Incompatible definitions · Split only'],
      ['MISSING_UNIFIED_IDENTITY', '缺统一身份 · 仅分列', 'No unified identity · Split only'],
      ['MISSING_OPERAND', '缺可合并证据 · 仅分列', 'Missing merge evidence · Split only'],
      ['INCOMPATIBLE_BUCKETS', '缺可合并证据 · 仅分列', 'Missing merge evidence · Split only'],
      ['UNREGISTERED_AGGREGATION_RULE', '未登记跨系统规则 · 仅分列', 'Unregistered rule · Split only'],
    ];

    for (const [reason, expectedZh, expectedEn] of cases) {
      expect(formatAggregationReason(reason, 'zh-CN')).toBe(expectedZh);
      expect(formatAggregationReason(reason, 'en-US')).toBe(expectedEn);
    }

    // C07 UV without unified identity: perSystemSumHint is preserved, value is strictly null
    const uvResult = {
      metricId: 'USG-001',
      status: 'FRESH',
      coverage: 'SPLIT_ONLY',
      ruleVersion: '87.1',
      aggregatedValue: null,
      partialValue: null,
      contributingSystems: ['A', 'B'],
      missingSystems: {},
      perSystemValues: {
        A: { value: 100, status: 'FRESH' },
        B: { value: 50, status: 'FRESH' },
      },
      reason: 'MISSING_UNIFIED_IDENTITY',
      perSystemSumHint: 150,
    };

    const reduced = reduceMetricResult(USG_001_ENTRY, uvResult);
    expect(reduced.coverage).toBe('SPLIT_ONLY');
    expect(reduced.value).toBeNull();
    expect(reduced.partialValue).toBeNull();
    expect(reduced.perSystemSumHint).toBe(150);
    expect(formatCoverageBadge(reduced, 2, SYSTEM_DISPLAYS, 'zh-CN').label).toBe('缺统一身份 · 仅分列');
    expect(formatCoverageBadge(reduced, 2, SYSTEM_DISPLAYS_EN, 'en-US').label).toBe('No unified identity · Split only');
  });

  it('preserves UNAVAILABLE overriding sibling FRESH and never promotes WAITING_* to FRESH or numeric', () => {
    const unavailableResult = {
      metricId: 'RUN-004',
      status: 'UNAVAILABLE',
      coverage: 'UNAVAILABLE',
      ruleVersion: '87.1',
      aggregatedValue: 180, // even if mis-populated, UNAVAILABLE status must block numeric value
      partialValue: 180,
      contributingSystems: ['A'],
      missingSystems: { B: 'SOURCE_UNAVAILABLE' },
      perSystemValues: {
        A: { value: 180, status: 'FRESH' },
        B: { value: null, status: 'UNAVAILABLE' },
      },
      reason: 'SOURCE_UNAVAILABLE',
    };
    const reducedUnavailable = reduceMetricResult(RUN_004_ENTRY, unavailableResult);
    expect(reducedUnavailable.status).toBe('UNAVAILABLE');
    expect(reducedUnavailable.value).toBeNull();
    expect(reducedUnavailable.partialValue).toBeNull();
    expect(formatCoverageBadge(reducedUnavailable, 2, SYSTEM_DISPLAYS, 'zh-CN').label).toBe('来源不可用');
    expect(formatCoverageBadge(reducedUnavailable, 2, SYSTEM_DISPLAYS_EN, 'en-US').label).toBe('Source unavailable');

    for (const waitStatus of ['WAITING_SOURCE', 'WAITING_EXTERNAL']) {
      const waitResult = {
        metricId: 'BUS-019',
        status: waitStatus,
        coverage: 'WAITING',
        ruleVersion: '87.1',
        aggregatedValue: 0.95,
        partialValue: null,
        contributingSystems: [],
        missingSystems: { A: waitStatus, B: waitStatus },
        perSystemValues: {},
        reason: waitStatus,
      };
      const reducedWait = reduceMetricResult({ metricId: 'BUS-019', displayUnit: '%' }, waitResult);
      expect(reducedWait.status).toBe(waitStatus);
      expect(reducedWait.value).toBeNull();
      expect(reducedWait.partialValue).toBeNull();
      expect(formatCoverageBadge(reducedWait, 2, SYSTEM_DISPLAYS, 'zh-CN').label).toBe('等待来源');
      expect(formatCoverageBadge(reducedWait, 2, SYSTEM_DISPLAYS_EN, 'en-US').label).toBe('Waiting source');
    }
  });
});

describe('P3 cumulative selected-period ratio fix (no 5m bucket double-weighting)', () => {
  it('includes all 14 selected-period cumulative ratio metrics in CUMULATIVE_SELECTED_PERIOD_RATIOS', () => {
    const expected = [
      'USG-006', 'USG-014', 'USG-015', 'USG-016', 'USG-017',
      'BUS-003', 'BUS-008', 'BUS-012', 'BUS-015', 'BUS-017', 'BUS-021',
      'QLT-023', 'QLT-027', 'QLT-031',
    ];
    for (const id of expected) {
      expect(CUMULATIVE_SELECTED_PERIOD_RATIOS.has(id)).toBe(true);
    }
  });

  it('takes latest cumulative snapshot for USG-014 and BUS-008 instead of double-weighting 5m buckets', () => {
    const usg014Entry = {
      metricId: 'USG-014',
      displayUnit: '%',
      semanticType: 'RATIO',
      aggregation: 'ratio',
    };
    const bus008Entry = {
      metricId: 'BUS-008',
      displayUnit: '%',
      semanticType: 'RATIO',
      aggregation: 'ratio',
    };
    // Legacy single-system payload (no ruleVersion/coverage): cumulative snapshots at t1 and t2.
    // Naive weightedRatio would compute (0.2*10 + 0.5*20) / (10+20) = 0.40;
    // Correct cumulative snapshot takes the latest point: 0.50.
    const legacyPayload = {
      status: 'FRESH',
      points: [
        { timestamp: '2026-12-24T10:00:00Z', value: 0.2, count: 10 },
        { timestamp: '2026-12-24T10:05:00Z', value: 0.5, count: 20 },
      ],
    };

    expect(reduceMetricResult(usg014Entry, legacyPayload).value).toBeCloseTo(0.5, 6);
    expect(reduceMetricResult(bus008Entry, legacyPayload).value).toBeCloseTo(0.5, 6);
  });
});

describe('P3 diagnosisInsight: excludes PARTIAL and SPLIT_ONLY from full-scope alerts', () => {
  const config = {
    dashboard: {
      zones: [
        {
          id: 'z-perf',
          name: '性能与增长',
          cards: [
            { id: 'c-ttft', title: '模型 TTFT', primary: { expr: 'RUN-004' }, secondary: [] },
            { id: 'c-uv', title: '活跃用户数', primary: { expr: 'USG-001' }, secondary: [] },
          ],
        },
      ],
    },
  };

  it('never triggers full-scope RISK/WARN breaches for PARTIAL or SPLIT_ONLY metrics, while noting coverage reasons', () => {
    const batch = {
      'RUN-004': {
        metricId: 'RUN-004',
        status: 'FRESH',
        coverage: 'PARTIAL',
        ruleVersion: '87.1',
        aggregatedValue: null,
        partialValue: 180, // exceeds riskThreshold=150, but MUST NOT alarm!
        contributingSystems: ['A'],
        missingSystems: { B: 'MISSING_SAMPLES' },
        perSystemValues: { A: { value: 180, status: 'FRESH' }, B: { value: null, status: 'NO_DATA' } },
        reason: 'MISSING_SAMPLES',
      },
      'USG-001': {
        metricId: 'USG-001',
        status: 'FRESH',
        coverage: 'SPLIT_ONLY',
        ruleVersion: '87.1',
        aggregatedValue: null,
        partialValue: null,
        contributingSystems: ['A', 'B'],
        missingSystems: {},
        perSystemValues: { A: { value: 10, status: 'FRESH' }, B: { value: 20, status: 'FRESH' } },
        reason: 'MISSING_UNIFIED_IDENTITY',
        perSystemSumHint: 30, // below riskThreshold=50, MUST NOT alarm!
      },
    };

    const samples = buildSamples(batch, null, [RUN_004_ENTRY, USG_001_ENTRY]);
    const scanned = collectCockpitScanItems(config, samples, new Map([
      ['RUN-004', RUN_004_ENTRY],
      ['USG-001', USG_001_ENTRY],
    ]));

    expect(scanned).toHaveLength(2);
    expect(scanned[0].judgeable).toBe(false);
    expect(scanned[0].status).toBe('UNKNOWN');
    expect(scanned[0].unjudgedReason).toBe('PARTIAL_COVERAGE');
    expect(scanned[1].judgeable).toBe(false);
    expect(scanned[1].status).toBe('UNKNOWN');
    expect(scanned[1].unjudgedReason).toBe('SPLIT_ONLY_COVERAGE');

    const insight = buildDiagnosisInsight({
      config,
      samples,
      catalogEntries: [RUN_004_ENTRY, USG_001_ENTRY],
    });
    expect(insight.state).toBe('unjudgable');
    expect(insight.severity).toBe('UNKNOWN');
    expect(insight.rows).toEqual([]);
    expect(insight.reasons.PARTIAL_COVERAGE).toBe(1);
    expect(insight.reasons.SPLIT_ONLY_COVERAGE).toBe(1);
    expect(insight.detail).toContain('部分样本覆盖');
    expect(insight.detail).toContain('仅分列展示');
  });

  it('still excludes PARTIAL/SPLIT_ONLY even if a raw sample object mistakenly carries a numeric value', () => {
    const poisonedSamples = {
      'RUN-004': { value: 999, status: 'FRESH', coverage: 'PARTIAL' },
      'USG-001': { value: 1, status: 'FRESH', coverage: 'SPLIT_ONLY' },
    };
    const insight = buildDiagnosisInsight({
      config,
      samples: poisonedSamples,
      catalogEntries: [RUN_004_ENTRY, USG_001_ENTRY],
    });
    expect(insight.rows).toEqual([]);
    expect(insight.severity).toBe('UNKNOWN');
  });
});

describe('P3 CrossSystemCoverageBadge UI', () => {
  it('renders ZH PARTIAL badge, partial value (never labeled 总计), missing reason, and expandable breakdown', () => {
    const reduction = {
      coverage: 'PARTIAL',
      value: null,
      partialValue: 180,
      contributingSystems: ['A'],
      missingSystems: { B: 'MISSING_SAMPLES' },
      perSystemValues: {
        A: { value: 180, status: 'FRESH' },
        B: { value: null, status: 'NO_DATA' },
      },
      reason: 'MISSING_SAMPLES',
      ruleVersion: '87.1',
      serverGoverned: true,
    };

    render(
      <I18nProvider>
        <CrossSystemCoverageBadge
          reduction={reduction}
          entry={RUN_004_ENTRY}
          totalSystems={2}
          systemDisplays={SYSTEM_DISPLAYS}
          locale="zh-CN"
        />
      </I18nProvider>,
    );

    expect(screen.getByTestId('coverage-badge').textContent).toBe('部分样本 · 1/2 · 手机银行');
    const partialEl = screen.getByTestId('partial-value');
    expect(partialEl.textContent).toContain('部分样本值：');
    expect(partialEl.textContent).toContain('180.0ms');
    expect(partialEl.textContent).not.toContain('总计');
    expect(screen.getByTestId('missing-systems').textContent).toContain('信用卡（缺样本）');

    // Expand breakdown
    expect(screen.queryByTestId('per-system-breakdown')).toBeNull();
    fireEvent.click(screen.getByTestId('breakdown-toggle'));
    expect(screen.getByTestId('per-system-breakdown')).toBeTruthy();
    expect(screen.getByTestId('breakdown-row-A').textContent).toContain('手机银行');
    expect(screen.getByTestId('breakdown-row-B').textContent).toContain('缺样本');
  });

  it('renders EN PARTIAL and SPLIT_ONLY with perSystemSumHint and never labels partial as Total', () => {
    const partialReduction = {
      coverage: 'PARTIAL',
      value: null,
      partialValue: 180,
      contributingSystems: ['A'],
      missingSystems: { B: 'NOT_APPLICABLE' },
      perSystemValues: {
        A: { value: 180, status: 'FRESH' },
        B: { value: null, status: 'NO_DATA' },
      },
      reason: 'NOT_APPLICABLE',
      ruleVersion: '87.1',
      serverGoverned: true,
    };

    const { rerender } = render(
      <I18nProvider>
        <CrossSystemCoverageBadge
          reduction={partialReduction}
          entry={RUN_004_ENTRY}
          totalSystems={2}
          systemDisplays={SYSTEM_DISPLAYS_EN}
          locale="en-US"
        />
      </I18nProvider>,
    );

    expect(screen.getByTestId('coverage-badge').textContent).toBe('Partial · 1/2 · Mobile Bank');
    expect(screen.getByTestId('partial-value').textContent).toContain('Partial value:');
    expect(screen.getByTestId('partial-value').textContent).not.toContain('Total');
    expect(screen.getByTestId('missing-systems').textContent).toContain('Credit Card: Not applicable');

    const splitReduction = {
      coverage: 'SPLIT_ONLY',
      value: null,
      partialValue: null,
      contributingSystems: ['A', 'B'],
      missingSystems: {},
      perSystemValues: {
        A: { value: 100, status: 'FRESH' },
        B: { value: 50, status: 'FRESH' },
      },
      reason: 'MISSING_UNIFIED_IDENTITY',
      perSystemSumHint: 150,
      ruleVersion: '87.1',
      serverGoverned: true,
    };

    rerender(
      <I18nProvider>
        <CrossSystemCoverageBadge
          reduction={splitReduction}
          entry={USG_001_ENTRY}
          totalSystems={2}
          systemDisplays={SYSTEM_DISPLAYS_EN}
          locale="en-US"
        />
      </I18nProvider>,
    );

    expect(screen.getByTestId('coverage-badge').textContent).toBe('No unified identity · Split only');
    expect(screen.getByTestId('per-system-sum-hint').textContent).toContain('Sum of systems (may overlap):');
    expect(screen.getByTestId('per-system-breakdown')).toBeTruthy();
    expect(screen.getByTestId('breakdown-row-A').textContent).toContain('Mobile Bank');
    expect(screen.getByTestId('breakdown-row-B').textContent).toContain('Credit Card');
  });

  it('renders expandable Breakdown toggle for multi-system FULL coverage and hides chrome for single-system FULL', () => {
    const multiFull = {
      coverage: 'FULL',
      value: 1100,
      partialValue: null,
      contributingSystems: ['A', 'B'],
      missingSystems: {},
      perSystemValues: {
        A: { value: 1000, status: 'FRESH' },
        B: { value: 100, status: 'FRESH' },
      },
      ruleVersion: '87.1',
      serverGoverned: true,
    };

    const { rerender, container } = render(
      <I18nProvider>
        <CrossSystemCoverageBadge
          reduction={multiFull}
          entry={REL_016_ENTRY}
          totalSystems={2}
          systemDisplays={SYSTEM_DISPLAYS}
          locale="zh-CN"
        />
      </I18nProvider>,
    );

    expect(screen.getByTestId('breakdown-toggle').textContent).toBe('按系统明细 (2)');
    fireEvent.click(screen.getByTestId('breakdown-toggle'));
    expect(screen.getByTestId('breakdown-row-A').textContent).toContain('1000');
    expect(screen.getByTestId('breakdown-row-B').textContent).toContain('100');

    const singleFull = {
      coverage: 'FULL',
      value: 1000,
      partialValue: null,
      contributingSystems: ['A'],
      missingSystems: {},
      perSystemValues: { A: { value: 1000, status: 'FRESH' } },
      ruleVersion: '87.1',
      serverGoverned: true,
    };

    rerender(
      <I18nProvider>
        <CrossSystemCoverageBadge
          reduction={singleFull}
          entry={REL_016_ENTRY}
          totalSystems={1}
          systemDisplays={SYSTEM_DISPLAYS}
          locale="zh-CN"
        />
      </I18nProvider>,
    );
    expect(container.querySelector('[data-testid="cross-system-coverage"]')).toBeNull();
  });
});
