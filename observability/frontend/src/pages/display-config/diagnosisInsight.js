import { collectMetricIds } from './displayFormula';
import { phrase } from '../../i18n/phrases';
import { getActiveLocale } from '../../i18n/locale';
import { dashboardZoneName, dashboardCardText } from '../../i18n/metricPresentation';
import { DASHBOARD_ALIAS_METRICS, evaluateCard, isDashboardZoneVisible } from './evaluateDashboard';
import { catalogDisplayName, dashboardAliasName } from './dashboardPresentation';
import { displayDigits, normalizeDisplayUnit, toDisplayValue } from '../metric-monitor/metricMonitorModel';

const WAITING = new Set(['WAITING_SOURCE', 'WAITING_EVALUATION', 'WAITING_EXTERNAL']);
const EXCLUDED_COVERAGES = new Set(['PARTIAL', 'SPLIT_ONLY', 'UNAVAILABLE', 'WAITING', 'NO_DATA']);

const REASON_ORDER = [
  'TEMPLATE_INCOMPATIBLE',
  'PARTIAL_COVERAGE',
  'SPLIT_ONLY_COVERAGE',
  'STALE_REFERENCE_ONLY',
  'NO_VALUE',
  'NO_TARGET',
  'WAITING_DATA',
  'NO_SAMPLE',
  'DIRECTION_UNKNOWN',
  'INCONSISTENT',
  'OBSERVE_ONLY',
  'BAND',
];

const REASON_LABEL = {
  TEMPLATE_INCOMPATIBLE: '模板能力部分或不适用，已禁用全量判定',
  PARTIAL_COVERAGE: '部分样本覆盖，不参与全量判定',
  SPLIT_ONLY_COVERAGE: '仅分列展示，不参与全量判定',
  STALE_REFERENCE_ONLY: '仅历史参考，不参与当前判定',
  NO_VALUE: '待补阈值',
  NO_TARGET: '目标基线待定',
  WAITING_DATA: '数据源待接入',
  NO_SAMPLE: '窗口内无采样',
  DIRECTION_UNKNOWN: '指标方向未定义',
  INCONSISTENT: '阈值档位倒挂',
  OBSERVE_ONLY: '观察项，不做阈值判定',
  BAND: '需双边区间阈值，暂不支持判定',
};

const INCOMPATIBLE_CARD_STATUSES = new Set([
  'PARTIAL_COMPATIBLE',
  'INCOMPATIBLE',
  'NOT_APPLICABLE',
  'UNKNOWN_CAPABILITY',
]);

export function buildDiagnosisInsight({
  config,
  samples,
  catalogEntries = [],
  windowLabel = '近 6h',
  cardApplicabilityMap = {},
} = {}) {
  const catalog = catalogMap(catalogEntries);
  const scanned = collectCockpitScanItems(config, samples, catalog, cardApplicabilityMap);
  const reasons = countReasons(scanned);
  const judged = scanned.filter((item) => item.judgeable);
  if (judged.length === 0) {
    return {
      state: 'unjudgable',
      severity: 'UNKNOWN',
      windowLabel: phrase(windowLabel),
      headline: phrase('诊断摘要暂不可判定'),
      detail: unjudgableDetail(reasons),
      reasons,
      rows: [],
      overflow: 0,
    };
  }
  const known = judged.filter((item) => item.status === 'OK' || item.status === 'WARN' || item.status === 'RISK');
  if (known.length === 0) {
    return {
      state: 'unjudgable',
      severity: 'UNKNOWN',
      windowLabel: phrase(windowLabel),
      headline: phrase('诊断摘要暂不可判定'),
      detail: unjudgableDetail(reasons),
      reasons,
      rows: [],
      overflow: 0,
    };
  }
  const breaches = known
    .filter((item) => item.status === 'WARN' || item.status === 'RISK')
    .sort((left, right) => {
      if (left.status !== right.status) return left.status === 'RISK' ? -1 : 1;
      return (right.deviationPct || 0) - (left.deviationPct || 0);
    });
  if (breaches.length === 0) {
    const partialHeadline = getActiveLocale() === 'en-US'
      ? `No threshold breaches found (only ${known.length} assessed: ${uniqueZoneNames(known).join(', ')})`
      : `未发现超阈值指标（仅 ${known.length} 项可判定：${uniqueZoneNames(known).join('、')}）`;
    return {
      state: 'ok',
      severity: 'OK',
      windowLabel: phrase(windowLabel),
      headline: known.length === scanned.length ? okHeadline(known) : partialHeadline,
      detail: unjudgableDetail(reasons),
      reasons,
      rows: [],
      overflow: 0,
    };
  }
  const rows = breaches.slice(0, 5);
  const overflow = Math.max(0, breaches.length - rows.length);
  const worst = rows[0];
  return {
    state: 'breach',
    severity: worst.status === 'RISK' ? 'RISK' : 'WARN',
    windowLabel: phrase(windowLabel),
    headline: phrase('{0} 项超阈值，最紧急在 {1}', [breaches.length, worst.zoneName]),
    detail: unjudgableDetail(reasons),
    reasons,
    rows,
    overflow,
  };
}

