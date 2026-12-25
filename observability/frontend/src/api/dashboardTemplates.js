import * as clientModule from './client';

function getClient() {
  try {
    return Object.prototype.hasOwnProperty.call(clientModule, 'default') ? clientModule.default : null;
  } catch {
    return null;
  }
}

function scopeParamsOf({ systemKey, systemKeys } = {}) {
  try {
    if (Object.prototype.hasOwnProperty.call(clientModule, 'appendScopeParams')
      && typeof clientModule.appendScopeParams === 'function') {
      return clientModule.appendScopeParams({}, { systemKey, systemKeys });
    }
  } catch {
    // Fallback when client module is partially mocked in legacy tests
  }
  const out = {};
  if (Array.isArray(systemKeys) && systemKeys.length > 0) {
    const sorted = [...new Set(
      systemKeys.filter((k) => typeof k === 'string' && k.trim() !== '').map((k) => k.trim()),
    )].sort();
    if (sorted.length > 0) {
      out.systemKeys = sorted;
      return out;
    }
  }
  if (typeof systemKey === 'string' && systemKey.trim() !== '') {
    out.systemKey = systemKey.trim();
  }
  return out;
}

/**
 * Topic 87 Phase P4 — Dashboard Templates, Bindings & System Capabilities API.
 *
 * All 15 frozen P4 endpoints under /api/v1 (via shared axios `client`):
 * - Effective dashboard resolution (gated only on OBS_DASHBOARD_READ)
 * - Template lifecycle CRUD, clone, draft save, import/export, preview, publish, versions, rollback, impact, disable
 * - Role & user template bindings
 * - System capabilities registry
 */

/** 1. GET /api/v1/dashboard/effective */
export function fetchEffectiveDashboard({ systemKey, systemKeys, signal } = {}) {
  const client = getClient();
  if (!client || typeof client.get !== 'function') {
    return Promise.resolve(null);
  }
  const params = scopeParamsOf({ systemKey, systemKeys });
  return client.get('/dashboard/effective', {
    params: Object.keys(params).length > 0 ? params : undefined,
    signal,
  });
}

/** 2. GET /api/v1/dashboard-templates */
export function listDashboardTemplates({ signal } = {}) {
  const client = getClient();
  if (!client) return Promise.resolve([]);
  return client.get('/dashboard-templates', { signal });
}

/** 3. GET /api/v1/dashboard-templates/{id} */
export function fetchDashboardTemplate(id, { signal } = {}) {
  const client = getClient();
  return client.get(`/dashboard-templates/${encodeURIComponent(id)}`, { signal });
}

/** 4. POST /api/v1/dashboard-templates */
export function createDashboardTemplate(payload) {
  return getClient().post('/dashboard-templates', payload);
}

/** 5. POST /api/v1/dashboard-templates/{id}/clone */
export function cloneDashboardTemplate(id, payload) {
  return getClient().post(`/dashboard-templates/${encodeURIComponent(id)}/clone`, payload);
}

/** 6. PUT /api/v1/dashboard-templates/{id}/draft */
export function saveDashboardTemplateDraft(id, payload) {
  return getClient().put(`/dashboard-templates/${encodeURIComponent(id)}/draft`, payload);
}

/** 7a. POST /api/v1/dashboard-templates/{id}/import */
export function importDashboardTemplate(id, payload) {
  return getClient().post(`/dashboard-templates/${encodeURIComponent(id)}/import`, payload);
}

/** 7b. GET /api/v1/dashboard-templates/{id}/export */
export function exportDashboardTemplate(id) {
  return getClient().get(`/dashboard-templates/${encodeURIComponent(id)}/export`);
}

/** 8. POST /api/v1/dashboard-templates/{id}/preview */
export function previewDashboardTemplate(id, payload) {
  return getClient().post(`/dashboard-templates/${encodeURIComponent(id)}/preview`, payload);
}

/** 9. POST /api/v1/dashboard-templates/{id}/publish */
export function publishDashboardTemplate(id, payload) {
  return getClient().post(`/dashboard-templates/${encodeURIComponent(id)}/publish`, payload);
}

/** 10. GET /api/v1/dashboard-templates/{id}/versions */
export function fetchDashboardTemplateVersions(id, { signal } = {}) {
  return getClient().get(`/dashboard-templates/${encodeURIComponent(id)}/versions`, { signal });
}

/** 11. POST /api/v1/dashboard-templates/{id}/rollback */
export function rollbackDashboardTemplate(id, payload) {
  return getClient().post(`/dashboard-templates/${encodeURIComponent(id)}/rollback`, payload);
}

/** 12a. GET /api/v1/dashboard-templates/{id}/impact */
export function fetchDashboardTemplateImpact(id, { signal } = {}) {
  return getClient().get(`/dashboard-templates/${encodeURIComponent(id)}/impact`, { signal });
}

/** 12b. POST /api/v1/dashboard-templates/{id}/disable */
export function disableDashboardTemplate(id, payload = {}) {
  return getClient().post(`/dashboard-templates/${encodeURIComponent(id)}/disable`, payload);
}

/** 13. GET /api/v1/dashboard-bindings */
export function fetchDashboardBindings({ signal } = {}) {
  const client = getClient();
  if (!client) return Promise.resolve({ roleBindings: [], userBindings: [] });
  return client.get('/dashboard-bindings', { signal });
}

/** 14a. PUT /api/v1/dashboard-bindings/{kind}/{id} */
export function upsertDashboardBinding(kind, id, payload) {
  return getClient().put(`/dashboard-bindings/${encodeURIComponent(kind)}/${encodeURIComponent(id)}`, payload);
}

/** 14b. DELETE /api/v1/dashboard-bindings/{kind}/{id} */
export function deleteDashboardBinding(kind, id) {
  return getClient().delete(`/dashboard-bindings/${encodeURIComponent(kind)}/${encodeURIComponent(id)}`);
}

/** 15. GET /api/v1/system-capabilities */
export function fetchSystemCapabilities({ signal } = {}) {
  const client = getClient();
  if (!client) return Promise.resolve([]);
  return client.get('/system-capabilities', { signal });
}
