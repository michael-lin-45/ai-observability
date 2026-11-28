import HeatmapChart from '../components/charts/HeatmapChart';
const chartProjection = vi.hoisted(() => ({ option: null }));
vi.mock('../components/charts/EChart', () => ({ default: ({ option }) => { chartProjection.option = option; return <div data-testid="chart-projection" />; } }));
import React from 'react';
import { afterEach, expect, test, vi } from 'vitest';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { I18nProvider, useI18n } from './I18nProvider';
import { setActiveLocale } from './locale';
import { phrase } from './phrases';
import MetricEditorDrawer from '../pages/metric-dictionary/MetricEditorDrawer';
import MetricImportModal from '../pages/metric-dictionary/MetricImportModal';
import MetricPublishModal from '../pages/metric-dictionary/MetricPublishModal';

function Harness({ children }) {
  const { locale, setLocale } = useI18n();
  return <><button onClick={() => setLocale(locale === 'en-US' ? 'zh-CN' : 'en-US')}>Toggle locale</button>{children}</>;
}
function show(ui) {
  localStorage.setItem('obs.locale', 'en-US');
  return render(<I18nProvider><Harness>{ui}</Harness></I18nProvider>);
}
afterEach(() => { cleanup(); localStorage.clear(); setActiveLocale('zh-CN'); });

test('metric editor translates chrome on each render and preserves an unsaved Chinese draft and machine values', async () => {
  const save = vi.fn();
  const entry = {
    metricId: 'RUN-002', displayName: '用户自己的中文标题', dimension: 'D2',
    businessPriority: 'HIGH', implementationPriority: 'STANDARD', implementationStatus: 'WAITING_SOURCE',
    payload: { definition: '保留用户输入的原文', canonicalName: 'ai.agent.turn.server.duration', unit: 'ms' },
  };
  show(<MetricEditorDrawer open entry={entry} onSave={save} onClose={() => {}} />);
  expect(await screen.findByLabelText('Metric name', { selector: 'input' })).toHaveValue(entry.displayName);
  expect(screen.getByText('High')).toBeInTheDocument();
  fireEvent.change(screen.getByLabelText('Metric name', { selector: 'input' }), { target: { value: '尚未保存的中文草稿' } });
  fireEvent.click(screen.getByText('Toggle locale'));
  expect(await screen.findByLabelText('指标名称', { selector: 'input' })).toHaveValue('尚未保存的中文草稿');
  fireEvent.click(screen.getByText('Toggle locale'));
  fireEvent.click(await screen.findByRole('button', { name: 'Save to draft' }));
  await waitFor(() => expect(save).toHaveBeenCalledTimes(1));
  expect(save.mock.calls[0][0]).toMatchObject({
    metricId: 'RUN-002', displayName: '尚未保存的中文草稿',
    implementationStatus: 'WAITING_SOURCE', businessPriority: 'HIGH',
    payload: { definition: '保留用户输入的原文', unit: 'ms', canonicalName: entry.payload.canonicalName },
  });
});

test('import modal translates warnings and destructive counts while preserving preview numbers', async () => {
  show(<MetricImportModal open preview={{ jobId: 'fixture-job', diff: { added: 2, changed: 3, removed: 4 }, fullSnapshot: true, exportScope: 'FULL', clearedTotal: 5, removedTotal: 4, errors: [] }} onCancel={() => {}} />);
  await waitFor(() => expect(screen.getByText('Import metric dictionary')).toBeInTheDocument());
  expect(screen.getByText('Import replaces DRAFT only; live metrics stay unchanged until validation and publication.')).toBeInTheDocument();
  expect(screen.getByRole('button', { name: 'Close import' })).toBeInTheDocument();
  expect(screen.getByText(/Clear 5 fields/)).toHaveTextContent('Delete 4 metrics');
  expect(screen.getByRole('button', { name: 'Confirm clearing/deletion and submit' })).toBeEnabled();
});

test('publication copy switches without resetting the summary or enabling a blocked publication', async () => {
  const publish = vi.fn();
  show(<MetricPublishModal open revision={7} validation={{ errors: [{ code: 'INVALID', message: '源端校验原文' }] }} onPublish={publish} onCancel={() => {}} />);
  const summary = await screen.findByLabelText('Change summary');
  fireEvent.change(summary, { target: { value: '用户维护的中文摘要' } });
  await waitFor(() => expect(screen.getByText('1 errors; publication is blocked')).toBeInTheDocument());
  expect(screen.getByRole('button', { name: 'Publish' })).toBeDisabled();
  fireEvent.click(screen.getByText('Toggle locale'));
  expect(await screen.findByLabelText('变更摘要')).toHaveValue('用户维护的中文摘要');
  expect(screen.getByText('源端校验原文')).toBeInTheDocument();
  expect(publish).not.toHaveBeenCalled();
});

test('numeric system templates interpolate once and preserve literal dollar signs and Chinese record fragments', () => {
  setActiveLocale('en-US');
  expect(phrase('查询源：{0}', ['$& 原始来源 {1}'])).toBe('Query source: $& 原始来源 {1}');
  setActiveLocale('zh-CN');
  expect(phrase('查询源：{0}', ['原始来源'])).toBe('查询源：原始来源');
});

test('chart labels and tooltips switch with locale without changing intent codes or counts', () => {
  const x = Object.freeze(['TRANSFER', 'BILL_QUERY']);
  const y = Object.freeze(['TRANSFER', 'BILL_QUERY']);
  const matrix = Object.freeze([Object.freeze([8, 2]), Object.freeze([1, 9])]);
  show(<HeatmapChart xLabels={x} yLabels={y} matrix={matrix} narrow={false} />);
  expect(chartProjection.option.xAxis.name).toBe('Predicted intent (columns)');
  expect(chartProjection.option.yAxis.name).toBe('Actual intent (rows)');
  expect(chartProjection.option.xAxis.data).toEqual(['Transfer', 'Bills']);
  expect(chartProjection.option.tooltip.formatter({ data: { value: [0, 0], count: 8, pct: 80, isDiag: true } })).toContain('Correct classification');
  fireEvent.click(screen.getByText('Toggle locale'));
  expect(chartProjection.option.xAxis.name).toBe('预测意图 (列)');
  expect(x).toEqual(['TRANSFER', 'BILL_QUERY']);
  expect(matrix).toEqual([[8, 2], [1, 9]]);
});
