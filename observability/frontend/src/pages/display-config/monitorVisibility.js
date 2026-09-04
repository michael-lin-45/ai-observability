export const LIVE_STATUSES = new Set(['AVAILABLE', 'PROXY', 'ALIAS']);
export const WAITING_PREFIX = 'WAITING_';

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
  return String(status || '').startsWith(WAITING_PREFIX);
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
    const hay = `${m.metricId} ${m.displayName} ${m.subDimension || ''} ${m.dimension || ''} ${m.dimensionName || ''}`;
    return hay.toLowerCase().includes(needle);
  });
}

export function applyMonitorBulk(hiddenMetricIds, filteredMetrics, action) {
  const next = new Set(hiddenMetricIds || []);
  const ids = (filteredMetrics || []).map((m) => m.metricId).filter(Boolean);
  if (action === 'show') {
    ids.forEach((id) => next.delete(id));
  } else if (action === 'hide') {
    ids.forEach((id) => next.add(id));
  } else if (action === 'hide-wait') {
    (filteredMetrics || []).forEach((m) => {
      if (isWaitingStatus(m.status)) next.add(m.metricId);
    });
  }
  return [...next];
}
