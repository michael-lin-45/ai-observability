/**
 * Frontend permission projection. The backend remains the authorization
 * authority; these helpers only keep routes, menu entries and actions in sync.
 */

export const SAFE_ROUTE_PATHS = new Set([
  '/',
  '/dashboard',
  '/catalog',
  '/session',
  '/trace',
  '/logs',
  '/insight',
  '/alerts',
  '/display-config',
  '/metric-dictionary',
  '/settings',
  '/admin/users',
  '/admin/roles',
  '/admin/security-audit',
]);

function normalizeBasename(value) {
  const raw = typeof value === 'string' && value ? value : '/';
  if (raw === '/') return '/';
  return `/${raw.replace(/^\/+|\/+$/g, '')}`;
}

function permissionsOf(subject) {
  if (subject == null) return null;
  if (Array.isArray(subject)) return new Set(subject);
  if (subject.isLegacy === true) return null;
  return new Set(subject.permissions || subject.user?.permissions || []);
}

export function hasPermissions(subject, required) {
  const requiredCodes = Array.isArray(required) ? required : [required];
  if (requiredCodes.filter(Boolean).length === 0) return true;
  // 唯一允许"未知即放行"的主体，是显式标记的 legacy 主体（没有 AuthProvider 的隔离组件测试）。
  // 真实主体一律走下面的白名单判定：拿不到权限集合就是无权，不是"默认有权"。
  if (subject?.isLegacy === true) return true;
  const permissions = permissionsOf(subject);
  if (!permissions) return false;
  return requiredCodes.filter(Boolean).every((code) => permissions.has(code));
}

export function isFeatureEnabled(route, subject = {}) {
  if (!route?.feature) return true;
  const flags = subject.featureFlags || subject.features || {};
  // 缺 flag 视为关闭：/auth/me 的投影是唯一真值，前端不得用乐观默认值补位。
  return flags[route.feature] === true;
}

export function isRouteAccessible(route, subject = {}) {
  return hasPermissions(subject, route?.permission) && isFeatureEnabled(route, subject);
}

export function filterAccessibleRoutes(routes = [], subject = {}) {
  return routes.filter((route) => isRouteAccessible(route, subject));
}

export function getFirstAccessibleRoute(routes = [], subject = {}) {
  const accessible = filterAccessibleRoutes(routes, subject);
  // A manifest entry with component:null is an explicit future placeholder.
  // Test-only route objects may omit component altogether, so preserve their
  // model semantics while excluding null placeholders from root selection.
  const renderable = accessible.filter((route) => (
    route.component !== null
    && (route.component !== undefined || !Object.prototype.hasOwnProperty.call(route, 'component'))
  ));
  return renderable.find((route) => route.path !== '/')
    || renderable[0]
    || { path: '/dashboard' };
}

/**
 * Convert a browser URL into a route-local path. Only known SPA routes are
 * accepted. This prevents protocol-relative, encoded, backslash and foreign
 * basename targets from becoming open redirects.
 */
export function sanitizeReturnPath(target, basename = '/', fallback = '/dashboard', allowedPaths = SAFE_ROUTE_PATHS) {
  if (typeof target !== 'string' || !target.trim()) return fallback;
  const value = target.trim();
  // Encoded slash/backslash/colon values are rejected rather than decoded into
  // a path whose security meaning differs from what was validated.
  if (value.includes('%') || value.includes('\\')) return fallback;
  if (!value.startsWith('/') || value.startsWith('//') || /^[a-z][a-z\d+.-]*:/i.test(value)) return fallback;

  const base = normalizeBasename(basename);
  const pathOnly = value.split(/[?#]/, 1)[0] || '/';
  let routePath = pathOnly;
  if (base !== '/' && (pathOnly === base || pathOnly.startsWith(`${base}/`))) {
    routePath = pathOnly.slice(base.length) || '/';
  }
  if (!routePath.startsWith('/') || routePath.startsWith('//')) return fallback;
  if (!allowedPaths.has(routePath)) return fallback;
  return routePath;
}

export function currentBasename() {
  const base = (import.meta.env?.BASE_URL || '/').replace(/\/+$/, '');
  return base || '/';
}

/**
 * T5-D（设计 72 §N.10.1 规则6）：登录返回地址的受控 query 白名单。
 * 只保留 N.7.1 允许的会话身份/深链键，其余 query（含任意 redirect 企图）一律丢弃；
 * path 部分沿用 sanitizeReturnPath 的既有安全规则（拒绝外部/编码/未知路由跳转）。
 */
export const RETURN_QUERY_WHITELIST = [
  'sessionId',
  'systemKey',
  'producer',
  'restoreSessionId',
  'traceId',
  'returnTo',
  'returnSessionId',
  'returnSystemKey',
  'returnProducer',
];

export function sanitizeReturnTarget(target, basename = '/', fallback = '/dashboard') {
  if (typeof target !== 'string' || !target.trim()) return fallback;
  const [pathPart, queryPart = ''] = target.trim().split('?', 2);
  const routePath = sanitizeReturnPath(pathPart, basename, fallback);
  if (routePath === fallback) return fallback;

  let params;
  try {
    params = new URLSearchParams(queryPart);
  } catch {
    return routePath;
  }
  const kept = [];
  for (const key of RETURN_QUERY_WHITELIST) {
    const value = params.get(key);
    // 值必须是非空字符串且不含反斜杠/控制字符，空值键不输出。
    if (typeof value === 'string' && value && !value.includes('\\') && !/[\x00-\x1f\x7f]/.test(value)) {
      kept.push(`${key}=${encodeURIComponent(value)}`);
    }
  }
  return kept.length > 0 ? `${routePath}?${kept.join('&')}` : routePath;
}
