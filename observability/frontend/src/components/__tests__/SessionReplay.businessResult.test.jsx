import React from 'react';
import { act, cleanup, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { setObsDisplayOptions } from '../../hooks/useObsDisplayOption';
import SessionBusinessResult from '../SessionBusinessResult';
import SessionReplay from '../SessionReplay';
import SessionDetailModal from '../SessionDetailModal';
import { emit } from '../../utils/nav';
import { normalizeSessionTurn } from '../../api/normalizers';
import { fetchSessionDetail } from '../../api/client';

vi.mock('../../api/client', () => ({ fetchSessionDetail: vi.fn(), submitSatisfaction: vi.fn() }));
beforeEach(() => setObsDisplayOptions({ showSessionBusinessResult: true }));
afterEach(() => { cleanup(); setObsDisplayOptions(null); vi.clearAllMocks(); });

const operation = { operationId: 'op-bank', toolCallId: 'call-bank', attempt: 1, toolName: 'query_balance',
  outcome: 'COMPLETED', resultCode: 'COMPLETED', codeSource: 'TOOL_STATUS',
  receiptKind: 'DEMO_QUERY_RESULT', receipt: { balance: 0, currency: 'CNY' } };
const turn = { turnNumber: 1, status: 'completed', businessResultState: 'AVAILABLE', businessResultReason: null,
  businessResult: { schemaVersion: '1', scope: 'DEMO', summary: 'COMPLETED', operations: [operation] } };
const session = (item) => ({ sessionId: 'bank-session', systemKey: 'bank-a', producer: 'owner-a', turns: [item] });

test('session cards are hidden by default and update when the display setting changes', () => {
  setObsDisplayOptions(null);
  render(<SessionBusinessResult turn={turn} />);
  expect(screen.queryByRole('region', { name: '业务结果' })).not.toBeInTheDocument();
  act(() => setObsDisplayOptions({ showSessionBusinessResult: true }));
  expect(screen.getByRole('region', { name: '业务结果' })).toBeInTheDocument();
  act(() => setObsDisplayOptions({ showSessionBusinessResult: false }));
  expect(screen.queryByRole('region', { name: '业务结果' })).not.toBeInTheDocument();
});

test('an explicit waiting turn differs from a final turn with missing evidence', () => {
  const waiting = { status: 'waiting_user', businessResultState: 'WAITING_SOURCE', businessResultReason: 'NO_EXTENSION' };
  const view = render(<SessionBusinessResult turn={waiting} />);
  expect(screen.getByText('等待用户回复')).toBeInTheDocument();
  expect(screen.queryByText(/缺源/)).not.toBeInTheDocument();
  view.rerender(<SessionBusinessResult turn={{ ...waiting, status: 'COMPLETED' }} />);
  expect(screen.getByText(/缺源.*NO_EXTENSION/)).toBeInTheDocument();
});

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


test('recommendation V1 shows actual tool candidates without success or quality language', () => {
  const rec = { ...operation, toolName: 'recommend_wealth', receiptKind: 'DEMO_RECOMMENDATION_RESULT_V1',
    receipt: { recommendation_count: 2 }, resultReturnedAtUtc: '2026-12-01T16:20:00.123456Z' };
  render(<SessionDetailModal session={session({ ...turn, businessResult: { ...turn.businessResult, operations: [rec] } })} visible onClose={() => {}} />);
  expect(screen.getByText('工具返回 2 条候选')).toBeInTheDocument();
  expect(screen.queryByText(/推荐成功|命中率|质量评分/)).not.toBeInTheDocument();
});

test.each([['NOT_ENABLED', '推荐只读回执未启用'], ['UNSUPPORTED_RECEIPT_KIND', '不支持的回执类型'], ['INVALID_EXTENSION', '回执校验失败']])('governed diagnostic %s stays distinct', (reason, label) => {
  render(<SessionDetailModal session={session({ ...turn, businessResultState: 'WAITING_SOURCE', businessResultReason: reason, businessResult: null })} visible onClose={() => {}} />);
  expect(screen.getByText(new RegExp(label))).toBeInTheDocument();
  expect(screen.queryByText(/工具返回 [0-9]+ 条候选/)).not.toBeInTheDocument();
});

test.each([-1, 33, 2.5, '2', true, NaN, Infinity])('recommendation count %s cannot become a fact', (count) => {
  const rec = { ...operation, toolName: 'recommend_wealth', receiptKind: 'DEMO_RECOMMENDATION_RESULT_V1', receipt: { recommendation_count: count } };
  const value = normalizeSessionTurn({ ...turn, businessResult: { ...turn.businessResult, operations: [rec] } });
  expect(value.businessResultReason).toBe('INVALID_EXTENSION');
  expect(value.businessResult).toBeNull();
});

test('recommendation V1 rejects extra product fields, other tool, LIVE and unknown kind', () => {
  const rec = { ...operation, toolName: 'recommend_wealth', receiptKind: 'DEMO_RECOMMENDATION_RESULT_V1', receipt: { recommendation_count: 2 } };
  for (const raw of [
    { ...turn.businessResult, operations: [{ ...rec, receipt: { ...rec.receipt, product: 'x' } }] },
    { ...turn.businessResult, operations: [{ ...rec, product: 'x' }] },
    { ...turn.businessResult, operations: [{ ...rec, resultReturnedAtUtc: 'unknown' }] },
    { ...turn.businessResult, operations: [{ ...rec, toolName: 'query_balance' }] },
    { ...turn.businessResult, scope: 'LIVE', operations: [rec] },
  ]) expect(normalizeSessionTurn({ ...turn, businessResult: raw }).businessResultReason).toBe('INVALID_EXTENSION');
  expect(normalizeSessionTurn({ ...turn, businessResult: { ...turn.businessResult, operations: [{ ...rec, receiptKind: 'FUTURE_V2' }] } }).businessResultReason).toBe('UNSUPPORTED_RECEIPT_KIND');
});


test('recommendation cannot masquerade as old balance or omit its kind', () => {
  for (const rec of [
    { ...operation, toolName: 'recommend_wealth' },
    { ...operation, toolName: 'recommend_wealth', receiptKind: null, receipt: {} },
  ]) expect(normalizeSessionTurn({ ...turn, businessResult: { ...turn.businessResult, operations: [rec] } }).businessResultReason).toBe('INVALID_EXTENSION');
});

test('product explanation is labeled and exposes only its three governed receipt fields', () => {
  const explanation = { ...operation, toolName: 'shared_product_knowledge',
    receiptKind: 'DEMO_PRODUCT_EXPLANATION_RESULT_V1',
    receipt: { product_code: 'P-ALPHA', document_id: 'DOC-V1', source_version: '2026.11' } };
  render(<SessionDetailModal session={session({ ...turn,
    businessResult: { ...turn.businessResult, operations: [explanation] } })} visible onClose={() => {}} />);

  expect(screen.getAllByText('理财解读').length).toBeGreaterThan(0);
  expect(screen.getByText('商品代码：P-ALPHA')).toBeInTheDocument();
  expect(screen.getByText('文档 ID：DOC-V1')).toBeInTheDocument();
  expect(screen.getByText('来源版本：2026.11')).toBeInTheDocument();
  expect(screen.queryByText(/shared_product_knowledge|recommendation_count/)).toBeNull();
});

test('product explanation rejects bad binding, missing or extra fields, and unsafe text', () => {
  const explanation = { ...operation, toolName: 'shared_product_knowledge',
    receiptKind: 'DEMO_PRODUCT_EXPLANATION_RESULT_V1',
    receipt: { product_code: 'P-ALPHA', document_id: 'DOC-V1', source_version: '2026.11' } };
  const invalidResults = [
    { scope: 'LIVE', operations: [explanation] },
    { operations: [{ ...explanation, toolName: 'query_balance' }] },
    { operations: [{ ...explanation, codeSource: 'TOOL_CODE', outcome: 'FAILED', resultCode: 'TOOL_FAILED' }] },
    { operations: [{ ...explanation, outcome: 'FAILED' }] },
    { operations: [{ ...explanation, receipt: { product_code: 'P-ALPHA', document_id: 'DOC-V1' } }] },
    { operations: [{ ...explanation, receipt: { ...explanation.receipt, extra: 'x' } }] },
    ...['product_code', 'document_id', 'source_version'].flatMap(field =>
      ['', '   ', 'x'.repeat(129), 'line\nbreak', 'control\u0085char'].map(value => ({
        operations: [{ ...explanation, receipt: { ...explanation.receipt, [field]: value } }],
      }))),
  ];
  for (const result of invalidResults) {
    const value = normalizeSessionTurn({ ...turn, businessResult: { ...turn.businessResult, ...result } });
    expect(value.businessResultState).toBe('WAITING_SOURCE');
    expect(value.businessResultReason).toBe('INVALID_EXTENSION');
    expect(value.businessResult).toBeNull();
  }
});

test('enhanced redaction keeps a verified receipt visible without accepting numeric strings', () => {
  const project = balance => normalizeSessionTurn({ ...turn, businessResult: { ...turn.businessResult,
    operations: [{ ...operation, receipt: { balance, currency: 'CNY' } }] } });
  expect(project('[已隐藏]').businessResult.operations[0].receipt.balance).toBe('[已隐藏]');
  expect(project('1234').businessResult).toBeNull();
});
