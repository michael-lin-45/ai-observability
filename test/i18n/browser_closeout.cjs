/* Real built apps only. UI subgates do not sign model/telemetry contracts. */
const fs = require('node:fs');
const path = require('node:path');
const assert = require('node:assert/strict');
const { chromium } = require(path.resolve(__dirname, '../../observability/frontend/node_modules/playwright'));
const args = Object.fromEntries(process.argv.slice(2).map((v, i, a) => v.startsWith('--') ? [v.slice(2), a[i + 1]] : []).filter(v => v.length));
if (!args.base || !args.out || !args.case) throw new Error('--base --out --case required');
fs.mkdirSync(args.out, { recursive: false });
const result = { case: args.case, base: args.base, started: new Date().toISOString(), status: 'FAIL', observations: [] };
async function snapshot(page) {
  return page.evaluate(() => ({ href: location.href, lang: document.documentElement.lang,
    bank: localStorage.getItem('bank.locale'), obs: localStorage.getItem('obs.locale'),
    focus: document.activeElement?.outerHTML?.slice(0, 500) }));
}
async function main() {
  const browser = await chromium.launch({ headless: true });
  const context = await browser.newContext({ locale: 'en-US' });
  const page = await context.newPage();
  try {
    if (args.case === 'focus') {
      await page.goto(args.base + '/?lang=en-US');
      const trigger = page.getByRole('button', { name: 'Change language', exact: true });
      await trigger.focus();
      await page.keyboard.press('Enter');
      await page.getByText('中文', { exact: true }).waitFor();
      result.observations.push(await snapshot(page));
      await page.keyboard.press('Escape');
      assert.equal(await trigger.getAttribute('aria-expanded'), 'false', 'Escape must close language menu');
      assert.equal(await trigger.evaluate(el => document.activeElement === el), true, 'Escape must restore trigger focus');
      await page.keyboard.press('Enter');
      const selected = page.getByRole('menuitemradio', { name: 'English', exact: true });
      await selected.waitFor();
      assert.equal(await selected.evaluate(el => document.activeElement === el), true, 'Open focuses current selection');
      await page.keyboard.press('ArrowDown');
      const chinese = page.getByRole('menuitemradio', { name: '中文', exact: true });
      assert.equal(await chinese.evaluate(el => document.activeElement === el), true, 'Arrow wraps to next language');
      await page.keyboard.press('Enter');
      assert.equal(await page.locator('html').getAttribute('lang'), 'zh-CN');
      const zhTrigger = page.getByRole('button', { name: '切换语言', exact: true });
      assert.equal(await zhTrigger.evaluate(el => document.activeElement === el), true, 'Selection restores trigger focus');
      result.observations.push(await snapshot(page));
      await page.keyboard.press('Enter');
      await page.keyboard.press('Tab');
      assert.equal(await zhTrigger.getAttribute('aria-expanded'), 'false', 'Tab closes menu and keeps natural navigation');
    } else if (args.case === 'namespace') {
      const obs = await context.newPage();
      for (const [bankLocale, obsLocale] of [['zh-CN', 'en-US'], ['en-US', 'zh-CN']]) {
        await page.goto(args.base + '/?lang=' + bankLocale);
        await obs.goto(args.base + '/obs/dashboard?lang=' + obsLocale);
        await page.waitForFunction(l => localStorage.getItem('bank.locale') === l && document.documentElement.lang === l, bankLocale);
        await obs.waitForFunction(l => localStorage.getItem('obs.locale') === l && document.documentElement.lang === l, obsLocale);
        await page.reload(); await obs.reload();
        const bank = await snapshot(page), observation = await snapshot(obs);
        assert.equal(new URL(bank.href).origin, new URL(observation.href).origin);
        assert.equal(bank.lang, bankLocale); assert.equal(observation.lang, obsLocale);
        assert.equal(bank.bank, bankLocale); assert.equal(bank.obs, obsLocale);
        assert.equal(observation.bank, bankLocale); assert.equal(observation.obs, obsLocale);
        result.observations.push({ bank, observation });
      }
    } else if (args.case === 'deep-links') {
      const settingsResponse = await context.request.get(args.base + '/api/v1/settings');
      assert.equal(settingsResponse.ok(), true, 'Real backend settings required');
      const settings = await settingsResponse.json();
      const enabled = (settings.data ?? settings).aiInsightsEnabled;
      assert.equal(typeof enabled, 'boolean', 'No assumed feature state');
      assert.equal(enabled, args.insights === 'on', 'Expected feature branch must match actual settings');
      result.settings = settings;
      const paths = ['dashboard', 'session', 'trace', 'insight', 'catalog', 'logs', 'alerts', 'display-config', 'metric-dictionary', 'settings'];
      const pageErrors = [];
      const apiErrors = [];
      const assets = [];
      page.on('pageerror', error => pageErrors.push(error.message));
      page.on('response', response => { if (response.url().includes('/obs/assets/')) assets.push({ url: response.url(), status: response.status() }); });
      page.on('response', response => { if (response.url().includes('/api/') && response.status() >= 400) apiErrors.push({ url: response.url(), status: response.status() }); });
      for (const route of paths) {
        const expected = '/obs/' + (route === 'insight' && !enabled ? 'dashboard' : route);
        const url = args.base + '/obs/' + route + '?lang=en-US&closeout=deep-link';
        for (const reload of [false, true]) {
          if (reload) await page.reload(); else await page.goto(url);
          await page.waitForURL(u => u.pathname === expected);
          await page.waitForFunction(() => document.documentElement.lang === 'en-US' && localStorage.getItem('obs.locale') === 'en-US');
          await page.locator('main').waitFor();
          await page.waitForFunction(() => (document.querySelector('main')?.innerText?.trim().length ?? 0) > 20);
          const state = await snapshot(page);
          assert.equal(new URL(state.href).pathname, expected, 'Refresh must preserve expected branch');
          if (!(route === 'insight' && !enabled)) assert.equal(new URL(state.href).searchParams.get('closeout'), 'deep-link');
          result.observations.push({ route, reload, expected, state, mainText: (await page.locator('main').innerText()).slice(0, 1200) });
        }
      }
      assert.deepEqual(pageErrors, [], 'No hidden render exceptions');
      result.apiErrors = apiErrors;
      assert.deepEqual(apiErrors, [], 'Route-only navigation cannot hide failed real API requests');
      assert.ok(assets.length > 0, 'Must exercise actual /obs/ build assets');
      assert.ok(assets.every(asset => asset.status === 200), 'All fetched /obs/ assets must load');
      result.assets = assets;
    } else {
      throw new Error('Unknown case');
    }
    result.status = 'PASS';
  } catch (error) {
    result.error = String(error.message);
    result.observations.push(await snapshot(page).catch(() => ({})));
    await page.screenshot({ path: path.join(args.out, 'failure.png'), fullPage: true }).catch(() => {});
    throw error;
  } finally {
    result.ended = new Date().toISOString();
    fs.writeFileSync(path.join(args.out, 'result.json'), JSON.stringify(result, null, 2));
    await browser.close();
  }
}
main().then(() => console.log(args.case + ' PASS'), error => { console.error(error.message); process.exitCode = 1; });