export function collectCockpitScanItems(config, samples, catalog, cardApplicabilityMap = {}) {
  const items = [];
  (config?.dashboard?.zones || []).forEach((zone) => {
    if (!isDashboardZoneVisible(zone) || zone.kind === 'diagnosis') return;
    (zone.cards || []).forEach((card) => {
      const applicability = cardApplicabilityMap?.[card.id] || null;
      const appStatus = String(applicability?.status || '').toUpperCase();
      const cardDisabled = applicability?.totalEnabled === false || INCOMPATIBLE_CARD_STATUSES.has(appStatus);
      const evaluated = cardDisabled ? null : evaluateCard(card, samples, 0);
      pushScanItem(items, {
        zone,
        card,
        expr: card.primary?.expr,
        label: card.primary?.alias ? dashboardAliasName(card, card.primary, catalog) : diagnosisItemLabel(card, card.title, card.primary?.expr, catalog),
        value: evaluated?.value,
        statusHint: evaluated?.status,
        coverage: evaluated?.coverage,
        cardDisabled,
        samples,
        catalog,
      });
      (card.secondary || []).forEach((spec, index) => {
        pushScanItem(items, {
          zone,
          card,
          expr: spec.expr,
          label: spec.alias ? dashboardAliasName(card, spec, catalog) : diagnosisItemLabel(card, spec.label, spec.expr, catalog),
          value: evaluated?.secondary?.[index]?.value,
          statusHint: evaluated?.secondary?.[index]?.status,
          coverage: evaluated?.secondary?.[index]?.coverage,
          cardDisabled,
          samples,
          catalog,
        });
      });
    });
  });
  return items;
}

