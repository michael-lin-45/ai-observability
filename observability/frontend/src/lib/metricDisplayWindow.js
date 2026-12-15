export const STANDARD_METRIC_RANGE_MS = Object.freeze({
  '30m': 30 * 60 * 1000,
  '1h': 60 * 60 * 1000,
  '6h': 6 * 60 * 60 * 1000,
  '12h': 12 * 60 * 60 * 1000,
  '24h': 24 * 60 * 60 * 1000,
  '7d': 7 * 24 * 60 * 60 * 1000,
  '30d': 30 * 24 * 60 * 60 * 1000,
  '90d': 90 * 24 * 60 * 60 * 1000,
});

export const DEMO_METRIC_RANGE = '7d';

export function metricEvidenceWindow({ from, to, step } = {}) {
  if (step !== '5m' || typeof from !== 'string' || typeof to !== 'string') return null;
  const start = Date.parse(from);
  const end = Date.parse(to);
  const bucket = 5 * 60 * 1000;
  const duration = end - start;
  if (!Number.isFinite(duration) || duration <= 0 || duration > STANDARD_METRIC_RANGE_MS['90d']
    || start % bucket !== 0 || end % bucket !== 0) {
    return null;
  }
  return { from: new Date(start).toISOString(), to: new Date(end).toISOString(), step };
}

const STEP_BY_RANGE = Object.freeze({
  '7d': '1h',
  '30d': '1d',
  '90d': '1d',
});

const STEP_BUCKET_MS = Object.freeze({
  '5m': 5 * 60 * 1000,
  '1h': 60 * 60 * 1000,
  '1d': 24 * 60 * 60 * 1000,
});

export function rangeToQuery(rangeKey, now = new Date()) {
  const duration = STANDARD_METRIC_RANGE_MS[rangeKey];
  const rawTo = now instanceof Date ? new Date(now.getTime()) : new Date(now);
  const step = STEP_BY_RANGE[rangeKey] || '5m';
  // Keep the cache key on the step boundary, but round the end upward so
  // an event recorded in the still-open bucket (5m, 1h, or UTC 1d) is inside
  // the query and 1d windows align to UTC midnight for metric_daily_rollup.
  const bucketMs = STEP_BUCKET_MS[step];
  const to = new Date(Math.ceil(rawTo.getTime() / bucketMs) * bucketMs);
  if (!Number.isFinite(duration) || Number.isNaN(to.getTime())) {
    throw new Error('Invalid metric monitor range');
  }
  return {
    from: new Date(to.getTime() - duration).toISOString(),
    to: to.toISOString(),
    step,
  };
}
