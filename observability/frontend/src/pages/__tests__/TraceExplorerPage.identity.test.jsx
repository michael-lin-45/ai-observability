import React from 'react';
import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { beforeEach, expect, test, vi } from 'vitest';
import TraceExplorerPage from '../TraceExplorerPage';

/**
 * T5-D（设计 72 §N.7.1）：Trace 关闭后回跳会话详情必须保全三元组身份；
 * 无身份旧链接保持旧 URL 形态（兼容）；return* query 关闭时全部清理。
 */

const api = vi.hoisted(() => ({
  fetchTraces: vi.fn(),
  fetchTraceDetail: vi.fn(),
}));
const sw = vi.hoisted(() => vi.fn());
const navOn = vi.hoisted(() => vi.fn());

vi.mock('../../api/client', () => api);
vi.mock('../../hooks/useGlobalRefresh', () => ({ default: () => {} }));
vi.mock('../../utils/nav', () => ({ on: navOn, sw }));
vi.mock('../../components/TraceTable', () => ({
  default: ({ onViewDetail }) => (
    <div data-testid="trace-table">
      <button type="button" onClick={() => onViewDetail({ traceId: 'manual-trace' })}>
        打开 Trace
      </button>
    </div>
  ),
}));
vi.mock('../../components/trace-detail/TraceDetailDrawer', () => ({
  default: ({ visible, trace, onClose }) => visible && trace ? (
    <div data-testid="trace-drawer">
      <button type="button" onClick={onClose}>关闭 Trace</button>
    </div>
  ) : null,
}));

beforeEach(() => {
  api.fetchTraces.mockReset().mockResolvedValue({ content: [], totalElements: 0 });
  api.fetchTraceDetail.mockReset().mockResolvedValue({ traceId: 'trace-1', spanTree: [] });
  sw.mockReset();
  navOn.mockReset().mockReturnValue(() => {});
  window.history.replaceState(null, '', '/trace');
});

test('带身份的会话来源：关闭抽屉回跳 restore URL 保全三元组', async () => {
  api.fetchTraceDetail.mockResolvedValue({ traceId: 'trace-1', systemKeys: ['crm', 'bank'], spanTree: [] });
  window.history.replaceState(
    null,
    '',
    '/trace?traceId=trace-1&returnTo=session&returnSessionId=sess-1&returnSystemKey=crm&returnProducer=producer-a',
  );

  render(<TraceExplorerPage />);
  await screen.findByTestId('trace-drawer');
  fireEvent.click(screen.getByRole('button', { name: '关闭 Trace' }));

  await waitFor(() => expect(sw).toHaveBeenCalledWith(
    '/session?restoreSessionId=sess-1&systemKey=crm&producer=producer-a',
    { replace: true },
  ));
});

const sessionReturn = 'returnTo=session&returnSessionId=sess-1&returnSystemKey=crm&returnProducer=producer-a';

test.each([
  ['&returnCallType=TOOL&returnCallPage=2&returnLang=en-US', '/insight?tab=external&callType=TOOL&callPage=2&lang=en-US'],
  ['&returnCallType=unknown&returnCallPage=0&returnUrl=https://example.test', '/insight?tab=external'],
])('外部调用关闭回到台账，只恢复允许的参数（%s）', async (params, path) => {
  window.history.replaceState(null, '', `/trace?traceId=trace-1&returnTo=insight-external${params}#trace=trace-1`);
  render(<TraceExplorerPage />);
  await screen.findByTestId('trace-drawer');
  fireEvent.click(screen.getByRole('button', { name: '关闭 Trace' }));

  expect(sw).toHaveBeenCalledWith(path, { replace: true, state: { restoreExternalTraceScroll: true } });
});

test.each([
  `/trace?traceId=trace-1&${sessionReturn}`,
  `/trace?${sessionReturn}#trace=trace-1`,
])('会话来源深链拒绝仅归另一系统的同 ID Trace：%s', async (url) => {
  window.history.replaceState(null, '', url);
  api.fetchTraceDetail.mockResolvedValue({ traceId: 'trace-1', systemKeys: ['bank'], spanTree: [] });
  render(<TraceExplorerPage />);
  await screen.findByText(/链路不存在或无权访问/);
  expect(screen.queryByTestId('trace-drawer')).toBeNull();
});

test('已挂载的 Trace 页收到会话导航时仍核对来源系统', async () => {
  api.fetchTraceDetail.mockResolvedValue({ traceId: 'trace-1', systemKeys: ['bank'], spanTree: [] });
  render(<TraceExplorerPage />);
  const listener = navOn.mock.calls.find(([event]) => event === 'trace:open')[1];
  await act(async () => listener({ detail: {
    traceId: 'trace-1',
    returnContext: { returnTo: 'session', sessionId: 'sess-1', systemKey: 'crm', producer: 'producer-a' },
  } }));
  expect(screen.getByText(/链路不存在或无权访问/)).toBeInTheDocument();
  expect(screen.queryByTestId('trace-drawer')).toBeNull();
});