function pushScanItem(items, { zone, card, expr, label, value, statusHint, coverage, cardDisabled = false, samples, catalog }) {
  const metricId = resolveCatalogIds(expr)[0];
  if (!metricId) return;
  if (cardDisabled) {
    items.push({
      metricId,
      expr,
      label,
      zoneId: zone.id,
      zoneName: dashboardZoneName(zone),
      cardId: card.id,
      judgeable: false,
      status: 'UNKNOWN',
      unjudgedReason: 'TEMPLATE_INCOMPATIBLE',
    });
    return;
  }
  const entry = catalog.get(metricId);
  const sampleCoverage = coverage || samples?.[metricId]?.coverage || null;
  const normalizedCoverage = sampleCoverage ? String(sampleCoverage).toUpperCase() : null;
  if (normalizedCoverage && EXCLUDED_COVERAGES.has(normalizedCoverage)) {
    const unjudgedReason = normalizedCoverage === 'PARTIAL'
      ? 'PARTIAL_COVERAGE'
      : normalizedCoverage === 'SPLIT_ONLY'
        ? 'SPLIT_ONLY_COVERAGE'
        : normalizedCoverage === 'WAITING'
          ? 'WAITING_DATA'
          : 'NO_SAMPLE';
    items.push({
      metricId,
      expr,
      label,
      zoneId: zone.id,
      zoneName: dashboardZoneName(zone),
      cardId: card.id,
      coverage: normalizedCoverage,
      judgeable: false,
      status: 'UNKNOWN',
      unjudgedReason,
    });
    return;
  }
  const target = thresholdTarget(entry);
  const waiting = WAITING.has(statusHint) || WAITING.has(entry?.status);
  if (!target.active) {
    items.push({
      metricId,
      expr,
      label,
      zoneId: zone.id,
      zoneName: dashboardZoneName(zone),
      cardId: card.id,
      judgeable: false,
      status: 'UNKNOWN',
      unjudgedReason: target.reason || 'UNKNOWN_REASON',
    });
    return;
  }
  const stale = statusHint === 'STALE';
  const unavailable = statusHint === 'UNAVAILABLE' || statusHint === 'NO_DATA' || statusHint === 'EMPTY';
  if (waiting || stale || unavailable || value == null || !Number.isFinite(Number(value))) {
    items.push({
      metricId,
      expr,
      label,
      zoneId: zone.id,
      zoneName: dashboardZoneName(zone),
      cardId: card.id,
      judgeable: true,
      status: 'UNKNOWN',
      unjudgedReason: waiting ? 'WAITING_DATA' : stale ? 'STALE_REFERENCE_ONLY' : 'NO_SAMPLE',
    });
    return;
  }
  const numeric = Number(value);
  const status = evaluateStatus(target, numeric);
  const breached = status === 'WARN' ? target.warning : status === 'RISK' ? target.risk : null;
  const deviationPct = breached == null || breached === 0
    ? 0
    : target.direction === 'HIGH_BAD'
      ? ((numeric - breached) / Math.abs(breached)) * 100
      : ((breached - numeric) / Math.abs(breached)) * 100;
  items.push({
    metricId,
    expr,
    label,
    zoneId: zone.id,
    zoneName: dashboardZoneName(zone),
    cardId: card.id,
    judgeable: true,
    status,
    value: numeric,
    threshold: breached,
    warning: target.warning,
    risk: target.risk,
    deviationPct,
    valueText: formatScanValue(numeric, expr, catalog),
    thresholdText: formatScanValue(status === 'OK' ? target.warning : breached, expr, catalog),
    comparator: target.direction === 'HIGH_BAD' ? '>' : '<',
  });
}

function diagnosisItemLabel(card, ownLabel, expr, catalog) {
  const percentile = percentileFromExpr(expr);
  if (!percentile) {
    return dashboardCardText(card, ownLabel === card?.title ? 'title' : 'label', usableScanLabel(ownLabel, expr, catalog), expr);
  }
  const primaryName = stripPercentileSuffix(dashboardCardText(card, 'title', usableScanLabel(card?.title, card?.primary?.expr, catalog)));
  return primaryName ? `${primaryName}（${percentile}）` : percentile;
}

function percentileFromExpr(expr) {
  const match = String(expr || '').trim().match(/^(P50|P95|P99)\(([A-Z]{2,8}-\d{3})\)$/i);
  return match ? match[1].toUpperCase() : null;
}

function stripPercentileSuffix(name) {
  return String(name || '').replace(/[（(]P(?:50|95|99)[）)]$/i, '').trim();
}

function usableScanLabel(label, expr, catalog) {
  const text = String(label || '').trim();
  if (text && text !== String(expr || '').trim() && !/^[A-Z]{2,8}-\d{3}$/.test(text)) {
    return text;
  }
  return catalogDisplayName(expr, catalog) || text;
}

