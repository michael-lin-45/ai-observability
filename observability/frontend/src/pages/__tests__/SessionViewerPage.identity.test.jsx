import React from 'react';
import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { beforeEach, expect, test, vi } from 'vitest';
import SessionViewerPage from '../SessionViewerPage';

/**
 * T5-D（设计 72 §N.7.1/§N.10.1）：列表详情以三元组深链打开，不能点 A 行却再发裸 ID；
 * 旧 restoreSessionId 与新 canonical URL（sessionId+systemKey+producer）走同一授权解析；
 * 裸 ID 多命中 409 时显示授权内候选，选择后才发精确三元组请求。
 */

const api = vi.hoisted(() => ({
  fetchTraceDetail: vi.fn(async traceId => ({traceId})),
  fetchSessions: vi.fn(),
  fetchSessionDetail: vi.fn(),
}));
const openTraceDetail = vi.hoisted(() => vi.fn());

vi.mock('../../api/client', () => api);
vi.mock('../../utils/nav', () => ({ openTraceDetail }));
vi.mock('../../components/SessionFilter', () => ({ default: () => <div data-testid="session-filter" /> }));
vi.mock('../../components/SessionTable', () => ({
  default: ({ sessions, onViewSession }) => (
    <div>
      {(sessions || []).map((s) => (
        <button
          key={s.sessionId}
          type="button"
          data-testid={`view-${s.sessionId}`}
          onClick={() => onViewSession(s)}
        >
          查看 {s.sessionId}
        </button>
      ))}
    </div>
  ),
}));
vi.mock('../../components/SessionDetailModal', () => ({
  default: ({ visible, session, onTraceClick, onClose }) => visible && session ? (
    <div role="dialog">
      <span data-testid="session-modal-id">{session.sessionId}</span>
      <button
        type="button"
        onClick={() => onTraceClick(session.traceId, {
          sessionId: session.sessionId,
          systemKey: session.systemKey,
          producer: session.producer,
        })}
      >
        查看完整链路
      </button>
      <button type="button" onClick={onClose}>关闭</button>
    </div>
  ) : null,
}));
vi.mock('../../hooks/useGlobalRefresh', () => ({ default: () => {} }));

beforeEach(() => {
  api.fetchSessions.mockReset().mockResolvedValue({ content: [], totalElements: 0 });
  api.fetchSessionDetail.mockReset();
  openTraceDetail.mockReset();
  window.history.replaceState(null, '', '/session');
});

test('Trace回跳restoreSessionId携带已知身份时不得退化为裸ID', async () => {
  window.history.replaceState(null, '', '/session?restoreSessionId=s1&systemKey=crm&producer=p-a');
  api.fetchSessionDetail.mockResolvedValue({ sessionId: 's1', systemKey: 'crm', producer: 'p-a', turns: [] });
  render(<SessionViewerPage />);
  await waitFor(() => expect(api.fetchSessionDetail).toHaveBeenCalledWith(expect.objectContaining({
    sessionId: 's1', systemKey: 'crm', producer: 'p-a',
  }), { signal: expect.any(AbortSignal) }));
});

test('半身份深链拒绝请求，不静默降为裸ID解析', async () => {
  window.history.replaceState(null, '', '/session?sessionId=s1&systemKey=crm');
  render(<SessionViewerPage />);
  await waitFor(() => expect(screen.getByText(/完整身份/)).toBeInTheDocument());
  expect(api.fetchSessionDetail).not.toHaveBeenCalled();
});

test('详情404清掉旧行兜底并显示同形错误，不继续展示回放', async () => {
  api.fetchSessions.mockResolvedValue({ content: [{ sessionId: 's1', systemKey: 'crm', producer: 'p' }], totalElements: 1 });
  api.fetchSessionDetail.mockRejectedValue({ response: { status: 404 }, message: 'not found' });
  render(<SessionViewerPage />);
  fireEvent.click(await screen.findByTestId('view-s1'));
  expect(await screen.findByText('会话不存在或无权访问')).toHaveAttribute('role', 'status');
  expect(screen.queryByText(/后端数据加载失败/)).not.toBeInTheDocument();
  expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
});

