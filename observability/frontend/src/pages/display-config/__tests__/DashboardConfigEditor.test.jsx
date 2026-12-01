import React from 'react';
import { fireEvent, render, screen, within, waitFor } from '@testing-library/react';
import { beforeEach, expect, test, vi } from 'vitest';
import DisplayConfigPage from '../DisplayConfigPage';
import exportedConfig from '../../../../../../test/observability/fixtures/display-config/display-config-v84-1795883242993.json';

// 判定依据（2026-11-05 实测）：本文件单跑 8/8，最慢用例 2.98–4.26s，
// 全量并发（56 文件共 445 用例）时同文件总耗时被放大到 71.8s（均摊 8.97s/用例），
// 首个用例实测 >15s 触发默认阈值。属负载放大而非用例逻辑变慢，也未发现可消除的
// 渲染/等待热点（耗时集中在 antd+jsdom 首次挂载），故显式提高本文件阈值到 30s
// （最坏单测 4.26s 的 7 倍余量），不放宽其他文件默认 15s。
vi.setConfig({ testTimeout: 30000 });

const mocks = vi.hoisted(() => ({ fetchMetricCatalog: vi.fn(), save: vi.fn(), current: null }));
vi.mock('../../../api/client', () => ({ fetchMetricCatalog: mocks.fetchMetricCatalog }));
vi.mock('../DisplayConfigContext', () => ({ useDisplayConfig: () => ({ config: mocks.current, save: mocks.save }) }));
const catalog = [
  { metricId: 'USG-001', displayName: '智能体访问用户数 UV', dimension: 'D1', subDimension: '访问与激活' },
  { metricId: 'USG-003', displayName: '智能体提问次数', dimension: 'D1', subDimension: '互动' },
  { metricId: 'RUN-003', displayName: '服务端返回首个可见内容耗时', dimension: 'D2', subDimension: '时延' },
];
beforeEach(() => {
  vi.clearAllMocks();
  mocks.current = { schemaVersion: 2, version: 4, monitor: { hiddenMetricIds: [] }, dashboard: { zones: [
    { id: 'diagnosis', kind: 'diagnosis', nameI18n: { 'zh-CN': '诊断摘要', 'en-US': 'Diagnosis summary' }, cards: [] },
    ...['A', 'B', 'C', 'D'].map((id) => ({ id, kind: 'kpi', name: id, nameI18n: { 'zh-CN': `分组${id}`, 'en-US': `Group ${id}` }, cards: id !== 'A' ? [] : [
      { id: 'visitors', title: '', primary: { expr: 'USG-001', label: '', alias: { 'zh-CN': '自定义访客', 'en-US': 'My visitors' } }, secondary: [] },
    ] })),
  ] } };
  mocks.fetchMetricCatalog.mockResolvedValue({ metrics: catalog });
  mocks.save.mockImplementation(async (value) => ({ ...value, version: 5 }));
});

test('add opens a local modal, cancel inserts no blank card, then apply keeps bilingual aliases in saved payload', async () => {
  render(<DisplayConfigPage />);
  const group = await screen.findByTestId('dashboard-zone-A');
  fireEvent.click(within(group).getByRole('button', { name: '添加卡片' }));
  fireEvent.click(await screen.findByTestId('card-cancel'));
  expect(within(group).getAllByTestId(/^dashboard-card-/)).toHaveLength(1);
  fireEvent.click(within(group).getByRole('button', { name: '添加卡片' }));
  await screen.findByTestId('primary-metric');
  fireEvent.change(screen.getByTestId('primary-metric'), { target: { value: 'USG-003' } });
  fireEvent.change(screen.getByTestId('primary-alias-zh'), { target: { value: '新中文别名' } });
  fireEvent.change(screen.getByTestId('primary-alias-en'), { target: { value: 'New English alias' } });
  fireEvent.click(screen.getByTestId('card-apply'));
  fireEvent.click(screen.getByRole('button', { name: '保存并生效' }));
  await waitFor(() => expect(mocks.save).toHaveBeenCalledTimes(1));
  expect(mocks.save.mock.calls[0][0].dashboard.zones[1].cards[1].primary.alias).toEqual({ 'zh-CN': '新中文别名', 'en-US': 'New English alias' });
  expect(mocks.current.dashboard.zones[1].cards).toHaveLength(1);
});

