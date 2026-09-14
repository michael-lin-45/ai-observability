import { collectMetricIds, evaluateFormula, BUSINESS_COMPLETION } from './displayFormula';
import { reduceMetricResult } from '../metric-monitor/metricMonitorModel';

export const DASHBOARD_ALIAS_METRICS = Object.freeze({
  [BUSINESS_COMPLETION]: 'BUS-020',
});

/**
 * Resolve a single-card expression to the stable ID used by the batch API.
 * Percentile expressions resolve to their inner metric, while aliases resolve
 * through the same map used by sample construction. Composite formulas have
 * no single curve source and deliberately return null.
 */
export function resolveDashboardMetricId(expression) {
  try {
    const ids = collectMetricIds(expression || '')
      .map((id) => DASHBOARD_ALIAS_METRICS[id] || id)
      .filter((id) => id && id !== 'WINDOW_SECONDS' && !String(id).startsWith('COCKPIT.'));
    return ids.length === 1 ? ids[0] : null;
  } catch {
    return null;
  }
}

export function isDashboardZoneVisible(zone) {
  return !zone?.hidden;
}

export function collectDashboardMetricIds(config) {
  const ids = new Set();
  (config?.dashboard?.zones || []).forEach((zone) => {
    if (!isDashboardZoneVisible(zone) || zone.kind === 'diagnosis') return;
    (zone.cards || []).forEach((card) => {
      try {
        collectMetricIds(card.primary?.expr || '').forEach((id) => ids.add(DASHBOARD_ALIAS_METRICS[id] || id));
      } catch { /* draft formulas may be invalid */ }
      (card.secondary || []).forEach((item) => {
        try {
          collectMetricIds(item.expr || '').forEach((id) => ids.add(DASHBOARD_ALIAS_METRICS[id] || id));
        } catch { /* ignore */ }
      });
    });
  });
  ids.delete('WINDOW_SECONDS');
  return [...ids].filter((id) => !String(id).startsWith('COCKPIT.'));
}

export function buildSamples(batchResults, realtime, catalogEntries = []) {
  const samples = {};
  const catalog = new Map((Array.isArray(catalogEntries) ? catalogEntries : catalogEntries?.metrics || [])
    .filter((entry) => entry?.metricId)
    .map((entry) => [entry.metricId, entry]));
  Object.entries(batchResults || {}).forEach(([metricId, result]) => {
    const sample = reduceMetricResult(catalog.get(metricId) || { metricId }, result);
    if (sample) samples[metricId] = sample;
  });
  const completion = samples['BUS-020'];
  if (completion) samples[BUSINESS_COMPLETION] = completion;
  const realtimeCompletion = realtime?.completionRate;
  if (realtimeCompletion != null && Number.isFinite(Number(realtimeCompletion))) {
    samples[BUSINESS_COMPLETION] = { value: Number(realtimeCompletion), status: 'FRESH' };
  }
  return samples;
}

export function evaluateCard(card, samples, windowSeconds) {
  try {
    const value = evaluateFormula(card.primary?.expr || '', samples, windowSeconds);
    const secondary = (card.secondary || []).map((item) => {
      try {
        return { label: item.label || item.expr, value: evaluateFormula(item.expr, samples, windowSeconds) };
      } catch {
        return { label: item.label || item.expr, value: null };
      }
    });
    return { value, secondary, error: null, status: dashboardCardSourceStatus(card, samples, value, null) };
  } catch (err) {
    return {
      value: null,
      secondary: [],
      error: err.message,
      status: dashboardCardSourceStatus(card, samples, null, err.message),
    };
  }
}

export function dashboardCardSourceStatus(card, samples, value, error) {
  let ids = [];
  try {
    ids = collectMetricIds(card?.primary?.expr || '')
      .map((id) => DASHBOARD_ALIAS_METRICS[id] || id);
  } catch {
    ids = [];
  }
  const statuses = ids.map((id) => samples?.[id]?.status).filter(Boolean);
  const waiting = statuses.find((status) => String(status || '').startsWith('WAITING_'));
  if (waiting) return waiting;
  // A finite value can still be an old cache value. Preserve that source
  // status so the dashboard badge does not claim the card is realtime.
  if (statuses.includes('STALE')) return 'STALE';
  if (value != null && Number.isFinite(Number(value))) return null;
  if (statuses.includes('UNAVAILABLE')) return 'UNAVAILABLE';
  if (error || value == null) return 'NO_DATA';
  return null;
}
