/**
 * Topic 87 §7 bilingual permission catalog and completeness evaluator.
 * Permission codes are stable technical keys; UI labels and scope hints are
 * rendered from bilingual metadata without mutating stored keys.
 */

export const PERMISSION_GROUPS = [
  { key: 'MONITOR', nameZh: '监控与分析', nameEn: 'Monitoring', displayOrder: 1 },
  { key: 'GOVERNANCE', nameZh: '监控治理', nameEn: 'Governance', displayOrder: 2 },
  { key: 'CONFIGURATION', nameZh: '系统配置', nameEn: 'Configuration', displayOrder: 3 },
  { key: 'SECURITY', nameZh: '账号安全', nameEn: 'Security', displayOrder: 4 },
  { key: 'SYSTEM', nameZh: '系统管理', nameEn: 'System', displayOrder: 5 },
];

export const PERMISSION_GROUP_MAP = new Map(
  PERMISSION_GROUPS.map((group) => [group.key, group]),
);

export const PERMISSION_CATALOG = [
  // MONITOR
  {
    code: 'OBS_DASHBOARD_READ',
    permissionGroup: 'MONITOR',
    displayOrder: 1,
    nameZh: '查看总览大屏',
    nameEn: 'View dashboard',
    descriptionZh: '仅已发布布局',
    descriptionEn: 'Published layouts only',
    sensitive: false,
    explicitOnly: false,
  },
  {
    code: 'OBS_METRICS_READ',
    permissionGroup: 'MONITOR',
    displayOrder: 2,
    nameZh: '查询指标全景',
    nameEn: 'View metrics',
    descriptionZh: '仅授权指标数据',
    descriptionEn: 'Authorized data only',
    sensitive: false,
    explicitOnly: false,
  },
  {
    code: 'OBS_SESSION_READ',
    permissionGroup: 'MONITOR',
    displayOrder: 3,
    nameZh: '查看会话回放',
    nameEn: 'Replay sessions',
    descriptionZh: '按会话归属',
    descriptionEn: 'Session scope',
    sensitive: false,
    explicitOnly: false,
  },
  {
    code: 'OBS_TRACE_READ',
    permissionGroup: 'MONITOR',
    displayOrder: 4,
    nameZh: '查看链路追踪',
    nameEn: 'View traces',
    descriptionZh: '完整归属校验',
    descriptionEn: 'All owners required',
    sensitive: false,
    explicitOnly: false,
  },
  {
    code: 'OBS_LOG_READ',
    permissionGroup: 'MONITOR',
    displayOrder: 5,
    nameZh: '查询应用日志',
    nameEn: 'Search logs',
    descriptionZh: '仅授权来源',
    descriptionEn: 'Authorized sources',
    sensitive: false,
    explicitOnly: false,
  },
  {
    code: 'OBS_INSIGHT_READ',
    permissionGroup: 'MONITOR',
    displayOrder: 6,
    nameZh: '查看分析洞察',
    nameEn: 'View insights',
    descriptionZh: '无执行权限',
    descriptionEn: 'No actions',
    sensitive: false,
    explicitOnly: false,
  },
  {
    code: 'OBS_INSIGHT_ACTION',
    permissionGroup: 'MONITOR',
    displayOrder: 7,
    nameZh: '执行洞察操作',
    nameEn: 'Run insight actions',
    descriptionZh: '再验目标',
    descriptionEn: 'Recheck target scope',
    sensitive: false,
    explicitOnly: false,
  },

  // GOVERNANCE
  {
    code: 'OBS_ALERT_READ',
    permissionGroup: 'GOVERNANCE',
    displayOrder: 8,
    nameZh: '查看告警规则',
    nameEn: 'View alerts',
    descriptionZh: '事件另验归属',
    descriptionEn: 'Check event scope',
    sensitive: false,
    explicitOnly: false,
  },
  {
    code: 'OBS_ALERT_WRITE',
    permissionGroup: 'GOVERNANCE',
    displayOrder: 9,
    nameZh: '管理告警规则',
    nameEn: 'Manage alerts',
    descriptionZh: '全局规则变更需提示',
    descriptionEn: 'Warn on global changes',
    sensitive: false,
    explicitOnly: false,
  },
  {
    code: 'OBS_DISPLAY_CONFIG_READ',
    permissionGroup: 'GOVERNANCE',
    displayOrder: 10,
    nameZh: '查看指标展示配置',
    nameEn: 'View display settings',
    descriptionZh: '配置不授予数据',
    descriptionEn: 'No data grant',
    sensitive: false,
    explicitOnly: false,
  },
  {
    code: 'OBS_DISPLAY_CONFIG_WRITE',
    permissionGroup: 'GOVERNANCE',
    displayOrder: 11,
    nameZh: '编辑指标展示配置',
    nameEn: 'Edit display settings',
    descriptionZh: '保留默认配置兼容编辑路径',
    descriptionEn: 'See legacy publishing compatibility',
    sensitive: false,
    explicitOnly: false,
  },
  {
    code: 'OBS_DASHBOARD_TEMPLATE_PUBLISH',
    permissionGroup: 'GOVERNANCE',
    displayOrder: 12,
    nameZh: '发布驾驶舱模板',
    nameEn: 'Publish dashboard templates',
    descriptionZh: '显式授权，发布模板版本',
    descriptionEn: 'Explicit grant, publish template versions',
    sensitive: false,
    explicitOnly: true,
  },
  {
    code: 'OBS_DASHBOARD_TEMPLATE_ASSIGN',
    permissionGroup: 'GOVERNANCE',
    displayOrder: 13,
    nameZh: '分配驾驶舱模板',
    nameEn: 'Assign dashboard templates',
    descriptionZh: '显式授权，绑定角色或用户默认模板',
    descriptionEn: 'Explicit grant, assign role or user templates',
    sensitive: false,
    explicitOnly: true,
  },
  {
    code: 'OBS_METRIC_DICT_READ',
    permissionGroup: 'GOVERNANCE',
    displayOrder: 14,
    nameZh: '查看指标字典',
    nameEn: 'View metric dictionary',
    descriptionZh: '定义及版本',
    descriptionEn: 'Definitions and versions',
    sensitive: false,
    explicitOnly: false,
  },
  {
    code: 'OBS_METRIC_DICT_WRITE',
    permissionGroup: 'GOVERNANCE',
    displayOrder: 15,
    nameZh: '编辑指标字典',
    nameEn: 'Edit metric dictionary',
    descriptionZh: '草稿',
    descriptionEn: 'Drafts',
    sensitive: false,
    explicitOnly: false,
  },
  {
    code: 'OBS_METRIC_DICT_PUBLISH',
    permissionGroup: 'GOVERNANCE',
    displayOrder: 16,
    nameZh: '发布指标字典',
    nameEn: 'Publish metric dictionary',
    descriptionZh: '核对变更',
    descriptionEn: 'Review changes',
    sensitive: false,
    explicitOnly: false,
  },

  // CONFIGURATION
  {
    code: 'OBS_SETTINGS_READ',
    permissionGroup: 'CONFIGURATION',
    displayOrder: 17,
    nameZh: '查看系统设置',
    nameEn: 'View settings',
    descriptionZh: '隐去敏感值',
    descriptionEn: 'Secrets hidden',
    sensitive: false,
    explicitOnly: false,
  },
  {
    code: 'OBS_SETTINGS_WRITE',
    permissionGroup: 'CONFIGURATION',
    displayOrder: 18,
    nameZh: '修改系统设置',
    nameEn: 'Edit settings',
    descriptionZh: '汇总设置不授予数据',
    descriptionEn: 'Rollup does not grant access',
    sensitive: false,
    explicitOnly: false,
  },
  {
    code: 'OBS_PROMPT_READ',
    permissionGroup: 'CONFIGURATION',
    displayOrder: 19,
    nameZh: '查看提示词配置',
    nameEn: 'View prompts',
    descriptionZh: '仅配置',
    descriptionEn: 'Configuration only',
    sensitive: false,
    explicitOnly: false,
  },
  {
    code: 'OBS_PROMPT_WRITE',
    permissionGroup: 'CONFIGURATION',
    displayOrder: 20,
    nameZh: '编辑提示词配置',
    nameEn: 'Edit prompts',
    descriptionZh: '变更留痕',
    descriptionEn: 'Changes audited',
    sensitive: false,
    explicitOnly: false,
  },

  // SECURITY
  {
    code: 'OBS_USER_READ',
    permissionGroup: 'SECURITY',
    displayOrder: 21,
    nameZh: '查看用户',
    nameEn: 'View users',
    descriptionZh: '仅账号信息',
    descriptionEn: 'Account details only',
    sensitive: false,
    explicitOnly: false,
  },
  {
    code: 'OBS_USER_WRITE',
    permissionGroup: 'SECURITY',
    displayOrder: 22,
    nameZh: '管理用户',
    nameEn: 'Manage users',
    descriptionZh: '检查可委派范围',
    descriptionEn: 'Check delegation',
    sensitive: false,
    explicitOnly: false,
  },
  {
    code: 'OBS_ROLE_READ',
    permissionGroup: 'SECURITY',
    displayOrder: 23,
    nameZh: '查看角色与授权',
    nameEn: 'View roles and grants',
    descriptionZh: '仅查看来源',
    descriptionEn: 'Inspect grants only',
    sensitive: false,
    explicitOnly: false,
  },
  {
    code: 'OBS_ROLE_WRITE',
    permissionGroup: 'SECURITY',
    displayOrder: 24,
    nameZh: '管理角色与授权',
    nameEn: 'Manage roles and grants',
    descriptionZh: '禁止自提权',
    descriptionEn: 'No self-escalation',
    sensitive: false,
    explicitOnly: false,
  },
  {
    code: 'OBS_SECURITY_AUDIT_READ',
    permissionGroup: 'SECURITY',
    displayOrder: 25,
    nameZh: '查看安全审计',
    nameEn: 'View security audit',
    descriptionZh: '审计内容脱敏',
    descriptionEn: 'Redacted audit data',
    sensitive: false,
    explicitOnly: false,
  },

  // SYSTEM
  {
    code: 'OBS_ADMIN_DIAGNOSTICS',
    permissionGroup: 'SYSTEM',
    displayOrder: 26,
    nameZh: '查看管理诊断',
    nameEn: 'View admin diagnostics',
    descriptionZh: '业务证据另验授权',
    descriptionEn: 'Check evidence scope',
    sensitive: false,
    explicitOnly: false,
  },
  {
    code: 'OBS_TRACE_RAW_TEST_READ',
    permissionGroup: 'SYSTEM',
    displayOrder: 27,
    nameZh: '查看测试链路原文',
    nameEn: 'View raw test traces',
    descriptionZh: '敏感，独立授权',
    descriptionEn: 'Sensitive, separate grant',
    sensitive: true,
    explicitOnly: false,
  },
  {
    code: 'OBS_TRACE_RAW_TEST_MANAGE',
    permissionGroup: 'SYSTEM',
    displayOrder: 28,
    nameZh: '管理测试链路原文',
    nameEn: 'Manage raw test traces',
    descriptionZh: '受控开关和审计',
    descriptionEn: 'Gated and audited',
    sensitive: true,
    explicitOnly: false,
  },
];

