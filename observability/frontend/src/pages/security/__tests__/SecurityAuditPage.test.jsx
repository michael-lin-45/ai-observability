import React from 'react';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { beforeEach, expect, test, vi } from 'vitest';
import SecurityAuditPage from '../SecurityAuditPage';
import { getActiveLocale, setActiveLocale } from '../../../i18n/locale';

const api = vi.hoisted(() => ({ fetchSecurityAuditEvents: vi.fn() }));
vi.mock('../../../api/security', () => api);

const page = (content = [], overrides = {}) => ({
  content,
  page: 0,
  size: 50,
  totalElements: content.length,
  totalPages: 1,
  sort: 'occurredAt:desc,eventId:desc',
  ...overrides,
});

const auditEvent = {
  eventId: 'evt-1',
  occurredAt: '2026-09-22T01:02:03Z',
  actorUserId: 1,
  actorUsername: 'admin',
  action: 'USER_DISABLE',
  targetType: 'AUTH_USER',
  targetId: '7',
  outcome: 'SUCCESS',
  requestId: 'req-1',
  clientIp: '127.0.0.1',
  details: { affectedUserCount: 1, source: 'form-login' },
};

beforeEach(() => {
  vi.clearAllMocks();
  api.fetchSecurityAuditEvents.mockResolvedValue(page([auditEvent], { totalElements: 101, totalPages: 3 }));
});

test('audit filters use ISO time params, server pagination, and expose no write controls', async () => {
  render(<SecurityAuditPage />);
  expect(await screen.findByText('USER_DISABLE')).toBeInTheDocument();
  expect(api.fetchSecurityAuditEvents).toHaveBeenCalledWith(expect.objectContaining({ page: 0, size: 50 }));
  expect(screen.queryByRole('button', { name: /删除|编辑|新增/ })).not.toBeInTheDocument();

  fireEvent.change(screen.getByLabelText('操作者'), { target: { value: 'auditor' } });
  fireEvent.change(screen.getByLabelText('动作'), { target: { value: 'ROLE_UPDATE' } });
  fireEvent.change(screen.getByLabelText('目标类型'), { target: { value: 'AUTH_ROLE' } });
  fireEvent.change(screen.getByLabelText('结果'), { target: { value: 'DENIED' } });
  fireEvent.change(screen.getByLabelText('开始时间'), { target: { value: '2026-09-22T08:30' } });
  fireEvent.change(screen.getByLabelText('结束时间'), { target: { value: '2026-09-22T09:45' } });
  fireEvent.click(screen.getByRole('button', { name: '查询审计' }));
  await waitFor(() => expect(api.fetchSecurityAuditEvents).toHaveBeenLastCalledWith(expect.objectContaining({
    page: 0,
    size: 50,
    actorUsername: 'auditor',
    action: 'ROLE_UPDATE',
    targetType: 'AUTH_ROLE',
    outcome: 'DENIED',
    from: new Date('2026-09-22T08:30').toISOString(),
    to: new Date('2026-09-22T09:45').toISOString(),
  })));

  api.fetchSecurityAuditEvents.mockResolvedValueOnce(page([auditEvent], { totalElements: 101, totalPages: 3 }));
  fireEvent.click(screen.getByRole('button', { name: '下一页' }));
  await waitFor(() => expect(api.fetchSecurityAuditEvents).toHaveBeenLastCalledWith(expect.objectContaining({
    page: 1,
    size: 50,
    actorUsername: 'auditor',
    action: 'ROLE_UPDATE',
    targetType: 'AUTH_ROLE',
    outcome: 'DENIED',
  })));
});

test('malicious audit details are inert escaped text and the details dialog is read-only', async () => {
  api.fetchSecurityAuditEvents.mockResolvedValueOnce(page([{
    ...auditEvent,
    details: {
      note: '<img src=x onerror="window.__auditInjected=1">',
      script: '<script>window.__auditInjected=1</script>',
      nested: { html: '<b>not-markup</b>' },
    },
  }]));
  render(<SecurityAuditPage />);
  fireEvent.click(await screen.findByRole('button', { name: '查看详情 evt-1' }));
  const dialog = screen.getByRole('dialog');
  expect(dialog).toHaveTextContent('window.__auditInjected=1');
  expect(dialog.querySelector('pre')?.textContent).toContain('<img src=x onerror=');
  expect(dialog.querySelector('img')).toBeNull();
  expect(dialog.querySelector('script')).toBeNull();
  expect(window.__auditInjected).toBeUndefined();
  expect(screen.queryByRole('button', { name: /保存|确认删除/ })).not.toBeInTheDocument();
});

test('audit details omit secret-bearing keys before rendering', async () => {
  api.fetchSecurityAuditEvents.mockResolvedValueOnce(page([{
    ...auditEvent,
    details: {
      source: 'form-login',
      safeNote: 'retained',
      password: 'fixture-secret-password',
      temporaryPassword: 'fixture-temporary-password',
      csrfToken: 'fixture-csrf-token',
      sessionId: 'fixture-session-id',
      nested: { authorization: 'Bearer fixture-audit-token' },
    },
  }]));
  render(<SecurityAuditPage />);
  fireEvent.click(await screen.findByRole('button', { name: '查看详情 evt-1' }));
  const dialog = screen.getByRole('dialog');
  expect(dialog).toHaveTextContent('form-login');
  expect(dialog).toHaveTextContent('retained');
  expect(dialog).not.toHaveTextContent('fixture-secret-password');
  expect(dialog).not.toHaveTextContent('fixture-temporary-password');
  expect(dialog).not.toHaveTextContent('fixture-csrf-token');
  expect(dialog).not.toHaveTextContent('fixture-session-id');
  expect(dialog).not.toHaveTextContent('fixture-audit-token');
});

test('loading, empty, and error states are visible and retry recovers the table', async () => {
  let resolveRequest;
  api.fetchSecurityAuditEvents.mockImplementationOnce(() => new Promise((resolve) => {
    resolveRequest = resolve;
  }));
  render(<SecurityAuditPage />);
  expect(screen.getByRole('status')).toHaveTextContent('正在加载审计记录');
  resolveRequest(page([]));
  expect(await screen.findByText('暂无安全审计记录')).toBeInTheDocument();

  api.fetchSecurityAuditEvents.mockRejectedValueOnce(new Error('backend unavailable'));
  fireEvent.click(screen.getByRole('button', { name: '查询审计' }));
  expect(await screen.findByRole('alert')).toHaveTextContent('安全审计记录加载失败');

  api.fetchSecurityAuditEvents.mockResolvedValueOnce(page([auditEvent]));
  fireEvent.click(screen.getByRole('button', { name: '重试' }));
  expect(await screen.findByText('USER_DISABLE')).toBeInTheDocument();
});

test('English audit labels preserve identifiers and structured record values', async () => {
  const previous = getActiveLocale();
  try {
    setActiveLocale('en-US');
    render(<SecurityAuditPage />);
    expect(screen.getByRole('button', { name: 'Search audit events' })).toBeInTheDocument();
    fireEvent.click(await screen.findByRole('button', { name: 'View details for evt-1' }));
    const dialog = screen.getByRole('dialog');
    expect(dialog).toHaveTextContent('Audit details · evt-1');
    expect(dialog).toHaveTextContent('USER_DISABLE');
    expect(dialog).toHaveTextContent('req-1');
    expect(dialog.querySelector('pre')).toHaveTextContent('form-login');
  } finally {
    setActiveLocale(previous);
  }
});
