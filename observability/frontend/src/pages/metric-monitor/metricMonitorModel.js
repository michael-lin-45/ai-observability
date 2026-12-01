import { phrase } from '../../i18n/phrases';
import { metricUnitLabel } from '../../i18n/metricPresentation';

const RANGE_MS = Object.freeze({
  '30m': 30 * 60 * 1000,
  '1h': 60 * 60 * 1000,
  '6h': 6 * 60 * 60 * 1000,
  '24h': 24 * 60 * 60 * 1000,
});

export function metricEvidenceWindow({ from, to, step } = {}) {
  if (step !== '5m' || typeof from !== 'string' || typeof to !== 'string') return null;
  const start = Date.parse(from);
  const end = Date.parse(to);
  const bucket = 5 * 60 * 1000;
  const duration = end - start;
  if (!Object.values(RANGE_MS).includes(duration) || start % bucket !== 0 || end % bucket !== 0) {
    return null;
  }
  return { from: new Date(start).toISOString(), to: new Date(end).toISOString(), step };
}

const THRESHOLD_STATES = new Set(['OK', 'WARN', 'RISK']);
const WAITING_STATES = new Set([
  'WAITING_SOURCE',
  'WAITING_EVALUATION',
  'WAITING_EXTERNAL',
]);

export function rangeToQuery(rangeKey, now = new Date()) {
  const duration = RANGE_MS[rangeKey];
  const rawTo = now instanceof Date ? new Date(now.getTime()) : new Date(now);
  // Batch-cache keys are window based; keep the moving wall clock out of the
  // key while preserving the governed five-minute sampling contract.
  const to = new Date(Math.floor(rawTo.getTime() / (5 * 60 * 1000)) * (5 * 60 * 1000));
  if (!duration || Number.isNaN(to.getTime())) {
    throw new Error('Invalid metric monitor range');
  }
  return {
    from: new Date(to.getTime() - duration).toISOString(),
    to: to.toISOString(),
    step: '5m',
  };
}

export function normalizeCatalogPayload(payload) {
  if (Array.isArray(payload)) {
    return { catalogVersion: null, sourceSha256: null, metrics: payload };
  }
  return {
    catalogVersion: payload?.catalogVersion || null,
    sourceSha256: payload?.sourceSha256 || null,
    metrics: Array.isArray(payload?.metrics) ? payload.metrics : [],
  };
}

const D7_DISPLAY_TIERS = new Set(['TOP_KPI', 'RISK_CHILD', 'GOVERNANCE_DRAWER', 'DERIVED_HIDDEN']);
const VIEW_MODES = new Set(['production', 'full']);

export function buildDisplayPlan(entries, viewMode) {
  if (!VIEW_MODES.has(viewMode)) {
    throw new Error(`Unknown metric monitor view mode: ${viewMode}`);
  }
  const visible = [];
  const governanceDrawer = [];
  for (const entry of entries || []) {
    if (entry.dimension === 'D7') {
      const tier = entry.displayTier;
      if (!D7_DISPLAY_TIERS.has(tier)) {
        throw new Error(`D7 metric ${entry.metricId} has unknown display tier: ${tier}`);
      }
      if (tier === 'GOVERNANCE_DRAWER') {
        governanceDrawer.push(entry);
      } else if (viewMode === 'full' || tier !== 'DERIVED_HIDDEN') {
        visible.push(entry);
      }
      continue;
    }
    if (viewMode === 'full' || entry.implementationPriority !== 'LOW') {
      visible.push(entry);
    }
  }
  return { visible, governanceDrawer, viewMode };
}

export function applyMonitorHidden(plan, hiddenMetricIds) {
  const hidden = new Set(hiddenMetricIds || []);
  if (!plan) {
    return { visible: [], governanceDrawer: [], viewMode: 'production' };
  }
  return {
    ...plan,
    visible: (plan.visible || []).filter((entry) => !hidden.has(entry.metricId)),
    governanceDrawer: (plan.governanceDrawer || []).filter((entry) => !hidden.has(entry.metricId)),
  };
}

