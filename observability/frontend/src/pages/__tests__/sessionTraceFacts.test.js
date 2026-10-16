import { describe, expect, test } from 'vitest';
import { linkedTraceIds, tokensFromCollectedSpans } from '../sessionTraceFacts';

describe('session trace facts', () => {
  test('uses traces that share the session when the turn itself has no trace id', () => {
    expect(linkedTraceIds(
      { traceId: '', turns: [{ traceId: '' }] },
      [{ traceId: 'aaa' }, { traceId: 'bbb' }, { traceId: 'aaa' }],
    )).toEqual(['aaa', 'bbb']);
  });

  test('keeps a trace id already stored on the turn', () => {
    expect(linkedTraceIds(
      { turns: [{ traceId: 'own' }] },
      [{ traceId: 'other' }],
    )).toEqual(['own']);
  });

  test('sums gen_ai usage and stays missing when any usage span has no breakdown', () => {
    expect(tokensFromCollectedSpans([
      { spanKind: 'GEN_AI', tokenBreakdown: { inputTokens: 479, outputTokens: 36 } },
      { spanKind: 'TOOL' },
      { spanKind: 'GEN_AI', tokenBreakdown: { inputTokens: 541, outputTokens: 184 } },
    ])).toBe(1240);
    expect(tokensFromCollectedSpans([
      { spanKind: 'GEN_AI', tokenBreakdown: { inputTokens: 1, outputTokens: 1 } },
      { spanKind: 'GEN_AI', tokenBreakdown: null },
    ])).toBeNull();
  });
});