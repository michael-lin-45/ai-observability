/* Observes real fetch responses through a clone, never routes/mocks a response. */
const fs = require('node:fs');
const path = require('node:path');
const assert = require('node:assert/strict');
const { chromium } = require(path.resolve(__dirname, '../../observability/frontend/node_modules/playwright'));
const args = Object.fromEntries(process.argv.slice(2).map((v, i, a) => v.startsWith('--') ? [v.slice(2), a[i + 1]] : []).filter(v => v.length));
if (!args.base || !args.out || !args.case) throw new Error('--base --out --case required');
fs.mkdirSync(args.out, { recursive: false });
const result = { probeSha256: require('node:crypto').createHash('sha256').update(fs.readFileSync(__filename)).digest('hex'), case: args.case, base: args.base, started: new Date().toISOString(), status: 'FAIL', pages: [] };
async function observe(context) {
  await context.addInitScript(() => {
    window.__turnProbe = [];
    const original = window.fetch.bind(window);
    window.fetch = async (...parameters) => {
      const url = String(parameters[0]);
      if (!url.includes('/api/bank/chat') || !parameters[1]?.body) return original(...parameters);
      const row = { url, request: JSON.parse(parameters[1].body), requestedAt: Date.now(), events: [], done: false };
      window.__turnProbe.push(row);
      const response = await original(...parameters);
      row.status = response.status;
      const copy = response.clone();
      (async () => {
        try {
          const reader = copy.body.getReader(), decoder = new TextDecoder();
          let pending = '';
          while (true) {
            const chunk = await reader.read();
            if (chunk.done) break;
            pending += decoder.decode(chunk.value, { stream: true });
            const lines = pending.split('\n'); pending = lines.pop();
            for (const line of lines) {
              if (!line.startsWith('data:')) continue;
              const value = line.slice(5).trim();
              if (value === '[DONE]') row.done = true;
              else if (value) row.events.push({ receivedAt: Date.now(), event: JSON.parse(value) });
            }
          }
          row.endedAt = Date.now();
        } catch (error) { row.observerError = error.name; }
      })();
      return response;
    };
  });
}
async function send(page, message) {
  const box = page.locator('textarea').first();
  await box.fill(message);
  const sendButton = page.getByRole('button', { name: /^(Send|发送)$/ }).last();
  await sendButton.click();
}
async function finish(page, count) {
  await page.waitForFunction(n => window.__turnProbe?.length >= n && window.__turnProbe[n - 1].endedAt, count, { timeout: 190000 });
  const rows = await page.evaluate(() => window.__turnProbe);
  const row = rows[count - 1];
  assert.equal(row.status, 200);
  assert.equal(row.observerError, undefined);
  assert.equal(row.done, true, 'Actual DONE frame required');
  assert.ok(row.events.some(r => r.event.type === 'COMPLETE'), 'Complete business turn required');
  assert.ok(!row.events.some(r => r.event.type === 'ERROR'), 'Server error is a failure, not a language pass');
  return rows;
}
function display(row) {
  return row.events.filter(r => ['CHUNK', 'COMPLETE', 'INTERRUPTED'].includes(r.event.type))
    .map(r => r.event.content ?? r.event.question ?? '').join('');
}
async function main() {
  const browser = await chromium.launch({ headless: true });
  const pages = [];
  try {
    if (args.case === 'sse-switch') {
      const context = await browser.newContext({ locale: 'en-US' }); await observe(context);
      const page = await context.newPage(); pages.push(page);
      const fromEnglish = args.from !== 'zh-CN';
      const originalLocale = fromEnglish ? 'en-US' : 'zh-CN';
      const nextLocale = fromEnglish ? 'zh-CN' : 'en-US';
      result.originalLocale = originalLocale;
      await page.goto(args.base + '/?lang=' + originalLocale);
      await send(page, fromEnglish ? 'Explain product 519066 in detail.' : '请详细解读产品519066。');
      await page.waitForFunction(() => window.__turnProbe?.[0]?.events.some(r => r.event.type === 'CHUNK' && r.event.content), null, { timeout: 190000 });
      const atFirstChunk = await page.evaluate(() => structuredClone(window.__turnProbe[0]));
      result.atFirstChunk = atFirstChunk;
      assert.ok(!atFirstChunk.events.some(r => r.event.type === 'COMPLETE' || r.event.type === 'ERROR'), 'Cannot switch after the turn has already ended');
      await page.getByRole('button', { name: fromEnglish ? 'Change language' : '切换语言', exact: true }).click();
      await page.getByRole('menuitemradio', { name: fromEnglish ? '中文' : 'English', exact: true }).click();
      result.toggledAt = await page.evaluate(() => Date.now());
      assert.ok(atFirstChunk.events.find(r => r.event.type === 'CHUNK' && r.event.content).receivedAt < result.toggledAt);
      let rows = await finish(page, 1);
      assert.equal(rows[0].request.locale, originalLocale);
      assert.equal(/[\u3400-\u9fff]/.test(display(rows[0])), !fromEnglish, 'Frozen display changed language');
      assert.ok(rows[0].events.find(r => r.event.type === 'COMPLETE').receivedAt > result.toggledAt, 'Switch must precede completion');
      await send(page, fromEnglish ? "What's my balance?" : '查看我的账户余额');
      rows = await finish(page, 2);
      assert.equal(rows[1].request.locale, nextLocale);
      assert.equal(/[\u3400-\u9fff]/.test(display(rows[1])), fromEnglish, 'Next turn did not follow UI selection');
      result.pages.push({ rows, locale: await page.locator('html').getAttribute('lang') });
    } else if (args.case === 'namespace-business') {
      const context = await browser.newContext({ locale: 'en-US' }); await observe(context);
      const bank = await context.newPage(), obs = await context.newPage(); pages.push(bank, obs);
      for (const [bankLocale, obsLocale] of [['zh-CN', 'en-US'], ['en-US', 'zh-CN']]) {
        await bank.goto(args.base + '/?lang=' + bankLocale);
        await obs.goto(args.base + '/obs/dashboard?lang=' + obsLocale);
        await bank.locator('textarea').first().waitFor(); await obs.locator('main').waitFor();
        assert.equal(new URL(bank.url()).origin, new URL(obs.url()).origin);
        const beforeCount = await bank.evaluate(() => window.__turnProbe.length);
        await send(bank, bankLocale === 'en-US' ? '查看我的账户余额' : "What's my balance?");
        const rows = await finish(bank, beforeCount + 1), row = rows[beforeCount];
        assert.equal(row.request.locale, bankLocale);
        const body = display(row);
        assert.equal(/[\u3400-\u9fff]/.test(body), bankLocale === 'zh-CN');
        assert.ok(body.includes('328,650') || body.includes('328650'), 'Must be actual account result');
        const saved = JSON.stringify(row.events);
        await obs.goto(args.base + '/obs/dashboard?lang=' + bankLocale);
        await obs.waitForFunction(l => document.documentElement.lang === l, bankLocale);
        const current = await bank.evaluate(() => window.__turnProbe);
        assert.equal(current.length, beforeCount + 1);
        assert.equal(JSON.stringify(current[beforeCount].events), saved);
        assert.equal(await bank.locator('html').getAttribute('lang'), bankLocale);
        await obs.goto(args.base + '/obs/dashboard?lang=' + obsLocale);
        await bank.reload(); await obs.reload();
        const stored = await bank.evaluate(() => ({ bank: localStorage.getItem('bank.locale'), obs: localStorage.getItem('obs.locale') }));
        assert.deepEqual(stored, { bank: bankLocale, obs: obsLocale });
        assert.equal(await bank.locator('html').getAttribute('lang'), bankLocale);
        assert.equal(await obs.locator('html').getAttribute('lang'), obsLocale);
        result.pages.push({ bankLocale, obsLocale, row, stored });
      }
    } else if (args.case === 'parallel') {
      const contexts = await Promise.all(['en-US', 'zh-CN'].map(locale => browser.newContext({ locale })));
      for (const context of contexts) { await observe(context); pages.push(await context.newPage()); }
      await Promise.all(pages.map((page, i) => page.goto(args.base + '/?lang=' + ['en-US', 'zh-CN'][i])));
      await Promise.all([send(pages[0], '你好，请简短介绍你能做什么。'), send(pages[1], 'Hello, briefly introduce what you can do.')]);
      let rounds = await Promise.all(pages.map(page => finish(page, 1)));
      for (let i = 0; i < pages.length; i++) assert.equal(rounds[i][0].request.locale, ['en-US', 'zh-CN'][i]);
      assert.ok(!/[\u3400-\u9fff]/.test(display(rounds[0][0])));
      assert.ok(/[\u3400-\u9fff]/.test(display(rounds[1][0])));
      await Promise.all([send(pages[0], '再简短说一下如何查看账户余额。'), send(pages[1], 'Briefly tell me how to check my balance.')]);
      rounds = await Promise.all(pages.map(page => finish(page, 2)));
      for (let i = 0; i < pages.length; i++) {
        assert.ok(rounds[i].every(row => row.request.locale === ['en-US', 'zh-CN'][i]));
        assert.equal(rounds[i][0].url, rounds[i][1].url, 'Continuation lost session identity');
        result.pages.push({ rows: rounds[i], locale: await pages[i].locator('html').getAttribute('lang') });
      }
      assert.notEqual(rounds[0][0].request.turnId, rounds[1][0].request.turnId);
      assert.notEqual(rounds[0][0].url, rounds[1][0].url, 'Two browser contexts share a bank session');
    } else throw new Error('Unknown case');
    result.status = 'PASS';
  } catch (error) {
    result.error = error.message;
    result.failureSnapshots = await Promise.all(pages.map(page => page.evaluate(() => window.__turnProbe).catch(() => null)));
    throw error;
  } finally {
    result.ended = new Date().toISOString();
    fs.writeFileSync(path.join(args.out, 'result.json'), JSON.stringify(result, null, 2));
    await browser.close();
  }
}
main().then(() => console.log(args.case + ' PASS'), error => { console.error(error.message); process.exitCode = 1; });
