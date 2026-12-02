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
