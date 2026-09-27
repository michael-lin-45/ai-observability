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
    document.cookie = 'XSRF-TOKEN=csrf-fixture';
  });

  test('uses Cookie credentials and the approved Spring CSRF names', () => {
    expect(client.defaults.withCredentials).toBe(true);
    expect(client.defaults.xsrfCookieName).toBe('XSRF-TOKEN');
    expect(client.defaults.xsrfHeaderName).toBe('X-XSRF-TOKEN');
  });

  test('concurrent protected 401 responses invalidate auth once', async () => {
    let release;
    const invalidation = new Promise((resolve) => { release = resolve; });
    const invalidate = vi.fn(() => invalidation);
    setAuthSessionInvalidator(invalidate);
    const error = (status) => ({
      config: { url: '/sessions' },
      response: { status, data: { code: status === 401 ? 401001 : 403001, message: 'AUTH' } },
      message: 'request failed',
    });
    adapter.mockRejectedValue(error(401));

    const pending = Promise.allSettled([client.get('/sessions'), client.get('/traces')]);
    await vi.waitFor(() => expect(invalidate).toHaveBeenCalledTimes(1));
    release();
    await pending;
    await Promise.allSettled([client.get('/sessions'), client.get('/traces')]);
    expect(invalidate).toHaveBeenCalledTimes(1);
    resetAuthInvalidation();
  });

  test('login endpoint 401 remains a local form error', async () => {
    const invalidate = vi.fn();
    setAuthSessionInvalidator(invalidate);
    adapter.mockRejectedValue({
      config: { url: '/auth/login', method: 'post' },
      response: { status: 401, data: { code: 401002, message: 'AUTHENTICATION_FAILED' } },
    });

    await expect(client.post('/auth/login', new URLSearchParams('username=alice&password=bad')))
      .rejects.toMatchObject({ response: { status: 401 } });
    expect(invalidate).not.toHaveBeenCalled();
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

  test('a protected write initializes CSRF once and does not retry the business request', async () => {
    document.cookie = 'XSRF-TOKEN=; Max-Age=0; path=/';
    adapter.mockImplementation(async (config) => {
      if (config.url === '/auth/csrf') {
        document.cookie = 'XSRF-TOKEN=csrf-fixture; path=/';
        return {
          config,
          status: 200,
          statusText: 'OK',
          headers: {},
          data: { code: 0, message: 'OK', data: { token: 'csrf-fixture' } },
        };
      }
      return {
        config,
        status: 200,
        statusText: 'OK',
        headers: {},
        data: { code: 0, message: 'OK', data: { saved: true } },
      };
    });

    await client.post('/settings', { redactUserData: true });
    expect(adapter).toHaveBeenCalledTimes(2);
    const write = adapter.mock.calls.find(([config]) => config.url === '/settings')[0];
    expect(write.headers['X-XSRF-TOKEN']).toBe('csrf-fixture');
  });
});

function errorForbidden() {
  return {
    config: { url: '/settings' },
    response: { status: 403, data: { code: 403001, message: 'ACCESS_DENIED', data: { reason: 'permission' } } },
    message: 'forbidden',
  };
}
