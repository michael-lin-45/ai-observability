import { phrase } from '../../i18n/phrases';
import { getActiveLocale } from '../../i18n/locale';
import { metricUnitLabel } from '../../i18n/metricPresentation';

export { metricEvidenceWindow, rangeToQuery } from '../../lib/metricDisplayWindow';

const THRESHOLD_STATES = new Set(['OK', 'WARN', 'RISK']);
const WAITING_STATES = new Set([
  'WAITING_SOURCE',
  'WAITING_EVALUATION',
  'WAITING_EXTERNAL',
]);
// Each selected-period cumulative ratio point already covers the selected range up to its timestamp.
// Never double-weight 5m cumulative snapshots across buckets on legacy fallback paths.
export const CUMULATIVE_SELECTED_PERIOD_RATIOS = new Set([
  'USG-006',
  'USG-014',
  'USG-015',
  'USG-016',
  'USG-017',
  'BUS-003',
  'BUS-008',
  'BUS-012',
  'BUS-015',
  'BUS-017',
  'BUS-021',
  'QLT-023',
  'QLT-027',
  'QLT-031',
]);

/**
 * Detect server-governed Topic 87 cross-system metric responses.
 * When present, the backend has already executed the authoritative cross-system
 * aggregation contract; the frontend must NEVER re-aggregate points across systems.
 */
export function isServerGovernedMultiSystem(result) {
  return Boolean(result && result.ruleVersion && result.coverage);
}

const AGGREGATION_REASON_LABELS = Object.freeze({
  MISSING_SAMPLES: { zh: '缺样本', en: 'Missing samples' },
  NOT_APPLICABLE: { zh: '不适用', en: 'Not applicable' },
  DECISION_REQUIRED: { zh: '口径待确认 · 仅分列', en: 'Definition pending · Split only' },
  INCOMPATIBLE_DEFINITION: { zh: '口径冲突 · 仅分列', en: 'Incompatible definitions · Split only' },
  MISSING_UNIFIED_IDENTITY: { zh: '缺统一身份 · 仅分列', en: 'No unified identity · Split only' },
  MISSING_OPERAND: { zh: '缺可合并证据 · 仅分列', en: 'Missing merge evidence · Split only' },
  INCOMPATIBLE_BUCKETS: { zh: '缺可合并证据 · 仅分列', en: 'Missing merge evidence · Split only' },
  UNREGISTERED_AGGREGATION_RULE: { zh: '未登记跨系统规则 · 仅分列', en: 'Unregistered rule · Split only' },
  ZERO_DENOMINATOR: { zh: '分母为零', en: 'Zero denominator' },
  SOURCE_UNAVAILABLE: { zh: '来源不可用', en: 'Source unavailable' },
  CONTAMINATED_SYSTEM_SCOPE: { zh: '系统范围污染', en: 'Contaminated system scope' },
  WAITING_SOURCE: { zh: '等待来源', en: 'Waiting source' },
  WAITING_EXTERNAL: { zh: '需外部输入', en: 'Waiting external input' },
  UNKNOWN_CAPABILITY: { zh: '能力未登记', en: 'Unknown capability' },
});

export function formatAggregationReason(reason, locale = getActiveLocale()) {
  if (!reason) return '';
  const key = String(reason).trim().toUpperCase();
  const entry = AGGREGATION_REASON_LABELS[key];
  if (!entry) return String(reason);
  return locale === 'en-US' ? entry.en : entry.zh;
}

