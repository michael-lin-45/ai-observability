// Optional smoke check for DifyNativeRunHttpTest. Static assets come from the
// actual production build. All API and auth requests reach the live test server.
import { chromium } from 'playwright';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const { DIFY_TEST_URL: base,
  DIFY_TEST_TRACE: trace, DIFY_TEST_OUTPUT: out } = process.env;
assert.match(base, /^http:\/\/127\.0\.0\.1:\d+$/);
assert.match(trace, /^[0-9a-f]{32}$/);
const dist = process.env.DIFY_TEST_DIST
  ? path.resolve(process.env.DIFY_TEST_DIST) + path.sep
  : fileURLToPath(new URL('../dist/', import.meta.url));
const browser = await chromium.launch({ headless: true });
const page = await browser.newPage({ viewport: { width: 1680, height: 980 }, locale: 'zh-CN' });
const shot = name => page.screenshot({ path: path.join(out, name + '.png') });
const errors = [];
page.on('pageerror', err => errors.push(err.name));
page.on('response', resp => {
  if (resp.status() >= 400) console.log('HTTP', resp.status(), new URL(resp.url()).pathname);
});
await page.route('**/*', route => {
  const url = new URL(route.request().url());
  if (url.origin !== base) return route.abort();
  if (url.pathname.startsWith('/api/')) return route.continue();
  if (route.request().isNavigationRequest()) return route.fulfill({ path: path.join(dist, 'index.html') });
  const file = path.resolve(dist, '.' + url.pathname);
  if (file.startsWith(dist) && fs.existsSync(file) && fs.statSync(file).isFile()) return route.fulfill({ path: file });
  return route.continue();
});
try {
  await page.goto(base + '/login');
  await page.locator('input[type="text"], input[name="username"]').first().fill('dflink2-viewer');
  await page.locator('input[type="password"]').first().fill(process.env.DIFY_TEST_VIEWER_PASSWORD);
  await page.getByRole('button', { name: /登\s*录|Sign in|Log in/i }).first().click();
  await page.waitForURL(url => !url.pathname.includes('login'));
  await page.goto(base + '/trace');
  const row = page.locator('tr', { hasText: trace.slice(0, 12) }).first();
  await row.waitFor();
  const summary = await row.innerText();
  assert.doesNotMatch(summary, /未识别|Unrecognized|Unavailable/i);
  assert.match(summary, /成功|Succeeded|Success/i);
  await shot('list');
  await row.getByTestId('trace-open-detail').click();
  await page.getByTestId('tvd-span-count').waitFor();
  await page.getByTestId('tvd-tab-mt').waitFor();
  await page.locator('.tvd-row').filter({ hasText: /代码|Code/i }).first().waitFor();
  await shot('tree');
  await page.locator('#tvd-bizfilter').click();
  await page.getByText(/Dify (Redis|SQL|HTTP)/).first().waitFor();
  assert.doesNotMatch(await page.locator('body').innerText(), /unnamed span|未命名 span|类型未识别/i);
  await shot('all-spans');
  await page.getByText(/^(Execution view|运行视图|执行视图|动态路径图)$/i).first().click();
  const nodes = page.locator('.g-node');
  await nodes.first().waitFor();
  const labels = await nodes.allTextContents();
  console.log('node labels', JSON.stringify(labels));
  // The canvas renders the start and end roles as boundary pills.
  assert.equal(labels.length, 3);
  await page.getByText('START', { exact: true }).first().waitFor();
  await page.getByText('END', { exact: true }).first().waitFor();
  assert.doesNotMatch(labels.join(' '), /已观测执行|Observed runs|unnamed span|类型未识别/i);
  assert.match(labels.join(' '), /代码|Code/i);
  assert.match(labels.join(' '), /模板|Template/i);
  await shot('graph');
  await nodes.filter({ hasText: /代码|Code/i }).first().click();
  await page.getByText(/定位到瀑布图|在瀑布图?中定位|Locate in waterfall/i).first().waitFor();
  await shot('drilldown');
  assert.deepEqual(errors, []);
  console.log('PASS');
} catch (error) {
  await shot('failed');
  console.log('location', new URL(page.url()).pathname, 'page errors', errors);
  throw error;
} finally {
  await browser.close();
}
