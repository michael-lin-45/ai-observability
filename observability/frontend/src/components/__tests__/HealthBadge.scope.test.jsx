import React from 'react';
import { render, waitFor } from '@testing-library/react';
import { beforeEach, expect, test, vi } from 'vitest';
import HealthBadge from '../HealthBadge';
import { SystemScopeProvider } from '../../context/SystemScopeContext';

const auth = vi.hoisted(() => ({ value: null }));
const api = vi.hoisted(() => ({ fetchHealth: vi.fn(), fetchMetricBatch: vi.fn(), fetchStorageConfig: vi.fn(), fetchTraceHealth: vi.fn() }));
vi.mock('../../api/client', () => api);
vi.mock('../../security/AuthContext', () => ({ useOptionalAuth: () => auth.value, useAuth: () => auth.value }));
vi.mock('antd/es/tooltip', () => ({ default: ({ children }) => children }));

beforeEach(() => {
  Object.values(api).forEach((fn) => fn.mockReset());
  api.fetchHealth.mockResolvedValue({ data: { status: 'UP' } });
  api.fetchMetricBatch.mockResolvedValue({ data: {}, meta: { appliedSystems: ['crm'] } });
  api.fetchStorageConfig.mockResolvedValue({ redisStatus: 'UP' });
  api.fetchTraceHealth.mockResolvedValue({});
  auth.value = { user: { id: 'badge-user', readableSystemKeys: ['crm'], systemScopeRevision: '1' },
    isLegacy: false, permissions: ['OBS_METRICS_READ'], refreshMe: vi.fn() };
});

test('无settings/diagnostics权限不发配置或全局trace探针，指标校验当前授权scope', async () => {
  render(<SystemScopeProvider><HealthBadge /></SystemScopeProvider>);
  await waitFor(() => expect(api.fetchMetricBatch).toHaveBeenCalled());
  expect(api.fetchMetricBatch).toHaveBeenCalledWith(expect.objectContaining({ includeMeta: true, signal: expect.any(AbortSignal) }));
  expect(api.fetchStorageConfig).not.toHaveBeenCalled();
  expect(api.fetchTraceHealth).not.toHaveBeenCalled();
});

test('零系统授权只做无业务数据的后端存活探针，不发指标查询', async () => {
  auth.value.user.readableSystemKeys = [];
  render(<SystemScopeProvider><HealthBadge /></SystemScopeProvider>);
  await waitFor(() => expect(api.fetchHealth).toHaveBeenCalled());
  expect(api.fetchMetricBatch).not.toHaveBeenCalled();
  expect(api.fetchStorageConfig).not.toHaveBeenCalled();
});

test('徽标卸载取消在途业务探针', async () => {
  api.fetchMetricBatch.mockImplementation(() => new Promise(() => {}));
  const { unmount } = render(<SystemScopeProvider><HealthBadge /></SystemScopeProvider>);
  await waitFor(() => expect(api.fetchMetricBatch).toHaveBeenCalled());
  const signal = api.fetchMetricBatch.mock.calls[0][0].signal;
  unmount();
  expect(signal?.aborted).toBe(true);
});
