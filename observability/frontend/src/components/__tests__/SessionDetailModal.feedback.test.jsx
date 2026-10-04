import React from 'react';
import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { beforeEach, expect, test, vi } from 'vitest';
import SessionDetailModal from '../SessionDetailModal';
import { submitSatisfaction } from '../../api/client';

vi.mock('../../api/client', () => ({ submitSatisfaction: vi.fn() }));
const session = { sessionId: 'same', systemKey: 'a', producer: 'p', turns: [] };
const props = { session, visible: true, onClose: vi.fn(), onSatisfaction: vi.fn() };
beforeEach(() => { vi.clearAllMocks(); submitSatisfaction.mockResolvedValue({ scope: 'SESSION' }); });

test('writes the full identity and only marks a confirmed success', async () => {
  render(<SessionDetailModal {...props} />);
  fireEvent.click(screen.getByRole('button', { name: '👍' }));
  await screen.findByText(/评价已提交/);
  expect(submitSatisfaction).toHaveBeenCalledWith(expect.objectContaining({ sessionId: 'same', systemKey: 'a', producer: 'p' }));
  expect(props.onSatisfaction).toHaveBeenCalledTimes(1);
});

test('failure is visible, not submitted, and may be retried', async () => {
  submitSatisfaction.mockRejectedValueOnce(new Error('private database details'));
  render(<SessionDetailModal {...props} />);
  fireEvent.click(screen.getByRole('button', { name: '👍' }));
  await screen.findByRole('alert');
  expect(screen.queryByText(/评价已提交/)).toBeNull();
  expect(screen.getByRole('alert').textContent).not.toContain('private');
  expect(props.onSatisfaction).not.toHaveBeenCalled();
  fireEvent.click(screen.getByRole('button', { name: '👍' }));
  await screen.findByText(/评价已提交/);
  expect(submitSatisfaction).toHaveBeenCalledTimes(2);
});

test.each([{ satisfactionDisabled: true }, { session: { sessionId: 'same', turns: [] } }])('disabled or unidentified sessions never write: %j', async (override) => {
  render(<SessionDetailModal {...props} {...override} />);
  expect(screen.getByRole('button', { name: '👍' })).toBeDisabled();
  fireEvent.click(screen.getByRole('button', { name: '👍' }));
  expect(submitSatisfaction).not.toHaveBeenCalled();
});

test('same sid with another producer or system has independent rating state', async () => {
  const { rerender } = render(<SessionDetailModal {...props} />);
  fireEvent.click(screen.getByRole('button', { name: '👍' }));
  await screen.findByText(/评价已提交/);
  for (const identity of [{ producer: 'q' }, { systemKey: 'b' }]) {
    rerender(<SessionDetailModal {...props} session={{ ...session, ...identity }} />);
    expect(screen.queryByText(/评价已提交/)).toBeNull();
    expect(screen.getByRole('button', { name: '👍' })).toBeEnabled();
  }
  rerender(<SessionDetailModal {...props} />);
  expect(screen.getByText(/评价已提交/)).toBeInTheDocument();
});

test.each(['switch', 'close', 'unmount'])('late success after %s does not callback the current page', async (mode) => {
  let resolve;
  submitSatisfaction.mockImplementation(() => new Promise((done) => { resolve = done; }));
  const { rerender, unmount } = render(<SessionDetailModal {...props} />);
  fireEvent.click(screen.getByRole('button', { name: '👍' }));
  await waitFor(() => expect(submitSatisfaction).toHaveBeenCalledOnce());
  if (mode === 'unmount') unmount();
  else rerender(<SessionDetailModal {...props} visible={mode !== 'close'} session={mode === 'switch' ? { ...session, producer: 'q' } : session} />);
  await act(async () => resolve({ scope: 'SESSION' }));
  expect(props.onSatisfaction).not.toHaveBeenCalled();
  expect(screen.queryByText(/评价已提交/)).toBeNull();
});
