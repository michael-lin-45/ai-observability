export const DIMENSION_ORDER = ['D1', 'D2', 'D3', 'D4', 'D5', 'D6', 'D7'];

const FALLBACK_SUB_DIMENSION = '未分组';

export function moveItem(items, index, delta) {
  if (!Array.isArray(items)) return items;
  const target = index + delta;
  if (index < 0 || index >= items.length || target < 0 || target >= items.length) return items;
  const next = [...items];
  [next[index], next[target]] = [next[target], next[index]];
  return next;
}

export function moduleKey(dimension, subDimension) {
  return `${dimension || 'D?'}::${normalizeSubDimension(subDimension)}`;
}

export function buildOrderedMonitorTree(workingCatalog, monitor, referenceCatalog = workingCatalog) {
  const ordered = applyMonitorOrder(workingCatalog, monitor, referenceCatalog);
  const dimensions = new Map();
  ordered.forEach((metric) => {
    const dimension = metric.dimension || 'D?';
    if (!dimensions.has(dimension)) {
      dimensions.set(dimension, {
        key: dimension,
        label: metric.dimensionName || dimension,
        subs: new Map(),
        metrics: [],
      });
    }
    const dim = dimensions.get(dimension);
    const subDimension = normalizeSubDimension(metric.subDimension);
    if (!dim.subs.has(subDimension)) {
      dim.subs.set(subDimension, { name: subDimension, metrics: [] });
    }
    dim.metrics.push(metric);
    dim.subs.get(subDimension).metrics.push(metric);
  });
  return [...dimensions.values()].map((dimension) => ({
    ...dimension,
    subs: [...dimension.subs.values()],
  }));
}

export function moveMonitorModule(monitor, catalog, dimension, subDimension, delta) {
  const normalized = normalizedOrders(catalog, monitor);
  const modules = normalized.modules.get(dimension) || [];
  const index = modules.indexOf(normalizeSubDimension(subDimension));
  const next = moveItem(modules, index, delta);
  if (next === modules) return monitor;
  return {
    ...(monitor || {}),
    moduleOrderByDimension: {
      ...(monitor?.moduleOrderByDimension || {}),
      [dimension]: next,
    },
  };
}

export function moveMonitorMetric(monitor, catalog, metricId, delta) {
  const metric = (catalog || []).find((entry) => entry.metricId === metricId);
  if (!metric) return monitor;
  const key = moduleKey(metric.dimension, metric.subDimension);
  const normalized = normalizedOrders(catalog, monitor);
  const metrics = normalized.metrics.get(key) || [];
  const index = metrics.indexOf(metricId);
  const next = moveItem(metrics, index, delta);
  if (next === metrics) return monitor;
  return {
    ...(monitor || {}),
    metricOrderByModule: {
      ...(monitor?.metricOrderByModule || {}),
      [key]: next,
    },
  };
}

export function applyMonitorOrder(entries, monitor, referenceCatalog = entries) {
  const normalized = normalizedOrders(referenceCatalog, monitor);
  const inputOrder = new Map((entries || []).map((entry, index) => [entry.metricId, index]));
  const extraDimensionOrder = new Map();
  (referenceCatalog || []).forEach((entry) => {
    const dimension = entry.dimension || 'D?';
    if (!DIMENSION_ORDER.includes(dimension) && !extraDimensionOrder.has(dimension)) {
      extraDimensionOrder.set(dimension, extraDimensionOrder.size);
    }
  });

  return [...(entries || [])].sort((left, right) => {
    const leftDimension = left.dimension || 'D?';
    const rightDimension = right.dimension || 'D?';
    const dimensionDifference = dimensionRank(leftDimension, extraDimensionOrder)
      - dimensionRank(rightDimension, extraDimensionOrder);
    if (dimensionDifference) return dimensionDifference;

    const modules = normalized.modules.get(leftDimension) || [];
    const moduleDifference = rankOf(modules, normalizeSubDimension(left.subDimension))
      - rankOf(modules, normalizeSubDimension(right.subDimension));
    if (moduleDifference) return moduleDifference;

    const metrics = normalized.metrics.get(moduleKey(leftDimension, left.subDimension)) || [];
    const metricDifference = rankOf(metrics, left.metricId) - rankOf(metrics, right.metricId);
    if (metricDifference) return metricDifference;
    return (inputOrder.get(left.metricId) ?? 0) - (inputOrder.get(right.metricId) ?? 0);
  });
}

function normalizedOrders(catalog, monitor) {
  const defaultModules = new Map();
  const defaultMetrics = new Map();
  (catalog || []).forEach((metric) => {
    const dimension = metric.dimension || 'D?';
    const subDimension = normalizeSubDimension(metric.subDimension);
    const key = moduleKey(dimension, subDimension);
    appendUnique(defaultModules, dimension, subDimension);
    appendUnique(defaultMetrics, key, metric.metricId);
  });

  const modules = new Map();
  defaultModules.forEach((defaults, dimension) => {
    modules.set(
      dimension,
      mergeOrder(defaults, monitor?.moduleOrderByDimension?.[dimension]),
    );
  });

  const metrics = new Map();
  defaultMetrics.forEach((defaults, key) => {
    metrics.set(key, mergeOrder(defaults, monitor?.metricOrderByModule?.[key]));
  });
  return { modules, metrics };
}

function mergeOrder(defaults, configured) {
  const allowed = new Set(defaults);
  const configuredExisting = [];
  (configured || []).forEach((item) => {
    if (allowed.has(item) && !configuredExisting.includes(item)) configuredExisting.push(item);
  });
  return [...configuredExisting, ...defaults.filter((item) => !configuredExisting.includes(item))];
}

function appendUnique(map, key, value) {
  if (!map.has(key)) map.set(key, []);
  if (!map.get(key).includes(value)) map.get(key).push(value);
}

function normalizeSubDimension(subDimension) {
  return String(subDimension || '').trim() || FALLBACK_SUB_DIMENSION;
}

function rankOf(order, item) {
  const rank = order.indexOf(item);
  return rank < 0 ? Number.MAX_SAFE_INTEGER : rank;
}

function dimensionRank(dimension, extraDimensionOrder) {
  const rank = DIMENSION_ORDER.indexOf(dimension);
  if (rank >= 0) return rank;
  return DIMENSION_ORDER.length + (extraDimensionOrder.get(dimension) ?? Number.MAX_SAFE_INTEGER / 2);
}