test('metric filters cascade without replacing a chosen metric or erasing aliases', async () => {
  render(<DisplayConfigPage />);
  fireEvent.click(await screen.findByTestId('edit-card-visitors'));
  fireEvent.change(await screen.findByTestId('primary-dim'), { target: { value: 'D2' } });
  expect(screen.getByTestId('primary-metric')).toHaveValue('USG-001');
  expect(within(screen.getByTestId('primary-subdim')).queryByRole('option', { name: '互动' })).toBeNull();
  fireEvent.change(screen.getByTestId('primary-search'), { target: { value: 'RUN-003' } });
  fireEvent.change(screen.getByTestId('primary-metric'), { target: { value: 'RUN-003' } });
  expect(screen.getByTestId('primary-alias-en')).toHaveValue('My visitors');
  fireEvent.click(screen.getByTestId('card-cancel'));
  expect(screen.getByTestId('card-title-visitors')).toHaveTextContent('自定义访客');
});

test('secondary validation and uniform removal protect the local draft', async () => {
  render(<DisplayConfigPage />);
  fireEvent.click(await screen.findByTestId('edit-card-visitors'));
  fireEvent.click(await screen.findByTestId('add-secondary'));
  fireEvent.click(screen.getByTestId('card-apply'));
  expect(screen.getByRole('alert')).toHaveTextContent('请选择');
  fireEvent.change(screen.getByTestId('secondary-0-metric'), { target: { value: 'USG-001' } });
  fireEvent.click(screen.getByTestId('card-apply'));
  expect(screen.getByRole('alert')).toHaveTextContent('重复');
  fireEvent.click(screen.getByRole('button', { name: '删除副指标' }));
  fireEvent.click(screen.getByRole('button', { name: '清空主指标' }));
  fireEvent.click(screen.getByTestId('card-apply'));
  expect(screen.getByRole('alert')).toHaveTextContent('请选择');
});

test('hidden groups retain stable identity and visible letters close the gap', async () => {
  render(<DisplayConfigPage />);
  expect(await screen.findByTestId('group-letter-D')).toHaveTextContent('D');
  fireEvent.click(within(screen.getByTestId('dashboard-zone-C')).getByRole('button', { name: '隐藏' }));
  expect(screen.getByTestId('group-letter-D')).toHaveTextContent('C');
  fireEvent.click(within(screen.getByTestId('dashboard-zone-C')).getByRole('button', { name: '显示' }));
  expect(screen.getByTestId('group-letter-D')).toHaveTextContent('D');
});

test('both group language fields are visible and preview locale does not change saved locale data', async () => {
  render(<DisplayConfigPage />);
  fireEvent.click(await screen.findByTestId('edit-group-A'));
  fireEvent.change(screen.getByTestId('group-name-zh'), { target: { value: '我的健康' } });
  fireEvent.change(screen.getByTestId('group-name-en'), { target: { value: 'My health' } });
  fireEvent.click(screen.getByTestId('group-apply'));
  fireEvent.click(screen.getByTestId('preview-en'));
  expect(within(screen.getByTestId('preview-pane')).getByRole('heading', { name: 'A · My health' })).toBeTruthy();
  expect(within(screen.getByTestId('preview-pane')).getByText('My visitors')).toBeTruthy();
  expect(screen.getByTestId('card-title-visitors')).toHaveTextContent('自定义访客');
});

test('catalog failure is visible and retry restores real selection options', async () => {
  mocks.fetchMetricCatalog.mockRejectedValueOnce(new Error('offline')).mockResolvedValue({ metrics: catalog });
  render(<DisplayConfigPage />);
  expect(await screen.findByRole('alert')).toHaveTextContent('指标目录加载失败');
  fireEvent.click(screen.getByRole('button', { name: /重\s*试/ }));
  await waitFor(() => expect(screen.queryByRole('alert')).toBeNull());
  fireEvent.click(screen.getByTestId('add-card-A'));
  expect(within(await screen.findByTestId('primary-metric')).getByRole('option', { name: /USG-003/ })).toBeTruthy();
});

