import { collectMetricIds } from './displayFormula';
import { DASHBOARD_ALIAS_METRICS } from './evaluateDashboard';
import {
  formatDeltaSemantic,
  metricDirection,
  toDisplayValue,
  toMetricView,
} from '../metric-monitor/metricMonitorModel';

const PERCENTILE = /^(P50|P95|P99)\(([A-Z]{2,8}-\d{3})\)$/;

export function primarySparkSeries(expr, result, catalogEntry) {
  const formula = String(expr || '').trim();
  const percentile = formula.match(PERCENTILE);
  if (percentile) {
    const field = percentile[1].toLowerCase();
    return sortedPoints(result)
      .map((point) => Number(point?.[field]))
      .filter((value) => Number.isFinite(value));
  }
  let ids = [];
  try {
    ids = collectMetricIds(formula)
      .map((id) => DASHBOARD_ALIAS_METRICS[id] || id)
      .filter((id) => id && id !== 'WINDOW_SECONDS' && !String(id).startsWith('COCKPIT.'));
  } catch {
    return [];
  }
  if (ids.length !== 1) return [];
  return (toMetricView(catalogEntry || { metricId: ids[0] }, result).points || [])
    .map((point) => point.value)
    .filter((value) => value != null && Number.isFinite(Number(value)))
    .map(Number);
}

export function windowChangePct(series) {
  const values = (series || []).filter((value) => Number.isFinite(Number(value))).map(Number);
  if (values.length < 2) return null;
  const first = values[0];
  const last = values[values.length - 1];
  if (first === 0) return null;
  return ((last - first) / Math.abs(first)) * 100;
}

export function presentWindowChange(series, catalogEntry) {
  const deltaPct = windowChangePct(series);
  const semantic = formatDeltaSemantic(deltaPct, metricDirection(catalogEntry));
  if (deltaPct == null) {
    return { text: null, deltaUp: null, note: null };
  }
  return {
    text: semantic.text,
    deltaUp: semantic.good == null ? null : !semantic.good,
    note: '所选时间内',
  };
}

export function sparkDisplaySeries(expr, result, catalogEntry) {
  const formula = String(expr || '').trim();
  if (PERCENTILE.test(formula)) {
    return primarySparkSeries(formula, result, catalogEntry)
      .map((value) => toDisplayValue(value, catalogEntry))
      .filter((value) => value != null && Number.isFinite(Number(value)));
  }
  return primarySparkSeries(formula, result, catalogEntry);
}

function sortedPoints(result) {
  return (Array.isArray(result?.points) ? result.points : [])
    .slice()
    .sort((left, right) => new Date(left.timestamp).getTime() - new Date(right.timestamp).getTime());
}
