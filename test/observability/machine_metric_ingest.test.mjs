import { test } from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import { once } from 'node:events';
import { postMachineMetrics } from './fixtures/machine_metric_ingest.mjs';

const marker = 'FAKE_SECRET_MUST_NOT_REACH_REPORTER';
async function server(status, run) {
  const instance = http.createServer((request, response) => {
    assert.equal(request.headers.authorization, `Bearer ${marker}`);
    response.writeHead(status); response.end('do not echo response body');
  });
  instance.listen(0, '127.0.0.1');
  await once(instance, 'listening');
  try { await run(`http://127.0.0.1:${instance.address().port}`); }
  finally { instance.closeAllConnections(); await new Promise(resolve => instance.close(resolve)); }
}
test('transport failure discards header, token, original error and cause', async () => {
  const instance = http.createServer();
  instance.listen(0, '127.0.0.1'); await once(instance, 'listening');
  const url = `http://127.0.0.1:${instance.address().port}`;
  await new Promise(resolve => instance.close(resolve));
  await assert.rejects(postMachineMetrics(url, marker, {}), error => {
    assert.equal(error.message, 'Machine metric transport failed; credentials omitted');
    assert.equal(error.cause, undefined);
    assert.ok(!error.stack.includes(marker));
    assert.ok(!error.stack.includes('Authorization'));
    return true;
  });
});
test('non-200 status is a failure without response body or credentials', async () => {
  await server(403, async url => {
    await assert.rejects(postMachineMetrics(url, marker, {}), { message: 'Machine metric ingest refused (HTTP 403)' });
  });
});
test('200 machine ingest succeeds', async () => {
  await server(200, url => postMachineMetrics(url, marker, {}));
});
