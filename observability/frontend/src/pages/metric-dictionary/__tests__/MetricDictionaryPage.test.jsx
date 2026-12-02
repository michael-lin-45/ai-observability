import { I18nProvider, useI18n } from '../../../i18n/I18nProvider';
import { setActiveLocale } from '../../../i18n/locale';
import { afterEach } from 'vitest';
afterEach(() => { setActiveLocale('zh-CN'); localStorage.removeItem('obs.locale'); });
import React from 'react';
import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { beforeEach, expect, test, vi } from 'vitest';
import MetricDictionaryPage from '../MetricDictionaryPage';
import ConfigProvider from 'antd/es/config-provider';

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
const auth = vi.hoisted(() => ({ hasPermission: vi.fn(() => true) }));
vi.mock('../../../security/AuthContext', () => ({ useAuth: () => auth }));

// 本文件需渲染 antd 弹窗 + 表单校验 + 破坏性确认，单例实测 9.7–10.3s（本机），
// 默认 15s 余量不足，全量并发时被其他文件的 setup 挤压后超时。按实测最坏值 ×3 设为 30s，
// 不放宽其他文件的默认阈值（它们均在 15s 内）。
vi.setConfig({ testTimeout: 30000 });

const ROW = {
  metricId: 'RUN-024', displayName: '单轮交互平均总Token', dimension: 'D4',
  subDimension: 'Token', dataSource: 'OTel', implementationMethod: '实时采集',
  collection: 'ai.agent.token.total', businessPriority: 'HIGH',
  implementationPriority: 'STANDARD', implementationStatus: 'AVAILABLE',
  payload: { canonicalName: 'ai.agent.token.total', definition: '周期总Token消耗量÷周期内有效提问总次数' },
};

beforeEach(() => {
  vi.clearAllMocks();
  auth.hasPermission.mockReturnValue(true);
  api.fetchMetricDictionaryEntries.mockResolvedValue({
    items: [ROW], total: 95, page: 0, size: 20, revision: 3,
    versionCode: '2026-09-11.1-draft', contentSha256: 'abc',
  });
  api.fetchMetricDictionaryFacets.mockResolvedValue({
    dimension: { D4: 12 }, subDimension: { Token: 4 }, dataSource: { OTel: 40 },
    implementationMethod: { 实时采集: 30 }, businessPriority: { HIGH: 20 },
    implementationPriority: { STANDARD: 89 },
    implementationStatus: { AVAILABLE: 33, WAITING_SOURCE: 7, WAITING_EXTERNAL: 35 },
  });
  api.fetchMetricDictionaryVersions.mockResolvedValue([]);
  api.fetchMetricDictionaryReleaseCheck.mockResolvedValue({
    status: 'READY', changes: [], message: '可发布',
    baselineContentStatus: 'MATCH', baselineTechnicalStatus: 'MATCH', baselineDriftCount: 0,
  });
});

