import React from 'react';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { beforeEach, expect, test, vi } from 'vitest';
import SessionViewerPage from '../SessionViewerPage';

const openTraceDetail = vi.hoisted(() => vi.fn());

vi.mock('../../api/client', () => ({
  fetchSessions: vi.fn().mockResolvedValue({
    content: [{ sessionId: 'session-1', traceId: 'trace-1', turns: [] }],
    totalElements: 1,
  }),
  fetchSessionDetail: vi.fn().mockResolvedValue(null),
}));

vi.mock('../../utils/nav', () => ({ openTraceDetail }));

vi.mock('../../components/SessionFilter', () => ({ default: () => <div data-testid="session-filter" /> }));
vi.mock('../../components/SessionTable', () => ({
  default: ({ sessions, onViewSession }) => (
    <button type="button" onClick={() => onViewSession(sessions[0])}>查看</button>
  ),
}));
vi.mock('../../components/SessionDetailModal', () => ({
  default: ({ visible, session, onTraceClick }) => visible && session ? (
    <div role="dialog">
      <button type="button" onClick={() => onTraceClick(session.traceId)}>查看完整链路</button>
    </div>
  ) : null,
}));
vi.mock('../../hooks/useGlobalRefresh', () => ({ default: () => {} }));

beforeEach(() => {
  openTraceDetail.mockClear();
});

test('opens Trace through the SPA navigation bus instead of reloading the document', async () => {
  render(<SessionViewerPage />);

  await screen.findByRole('button', { name: '查看' });
  fireEvent.click(screen.getByRole('button', { name: '查看' }));
  fireEvent.click(await screen.findByRole('button', { name: '查看完整链路' }));

  await waitFor(() => expect(openTraceDetail).toHaveBeenCalledWith('trace-1'));
});
