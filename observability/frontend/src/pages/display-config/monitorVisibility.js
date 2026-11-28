import { metricDisplayName, dimensionLabel, subDimensionLabel } from '../../i18n/metricPresentation';

export const LIVE_STATUSES = new Set(['AVAILABLE', 'PROXY', 'ALIAS']);
export const WAITING_PREFIX = 'WAITING_';
export const UNAVAILABLE_STATUSES = new Set(['UNAVAILABLE', 'NOT_IMPLEMENTED', 'WAITING_EXTERNAL']);
export const DEFERRED_WAIT_STATUSES = new Set(['WAITING_SOURCE', 'WAITING_EVALUATION']);

export const DIM_FILTERS = [
  { key: 'all', label: '全部一级' },
  { key: 'D1', label: 'D1' },
  { key: 'D2', label: 'D2' },
  { key: 'D3', label: 'D3' },
  { key: 'D4', label: 'D4' },
  { key: 'D5', label: 'D5' },
  { key: 'D6', label: 'D6' },
  { key: 'D7', label: 'D7' },
];

export const STATUS_FILTERS = [
  { key: 'all', label: '全部状态' },
  { key: 'live', label: '已接通' },
  { key: 'WAITING_SOURCE', label: '待数据源' },
  { key: 'WAITING_EXTERNAL', label: '需外部' },
  { key: 'WAITING_EVALUATION', label: '待评测' },
];

export function isWaitingStatus(status) {
  return DEFERRED_WAIT_STATUSES.has(status) || String(status || '').startsWith(WAITING_PREFIX);
}

export function isDeferredWaitStatus(status) {
  return DEFERRED_WAIT_STATUSES.has(status);
}

export function isUnavailableStatus(status) {
  return UNAVAILABLE_STATUSES.has(status);
}

export function filterMonitorMetrics(catalog, { dim = 'all', status = 'all', q = '' } = {}) {
  const needle = String(q || '').trim().toLowerCase();
  return (catalog || []).filter((m) => {
    if (dim !== 'all' && m.dimension !== dim) return false;
    if (status === 'live') {
      if (!LIVE_STATUSES.has(m.status)) return false;
    } else if (status !== 'all' && m.status !== status) {
      return false;
    }
    if (!needle) return true;
    const hay = `${m.metricId} ${m.displayName} ${metricDisplayName(m)} ${dimensionLabel(m.dimension)} ${subDimensionLabel(m.subDimension)} ${m.subDimension || ''} ${m.dimension || ''} ${m.dimensionName || ''}`;
    return hay.toLowerCase().includes(needle);
  });
}

/**
 * Mutate visibility of the current page-view (filtered) slice.
 * Predicate actions re-apply against the current hidden set: matching rows hide,
 * other rows in the same view are shown again — so "hide all" then "hide waiting"
 * restores live/unavailable rows in view.
 */
export function applyMonitorBulk(hiddenMetricIds, filteredMetrics, action) {
  const next = new Set(hiddenMetricIds || []);
  const rows = filteredMetrics || [];
  const ids = rows.map((m) => m.metricId).filter(Boolean);
  if (action === 'show' || action === 'select-all') {
    ids.forEach((id) => next.delete(id));
  } else if (action === 'hide' || action === 'select-none') {
    ids.forEach((id) => next.add(id));
  } else if (action === 'hide-wait') {
    assignSlice(next, rows, isDeferredWaitStatus);
  } else if (action === 'hide-unavailable') {
    assignSlice(next, rows, isUnavailableStatus);
  }
  return [...next];
}

function assignSlice(hidden, rows, predicate) {
  rows.forEach((m) => {
    if (!m.metricId) return;
    if (predicate(m.status)) hidden.add(m.metricId);
    else hidden.delete(m.metricId);
  });
}