export const PERMISSION_CATALOG_MAP = new Map(
  PERMISSION_CATALOG.map((entry) => [entry.code, entry]),
);

export const EXPECTED_PERMISSION_CODES = PERMISSION_CATALOG.map((entry) => entry.code);

const SENSITIVE_CODES = new Set(
  PERMISSION_CATALOG.filter((entry) => entry.sensitive).map((entry) => entry.code),
);

const EXPLICIT_ONLY_CODES = new Set(
  PERMISSION_CATALOG.filter((entry) => entry.explicitOnly).map((entry) => entry.code),
);

function nonEmptyString(value) {
  return typeof value === 'string' && value.trim() !== '' ? value.trim() : '';
}

export function isSensitivePermission(codeOrPerm) {
  if (!codeOrPerm) return false;
  if (typeof codeOrPerm === 'string') return SENSITIVE_CODES.has(codeOrPerm);
  if (codeOrPerm.sensitive === true) return true;
  return SENSITIVE_CODES.has(codeOrPerm.code);
}

export function isExplicitOnlyPermission(codeOrPerm) {
  if (!codeOrPerm) return false;
  if (typeof codeOrPerm === 'string') return EXPLICIT_ONLY_CODES.has(codeOrPerm);
  if (codeOrPerm.explicitOnly === true) return true;
  return EXPLICIT_ONLY_CODES.has(codeOrPerm.code);
}

