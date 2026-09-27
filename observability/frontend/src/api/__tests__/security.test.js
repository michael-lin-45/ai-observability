import { beforeEach, describe, expect, test, vi } from 'vitest';
import client from '../client';
import { changePassword, login } from '../security';

function response(config, data) {
  return {
    config,
    status: 200,
    statusText: 'OK',
    headers: {},
    data: { code: 0, message: 'OK', data },
  };
}

function clearCsrfCookie() {
  document.cookie = 'XSRF-TOKEN=; Max-Age=0; path=/';
}

describe('security API request contracts', () => {
  let adapter;

  beforeEach(() => {
    clearCsrfCookie();
    adapter = vi.fn(async (config) => {
      if (config.url === '/auth/csrf') {
        document.cookie = 'XSRF-TOKEN=csrf-fixture; path=/';
        return response(config, { token: 'csrf-fixture', headerName: 'X-XSRF-TOKEN' });
      }
      return response(config, { changed: true });
    });
    client.defaults.adapter = adapter;
  });

  test('login initializes CSRF and sends Spring form parameters without storage', async () => {
    await login('Alice', 'fixture-password');

    const csrfCall = adapter.mock.calls.find(([config]) => config.url === '/auth/csrf');
    const loginCall = adapter.mock.calls.find(([config]) => config.url === '/auth/login');
    expect(csrfCall).toBeTruthy();
    expect(loginCall).toBeTruthy();
    expect(loginCall[0].method).toBe('post');
    const form = new URLSearchParams(loginCall[0].data);
    expect(form.get('username')).toBe('Alice');
    expect(form.get('password')).toBe('fixture-password');
    expect(loginCall[0].headers['X-XSRF-TOKEN']).toBe('csrf-fixture');
    expect(loginCall[0].headers['Content-Type']).toContain('application/x-www-form-urlencoded');
    expect(window.localStorage.length).toBe(0);
    expect(window.sessionStorage.length).toBe(0);
  });

  test('login retries CSRF bootstrap once after a stale session is cleared', async () => {
    let csrfAttempts = 0;
    adapter = vi.fn(async (config) => {
      if (config.url === '/auth/csrf') {
        csrfAttempts += 1;
        if (csrfAttempts === 1) {
          throw {
            config,
            response: { status: 401, data: { code: 401001, message: 'AUTH_REQUIRED' } },
          };
        }
        document.cookie = 'XSRF-TOKEN=csrf-after-expiry; path=/';
        return response(config, { token: 'csrf-after-expiry', headerName: 'X-XSRF-TOKEN' });
      }
      return response(config, { username: 'Alice' });
    });
    client.defaults.adapter = adapter;

    await login('Alice', 'fixture-password');

    expect(csrfAttempts).toBe(2);
    expect(adapter.mock.calls.filter(([config]) => config.url === '/auth/login')).toHaveLength(1);
  });

  test('wrong credentials stay a local 401 and do not trigger another CSRF retry', async () => {
    let csrfAttempts = 0;
    adapter = vi.fn(async (config) => {
      if (config.url === '/auth/csrf') {
        csrfAttempts += 1;
        document.cookie = 'XSRF-TOKEN=csrf-fixture; path=/';
        return response(config, { token: 'csrf-fixture', headerName: 'X-XSRF-TOKEN' });
      }
      throw {
        config,
        response: { status: 401, data: { code: 401002, message: 'AUTHENTICATION_FAILED' } },
      };
    });
    client.defaults.adapter = adapter;

    await expect(login('Alice', 'wrong-password')).rejects.toMatchObject({ response: { status: 401 } });
    expect(csrfAttempts).toBe(1);
    expect(adapter.mock.calls.filter(([config]) => config.url === '/auth/login')).toHaveLength(1);
  });

  test('CSRF 403 is not retried and no login POST is sent', async () => {
    let csrfAttempts = 0;
    adapter = vi.fn(async (config) => {
      if (config.url === '/auth/csrf') {
        csrfAttempts += 1;
        throw {
          config,
          response: { status: 403, data: { code: 403002, message: 'CSRF_REQUIRED' } },
        };
      }
      return response(config, { username: 'Alice' });
    });
    client.defaults.adapter = adapter;

    await expect(login('Alice', 'fixture-password')).rejects.toMatchObject({ response: { status: 403 } });
    expect(csrfAttempts).toBe(1);
    expect(adapter.mock.calls.filter(([config]) => config.url === '/auth/login')).toHaveLength(0);
  });

  test('change password uses a fresh CSRF pair and keeps structured response handling', async () => {
    await changePassword('fixture-old', 'fixture-new');

    const call = adapter.mock.calls.find(([config]) => config.url === '/auth/change-password');
    expect(call[0].headers['X-XSRF-TOKEN']).toBe('csrf-fixture');
    expect(JSON.parse(call[0].data)).toEqual({ oldPassword: 'fixture-old', newPassword: 'fixture-new' });
  });
});