const DISCRETE_DISPLAY_UNITS = new Set(['人', '次', '个', '会话', 'Token']);

export function isDiscreteDisplayUnit(unit) {
  return DISCRETE_DISPLAY_UNITS.has(String(unit || '').trim());
}

/**
 * 展示单位规范：耗时类指标在界面上一律写作 ms（工作簿/目录口径仍保留“毫秒”）。
 *
 * 只作用于渲染文案，因此不改动判定逻辑：`isDiscreteDisplayUnit` 与
 * `displayUnit === '%'` 仍比对目录原始值。
 */
export function normalizeDisplayUnit(unit) {
  if (unit == null) return '';
  return metricUnitLabel(String(unit)).replace(/毫秒/g, 'ms');
}

// Only numeric scalars are metric samples. Blank strings, booleans and containers
// must remain missing rather than being coerced to a healthy zero.
function finiteMetricNumber(value) {
  if (typeof value !== 'number' && typeof value !== 'string') return null;
  if (typeof value === 'string' && value.trim() === '') return null;
  const numeric = Number(value);
  return Number.isFinite(numeric) ? numeric : null;
}

/** Canonical values for percent units are fractions, never display percentages. */
export function isValidMetricValue(value, entry) {
  const numeric = finiteMetricNumber(value);
  if (numeric === null) return false;
  return entry?.displayUnit !== '%' || (numeric >= 0 && numeric <= 1);
}

export function toDisplayValue(value, entry) {
  if (!isValidMetricValue(value, entry)) return null;
  const numeric = Number(value);
  return entry?.displayUnit === '%' ? numeric * 100 : numeric;
}

export function metricDirection(entry) {
  const direction = entry?.direction || '';
  if (direction.includes('越低越好') || direction.includes('↓')) return 'down';
  if (direction.includes('越高越好') || direction.includes('↑')) return 'up';
  return 'watch';
}

export function formatDeltaSemantic(deltaPct, direction) {
  if (deltaPct === null || deltaPct === undefined || Number.isNaN(deltaPct)) {
    return { text: phrase('无前值'), color: 'rgba(0,0,0,.45)', good: null };
  }
  const arrow = deltaPct >= 0 ? '↑' : '↓';
  if (direction === 'watch') {
    return { text: `${arrow} ${Math.abs(deltaPct).toFixed(1)}%`, color: 'rgba(0,0,0,.45)', good: null };
  }
  const bad = direction === 'down' ? deltaPct > 0 : deltaPct < 0;
  return {
    text: `${arrow} ${Math.abs(deltaPct).toFixed(1)}%`,
    color: bad ? '#cf1322' : '#389e0d',
    good: !bad,
  };
}

export function displayDigits(entry) {
  if (entry?.displayUnit === '%') return 2;
  if (
    isDiscreteDisplayUnit(entry?.displayUnit)
    || entry?.semanticType === 'COUNT'
    || entry?.instrument === 'COUNTER'
  ) return 0;
  if (entry?.unit === 'ms') return 1;
  return 2;
}

export function chartDigits(entry) {
  return Math.min(2, displayDigits(entry));
}

export function roundChartNumber(value, digits = 2) {
  const numeric = finiteMetricNumber(value);
  if (numeric === null) return null;
  const places = Math.min(2, Math.max(0, Number.isFinite(Number(digits)) ? Number(digits) : 2));
  const factor = 10 ** places;
  return Math.round(numeric * factor) / factor;
}

export function formatChartNumber(value, digits = 2) {
  const rounded = roundChartNumber(value, digits);
  if (rounded === null) return '—';
  const places = Math.min(2, Math.max(0, Number.isFinite(Number(digits)) ? Number(digits) : 2));
  if (Math.abs(rounded) >= 1_000_000) {
    return places === 0
      ? `${Math.round(rounded / 1_000_000)}M`
      : `${(rounded / 1_000_000).toFixed(2)}M`;
  }
  if (Math.abs(rounded) >= 10_000) {
    return rounded.toLocaleString('zh-CN', { maximumFractionDigits: places });
  }
  return rounded.toFixed(places);
}

