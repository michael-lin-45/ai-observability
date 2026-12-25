/**
 * Unified catalog of authorization grant sources (Topic 87 Round 7 · Pillar P).
 * Single source of truth for source tags, bilingual labels, colors, and
 * revoke capability rules shared across security management views.
 */

export const ACCESS_SOURCE_CATALOG = Object.freeze({
  ROLE: Object.freeze({
    kind: 'ROLE',
    color: 'blue',
    labelZh: '角色授权',
    labelEn: 'Role grant',
    revocable: false,
  }),
  USER_DIRECT: Object.freeze({
    kind: 'USER_DIRECT',
    color: 'purple',
    labelZh: '用户直授',
    labelEn: 'User direct grant',
    revocable: true,
  }),
  LEGACY_COMPAT: Object.freeze({
    kind: 'LEGACY_COMPAT',
    color: 'orange',
    labelZh: '历史迁移兼容',
    labelEn: 'Migrated legacy grant',
    revocable: true,
  }),
  LEGACY_API_DIRECT: Object.freeze({
    kind: 'LEGACY_API_DIRECT',
    color: 'volcano',
    labelZh: '旧接口兼容直授',
    labelEn: 'Legacy API direct grant',
    revocable: true,
  }),
  LEGACY_UNMIGRATED: Object.freeze({
    kind: 'LEGACY_UNMIGRATED',
    color: 'gold',
    labelZh: '未迁移历史授权',
    labelEn: 'Unmigrated legacy grant',
    revocable: false,
  }),
  SUPER_ADMIN: Object.freeze({
    kind: 'SUPER_ADMIN',
    color: 'gold',
    labelZh: '超级管理员',
    labelEn: 'Super admin',
    revocable: false,
  }),
});

const UNKNOWN_SOURCE_META = Object.freeze({
  kind: 'UNKNOWN',
  color: 'default',
  labelZh: '未知来源',
  labelEn: 'Unknown source',
  revocable: false,
});

export const REVOCABLE_SOURCE_KINDS = new Set(
  Object.values(ACCESS_SOURCE_CATALOG)
    .filter((entry) => entry.revocable)
    .map((entry) => entry.kind),
);

const LEGACY_SOURCE_KINDS = new Set([
  'LEGACY_COMPAT',
  'LEGACY_API_DIRECT',
  'LEGACY_UNMIGRATED',
]);

/**
 * Look up display metadata and kind-level revocability for a source kind.
 */
export function getSourceMeta(sourceKind, locale = 'zh-CN') {
  const isEn = locale === 'en-US';
  const rawKind = typeof sourceKind === 'string' && sourceKind.trim()
    ? sourceKind.trim()
    : 'UNKNOWN';
  const entry = Object.prototype.hasOwnProperty.call(ACCESS_SOURCE_CATALOG, rawKind)
    ? ACCESS_SOURCE_CATALOG[rawKind]
    : UNKNOWN_SOURCE_META;
  return {
    kind: rawKind,
    label: isEn ? entry.labelEn : entry.labelZh,
    labelZh: entry.labelZh,
    labelEn: entry.labelEn,
    color: entry.color,
    revocableByKind: entry.revocable,
  };
}

/**
 * Stable compact tag text preserving the raw sourceKind identifier
 * (e.g. `ROLE:OPS_ANALYST`, `USER_DIRECT`, `LEGACY_API_DIRECT`).
 */
export function formatSourceTag(source, _locale = 'zh-CN') {
  if (!source) return 'UNKNOWN';
  const kind = typeof source.sourceKind === 'string' && source.sourceKind.trim()
    ? source.sourceKind.trim()
    : 'UNKNOWN';
  if (kind === 'ROLE' && source.roleCode) {
    return `ROLE:${source.roleCode}`;
  }
  return kind;
}

/**
 * Compact human-friendly tail of a sourceId string (e.g. `mig:b1:legacy:42` -> `legacy:42`).
 */
export function formatShortSourceId(sourceId) {
  if (sourceId === undefined || sourceId === null || sourceId === '') return '';
  const raw = String(sourceId).trim();
  if (!raw) return '';
  if (raw.startsWith('mig:') || raw.startsWith('mig-local:') || raw.startsWith('hist-legacy:')) {
    const parts = raw.split(':').filter(Boolean);
    if (parts.length >= 2) {
      return parts.slice(-2).join(':');
    }
  }
  return raw.length > 18 ? `…${raw.slice(-16)}` : raw;
}

/**
 * Distinguishing provenance badge for multiple revocable instances of the same `sourceKind`.
 * Returns an empty string when `sameKindCount <= 1` so single-instance display stays unchanged.
 */
export function formatSourceInstanceBadge(source, sameKindCount = 1, locale = 'zh-CN') {
  if (!source || typeof source !== 'object' || !(sameKindCount > 1)) return '';
  const isEn = locale === 'en-US';
  const roleCode = typeof source.sourceRoleCode === 'string' && source.sourceRoleCode.trim()
    ? source.sourceRoleCode.trim()
    : (typeof source.roleCode === 'string' && source.roleCode.trim() ? source.roleCode.trim() : '');
  const roleId = source.sourceRoleId !== undefined && source.sourceRoleId !== null && source.sourceRoleId !== ''
    ? String(source.sourceRoleId).trim()
    : '';
  const shortId = formatShortSourceId(source.sourceId);

  const parts = [];
  if (roleCode) {
    parts.push(roleCode);
  } else if (roleId) {
    parts.push(isEn ? `Role #${roleId}` : `角色 #${roleId}`);
  }
  if (shortId) {
    parts.push(shortId);
  }
  return parts.join(' · ');
}

/**
 * Bilingual human-readable source name for operators, tooltips, and notices.
 */
export function getSourceDisplayLabel(source, locale = 'zh-CN') {
  if (!source) return getSourceMeta('UNKNOWN', locale).label;
  const isEn = locale === 'en-US';
  const meta = getSourceMeta(source.sourceKind, locale);
  if (meta.kind === 'ROLE' && source.roleCode) {
    return isEn ? `${meta.label} (${source.roleCode})` : `${meta.label}（${source.roleCode}）`;
  }
  return meta.label;
}

/**
 * Determine whether the current actor may revoke a specific grant source.
 * - Never returns true without `canWrite` or for non-revocable/unknown kinds.
 * - Honors server-computed `source.revocable` boolean when provided.
 * - Falls back to `REVOCABLE_SOURCE_KINDS` when minimal payloads omit `revocable`.
 */
export function canRevokeSource(source, canWrite) {
  if (!canWrite || !source || typeof source !== 'object') return false;
  const kind = typeof source.sourceKind === 'string' ? source.sourceKind.trim() : '';
  if (!REVOCABLE_SOURCE_KINDS.has(kind)) return false;
  if (typeof source.revocable === 'boolean') {
    return Boolean(canWrite && source.revocable);
  }
  return true;
}

/**
 * Returns true for legacy-managed source kinds that warrant migration notice.
 */
export function isLegacyManagedSource(source) {
  const kind = typeof source === 'string'
    ? source.trim()
    : (typeof source?.sourceKind === 'string' ? source.sourceKind.trim() : '');
  return LEGACY_SOURCE_KINDS.has(kind);
}
