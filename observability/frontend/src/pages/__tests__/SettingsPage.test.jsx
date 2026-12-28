import React from 'react';
import { afterEach, expect, test, vi } from 'vitest';
import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { setObsDisplayOptions } from '../../hooks/useObsDisplayOption';
import SettingsPage from '../SettingsPage';
import { getObsAiInsightsEnabled, setObsAiInsightsEnabled } from '../../lib/obsSettings';

const mocks = vi.hoisted(() => ({
  fetchSettings: vi.fn(),
  patchSettings: vi.fn(),
}));

vi.mock('../../api/client', async (importOriginal) => {
  const actual = await importOriginal();
  return {
    ...actual,
    fetchSettings: mocks.fetchSettings,
    patchSettings: mocks.patchSettings,
  };
});

vi.mock('react-router-dom', async (importOriginal) => {
  const actual = await importOriginal();
  return { ...actual, useNavigate: () => vi.fn() };
});

afterEach(() => {
  setObsAiInsightsEnabled(true);
  setObsDisplayOptions(null);
  mocks.fetchSettings.mockReset();
  mocks.patchSettings.mockReset();
});

test('AI 洞察开关默认打开；关闭时 PATCH aiInsightsEnabled=false 并同步全局状态', async () => {
  mocks.fetchSettings.mockResolvedValue({ collection: {}, storage: {}, aiInsightsEnabled: true });
  mocks.patchSettings.mockResolvedValue({ collection: {}, storage: {}, aiInsightsEnabled: false });

  render(<SettingsPage />);

  const switchEl = await screen.findByTestId('settings-ai-insights-switch');
  expect(switchEl).toHaveAttribute('aria-checked', 'true');

  fireEvent.click(switchEl);

  await waitFor(() => {
    expect(mocks.patchSettings).toHaveBeenCalledWith({ aiInsightsEnabled: false });
  });
  await waitFor(() => {
    expect(getObsAiInsightsEnabled()).toBe(false);
  });
  expect(switchEl).toHaveAttribute('aria-checked', 'false');
});

test('后端未返回 aiInsightsEnabled 字段时按「显示」渲染，不误隐藏', async () => {
  mocks.fetchSettings.mockResolvedValue({ collection: {}, storage: {} });

  render(<SettingsPage />);

  const switchEl = await screen.findByTestId('settings-ai-insights-switch');
  await waitFor(() => {
    expect(switchEl).toHaveAttribute('aria-checked', 'true');
  });
});

test('关闭后重新打开会回写 true', async () => {
  mocks.fetchSettings.mockResolvedValue({ collection: {}, storage: {}, aiInsightsEnabled: false });
  mocks.patchSettings.mockResolvedValue({ collection: {}, storage: {}, aiInsightsEnabled: true });

  render(<SettingsPage />);

  const switchEl = await screen.findByTestId('settings-ai-insights-switch');
  await waitFor(() => expect(switchEl).toHaveAttribute('aria-checked', 'false'));

  fireEvent.click(switchEl);

  await waitFor(() => {
    expect(mocks.patchSettings).toHaveBeenCalledWith({ aiInsightsEnabled: true });
  });
  await waitFor(() => {
    expect(getObsAiInsightsEnabled()).toBe(true);
  });
});

test('卸载后迟到的设置读取不会写入全局镜像', async () => {
  let resolveFetch;
  mocks.fetchSettings.mockReturnValue(new Promise((resolve) => { resolveFetch = resolve; }));

  const view = render(<SettingsPage />);
  view.unmount();

  await act(async () => {
    resolveFetch({ collection: {}, storage: {}, aiInsightsEnabled: false });
  });

  expect(getObsAiInsightsEnabled()).toBe(true);
});

test('卸载后迟到的设置保存不会广播旧会话的开关值', async () => {
  mocks.fetchSettings.mockResolvedValue({ collection: {}, storage: {}, aiInsightsEnabled: true });
  let resolvePatch;
  mocks.patchSettings.mockReturnValue(new Promise((resolve) => { resolvePatch = resolve; }));

  const view = render(<SettingsPage />);
  const switchEl = await screen.findByTestId('settings-ai-insights-switch');
  fireEvent.click(switchEl);
  await waitFor(() => expect(mocks.patchSettings).toHaveBeenCalledWith({ aiInsightsEnabled: false }));
  view.unmount();

  await act(async () => {
    resolvePatch({ collection: {}, storage: {}, aiInsightsEnabled: false });
  });

  expect(getObsAiInsightsEnabled()).toBe(true);
});