export function pointValue(point) {
  if (!point) return null;
  for (const field of ['value', 'p95', 'p50']) {
    const value = finiteMetricNumber(point[field]);
    if (value !== null) {
      return value;
    }
  }
  // count/sum only carry a displayable value when the bucket has samples;
  // empty buckets (count=0, sum=0) must read as "no data", never as 0
  for (const field of ['count', 'sum']) {
    const value = finiteMetricNumber(point[field]);
    if (value !== null && value !== 0) {
      return value;
    }
  }
  return null;
}

function catalogDataState(entry) {
  if (WAITING_STATES.has(entry?.status)) return entry.status;
  return 'UNAVAILABLE';
}

export function classifyMetric(entry, result) {
  let dataState = result?.status || catalogDataState(entry);
  const hasFinitePoint = Array.isArray(result?.points)
    && result.points.some((point) => {
      const value = pointValue(point);
      return value !== null && isValidMetricValue(value, entry);
    });
  const hasInvalidPoint = Array.isArray(result?.points)
    && result.points.some((point) => {
      const value = pointValue(point);
      return value !== null && !isValidMetricValue(value, entry);
    });
  if (hasInvalidPoint && !hasFinitePoint) dataState = 'NO_DATA';
  if (dataState === 'FRESH' && !hasFinitePoint) dataState = 'NO_DATA';

  const backendThreshold = result?.thresholdStatus;
  const includeInHealth = dataState === 'FRESH'
    && hasFinitePoint
    && THRESHOLD_STATES.has(backendThreshold);
  return {
    dataState,
    thresholdState: includeInHealth ? backendThreshold : 'UNKNOWN',
    includeInHealth,
  };
}

export function dataBucketFor(dataState) {
  if (dataState === 'FRESH') return 'FRESH';
  if (dataState === 'NO_DATA') return 'EMPTY';
  // ★ 0919 全景审核 PANO-6：「有值但陈旧」与「压根没值」是两种数据态、两种运维动作
  //   （查产出链路 vs 查是否无活动），后端 `MetricDataStatus` 本就分开，
  //   全景页不得合并计数（I-16/§4.2 同源纪律）。
  if (dataState === 'STALE') return 'STALE';
  if (WAITING_STATES.has(dataState)) return 'WAITING';
  return 'UNAVAILABLE';
}

export function metricPresentation(classification) {
  const { dataState, thresholdState, includeInHealth } = classification;
  if (dataState === 'NO_DATA') return presentation('暂无数据', 'empty', '#bfbfbf', '#595959', '#fafafa');
  if (dataState === 'STALE') return presentation('数据陈旧', 'stale', '#d48806', '#ad6800', '#fffbe6');
  if (dataState === 'WAITING_EVALUATION') return presentation('待评测', 'waiting', '#d46b08', '#ad4e00', '#fff7e6');
  if (dataState === 'WAITING_EXTERNAL') return presentation('需外部输入', 'waiting', '#d46b08', '#ad4e00', '#fff7e6');
  if (dataState === 'WAITING_SOURCE') return presentation('待数据源', 'waiting', '#d46b08', '#ad4e00', '#fff7e6');
  if (dataState === 'NOT_IMPLEMENTED') return presentation('尚未实现', 'unavailable', '#8c8c8c', '#595959', '#fafafa');
  if (dataState === 'UNAVAILABLE') return presentation('查询不可用', 'unavailable', '#cf1322', '#cf1322', '#fff2f0');
  if (includeInHealth && thresholdState === 'OK') return presentation('正常', 'ok', '#389e0d', '#389e0d', '#f6ffed');
  if (includeInHealth && thresholdState === 'WARN') return presentation('预警', 'warn', '#d48806', '#d48806', '#fffbe6');
  if (includeInHealth && thresholdState === 'RISK') return presentation('异常', 'risk', '#cf1322', '#cf1322', '#fff2f0');
  return presentation('数据新鲜', 'fresh', '#1677ff', '#1677ff', '#e6f4ff');
}

