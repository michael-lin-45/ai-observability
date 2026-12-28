import React from 'react';
import { render, screen, cleanup } from '@testing-library/react';
import { afterEach, expect, test, vi } from 'vitest';
import { normalizeSessionDetail } from '../normalizers';
import SessionDetailModal from '../../components/SessionDetailModal';

vi.mock('../client', () => ({ submitSatisfaction: vi.fn().mockResolvedValue({}) }));
afterEach(cleanup);
const raw = { sessionId: 'native', systemKey: 'native-jiuwen', producer: 'native-source', status: 'completed',
  turns: [{ turnNumber: 1, userMessage: 'hello', aiMessage: 'actual output', status: 'completed' }] };

test('missing numeric evidence remains null through session and turn normalization', () => {
  const value = normalizeSessionDetail(raw);
  expect(value.tokens).toBeNull();
  expect(value.totalDurationMs).toBeNull();
  expect(value.turns[0].tokens).toBeNull();
  expect(value.turns[0].durationMs).toBeNull();
});
test('explicit null canonical values cannot be overwritten by legacy zero aliases', () => {
  const value = normalizeSessionDetail({ ...raw, tokens: null, totalTokenInput: 0,
    turns: [{ ...raw.turns[0], tokens: null, tokenInput: 0, durationMs: null, duration: 0 }] });
  expect(value.tokens).toBeNull();
  expect(value.turns[0].tokens).toBeNull();
  expect(value.turns[0].durationMs).toBeNull();
});
test('explicit zero evidence is retained and rendered in both header and AI reply', () => {
  const value = normalizeSessionDetail({ ...raw, tokens: 0, totalDurationMs: 0,
    turns: [{ ...raw.turns[0], tokens: 0, durationMs: 0 }] });
  expect(value.tokens).toBe(0);
  expect(value.turns[0].duration).toBe('0ms');
  render(<SessionDetailModal session={value} visible onClose={() => {}} />);
  expect(screen.getAllByText(/0 tokens/).length).toBeGreaterThanOrEqual(2);
});
test('legacy summary cannot turn canonical missing evidence into measured zero', () => {
  const value = normalizeSessionDetail({ ...raw, tokens: null, totalDurationMs: null, durationText: '0ms',
    summary: { totalTokens: 0, totalDuration: '0ms', customMetadata: 'keep' } });
  expect(value.summary.totalTokens).toBeNull();
  expect(value.summary.totalDuration).toBe('缺数');
  expect(value.durationText).toBe('缺数');
  expect(value.summary.customMetadata).toBe('keep');
  render(<SessionDetailModal session={value} visible onClose={() => {}} />);
  expect(screen.queryByText('0ms')).toBeNull();
});
test('summary-only legacy payload remains readable when canonical fields are absent', () => {
  const value = normalizeSessionDetail({ ...raw, summary: { totalTokens: 7, totalDuration: '2s' } });
  expect(value.summary.totalTokens).toBe(7);
  expect(value.summary.totalDuration).toBe('2s');
});
test('real replay shows missing tokens and turn duration instead of fabricated zeros', () => {
  render(<SessionDetailModal session={normalizeSessionDetail(raw)} visible onClose={() => {}} />);
  expect(screen.getByText('Token 缺数')).toBeTruthy();
  expect(screen.queryByText(/耗时 0ms/)).toBeNull();
  expect(screen.getByText(/耗时 缺数/)).toBeTruthy();
});

test('replay keeps trace navigation without duplicating per-turn model diagnostics', () => {
  const value = normalizeSessionDetail(raw);
  Object.assign(value.turns[0], { traceId: 'linked-trace', tokens: 7,
    modelTokenSplit: { control: 2, business: 5, total: 7 },
    auxModelGroups: { EMBEDDING: { logicalCalls: 1, totalTokens: 42 } } });
  render(<SessionDetailModal session={value} visible onClose={() => {}} />);
  expect(screen.getByText('linked-trace')).toBeTruthy();
  expect(screen.queryByTestId('turn-token-split')).toBeNull();
  expect(screen.queryByTestId('turn-aux')).toBeNull();
});