test('详情服务故障保留后端错误提示', async () => {
  api.fetchSessions.mockResolvedValue({ content: [{ sessionId: 's1', systemKey: 'crm', producer: 'p' }], totalElements: 1 });
  api.fetchSessionDetail.mockRejectedValue({ response: { status: 503 }, message: 'fixture service unavailable' });
  render(<SessionViewerPage />);
  fireEvent.click(await screen.findByTestId('view-s1'));
  expect(await screen.findByText(/后端数据加载失败.*fixture service unavailable/)).toBeInTheDocument();
  expect(screen.queryByText('会话不存在或无权访问')).not.toBeInTheDocument();
  expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
});

test('同页快速打开两个详情：晚到旧响应不能覆盖新选择', async () => {
  let resolveOld;
  api.fetchSessions.mockResolvedValue({ content: [{ sessionId: 's1' }, { sessionId: 's2' }], totalElements: 2 });
  api.fetchSessionDetail.mockImplementationOnce(() => new Promise((resolve) => { resolveOld = resolve; }))
    .mockResolvedValueOnce({ sessionId: 's2', turns: [] });
  render(<SessionViewerPage />);
  fireEvent.click(await screen.findByTestId('view-s1'));
  fireEvent.click(screen.getByTestId('view-s2'));
  await waitFor(() => expect(screen.getByTestId('session-modal-id')).toHaveTextContent('s2'));
  await act(async () => { resolveOld({ sessionId: 's1', turns: [] }); });
  expect(screen.getByTestId('session-modal-id')).toHaveTextContent('s2');
});

test('点击带三元组的行走精确三元组详情请求，不再发裸 ID', async () => {
  api.fetchSessions.mockResolvedValue({
    content: [{ sessionId: 'sess-1', systemKey: 'crm', producer: 'producer-a', turns: [] }],
    totalElements: 1,
  });
  api.fetchSessionDetail.mockResolvedValue(null);

  render(<SessionViewerPage />);
  fireEvent.click(await screen.findByTestId('view-sess-1'));

  await waitFor(() => expect(api.fetchSessionDetail).toHaveBeenCalledWith({
    sessionId: 'sess-1',
    systemKey: 'crm',
    producer: 'producer-a',
  }, { signal: expect.any(AbortSignal) }));
});

test('点击无身份旧行走裸 ID 兼容解析', async () => {
  api.fetchSessions.mockResolvedValue({
    content: [{ sessionId: 'sess-legacy', turns: [] }],
    totalElements: 1,
  });
  api.fetchSessionDetail.mockResolvedValue(null);

  render(<SessionViewerPage />);
  fireEvent.click(await screen.findByTestId('view-sess-legacy'));

  await waitFor(() => expect(api.fetchSessionDetail).toHaveBeenCalledWith('sess-legacy', { signal: expect.any(AbortSignal) }));
});

test('详情跳 Trace 的 returnContext 保全三元组身份', async () => {
  api.fetchSessions.mockResolvedValue({
    content: [{ sessionId: 'sess-1', systemKey: 'crm', producer: 'producer-a', traceId: 'trace-1', turns: [] }],
    totalElements: 1,
  });
  api.fetchSessionDetail.mockResolvedValue({
    sessionId: 'sess-1',
    systemKey: 'crm',
    producer: 'producer-a',
    traceId: 'trace-1',
    turns: [{ traceId: 'trace-1', userMessage: 'q', aiMessage: 'a' }],
  });

  render(<SessionViewerPage />);
  fireEvent.click(await screen.findByTestId('view-sess-1'));
  fireEvent.click(await screen.findByRole('button', { name: '查看完整链路' }));

  await waitFor(() => expect(openTraceDetail).toHaveBeenCalledWith(
    'trace-1',
    { returnTo: 'session', sessionId: 'sess-1', systemKey: 'crm', producer: 'producer-a' },
  ));
});

test('canonical URL恢复保全三元组，详情打开时保留可刷新深链，关闭才清理', async () => {
  window.history.replaceState(null, '', '/session?sessionId=sess-1&systemKey=crm&producer=producer-a');
  api.fetchSessionDetail.mockResolvedValue({ sessionId: 'sess-1', systemKey: 'crm', producer: 'producer-a', turns: [] });

  render(<SessionViewerPage />);

  await waitFor(() => expect(api.fetchSessionDetail).toHaveBeenCalledWith({
    sessionId: 'sess-1',
    systemKey: 'crm',
    producer: 'producer-a',
  }, { signal: expect.any(AbortSignal) }));
  await screen.findByRole('dialog');
  expect(new URLSearchParams(window.location.search).get('systemKey')).toBe('crm');
  fireEvent.click(screen.getByRole('button', { name: '关闭' }));
  expect(window.location.search).toBe('');
});

