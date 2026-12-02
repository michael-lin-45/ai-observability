import { setObsDisplayOptions } from '../../hooks/useObsDisplayOption';
import React, { StrictMode, useEffect, useRef } from 'react';
import { render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { beforeEach, describe, expect, test, vi } from 'vitest';

const authState = vi.hoisted(() => ({ value: null }));

vi.mock('../../api/client', async (importOriginal) => {
  const actual = await importOriginal();
  return {
    ...actual,
    fetchSessions: vi.fn(),
    fetchSessionDetail: vi.fn(),
    fetchTraces: vi.fn(),
    fetchTraceDetail: vi.fn(),
    fetchLogs: vi.fn(),
  };
});
vi.mock('../../security/AuthContext', () => ({
  useOptionalAuth: () => authState.value,
  useAuth: () => authState.value,
}));

import SessionViewerPage from '../SessionViewerPage';
import TraceExplorerPage from '../TraceExplorerPage';
import LogViewerPage from '../LogViewerPage';
import { SystemScopeProvider, useSystemScope } from '../../context/SystemScopeContext';
import { fetchLogs, fetchSessionDetail, fetchSessions, fetchTraceDetail, fetchTraces } from '../../api/client';

/**
 * L8 §N.10.1 五页面接线（列表三页）：同一共享范围 → systemKey 收窄 + AbortController
 * + generation 代际；none/loading 停业务查询。fetchSessionDetail 三元组属 T5-D，不在本文件。
 */

const userFor = (keys) => ({
  id: 'u1',
  username: 'alice',
  ...(keys === null ? {} : { readableSystemKeys: keys, systemScopeRevision: 'rev-1' }),
});

function SelectDriver({ systemKey }) {
  const scope = useSystemScope();
  useEffect(() => { scope.selectSystem(systemKey); }, [scope, systemKey]);
  return null;
}

function SelectOnce({ systemKey }) {
  const scope = useSystemScope();
  const done = useRef(false);
  useEffect(() => {
    if (!done.current && scope.mode !== 'loading') {
      done.current = true;
      scope.selectSystem(systemKey);
    }
  }, [scope, systemKey]);
  return <output data-testid="scope-mode">{scope.mode}</output>;
}

function renderPage(page, { single = false, keys = ['mbank-demo', 'crm'] } = {}) {
  return render(
    <SystemScopeProvider>
      {single ? <SelectDriver systemKey="crm" /> : null}
      <MemoryRouter initialEntries={['/x']}>{page}</MemoryRouter>
    </SystemScopeProvider>,
  );
}

beforeEach(() => {
  setObsDisplayOptions({});
  vi.clearAllMocks();
  fetchSessions.mockResolvedValue({ content: [], totalElements: 0 });
  fetchTraces.mockResolvedValue({ content: [], totalElements: 0 });
  fetchLogs.mockResolvedValue({ content: [], totalElements: 0 });
  authState.value = { user: userFor(['mbank-demo', 'crm']), refreshMe: vi.fn() };
});

describe('列表三页共享范围接线', () => {
  test('FE-05会话聚合回显服务端实际范围，不用顶栏授权集合猜', async () => {
    fetchSessions.mockResolvedValue({ data: { content: [], totalElements: 0 },
      meta: { appliedSystems: ['crm', 'mbank-demo'], scopeKind: 'all' } });
    renderPage(<SessionViewerPage />);
    await waitFor(() => expect(fetchSessions).toHaveBeenCalled());
    expect(screen.queryByTestId('applied-systems')).not.toBeInTheDocument();
    setObsDisplayOptions({ showQueryScope: true });
    const applied = await screen.findByTestId('applied-systems');
    expect(applied).toHaveTextContent('crm');
    expect(applied).toHaveTextContent('mbank-demo');
    expect(applied).toHaveTextContent('实际查询范围');
  });

  test('FE-05响应范围校验失败不得回显未授权范围或保留旧汇总', async () => {
    setObsDisplayOptions({ showQueryScope: true });
    fetchSessions.mockResolvedValue({ data: { content: [], totalElements: 0 },
      meta: { appliedSystems: ['crm', 'foreign-secret'], scopeKind: 'all' } });
    renderPage(<SessionViewerPage />);
    await waitFor(() => expect(screen.getByText(/查询范围不一致/)).toBeInTheDocument());
    expect(screen.queryByTestId('applied-systems')).not.toBeInTheDocument();
    expect(screen.queryByText('foreign-secret')).not.toBeInTheDocument();
  });

  test('会话缺少可信 Trace 和 Token 时不按系统与裸 sessionId 补链', async () => {
    window.history.replaceState(null, '', '/session?sessionId=shared&systemKey=crm&producer=producer-a');
    try {
      fetchSessionDetail.mockResolvedValueOnce({
        sessionId: 'shared', systemKey: 'crm', producer: 'producer-a', tokens: null,
        fieldEvidence: { tokens: { status: 'WAITING_SOURCE' } },
        turns: [{ turnIndex: 1, traceId: null }],
      });
      fetchTraces.mockResolvedValue({
        content: [{ traceId: 'wrong-trace', systemKey: 'crm', producer: 'producer-b' }],
      });
      fetchTraceDetail.mockResolvedValueOnce({
        traceId: 'wrong-trace', systemKey: 'crm',
        collectedSpans: [{ spanKind: 'GEN_AI', tokenBreakdown: { inputTokens: 999, outputTokens: 1 } }],
      });
      renderPage(<SessionViewerPage />);
      await screen.findByRole('dialog', { name: '会话回放' });
      expect(fetchTraces).not.toHaveBeenCalled();
      expect(fetchTraceDetail).not.toHaveBeenCalled();
      expect(screen.getByText('Token 缺数')).toBeInTheDocument();
    } finally {
      window.history.replaceState(null, '', '/x');
    }
  });

  test('日志合并列表显示每行的系统归属，缺失身份不猜当前系统', async () => {
    fetchLogs.mockResolvedValue({
      content: [
        { id: 'log-crm', message: 'crm-log', systemKey: 'crm' },
        { id: 'log-demo', message: 'demo-log', systemKey: 'mbank-demo' },
        { id: 'log-unknown', message: 'unknown-log' },
      ], totalElements: 3, applied_systems: ['crm', 'mbank-demo'],
    });
    renderPage(<LogViewerPage />);
    expect(await screen.findByLabelText('日志所属系统 crm')).toHaveTextContent('crm');
    expect(screen.getByLabelText('日志所属系统 mbank-demo')).toHaveTextContent('mbank-demo');
    expect(screen.getByLabelText('日志所属系统未提供')).toHaveTextContent('归属未提供');
  });
  test.each([
    ['会话', SessionViewerPage, fetchSessions, { sessionId: 'strict-live-row', systemKey: 'crm', producer: 'p' }],
    ['链路', TraceExplorerPage, fetchTraces, { traceId: 'strict-live-row', systemKey: 'crm' }],
    ['日志', LogViewerPage, fetchLogs, { id: 'strict-log', message: 'strict-live-row', systemKey: 'crm' }],
  ])('%s StrictMode重放：取消首轮后仍真实呈现新响应', async (_, Page, fetcher, row) => {
    window.history.replaceState(null, '', '/x');
    authState.value = { user: userFor(['crm']), refreshMe: vi.fn() };
    fetcher.mockResolvedValue({ content: [row], totalElements: 1, applied_systems: ['crm'] });
    renderPage(<StrictMode><Page /></StrictMode>);
    expect(await screen.findByText(/strict-live-row/)).toBeInTheDocument();
  });
  test.each([
    ['会话', SessionViewerPage, fetchSessions, { sessionId: 'scope-leak-session', systemKey: 'other', producer: 'p' }],
    ['链路', TraceExplorerPage, fetchTraces, { traceId: 'scope-leak-trace', systemKey: 'other' }],
    ['日志', LogViewerPage, fetchLogs, { message: 'scope-leak-log', systemKey: 'other' }],
  ])('%s响应范围不符：刷新一次仍不符拒呈现业务行', async (_, Page, fetcher, row) => {
    authState.value = { user: userFor(['crm']), refreshMe: vi.fn() };
    fetcher.mockResolvedValue({ content: [row], totalElements: 1, applied_systems: ['crm', 'other'] });
    renderPage(<Page />);
    await waitFor(() => expect(screen.getByText(/查询范围不一致/)).toBeInTheDocument());
    expect(screen.queryByText(/scope-leak/)).not.toBeInTheDocument();
    expect(authState.value.refreshMe).toHaveBeenCalledTimes(1);
  });

  test('页面卸载主动中止未完成查询，不只依赖新请求取消旧请求', async () => {
    fetchLogs.mockImplementation(() => new Promise(() => {}));
    const view = renderPage(<LogViewerPage />);
    await waitFor(() => expect(fetchLogs).toHaveBeenCalled());
    const signal = fetchLogs.mock.calls.at(-1)[0].signal;
    view.unmount();
    expect(signal.aborted).toBe(true);
  });
  test('撤销选中系统后，全局刷新不再请求会话列表', async () => {
    authState.value = { user: userFor(['scope-a', 'scope-b']), refreshMe: vi.fn() };
    function App() {
      return (
        <SystemScopeProvider>
          <SelectOnce systemKey="scope-a" />
          <MemoryRouter><SessionViewerPage /></MemoryRouter>
        </SystemScopeProvider>
      );
    }
    const view = render(<App />);
    await waitFor(() => expect(fetchSessions).toHaveBeenCalled());
    expect(fetchSessions.mock.calls.at(-1)[0].systemKey).toBe('scope-a');
    const before = fetchSessions.mock.calls.length;
    authState.value = {
      user: { id: 'u1', username: 'alice', readableSystemKeys: ['scope-b'], systemScopeRevision: 'rev-2' },
      refreshMe: authState.value.refreshMe,
    };
    view.rerender(<App />);
    expect(await screen.findByTestId('scope-mode')).toHaveTextContent('selection-required');
    const { dispatchGlobalRefresh } = await import('../../lib/pageRefresh');
    dispatchGlobalRefresh();
    await new Promise((resolve) => setTimeout(resolve, 30));
    expect(fetchSessions.mock.calls.length).toBe(before);
  });

  test('SessionViewerPage：single 传 systemKey+signal', async () => {
    renderPage(<SessionViewerPage />, { single: true });

    await waitFor(() => expect(fetchSessions).toHaveBeenCalled());
    const args = fetchSessions.mock.calls.at(-1)[0];
    expect(args.systemKey).toBe('crm');
    expect(args.signal).toBeInstanceOf(AbortSignal);
  });

  test('SessionViewerPage：all 省略 systemKey 但仍带 signal', async () => {
    renderPage(<SessionViewerPage />);

    await waitFor(() => expect(fetchSessions).toHaveBeenCalled());
    const args = fetchSessions.mock.calls.at(-1)[0];
    expect(args.systemKey).toBeUndefined();
    expect('systemKey' in args).toBe(false);
    expect(args.signal).toBeInstanceOf(AbortSignal);
  });

  test('TraceExplorerPage：single 传 systemKey+signal', async () => {
    renderPage(<TraceExplorerPage />, { single: true });

    await waitFor(() => expect(fetchTraces).toHaveBeenCalled());
    const args = fetchTraces.mock.calls.at(-1)[0];
    expect(args.systemKey).toBe('crm');
    expect(args.signal).toBeInstanceOf(AbortSignal);
  });

  test('LogViewerPage：single 传 systemKey+signal', async () => {
    renderPage(<LogViewerPage />, { single: true });

    await waitFor(() => expect(fetchLogs).toHaveBeenCalled());
    const args = fetchLogs.mock.calls.at(-1)[0];
    expect(args.systemKey).toBe('crm');
    expect(args.signal).toBeInstanceOf(AbortSignal);
  });

  test('零授权（none）：三页全部停业务查询，不发假全集请求', async () => {
    authState.value = { user: userFor([]), refreshMe: vi.fn() };
    const view = renderPage(
      <><SessionViewerPage /><TraceExplorerPage /><LogViewerPage /></>,
    );

    await waitFor(() => expect(view.container.querySelector('*')).toBeTruthy());
    // 挂载 effect 已同步跑完：三页查询入口均被范围门挡住
    expect(fetchSessions).not.toHaveBeenCalled();
    expect(fetchTraces).not.toHaveBeenCalled();
    expect(fetchLogs).not.toHaveBeenCalled();
  });
});
