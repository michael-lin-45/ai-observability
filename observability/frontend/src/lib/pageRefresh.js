/** 可观测页按路由的自动刷新间隔（毫秒）。0 表示不自动刷新。 */
export const PAGE_REFRESH_MS = {
  '/dashboard': 30_000,
  '/session': 30_000,
  '/trace': 30_000,
  '/logs': 30_000,
  '/alerts': 30_000,
  '/insight': 60_000,
  '/catalog': 60_000,
  '/display-config': 0,
  '/settings': 0,
};

export const GLOBAL_REFRESH_EVENT = 'global-refresh';

export function refreshIntervalForPath(pathname) {
  const route = `/${String(pathname || '').split('/').filter(Boolean)[0] || ''}`;
  return PAGE_REFRESH_MS[route] || 0;
}

export function dispatchGlobalRefresh() {
  if (typeof window === 'undefined') return;
  window.dispatchEvent(new CustomEvent(GLOBAL_REFRESH_EVENT));
}
