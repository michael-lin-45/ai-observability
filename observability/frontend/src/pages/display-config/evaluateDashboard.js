import { collectMetricIds, evaluateFormula, lastSample } from './displayFormula';

export function collectDashboardMetricIds(config) {
  const ids = new Set();
  (config?.dashboard?.zones || []).forEach((zone) => {
    (zone.cards || []).forEach((card) => {
      try {
        collectMetricIds(card.primary?.expr || '').forEach((id) => ids.add(id));
      } catch { /* draft formulas may be invalid */ }
      (card.secondary || []).forEach((item) => {
        try {
          collectMetricIds(item.expr || '').forEach((id) => ids.add(id));
        } catch { /* ignore */ }
      });
    });
  });
  ids.delete('WINDOW_SECONDS');
  return [...ids].filter((id) => !String(id).startsWith('COCKPIT.'));
}

export function buildSamples(batchResults, realtime) {
  const samples = {};
  Object.entries(batchResults || {}).forEach(([metricId, result]) => {
    const sample = lastSample(result);
    if (sample) samples[metricId] = sample;
  });
  const completion = realtime?.completionRate;
  if (completion != null && Number.isFinite(Number(completion))) {
    samples['COCKPIT.BUSINESS_COMPLETION'] = { value: Number(completion) };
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
    return { value, secondary, error: null };
  } catch (err) {
    return { value: null, secondary: [], error: err.message };
  }
}
