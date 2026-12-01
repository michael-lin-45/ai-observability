import resources from '../../i18n/metric-presentation.en.json';
import { collectMetricIds } from './displayFormula';

export const LANGUAGES = ['zh-CN', 'en-US'];
export const emptyNames = () => ({ 'zh-CN': '', 'en-US': '' });
const text = (value) => typeof value === 'string' ? value.trim() : '';

export function catalogName(entry, locale = 'zh-CN') {
  const row = resources.metrics[entry?.metricId];
  if (locale !== 'en-US') return text(entry?.displayNameZh || entry?.displayName || row?.displayNameZh) || entry?.metricId || '';
  const explicit = text(entry?.displayNameEn || entry?.payload?.displayNameEn);
  if (explicit) return explicit;
  const raw = text(entry?.displayName);
  return row && (!raw || raw === row.displayNameZh || raw === row.displayNameEn)
    ? row.displayNameEn : entry?.metricId || '';
}

export function expressionName(expr, catalog = [], locale = 'zh-CN') {
  try {
    const entries = catalog instanceof Map ? catalog : new Map(catalog.map((m) => [m.metricId, m]));
    const ids = collectMetricIds(expr || '').filter((id) => id !== 'WINDOW_SECONDS');
    return ids.map((id) => catalogName(entries.get(id) || { metricId: id }, locale)).join(' + ') || expr || '';
  } catch { return expr || ''; }
}

export function slotName(slot, catalog = [], locale = 'zh-CN') {
  return text(slot?.alias?.[locale]) || expressionName(slot?.expr, catalog, locale);
}

export function zoneName(zone, locale = 'zh-CN') {
  if (zone?.nameI18n) return text(zone.nameI18n[locale]) || zone.id;
  const row = resources.dashboard?.zones?.[zone?.id];
  return locale === 'en-US' && row && zone?.name === row.zh ? row.en : zone?.name || zone?.id;
}

function knownEnglish(raw, card, expr, field) {
  if (!text(raw)) return '';
  const row = resources.dashboard?.cards?.[card?.id];
  if (field === 'title' && raw === row?.titleZh) return row.titleEn;
  if (row?.labels?.[raw]) return row.labels[raw];
  const ids = String(expr || '').match(/[A-Z]{2,8}-\d{3}/g) || [];
  const metric = ids.length === 1 ? resources.metrics[ids[0]] : null;
  if (raw === metric?.displayNameZh) return metric.displayNameEn;
  return metric?.displayAliasesEn?.[raw] || '';
}

/** Upgrade a local draft only. Preserve all legacy values and expressions. */
export function prepareDisplayDraft(config) {
  const next = structuredClone(config);
  next.schemaVersion = 2;
  next.dashboard.zones = next.dashboard.zones.map((zone) => {
    const row = resources.dashboard?.zones?.[zone.id];
    return { ...zone, nameI18n: zone.nameI18n || {
      'zh-CN': zone.name || '', 'en-US': zone.name === row?.zh ? row.en : '',
    }, cards: (zone.cards || []).map((card) => ({
      ...card,
      primary: { ...card.primary, alias: card.primary?.alias || {
        'zh-CN': card.title || card.primary?.label || '',
        'en-US': knownEnglish(card.title || card.primary?.label, card, card.primary?.expr, card.title ? 'title' : 'label'),
      } },
      secondary: (card.secondary || []).map((slot) => ({ ...slot, alias: slot.alias || {
        'zh-CN': slot.label || '', 'en-US': knownEnglish(slot.label, card, slot.expr, 'label'),
      } })),
    })) };
  });
  return next;
}

const isRecord = (value) => value !== null && typeof value === 'object' && !Array.isArray(value);
const isNonEmptyString = (value) => typeof value === 'string' && value.trim() !== '';
const isStringList = (value) => Array.isArray(value) && value.every(isNonEmptyString);
const isOrderMap = (value) => value == null || (isRecord(value) && Object.values(value).every(isStringList));
const isNameMap = (value) => value == null || (isRecord(value)
  && LANGUAGES.every((locale) => typeof value[locale] === 'string'));
