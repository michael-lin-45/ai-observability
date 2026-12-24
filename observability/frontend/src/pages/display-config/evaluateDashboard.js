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

function resolveExprCoverage(expr, samples) {
  let ids = [];
  try {
    ids = collectMetricIds(expr || '')
      .map((id) => DASHBOARD_ALIAS_METRICS[id] || id)
      .filter((id) => id && id !== 'WINDOW_SECONDS' && !String(id).startsWith('COCKPIT.'));
  } catch {
    ids = [];
  }
  const coverages = ids.map((id) => samples?.[id]?.coverage).filter(Boolean);
  if (coverages.length === 0) return null;
  for (const priority of ['UNAVAILABLE', 'WAITING', 'SPLIT_ONLY', 'PARTIAL', 'NO_DATA', 'FULL']) {
    if (coverages.includes(priority)) return priority;
  }
  return coverages[0];
}

export function evaluateCard(card, samples, windowSeconds, options = {}) {
  const primaryCoverage = resolveExprCoverage(card?.primary?.expr, samples);
  const secondary = (card.secondary || []).map((item) => {
    const coverage = resolveExprCoverage(item.expr, samples);
    const coverageField = coverage ? { coverage } : {};
    try {
      const value = evaluateFormula(item.expr, samples, windowSeconds);
      return {
        label: item.label || item.expr,
        value,
        ...coverageField,
        status: dashboardCardSourceStatus({ primary: item }, samples, value, null, options),
      };
    } catch {
      return {
        label: item.label || item.expr,
        value: null,
        ...coverageField,
        status: dashboardCardSourceStatus({ primary: item }, samples, null, 'missing', options),
      };
    }
  });
  const primaryCoverageField = primaryCoverage ? { coverage: primaryCoverage } : {};
  try {
    const value = evaluateFormula(card.primary?.expr || '', samples, windowSeconds);
    return {
      value,
      ...primaryCoverageField,
      secondary,
      error: null,
      status: dashboardCardSourceStatus(card, samples, value, null, options),
    };
  } catch (err) {
    return {
      value: null,
      ...primaryCoverageField,
      secondary,
      error: err.message,
      status: dashboardCardSourceStatus(card, samples, null, err.message, options),
    };
  }
}

/**
 * 卡片数据源状态。
 *
 * ★「还没拿到数」≠「确实没有数」（0915 空态误导修复）
 *
 * 首屏 batch 未返回时 `samples` 是空对象，旧实现一路落到 `error || value == null`
 * 被判 NO_DATA ⇒ 24 张卡全部渲染成 28px 灰色「暂无数据」，用户读到的结论是
 * 「系统没有数据」，实际是「请求还在飞」。现在由 `options.loading` 显式区分。
 *
 * 判定刻意收窄（必须同时满足三条），否则每次全局刷新都会把已显示的数据闪回骨架：
 *   1) 正在加载；2) 取不到值；3) **一点样本都没有**（即确实「还没拿到」）。
 * 只要已有样本，哪怕值取不到，也保留样本自身的业务状态（WAITING_* / STALE / NO_DATA…）。
 */
export function dashboardCardSourceStatus(card, samples, value, error, options = {}) {
  const { loading = false } = options || {};
  let ids = [];
  try {
    ids = collectMetricIds(card?.primary?.expr || '')
      .map((id) => DASHBOARD_ALIAS_METRICS[id] || id);
  } catch {
    ids = [];
  }
  const statuses = ids.map((id) => samples?.[id]?.status).filter(Boolean);

  if (loading && value == null && statuses.length === 0) return 'LOADING';

  const waiting = statuses.find((status) => String(status || '').startsWith('WAITING_'));
  if (waiting) return waiting;
  // A finite value can still be an old cache value. Preserve that source
  // status so the dashboard badge does not claim the card is realtime.
  if (statuses.includes('STALE')) return 'STALE';
  if (statuses.includes('UNAVAILABLE')) return 'UNAVAILABLE';
  // A NO_DATA sample is scoped upstream (reduceMetricResult): all systems keep a
  // reporting system as FRESH, so a remaining NO_DATA has no valid value and
  // must win over any retained number.
  if (statuses.includes('NO_DATA') || statuses.includes('EMPTY')) return 'NO_DATA';
  if (value != null && Number.isFinite(Number(value))) return null;
  if (error || value == null) return 'NO_DATA';
  return null;
}
