import test from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import { mkdtemp, writeFile, readdir, readFile, rm, chmod } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { serveFrozenUi, parseFrozenUiArguments } from '../../scripts/observability/serve-jiuwen-frozen-ui.mjs';

const viteModule = fileURLToPath(new URL('../../observability/frontend/node_modules/vite/dist/node/index.js', import.meta.url));

test('CLI keeps legacy arguments and accepts explicit isolated loopback proxy targets', () => {
  const args = ['--root', 'assets', '--vite-module', viteModule, '--role', 'mobile', '--port', '18478'];
  assert.equal(parseFrozenUiArguments(args).port, 18478);
  const custom = parseFrozenUiArguments([...args, '--gateway', 'http://127.0.0.1:18310',
    '--observability', 'http://127.0.0.1:19090', '--bank-chat-target', '/api/jiuwen/workflow-bank/chat']);
  assert.equal(custom.observability, 'http://127.0.0.1:19090');
  assert.equal(custom.bankChatTarget, '/api/jiuwen/workflow-bank/chat');
  assert.throws(() => parseFrozenUiArguments([...args, '--port', '18479']), /ARGUMENTS/);
  assert.throws(() => parseFrozenUiArguments([...args, '--unknown', 'x']), /ARGUMENTS/);
});

test('frozen assets and existing mobile/observability proxy contracts use no source config or writes', async () => {
  const root = await mkdtemp(resolve(tmpdir(), 'jiuwen-frozen-ui-'));
  const index = resolve(root, 'index.html');
  await writeFile(index, '<html>owned frozen build</html>');
  await writeFile(resolve(root, 'vite.config.js'), 'throw new Error("SOURCE_CONFIG_MUST_NOT_RUN")');
  await writeFile(resolve(root, '.env'), 'VITE_POISON=untrusted-source-env');
  await chmod(index, 0o444);
  const initialFiles = (await readdir(root)).sort();
  const upstream = http.createServer(async (request, response) => {
    let body = '';
    for await (const chunk of request) body += chunk;
    response.writeHead(200, { 'Content-Type': 'application/json' });
    response.end(JSON.stringify({ path: request.url, origin: request.headers.origin ?? null, body, method: request.method }));
  });
  await new Promise((done) => upstream.listen(0, '127.0.0.1', done));
  const origin = `http://127.0.0.1:${upstream.address().port}`;
  const servers = [];
  try {
    for (const role of ['mobile', 'observability']) {
      const server = await serveFrozenUi({ root, viteModule, role, port: 0, gateway: origin, observability: origin });
      servers.push(server);
      assert.equal(server.config.configFile, undefined);
      assert.equal(server.config.env.VITE_POISON, undefined);
      const base = `http://127.0.0.1:${server.httpServer.address().port}`;
      assert.equal(await (await fetch(`${base}/session/owned`)).text(), '<html>owned frozen build</html>');
      const headers = { Origin: base, 'Content-Type': 'application/json' };
      const body = '{"owned":"transport"}';
      const api = await (await fetch(`${base}/api/probe?x=1`, { method: 'POST', body, headers })).json();
      assert.deepEqual(api, { path: '/api/probe?x=1', method: 'POST', body, origin: base });
      if (role === 'mobile') {
        const chat = await (await fetch(`${base}/api/bank/chat?sessionId=legacy`, { method: 'POST', body, headers })).json();
        assert.deepEqual(chat, { path: '/api/bank/chat?sessionId=legacy', method: 'POST', body, origin: base });
        const obs = await (await fetch(`${base}/obs-api/api/probe`, { method: 'POST', body, headers })).json();
        assert.deepEqual(obs, { path: '/api/probe', method: 'POST', body, origin: null });
      }
    }
    const workflow = await serveFrozenUi({ root, viteModule, role: 'mobile', port: 0,
      gateway: origin, observability: origin, bankChatTarget: '/api/jiuwen/workflow-bank/chat' });
    servers.push(workflow);
    const base = `http://127.0.0.1:${workflow.httpServer.address().port}`;
    const body = '{"message":"查一下我的账户余额"}';
    const chat = await (await fetch(`${base}/api/bank/chat?sessionId=workflow`, { method: 'POST', body })).json();
    assert.deepEqual(chat, { path: '/api/jiuwen/workflow-bank/chat?sessionId=workflow', method: 'POST', body, origin: null });
    for (const path of ['/api/bank/chat/health', '/api/bank/chat-state', '/api/bank/accounts']) {
      assert.equal((await (await fetch(base + path)).json()).path, path);
    }
    assert.deepEqual((await readdir(root)).sort(), initialFiles);
    assert.equal(await readFile(index, 'utf8'), '<html>owned frozen build</html>');
    await assert.rejects(serveFrozenUi({ root, viteModule, role: 'unknown', port: 0 }), /CONFIGURATION/);
    await assert.rejects(serveFrozenUi({ root, viteModule, role: 'mobile', port: 0, gateway: 'http://example.invalid' }), /PROXY_CONFIGURATION/);
    await assert.rejects(serveFrozenUi({ root, viteModule, role: 'mobile', port: 0, bankChatTarget: '/other' }), /CHAT_TARGET_CONFIGURATION/);
    await assert.rejects(serveFrozenUi({ root, viteModule, role: 'observability', port: 0,
      bankChatTarget: '/api/jiuwen/workflow-bank/chat' }), /CHAT_TARGET_CONFIGURATION/);
    await assert.rejects(serveFrozenUi({ root, viteModule, role: 'mobile', port: 65536 }), /CONFIGURATION/);
  } finally {
    for (const server of servers) await server.close();
    upstream.closeAllConnections();
    await new Promise((done) => upstream.close(done));
    await chmod(index, 0o666);
    await rm(root, { recursive: true });
  }
});
