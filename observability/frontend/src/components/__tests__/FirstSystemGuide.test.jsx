import React from 'react';
import { beforeEach, expect, it, vi } from 'vitest';
import { fireEvent, render, screen } from '@testing-library/react';
import FirstSystemGuide from '../FirstSystemGuide';

const state = vi.hoisted(() => ({ locale: 'zh-CN', refreshScope: vi.fn() }));
vi.mock('../../i18n/I18nProvider', () => ({ useI18n: () => state }));
vi.mock('../../context/SystemScopeContext', () => ({ useSystemScope: () => state }));

beforeEach(() => state.refreshScope.mockReset());

it.each([
  ['zh-CN', '暂未接入业务 Agent 系统', '尚未检测到接入系统。', '检查失败，请重试。'],
  ['en-US', 'No agent systems connected', 'No system found yet.', 'Check failed. Try again.'],
])('uses explicit retries and reports the result in %s', async (locale, title, empty, failure) => {
  state.locale = locale;
  state.refreshScope.mockResolvedValueOnce({ mode: 'none' }).mockRejectedValueOnce(new Error());
  const { container } = render(<FirstSystemGuide />);
  expect(screen.getByRole('heading').textContent).toBe(title);
  expect(container.textContent).toContain('obs.system.key');
  expect(container.textContent).not.toMatch(/手机银行|mbank-demo|mobile bank/i);
  expect(state.refreshScope).not.toHaveBeenCalled();
  fireEvent.click(screen.getByRole('button'));
  await screen.findByText(empty);
  fireEvent.click(screen.getByRole('button'));
  await screen.findByText(failure);
  expect(state.refreshScope).toHaveBeenCalledTimes(2);
});
