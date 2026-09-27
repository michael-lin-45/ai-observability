import client from './client';
import { compactQuery, resolveListPage } from '../utils/listQuery';

/** Authentication API wrappers. Raw passwords are only passed for the active request. */
export function getCsrf() {
  return client.get('/auth/csrf');
}

async function getCsrfForLogin() {
  try {
    return await getCsrf();
  } catch (error) {
    // Password changes invalidate the current HttpOnly session.  The server
    // clears that stale cookie on the first CSRF request; retry once so the
    // browser can bootstrap a fresh anonymous login session without exposing
    // the cookie to JavaScript or persisting any credential material.
    if (error?.response?.status !== 401) throw error;
    return getCsrf();
  }
}

export async function login(username, password) {
  const csrf = await getCsrfForLogin();
  const headerName = csrf?.headerName || 'X-XSRF-TOKEN';
  // Spring Security's formLogin processing filter reads request parameters,
  // not a JSON request body. Keep the secret in the active request only; do
  // not mirror it into URL/query strings or browser storage.
  const form = new URLSearchParams();
  form.set('username', username);
  form.set('password', password);
  return client.post('/auth/login', form, {
    skipCsrf: true,
    headers: {
      [headerName]: csrf?.token,
      'Content-Type': 'application/x-www-form-urlencoded',
    },
  });
}

export function me() {
  return client.get('/auth/me');
}

export async function changePassword(oldPassword, newPassword) {
  const csrf = await getCsrf();
  const headerName = csrf?.headerName || 'X-XSRF-TOKEN';
  return client.post('/auth/change-password', { oldPassword, newPassword }, {
    skipCsrf: true,
    headers: { [headerName]: csrf?.token },
  });
}

export async function logout() {
  const csrf = await getCsrf();
  const headerName = csrf?.headerName || 'X-XSRF-TOKEN';
  return client.post('/auth/logout', null, {
    skipCsrf: true,
    headers: { [headerName]: csrf?.token },
  });
}

// ── Security administration API ──

function resourceId(id) {
  return encodeURIComponent(String(id));
}

export function fetchUsers({ page = 0, size = 20, username, enabled } = {}) {
  return client.get('/security/users', {
    params: compactQuery({ page: resolveListPage(page), size, username, enabled }),
  });
}

export function createUser(payload) {
  return client.post('/security/users', payload);
}

export function updateUser(id, payload) {
  return client.patch(`/security/users/${resourceId(id)}`, payload);
}

export function updateUserRoles(id, payload) {
  return client.put(`/security/users/${resourceId(id)}/roles`, payload);
}

export const assignUserRoles = updateUserRoles;

export function resetUserPassword(id, payload) {
  return client.post(`/security/users/${resourceId(id)}/reset-password`, payload);
}

export function unlockUser(id, payload) {
  return client.post(`/security/users/${resourceId(id)}/unlock`, payload);
}

export function fetchPermissions() {
  return client.get('/security/permissions');
}

export function fetchRoles({ page = 0, size = 20, code } = {}) {
  return client.get('/security/roles', {
    params: compactQuery({ page: resolveListPage(page), size, code }),
  });
}

export function createRole(payload) {
  return client.post('/security/roles', payload);
}

export function updateRole(id, payload) {
  return client.put(`/security/roles/${resourceId(id)}`, payload);
}

export function deleteRole(id, version) {
  return client.delete(`/security/roles/${resourceId(id)}`, { params: { version } });
}

export function updateRolePermissions(id, payload) {
  return client.put(`/security/roles/${resourceId(id)}/permissions`, payload);
}

export function fetchSecurityAuditEvents({
  page = 0,
  size = 50,
  actorUsername,
  action,
  targetType,
  outcome,
  from,
  to,
} = {}) {
  return client.get('/security/audit-events', {
    params: compactQuery({
      page: resolveListPage(page), size, actorUsername, action, targetType, outcome, from, to,
    }),
  });
}

export const fetchAuditEvents = fetchSecurityAuditEvents;

export default {
  getCsrf, login, me, changePassword, logout,
  fetchUsers, createUser, updateUser, updateUserRoles, assignUserRoles,
  resetUserPassword, unlockUser, fetchPermissions, fetchRoles, createRole,
  updateRole, deleteRole, updateRolePermissions, fetchSecurityAuditEvents, fetchAuditEvents,
};
