const FIELDS = ['schemaVersion', 'state', 'reason', 'from', 'to', 'systemKey', 'value', 'count', 'sum', 'sourceUpdatedAt', 'freshnessSeconds', 'dataStatus', 'source', 'unit', 'aggregation', 'satisfiesCatalogAggregation', 'label'];
const STATES = new Set(['AVAILABLE', 'NOT_ENABLED', 'UNAVAILABLE', 'NO_DATA']);
const REASONS = {
  AVAILABLE: new Set(['RECEIVED_INTERVALS']), NOT_ENABLED: new Set(['NOT_ENABLED']),
  NO_DATA: new Set(['NO_RECEIVED_INTERVALS', 'ZERO_SAMPLES']),
  UNAVAILABLE: new Set(['SINGLE_SYSTEM_REQUIRED', 'INVALID_RANGE', 'SOURCE_IDENTITY_MISSING', 'SOURCE_CONFLICT', 'UNKNOWN_PREFIX', 'LEFT_BASELINE_MISSING', 'INVALID_SOURCE_DATA', 'UNIT_NOT_VERIFIED']),
};
const empty = (state, reason = state) => ({ state, reason, value: null, count: null, sum: null });

/** Strict receiver for independently versioned, read-only received-interval evidence. */
export function readRangeSummary(raw, expected) {
  if (raw === undefined) return empty('NOT_PROVIDED');
  if (!raw || typeof raw !== 'object' || Array.isArray(raw)) return empty('INVALID_EXTENSION');
  if (raw.schemaVersion !== 1) return empty('UNSUPPORTED_VERSION');
  if (Object.keys(raw).length !== FIELDS.length || FIELDS.some(k => !Object.hasOwn(raw, k))) return empty('INVALID_EXTENSION');
  const from = Date.parse(raw.from), to = Date.parse(raw.to);
  if (!STATES.has(raw.state) || !REASONS[raw.state]?.has(raw.reason)
      || !Number.isFinite(from) || !Number.isFinite(to) || from > to
      || raw.source !== 'sql-range-summary-v1' || raw.unit !== 'ms'
      || raw.label !== '整范围可复算样本数'
      || raw.aggregation !== 'RANGE_MEAN_OVER_RECEIVED_SAMPLES' || raw.satisfiesCatalogAggregation !== false || !expected
      || from !== Date.parse(expected.from) || to !== Date.parse(expected.to)
      || raw.systemKey !== (expected.systemKey || null)) return empty('INVALID_EXTENSION');
  const noNumbers = raw.value === null && raw.count === null && raw.sum === null;
  const validTime = Number.isFinite(Date.parse(raw.sourceUpdatedAt))
    && Number.isSafeInteger(raw.freshnessSeconds) && raw.freshnessSeconds >= 0;
  const numeric = Number.isSafeInteger(raw.count) && raw.count >= 0
    && Number.isFinite(raw.sum) && raw.sum >= 0;
  if (raw.state === 'AVAILABLE') {
    if (!expected.systemKey || !numeric || raw.count <= 0 || !Number.isFinite(raw.value) || raw.value < 0
        || Math.abs(raw.value - raw.sum / raw.count) > Math.max(1, raw.value) * 1e-12
        || !validTime || !['FRESH', 'STALE'].includes(raw.dataStatus)) return empty('INVALID_EXTENSION');
  } else if (raw.state === 'NO_DATA' && raw.reason === 'ZERO_SAMPLES') {
    if (raw.count !== 0 || raw.sum !== 0 || raw.value !== null || !validTime || !['FRESH', 'STALE'].includes(raw.dataStatus)) return empty('INVALID_EXTENSION');
  } else if (!noNumbers || raw.sourceUpdatedAt !== null || raw.freshnessSeconds !== -1 || raw.dataStatus !== null) {
    return empty('INVALID_EXTENSION');
  }
  return raw;
}
