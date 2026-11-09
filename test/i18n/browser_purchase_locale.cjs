/* 购买追问文案跟随 turn locale（D-54）。
   英文模式 `buy wealth`、中文模式 `买理财` 各走一次，断言：
   1) 追问问句与 turn locale 一致（英文无 CJK、中文为中文）；
   2) 问句下方「回复提示」也跟随 locale（英文 = Reply in the message box below，中文 = 直接在下方输入框回复即可）。
   只读 UI 可见文本，不判业务结果。 */
const fs = require('node:fs');
const path = require('node:path');
const assert = require('node:assert/strict');
const { chromium } = require(path.resolve(__dirname, '../../observability/frontend/node_modules/playwright'));
const args = Object.fromEntries(process.argv.slice(2).map((v, i, a) => v.startsWith('--') ? [v.slice(2), a[i + 1]] : []).filter(v => v.length));
if (!args.base || !args.out || !args.query) throw new Error('--base --out --query required');
fs.mkdirSync(args.out, { recursive: true });
const locale = args.locale || 'en-US';
const hintExpected = locale === 'en-US' ? 'Reply in the message box below' : '直接在下方输入框回复即可';
const cjk = /[\u4e00-\u9fff]/;
const result = {
  probeSha256: require('node:crypto').createHash('sha256').update(fs.readFileSync(__filename)).digest('hex'),
  base: args.base, locale, query: args.query, status: 'FAIL', posts: []
};
let page;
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
  await page.goto(`${args.base}/?lang=${locale}`, { waitUntil: 'domcontentloaded' });
  await page.evaluate(value => localStorage.setItem('bank.locale', value), locale);
  await page.goto(`${args.base}/?lang=${locale}`, { waitUntil: 'networkidle' });
  await waitIdle();

  const box = () => page.locator('textarea').first();
  await box().fill(args.query);
  const response = page.waitForResponse(res => res.url().includes('/api/bank/chat') && res.request().method() === 'POST', { timeout: 240000 });
  await box().press('Enter');
  await response;
  await waitIdle();
  await page.waitForTimeout(400);
  await page.screenshot({ path: path.join(args.out, `purchase-locale-${locale}.png`), fullPage: true }).catch(() => {});

  const body = await page.locator('body').innerText();
  result.bodyTail = body.slice(-2000);
  result.locale = locale;
  // 调试面板自身固定中文，不能拿整页 CJK 判文案语言；只比对这段追问的中英两版原文。
  const expectedQuestion = locale === 'en-US' ? 'Which fund would you like to buy?' : '请问您要购买哪只基金';
  const forbiddenQuestion = locale === 'en-US' ? '请问您要购买哪只基金' : 'Which fund would you like to buy?';
  result.questionExpected = expectedQuestion;
  result.questionPresent = body.includes(expectedQuestion);
  result.questionForbiddenPresent = body.includes(forbiddenQuestion);
  result.questionLocalized = result.questionPresent && !result.questionForbiddenPresent;
  result.hintExpected = hintExpected;
  result.hintVisible = body.includes(hintExpected);
  assert.equal(result.questionLocalized, true, `question not localized to ${locale}`);
  assert.equal(result.hintVisible, true, `reply hint not in ${locale}`);
  result.status = 'PASS';
  await browser.close();
  fs.writeFileSync(path.join(args.out, `purchase-locale-${locale}.json`), JSON.stringify(result, null, 2));
  console.log(JSON.stringify({ status: result.status, locale, posts: result.posts.map(p => p.message), hintVisible: result.hintVisible }, null, 2));
})().catch(async error => {
  result.error = String(error && error.stack || error);
  try { result.bodyTail = await page?.locator('body').innerText().catch(() => ''); } catch (_) {}
  try { fs.writeFileSync(path.join(args.out, `purchase-locale-${locale}.json`), JSON.stringify(result, null, 2)); } catch (_) {}
  console.error(result.error);
  process.exit(1);
});