test('裸 ID 多命中 409：显示授权内候选，选择后才发精确三元组请求', async () => {
  api.fetchSessions.mockResolvedValue({
    content: [{ sessionId: 'sess-amb', turns: [] }],
    totalElements: 1,
  });
  api.fetchSessionDetail
    .mockRejectedValueOnce({
      response: {
        status: 409,
        data: {
          code: 'AMBIGUOUS_SESSION_ID',
          message: 'Multiple authorized sessions share this session id',
          data: {
            sessionId: 'sess-amb',
            candidates: [
              { systemKey: 'crm', producer: 'producer-a', sessionId: 'sess-amb', displayName: 'CRM 会话', canonicalUrl: '/obs/session?sessionId=sess-amb&systemKey=crm&producer=producer-a' },
              { systemKey: 'mbank-demo', producer: 'producer-b', sessionId: 'sess-amb', displayName: '手机银行会话', canonicalUrl: '/obs/session?sessionId=sess-amb&systemKey=mbank-demo&producer=producer-b' },
            ],
          },
        },
      },
    })
    .mockResolvedValueOnce({ sessionId: 'sess-amb', systemKey: 'crm', producer: 'producer-a', turns: [] });

  render(<SessionViewerPage />);
  fireEvent.click(await screen.findByTestId('view-sess-amb'));

  const candidates = await screen.findByTestId('session-candidates');
  expect(candidates.textContent).toContain('CRM 会话');
  expect(candidates.textContent).toContain('手机银行会话');
  // 候选不泄漏未授权信息：仅授权内 systemKey/producer
  expect(candidates.textContent).toContain('crm');
  expect(candidates.textContent).toContain('producer-a');

  fireEvent.click(screen.getByRole('button', { name: /CRM 会话/ }));

  await waitFor(() => expect(api.fetchSessionDetail).toHaveBeenLastCalledWith({
    sessionId: 'sess-amb',
    systemKey: 'crm',
    producer: 'producer-a',
  }, { signal: expect.any(AbortSignal) }));
  // 选择后候选列表消失
  await waitFor(() => expect(screen.queryByTestId('session-candidates')).toBeNull());
  expect(await screen.findByTestId('session-modal-id')).toHaveTextContent('sess-amb');
});

test('大候选分页只翻授权内下一页，不把本页长度当成总数', async () => {
  api.fetchSessions.mockResolvedValue({
    content: [{ sessionId: 'sess-wide', turns: [] }],
    totalElements: 1,
  });
  api.fetchSessionDetail
    .mockRejectedValueOnce({
      response: {
        status: 409,
        data: {
          code: 'AMBIGUOUS_SESSION_ID',
          data: {
            sessionId: 'sess-wide',
            number: 0,
            size: 10,
            totalElements: 25,
            candidates: [
              { systemKey: 'crm', producer: 'p-00', sessionId: 'sess-wide', displayName: '第一页', canonicalUrl: '/obs/session?sessionId=sess-wide' },
            ],
          },
        },
      },
    })
    .mockRejectedValueOnce({
      response: {
        status: 409,
        data: {
          code: 'AMBIGUOUS_SESSION_ID',
          data: {
            sessionId: 'sess-wide',
            number: 1,
            size: 10,
            totalElements: 25,
            candidates: [
              { systemKey: 'crm', producer: 'p-10', sessionId: 'sess-wide', displayName: '第二页', canonicalUrl: '/obs/session?sessionId=sess-wide' },
            ],
          },
        },
      },
    });

  render(<SessionViewerPage />);
  fireEvent.click(await screen.findByTestId('view-sess-wide'));
  expect(await screen.findByText('第一页')).toBeTruthy();
  fireEvent.click(screen.getByRole('button', { name: '候选下一页' }));
  expect(await screen.findByText('第二页')).toBeTruthy();
  expect(api.fetchSessionDetail).toHaveBeenLastCalledWith('sess-wide', expect.objectContaining({
    page: 1,
    size: 10,
  }));
});
