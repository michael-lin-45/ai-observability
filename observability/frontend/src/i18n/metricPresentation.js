import resources from './metric-presentation.en.json';
import { getActiveLocale } from './locale';

function own(table, key) {
  return table && typeof key === 'string' && Object.prototype.hasOwnProperty.call(table, key) ? table[key] : undefined;
}

/** Display projection only: never write localized strings into query or calculation inputs. */
export function metricDisplayName(entry) {
  const raw = entry?.displayName || '';
  if (getActiveLocale() !== 'en-US') return raw;
  const explicit = entry?.displayNameEn || entry?.payload?.displayNameEn;
  if (explicit) return explicit;
  const system = own(resources.metrics, entry?.metricId);
  return system && raw === system.displayNameZh ? system.displayNameEn : raw;
}

export function dimensionLabel(value) {
  if (getActiveLocale() !== 'en-US') return value;
  const row = own(resources.dimensions, value) || Object.values(resources.dimensions).find(item => item.zh === value);
  return row?.en || value;
}

export function subDimensionLabel(value) {
  return getActiveLocale() === 'en-US' ? own(resources.subDimensions, value) || value : value;
}

export function metricUnitLabel(value) {
  return getActiveLocale() === 'en-US' ? own(resources.units, value) || value : value;
}

// 新建草稿的系统默认值以 canonical 中文写库（见 MetricEditorDrawer.payloadFor），
// 自定义指标没有目录行可比对，因此这里补一层固定默认值映射，保证英文界面不留中文。
const DEFAULT_TARGET_EN = { 待设定: 'Not set' };
const DEFAULT_SOURCE_SHEET_EN = { 页面维护: 'Page-maintained' };

export function metricTarget(entry) {
  const raw = entry?.target || '';
  if (getActiveLocale() !== 'en-US') return raw;
  if (entry?.targetEn || entry?.payload?.targetEn) return entry.targetEn || entry.payload.targetEn;
  const row = own(resources.metrics, entry?.metricId);
  if (row && raw === row.targetZh) return row.targetEn;
  return own(DEFAULT_TARGET_EN, raw) || raw;
}

export function metricSourceSheet(entry) {
  const raw = entry?.sourceSheet || '';
  if (getActiveLocale() !== 'en-US') return raw;
  const row = own(resources.metrics, entry?.metricId);
  if (row && raw === row.sourceSheetZh) return row.sourceSheetEn;
  return own(DEFAULT_SOURCE_SHEET_EN, raw) || raw;
}

function catalogText(entry, field) {
  const raw = entry?.[field] || '';
  const row = own(resources.metrics, entry?.metricId);
  if (!row || raw !== row[field + 'Zh']) return raw;
  if (getActiveLocale() === 'en-US') return row[field + 'En'];
  return raw.replaceAll('手机银行', '应用').replaceAll('mbank_business_flow_started', 'app_business_flow_started');
}

export function metricDefinition(entry) { return catalogText(entry, 'definition'); }
export function metricResponsibilityDomain(entry) { return catalogText(entry, 'responsibilityDomain'); }
export function metricDataSource(entry) { return catalogText(entry, 'dataSource'); }
export function metricImplementationMethod(entry) { return catalogText(entry, 'implementationMethod'); }
export function catalogMetadataTerm(value) {
  return getActiveLocale() === 'en-US' ? own(resources.catalogTerms, value) || value : value;
}

export function dashboardZoneName(zone) {
  if (zone?.nameI18n) return String(zone.nameI18n[getActiveLocale()] || '').trim() || zone.id;
  const row = own(resources.dashboard?.zones, zone?.id);
  return getActiveLocale() === 'en-US' && row && zone?.name === row.zh ? row.en : zone?.name;
}

export function dashboardCardText(card, field, raw, expression = card?.primary?.expr) {
  if (getActiveLocale() !== 'en-US') return raw;
  const placeholder = own(resources.dashboard?.placeholders, raw);
  if (field === 'title' && placeholder) return placeholder;
  const ids = [...new Set(String(expression || '').match(/[A-Z]{2,8}-\d{3}/g) || [])];
  const metric = ids.length === 1 ? own(resources.metrics, ids[0]) : null;
  if (metric && raw === metric.displayNameZh) return metric.displayNameEn;
  const alias = own(metric?.displayAliasesEn, raw);
  if (alias) return alias;
  const row = own(resources.dashboard?.cards, card?.id);
  if (!row) return raw;
  if (field === 'title') return raw === row.titleZh ? row.titleEn : raw;
  return own(row.labels, raw) || raw;
}

export const metricPresentationResources = resources;
