import fs from 'node:fs';
import path from 'node:path';
import { test, expect, absoluteAppUrl } from './auth.setup.mjs';

test('OJ-E2E-06: native reference survives narrow deep link, explicit filter and Trace return identity', async ({ page }) => {
  test.setTimeout(120000);
  const reference = JSON.parse(fs.readFileSync(path.join(process.env.JIUWEN_NATIVE_REFERENCE_DIR,
    'reconciliation-summary.json'), 'utf8'));
  expect(reference.systemKey).toBe('native-jiuwen');
  expect(reference.traceId).toMatch(/^[a-f0-9]{32}$/);
  const identity = new URLSearchParams({ sessionId: reference.sessionId, systemKey: reference.systemKey, producer: reference.producer });
  const history = [];
  const geometry = async name => {
    const result = await page.evaluate(() => ({ viewport: innerWidth, document: document.documentElement.scrollWidth, scrollX }));
    history.push({ name, url: page.url(), ...result });
    fs.writeFileSync(test.info().outputPath('navigation.json'), JSON.stringify({ reference, history }, null, 2));
    expect(result.document, name).toBeLessThanOrEqual(result.viewport);
    expect(result.scrollX, name).toBe(0);
    await page.screenshot({ path: test.info().outputPath(name+'.png'), fullPage: true });
  };
  await page.setViewportSize({ width: 900, height: 900 });
  await page.goto(absoluteAppUrl('/session?' + identity), { waitUntil: 'domcontentloaded' });
  const replay = page.getByRole('dialog', { name: '会话回放', exact: true });
  await expect(replay).toBeVisible();
  await expect(replay).toContainText('Producer ' + reference.producer);
  await geometry('session-deep-link');
  await replay.getByRole('button', { name: '查看本轮 Trace →', exact: true }).click();
  await expect(page.getByTestId('tvd-trace-id')).toHaveText(reference.traceId, { timeout: 30000 });
  let url = new URL(page.url());
  for (const [key, value] of Object.entries({ returnTo:'session',returnSessionId:reference.sessionId,
    returnSystemKey:reference.systemKey,returnProducer:reference.producer })) expect(url.searchParams.get(key),key).toBe(value);
  await geometry('trace-from-session');
  await page.getByTestId('tvd-close').click();
  await expect(replay).toBeVisible();
  url = new URL(page.url());
  expect(url.searchParams.get('sessionId')).toBe(reference.sessionId);
  expect(url.searchParams.has('restoreSessionId')).toBe(false);
  expect(url.searchParams.get('systemKey')).toBe(reference.systemKey);
  expect(url.searchParams.get('producer')).toBe(reference.producer);
  await geometry('session-return');
  // Open again from the restored origin; ESC must follow the same return path.
  await replay.getByRole('button', { name: '查看本轮 Trace →', exact: true }).click();
  await expect(page.getByTestId('tvd-trace-id')).toHaveText(reference.traceId);
  await page.keyboard.press('Escape');
  await expect(replay).toBeVisible();
  expect(new URL(page.url()).searchParams.get('systemKey')).toBe(reference.systemKey);
  await page.goto(absoluteAppUrl('/trace?'+new URLSearchParams({traceId:reference.traceId,systemKey:reference.systemKey})), {waitUntil:'domcontentloaded'});
  await expect(page.getByTestId('tvd-trace-id')).toHaveText(reference.traceId);
  await page.getByTestId('tvd-close').click();
  await expect(page.getByTestId('trace-drawer')).toHaveCount(0);
  expect(new URL(page.url()).pathname).toContain('/trace');
  await geometry('direct-trace-close');
  // A user-entered list filter is distinct from the transient deep-link filter.
  await page.getByPlaceholder('trace.id',{exact:true}).fill(reference.traceId);
  const filtered = page.waitForResponse(response => {
    const url = new URL(response.url());
    return url.pathname === '/api/v1/traces' && url.searchParams.get('traceId') === reference.traceId;
  });
  await page.getByRole('button',{name:'查询',exact:true}).click();
  expect((await filtered).status()).toBe(200);
  const row = page.getByRole('row').filter({hasText:reference.traceId});
  await expect(row).toHaveCount(1);
  await row.getByTestId('trace-open-detail').click();
  await expect(page.getByTestId('tvd-trace-id')).toHaveText(reference.traceId);
  await page.getByTestId('tvd-close').click();
  await expect(page.getByTestId('trace-drawer')).toHaveCount(0);
  await expect(page.getByPlaceholder('trace.id',{exact:true})).toHaveValue(reference.traceId);
  await expect(page.getByRole('row').filter({hasText:reference.traceId})).toHaveCount(1);
  await geometry('user-filter-preserved');
});
