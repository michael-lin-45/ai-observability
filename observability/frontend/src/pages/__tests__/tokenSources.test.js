import { describe, expect, it } from 'vitest';

import { tokenSourceReconciliation } from '../tokenSources';

const INTENT_ROWS = [
  { intent: 'CHAT', inputTokens: 18879, outputTokens: 441 },
  { intent: 'WEALTH', inputTokens: 120714, outputTokens: 20574 },
  { intent: 'TRANSFER', inputTokens: 9646, outputTokens: 1094 },
  { intent: 'BILL', inputTokens: 6660, outputTokens: 361 },
  { intent: 'ORCHESTRATION', inputTokens: 9898, outputTokens: 1239 },
];

describe('tokenSourceReconciliation', () => {
  it('reports the gap between the intent breakdown and the model totals of the same window', () => {
    // 2026-12-13 实页：意图拆解加总 189,506，模型用量合计 176,615。
    expect(tokenSourceReconciliation(INTENT_ROWS, { totalTokens: 176615 })).toEqual({
      intentTotal: 189506,
      modelTotal: 176615,
      diff: 12891,
    });
  });

  it('stays silent when both sides agree, when a side is missing, or when there is no usage', () => {
    expect(tokenSourceReconciliation(INTENT_ROWS, { totalTokens: 189506 })).toBeNull();
    expect(tokenSourceReconciliation(INTENT_ROWS, { totalTokens: null })).toBeNull();
    expect(tokenSourceReconciliation(INTENT_ROWS, undefined)).toBeNull();
    expect(tokenSourceReconciliation([], { totalTokens: 176615 })).toBeNull();
    expect(tokenSourceReconciliation(undefined, { totalTokens: 176615 })).toBeNull();
  });

  it('ignores rows whose token fields were not observed instead of treating them as zero evidence', () => {
    const partial = [...INTENT_ROWS, { intent: 'UNATTRIBUTED', inputTokens: null, outputTokens: undefined }];
    expect(tokenSourceReconciliation(partial, { totalTokens: 176615 }).intentTotal).toBe(189506);
  });
});
