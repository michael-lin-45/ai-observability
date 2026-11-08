import React from 'react';
import { cleanup, render } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import echarts from '../../lib/echarts';
import { TrendChart } from '../MetricsMonitorPage';
import { toMetricView } from '../metric-monitor/metricMonitorModel';
import retained from './fixtures/run005-d39.json';
import { readRangeSummary } from '../metric-monitor/rangeSummary';

// Exercise real ECharts 5 SVG geometry; jsdom's absent Canvas is not the oracle.
const renderer = vi.hoisted(() => ({ chart: null }));
vi.mock('../../hooks/useECharts', () => ({
  default: () => ({
    chartRef: { current: null },
    initChart: () => renderer.chart,
    setOption: option => renderer.chart.setOption({ ...option, animation: false }, true),
  }),
}));

const entry = {
  metricId: 'RUN-005', canonicalName: 'gen_ai.client.operation.duration',
  status: 'AVAILABLE', semanticType: 'DURATION', instrument: 'TIMER',
  unit: 'ms', displayUnit: 'ms', targetStatus: 'WAITING_SOURCE',
};

beforeEach(() => {
  renderer.chart = echarts.init(null, null, { renderer: 'svg', ssr: true, width: 800, height: 220 });
});
afterEach(() => {
  cleanup();
  renderer.chart.dispose();
  renderer.chart = null;
});

function draw(result) {
  const view = toMetricView(entry, result);
  render(<TrendChart points={view.points} color={view.presentation.text} digits={view.digits} />);
  return view;
}

function requireVisibleSingleSample(expected) {
  const data = renderer.chart.getModel().getSeriesByIndex(0).getData();
  expect(data.count()).toBe(1);
  expect(renderer.chart.getOption().series[0].data).toEqual([expected]);
  const sample = data.getItemGraphicEl(0);
  expect(sample).toBeDefined();
  expect(sample.getBoundingRect().width).toBeGreaterThan(0);
  expect(sample.getBoundingRect().height).toBeGreaterThan(0);
}

test('the retained D39 STALE observation produces visible geometry without a fabricated second sample', () => {
  const view = draw(retained.data['RUN-005']);
  expect(view.classification.dataState).toBe('STALE');
  expect(view.classification.thresholdState).toBe('UNKNOWN');
  requireVisibleSingleSample(1.9);
});

test('one genuine zero observation is visible and stays zero', () => {
  const result = structuredClone(retained.data['RUN-005']);
  result.points[0].value = 0;
  result.points[0].sum = 0;
  draw(result);
  requireVisibleSingleSample(0);
});

test('a multi-point series keeps the existing line and sample cardinality', () => {
  const result = structuredClone(retained.data['RUN-005']);
  result.points.push({ ...result.points[0], timestamp: '2026-11-07T06:20:00Z', value: 2, sum: 4 });
  draw(result);
  expect(renderer.chart.getOption().series[0].data).toEqual([1.9, 2]);
  expect(renderer.chart.getModel().getSeriesByIndex(0).getData().count()).toBe(2);
  expect(renderer.chart.getModel().getSeriesByIndex(0).getData().getItemGraphicEl(0)).toBeUndefined();
});

test('no usable observations produce no sample or invented zero', () => {
  draw({ ...retained.data['RUN-005'], status: 'NO_DATA', points: [] });
  expect(renderer.chart.getOption()?.series ?? []).toEqual([]);
});

test('range summary cannot become a chart sample, endpoint, axis or tooltip value', () => {
  const result = structuredClone(retained.data['RUN-005']);
  const expected = { from: '2026-11-06T06:00:00Z', to: '2026-11-07T07:00:00Z', systemKey: 'mobile-bank-jiuwen-java' };
  result.rangeSummary = { schemaVersion: 1, state: 'AVAILABLE', reason: 'RECEIVED_INTERVALS', ...expected,
    value: 987654.3, count: 4, sum: 3950617.2, sourceUpdatedAt: result.sourceUpdatedAt,
    freshnessSeconds: result.freshnessSeconds, dataStatus: 'STALE', source: 'sql-range-summary-v1', unit: 'ms',
    aggregation: 'RANGE_MEAN_OVER_RECEIVED_SAMPLES', satisfiesCatalogAggregation: false, label: '整范围可复算样本数' };
  result.rangeSummaryQuery = expected;
  expect(readRangeSummary(result.rangeSummary, expected).state).toBe('AVAILABLE');
  draw(result);
  const option = renderer.chart.getOption();
  expect(option.series[0].data).toEqual([1.9]);
  expect(option.series).toHaveLength(1);
  expect(option.xAxis).toHaveLength(1);
  expect(option.yAxis).toHaveLength(1);
  expect(JSON.stringify(option)).not.toContain('987654.3');
});
