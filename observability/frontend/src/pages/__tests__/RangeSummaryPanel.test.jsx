import React from 'react';
import { cleanup, render, screen } from '@testing-library/react';
import { afterEach, expect, test } from 'vitest';
import { RangeSummaryPanel } from '../MetricsMonitorPage';
afterEach(cleanup);
const expected = { from: '2026-11-06T17:05:00Z', to: '2026-11-07T17:35:00Z', systemKey: 'mobile-bank-jiuwen-java' };
const summary = { schemaVersion: 1, state: 'AVAILABLE', reason: 'RECEIVED_INTERVALS', ...expected, value: 2236.493775, count: 4, sum: 8945.9751, sourceUpdatedAt: '2026-11-07T17:05:23Z', freshnessSeconds: 1797, dataStatus: 'STALE', source: 'sql-range-summary-v1', unit: 'ms', aggregation: 'RANGE_MEAN_OVER_RECEIVED_SAMPLES', satisfiesCatalogAggregation: false, label: '整范围可复算样本数' };
test('summary uses restricted wording and has no chart, axis or tooltip', () => {
  render(<RangeSummaryPanel result={{ rangeSummary: summary, rangeSummaryQuery: expected }} />);
  const panel = screen.getByTestId('range-summary');expect(panel).toHaveTextContent('整范围可复算样本数');expect(panel).toHaveTextContent('样本数 4');expect(panel).toHaveTextContent('陈旧样本');
  expect(panel.textContent).not.toMatch(/趋势|曲线|5\s*分钟分布|分钟级/);
  expect(panel.querySelector('canvas,svg,[role="tooltip"],[_echarts_instance_]')).toBeNull();
});
test('old, disabled and bad responses cannot display numeric fallback', () => {
  render(<RangeSummaryPanel result={{ rangeSummary: { ...summary, unit: 's' }, rangeSummaryQuery: expected }} />);
  expect(screen.getByText('范围汇总校验失败')).toBeInTheDocument();expect(screen.queryByText(/2236/)).not.toBeInTheDocument();
});
