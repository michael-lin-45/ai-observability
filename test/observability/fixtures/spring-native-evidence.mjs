export const SPRING_NATIVE_RAG_METRIC_IDS = Object.freeze([
  'RUN-006',
  'RUN-007',
  'QLT-011',
]);

export function traceBelongsToNativeSession(trace, native) {
  return Boolean(
    trace
      && native?.sessionId
      && trace.systemKey === native.systemKey
      && trace.sessionId === native.sessionId,
  );
}

export function hasFreshNativeMetricObservation(metric, runStartedAt) {
  const startedAtMs = typeof runStartedAt === 'number'
    ? runStartedAt
    : Date.parse(runStartedAt);
  const sourceUpdatedAtMs = Date.parse(metric?.sourceUpdatedAt);
  if (!Number.isFinite(startedAtMs) || !Number.isFinite(sourceUpdatedAtMs)
      || sourceUpdatedAtMs < startedAtMs || !String(metric?.source || '').startsWith('sql')) {
    return false;
  }

  return (metric.points || []).some((point) => (
    Date.parse(point.timestamp) >= startedAtMs
      && Number.isFinite(point.value)
      && Number.isFinite(point.count)
      && point.count > 0
  ));
}

export function hasCompleteNativeRagMetricEvidence(data, runStartedAt) {
  return SPRING_NATIVE_RAG_METRIC_IDS.every((metricId) => (
    hasFreshNativeMetricObservation(data?.[metricId], runStartedAt)
  ));
}