export function formatCoverageBadge(reduction, totalSystems, systemDisplays = {}, locale = getActiveLocale()) {
  if (!reduction || !reduction.coverage) return null;
  const isEn = locale === 'en-US';
  const coverage = String(reduction.coverage).toUpperCase();
  const contributing = Array.isArray(reduction.contributingSystems) ? reduction.contributingSystems : [];
  const missing = reduction.missingSystems && typeof reduction.missingSystems === 'object'
    ? reduction.missingSystems
    : {};
  const perSystemCount = reduction.perSystemValues && typeof reduction.perSystemValues === 'object'
    ? Object.keys(reduction.perSystemValues).length
    : 0;
  const inferredTotal = contributing.length + Object.keys(missing).length || perSystemCount;
  const total = Number.isFinite(Number(totalSystems)) && Number(totalSystems) > 0
    ? Number(totalSystems)
    : inferredTotal;
  const nameOf = (key) => systemDisplays?.[key] || key;

  if (coverage === 'PARTIAL') {
    const contributingNames = contributing.map(nameOf);
    const countPart = total > 0 ? `${contributing.length}/${total}` : `${contributing.length}`;
    const namesText = contributingNames.join(isEn ? ', ' : '、');
    const label = isEn
      ? `Partial · ${countPart}${namesText ? ` · ${namesText}` : ''}`
      : `部分样本 · ${countPart}${namesText ? ` · ${namesText}` : ''}`;
    const missingDetails = Object.entries(missing).map(([systemKey, reason]) => ({
      systemKey,
      displayName: nameOf(systemKey),
      reason,
      reasonLabel: formatAggregationReason(reason, locale),
    }));
    const detail = missingDetails
      .map((item) => (isEn
        ? `${item.displayName}: ${item.reasonLabel}`
        : `${item.displayName}（${item.reasonLabel}）`))
      .join(isEn ? '; ' : '；');
    return {
      coverage: 'PARTIAL',
      tone: 'warning',
      label,
      detail,
      contributingNames,
      missingDetails,
    };
  }

  if (coverage === 'SPLIT_ONLY') {
    const reasonLabel = formatAggregationReason(reduction.reason, locale)
      || (isEn ? 'Split only' : '仅分列');
    return {
      coverage: 'SPLIT_ONLY',
      tone: 'info',
      label: reasonLabel,
      reason: reduction.reason || null,
    };
  }

  if (coverage === 'UNAVAILABLE') {
    return {
      coverage: 'UNAVAILABLE',
      tone: 'error',
      label: isEn ? 'Source unavailable' : '来源不可用',
      reason: reduction.reason || 'SOURCE_UNAVAILABLE',
    };
  }

  if (coverage === 'WAITING') {
    return {
      coverage: 'WAITING',
      tone: 'warning',
      label: isEn ? 'Waiting source' : '等待来源',
      reason: reduction.reason || 'WAITING_SOURCE',
    };
  }

  if (coverage === 'NO_DATA') {
    return {
      coverage: 'NO_DATA',
      tone: 'neutral',
      label: isEn ? 'No data' : '暂无数据',
      reason: reduction.reason || null,
    };
  }

  if (coverage === 'FULL') {
    const count = contributing.length || perSystemCount;
    return {
      coverage: 'FULL',
      tone: 'success',
      label: count > 1
        ? (isEn ? `Full · ${count}/${total || count}` : `完整覆盖 · ${count}/${total || count}`)
        : null,
    };
  }

  return null;
}

// BusinessEventFunnelQuery emits running totals from query.from(), not disjoint buckets.
const PERIOD_RATIOS = new Set([
  'USG-006', 'USG-014', 'USG-015', 'USG-016', 'USG-017',
  'BUS-003', 'BUS-023', 'BUS-008', 'BUS-017', 'QLT-027',
]);