const isSlot = (slot) => isRecord(slot) && typeof slot.expr === 'string' && isNameMap(slot.alias);

export function importDisplayDraft(json, currentVersion) {
  const config = JSON.parse(json);
  const zones = config?.dashboard?.zones;
  const monitor = config?.monitor;
  if (![1, 2].includes(config?.schemaVersion) || !Array.isArray(zones)
    || !zones.every((zone) => isNonEmptyString(zone?.id) && isNameMap(zone.nameI18n)
      && Array.isArray(zone.cards) && zone.cards.every((card) => isNonEmptyString(card?.id)
        && isSlot(card.primary) && Array.isArray(card.secondary) && card.secondary.every(isSlot)))
    || !isStringList(monitor?.hiddenMetricIds)
    || !isOrderMap(monitor.moduleOrderByDimension) || !isOrderMap(monitor.metricOrderByModule)) {
    throw new Error('Invalid display configuration');
  }
  // The export's version belongs to its original database. Use this editor's saved version for optimistic locking.
  return prepareDisplayDraft({ ...config, version: currentVersion });
}

export function hasNamingConflict(card) {
  return card?.legacyNamingResolved !== true && Boolean(text(card?.title) && text(card?.primary?.label)
    && text(card.title) !== text(card.primary.label));
}

export function visibleLetters(zones = []) {
  let index = 0;
  return Object.fromEntries(zones.filter((zone) => zone.kind !== 'diagnosis' && !zone.hidden)
    .map((zone) => {
      let n = ++index; let letter = '';
      while (n > 0) { n--; letter = String.fromCharCode(65 + n % 26) + letter; n = Math.floor(n / 26); }
      return [zone.id, letter];
    }));
}

export function filterPickerCatalog(catalog, { dimension = '', subDimension = '', query = '' } = {}) {
  const needle = query.trim().toLocaleLowerCase();
  return catalog.filter((entry) => (!dimension || entry.dimension === dimension)
    && (!subDimension || entry.subDimension === subDimension)
    && (!needle || [entry.metricId, catalogName(entry, 'zh-CN'), catalogName(entry, 'en-US')]
      .some((value) => String(value).toLocaleLowerCase().includes(needle))));
}

export function validateCard(card, catalog) {
  if (hasNamingConflict(card)) return '请确认旧标题与旧标签的合并方式';
  const known = new Set(catalog.map((entry) => entry.metricId));
  const expressions = new Set();
  for (const slot of [card.primary, ...(card.secondary || [])]) {
    if (!text(slot?.expr)) return '请选择主指标及已添加的副指标';
    try {
      if ([...slot.expr.matchAll(/([A-Z][A-Z0-9_]*)\s*\(/gi)].some((m) => !['P50', 'P95', 'P99'].includes(m[1].toUpperCase()))) throw new Error();
      const ids = collectMetricIds(slot.expr);
      if (!ids.length || ids.some((id) => id !== 'COCKPIT.BUSINESS_COMPLETION' && !known.has(id))) return '公式引用了未知指标';
    } catch { return '指标公式无效'; }
    const key = slot.expr.replace(/\s/g, '').toUpperCase();
    if (expressions.has(key)) return '同一卡片不能重复配置相同表达式';
    expressions.add(key);
  }
  return '';
}

export function validateDisplayDraft(draft, catalog) {
  for (const zone of draft.dashboard.zones) {
    if (LANGUAGES.some((locale) => !text(zone.nameI18n?.[locale]))) return `${zone.id}：请填写中文及英文名称`;
    for (const card of zone.cards || []) {
      const error = validateCard(card, catalog);
      if (error) return `${zone.id} / ${card.id}：${error}`;
    }
  }
  return '';
}
