import React from 'react';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { beforeEach, expect, test, vi } from 'vitest';
import SessionViewerPage from '../SessionViewerPage';

const openTraceDetail = vi.hoisted(() => vi.fn());

vi.mock('../../api/client', () => ({
  fetchTraceDetail: vi.fn(async traceId => ({traceId})),
  fetchSessions: vi.fn().mockResolvedValue({
    content: [{ sessionId: 'session-1', traceId: 'trace-1', turns: [] }],
    totalElements: 1,
  }),
  fetchSessionDetail: vi.fn().mockImplementation(async (sessionId) => ({ sessionId, traceId: 'trace-1', turns: [] })),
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
      <span data-testid="session-modal-id">{session.sessionId}</span>
      <button
        type="button"
        onClick={() => onTraceClick(session.traceId, { sessionId: session.sessionId })}
      >
        查看完整链路
      </button>
    </div>
  ) : null,
}));
vi.mock('../../hooks/useGlobalRefresh', () => ({ default: () => {} }));

beforeEach(() => {
  openTraceDetail.mockClear();
  window.history.replaceState(null, '', '/session');
});

test('opens Trace through the SPA navigation bus instead of reloading the document', async () => {
  render(<SessionViewerPage />);

  await screen.findByRole('button', { name: '查看' });
  fireEvent.click(screen.getByRole('button', { name: '查看' }));
  fireEvent.click(await screen.findByRole('button', { name: '查看完整链路' }));

  await waitFor(() => expect(openTraceDetail).toHaveBeenCalledWith(
    'trace-1',
    { returnTo: 'session', sessionId: 'session-1' },
  ));
});

test('restores the Session Replay detail after returning from Trace', async () => {
  window.history.replaceState(null, '', '/session?restoreSessionId=session-restore');

  render(<SessionViewerPage />);

  expect(await screen.findByTestId('session-modal-id')).toHaveTextContent('session-restore');
  expect(new URLSearchParams(window.location.search).get('restoreSessionId')).toBe('session-restore');
});
