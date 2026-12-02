import { collectMetricIds } from './displayFormula';
import { dashboardCardText, metricDisplayName } from '../../i18n/metricPresentation';
import { getActiveLocale } from '../../i18n/locale';
import { DASHBOARD_ALIAS_METRICS } from './evaluateDashboard';
import { slotName } from './displayConfigModel';
import { displayDigits, normalizeDisplayUnit, toDisplayValue } from '../metric-monitor/metricMonitorModel';

const LEGACY_TTFT_ALIASES = {
  'zh-CN': '模型首TOKEN时延TTFT(P95)',
  'en-US': 'Model TTFT(P95)',
};
const TTFT_WINDOW_ALIASES = {
  'zh-CN': '模型 TTFT（窗口均值）',
  'en-US': 'Model TTFT (window average)',
};

function hasExactAliases(aliases, chinese, english) {
  return aliases != null && Object.keys(aliases).length === 2
    && aliases['zh-CN'] === chinese && aliases['en-US'] === english;
}

// Compatibility for the shipped v84 card already saved in this form. Keep
// the projection local so rendering cannot migrate a saved configuration.
function isLegacyTtftCard(card) {
  return card?.id === 'b-ttft' && card.title === LEGACY_TTFT_ALIASES['en-US']
    && card.legacyNamingResolved == null && card.primary?.expr === 'RUN-004'
    && card.primary.label === ''
    && hasExactAliases(card.primary.alias, LEGACY_TTFT_ALIASES['zh-CN'], LEGACY_TTFT_ALIASES['en-US']);
}

export function dashboardAliasName(card, slot, catalog) {
  const locale = getActiveLocale();
  if (isLegacyTtftCard(card)) {
    if (slot === card.primary) return TTFT_WINDOW_ALIASES[locale];
    const percentile = slot?.label;
    if (['P50', 'P99'].includes(percentile) && slot.expr === `${percentile}(RUN-004)`
        && hasExactAliases(slot.alias, percentile, percentile)) {
      return locale === 'en-US'
        ? `Latest sampled 5-min bucket ${percentile}`
        : `末个有样本的 5 分钟桶 ${percentile}`;
    }
  }
  return slotName(slot, catalog, locale);
}

export function catalogDisplayName(expr, catalogEntries = []) {
  const catalog = catalogMap(catalogEntries);
  const names = resolveCatalogIds(expr)
    .map((id) => metricDisplayName(catalog.get(id)))
    .filter(Boolean);
  return [...new Set(names)].join(' + ');
}

/**
 * 主指标短标签（Q4）。
 *
 * `card.primary.label` 是"这张卡的大号数字是什么指标"的短名，此前全站不渲染、UI 也无编辑入口，
 * 属于死配置 —— 于是 a-health 卡上 `expr=AGT-002` 却挂着「服务异常报错率」也无人发现。
 * 现在把它渲染到主数值下方，规则是"只在这一行真正补充信息时才出现"：
 * 空值/等于公式/等于指标 ID/等于 P95(RUN-003) 这类无信息写法由 `usableLabel` 过滤，
 * 再排除与卡片标题重复的情形（否则卡头卡身同一句话）。
 */
export function primaryLabelFor(card, effectiveTitle) {
  const label = usableLabel(card?.primary?.label, card?.primary?.expr);
  if (!label) return '';
  const title = effectiveTitle === undefined
    ? usableLabel(card?.title, card?.primary?.expr)
    : String(effectiveTitle || '').trim();
  return label === title ? '' : label;
}

export function presentDashboardCard(card, evaluated, catalogEntries = []) {
  const catalog = catalogMap(catalogEntries);
  const catalogTitle = catalogDisplayName(card?.primary?.expr, catalog);
  const originalTitle = usableLabel(card?.title, card?.primary?.expr) || catalogTitle;
  const title = card?.primary?.alias ? dashboardAliasName(card, card.primary, catalog) : dashboardCardText(card, 'title', originalTitle);
  const primaryLabel = card?.primary?.alias ? '' : dashboardCardText(card, 'label', primaryLabelFor(card, originalTitle));
  const suppressed = isMissingNumberStatus(evaluated?.status);
  const primaryFormat = formatMetricValue(suppressed ? null : evaluated?.value, card?.primary?.expr, catalog);
  const secondary = Array.isArray(evaluated?.secondary) ? evaluated.secondary : [];
  const specs = Array.isArray(card?.secondary) ? card.secondary : [];
  const subLines = secondary.map((item, index) => {
    const expr = specs[index]?.expr || '';
    const label = usableLabel(specs[index]?.label || item?.label, expr);
    const name = specs[index]?.alias
      ? dashboardAliasName(card, specs[index], catalog)
      : dashboardCardText(card, 'label', label, expr) || catalogDisplayName(expr, catalog);
    const formatted = formatMetricValue(item?.value, expr, catalog);
    const valueText = formatted.text == null
      ? '—'
      : `${formatted.text}${getActiveLocale() === 'en-US' && /[a-z]/i.test(formatted.unit || '') ? ' ' : ''}${formatted.unit || ''}`;
    return name ? `${name} ${valueText}` : valueText;
  }).filter(Boolean).map((line) => `· ${line}`);

  return {
    title,
    primaryLabel,
    hint: catalogTitle || undefined,
    value: primaryFormat.text == null ? '-' : primaryFormat.text,
    unit: primaryFormat.text == null ? '' : (primaryFormat.unit || ''),
    subLines,
    empty: suppressed || evaluated?.value == null,
  };
}

function isMissingNumberStatus(status) {
  const text = String(status || '');
  return text.startsWith('WAITING_') || text === 'NOT_IMPLEMENTED';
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
