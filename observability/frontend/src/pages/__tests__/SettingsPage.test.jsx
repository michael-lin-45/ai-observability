import React from 'react';
import { afterEach, expect, test, vi } from 'vitest';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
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