test('sends all selected implementation states together with the dimension', async () => {
  render(<MetricDictionaryPage />);
  expect(await screen.findByText('95')).toBeInTheDocument();
  fireEvent.mouseDown(screen.getByRole('combobox', { name: '一级维度' }));
  fireEvent.click(await screen.findByText('D4 (12)'));
  fireEvent.mouseDown(screen.getByRole('combobox', { name: '实现状态' }));
  fireEvent.click(await screen.findByRole('option', { name: 'WAITING_SOURCE (7)' }));
  fireEvent.click(await screen.findByRole('option', { name: 'WAITING_EXTERNAL (35)' }));
  await waitFor(() => expect(api.fetchMetricDictionaryEntries).toHaveBeenLastCalledWith(expect.objectContaining({
    dimension: ['D4'], implementationStatus: ['WAITING_SOURCE', 'WAITING_EXTERNAL'], page: 0,
  })));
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

test('a dictionary reader cannot open the SLO editor or publish the draft', async () => {
  auth.hasPermission.mockImplementation((code) => code === 'OBS_METRIC_DICT_READ');
  render(<MetricDictionaryPage />);
  await screen.findByText('RUN-024');

  const edit = screen.getByRole('button', { name: '编辑 RUN-024' });
  expect(edit).toBeDisabled();
  expect(edit).toHaveAttribute('aria-disabled', 'true');
  fireEvent.mouseEnter(edit.closest('.permission-gate'));
  expect(await screen.findByText('无权限：需要 OBS_METRIC_DICT_WRITE')).toBeInTheDocument();
  expect(screen.getByRole('button', { name: '发布草稿' })).toBeDisabled();
  fireEvent.click(edit);
  expect(screen.queryByRole('dialog', { name: /编辑指标/ })).not.toBeInTheDocument();
  expect(screen.queryByLabelText('高危阈值')).not.toBeInTheDocument();
  expect(api.updateMetricDictionaryEntry).not.toHaveBeenCalled();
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

test('English destructive confirmations explain consequences and cancellation never writes', async () => {
  localStorage.setItem('obs.locale', 'en-US');
  render(<ConfigProvider theme={{ token: { motion: false } }}><I18nProvider><MetricDictionaryPage /></I18nProvider></ConfigProvider>);
  await screen.findByText('RUN-024');
  expect(screen.getByText('Total: 95')).toBeInTheDocument();
  fireEvent.click(screen.getByRole('button', { name: 'Delete RUN-024', exact: true }));
  expect(await screen.findByText('Only the current draft item is deleted. The backend rejects referenced metrics.')).toBeInTheDocument();
  expect(screen.getByRole('button', { name: 'Delete draft item' })).toBeInTheDocument();
  fireEvent.click(screen.getByRole('button', { name: 'Cancel', exact: true }));
  await waitFor(() => expect(screen.queryByRole('button', { name: 'Delete draft item' })).not.toBeInTheDocument());
  fireEvent.click(screen.getByRole('button', { name: 'Reset draft', exact: true }));
  expect(await screen.findByText('The draft will be restored from ACTIVE. Unpublished changes will be lost.')).toBeInTheDocument();
  expect(screen.getByRole('button', { name: 'Reset now' })).toBeInTheDocument();
  fireEvent.click(screen.getByRole('button', { name: 'Cancel', exact: true }));
  await waitFor(() => expect(screen.queryByRole('button', { name: 'Reset now' })).not.toBeInTheDocument());
  expect(api.deleteMetricDictionaryEntry).not.toHaveBeenCalled();
  expect(api.resetMetricDictionaryDraft).not.toHaveBeenCalled();
});

test('an open destructive confirmation follows locale without confirming or discarding it', async () => {
  function SwitchLanguage() {
    const { setLocale } = useI18n();
    return <button onClick={() => setLocale('en-US')}>Switch test locale</button>;
  }
  localStorage.setItem('obs.locale', 'zh-CN');
  render(<ConfigProvider theme={{ token: { motion: false } }}><I18nProvider><SwitchLanguage /><MetricDictionaryPage /></I18nProvider></ConfigProvider>);
  await screen.findByText('RUN-024');
  fireEvent.click(screen.getByRole('button', { name: '删除 RUN-024', exact: true }));
  await screen.findByText('只删除当前草稿；存在事实、告警或展示配置引用时后端会拒绝。');
  fireEvent.click(screen.getByRole('button', { name: 'Switch test locale' }));
  expect(await screen.findByText('Delete RUN-024?', { selector: '.ant-modal-confirm-title' })).toBeInTheDocument();
  expect(screen.getByText('Only the current draft item is deleted. The backend rejects referenced metrics.')).toBeInTheDocument();
  expect(screen.getByRole('button', { name: 'Delete draft item' })).toBeInTheDocument();
  expect(api.deleteMetricDictionaryEntry).not.toHaveBeenCalled();
  fireEvent.click(screen.getByRole('button', { name: 'Cancel', exact: true }));
  await waitFor(() => expect(screen.queryByRole('button', { name: 'Delete draft item' })).not.toBeInTheDocument());
});
