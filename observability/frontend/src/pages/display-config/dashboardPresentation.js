import { collectMetricIds } from './displayFormula';
import { DASHBOARD_ALIAS_METRICS } from './evaluateDashboard';
import { displayDigits, normalizeDisplayUnit, toDisplayValue } from '../metric-monitor/metricMonitorModel';

export function catalogDisplayName(expr, catalogEntries = []) {
  const catalog = catalogMap(catalogEntries);
  const names = resolveCatalogIds(expr)
    .map((id) => catalog.get(id)?.displayName)
    .filter(Boolean);
  return [...new Set(names)].join(' + ');
}

export function presentDashboardCard(card, evaluated, catalogEntries = []) {
  const catalog = catalogMap(catalogEntries);
  const catalogTitle = catalogDisplayName(card?.primary?.expr, catalog);
  const title = usableLabel(card?.title, card?.primary?.expr) || catalogTitle;
  const primaryFormat = formatMetricValue(evaluated?.value, card?.primary?.expr, catalog);
  const secondary = Array.isArray(evaluated?.secondary) ? evaluated.secondary : [];
  const specs = Array.isArray(card?.secondary) ? card.secondary : [];
  const subLines = secondary.map((item, index) => {
    const expr = specs[index]?.expr || '';
    const name = usableLabel(specs[index]?.label || item?.label, expr) || catalogDisplayName(expr, catalog);
    const formatted = formatMetricValue(item?.value, expr, catalog);
    const valueText = formatted.text == null
      ? '—'
      : `${formatted.text}${formatted.unit || ''}`;
    return name ? `${name} ${valueText}` : valueText;
  }).filter(Boolean).map((line) => `· ${line}`);

  return {
    title,
    hint: catalogTitle || undefined,
    value: primaryFormat.text == null ? '-' : primaryFormat.text,
    unit: primaryFormat.text == null ? '' : (primaryFormat.unit || ''),
    subLines,
    empty: evaluated?.value == null,
  };
}

function usableLabel(label, expr) {
  const text = String(label || '').trim();
  if (!text) return '';
  const formula = String(expr || '').trim();
  if (text === formula) return '';
  if (/^[A-Z]{2,8}-\d{3}$/.test(text)) return '';
  if (/^(P50|P95|P99)\([A-Z]{2,8}-\d{3}\)$/.test(text)) return '';
  return text;
}

function formatMetricValue(raw, expr, catalog) {
  if (raw == null || Number.isNaN(Number(raw))) {
    return { text: null, unit: '' };
  }
  const entry = catalog.get(resolveCatalogIds(expr)[0]);
  const scaled = toDisplayValue(Number(raw), entry);
  if (scaled == null) return { text: null, unit: '' };
  const digits = displayDigits(entry);
  const rounded = Number(Number(scaled).toFixed(digits));
  return {
    text: String(rounded),
    unit: normalizeDisplayUnit(entry?.displayUnit),
  };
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
