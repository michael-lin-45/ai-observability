import { test, expect } from '@playwright/test';
import fs from 'node:fs';

async function screenshot(page, name) {
  const path = test.info().outputPath(name);
  await page.screenshot({ path });
  await test.info().attach(name, { path, contentType: 'image/png' });
}

function evidence(name, value) {
  fs.writeFileSync(test.info().outputPath(name), JSON.stringify(value, null, 2));
}

// Real upstream frontend/gateway, no route/WS mocking. Separate from platform OTLP fixtures.
test('Native Jiuwenswarm original frontend connects to its real gateway', async ({ browser }) => {
  expect(process.env.JIUWEN_NATIVE_UI_URL, 'start isolated upstream app + original Vite frontend first').toBeTruthy();
  const context = await browser.newContext();
  const page = await context.newPage();
  const observed = { sent: [], received: [], pageErrors: [] };
  page.on('pageerror', (error) => observed.pageErrors.push(error.name));
  page.on('websocket', (socket) => {
    const namesOnly = (frame, list) => {
      try {
        const value = JSON.parse(String(frame.payload));
        list.push({ type: value.type, method: value.method, event: value.event, ok: value.ok });
      } catch { /* Do not persist raw WS/config payloads or credentials. */ }
    };
    socket.on('framesent', (frame) => namesOnly(frame, observed.sent));
    socket.on('framereceived', (frame) => namesOnly(frame, observed.received));
  });
  try {
    await page.goto(process.env.JIUWEN_NATIVE_UI_URL, { waitUntil: 'domcontentloaded' });
    await expect(page.getByTestId('chat-input')).toBeVisible({ timeout: 45000 });
    await expect.poll(() => observed.sent.map((frame) => frame.method)).toContain('config.get');
    await expect.poll(() => observed.received.some((frame) => frame.type === 'res' && frame.ok === true)).toBe(true);
    await expect(page.locator('.app-connection-toast')).toHaveCount(0);
    expect(observed.pageErrors).toEqual([]);
    await screenshot(page, 'native-swarm-connected.png');
    evidence('native-ws-methods.json', observed);
  } finally { await context.close(); }
});

test('Native Jiuwenswarm original UI completes a harmless turn using a loopback model dependency', async ({ browser, request }) => {
  expect(process.env.JIUWEN_NATIVE_UI_URL).toBeTruthy();
  expect(process.env.JIUWEN_LOCAL_MODEL_URL, 'only use the explicitly started local deterministic model').toBeTruthy();
  const health = await request.get(process.env.JIUWEN_LOCAL_MODEL_URL);
  expect(health.ok()).toBeTruthy();
  expect((await health.json()).fixture).toBe('native-local-model');
  const context = await browser.newContext(); const page = await context.newPage();
  let sent = false; let final = false; let sessionId = null;
  page.on('websocket', (socket) => {
    socket.on('framesent', (frame) => {
      try { sent ||= JSON.parse(String(frame.payload)).method === 'chat.send'; } catch { /* no raw payload */ }
    });
    socket.on('framereceived', (frame) => {
      try {
        const value = JSON.parse(String(frame.payload));
        // Upstream interface_deep emits empty chat.final boundaries after streamed deltas.
        // Assert the final event separately from the visible assistant text, not a fabricated final body.
        if (value.type === 'event' && value.event === 'chat.final' && value.payload?.session_id) {
          final = true; sessionId = value.payload.session_id;
        }
      } catch { /* no raw payload */ }
    });
  });
  try {
    await page.goto(process.env.JIUWEN_NATIVE_UI_URL, { waitUntil: 'domcontentloaded' });
    const editor = page.getByTestId('chat-input');
    await expect(editor).toBeVisible({ timeout: 45000 });
    await expect(page.locator('.app-connection-toast')).toHaveCount(0);
    await editor.fill('Please reply with the local verification phrase. Do not use tools or perform transactions.');
    await editor.press('Enter');
    await expect.poll(() => sent, { timeout: 15000 }).toBe(true);
    await expect(page.getByText('NATIVE_UI_OK', { exact: true })).toBeVisible({ timeout: 45000 });
    await expect.poll(() => final, { timeout: 10000 }).toBe(true);
    // A fresh workspace shows onboarding asynchronously. Complete its actual UI,
    // never remove/hide the overlay or modify a production model configuration.
    if (await page.locator('.model-setup-guide').count()) {
      await page.locator('[data-model-setup-guide-target="more"]').click();
      await page.locator('.model-setup-guide__text-button--primary').click();
      await expect(page.locator('.model-setup-guide')).toHaveCount(0);
      await page.locator('.icon-rail-nav-item').filter({ hasText: /^(工作|Work)$/ }).click();
      await expect(page.getByText('NATIVE_UI_OK', { exact: true })).toBeVisible();
    }
    await expect(page.locator('.model-setup-guide')).toHaveCount(0);
    await screenshot(page, 'native-swarm-local-model-turn.png');
    evidence('native-turn-boundary.json', { kind: 'native-app-local-model', sessionId, chatSend: sent, chatFinal: final, bankReceipt: false, platformExportVerified: false });
  } finally { await context.close(); }
});
