import { describe, expect, test } from 'vitest';
import {
  filterAccessibleRoutes,
  getFirstAccessibleRoute,
  hasPermissions,
  isFeatureEnabled,
  sanitizeReturnPath,
} from '../permissionModel';
import { ROUTE_MANIFEST } from '../routeManifest';

const routes = [
  { path: '/dashboard', permission: 'OBS_DASHBOARD_READ', group: 'monitor' },
  { path: '/insight', permission: 'OBS_INSIGHT_READ', feature: 'aiInsights', group: 'monitor' },
  { path: '/settings', permission: 'OBS_SETTINGS_READ', group: 'admin' },
  { path: '/admin/users', permission: 'OBS_USER_READ', group: 'admin' },
];

test('viewer projection uses permissions and omits empty management routes', () => {
  const visible = filterAccessibleRoutes(routes, {
    permissions: ['OBS_DASHBOARD_READ'],
    featureFlags: { aiInsights: true },
  });

  expect(visible.map((route) => route.path)).toEqual(['/dashboard']);
});

test('AI insight requires both the feature flag and the permission', () => {
  const permissionOnly = filterAccessibleRoutes(routes, {
    permissions: ['OBS_DASHBOARD_READ', 'OBS_INSIGHT_READ'],
    featureFlags: { aiInsights: false },
  });
  const flagOnly = filterAccessibleRoutes(routes, {
    permissions: ['OBS_DASHBOARD_READ'],
    featureFlags: { aiInsights: true },
  });

  expect(permissionOnly.map((route) => route.path)).toEqual(['/dashboard']);
  expect(flagOnly.map((route) => route.path)).toEqual(['/dashboard']);
});

test('first accessible route is permission and feature aware', () => {
  expect(getFirstAccessibleRoute(routes, {
    permissions: ['OBS_SETTINGS_READ'],
    featureFlags: { aiInsights: true },
  }).path).toBe('/settings');
});

test('operator projection uses the same manifest permissions for monitor and alert routes', () => {  const visible = filterAccessibleRoutes(ROUTE_MANIFEST, {
    permissions: ['OBS_DASHBOARD_READ', 'OBS_ALERT_READ'],
    featureFlags: { aiInsights: true },
  }).filter((route) => route.component !== null);
  expect(visible.map((route) => route.path)).toEqual(['/dashboard', '/alerts']);
});

describe('basename-local return paths', () => {
  test.each([
    ['/obs/dashboard', '/obs', '/dashboard'],
    ['/dashboard', '/', '/dashboard'],
  ])('accepts %s under basename %s', (target, basename, expected) => {
    expect(sanitizeReturnPath(target, basename, '/dashboard')).toBe(expected);
  });

  test.each([
    'https://evil.example/steal',
    '//evil.example/steal',
    '/obs/https://evil.example',
    '/obs/%2F%2Fevil.example',
    '/obs\\evil',
    '/outside',
  ])('rejects unsafe or out-of-basename target %s', (target) => {
    expect(sanitizeReturnPath(target, '/obs', '/dashboard')).toBe('/dashboard');
  });
});

describe('fail-closed projection', () => {
  test('a real subject without the grant is denied, and an unknown subject is denied too', () => {
    expect(hasPermissions({ permissions: ['OBS_DASHBOARD_READ'] }, ['OBS_SETTINGS_READ'])).toBe(false);
    expect(hasPermissions({ permissions: [] }, ['OBS_DASHBOARD_READ'])).toBe(false);
    expect(hasPermissions({}, ['OBS_DASHBOARD_READ'])).toBe(false);
    expect(hasPermissions(null, ['OBS_DASHBOARD_READ'])).toBe(false);
  });

  test('only an explicitly legacy subject may bypass grants', () => {
    expect(hasPermissions({ isLegacy: true }, ['OBS_USER_READ'])).toBe(true);
  });

  test('a missing feature flag hides the route instead of defaulting to visible', () => {
    const insight = routes.find((route) => route.path === '/insight');
    expect(isFeatureEnabled(insight, { permissions: ['OBS_INSIGHT_READ'] })).toBe(false);
    expect(isFeatureEnabled(insight, { featureFlags: {} })).toBe(false);
    expect(isFeatureEnabled(insight, { featureFlags: { aiInsights: true } })).toBe(true);
    expect(filterAccessibleRoutes(routes, {
      permissions: ['OBS_DASHBOARD_READ', 'OBS_INSIGHT_READ'],
    }).map((route) => route.path)).toEqual(['/dashboard']);
  });
});