// Distinct flows and turns are scoped to the producing system. They are
// cumulative counts, never rates or independent five-minute increments.
const PERIOD_COUNTS = new Set(['BUS-002', 'BUS-022', 'BUS-018']);
function isPeriodRatio(entry, result) {
  return result?.source === 'business-event' && PERIOD_RATIOS.has(entry?.metricId);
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
  const scaled = numeric * factor;
  return Number.isFinite(scaled) ? Math.round(scaled) / factor : numeric;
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
  if (isServerGovernedMultiSystem(result)) {
    const dataState = result.status || catalogDataState(entry);
    const coverage = String(result.coverage).toUpperCase();
    const hasFullValue = coverage === 'FULL'
      && isValidMetricValue(result.aggregatedValue, entry)
      && !WAITING_STATES.has(dataState)
      && dataState !== 'UNAVAILABLE'
      && dataState !== 'NO_DATA'
      && dataState !== 'NOT_IMPLEMENTED';
    const backendThreshold = result?.thresholdStatus;
    const includeInHealth = dataState === 'FRESH'
      && hasFullValue
      && THRESHOLD_STATES.has(backendThreshold);
    return {
      dataState,
      thresholdState: includeInHealth ? backendThreshold : 'UNKNOWN',
      includeInHealth,
    };
  }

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

export function hasConfiguredThreshold(entry) {
  if (!entry) return false;
  const op = String(entry.thresholdOperator || '').trim().toUpperCase();
  const targetStatus = String(entry.targetStatus || '').trim().toUpperCase();
  if (targetStatus && targetStatus !== 'ACTIVE') return false;
  return Boolean(
    op
    && op !== 'NONE'
    && entry.warningThreshold != null && entry.warningThreshold !== ''
    && entry.riskThreshold != null && entry.riskThreshold !== '',
  );
}

export function thresholdStateLabel(classification, entry) {
  const state = classification?.thresholdState;
  if (state === 'OK') return phrase('正常');
  if (state === 'WARN') return phrase('预警');
  if (state === 'RISK') return phrase('异常');
  return hasConfiguredThreshold(entry) ? phrase('未评估') : phrase('未设阈值');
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

/** system_key is the authorized-system scope, not a business dimension. */
function businessSeriesKey(point) {
  const tags = Object.entries(point?.tags || {}).filter(([key]) => key !== 'system_key');
  return JSON.stringify(tags.sort(([left], [right]) => left.localeCompare(right)));
}

function systemsIn(points) {
  return new Set(points.map(pointSystem).filter(Boolean));
}

function hasUnmergeableStaggeredTimerSeries(points, seriesCount) {
  if (seriesCount < 2) return false;
  const hasComparableMeans = points.every((point) => {
    const sum = finiteMetricNumber(point.sum);
    return finiteMetricNumber(point.value) !== null
      && finiteMetricNumber(point.count) > 0 && sum !== null && sum >= 0;
  });
  if (hasComparableMeans) return false;

  const seriesByTime = new Map();
  for (const point of points) {
    const time = new Date(point.timestamp).getTime();
    if (!seriesByTime.has(time)) seriesByTime.set(time, new Set());
    seriesByTime.get(time).add(businessSeriesKey(point));
  }
  // Percentile-only observations from changing model groups cannot supply one timer trend.
  return seriesByTime.size > 1 && [...seriesByTime.values()].some((series) => series.size < seriesCount);
}

function isRatioMetric(entry) {
  if (String(entry?.semanticType || '').trim().toUpperCase() === 'RATIO') return true;
  return String(entry?.aggregation || '').trim().toLowerCase() === 'ratio';
}

export function aggregationKind(entry) {
  const semanticType = String(entry?.semanticType || '').trim().toUpperCase();
  // "Distinct Exposure Ratio" is still a ratio. The word Distinct must not
  // turn it into a headcount and add the percentages across systems.
  if (semanticType === 'RATIO') return 'RATIO';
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
  if (values.length === 1 && !isRatioMetric(entry)) return values[0];
  if (isRatioMetric(entry)) {
    const weighted = weightedRatio(group);
    if (weighted !== null) return weighted;
    return values.length === 1 ? values[0] : null;
  }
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
    if (group.length === 1) return values[0];
    const systems = group.map(pointSystem);
    // The same business series reported once per authorized system adds up.
    // Two real dimensions in one system stay unresolved.
    if (new Set(systems).size === group.length && systems.every(Boolean)) {
      return values.reduce((total, value) => total + value, 0);
    }
    return null;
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

function pointSystem(point) {
  return point?.system_key ?? point?.systemKey ?? point?.tags?.system_key;
}

/**
 * 「无数据」按查询范围判定（2026-12-13 裁决）：
 *  - 全部系统：任一系统在该周期内有有效数值，就按有数据处理；
 *  - 单个系统：该周期内没有有效数值（来源判 NO_DATA），就按无数据处理，残留的点不算样本。
 * 范围优先取查询显式携带的 `querySystemKey`（null = 全部系统）；没有时退回按系统的来源状态
 * （多于一个系统即全部系统）。
 */
export function isAllSystemsResult(result) {
  if (result?.querySystemKey !== undefined) return result.querySystemKey === null;
  return Object.keys(result?.source_states || {}).length > 1;
}

/** Stamp the queried system scope (null = 全部系统) onto every batch result. */
export function withQuerySystemKey(results, systemKey) {
  return Object.fromEntries(Object.entries(results || {}).map(([metricId, result]) => [
    metricId,
    { ...result, querySystemKey: systemKey || null },
  ]));
}

function sumLatestPerSystem(points) {
  const bySystem = new Map();
  points.forEach((point) => {
    const system = pointSystem(point) || '';
    const ts = new Date(point.timestamp).getTime();
    const previous = bySystem.get(system);
    if (!previous || ts >= previous.ts) bySystem.set(system, { ts, value: pointValue(point) });
  });
  return [...bySystem.values()].reduce((total, item) => total + item.value, 0);
}

function isSplitSystemRatio() {
  // Same-timestamp points from authorized systems are merged by the metric's
  // aggregation. An empty sibling must not replace that headline with
  // "select one system".
  return false;
}

/**
 * Reduce the 5-minute points returned for a selected range into one formula
 * sample. Sum metrics are range totals; distinct counts use the latest
 * cumulative period sample; Max/Min/Avg metrics use the named range
 * aggregation; timers use a weighted mean and retain the latest percentile
 * fields; bucket ratios use denominator-weighted values when the source provides
 * the denominator. Cumulative feedback ratios use the final point. A non-counter with multiple tag
 * series is deliberately left unresolved so a dashboard never picks one
 * dimension and presents it as an overall value.
 */
export function reduceMetricResult(entry, result) {
  if (isServerGovernedMultiSystem(result)) {
    const coverage = String(result.coverage).toUpperCase();
    const status = result.status || 'UNAVAILABLE';
    const isBlockedStatus = WAITING_STATES.has(status)
      || status === 'UNAVAILABLE'
      || status === 'NO_DATA'
      || status === 'NOT_IMPLEMENTED';
    const value = !isBlockedStatus
      && coverage === 'FULL'
      && isValidMetricValue(result.aggregatedValue, entry)
      ? Number(result.aggregatedValue)
      : null;
    const partialValue = !isBlockedStatus
      && coverage === 'PARTIAL'
      && isValidMetricValue(result.partialValue, entry)
      ? Number(result.partialValue)
      : null;
    const contributingSystems = Array.isArray(result.contributingSystems)
      ? [...result.contributingSystems]
      : [];
    const missingSystems = result.missingSystems && typeof result.missingSystems === 'object'
      ? { ...result.missingSystems }
      : {};
    const perSystemValues = result.perSystemValues && typeof result.perSystemValues === 'object'
      ? { ...result.perSystemValues }
      : {};
    const singleSysStats = coverage === 'FULL' && contributingSystems.length === 1
      ? perSystemValues[contributingSystems[0]]
      : null;
    const p50 = coverage === 'FULL' && !isBlockedStatus
      ? (finiteMetricNumber(result.p50) ?? finiteMetricNumber(singleSysStats?.p50))
      : null;
    const p95 = coverage === 'FULL' && !isBlockedStatus
      ? (finiteMetricNumber(result.p95) ?? finiteMetricNumber(singleSysStats?.p95))
      : null;
    const p99 = coverage === 'FULL' && !isBlockedStatus
      ? (finiteMetricNumber(result.p99) ?? finiteMetricNumber(singleSysStats?.p99))
      : null;
    return {
      value,
      partialValue,
      p50,
      p95,
      p99,
      status,
      coverage,
      contributingSystems,
      missingSystems,
      perSystemValues,
      reason: result.reason || null,
      ruleVersion: result.ruleVersion,
      aggregationMethod: result.aggregationMethod || null,
      perSystemSumHint: result.perSystemSumHint ?? null,
      serverGoverned: true,
    };
  }

  if (result?.source?.startsWith('fixed-batch/')) {
    const s = result.rangeSummary;
    const valid = s?.source === result.source && result.status === 'FRESH'
      && s.satisfiesCatalogAggregation && Number.isFinite(s.value);
    return { value: valid ? s.value : null, status: valid ? s.dataStatus : result.status };
  }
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
  // A single system the source reports as NO_DATA has no valid value in this
  // period; retained points must not be promoted into a sample.
  if (status === 'NO_DATA' && !isAllSystemsResult(result)) {
    return { value: null, status: 'NO_DATA' };
  }

  const latest = rawPoints[rawPoints.length - 1];
  const latestTs = new Date(latest.timestamp).getTime();
  const seriesCount = new Set(rawPoints.map(businessSeriesKey)).size;
  const kind = aggregationKind(entry);
  if (kind === 'DISTINCT_COUNT' && seriesCount > 1) {
    return { value: null, status: 'MULTI_DIMENSION' };
  }
  const isCounter = kind === 'SUM';
  const isTimer = entry?.instrument === 'TIMER';
  const weightedAcrossSystems = isRatioMetric(entry) && weightedRatio(rawPoints) !== null;
  const needsDimension = isTimer
    ? hasUnmergeableStaggeredTimerSeries(rawPoints, seriesCount)
    : seriesCount > 1 && !weightedAcrossSystems;
  if (!isCounter && needsDimension) {
    return { value: null, status: 'MULTI_DIMENSION' };
  }

  const latestGroup = rawPoints.filter((point) => new Date(point.timestamp).getTime() === latestTs);
  let value;
  let p50 = null;
  let p95 = null;
  let p99 = null;
  if (result?.source === 'business-event' && PERIOD_COUNTS.has(entry.metricId)) {
    if (seriesCount > 1) return { value: null, status: 'MULTI_DIMENSION' };
    value = sumLatestPerSystem(rawPoints);
  } else if (isPeriodRatio(entry, result)) {
    // Sorted by timestamp. Each authorized system contributes its final observation once.
    const finalBySystem = new Map(rawPoints.map(point => [pointSystem(point) || '', point]));
    value = finalBySystem.size === 1 ? pointValue(latest) : weightedRatio([...finalBySystem.values()]);
  } else if (isCounter) {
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
    const weighted = weightedRatio(rawPoints);
    value = systemsIn(rawPoints).size > 1 && weighted !== null
      ? weighted
      : rawPoints.reduce((total, point) => total + pointValue(point), 0) / rawPoints.length;
  } else if (kind === 'DISTINCT_COUNT') {
    value = sumLatestPerSystem(rawPoints);
  } else {
    // 不相交桶比率（每桶自带分母，count 即分母）取「区间加权」（2026-12-03 定，2026-12-14 重申）：
    // 窗口内 Σ(值×分母)/Σ分母，单系统与多系统同一公式，不随系统数改成末桶。
    // 来源没给分母时才退回末点。累计型周期比率每个点已代表「截至该时刻」，仍取末点。
    const bucketRatio = isRatioMetric(entry) && !CUMULATIVE_SELECTED_PERIOD_RATIOS.has(entry.metricId);
    value = bucketRatio
      ? (weightedRatio(rawPoints) ?? pointValue(latest))
      : (isRatioMetric(entry) ? (weightedRatio(latestGroup) ?? pointValue(latest)) : pointValue(latest));
    p50 = finiteMetricNumber(latest.p50);
    p95 = finiteMetricNumber(latest.p95);
    p99 = finiteMetricNumber(latest.p99);
  }
  if (!isValidMetricValue(value, entry)) {
    return { value: null, status: 'NO_DATA' };
  }
  // All systems: an authorized system with no activity must not hide systems that did report.
  const resolvedStatus = status === 'NO_DATA' ? 'FRESH' : status;
  return {
    value: Number(value),
    p50,
    p95,
    p99,
    status: resolvedStatus,
  };
}

export function toMetricView(entry, result) {
  const requiresSystemSelection = isSplitSystemRatio(entry, result);
  const viewResult = requiresSystemSelection ? { ...result, points: [] } : result;
  const sourcePoints = (Array.isArray(viewResult?.points) ? viewResult.points : [])
    .filter((point) => pointValue(point) !== null)
    .sort((left, right) => new Date(left.timestamp).getTime() - new Date(right.timestamp).getTime());
  const rawPoints = sourcePoints.filter((point) => isValidMetricValue(pointValue(point), entry));
  const seriesCount = new Set(rawPoints.map(businessSeriesKey)).size;
  const byTimestamp = new Map();
  rawPoints.forEach((point) => {
    const timestamp = point.timestamp;
    if (!byTimestamp.has(timestamp)) byTimestamp.set(timestamp, []);
    byTimestamp.get(timestamp).push(point);
  });
  const digits = chartDigits(entry);
  const bucketPoints = [...byTimestamp.entries()]
    .map(([timestamp, group]) => ({
      timestamp,
      value: roundChartNumber(toDisplayValue(aggregateValue(entry, group), entry), digits),
      tags: group.length === 1 ? group[0].tags || {} : {},
    }))
    .filter((point) => point.value !== null)
    .sort((left, right) => new Date(left.timestamp).getTime() - new Date(right.timestamp).getTime());
  const rangeSample = reduceMetricResult(entry, result);
  const serverGoverned = Boolean(rangeSample?.serverGoverned);
  const governedNonFull = serverGoverned && rangeSample.coverage !== 'FULL';
  const noDataByScope = !serverGoverned && viewResult?.status === 'NO_DATA' && !isAllSystemsResult(viewResult);
  const classifiedResult = !serverGoverned && rangeSample?.status === 'FRESH' && viewResult?.status === 'NO_DATA'
    ? { ...viewResult, status: 'FRESH' }
    : viewResult;
  const requiresDimensionSelection = !serverGoverned && !requiresSystemSelection && (
    rangeSample?.status === 'MULTI_DIMENSION' || (bucketPoints.length === 0 && seriesCount > 1)
  );
  // A single system with no valid value or a non-FULL server-governed result has no merged trend curve.
  const points = requiresDimensionSelection || noDataByScope || governedNonFull ? [] : bucketPoints;
  const latestBucketValue = points.at(-1)?.value ?? null;
  const fixedBatch = result?.source?.startsWith('fixed-batch/');
  const rangeValue = roundChartNumber(toDisplayValue(rangeSample?.value, entry), digits);
  const current = serverGoverned || fixedBatch ? rangeValue : (rangeValue ?? latestBucketValue);
  // A trend needs an earlier bucket; the last point cannot be its own baseline.
  const first = points.slice(0, -1).find((point) => point.value !== 0);
  // ★ 0919 全景审核 PANO-1：旧实现拿「窗口聚合值」（COUNTER 是 24h 总量）对比「首个 5m 桶」，
  //   对求和型指标环比必然虚高数十倍。改为**桶间同口径**（末桶 vs 首个非零桶），
  //   与 dashboardSpark 的「末桶 vs 首桶」口径一致；页面上该项语义是「窗内趋势」。
  const deltaPct = latestBucketValue !== null && first
    ? finiteMetricNumber(((latestBucketValue - first.value) / Math.abs(first.value)) * 100)
    : null;
  const observed = classifyMetric(entry, classifiedResult);
  const classification = requiresDimensionSelection
    ? { ...observed, thresholdState: 'UNKNOWN', includeInHealth: false }
    : observed;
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
  const kind = aggregationKind(entry);
  // 桶比率的标签跟着实际用的口径走：按分母做了区间加权才是「窗口加权比率」；
  // 来源没给分母（退回末点）或累计型比率仍是「当前值」。
  const ratioLabel = weightedRatio(rawPoints) === null ? '当前值' : '窗口加权比率';
  const valueLabel = isPeriodRatio(entry, result) || (entry?.semanticType === 'RATIO' && kind === 'DISTINCT_COUNT')
    ? '当前值'
    : kind === 'RATIO'
      ? (CUMULATIVE_SELECTED_PERIOD_RATIOS.has(entry?.metricId) ? '当前值' : ratioLabel)
      : valueLabelMap[kind] || '当前值';
  return {
    entry,
    result,
    reduction: rangeSample,
    points,
    current,
    // ★ 0919 全景审核 PANO-2：`current` 是**窗口聚合值**（COUNTER=区间求和、AVG=区间均值…），
    //   旧版一律标「当前值」会把 24h 总量读成瞬时值。按聚合口径给标签，不许再造一个统一叫法。
    valueLabel: phrase(valueLabel),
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