function thresholdTarget(entry) {
  if (!entry) return { active: false, reason: 'NO_TARGET' };
  const direction = parseDirection(entry.direction, entry.thresholdOperator);
  if (direction === 'OBSERVE_ONLY') return { active: false, reason: 'OBSERVE_ONLY' };
  if (direction === 'BAND') return { active: false, reason: 'BAND' };
  if (String(entry.targetStatus || '').toUpperCase() !== 'ACTIVE') {
    return { active: false, reason: 'NO_TARGET' };
  }
  const warning = parseThresholdNumber(entry.warningThreshold);
  const risk = parseThresholdNumber(entry.riskThreshold);
  if (warning == null || risk == null) return { active: false, reason: 'NO_VALUE' };
  if (direction === 'UNKNOWN') return { active: false, reason: 'DIRECTION_UNKNOWN' };
  if (direction === 'HIGH_BAD' && risk < warning) return { active: false, reason: 'INCONSISTENT' };
  if (direction === 'LOW_BAD' && risk > warning) return { active: false, reason: 'INCONSISTENT' };
  return { active: true, warning, risk, direction, inclusive: true };
}

export function parseThresholdNumber(raw) {
  if (raw == null || String(raw).trim() === '') return null;
  let value = String(raw).trim().replace(/,/g, '');
  const percent = value.endsWith('%');
  if (percent) value = value.slice(0, -1).trim();
  const parsed = Number(value);
  if (!Number.isFinite(parsed)) return null;
  return percent ? parsed / 100 : parsed;
}

function parseDirection(rawDirection, operator) {
  const value = String(rawDirection || '').trim().toUpperCase();
  if (value.includes('HIGH_BAD') || value.includes('越低越好') || value.startsWith('↓')) return 'HIGH_BAD';
  if (value.includes('LOW_BAD') || value.includes('越高越好') || value.startsWith('↑')) return 'LOW_BAD';
  if (value.includes('仅观察')) return 'OBSERVE_ONLY';
  if (value.includes('目标区间')) return 'BAND';
  const op = String(operator || '').toUpperCase();
  if (op === 'GTE' || op === 'GT') return 'LOW_BAD';
  if (op === 'LTE' || op === 'LT') return 'HIGH_BAD';
  return 'UNKNOWN';
}

function evaluateStatus(target, value) {
  if (target.direction === 'HIGH_BAD') {
    if (value >= target.risk) return 'RISK';
    if (value >= target.warning) return 'WARN';
    return 'OK';
  }
  if (value <= target.risk) return 'RISK';
  if (value <= target.warning) return 'WARN';
  return 'OK';
}

function formatScanValue(raw, expr, catalog) {
  if (raw == null || !Number.isFinite(Number(raw))) return '—';
  const entry = catalog.get(resolveCatalogIds(expr)[0]);
  const scaled = toDisplayValue(Number(raw), entry);
  if (scaled == null) return '—';
  const digits = displayDigits(entry);
  const rounded = Number(Number(scaled).toFixed(digits));
  const unit = normalizeDisplayUnit(entry?.displayUnit) || '';
  return `${rounded}${getActiveLocale() === 'en-US' && /[a-z]/i.test(unit) ? ' ' : ''}${unit}`;
}

function countReasons(scanned) {
  const reasons = {};
  (scanned || []).forEach((item) => {
    if (item.status !== 'UNKNOWN') return;
    const key = item.unjudgedReason || 'UNKNOWN_REASON';
    reasons[key] = (reasons[key] || 0) + 1;
  });
  return reasons;
}

