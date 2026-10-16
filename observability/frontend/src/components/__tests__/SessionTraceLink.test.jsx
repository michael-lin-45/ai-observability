import React from 'react';
import { fireEvent, render, screen } from '@testing-library/react';
import SessionDetailModal from '../SessionDetailModal';

vi.mock('../../api/client', () => ({
  submitSatisfaction: vi.fn(() => Promise.resolve()),
}));

const session = {
  sessionId: 'session-91',
  status: 'active',
  userId: 'user-1',
  channel: '手机银行',
  timeRange: '20:00 - 20:01',
  durationText: '1.5s',
  tokens: 120,
  turns: [
    {
      turnNumber: 1,
      turnId: 'turn-1',
      traceId: 'trace-turn-1',
      graphRunId: 'graph-run-91',
      time: '20:00:00',
      intent: 'TRANSFER',
      agentPath: 'bank.transfer',
      confidence: 0.98,
      duration: '1.5s',
      tokens: 120,
      status: 'WAITING_USER',
      userMessage: '给 13800138000 转账到 6222021234567890123',
      aiMessage: '已记录账号 6222021234567890123，请补充收款人',
    },
  ],
};

test('a session without a stored trace id still links traces that share its session id', () => {
  const onTraceClick = vi.fn();
  render(
    <SessionDetailModal
      visible
      session={{
        ...session,
        traceId: '',
        tokens: 1240,
        tokensSource: 'span',
        linkedTraceIds: ['f7e51f086f824e3e5a497c6234e214f4'],
        turns: [{ ...session.turns[0], traceId: '' }],
      }}
      onClose={() => {}}
      onTraceClick={onTraceClick}
    />,
  );
  fireEvent.click(screen.getByRole('button', { name: /查看链路 f7e51f08/i }));
  expect(onTraceClick).toHaveBeenCalledWith('f7e51f086f824e3e5a497c6234e214f4', {
    sessionId: 'session-91',
  });
  expect(screen.getByText(/1,240 tokens（链路合计）/)).toBeInTheDocument();
});

test('a session turn exposes one universal TraceID entry and opens its own trace', () => {
  const onTraceClick = vi.fn();
  render(
    <SessionDetailModal
      visible
      session={session}
      onClose={() => {}}
      onTraceClick={onTraceClick}
    />,
  );

  expect(screen.getByText('TraceID')).toBeInTheDocument();
  expect(screen.getByText('trace-turn-1')).toBeInTheDocument();
  expect(screen.queryByText('Graph Run')).not.toBeInTheDocument();
  expect(screen.queryByText('graph-run-91')).not.toBeInTheDocument();
  expect(screen.queryByText(/bank\.transfer/)).not.toBeInTheDocument();
  expect(screen.queryByText(/trace:/i)).not.toBeInTheDocument();
  expect(screen.getByText('等待用户补充')).toBeInTheDocument();

  fireEvent.click(screen.getByRole('button', { name: /查看本轮 Trace/i }));
  expect(onTraceClick).toHaveBeenCalledWith('trace-turn-1', { sessionId: 'session-91' });
});

test('a session turn hides confidence when the source did not provide it', () => {
  const withoutConfidence = {
    ...session,
    turns: [{ ...session.turns[0], confidence: null }],
  };

  render(
    <SessionDetailModal
      visible
      session={withoutConfidence}
      onClose={() => {}}
      onTraceClick={() => {}}
    />,
  );

  expect(screen.queryByText(/置信度/)).not.toBeInTheDocument();
  expect(screen.getByText(/意图/)).toHaveTextContent('TRANSFER');
});

test('a session turn hides legacy confidence values until a real collection contract is enabled', () => {
  render(
    <SessionDetailModal
      visible
      session={session}
      onClose={() => {}}
      onTraceClick={() => {}}
    />,
  );

  expect(screen.queryByText(/置信度/)).not.toBeInTheDocument();
});

test('session replay applies browser-side masking as defense in depth', () => {
  render(
    <SessionDetailModal
      visible
      session={session}
      onClose={() => {}}
      onTraceClick={() => {}}
    />,
  );

  expect(screen.queryByText(/13800138000/)).not.toBeInTheDocument();
  expect(screen.queryByText(/6222021234567890123/)).not.toBeInTheDocument();
  expect(screen.getByText(/138\*{4}8000/)).toBeInTheDocument();
  expect(screen.getAllByText(/6222\*+0123/).length).toBeGreaterThan(0);
});
