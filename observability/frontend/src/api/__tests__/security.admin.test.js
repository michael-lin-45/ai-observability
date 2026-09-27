import { afterEach, beforeEach, describe, expect, test, vi } from 'vitest';
import client from '../client';
import * as securityApi from '../security';

describe('security administration API contracts', () => {
  beforeEach(() => {
    vi.spyOn(client, 'get').mockResolvedValue({});
    vi.spyOn(client, 'post').mockResolvedValue({});
    vi.spyOn(client, 'patch').mockResolvedValue({});
    vi.spyOn(client, 'put').mockResolvedValue({});
    vi.spyOn(client, 'delete').mockResolvedValue({});
  });

  afterEach(() => vi.restoreAllMocks());

  test('user wrappers preserve pagination, filters, mutation versions, and password boundaries', async () => {
    expect(typeof securityApi.fetchUsers).toBe('function');
    expect(typeof securityApi.createUser).toBe('function');
    expect(typeof securityApi.updateUser).toBe('function');
    expect(typeof securityApi.updateUserRoles).toBe('function');
    expect(typeof securityApi.resetUserPassword).toBe('function');
    expect(typeof securityApi.unlockUser).toBe('function');

    await securityApi.fetchUsers({ page: 2, size: 10, username: 'alice', enabled: false });
    expect(client.get).toHaveBeenCalledWith('/security/users', {
      params: { page: 2, size: 10, username: 'alice', enabled: false },
    });
    await securityApi.createUser({ username: 'alice', displayName: 'Alice', password: 'fixture-only', roles: ['VIEWER'] });
    expect(client.post).toHaveBeenCalledWith('/security/users', {
      username: 'alice', displayName: 'Alice', password: 'fixture-only', roles: ['VIEWER'],
    });
    await securityApi.updateUser(7, { displayName: 'Alice 2', enabled: true, version: 3 });
    expect(client.patch).toHaveBeenCalledWith('/security/users/7', { displayName: 'Alice 2', enabled: true, version: 3 });
    await securityApi.updateUserRoles(7, { roleCodes: ['OPERATOR'], version: 4 });
    expect(client.put).toHaveBeenCalledWith('/security/users/7/roles', { roleCodes: ['OPERATOR'], version: 4 });
    await securityApi.resetUserPassword(7, { temporaryPassword: 'temporary-only', version: 5 });
    expect(client.post).toHaveBeenCalledWith('/security/users/7/reset-password', {
      temporaryPassword: 'temporary-only', version: 5,
    });
    await securityApi.unlockUser(7, { version: 6 });
    expect(client.post).toHaveBeenCalledWith('/security/users/7/unlock', { version: 6 });
  });

  test('role and audit wrappers preserve catalog, version, and filter contracts', async () => {
    expect(typeof securityApi.fetchPermissions).toBe('function');
    expect(typeof securityApi.fetchRoles).toBe('function');
    expect(typeof securityApi.createRole).toBe('function');
    expect(typeof securityApi.updateRole).toBe('function');
    expect(typeof securityApi.deleteRole).toBe('function');
    expect(typeof securityApi.updateRolePermissions).toBe('function');
    expect(typeof securityApi.fetchSecurityAuditEvents).toBe('function');

    await securityApi.fetchPermissions();
    expect(client.get).toHaveBeenCalledWith('/security/permissions');
    await securityApi.fetchRoles({ page: 1, size: 20, code: 'CUSTOM' });
    expect(client.get).toHaveBeenCalledWith('/security/roles', {
      params: { page: 1, size: 20, code: 'CUSTOM' },
    });
    await securityApi.createRole({ code: 'CUSTOM', name: 'Custom', description: 'd', permissionCodes: ['OBS_LOG_READ'] });
    expect(client.post).toHaveBeenCalledWith('/security/roles', {
      code: 'CUSTOM', name: 'Custom', description: 'd', permissionCodes: ['OBS_LOG_READ'],
    });
    await securityApi.updateRole(9, { code: 'CUSTOM', name: 'Custom 2', description: 'd2', version: 2 });
    expect(client.put).toHaveBeenCalledWith('/security/roles/9', {
      code: 'CUSTOM', name: 'Custom 2', description: 'd2', version: 2,
    });
    await securityApi.deleteRole(9, 3);
    expect(client.delete).toHaveBeenCalledWith('/security/roles/9', { params: { version: 3 } });
    await securityApi.updateRolePermissions(9, { permissionCodes: ['OBS_LOG_READ'], version: 4 });
    expect(client.put).toHaveBeenCalledWith('/security/roles/9/permissions', {
      permissionCodes: ['OBS_LOG_READ'], version: 4,
    });
    await securityApi.fetchSecurityAuditEvents({
      page: 0, size: 50, actorUsername: 'admin', action: 'USER_DISABLE',
      targetType: 'AUTH_USER', outcome: 'SUCCESS', from: 'from', to: 'to',
    });
    expect(client.get).toHaveBeenCalledWith('/security/audit-events', {
      params: {
        page: 0, size: 50, actorUsername: 'admin', action: 'USER_DISABLE',
        targetType: 'AUTH_USER', outcome: 'SUCCESS', from: 'from', to: 'to',
      },
    });
  });

  test('encodes every management resource id before placing it in a URL path', async () => {
    const id = 'tenant/user 7';
    const encodedId = 'tenant%2Fuser%207';

    await securityApi.updateUser(id, { displayName: 'Alice', enabled: true, version: 1 });
    await securityApi.updateUserRoles(id, { roleCodes: ['VIEWER'], version: 1 });
    await securityApi.resetUserPassword(id, { temporaryPassword: 'fixture-only', version: 1 });
    await securityApi.unlockUser(id, { version: 1 });
    await securityApi.updateRole(id, { code: 'CUSTOM', name: 'Custom', description: '', version: 1 });
    await securityApi.deleteRole(id, 1);
    await securityApi.updateRolePermissions(id, { permissionCodes: [], version: 1 });

    expect(client.patch).toHaveBeenCalledWith(`/security/users/${encodedId}`, {
      displayName: 'Alice', enabled: true, version: 1,
    });
    expect(client.put).toHaveBeenCalledWith(`/security/users/${encodedId}/roles`, {
      roleCodes: ['VIEWER'], version: 1,
    });
    expect(client.post).toHaveBeenCalledWith(`/security/users/${encodedId}/reset-password`, {
      temporaryPassword: 'fixture-only', version: 1,
    });
    expect(client.post).toHaveBeenCalledWith(`/security/users/${encodedId}/unlock`, { version: 1 });
    expect(client.put).toHaveBeenCalledWith(`/security/roles/${encodedId}`, {
      code: 'CUSTOM', name: 'Custom', description: '', version: 1,
    });
    expect(client.delete).toHaveBeenCalledWith(`/security/roles/${encodedId}`, { params: { version: 1 } });
    expect(client.put).toHaveBeenCalledWith(`/security/roles/${encodedId}/permissions`, {
      permissionCodes: [], version: 1,
    });
  });

  test('default pagination matches controller defaults and blank filters are omitted', async () => {
    await securityApi.fetchUsers({ username: '', enabled: false });
    await securityApi.fetchRoles({ code: '' });
    await securityApi.fetchSecurityAuditEvents({ actorUsername: '', action: null, from: '' });

    expect(client.get).toHaveBeenCalledWith('/security/users', {
      params: { page: 0, size: 20, enabled: false },
    });
    expect(client.get).toHaveBeenCalledWith('/security/roles', {
      params: { page: 0, size: 20 },
    });
    expect(client.get).toHaveBeenCalledWith('/security/audit-events', {
      params: { page: 0, size: 50 },
    });
  });

  test('management password payloads do not create browser storage side effects', async () => {
    const localLength = window.localStorage.length;
    const sessionLength = window.sessionStorage.length;

    await securityApi.createUser({
      username: 'fixture-user', displayName: 'Fixture User', password: 'fixture-only', roles: [],
    });
    await securityApi.resetUserPassword(7, { temporaryPassword: 'fixture-only', version: 2 });

    expect(window.localStorage.length).toBe(localLength);
    expect(window.sessionStorage.length).toBe(sessionLength);
  });
});
