/* 推荐问 → 产品类型选项卡 → 选具体枚举值 → 进入对应业务图（第一级必测路径，中英双语）。
   区别于自由输入：这里点的是推荐卡片/选项卡里的枚举值（如「理财」/「wealth」）。
   本脚本只证明 UI 能被真实后端带着走完这一跳：第二次请求后返回的是筛选结果（真实产品卡），
   而不是同一张选项卡再次弹出（0 字 INTERRUPTED 死循环）。
   断言口径：
   1) 第一次请求必须弹产品类型选项卡（含目标枚举值）；
   2) 点选后必须收到带产品代码的结果（WLB-WJ 等），且不再出现同一个追问卡；
   3) 记录两次 POST 原文与页面可见文本，作为证据。 */
const fs = require('node:fs');
const path = require('node:path');
const assert = require('node:assert/strict');
const { chromium } = require(path.resolve(__dirname, '../../observability/frontend/node_modules/playwright'));
const args = Object.fromEntries(process.argv.slice(2).map((v, i, a) => v.startsWith('--') ? [v.slice(2), a[i + 1]] : []).filter(v => v.length));
if (!args.base || !args.out || !args.query || !args.option) {
  throw new Error('--base --out --query --option required');
}
fs.mkdirSync(args.out, { recursive: true });
const locale = args.locale || 'zh-CN';
const result = {
  probeSha256: require('node:crypto').createHash('sha256').update(fs.readFileSync(__filename)).digest('hex'),
  base: args.base, locale, query: args.query, option: args.option, status: 'FAIL', posts: [], steps: []
};
let page;

const waitIdle = () => page.waitForFunction(() => {
  const node = document.querySelector('textarea');
  return node && !node.disabled && !node.readOnly;
}, null, { timeout: 240000, polling: 500 });

const chatResponse = () => page.waitForResponse(res => res.url().includes('/api/bank/chat') && res.request().method() === 'POST', { timeout: 240000 });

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
  const first = chatResponse();
  await box().press('Enter');
  const firstRes = await first;
  result.firstStatus = firstRes.status();
  await waitIdle();

  // 选项卡片与底部导航/调试面板都可能出现同一个枚举词（「理财」/「wealth」），
  // 必须先限定到 OptionPickerCard 的选项列表，否则会点到导航页签（只切页面、不发请求）。
  const optionButton = await page.evaluateHandle((opt) => {
    const norm = (s) => (s || '').replace(/\s+/g, ' ').trim();
    const inList = Array.from(document.querySelectorAll('button')).filter((b) => {
      const p = b.parentElement;
      return p && typeof p.className === 'string'
        && p.className.includes('flex flex-col gap-2') && p.className.includes('mt-3');
    });
    return inList.find((b) => {
      const rect = b.getBoundingClientRect();
      return rect.width > 0 && rect.height > 0
        && Array.from(b.querySelectorAll('div')).some((d) => norm(d.textContent) === opt);
    }) || null;
  }, args.option);
  const el = optionButton.asElement();
  assert.ok(el, `option "${args.option}" not found in the option picker list`);
  assert.equal(await page.evaluate((node) => !node.disabled, el), true, 'option button disabled');
  await page.screenshot({ path: path.join(args.out, `option-${locale}.png`), fullPage: true }).catch(() => {});
  result.steps.push(`option tab rendered: ${args.option}`);

  const second = chatResponse();
  await el.click();
  const secondRes = await second;
  result.secondStatus = secondRes.status();
  await waitIdle();
  // 等筛选结果真正落到页面（真实产品卡），避免只看“请求已返回”就提前判定。
  await page.waitForFunction(
    () => /WLB-WJ|JJ-HS300|HJ-JCJH|BX-ZE-SS/i.test(document.body.innerText),
    null, { timeout: 120000, polling: 500 }
  ).catch(() => {});
  await page.screenshot({ path: path.join(args.out, `after-${locale}.png`), fullPage: true }).catch(() => {});

  const body = await page.locator('body').innerText();
  result.bodyTail = body.slice(-2500);
  result.steps.push('option clicked');

  // 第一条追问仍留在会话历史里，不能用「整页是否出现该问句」判死循环。
  // 改为计数：只有再次弹出同一张产品类型卡时，问句才会在页面上出现第二次。
  const questionPhrase = locale === 'en-US'
    ? 'What products would you like to explore'
    : '您想了解哪方面的产品';
  result.questionPhraseCount = body.split(questionPhrase).length - 1;
  const repeatedQuestion = result.questionPhraseCount >= 2;
  result.repeatedQuestion = repeatedQuestion;
  result.hasResultCards = (await page.locator('[data-result-card]').count()) > 0;
  result.hasProductCode = /WLB-WJ|JJ-HS300|HJ-JCJH|BX-ZE-SS/i.test(body);
  result.postsText = result.posts.map(p => p.message);

  assert.equal(repeatedQuestion, false, 'same product-type question repeated (dead loop)');
  assert.ok(result.hasResultCards || result.hasProductCode, 'no result cards after selecting the option');
  assert.equal(result.posts.length, 2, 'option click did not send a second chat request');
  assert.equal(result.posts[1].message, args.option, 'second chat request did not carry the option value');
  result.status = 'PASS';
  await browser.close();
  fs.writeFileSync(path.join(args.out, `recommend-option-${locale}.json`), JSON.stringify(result, null, 2));
  console.log(JSON.stringify({ status: result.status, locale, posts: result.postsText, hasResultCards: result.hasResultCards, hasProductCode: result.hasProductCode }, null, 2));
})().catch(async error => {
  result.error = String(error && error.stack || error);
  try { result.bodyTail = await page?.locator('body').innerText().catch(() => ''); } catch (_) {}
  try { fs.writeFileSync(path.join(args.out, `recommend-option-${locale}.json`), JSON.stringify(result, null, 2)); } catch (_) {}
  console.error(result.error);
  process.exit(1);
});