test('浏览历史切换同 ID Trace 的会话来源时重新核对归属', async () => {
  api.fetchTraceDetail.mockResolvedValue({ traceId: 'trace-1', systemKeys: ['bank'], spanTree: [] });
  window.history.replaceState(null, '', '/trace#trace=trace-1');
  render(<TraceExplorerPage />);
  await screen.findByTestId('trace-drawer');
  window.history.replaceState(null, '', `/trace?${sessionReturn}#trace=trace-1`);
  await act(async () => window.dispatchEvent(new PopStateEvent('popstate')));
  await screen.findByText(/链路不存在或无权访问/);
  expect(screen.queryByTestId('trace-drawer')).toBeNull();
});

test('无身份旧链接回跳保持旧 URL 形态（兼容）', async () => {
  window.history.replaceState(
    null,
    '',
    '/trace?traceId=trace-1&returnTo=session&returnSessionId=session-1',
  );

  render(<TraceExplorerPage />);
  await screen.findByTestId('trace-drawer');
  fireEvent.click(screen.getByRole('button', { name: '关闭 Trace' }));

  await waitFor(() => expect(sw).toHaveBeenCalledWith(
    '/session?restoreSessionId=session-1',
    { replace: true },
  ));
});

test('详情404不能继续展示列表兜底', async () => {
  window.history.replaceState(null, '', '/trace?traceId=trace-1');
  api.fetchTraceDetail.mockRejectedValue({ response: { status: 404 }, message: 'not found' });
  render(<TraceExplorerPage />);
  await waitFor(() => expect(screen.getByText(/链路不存在或无权访问/)).toBeInTheDocument());
  expect(screen.queryByTestId('trace-drawer')).toBeNull();
});

test('关闭详情后晚到响应不得重新打开或提交，且取消网络请求', async () => {
  let resolve;
  api.fetchTraceDetail.mockImplementation(() => new Promise((done) => { resolve = done; }));
  window.history.replaceState(null, '', '/trace?traceId=trace-1');
  const { unmount } = render(<TraceExplorerPage />);
  await waitFor(() => expect(api.fetchTraceDetail).toHaveBeenCalled());
  const signal = api.fetchTraceDetail.mock.calls[0][1]?.signal;
  unmount();
  expect(signal?.aborted).toBe(true);
  await act(async () => { resolve({ traceId: 'trace-1', spanTree: [] }); });
});

test('sessionId深链首查携带URL筛选而非旧闭包', async () => {
  window.history.replaceState(null, '', '/trace?sessionId=s1');
  render(<TraceExplorerPage />);
  await waitFor(() => expect(api.fetchTraces).toHaveBeenCalledWith(expect.objectContaining({ sessionId: 's1' })));
});

test('深链关闭时 returnSystemKey/returnProducer query 一并清理', async () => {
  window.history.replaceState(
    null,
    '',
    '/trace?traceId=trace-1&returnSystemKey=crm&returnProducer=producer-a',
  );

  render(<TraceExplorerPage />);
  await screen.findByTestId('trace-drawer');
  fireEvent.click(screen.getByRole('button', { name: '关闭 Trace' }));

  await waitFor(() => expect(window.location.search).toBe(''));
});

test.each([
  ['另一系统', { systemKey: 'a', systemKeys: ['a'] }],
  ['多系统聚合', { systemKey: 'b', systemKeys: ['a', 'b'] }],
  ['无归属', {}],
])('日志来源深链拒绝%s的Trace，不能只信URL身份', async (_name, identity) => {
  window.history.replaceState(null, '', '/trace?traceId=trace-1&systemKey=b');
  api.fetchTraceDetail.mockResolvedValue({ traceId: 'trace-1', spanTree: [], ...identity });
  render(<TraceExplorerPage />);
  await waitFor(() => expect(api.fetchTraceDetail).toHaveBeenCalled());
  await waitFor(() => expect(screen.getByText(/链路不存在或无权访问/)).toBeInTheDocument());
  expect(screen.queryByTestId('trace-drawer')).toBeNull();
});

test.each(['/trace?traceId=trace-1&systemKey=b', '/trace?systemKey=b#trace=trace-1'])('日志来源单系统匹配才能打开，关闭后来源systemKey一并清理：%s', async (url) => {
  window.history.replaceState(null, '', url);
  api.fetchTraceDetail.mockResolvedValue({ traceId: 'trace-1', systemKey: 'b', systemKeys: ['b'], spanTree: [] });
  render(<TraceExplorerPage />);
  await screen.findByTestId('trace-drawer');
  expect(api.fetchTraceDetail).toHaveBeenCalledWith('trace-1', expect.objectContaining({ systemKey: 'b' }));
  fireEvent.click(screen.getByRole('button', { name: '关闭 Trace' }));
  await waitFor(() => expect(window.location.search).toBe(''));
});

test('an attempt link already on the Trace page rejects a multi-system collision', async () => {
  window.history.replaceState(null, '', '/trace');
  api.fetchTraceDetail.mockResolvedValue({ traceId: 'shared', systemKeys: ['a', 'b'], spanTree: [] });
  render(<TraceExplorerPage />);
  const listener = navOn.mock.calls.find(([event]) => event === 'trace:open')[1];
  await act(async () => listener({ detail: {
    traceId: 'shared', returnContext: { returnTo: 'session', sessionId: 'same', systemKey: 'b', producer: 'bank', sourceSystemKey: 'b' },
  } }));
  expect(screen.getByText(/链路不存在或无权访问/)).toBeInTheDocument();
  expect(screen.queryByTestId('trace-drawer')).toBeNull();
});