function unjudgableDetail(reasons) {
  const nonPendingReasons = new Set(['OBSERVE_ONLY', 'BAND', 'PARTIAL_COVERAGE', 'SPLIT_ONLY_COVERAGE', 'TEMPLATE_INCOMPATIBLE']);
  if (getActiveLocale() === 'en-US') {
    const labels = {
      TEMPLATE_INCOMPATIBLE: 'Template capability incompatible/partial (excluded from full-scope assessment)',
      PARTIAL_COVERAGE: 'Partial system coverage (excluded from full-scope assessment)',
      SPLIT_ONLY_COVERAGE: 'Split-only metric (excluded from full-scope assessment)',
      STALE_REFERENCE_ONLY: 'Historical reference only (excluded from current assessment)',
      NO_VALUE: 'Missing thresholds', NO_TARGET: 'Pending target baselines', WAITING_DATA: 'Data sources not connected',
      NO_SAMPLE: 'No samples in this window', DIRECTION_UNKNOWN: 'Undefined metric direction',
      INCONSISTENT: 'Inconsistent threshold bands', OBSERVE_ONLY: 'Observation only (no threshold assessment)',
      BAND: 'Two-sided threshold assessment not supported yet',
    };
    const keys = Object.keys(reasons || {}).filter((key) => reasons[key] > 0)
      .sort((a, b) => REASON_ORDER.indexOf(a) - REASON_ORDER.indexOf(b));
    if (!keys.length) return '';
    const total = Object.values(reasons).reduce((sum, count) => sum + count, 0);
    const pending = REASON_ORDER.filter((key) => !nonPendingReasons.has(key))
      .reduce((sum, key) => sum + (reasons[key] || 0), 0);
    const text = `Items not assessed: ${total}. ${keys.map((key) => `${labels[key] || key}: ${reasons[key]}`).join('; ')}.`;
    return pending ? `${text} Missing inputs can enable automatic assessment of ${pending} items.` : text;
  }
  const entries = Object.keys(reasons || {})
    .filter((key) => (reasons[key] || 0) > 0)
    .sort((left, right) => {
      const li = REASON_ORDER.indexOf(left);
      const ri = REASON_ORDER.indexOf(right);
      return (li < 0 ? REASON_ORDER.length : li) - (ri < 0 ? REASON_ORDER.length : ri);
    })
    .map((key) => `${reasons[key]} 项${REASON_LABEL[key] || key}`);
  if (entries.length === 0) return '';
  const total = Object.values(reasons).reduce((sum, count) => sum + count, 0);
  const pending = REASON_ORDER
    .filter((key) => !nonPendingReasons.has(key))
    .reduce((sum, key) => sum + (reasons[key] || 0), 0);
  const head = `共 ${total} 项未参与判定：${entries.join('、')}。`;
  if (pending === 0) return head;
  if (pending === total) return `${head}补齐后可自动列出超标项。`;
  return `${head}其中 ${pending} 项补齐后可自动列出超标项。`;
}

function uniqueZoneNames(scanned) {
  const names = [];
  (scanned || []).forEach((item) => {
    if (item.zoneName && !names.includes(item.zoneName)) names.push(item.zoneName);
  });
  return names;
}

function okHeadline(scanned) {
  const names = uniqueZoneNames(scanned);
  if (getActiveLocale() === 'en-US') {
    if (!names.length) return 'No threshold breaches found';
    return names.length <= 3
      ? `No threshold breaches found. ${names.join(', ')} are operating normally.`
      : `No threshold breaches found. All ${names.length} monitored groups are operating normally.`;
  }
  if (names.length === 0) return '未发现超阈值指标';
  if (names.length <= 3) return `未发现超阈值指标，${names.join('、')} 运行正常`;
  return `未发现超阈值指标，全部 ${names.length} 个监控分区运行正常`;
}

function resolveCatalogIds(expr) {
  if (!expr) return [];
  try {
    return collectMetricIds(expr)
      .map((id) => DASHBOARD_ALIAS_METRICS[id] || id)
      .filter((id) => id && id !== 'WINDOW_SECONDS' && !String(id).startsWith('COCKPIT.'));
  } catch {
    return [];
  }
}

function catalogMap(catalogEntries) {
  if (catalogEntries instanceof Map) return catalogEntries;
  const list = Array.isArray(catalogEntries) ? catalogEntries : catalogEntries?.metrics || [];
  return new Map(list.filter((entry) => entry?.metricId).map((entry) => [entry.metricId, entry]));
}
