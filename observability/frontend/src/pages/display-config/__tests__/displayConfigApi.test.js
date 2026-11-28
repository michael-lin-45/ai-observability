import { afterEach, beforeEach, expect, test } from 'vitest';
import client, { saveDisplayConfig } from '../../../api/client';
const original = client.defaults.adapter;
beforeEach(() => { document.cookie = 'XSRF-TOKEN=csrf-fixture'; });
afterEach(() => {
  client.defaults.adapter = original;
  document.cookie = 'XSRF-TOKEN=; Max-Age=0; path=/';
});

test('a backend without v2 capabilities is rejected before any PUT can lose bilingual fields', async () => {
  const calls = [];
  client.defaults.adapter = async (config) => {
    calls.push([config.method, config.url]);
    return { status: 200, statusText: 'OK', config, headers: {}, data: { code: 0, data: { schemaVersions: [1] } } };
  };
  await expect(saveDisplayConfig({ schemaVersion: 2 })).rejects.toThrow(/v2/);
  expect(calls).toEqual([['get', '/display-config/capabilities']]);
});

test('v2 capability acknowledgement permits the actual payload PUT and unwraps the saved version', async () => {
  const payloads = [];
  client.defaults.adapter = async (config) => {
    if (config.method === 'get') return { status: 200, config, headers: {}, data: { code: 0, data: { schemaVersions: [1, 2] } } };
    payloads.push(JSON.parse(config.data));
    return { status: 200, config, headers: {}, data: { code: 0, data: { schemaVersion: 2, version: 9 } } };
  };
  expect(await saveDisplayConfig({ schemaVersion: 2, version: 8 })).toEqual({ schemaVersion: 2, version: 9 });
  expect(payloads).toEqual([{ schemaVersion: 2, version: 8 }]);
});
