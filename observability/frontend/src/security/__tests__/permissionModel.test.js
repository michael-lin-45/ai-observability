import { describe, expect, test } from 'vitest';
import {
  filterAccessibleRoutes,
  getFirstAccessibleRoute,
  sanitizeReturnPath,
} from '../permissionModel';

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
