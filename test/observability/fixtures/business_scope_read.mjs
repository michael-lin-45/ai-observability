export function isBusinessScopeRead(pathname) {
  if (pathname === '/api/v1/traces/health') return false;
  return ['/metrics/query', '/sessions', '/traces', '/logs', '/ai/insights/v2/overview', '/ai/insights/v2/tabs/']
    .some(resource => pathname.startsWith(`/api/v1${resource}`));
}
