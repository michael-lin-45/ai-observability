'use strict';

const assert = require('node:assert/strict');
const endpoints = {
  dashboard: 'metrics/query/batch',
  catalog: 'metrics/query/batch',
  insight: 'ai/insights/v2/overview',
  session: 'sessions',
  trace: 'traces',
  logs: 'logs'
};
const defaults = {
  '手机银行-Spring AI': 'mbank-demo',
  '手机银行-openJiuwen': 'mobile-bank-jiuwen-java',
  '信用卡-惠享生活': 'credit-card-jiuwen-java'
};
module.exports = async function probe(p, base, pages = []) {
  const systems = process.env.SCOPE_SYSTEMS ? JSON.parse(process.env.SCOPE_SYSTEMS) : defaults;
  const all = Object.values(systems).sort();
  assert(all.length >= 2 && new Set(all).size === all.length, 'Provide distinct authorized systems');
  const pending = new Set(),
    seen = new WeakMap();
  let last = 0,
    data = [];
  p.on('request', r => {
    const u = new URL(r.url());
    if (!u.pathname.includes('/api/')) return;
    const body = JSON.parse(r.postData()?.startsWith('{') ? r.postData() : '{}');
    const row = {
      path: u.pathname,
      key: u.searchParams.get('systemKey') || body.systemKey || '-',
      n: body.metricIds?.length,
      t: Date.now()
    };
    seen.set(r, row);
    pending.add(r);
    last = row.t;
    data.push(row);
  });
  function finish(r, status, ended = Date.now()) {
    if (!pending.delete(r)) return;
    last = Math.max(last, ended);
    Object.assign(seen.get(r), {
      ms: ended - seen.get(r).t,
      status
    });
  }
  p.on('requestfinished', async r => {
    if (!pending.has(r)) return;
    const ended = Date.now();
    const response = await r.response(),
      row = seen.get(r);
    if (/(query\/batch|overview|sessions|traces|logs)$/.test(row.path)) {
      const body = await response.json().catch(() => ({}));
      row.scope = body.meta?.applied_systems ?? body.data?.appliedSystems ?? body.data?.applied_systems;
      row.systems = [...new Set((body.data?.content || []).map(x => x.systemKey ?? x.system_key).filter(Boolean))];
      if (row.n > 1) row.count = Object.keys(body.data || {}).length;
    }
    finish(r, response?.status(), ended);
  });
  p.on('requestfailed', r => finish(r, 'aborted'));
  const selector = p.getByTestId('system-scope-select');
  async function settle() {
    const start = Date.now();
    do {
      await p.waitForTimeout(100);
      assert(Date.now() - start < 60000, 'API timeout');
    } while (pending.size || Date.now() - last < 350);
  }
  for (const page of pages.length ? pages : Object.keys(endpoints)) {
    assert(Object.hasOwn(endpoints, page));
    await p.goto(base + '/' + page, {
      waitUntil: 'domcontentloaded'
    });
    await selector.waitFor();
    await p.waitForTimeout(600);
    await settle();
    for (const [label, key] of Object.entries({
      ...systems,
      '全部授权系统': '-'
    })) {
      await selector.click();
      const option = p.locator('.ant-select-item-option-content').filter({
        hasText: label
      });
      await option.first().waitFor();
      assert.equal(await option.count(), 1, 'Ambiguous scope label');
      data = [];
      const t = Date.now();
      await option.click({
        timeout: 4000
      });
      await settle();
      const expected = key === '-' ? all : [key];
      const main = data.filter(r => r.path === '/api/v1/' + endpoints[page] && (!r.n || r.n > 1));
      assert(main.length > 0, page + ' missing primary request');
      assert(data.filter(r => r.path === '/api/v1/metrics/catalog').length <= 1, 'Duplicate metric catalog');
      for (const r of data.filter(r => r.path.endsWith('/query/batch') && r.status === 200)) {
        assert.deepEqual([...(r.scope ?? [])].sort(), expected, page + ' inconsistent secondary query');
      }
      for (const r of main) {
        assert.equal(r.key, key);
        assert.equal(r.status, 200);
        assert.deepEqual([...(r.scope ?? [])].sort(), expected, page + ' applied scope');
        assert(r.systems.every(k => expected.includes(k)), page + ' foreign system row');
        if (r.n) assert.equal(r.count, r.n, page + ' missing metrics');
      }
      assert((await selector.innerText()).includes(label), page + ' wrong selection');
      assert(!(await p.locator('.ant-alert-error:visible').count()), page + ' error banner');
      console.log(JSON.stringify({
        page,
        label,
        ms: last - t,
        requests: data.map(r => [r.path, r.key, r.n, r.t - t, r.ms, r.status, r.scope])
      }));
    }
  }
};
if (require.main === module) {
  const {
    chromium
  } = require(process.env.PW_CORE || '../../observability/frontend/node_modules/playwright-core');
  const base = process.env.OBS_UI_URL;
  assert(['127.0.0.1', 'localhost'].includes(new URL(base).hostname));
  (async () => {
    const browser = await chromium.launch();
    try {
      const p = await browser.newPage({
        locale: 'zh-CN',
        viewport: {
          width: 1536,
          height: 940
        }
      });
      await p.goto(base + '/login');
      await p.locator('#login-username').fill(process.env.OBS_UI_USER);
      await p.locator('#login-password').fill(process.env.OBS_UI_PASSWORD);
      await p.locator('#login-password').press('Enter');
      await p.waitForURL(u => u.pathname != '/login');
      await module.exports(p, base, process.argv.slice(2));
    } finally {
      await browser.close();
    }
  })().catch(e => {
    console.error(e.message);
    process.exitCode = 1;
  });
}
