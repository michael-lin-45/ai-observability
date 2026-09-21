import { beforeEach, describe, expect, test, vi } from 'vitest';
import client, {
  resetAuthInvalidation,
  setAuthSessionInvalidator,
} from '../client';

describe('security axios policy', () => {
  let adapter;

  beforeEach(() => {
    adapter = vi.fn();
    client.defaults.adapter = adapter;
    resetAuthInvalidation();
    setAuthSessionInvalidator(null);
    document.cookie = 'XSRF-TOKEN=csrf-cookie';
  });

  test('uses Cookie credentials and the approved Spring CSRF names', () => {
    expect(client.defaults.withCredentials).toBe(true);
    expect(client.defaults.xsrfCookieName).toBe('XSRF-TOKEN');
    expect(client.defaults.xsrfHeaderName).toBe('X-XSRF-TOKEN');
  });

  test('concurrent protected 401 responses invalidate auth once', async () => {
    const invalidate = vi.fn();
    setAuthSessionInvalidator(invalidate);
    const error = (status) => ({
      config: { url: '/sessions' },
      response: { status, data: { code: status === 401 ? 401001 : 403001, message: 'AUTH' } },
      message: 'request failed',
    });
    adapter.mockRejectedValue(error(401));

    await Promise.allSettled([client.get('/sessions'), client.get('/traces')]);
    expect(invalidate).toHaveBeenCalledTimes(1);
  });

  test('403 preserves structured response and does not invalidate auth', async () => {
    const invalidate = vi.fn();
    setAuthSessionInvalidator(invalidate);
    adapter.mockRejectedValue(errorForbidden());

    const result = await client.get('/settings').catch((error) => error);
    expect(result.response.status).toBe(403);
    expect(result.response.data.code).toBe(403001);
    expect(invalidate).not.toHaveBeenCalled();
  });
});

function errorForbidden() {
  return {
    config: { url: '/settings' },
    response: { status: 403, data: { code: 403001, message: 'ACCESS_DENIED', data: { reason: 'permission' } } },
    message: 'forbidden',
  };
}
