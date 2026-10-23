import React from 'react';
import { act, cleanup, render, screen } from '@testing-library/react';
import { afterEach, expect, test, vi } from 'vitest';
import SessionReplay from '../SessionReplay';
import SessionDetailModal from '../SessionDetailModal';
import { emit } from '../../utils/nav';
import { normalizeSessionTurn } from '../../api/normalizers';
import { fetchSessionDetail } from '../../api/client';

vi.mock('../../api/client', () => ({ fetchSessionDetail: vi.fn(), submitSatisfaction: vi.fn() }));
afterEach(() => { cleanup(); vi.clearAllMocks(); });

const operation = { operationId: 'op-bank', toolCallId: 'call-bank', attempt: 1, toolName: 'query_balance',
  outcome: 'COMPLETED', resultCode: 'COMPLETED', codeSource: 'TOOL_STATUS',
  receiptKind: 'DEMO_QUERY_RESULT', receipt: { balance: 0, currency: 'CNY' } };
const turn = { turnNumber: 1, status: 'completed', businessResultState: 'AVAILABLE', businessResultReason: null,
  businessResult: { schemaVersion: '1', scope: 'DEMO', summary: 'COMPLETED', operations: [operation] } };
const session = (item) => ({ sessionId: 'bank-session', systemKey: 'bank-a', producer: 'owner-a', turns: [item] });

test('original Replay shows DEMO query receipt and source while preserving real zero', async () => {
  fetchSessionDetail.mockResolvedValue(session(turn)); render(<SessionReplay />);
  await act(async () => { emit('session:replay', { sessionId: 'bank-session', systemKey: 'bank-a', producer: 'owner-a' }); });
  const dialog = screen.getByRole('dialog', { name: '会话回放' });
  expect(dialog.textContent).toContain('DEMO 查询结果');
  expect(dialog.textContent).toContain('TOOL_STATUS');
  expect(dialog.textContent).toContain('余额：0 CNY');
});

test('original detail shows ended runtime turn and unexecuted business cancellation separately', () => {
  const cancelled = { ...turn, businessResult: { ...turn.businessResult, summary: 'CANCELLED', operations: [{
    ...operation, outcome: 'CANCELLED', resultCode: 'CANCELLED', codeSource: 'CONFIRMATION_STATUS',
    confirmationDecision: 'CANCELLED', receiptKind: null, receipt: {},
  }] } };
  render(<SessionDetailModal session={session(cancelled)} visible onClose={() => {}} />);
  expect(screen.getByText('本轮已结束 / 业务已取消（未执行）')).toBeTruthy();
  expect(screen.queryByText('交易完成')).toBeNull();
});

test('partial source failure stays visible together with verified attempts', () => {
  render(<SessionDetailModal session={session({ ...turn, businessResultState: 'WAITING_SOURCE',
    businessResultReason: 'SIGNATURE_INVALID' })} visible onClose={() => {}} />);
  expect(screen.getByText(/结果不完整/)).toBeTruthy();
  expect(screen.getByText(/SIGNATURE_INVALID/)).toBeTruthy();
  expect(screen.getByText(/TOOL_STATUS/)).toBeTruthy();
});

test('confirmation alone is not rendered as tool success or a fabricated zero wait', () => {
  render(<SessionDetailModal session={session({ ...turn, businessResult: { ...turn.businessResult, summary: 'FAILED',
    operations: [{ ...operation, confirmationDecision: 'CONFIRMED', confirmationWaitMs: null,
      outcome: 'FAILED', resultCode: 'BANK_UNAVAILABLE', codeSource: 'TOOL_CODE', receiptKind: null, receipt: {} }] } })}
    visible onClose={() => {}} />);
  expect(screen.getByText('已确认（以实际执行结果为准）')).toBeTruthy();
  expect(screen.getByText(/BANK_UNAVAILABLE/)).toBeTruthy();
  expect(screen.getByText('确认等待：缺源')).toBeTruthy();
  expect(screen.queryByText('确认等待：0 ms')).toBeNull();
});

test('legacy turn status and prose cannot create a business result', () => {
  const normalized = normalizeSessionTurn({ status: 'completed', businessOutcome: 'completed', aiMessage: '转账成功' });
  expect(normalized.businessResultState).toBe('NOT_RECEIVED');
  expect(normalized.businessResult).toBeNull();
});

test('normalization rejects unavailable versions and preserves valid zero receipt values', () => {
  expect(normalizeSessionTurn(turn).businessResult.operations[0].receipt.balance).toBe(0);
  const unknown = normalizeSessionTurn({ ...turn, businessResult: { ...turn.businessResult, schemaVersion: '2' } });
  expect(unknown.businessResultState).toBe('WAITING_SOURCE');
  expect(unknown.businessResultReason).toBe('UNSUPPORTED_VERSION');
  expect(unknown.businessResult).toBeNull();
});

test('normalization refuses contradictory provenance, duplicate attempts and invented waiting reasons', () => {
  for (const item of [
    { ...turn, businessResultState: 'WAITING_SOURCE', businessResultReason: 'SOME_GUESSED_REASON' },
    { ...turn, businessResult: { ...turn.businessResult, operations: [operation, operation] } },
    { ...turn, businessResult: { ...turn.businessResult, operations: [{ ...operation, codeSource: 'TOOL_CODE' }] } },
  ]) {
    const value = normalizeSessionTurn(item);
    expect(value.businessResultState).toBe('WAITING_SOURCE');
    expect(value.businessResultReason).toBe('INVALID_EXTENSION');
    expect(value.businessResult).toBeNull();
  }
});

test('declared source capability gaps retain their governed absence reason without inventing a result', () => {
  const value = normalizeSessionTurn({ businessResultState: 'WAITING_SOURCE', businessResultReason: 'CHANNEL_NOT_BUILT' });
  expect(value.businessResultState).toBe('WAITING_SOURCE');
  expect(value.businessResultReason).toBe('CHANNEL_NOT_BUILT');
  expect(value.businessResult).toBeNull();
});
