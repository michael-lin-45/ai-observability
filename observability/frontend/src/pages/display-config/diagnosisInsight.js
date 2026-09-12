import { collectMetricIds } from './displayFormula';
import { DASHBOARD_ALIAS_METRICS, evaluateCard, isDashboardZoneVisible } from './evaluateDashboard';
import { catalogDisplayName } from './dashboardPresentation';
import { displayDigits, normalizeDisplayUnit, toDisplayValue } from '../metric-monitor/metricMonitorModel';

const WAITING = new Set(['WAITING_SOURCE', 'WAITING_EVALUATION', 'WAITING_EXTERNAL']);

export function buildDiagnosisInsight({
  config,
  samples,
  catalogEntries = [],
  windowLabel = '近 6h',
} = {}) {
  const catalog = catalogMap(catalogEntries);
  const scanned = collectCockpitScanItems(config, samples, catalog);
  const judged = scanned.filter((item) => item.judgeable);
  if (judged.length === 0) {
    return {
      state: 'unjudgable',
      severity: 'UNKNOWN',
      windowLabel,
      headline: `${windowLabel} 诊断摘要暂不可判定：驾驶舱指标尚未启用 SLO 阈值`,
      detail: '补阈值后将按超标项自动列出。不显示 DEMO 件数。',
      rows: [],
      overflow: 0,
    };
  }
  const known = judged.filter((item) => item.status === 'OK' || item.status === 'WARN' || item.status === 'RISK');
  if (known.length === 0) {
    return {
      state: 'unjudgable',
      severity: 'UNKNOWN',
      windowLabel,
      headline: `${windowLabel} 诊断摘要暂不可判定：驾驶舱指标尚未启用 SLO 阈值`,
      detail: '补阈值后将按超标项自动列出。不显示 DEMO 件数。',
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
    return {
      state: 'ok',
      severity: 'OK',
      windowLabel,
      headline: `${windowLabel} 未发现超阈值指标，A–E 模块运行正常`,
      detail: '',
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
    windowLabel,
    headline: `${windowLabel} · ${breaches.length} 项超阈值，最紧急在 ${worst.zoneName}`,
    detail: '',
    rows,
    overflow,
  };
}

export function collectCockpitScanItems(config, samples, catalog) {
  const items = [];
  (config?.dashboard?.zones || []).forEach((zone) => {
    if (!isDashboardZoneVisible(zone) || zone.kind === 'diagnosis') return;
    (zone.cards || []).forEach((card) => {
      const evaluated = evaluateCard(card, samples, 0);
      pushScanItem(items, {
        zone,
        card,
        expr: card.primary?.expr,
        label: usableScanLabel(card.title, card.primary?.expr, catalog),
        value: evaluated?.value,
        statusHint: evaluated?.status,
        catalog,
      });
      (card.secondary || []).forEach((spec, index) => {
        pushScanItem(items, {
          zone,
          card,
          expr: spec.expr,
          label: usableScanLabel(spec.label, spec.expr, catalog),
          value: evaluated?.secondary?.[index]?.value,
          statusHint: evaluated?.status,
          catalog,
        });
      });
    });
  });
  return items;
}

function pushScanItem(items, { zone, card, expr, label, value, statusHint, catalog }) {
  const metricId = resolveCatalogIds(expr)[0];
  if (!metricId) return;
  const entry = catalog.get(metricId);
  const target = thresholdTarget(entry);
  const waiting = WAITING.has(statusHint) || WAITING.has(entry?.status);
  if (!target.active) {
    items.push({
      metricId,
      expr,
      label,
      zoneId: zone.id,
      zoneName: zone.name,
      cardId: card.id,
      judgeable: false,
      status: 'UNKNOWN',
    });
    return;
  }
  if (waiting || value == null || !Number.isFinite(Number(value))) {
    items.push({
      metricId,
      expr,
      label,
      zoneId: zone.id,
      zoneName: zone.name,
      cardId: card.id,
      judgeable: true,
      status: 'UNKNOWN',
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
    zoneName: zone.name,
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

function usableScanLabel(label, expr, catalog) {
  const text = String(label || '').trim();
  if (text && text !== String(expr || '').trim() && !/^[A-Z]{2,8}-\d{3}$/.test(text)) {
    return text;
  }
  return catalogDisplayName(expr, catalog) || text;
}

function thresholdTarget(entry) {
  if (!entry || String(entry.targetStatus || '').toUpperCase() !== 'ACTIVE') {
    return { active: false };
  }
  const warning = parseThresholdNumber(entry.warningThreshold);
  const risk = parseThresholdNumber(entry.riskThreshold);
  const direction = parseDirection(entry.direction, entry.thresholdOperator);
  if (warning == null || risk == null || direction === 'UNKNOWN') {
    return { active: false };
  }
  if (direction === 'HIGH_BAD' && risk < warning) return { active: false };
  if (direction === 'LOW_BAD' && risk > warning) return { active: false };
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
  return `${rounded}${normalizeDisplayUnit(entry?.displayUnit) || ''}`;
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
