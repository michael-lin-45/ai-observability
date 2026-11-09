/* UI-only gate: real built bank UI drives a 519066 purchase to a receipt.
   The backend purchase contract (single submit + amount oracle) is judged by
   probe scripts; this file only proves the UI can carry the code through the
   card flow and render the receipt. */
const fs = require('node:fs');
const path = require('node:path');
const assert = require('node:assert/strict');
const { chromium } = require(path.resolve(__dirname, '../../observability/frontend/node_modules/playwright'));
const args = Object.fromEntries(process.argv.slice(2).map((v, i, a) => v.startsWith('--') ? [v.slice(2), a[i + 1]] : []).filter(v => v.length));
if (!args.base || !args.out) throw new Error('--base --out required');
fs.mkdirSync(args.out, { recursive: false });
const locale = args.locale || 'en-US';
const product = args.product || '519066';
const english = locale === 'en-US';
const useAmountForm = args.entry === 'amount-form';
const directPurchase = args.entry === 'purchase-request' || useAmountForm;
const copy = english
  ? { query: 'Show me the details of fund', purchase: 'I want to buy fund', buy: 'Buy', confirm: 'Confirm and submit',
      amount: 'Custom amount', submitAmount: 'Confirm amount', askAmount: /How much would you like to invest\?/i,
      receipt: 'Transaction receipt', status: 'Accepted', currency: /CNY\s*10,?000(?:\.0+)?/ }
  : { query: '请解读基金', purchase: '我要购买基金', buy: '买入', confirm: '确认无误，提交',
      amount: '自定义金额', submitAmount: '确认金额', askAmount: /请问您要购买多少金额/,
      receipt: '交易回执', status: '已受理', currency: /(?:10,?000(?:\.0+)?\s*元|[¥￥]\s*10,?000(?:\.0+)?)/ };
const orderIdPattern = /\bORD-[0-9a-z-]+\b/i;
const result = {
  probeSha256: require('node:crypto').createHash('sha256').update(fs.readFileSync(__filename)).digest('hex'),
  base: args.base, locale, product, entry: args.entry || 'product-card',
  status: 'FAIL', posts: [], steps: []
};
let page;
const exchanges = [];

const waitIdle = () => page.waitForFunction(() => {
  const node = document.querySelector('textarea');
  return node && !node.disabled && !node.readOnly;
}, null, { timeout: 240000, polling: 500 });

