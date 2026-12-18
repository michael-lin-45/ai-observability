import React from 'react';
import { fireEvent, render, screen } from '@testing-library/react';
import { expect, test, vi } from 'vitest';
import SessionDetailModal from '../SessionDetailModal';
import { submitSatisfaction } from '../../api/client';

vi.mock('../../api/client', () => ({ submitSatisfaction: vi.fn() }));

const session = {
  sessionId: 'read-only-session',
  systemKey: 'a',
  producer: 'p',
  turns: [{ userMessage: '查看账户', aiMessage: '账户信息已返回' }],
};

test('session replay renders both sides of the conversation without an operator feedback action', () => {
  render(<SessionDetailModal session={session} visible onClose={vi.fn()} />);
  expect(screen.getByText('查看账户')).toBeInTheDocument();
  expect(screen.getByText('账户信息已返回')).toBeInTheDocument();
  expect(screen.queryByRole('button', { name: /👍|👎|满意度/ })).toBeNull();
  expect(submitSatisfaction).not.toHaveBeenCalled();
});

test('closing replay with Escape never writes a feedback event', () => {
  const onClose = vi.fn();
  render(<SessionDetailModal session={session} visible onClose={onClose} />);
  fireEvent.keyDown(window, { key: 'Escape' });
  expect(onClose).toHaveBeenCalledOnce();
  expect(submitSatisfaction).not.toHaveBeenCalled();
});
