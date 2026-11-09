/* UI-only gate: real built bank UI drives the transfer flow end to end.
   Backend transfer contract is judged separately by probe_cross_lang_transfer.py;
   this file only proves the UI can carry the frozen en-US turn parameters and
   render the receipt card. The flow is card driven: one free-text intent, then
   recipient / amount option cards, then the confirm button. */
const fs = require('node:fs');
const path = require('node:path');
const assert = require('node:assert/strict');
const { chromium } = require(path.resolve(__dirname, '../../observability/frontend/node_modules/playwright'));
const args = Object.fromEntries(process.argv.slice(2).map((v, i, a) => v.startsWith('--') ? [v.slice(2), a[i + 1]] : []).filter(v => v.length));
if (!args.base || !args.out) throw new Error('--base --out required');
fs.mkdirSync(args.out, { recursive: false });
const locale = args.locale || 'en-US';
const intent = args.intent || 'I want to transfer money';
const recipient = args.recipient || 'Tom';
const amount = args.amount || 'CNY 500';
const result = {
  probeSha256: require('node:crypto').createHash('sha256').update(fs.readFileSync(__filename)).digest('hex'),
  base: args.base, locale, intent, recipient, amount, status: 'FAIL', posts: [], steps: []
};

const waitIdle = page => page.waitForFunction(() => {
  const node = document.querySelector('textarea');
  return node && !node.disabled && !node.readOnly;
}, null, { timeout: 240000, polling: 500 });

let page;

(async () => {
  const browser = await chromium.launch({ headless: true });
  const context = await browser.newContext({ locale });
  page = await context.newPage();
  page.on('request', request => {
    if (request.method() !== 'POST' || !request.url().includes('/api/bank/chat')) return;
    result.posts.push(request.postDataJSON());
  });
  await page.goto(`${args.base}/?lang=${locale}`, { waitUntil: 'domcontentloaded' });
  await page.evaluate(value => localStorage.setItem('bank.locale', value), locale);
  await page.goto(`${args.base}/?lang=${locale}`, { waitUntil: 'networkidle' });

  const box = () => page.locator('textarea').first();
  await waitIdle(page);
  await box().fill(intent);
  const firstResponse = page.waitForResponse(res => res.url().includes('/api/bank/chat') && res.request().method() === 'POST', { timeout: 240000 });
  await box().press('Enter');
  await firstResponse;
  await waitIdle(page);

  // 选项卡的可访问名是「序号 + 名称」，用可见文本定位更稳。
  const recipientOption = page.getByText(recipient, { exact: true }).first();
  await recipientOption.waitFor({ timeout: 60000 });
  await recipientOption.click();
  result.steps.push('recipient card: ' + recipient);
  await waitIdle(page);

  const amountOption = page.getByText(amount, { exact: true }).first();
  await amountOption.waitFor({ timeout: 60000 });
  await amountOption.click();
  result.steps.push('amount card: ' + amount);
  await waitIdle(page);

  const confirm = page.getByText(/Confirm transfer|确认转账/i).first();
  await confirm.waitFor({ timeout: 60000 });
  await confirm.click();
  result.steps.push('confirm clicked');
  await page.waitForFunction(() => /TXN\s*[0-9A-Z]+/i.test(document.body.innerText), null, { timeout: 240000, polling: 1000 });

  const finalText = await page.locator('body').innerText();
  result.receipts = [finalText.slice(0, 3000)];
  // 收据只取 assistant 回执行，避免把卡片上的「CNY」标签也算进来。
  const receipt = (finalText.match(/Transfer complete\.[\s\S]*?Transaction ID:\s*TXN\w+/i) || [])[0] || '';
  result.receipt = receipt;
  result.hanInEnglishUi = (finalText.match(/[^\x00-\x7f]/g) || []).join('').slice(0, 200);
  assert.ok(result.posts.length >= 2, 'UI did not send the transfer turns to the backend');
  assert.equal(result.posts.filter(post => post.locale === locale).length, result.posts.length, 'UI locale drifted');
  assert.match(finalText, /TXN\s*[0-9A-Z]+/i, 'Receipt id missing from the UI receipt card');
  assert.match(receipt.replace(/,/g, ''), /(?<![\d.])500(?:\.0+)?(?![\d])/, 'Receipt amount 500 not shown');
  assert.ok(!/CNY\s*CNY/i.test(receipt), 'Duplicate CNY currency in the UI receipt');
  result.status = 'PASS';
  await browser.close();
  fs.writeFileSync(path.join(args.out, 'ui-transfer-chain.json'), JSON.stringify(result, null, 2));
  console.log(JSON.stringify({ status: result.status, posts: result.posts.map(post => post.message) }, null, 2));
})().catch(async error => {
  result.error = String(error && error.stack || error);
  try {
    result.bodyTail = await page?.locator('body').innerText().catch(() => '');
    fs.writeFileSync(path.join(args.out, 'ui-transfer-chain.json'), JSON.stringify(result, null, 2));
  } catch (_) {}
  console.error(result.error);
  process.exit(1);
});
