/** 会话事件没带上的链路事实。只汇总已经在 span 上的用量，缺一处就不给合计。 */

export function linkedTraceIds(session, traceRows) {
  const own = [];
  if (session?.traceId) own.push(session.traceId);
  for (const turn of session?.turns || []) {
    if (turn?.traceId) own.push(turn.traceId);
  }
  const present = [...new Set(own.filter(Boolean))];
  if (present.length > 0) return present;
  return [...new Set((traceRows || []).map((row) => row?.traceId).filter(Boolean))];
}

export function tokensFromCollectedSpans(spans) {
  const usageSpans = (spans || []).filter((span) => {
    const kind = String(span?.spanKind || '').toUpperCase();
    return kind === 'GEN_AI' || kind.includes('LLM');
  });
  if (usageSpans.length === 0) return null;
  let sum = 0;
  for (const span of usageSpans) {
    const breakdown = span.tokenBreakdown;
    const input = breakdown?.inputTokens;
    const output = breakdown?.outputTokens;
    if (!Number.isFinite(input) || !Number.isFinite(output)) return null;
    sum += input + output;
  }
  return sum;
}
