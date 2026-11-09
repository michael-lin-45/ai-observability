/* UI-only gate: verify the recommendation card's product code reaches the purchase turn parameters.
   Backend purchase contract is judged separately by probe_purchase_graph.py; this file does not submit a buy. */
const fs = require('node:fs');
const path = require('node:path');
const assert = require('node:assert/strict');
const { chromium } = require(path.resolve(__dirname, '../../observability/frontend/node_modules/playwright'));
const args = Object.fromEntries(process.argv.slice(2).map((v, i, a) => v.startsWith('--') ? [v.slice(2), a[i + 1]] : []).filter(v => v.length));
if (!args.base || !args.out) throw new Error('--base --out required');
fs.mkdirSync(args.out, { recursive: false });
const product = args.product || '519066';
const result = { probeSha256: require('node:crypto').createHash('sha256').update(fs.readFileSync(__filename)).digest('hex'), base: args.base, product, status: 'FAIL', posts: [], body: '' };

(async () => {
  const browser = await chromium.launch({ headless: true });
  const context = await browser.newContext({ locale: 'en-US' });
  const page = await context.newPage();
  page.on('request', request => {
    if (request.method() !== 'POST' || !request.url().includes('/api/bank/chat')) return;
    const body = request.postDataJSON();
    result.posts.push({ message: body?.message, code: body?.code, locale: body?.locale });
  });
  await page.goto(args.base + '/?lang=en-US', { waitUntil: 'domcontentloaded' });
  await page.evaluate(() => localStorage.setItem('bank.locale', 'en-US'));
  await page.goto(args.base + '/?lang=en-US', { waitUntil: 'networkidle' });
  const box = page.getByPlaceholder(/Message the AI banking assistant/i);
  await box.fill(`Show me the details of fund ${product}`);
  await box.press('Enter');
  await page.getByText(product, { exact: false }).first().waitFor({ timeout: 90000 });
  await page.getByRole('button', { name: 'Buy', exact: true }).first().click();
  await page.getByRole('button', { name: /10,000/, exact: false }).first().click();
  await page.waitForTimeout(20000);
  result.body = (await page.locator('body').innerText()).slice(0, 2000);
  const purchase = result.posts.find(post => post.code === product);
  assert.ok(purchase, 'UI did not send the recommendation code with the purchase turn');
  assert.equal(purchase.locale, 'en-US', 'UI locale drifted from the frozen en-US build');
  assert.match(purchase.message, /CNY\s*(?:10000|10,000)/, 'Purchase amount parameter missing');
  assert.ok(!/CNY\s*CNY/i.test(purchase.message), 'Duplicate CNY currency in the UI purchase parameter');
  result.status = 'PASS';
  await browser.close();
  fs.writeFileSync(path.join(args.out, 'ui-purchase-code.json'), JSON.stringify(result, null, 2));
  console.log(JSON.stringify({ status: result.status, product, purchase }, null, 2));
})().catch(async error => {
  result.error = String(error && error.stack || error);
  try { fs.writeFileSync(path.join(args.out, 'ui-purchase-code.json'), JSON.stringify(result, null, 2)); } catch (_) {}
  console.error(result.error);
  process.exit(1);
});