function presentation(label, kind, bar, text, bg) {
  return { label: phrase(label), kind, bar, text, bg };
}

function percentileOf(group, field) {
  const valued = (Array.isArray(group) ? group : [])
    .filter((point) => finiteMetricNumber(point?.[field]) !== null);
  if (valued.length === 0) return null;
  if (valued.length === 1) return Number(valued[0][field]);
  const weighted = valued.every((point) => finiteMetricNumber(point.count) !== null && Number(point.count) > 0);
  if (weighted) {
    const count = valued.reduce((total, point) => total + Number(point.count), 0);
    return valued.reduce((total, point) => total + Number(point[field]) * Number(point.count), 0) / count;
  }
  return Math.max(...valued.map((point) => Number(point[field])));
}

function seriesKey(point) {
  return JSON.stringify(Object.entries(point?.tags || {}).sort(([left], [right]) => left.localeCompare(right)));
}

export function aggregationKind(entry) {
  const semanticType = String(entry?.semanticType || '').trim().toUpperCase();
  if (semanticType === 'DISTINCT_COUNT') return 'DISTINCT_COUNT';
  const aggregation = String(entry?.aggregation || '').trim().toLowerCase();
  if (/distinct|unique|去重/.test(aggregation)) return 'DISTINCT_COUNT';
  if (entry?.instrument === 'COUNTER' || semanticType === 'COUNT') return 'SUM';
  if (/(^|\W)(sum|count)(\W|$)|总量|次数/.test(aggregation)) return 'SUM';
  if (/\bmax\b|最大|峰值/.test(aggregation)) return 'MAX';
  if (/\bmin\b|最小/.test(aggregation)) return 'MIN';
  if (/\b(avg|average|mean)\b|平均|均值/.test(aggregation)) return 'AVG';
  return 'LATEST';
}

function aggregateValue(entry, group) {
  const values = group.map(pointValue).filter((value) => value !== null);
  if (values.length !== group.length || values.length === 0) return null;
  if (values.length === 1) return values[0];

  if (entry?.instrument === 'TIMER') {
    const hasWeights = group.every((point) => finiteMetricNumber(point.count) !== null && finiteMetricNumber(point.sum) !== null);
    if (hasWeights) {
      const count = group.reduce((total, point) => total + Number(point.count), 0);
      if (count > 0) return group.reduce((total, point) => total + Number(point.sum), 0) / count;
    }
  }

  const kind = aggregationKind(entry);
  if (kind === 'DISTINCT_COUNT') {
    // Multiple same-timestamp series represent dimensions, not additional
    // time buckets. Do not invent a global UV by summing them.
    return group.length === 1 ? values[0] : null;
  }
  if (kind === 'SUM') {
    return values.reduce((total, value) => total + value, 0);
  }
  if (kind === 'MAX') return Math.max(...values);
  if (kind === 'MIN') return Math.min(...values);
  if (kind === 'AVG') {
    return values.reduce((total, value) => total + value, 0) / values.length;
  }
  return values.every((value) => value === values[0]) ? values[0] : null;
}

function weightedRatio(group) {
  const weighted = group.filter((point) =>
    finiteMetricNumber(point?.value) !== null
    && finiteMetricNumber(point?.count) !== null
    && Number(point.count) > 0);
  if (weighted.length !== group.length || weighted.length === 0) return null;
  const denominator = weighted.reduce((total, point) => total + Number(point.count), 0);
  if (denominator <= 0) return null;
  return weighted.reduce(
    (total, point) => total + Number(point.value) * Number(point.count),
    0,
  ) / denominator;
}

