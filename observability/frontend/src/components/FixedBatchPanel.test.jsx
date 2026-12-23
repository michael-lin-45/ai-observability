import React from 'react';
import { render, screen } from '@testing-library/react';
import { expect, test, vi } from 'vitest';
import { FixedBatchPanel } from './FixedBatchPanel';
import { reduceMetricResult } from '../pages/metric-monitor/metricMonitorModel';

vi.mock('../i18n/I18nProvider', () => ({ useI18n: () => ({ locale: 'en-US' }) }));
const source = 'fixed-batch/verified';
const summary = {
  from: '2026-12-22T23:55:00Z', to: '2026-12-23T00:05:00Z', sourceUpdatedAt: '2026-12-23T00:07:00Z',
  systemKey: 'reader-a', source, state: 'PARTIAL', satisfiesCatalogAggregation: true, dataStatus: 'FRESH',
};
const fixture = () => Object.fromEntries(['RUN-011','RUN-012','RUN-014','RUN-024','REL-016','REL-001']
  .map((id,i) => [id,{ source, status: 'FRESH', points: [{ value: 10 }, { value: 30 }],
    rangeSummary: { ...summary, value: [100,0,100,25,5,0.1][i], count: 4, sum: 100 } }]));

test('missing usage keeps the independently verified request count', () => {
  const results = fixture();
  for (const id of Object.keys(results).filter(k => k.startsWith('RUN-'))) {
    results[id] = { source, status: 'WAITING_SOURCE', points: [] };
  }
  render(<FixedBatchPanel results={results} />);
  expect(screen.getAllByText('Incomplete usage')).toHaveLength(4);
  expect(screen.getByText('5')).toBeTruthy();
  expect(screen.queryByText('100')).toBeNull();
});

test('one backend summary supplies the headline, including measured zero and eligible denominator', () => {
  const results = fixture();
  render(<FixedBatchPanel results={results} />);
  expect(screen.getByText('100 ÷ 4 eligible turns')).toBeTruthy();
  expect(screen.getByText('0')).toBeTruthy();
  expect(screen.getByText(/Open bucket excluded/)).toBeTruthy();
  expect(reduceMetricResult({metricId:'RUN-024'}, results['RUN-024']).value).toBe(25);
});

test('version and scope mismatches hide the entire summary, disabled mode adds nothing', () => {
  const results = fixture();
  const { rerender } = render(<FixedBatchPanel results={{}} />);
  expect(screen.queryByTestId('fixed-batch')).toBeNull();
  results['REL-016'].rangeSummary.systemKey = 'reader-b';
  rerender(<FixedBatchPanel results={results} />);
  expect(screen.queryByTestId('fixed-batch')).toBeNull();
  results['REL-016'].rangeSummary.systemKey = 'reader-a';
  results['RUN-014'].source = 'fixed-batch/old';
  rerender(<FixedBatchPanel results={results} />);
  expect(screen.queryByTestId('fixed-batch')).toBeNull();
});