export function isLockedForActor(perm, actorPermissions, isSuperAdmin = false) {
  if (isSuperAdmin === true) return false;
  if (!Array.isArray(actorPermissions)) return false;
  const code = typeof perm === 'string' ? perm : perm?.code;
  if (!code) return true;
  return !actorPermissions.includes(code);
}

export function getPermissionLabel(perm, locale = 'zh-CN') {
  if (!perm) return '';
  if (typeof perm === 'string') {
    const entry = PERMISSION_CATALOG_MAP.get(perm);
    if (!entry) return perm;
    return locale === 'en-US' ? (entry.nameEn || entry.nameZh || perm) : (entry.nameZh || perm);
  }
  const fallback = PERMISSION_CATALOG_MAP.get(perm.code);
  if (locale === 'en-US') {
    return (
      nonEmptyString(perm.nameEn)
      || nonEmptyString(fallback?.nameEn)
      || nonEmptyString(perm.nameZh)
      || nonEmptyString(fallback?.nameZh)
      || nonEmptyString(perm.name)
      || perm.code
      || ''
    );
  }
  return (
    nonEmptyString(perm.nameZh)
    || nonEmptyString(fallback?.nameZh)
    || nonEmptyString(perm.name)
    || perm.code
    || ''
  );
}

export function getPermissionDescription(perm, locale = 'zh-CN') {
  if (!perm) return '';
  const code = typeof perm === 'string' ? perm : perm.code;
  const fallback = PERMISSION_CATALOG_MAP.get(code);
  if (typeof perm === 'string') {
    if (!fallback) return '';
    return locale === 'en-US' ? (fallback.descriptionEn || fallback.descriptionZh || '') : (fallback.descriptionZh || '');
  }
  if (locale === 'en-US') {
    return (
      nonEmptyString(perm.descriptionEn)
      || nonEmptyString(fallback?.descriptionEn)
      || nonEmptyString(perm.descriptionZh)
      || nonEmptyString(fallback?.descriptionZh)
      || nonEmptyString(perm.description)
      || ''
    );
  }
  return (
    nonEmptyString(perm.descriptionZh)
    || nonEmptyString(fallback?.descriptionZh)
    || nonEmptyString(perm.description)
    || ''
  );
}

