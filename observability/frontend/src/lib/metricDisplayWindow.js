export const STANDARD_METRIC_RANGE_MS = Object.freeze({
  '30m': 30 * 60 * 1000,
  '1h': 60 * 60 * 1000,
  '6h': 6 * 60 * 60 * 1000,
  '24h': 24 * 60 * 60 * 1000,
});

export const DEMO_METRIC_RANGE = '7d';
const DEMO_METRIC_RANGE_MS = 7 * 24 * 60 * 60 * 1000;

export function metricEvidenceWindow({ from, to, step } = {}) {
  if (step !== '5m' || typeof from !== 'string' || typeof to !== 'string') return null;
  const start = Date.parse(from);
  const end = Date.parse(to);
  const bucket = 5 * 60 * 1000;
  const duration = end - start;
  if (!Number.isFinite(duration) || duration <= 0 || duration > STANDARD_METRIC_RANGE_MS['24h']
    || start % bucket !== 0 || end % bucket !== 0) {
    return null;
  }
  return { from: new Date(start).toISOString(), to: new Date(end).toISOString(), step };
}

export function rangeToQuery(rangeKey, now = new Date()) {
  const demoWindow = rangeKey === DEMO_METRIC_RANGE;
  const duration = demoWindow ? DEMO_METRIC_RANGE_MS : STANDARD_METRIC_RANGE_MS[rangeKey];
  const rawTo = now instanceof Date ? new Date(now.getTime()) : new Date(now);
  // Keep the cache key on a five-minute boundary, but round the end upward so
  // an event recorded in the still-open bucket is inside the query. Flooring
  // the end hid every business event until the next boundary.
  const bucketMs = 5 * 60 * 1000;
  const to = new Date(Math.ceil(rawTo.getTime() / bucketMs) * bucketMs);
  if (!Number.isFinite(duration) || Number.isNaN(to.getTime())) {
    throw new Error('Invalid metric monitor range');
  }
  return {
    from: new Date(to.getTime() - duration).toISOString(),
    to: to.toISOString(),
    step: '5m',
    ...(demoWindow ? { displayWindow: 'DEMO_7D' } : {}),
  };
}