test('页面显示开关默认关闭，只提交当前选项', async () => {
  mocks.fetchSettings.mockResolvedValue({ collection: {}, storage: {}, displayOptions: {} });
  mocks.patchSettings.mockResolvedValue({ collection: {}, storage: {}, displayOptions: { showSessionBusinessResult: true } });
  render(<SettingsPage />);
  const results = screen.getByRole('switch', { name: '显示会话业务结果' });
  await waitFor(() => expect(results).toBeEnabled());
  expect(results).toHaveAttribute('aria-checked', 'false');
  expect(screen.getByRole('switch', { name: '显示来源与诊断' })).toHaveAttribute('aria-checked', 'false');
  expect(screen.getByRole('switch', { name: '显示推理采集诊断' })).toHaveAttribute('aria-checked', 'false');
  fireEvent.click(results);
  await waitFor(() => expect(mocks.patchSettings).toHaveBeenCalledWith({ displayOptions: { showSessionBusinessResult: true } }));
  await waitFor(() => expect(results).toHaveAttribute('aria-checked', 'true'));
});

test('保存授权系统会提交显示名和是否计入汇总，只读展示系统键与生产方标识且不带九问特例说明', async () => {
  mocks.fetchSettings.mockResolvedValue({
    collection: {},
    storage: {},
    authorizedSystems: [{
      systemKey: 'mbank-demo',
      displayName: '手机银行-Spring AI',
      producers: ['mobile-ai-bank-agent'],
      includedInAll: true,
    }],
  });
  mocks.patchSettings.mockResolvedValue({
    collection: {},
    storage: {},
    authorizedSystems: [{
      systemKey: 'mbank-demo',
      displayName: '手机银行',
      producers: ['mobile-ai-bank-agent'],
      includedInAll: false,
    }],
  });
  render(<SettingsPage />);
  const name = await screen.findByRole('textbox', { name: 'mbank-demo 显示名' });
  expect(screen.getByText('展示名称')).toBeInTheDocument();
  expect(screen.getByText('系统键')).toBeInTheDocument();
  expect(screen.getByText('生产方标识')).toBeInTheDocument();
  expect(screen.getByText('mbank-demo')).toBeInTheDocument();
  expect(screen.getByText('mobile-ai-bank-agent')).toBeInTheDocument();
  expect(screen.queryByText(/九问的系统键是/)).toBeNull();
  expect(screen.getAllByRole('textbox')).toHaveLength(1);

  fireEvent.change(name, { target: { value: '手机银行' } });
  fireEvent.click(screen.getByRole('switch', { name: 'mbank-demo 计入汇总' }));
  fireEvent.click(screen.getByRole('button', { name: '保存授权系统' }));
  await waitFor(() => expect(mocks.patchSettings).toHaveBeenCalledWith({
    authorizedSystems: [{ systemKey: 'mbank-demo', displayName: '手机银行', includedInAll: false }],
  }));
});

test('采集配置与存储后端正确映射后端运行态字段且不硬编码 Spring AI Alibaba', async () => {
  mocks.fetchSettings.mockResolvedValue({
    collection: {
      collectorStatus: 'running',
      samplingRate: 100,
      tagStrategy: 'full',
      promptStorageEnabled: true,
    },
    storage: {
      databaseType: 'H2',
      redisStatus: 'connected',
      metrics: 'H2 (metric_fact) · Prometheus · Redis (connected)',
      trace: 'H2 (spans)',
      logs: 'H2 (logs)',
      profile: 'H2 (sessions / business_events)',
    },
  });

  render(<SettingsPage />);

  expect(await screen.findByText('100%')).toBeInTheDocument();
  expect(screen.getByText('已启用')).toBeInTheDocument();
  expect(screen.getByText('H2 (metric_fact) · Prometheus · Redis (connected)')).toBeInTheDocument();
  expect(screen.getByText('H2 (spans)')).toBeInTheDocument();
  expect(screen.getByText('H2 (logs)')).toBeInTheDocument();
  expect(screen.getByText('H2 (sessions / business_events)')).toBeInTheDocument();
  expect(screen.queryByText('Spring AI Alibaba')).toBeNull();
  expect(screen.getAllByText('只读运行态')).toHaveLength(2);
});

test('基础保护常开，增强查询脱敏由服务端确认并同步', async () => {
  mocks.fetchSettings.mockResolvedValue({ redactUserData: false });
  mocks.patchSettings.mockResolvedValue({ redactUserData: true });
  render(<SettingsPage />);
  const toggle = await screen.findByTestId('settings-redact-switch');
  expect(screen.getByText('基础保护常开')).toBeTruthy();
  expect(toggle).toHaveAttribute('aria-checked', 'false');
  fireEvent.click(toggle);
  await waitFor(() => expect(toggle).toHaveAttribute('aria-checked', 'true'));
  expect(mocks.patchSettings).toHaveBeenCalledWith({ redactUserData: true });
  expect(screen.getByText(/关闭后，已掩码的数据不会还原/)).toBeTruthy();
});
