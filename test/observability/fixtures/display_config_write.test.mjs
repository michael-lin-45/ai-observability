import test from 'node:test';
import assert from 'node:assert/strict';
import { writeDisplayConfig } from './display_config_write.mjs';

const response = (version, code = 0) => ({ status: () => 200, json: async () => ({ code, data: { version } }) });

test('restoration uses the installed version and leaves the original untouched', async () => {
  const original = Object.freeze({ version: 7, dashboard: { title: 'original' } });
  const writes = [];
  const put = async data => { writes.push(data); return response(data.version + 1); };
  const installed = await writeDisplayConfig(put, { version: 1, dashboard: {} }, original.version);
  await writeDisplayConfig(put, original, installed);
  assert.deepEqual(writes.map(w => w.version), [7, 8]);
  assert.deepEqual(writes[1].dashboard, original.dashboard);
});

test('a conflict is never retried against a concurrent edit', async () => {
  let count = 0;
  await assert.rejects(writeDisplayConfig(async () => { count++; return response(9, 409); }, {}, 8), /409/);
  assert.equal(count, 1);
  await assert.rejects(writeDisplayConfig(async () => response(8), {}, 8), /stale/);
  await assert.rejects(writeDisplayConfig(async () => ({ status: () => 403 }), {}, 8), /403/);
  await assert.rejects(writeDisplayConfig(null, {}, undefined), /Missing/);
});