function isSplitSystemRatio(entry, result) {
  if (entry?.semanticType !== 'RATIO') return false;
  const systems = Object.keys(result?.source_states || {});
  return systems.length > 1 && Array.isArray(result?.points) && result.points.some((point) =>
    systems.includes(point?.system_key ?? point?.systemKey ?? point?.tags?.system_key));
}

/**
 * Reduce the 5-minute points returned for a selected range into one formula
 * sample. Sum metrics are range totals; distinct counts use the latest
 * cumulative period sample; Max/Min/Avg metrics use the named range
 * aggregation; timers use a weighted mean and retain the latest percentile
 * fields; ratios use denominator-weighted values when the source provides the
 * denominator, otherwise the latest point. A non-counter with multiple tag
 * series is deliberately left unresolved so a dashboard never picks one
 * dimension and presents it as an overall value.
 */
export function reduceMetricResult(entry, result) {
  if (isSplitSystemRatio(entry, result)) {
    return { value: null, status: result.status === 'FRESH' ? 'MULTI_DIMENSION' : result.status };
  }
  const sourcePoints = (Array.isArray(result?.points) ? result.points : [])
    .filter((point) => pointValue(point) !== null)
    .sort((left, right) => new Date(left.timestamp).getTime() - new Date(right.timestamp).getTime());
  const status = result?.status || 'UNAVAILABLE';
  const rawPoints = sourcePoints.filter((point) => isValidMetricValue(pointValue(point), entry));
  if (rawPoints.length === 0) {
    return sourcePoints.length > 0
      ? { value: null, status: 'NO_DATA' }
      : (result?.status ? { value: null, status } : null);
  }

  const latest = rawPoints[rawPoints.length - 1];
  const latestTs = new Date(latest.timestamp).getTime();
  const latestSeriesCount = new Set(
    rawPoints.filter((point) => new Date(point.timestamp).getTime() === latestTs).map(seriesKey),
  ).size;
  const seriesCount = new Set(rawPoints.map(seriesKey)).size;
  const kind = aggregationKind(entry);
  const isCounter = kind === 'SUM';
  const isTimer = entry?.instrument === 'TIMER';
  const dimensionCount = isTimer ? latestSeriesCount : seriesCount;
  // TIMER 总览要全体模型的耗时；同秒多 model 不得打成 MULTI_DIMENSION 把 P95 卡掏空。
  if (dimensionCount > 1 && !isCounter && !isTimer) {
    return { value: null, status: 'MULTI_DIMENSION' };
  }

  const latestGroup = rawPoints.filter((point) => new Date(point.timestamp).getTime() === latestTs);
  let value;
  let p50 = null;
  let p95 = null;
  let p99 = null;
  if (isCounter) {
    value = rawPoints.reduce((total, point) => total + pointValue(point), 0);
  } else if (isTimer) {
    value = aggregateValue(entry, rawPoints);
    p50 = percentileOf(latestGroup, 'p50');
    p95 = percentileOf(latestGroup, 'p95');
    p99 = percentileOf(latestGroup, 'p99');
  } else if (kind === 'MAX') {
    value = Math.max(...rawPoints.map(pointValue));
  } else if (kind === 'MIN') {
    value = Math.min(...rawPoints.map(pointValue));
  } else if (kind === 'AVG') {
    value = rawPoints.reduce((total, point) => total + pointValue(point), 0) / rawPoints.length;
  } else {
    value = entry?.semanticType === 'RATIO'
      ? (weightedRatio(rawPoints) ?? pointValue(latest))
      : pointValue(latest);
    p50 = finiteMetricNumber(latest.p50);
    p95 = finiteMetricNumber(latest.p95);
    p99 = finiteMetricNumber(latest.p99);
  }
  if (!isValidMetricValue(value, entry)) {
    return { value: null, status: 'NO_DATA' };
  }
  return {
    value: Number(value),
    p50,
    p95,
    p99,
    status,
  };
}

