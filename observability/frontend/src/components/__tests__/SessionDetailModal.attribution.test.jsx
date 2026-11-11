import React from 'react';
import { fireEvent, render, screen } from '@testing-library/react';
import { expect, test, vi } from 'vitest';
import SessionDetailModal from '../SessionDetailModal';
import { getActiveLocale, setActiveLocale } from '../../i18n/locale';

/**
 * T5-D（设计 72 §N.10.1 归属与导航）：会话详情头部保全 systemKey/producer；
 * 详情内 Trace 跳转传递完整已知身份；旧详情无身份不渲染归属占位。
 */

vi.mock('../../api/client', () => ({
  submitSatisfaction: vi.fn().mockResolvedValue({}),
}));

const baseSession = {
  sessionId: 'sess-1',
  userId: 'u1',
  channel: 'APP',
  timeRange: '10:00 - 10:05',
  durationText: '5m',
  tokens: 100,
  status: 'completed',
  turns: [],
};

test('详情头部回显 systemKey 与 producer 归属', () => {
  render(
    <SessionDetailModal
      session={{ ...baseSession, systemKey: 'crm', producer: 'producer-a' }}
      visible
      onClose={() => {}}
      onTraceClick={() => {}}
    />,
  );

  const identity = screen.getByTestId('session-identity');
  expect(identity.textContent).toContain('crm');
  expect(identity.textContent).toContain('producer-a');
});

test('旧详情无身份不渲染归属占位', () => {
  render(
    <SessionDetailModal
      session={{ ...baseSession }}
      visible
      onClose={() => {}}
      onTraceClick={() => {}}
    />,
  );

  expect(screen.queryByTestId('session-identity')).toBeNull();
});

test('头部带Trace ID的查看链路按钮传递三元组身份', () => {
  const onTraceClick = vi.fn();
  render(
    <SessionDetailModal
      session={{
        ...baseSession,
        systemKey: 'crm',
        producer: 'producer-a',
        traceId: 'trace-1',
      }}
      visible
      onClose={() => {}}
      onTraceClick={onTraceClick}
    />,
  );

  fireEvent.click(screen.getByRole('button', { name: '查看链路 trace-1 →', exact: true }));

  expect(onTraceClick).toHaveBeenCalledWith('trace-1', {
    sessionId: 'sess-1',
    systemKey: 'crm',
    producer: 'producer-a',
  });
});

test('轮次 Trace 跳转同样传递会话三元组身份', () => {
  const onTraceClick = vi.fn();
  render(
    <SessionDetailModal
      session={{
        ...baseSession,
        systemKey: 'crm',
        producer: 'producer-a',
        turns: [{ turnNumber: 1, time: '10:00', traceId: 'trace-turn-1' }],
      }}
      visible
      onClose={() => {}}
      onTraceClick={onTraceClick}
    />,
  );

  fireEvent.click(screen.getByRole('button', { name: /查看本轮 Trace/ }));

  expect(onTraceClick).toHaveBeenCalledWith('trace-turn-1', {
    sessionId: 'sess-1',
    systemKey: 'crm',
    producer: 'producer-a',
  });
});

test('request attempts are localized and trace links require the resolved session identity', () => {
  const original = getActiveLocale();
  const onTraceClick = vi.fn();
  const session = {
    ...baseSession,
    systemKey: 'mbank-demo',
    producer: 'mobile-ai-bank-agent',
    turns: [{ turnNumber: 1, attempts: [
      { attemptId: 'first-id', traceId: 'shared-trace', status: 'failed', tokens: 0 },
      { attemptId: 'second-id', traceId: null, status: 'waiting', tokens: null },
    ], recordedAttemptTokens: null }],
  };
  try {
    setActiveLocale('en-US');
    const { rerender } = render(<SessionDetailModal session={session} visible onClose={() => {}} onTraceClick={onTraceClick} />);
    expect(screen.getByRole('region', { name: 'Recorded request attempts' })).toHaveTextContent('0 Token');
    expect(screen.getByRole('region', { name: 'Recorded request attempts' })).toHaveTextContent('Request awaiting input');
    expect(screen.queryByText(/Recorded attempt tokens:/)).toBeNull();
    expect(screen.queryByRole('button', { name: 'View trace for attempt 2' })).toBeNull();
    fireEvent.click(screen.getByRole('button', { name: 'View trace for attempt 1' }));
    expect(onTraceClick).toHaveBeenCalledWith('shared-trace', {
      systemKey: 'mbank-demo', producer: 'mobile-ai-bank-agent', sessionId: 'sess-1', sourceSystemKey: 'mbank-demo',
    });
    rerender(<SessionDetailModal session={{ ...session, producer: null }} visible onClose={() => {}} onTraceClick={onTraceClick} />);
    expect(screen.queryByRole('button', { name: 'View trace for attempt 1' })).toBeNull();
  } finally {
    setActiveLocale(original);
  }
});
