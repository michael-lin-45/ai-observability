import React from 'react';
import { fireEvent, render, screen, within } from '@testing-library/react';
import { beforeEach, expect, test, vi } from 'vitest';

/**
 * 告警规则页的写权限门禁（设计 42 §8 / 41 §7.4）。
 *
 * AUDITOR 有 OBS_ALERT_READ 却没有 OBS_ALERT_WRITE，能进到本路由 ——
 * 所以「路由可见」不等于「写按钮可点」，这里钉的就是后者。
 * AuthContext 用桩值渲染，不引入真实 Provider。
 */

const api = vi.hoisted(() => ({
  fetchAlertRules: vi.fn(),
  fetchAlertEvents: vi.fn(),
  createAlertRule: vi.fn(),
  updateAlertRule: vi.fn(),
  deleteAlertRule: vi.fn(),
  syncAlertRulesFromCatalog: vi.fn(),
  evaluateAlertRulesNow: vi.fn(),
  ackAlertEvent: vi.fn(),
  resolveAlertEvent: vi.fn(),
}));
const auth = vi.hoisted(() => ({ hasPermission: vi.fn(() => true) }));

vi.mock('../../api/client', () => api);
vi.mock('../../security/AuthContext', () => ({ useAuth: () => auth }));

// eslint-disable-next-line import/first
import AlertRulesPage from '../AlertRulesPage';

const RULE = {
  id: 7, name: '首 Token P95 异常', threshold: 1200, status: 'active', notify: '企微',
};

beforeEach(() => {
  vi.clearAllMocks();
  auth.hasPermission.mockImplementation((code) => code === 'OBS_ALERT_READ' || code === 'OBS_ALERT_WRITE');
  api.fetchAlertRules.mockResolvedValue([RULE]);
  api.fetchAlertEvents.mockResolvedValue({ content: [] });
});

async function renderPage() {
  const view = render(<AlertRulesPage />);
  await screen.findByText('首 Token P95 异常');
  return view;
}

function rowButtons() {
  return within(screen.getByText('首 Token P95 异常').closest('tr')).getAllByRole('button');
}

test('OBS_ALERT_WRITE 缺席时新增/编辑/删除不隐藏，但禁用并说明缺哪一项权限', async () => {
  auth.hasPermission.mockImplementation((code) => code === 'OBS_ALERT_READ');
  const { container } = await renderPage();

  const add = screen.getByRole('button', { name: /新增/ });
  const syncBtn = screen.getByRole('button', { name: /从指标字典同步/ });
  const evalBtn = screen.getByRole('button', { name: /立即评估/ });
  expect(add).toBeDisabled();
  expect(add).toHaveAttribute('aria-disabled', 'true');
  expect(syncBtn).toBeDisabled();
  expect(evalBtn).toBeDisabled();
  expect(rowButtons()).toHaveLength(2);
  rowButtons().forEach((button) => {
    expect(button).toBeDisabled();
    expect(button).toHaveAttribute('aria-disabled', 'true');
  });

  // 悬停禁用控件：文案由门禁挂在外层 span 上承接（disabled 控件本身收不到鼠标事件）
  fireEvent.mouseEnter(container.querySelector('.permission-gate'));
  expect(await screen.findByText('无权限：需要 OBS_ALERT_WRITE')).toBeInTheDocument();
});

test('持 OBS_ALERT_WRITE 的主体看到的写控件不被门禁改动，也不出现禁用原因', async () => {
  const { container } = await renderPage();

  expect(container.querySelector('.permission-gate')).toBeNull();
  expect(screen.queryByText('无权限：需要 OBS_ALERT_WRITE')).not.toBeInTheDocument();
  expect(screen.getByRole('button', { name: /新增/ })).toBeEnabled();
  rowButtons().forEach((button) => expect(button).toBeEnabled());
});