(async () => {
  const browser = await chromium.launch({ headless: true });
  const context = await browser.newContext({ locale });
  page = await context.newPage();
  page.on('request', request => {
    if (request.method() !== 'POST' || !request.url().includes('/api/bank/chat')) return;
    result.posts.push(request.postDataJSON());
  });
  page.on('response', response => {
    const request = response.request();
    if (request.method() !== 'POST' || !request.url().includes('/api/bank/chat')) return;
    const { turnId } = request.postDataJSON();
    exchanges.push(response.text().then(
      body => ({ turnId, status: response.status(), body }),
      error => ({ turnId, status: response.status(), error: String(error) })
    ));
  });
  await page.goto(`${args.base}/?lang=${locale}`, { waitUntil: 'domcontentloaded' });
  await page.evaluate(value => localStorage.setItem('bank.locale', value), locale);
  await page.goto(`${args.base}/?lang=${locale}`, { waitUntil: 'networkidle' });

  const box = () => page.locator('textarea').first();
  await waitIdle();
  await box().fill(`${directPurchase ? copy.purchase : copy.query} ${product}`);
  const firstResponse = page.waitForResponse(res => res.url().includes('/api/bank/chat') && res.request().method() === 'POST', { timeout: 240000 });
  await box().press('Enter');
  await firstResponse;
  await waitIdle();

  if (!directPurchase) {
    const buy = page.locator('[data-result-card]').filter({ hasText: product })
      .getByRole('button', { name: copy.buy, exact: true }).first();
    await buy.waitFor({ timeout: 90000 });
    await page.screenshot({ path: path.join(args.out, 'product-buy.png') });
    await buy.click();
    result.steps.push('Buy clicked');
  }
  await waitIdle();

  if (directPurchase) {
    await page.getByText(copy.askAmount).first().waitFor({ timeout: 90000 });
    result.amountFormVisible = await page.getByLabel(copy.amount, { exact: true }).first().isVisible();
    if (useAmountForm) {
      result.amountPresets = [];
      for (const label of ['¥100', '¥200', '¥500', '¥1,000']) {
        const preset = page.getByRole('button')
          .filter({ has: page.getByText(label, { exact: true }) }).first();
        await preset.waitFor({ timeout: 15000 });
        assert.ok(await preset.isEnabled(), `Amount preset ${label} is disabled`);
        result.amountPresets.push(label);
      }
      await page.screenshot({ path: path.join(args.out, 'purchase-amount.png') });
      await page.getByLabel(copy.amount, { exact: true }).fill('10000');
      await page.getByRole('button', { name: copy.submitAmount, exact: true }).click();
      result.steps.push('custom amount 10,000 submitted');
    } else {
      await box().fill(english ? 'CNY 10000' : '10000元');
      await box().press('Enter');
      result.steps.push('amount 10,000 sent in chat');
    }
  } else {
    const amount = page.getByText(/^10,000$|^¥10,000$|^CNY 10,000$/).first();
    await amount.waitFor({ timeout: 90000 });
    await amount.click();
    result.steps.push('amount 10,000 clicked');
  }
  await waitIdle();

  const debit = page.getByText(/\*\*\*\*1234/).first();
  await debit.waitFor({ timeout: 90000 });
  await debit.click();
  result.steps.push('debit account clicked');
  await waitIdle();

  // 确认卡不是回执：必须再点「Confirm and submit」并等到受理结果。
  const confirm = page.getByText(copy.confirm, { exact: true }).first();
  await confirm.waitFor({ timeout: 90000 });
  const previewText = await page.locator('body').innerText();
  assert.ok(!orderIdPattern.test(previewText), 'Order ID appeared before confirmation');
  await confirm.click();
  result.steps.push('confirm and submit clicked');
  await page.getByText(copy.receipt, { exact: true }).first().waitFor({ timeout: 240000 });
  await waitIdle();

  const finalText = await page.locator('body').innerText();
  result.receiptText = finalText.slice(0, 3000);
  const receiptStart = finalText.indexOf(copy.receipt);
  const receiptEnd = finalText.indexOf('↓ Latest', receiptStart);
  result.visibleReceipt = finalText.slice(receiptStart, receiptEnd < 0 ? undefined : receiptEnd);
  result.hanInEnglishUi = english ? (result.visibleReceipt.match(/\p{Script=Han}/gu) || []).join('') : '';
  if (directPurchase) {
    assert.ok(result.posts[0].message.includes(product), 'Purchase request did not send the fund code');
  } else {
    assert.equal(result.posts[1].code, product, 'UI did not carry the product code from the card');
  }
  assert.equal(result.posts.filter(post => post.locale === locale).length, result.posts.length, 'UI locale drifted');
  assert.match(result.posts[1].message, /10000|10,000/, 'Purchase amount parameter missing');
  assert.ok(!/CNY\s*CNY/i.test(result.posts[1].message), 'Duplicate CNY currency in the UI purchase parameter');
  assert.match(result.visibleReceipt, orderIdPattern, 'Purchase receipt missing order ID');
  assert.match(result.visibleReceipt, copy.currency, 'Purchase receipt missing expected amount and currency');
  assert.ok(result.visibleReceipt.includes('****1234') && result.visibleReceipt.includes(copy.status),
    'Purchase receipt missing debit account or acceptance status');
  assert.equal(result.hanInEnglishUi, '', 'English receipt contains Chinese');
  result.orderId = result.visibleReceipt.match(orderIdPattern)[0];
  result.lastTurnId = result.posts.at(-1).turnId;
  const sse = await Promise.all(exchanges);
  fs.writeFileSync(path.join(args.out, 'purchase-sse.json'), JSON.stringify(sse, null, 2));
  const receiptResponse = sse.find(entry => entry.turnId === result.lastTurnId);
  assert.ok(receiptResponse?.status === 200 && receiptResponse.body?.includes(result.orderId)
    && receiptResponse.body.includes('ACCEPTED'), 'Receipt identity or status differs from the SSE response');
  result.status = 'PASS';
  await browser.close();
  fs.writeFileSync(path.join(args.out, 'ui-purchase-chain.json'), JSON.stringify(result, null, 2));
  console.log(JSON.stringify({ status: result.status, posts: result.posts.map(post => post.message) }, null, 2));
})().catch(async error => {
  result.error = String(error && error.stack || error);
  try {
    result.bodyTail = await page?.locator('body').innerText().catch(() => '');
    fs.writeFileSync(path.join(args.out, 'ui-purchase-chain.json'), JSON.stringify(result, null, 2));
  } catch (_) {}
  console.error(result.error);
  process.exit(1);
});