test('failed version save retains edited aliases and the original context is untouched', async () => {
  mocks.save.mockRejectedValueOnce(new Error('version conflict'));
  render(<DisplayConfigPage />);
  fireEvent.click(await screen.findByTestId('edit-card-visitors'));
  fireEvent.change(screen.getByTestId('primary-alias-zh'), { target: { value: '未保存中文' } });
  fireEvent.click(screen.getByTestId('card-apply'));
  fireEvent.click(screen.getByRole('button', { name: '保存并生效' }));
  expect(await screen.findByText('配置已被他人修改。草稿已保留，请导出草稿后刷新并重新核对。')).toBeTruthy();
  expect(screen.getByTestId('card-title-visitors')).toHaveTextContent('未保存中文');
  expect(mocks.current.dashboard.zones[1].cards[0].primary.alias['zh-CN']).toBe('自定义访客');
});

test('restores a v84 JSON export to the draft and saves it with the current server version', async () => {
  const metricIds = new Set(JSON.stringify(exportedConfig.dashboard).match(/[A-Z]{2,8}-\d{3}/g));
  catalog.forEach(({ metricId }) => metricIds.delete(metricId));
  mocks.fetchMetricCatalog.mockResolvedValue({ metrics: catalog.concat(
    [...metricIds].map((metricId) => ({ metricId, dimension: 'D1', subDimension: '互动' })),
  ) });
  render(<DisplayConfigPage />);
  const restore = await screen.findByRole('button', { name: '从 JSON 还原' });
  const input = screen.getByLabelText('展示配置 JSON 文件');
  const openPicker = vi.spyOn(input, 'click');
  fireEvent.click(restore);
  expect(openPicker).toHaveBeenCalledOnce();
  fireEvent.change(input, { target: { files: [{ text: async () => JSON.stringify(exportedConfig) }] } });

  expect(await screen.findByTestId('card-title-a-dau')).toHaveTextContent('智能体提问次数');
  expect(mocks.save).not.toHaveBeenCalled();
  fireEvent.click(screen.getByRole('button', { name: '保存并生效' }));
  await waitFor(() => expect(mocks.save).toHaveBeenCalledWith({ ...exportedConfig, version: 4 }));
});

test('rejects malformed JSON data without replacing the draft and can reset it to the saved configuration', async () => {
  render(<DisplayConfigPage />);
  fireEvent.click(await screen.findByTestId('edit-card-visitors'));
  fireEvent.change(screen.getByTestId('primary-alias-zh'), { target: { value: '未保存中文' } });
  fireEvent.click(screen.getByTestId('card-apply'));
  fireEvent.change(screen.getByLabelText('展示配置 JSON 文件'), {
    target: { files: [{ text: async () => JSON.stringify({ ...exportedConfig, monitor: {} }) }] },
  });
  expect(await screen.findByText('无法读取展示配置。请选择从本页面导出的 JSON 文件。')).toBeTruthy();
  expect(screen.getByTestId('card-title-visitors')).toHaveTextContent('未保存中文');

  fireEvent.click(screen.getByRole('button', { name: '撤销草稿修改' }));
  expect(screen.getByTestId('card-title-visitors')).toHaveTextContent('自定义访客');
  expect(mocks.save).not.toHaveBeenCalled();
});

test('card deletion requires confirmation and cancel preserves the exact card', async () => {
  render(<DisplayConfigPage />);
  fireEvent.click(await screen.findByRole('button', { name: '删除卡片 自定义访客' }));
  fireEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: /取\s*消/ }));
  expect(screen.getByTestId('dashboard-card-visitors')).toBeTruthy();
  fireEvent.click(screen.getByRole('button', { name: '删除卡片 自定义访客' }));
  fireEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: '删除卡片' }));
  expect(screen.queryByTestId('dashboard-card-visitors')).toBeNull();
  expect(mocks.current.dashboard.zones[1].cards[0].id).toBe('visitors');
});
