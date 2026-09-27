import { expect, test } from 'vitest';
import { ROUTE_MANIFEST, routeByPath } from '../routeManifest';

test('Task 6 management routes are implemented through the shared manifest', () => {
  for (const path of ['/admin/users', '/admin/roles', '/admin/security-audit']) {
    const route = routeByPath(path);
    expect(route).toBeTruthy();
    expect(route.component, `${path} must not remain a component-null extension point`).toBeTruthy();
    expect(ROUTE_MANIFEST.filter((item) => item.path === path)).toHaveLength(1);
  }
});