export function toMetricView(entry, result) {
  const requiresSystemSelection = isSplitSystemRatio(entry, result);
  const viewResult = requiresSystemSelection ? { ...result, points: [] } : result;
  const sourcePoints = (Array.isArray(viewResult?.points) ? viewResult.points : [])
    .filter((point) => pointValue(point) !== null)
    .sort((left, right) => new Date(left.timestamp).getTime() - new Date(right.timestamp).getTime());
  const rawPoints = sourcePoints.filter((point) => isValidMetricValue(pointValue(point), entry));
  const seriesCount = new Set(rawPoints.map(seriesKey)).size;
  const byTimestamp = new Map();
  rawPoints.forEach((point) => {
    const timestamp = point.timestamp;
    if (!byTimestamp.has(timestamp)) byTimestamp.set(timestamp, []);
    byTimestamp.get(timestamp).push(point);
  });
  const digits = chartDigits(entry);
  const points = [...byTimestamp.entries()]
    .map(([timestamp, group]) => ({
      timestamp,
      value: roundChartNumber(toDisplayValue(aggregateValue(entry, group), entry), digits),
      tags: group.length === 1 ? group[0].tags || {} : {},
    }))
    .filter((point) => point.value !== null)
    .sort((left, right) => new Date(left.timestamp).getTime() - new Date(right.timestamp).getTime());
  const requiresDimensionSelection = rawPoints.length > 0 && points.length === 0 && seriesCount > 1;
  const rangeSample = reduceMetricResult(entry, result);
  const latestPointValue = points.length > 0 ? points[points.length - 1].value : null;
  const reducedValue = rangeSample?.status === 'MULTI_DIMENSION'
    ? null
    : rangeSample?.value;
  const current = roundChartNumber(
    toDisplayValue(reducedValue ?? latestPointValue, entry),
    digits,
  );
  // A trend needs an earlier bucket; the last point cannot be its own baseline.
  const first = points.slice(0, -1).find((point) => point.value !== 0);
  // ★ 0919 全景审核 PANO-1：旧实现拿「窗口聚合值」（COUNTER 是 24h 总量）对比「首个 5m 桶」，
  //   对求和型指标环比必然虚高数十倍。改为**桶间同口径**（末桶 vs 首个非零桶），
  //   与 dashboardSpark 的「末桶 vs 首桶」口径一致；页面上该项语义是「窗内趋势」。
  const latestBucketValue = points.length > 0 ? points[points.length - 1].value : null;
  const deltaPct = latestBucketValue !== null && first
    ? ((latestBucketValue - first.value) / Math.abs(first.value)) * 100
    : null;
  const classification = classifyMetric(
    entry,
    viewResult,
  );
  const presentation = requiresSystemSelection || requiresDimensionSelection
    ? { label: requiresSystemSelection ? phrase('请选择一个已授权系统') : phrase('{0} 个维度序列', [seriesCount]),
        kind: 'multi', bar: '#722ed1', text: '#722ed1', bg: '#f9f0ff' }
    : metricPresentation(classification);
  const valueLabelMap = {
    SUM: '窗口合计',
    MAX: '窗口峰值',
    MIN: '窗口谷值',
    AVG: '窗口均值',
    DISTINCT_COUNT: '窗口去重数',
  };
  return {
    entry,
    result,
    points,
    current,
    // ★ 0919 全景审核 PANO-2：`current` 是**窗口聚合值**（COUNTER=区间求和、AVG=区间均值…），
    //   旧版一律标「当前值」会把 24h 总量读成瞬时值。按聚合口径给标签，不许再造一个统一叫法。
    valueLabel: phrase(valueLabelMap[aggregationKind(entry)] || '当前值'),
    deltaPct,
    classification,
    presentation,
    direction: metricDirection(entry),
    digits,
    unit: normalizeDisplayUnit(entry?.displayUnit || entry?.unit || ''),
    seriesCount,
    requiresDimensionSelection,
    requiresSystemSelection,
  };
}
