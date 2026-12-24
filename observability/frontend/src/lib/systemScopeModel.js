/**
 * Pure helper functions for 87 P2 multi-system & operation-aware scope resolution.
 * Kept in a dedicated module so components/hooks can import them without breaking
 * existing unit tests that partially mock `SystemScopeContext`.
 */

export const ROUTE_PERMISSIONS = Object.freeze({
  '/dashboard': ['OBS_DASHBOARD_READ', 'OBS_METRICS_READ'],
  '/catalog': ['OBS_METRICS_READ'],
  '/session': ['OBS_SESSION_READ'],
  '/trace': ['OBS_TRACE_READ'],
  '/logs': ['OBS_LOG_READ'],
  '/insight': ['OBS_INSIGHT_READ'],
  '/alerts': ['OBS_ALERT_READ'],
});

/** Route pathname → required operation permissions for operation-scoped selector/queries. */
export function requiredPermissionsForPath(pathname) {
  if (typeof pathname !== 'string' || !pathname) return [];
  const normalized = pathname.replace(/\/+$/, '').toLowerCase();
  return ROUTE_PERMISSIONS[normalized] || [];
}

export function normalizeUniqueSorted(keys) {
  if (!Array.isArray(keys)) return [];
  return [...new Set(
    keys
      .filter((k) => typeof k === 'string' && k.trim() !== '')
      .map((k) => k.trim()),
  )].sort();
}

export function isQueryableScope(snap) {
  return snap?.mode === 'all'
    || (snap?.mode === 'single' && typeof snap.selectedSystemKey === 'string' && snap.selectedSystemKey !== '')
    || (snap?.mode === 'subset' && Array.isArray(snap.selectedSystemKeys) && snap.selectedSystemKeys.length > 0);
}

export function scopeKindForMode(mode) {
  if (mode === 'all') return 'AUTHORIZED_SET';
  if (mode === 'single') return 'SYSTEM';
  if (mode === 'subset') return 'SUBSET';
  return 'NONE';
}

/**
 * Resolve effective visible & rollup system lists for one or more permission codes.
 * When `effectiveSystemsByPermission` is present (P1/P2 backend), returns the intersection
 * across all required permissions; otherwise falls back to global readable/rollup lists.
 */
export function resolveOperationScope(scopeSource, permissionCodeOrList) {
  const perms = [];
  if (typeof permissionCodeOrList === 'string' && permissionCodeOrList.trim()) {
    perms.push(permissionCodeOrList.trim());
  } else if (Array.isArray(permissionCodeOrList)) {
    for (const p of permissionCodeOrList) {
      if (typeof p === 'string' && p.trim() && !perms.includes(p.trim())) {
        perms.push(p.trim());
      }
    }
  }

  const readable = Array.isArray(scopeSource?.readableSystemKeys) ? scopeSource.readableSystemKeys : [];
  const rollup = Array.isArray(scopeSource?.rollupSystemKeys) ? scopeSource.rollupSystemKeys : null;
  const effectiveMap = scopeSource?.effectiveSystemsByPermission;
  const rollupMap = scopeSource?.rollupSystemsByPermission;

  if (perms.length > 0 && effectiveMap && typeof effectiveMap === 'object') {
    let visibleSet = null;
    for (const perm of perms) {
      const list = Array.isArray(effectiveMap[perm]) ? effectiveMap[perm] : [];
      if (visibleSet === null) {
        visibleSet = new Set(list);
      } else {
        const nextSet = new Set(list);
        visibleSet = new Set([...visibleSet].filter((k) => nextSet.has(k)));
      }
    }
    const visibleKeys = [...(visibleSet || [])].sort();

    let rollupKeys;
    if (rollupMap && typeof rollupMap === 'object') {
      let rollupSet = null;
      for (const perm of perms) {
        const list = Array.isArray(rollupMap[perm]) ? rollupMap[perm] : [];
        if (rollupSet === null) {
          rollupSet = new Set(list);
        } else {
          const nextSet = new Set(list);
          rollupSet = new Set([...rollupSet].filter((k) => nextSet.has(k)));
        }
      }
      rollupKeys = [...(rollupSet || [])].filter((k) => visibleSet.has(k)).sort();
    } else if (rollup) {
      const rollupSet = new Set(rollup);
      rollupKeys = visibleKeys.filter((k) => rollupSet.has(k));
    } else {
      rollupKeys = visibleKeys;
    }

    return { visibleKeys, rollupKeys, operationScoped: true };
  }

  return {
    visibleKeys: readable,
    rollupKeys: rollup ?? readable,
    operationScoped: false,
  };
}