export function getGroupLabel(groupKey, locale = 'zh-CN', groupMeta = null) {
  const canonical = PERMISSION_GROUP_MAP.get(groupKey);
  if (locale === 'en-US') {
    return (
      nonEmptyString(groupMeta?.nameEn)
      || nonEmptyString(canonical?.nameEn)
      || nonEmptyString(groupMeta?.nameZh)
      || nonEmptyString(canonical?.nameZh)
      || (groupKey === 'UNKNOWN' ? 'Unrecognized permissions' : groupKey)
    );
  }
  return (
    nonEmptyString(groupMeta?.nameZh)
    || nonEmptyString(canonical?.nameZh)
    || (groupKey === 'UNKNOWN' ? '未同步权限' : groupKey)
  );
}

export function normalizePermissionItem(raw) {
  const code = nonEmptyString(raw?.code);
  const canonical = PERMISSION_CATALOG_MAP.get(code);
  if (!canonical) {
    return {
      code,
      permissionGroup: 'UNKNOWN',
      groupNameZh: nonEmptyString(raw?.groupNameZh) || '未同步权限',
      groupNameEn: nonEmptyString(raw?.groupNameEn) || 'Unrecognized permissions',
      displayOrder: Number.isFinite(raw?.displayOrder) ? raw.displayOrder : Number.MAX_SAFE_INTEGER,
      name: nonEmptyString(raw?.name) || code,
      nameZh: nonEmptyString(raw?.nameZh) || nonEmptyString(raw?.name) || code,
      nameEn: nonEmptyString(raw?.nameEn) || nonEmptyString(raw?.name) || code,
      description: nonEmptyString(raw?.description),
      descriptionZh: nonEmptyString(raw?.descriptionZh) || nonEmptyString(raw?.description),
      descriptionEn: nonEmptyString(raw?.descriptionEn) || nonEmptyString(raw?.description),
      sensitive: raw?.sensitive === true,
      explicitOnly: raw?.explicitOnly === true,
      unknown: true,
    };
  }
  const groupKey = PERMISSION_GROUP_MAP.has(raw?.permissionGroup)
    ? raw.permissionGroup
    : canonical.permissionGroup;
  const groupMeta = PERMISSION_GROUP_MAP.get(groupKey);
  return {
    code,
    permissionGroup: groupKey,
    groupNameZh: nonEmptyString(raw?.groupNameZh) || groupMeta.nameZh,
    groupNameEn: nonEmptyString(raw?.groupNameEn) || groupMeta.nameEn,
    displayOrder: Number.isFinite(raw?.displayOrder) ? raw.displayOrder : canonical.displayOrder,
    name: nonEmptyString(raw?.name) || canonical.nameZh,
    nameZh: nonEmptyString(raw?.nameZh) || canonical.nameZh,
    nameEn: nonEmptyString(raw?.nameEn) || canonical.nameEn,
    description: nonEmptyString(raw?.description) || canonical.descriptionZh,
    descriptionZh: nonEmptyString(raw?.descriptionZh) || canonical.descriptionZh,
    descriptionEn: nonEmptyString(raw?.descriptionEn) || canonical.descriptionEn,
    sensitive: typeof raw?.sensitive === 'boolean' ? raw.sensitive : canonical.sensitive,
    explicitOnly: typeof raw?.explicitOnly === 'boolean' ? raw.explicitOnly : canonical.explicitOnly,
    unknown: false,
  };
}

