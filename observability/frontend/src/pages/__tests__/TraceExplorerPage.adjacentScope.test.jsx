import React from 'react';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { beforeEach, expect, test, vi } from 'vitest';
import TraceExplorerPage from '../TraceExplorerPage';

const api = vi.hoisted(() => ({ fetchTraces: vi.fn(), fetchTraceDetail: vi.fn() }));
const refreshScope = vi.hoisted(() => vi.fn());
vi.mock('../../api/client', () => api);
vi.mock('../../hooks/useGlobalRefresh', () => ({ default: () => {} }));
vi.mock('../../utils/nav', () => ({ on: () => () => {}, sw: vi.fn() }));
vi.mock('../../context/SystemScopeContext', () => ({ useSystemScope: () => ({ mode: 'all', generation: 1,
  readableSystemKeys: ['crm'], isLegacy: false, refreshScope }) }));
vi.mock('../../components/TraceTable', () => ({ default: ({ traces, onViewDetail }) => traces.map((trace) => (
  <button key={trace.traceId} onClick={() => onViewDetail(trace)}>{trace.traceId}</button>
)) }));
vi.mock('../../components/trace-detail/TraceDetailDrawer', () => ({ default: ({ visible, onNavigateAdjacent }) => visible ? (
  <button onClick={() => onNavigateAdjacent('next')}>跨页下一条</button>
) : null }));

beforeEach(() => {
  window.history.replaceState(null, '', '/trace');
  refreshScope.mockReset();
  api.fetchTraceDetail.mockReset().mockImplementation(async (traceId) => ({ traceId, systemKey: 'crm', spanTree: [] }));
  api.fetchTraces.mockReset().mockResolvedValueOnce({ data: { content: [{ traceId: 't0', systemKey: 'crm' }], totalElements: 20 },
    meta: { appliedSystems: ['crm'] } });
});

test('跨页相邻Trace同样核验applied scope，错配不能进入详情', async () => {
  api.fetchTraces.mockResolvedValue({ data: { content: [{ traceId: 'ghost', systemKey: 'other' }], totalElements: 20 },
    meta: { appliedSystems: ['other'] } });
  render(<TraceExplorerPage />);
  fireEvent.click(await screen.findByText('t0'));
  fireEvent.click(await screen.findByText('跨页下一条'));
  await waitFor(() => expect(screen.getByText(/OBS_SCOPE_MISMATCH/)).toBeInTheDocument());
  expect(api.fetchTraceDetail).toHaveBeenCalledTimes(1);
  expect(screen.queryByText('ghost')).not.toBeInTheDocument();
  expect(refreshScope).toHaveBeenCalledTimes(1);
});

test('详情实际系统集合全在授权内时可打开，不能要求虚构单系统', async () => {
  api.fetchTraceDetail.mockResolvedValue({ traceId: 't0', systemKey: null, systemKeys: ['crm'], spanTree: [] });
  render(<TraceExplorerPage />);
  fireEvent.click(await screen.findByText('t0'));
  expect(await screen.findByText('跨页下一条')).toBeInTheDocument();
});

test('多系统详情中任一系统越权，即使单字段伪称crm也不得打开', async () => {
  api.fetchTraceDetail.mockResolvedValue({ traceId: 't0', systemKey: 'crm', systemKeys: ['crm', 'foreign'], spanTree: [] });
  render(<TraceExplorerPage />);
  fireEvent.click(await screen.findByText('t0'));
  await screen.findByText(/链路不存在或无权访问/);
  expect(screen.queryByText(/后端数据加载失败/)).not.toBeInTheDocument();
  expect(screen.queryByText('跨页下一条')).not.toBeInTheDocument();
});

test('日志来源系统不在授权内时保留拒绝提示，不让首查列表覆盖，也不请求详情', async () => {
  window.history.replaceState(null, '', '/trace?traceId=t0&systemKey=foreign');
  render(<TraceExplorerPage />);
  await waitFor(() => expect(screen.getByText(/链路不存在或无权访问/)).toBeInTheDocument());
  expect(api.fetchTraceDetail).not.toHaveBeenCalled();
  expect(api.fetchTraces).not.toHaveBeenCalled();
  expect(screen.queryByText('跨页下一条')).not.toBeInTheDocument();
});
