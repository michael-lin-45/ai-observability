import React from 'react';
import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { beforeEach, expect, test, vi } from 'vitest';
import MetricDictionaryPage from '../MetricDictionaryPage';

const api = vi.hoisted(() => ({
  fetchMetricDictionaryEntries: vi.fn(),
  fetchMetricDictionaryFacets: vi.fn(),
  fetchMetricDictionaryVersions: vi.fn(),
  fetchMetricDictionaryReleaseCheck: vi.fn(),
  createMetricDictionaryEntry: vi.fn(),
  updateMetricDictionaryEntry: vi.fn(),
  deleteMetricDictionaryEntry: vi.fn(),
  validateMetricDictionaryDraft: vi.fn(),
  resetMetricDictionaryDraft: vi.fn(),
  publishMetricDictionaryDraft: vi.fn(),
  exportMetricDictionary: vi.fn(),
}));

vi.mock('../../../api/client', () => api);

const ROW = {
  metricId: 'RUN-024', displayName: '单轮交互平均总Token', dimension: 'D4',
  subDimension: 'Token', dataSource: 'OTel', implementationMethod: '实时采集',
  collection: 'ai.agent.token.total', businessPriority: 'HIGH',
  implementationPriority: 'STANDARD', implementationStatus: 'AVAILABLE',
  payload: { canonicalName: 'ai.agent.token.total', definition: '周期总Token消耗量÷周期内有效提问总次数' },
};

beforeEach(() => {
  vi.clearAllMocks();
  api.fetchMetricDictionaryEntries.mockResolvedValue({
    items: [ROW], total: 95, page: 0, size: 20, revision: 3,
    versionCode: '2026-09-11.1-draft', contentSha256: 'abc',
  });
  api.fetchMetricDictionaryFacets.mockResolvedValue({
    dimension: { D4: 12 }, subDimension: { Token: 4 }, dataSource: { OTel: 40 },
    implementationMethod: { 实时采集: 30 }, businessPriority: { HIGH: 20 },
    implementationPriority: { STANDARD: 89 }, implementationStatus: { AVAILABLE: 33 },
  });
  api.fetchMetricDictionaryVersions.mockResolvedValue([]);
  api.fetchMetricDictionaryReleaseCheck.mockResolvedValue({
    status: 'READY', changes: [], message: '可发布',
    baselineContentStatus: 'MATCH', baselineTechnicalStatus: 'MATCH', baselineDriftCount: 0,
  });
});

test('shows draft summary and sends combined dimension filter', async () => {
  render(<MetricDictionaryPage />);
  expect(await screen.findByText('95')).toBeInTheDocument();
  fireEvent.mouseDown(screen.getByRole('combobox', { name: '一级维度' }));
  fireEvent.click(await screen.findByText('D4 (12)'));
  await waitFor(() => expect(api.fetchMetricDictionaryEntries)
    .toHaveBeenLastCalledWith(expect.objectContaining({ dimension: 'D4' })));
});

test('new metric opens fail-closed draft and edit keeps metric id immutable', async () => {
  render(<MetricDictionaryPage />);
  await screen.findByText('RUN-024');
  fireEvent.click(screen.getByRole('button', { name: '新建指标' }));
  expect(await screen.findByTitle('WAITING_SOURCE')).toBeInTheDocument();
  fireEvent.click(screen.getByRole('button', { name: '关闭编辑器' }));
  fireEvent.click(screen.getByRole('button', { name: '编辑 RUN-024' }));
  expect(await screen.findByLabelText('指标 ID')).toBeDisabled();
});

test('renders concise filter defaults in a single horizontal row', async () => {
  render(<MetricDictionaryPage />);
  const filterBar = document.querySelector('.metric-dictionary-filters');
  await waitFor(() => expect(filterBar).not.toBeNull());

  expect(within(filterBar).getByText('一级维度', { exact: true })).toBeInTheDocument();
  expect(within(filterBar).getByText('二级维度', { exact: true })).toBeInTheDocument();
  expect(within(filterBar).getByText('数据来源', { exact: true })).toBeInTheDocument();
  expect(within(filterBar).getByText('实现方式', { exact: true })).toBeInTheDocument();
  expect(within(filterBar).getByText('业务优先级', { exact: true })).toBeInTheDocument();
  expect(within(filterBar).getByText('实现状态', { exact: true })).toBeInTheDocument();
  expect(within(filterBar).queryByText('全部一级维度', { exact: true })).not.toBeInTheDocument();
  expect(window.getComputedStyle(filterBar).flexWrap).toBe('nowrap');
});

test('places action buttons after search and keeps filters on the second row', async () => {
  render(<MetricDictionaryPage />);
  const toolbar = document.querySelector('.metric-dictionary-toolbar');
  const topRow = toolbar.querySelector('.metric-dictionary-toolbar-top');
  const filterBar = toolbar.querySelector('.metric-dictionary-filters');
  await waitFor(() => expect(topRow).not.toBeNull());

  expect(topRow.querySelector('[aria-label="搜索指标"]')).toBeInTheDocument();
  expect(topRow.querySelector('[aria-label="新建指标"]')).toBeInTheDocument();
  expect(filterBar.querySelector('[aria-label="搜索指标"]')).toBeNull();
  expect(topRow.nextElementSibling).toBe(filterBar);
});