/**
 * Normalizes and validates backend-returned permissions against the expected
 * 28-entry Topic 87 catalog.
 */
export function evaluatePermissionCatalog(rawPermissions) {
  const list = Array.isArray(rawPermissions) ? rawPermissions : [];
  const seen = new Set();
  const items = [];
  const unknownCodes = [];

  for (const raw of list) {
    const code = nonEmptyString(raw?.code);
    if (!code || seen.has(code)) continue;
    seen.add(code);
    const normalized = normalizePermissionItem(raw);
    items.push(normalized);
    if (normalized.unknown) unknownCodes.push(code);
  }

  const missingCodes = EXPECTED_PERMISSION_CODES.filter((code) => !seen.has(code));
  const complete = list.length >= EXPECTED_PERMISSION_CODES.length && missingCodes.length === 0;
  const hasUnknown = unknownCodes.length > 0;
  const canSubmit = complete && !hasUnknown;

  const groupBuckets = new Map();
  for (const item of items) {
    const key = item.permissionGroup;
    if (!groupBuckets.has(key)) groupBuckets.set(key, []);
    groupBuckets.get(key).push(item);
  }

  const groups = [];
  for (const group of PERMISSION_GROUPS) {
    const bucket = groupBuckets.get(group.key);
    if (!bucket || bucket.length === 0) continue;
    const sorted = bucket.slice().sort((left, right) => (
      left.displayOrder - right.displayOrder || left.code.localeCompare(right.code)
    ));
    groups.push({
      key: group.key,
      nameZh: sorted[0]?.groupNameZh || group.nameZh,
      nameEn: sorted[0]?.groupNameEn || group.nameEn,
      displayOrder: group.displayOrder,
      items: sorted,
    });
  }

  if (groupBuckets.has('UNKNOWN')) {
    const unknownItems = groupBuckets.get('UNKNOWN').slice().sort((a, b) => a.code.localeCompare(b.code));
    groups.push({
      key: 'UNKNOWN',
      nameZh: '未同步权限',
      nameEn: 'Unrecognized permissions',
      displayOrder: 99,
      items: unknownItems,
    });
  }

  return {
    items,
    groups,
    complete,
    hasUnknown,
    missingCodes,
    unknownCodes,
    canSubmit,
  };
}
