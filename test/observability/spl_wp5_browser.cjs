// Run after the isolated admin has rotated its initial password.
const { chromium } = require('../../observability/frontend/node_modules/playwright')
const assert = require('node:assert/strict')
const fs = require('node:fs')
const path = require('node:path')

async function verify(mode, dir) {
  const { BASE, OBS_BOOTSTRAP_ADMIN_USERNAME, WP5_CURRENT, WP5_CHROME } = process.env
  assert.ok(['empty', 'registered'].includes(mode) && dir)
  assert.ok(BASE && OBS_BOOTSTRAP_ADMIN_USERNAME && WP5_CURRENT)
  assert.equal(new URL(BASE).hostname, '127.0.0.1')
  fs.mkdirSync(dir, { recursive: true })
  const browser = await chromium.launch({ headless: true, executablePath: WP5_CHROME })
  const errors = [], failed = [], requests = [], results = []
  const evidence = { results, errors, failed }
  try {
    const page = await browser.newPage({ viewport: { width: 1440, height: 900 }, locale: 'zh-CN' })
    page.setDefaultTimeout(25000)
    page.on('pageerror', error => errors.push(error.message))
    await page.goto(BASE + '/login')
    await page.locator('input[name=username]').fill(OBS_BOOTSTRAP_ADMIN_USERNAME)
    await page.locator('input[name=password]').fill(WP5_CURRENT)
    await page.locator('button[type=submit]').click()
    await page.waitForURL('**/dashboard**')
    page.on('response', response => {
      if (response.status() >= 400) failed.push([new URL(response.url()).pathname, response.status()])
    })
    page.on('request', request => {
      const url = new URL(request.url())
      if (url.pathname.startsWith('/api/')) requests.push(url.pathname)
    })
    const selector = page.getByTestId('system-scope-selector')
    await selector.waitFor()
    if (mode === 'registered') {
      await selector.locator('.ant-select-selector').click()
      await page.locator('.ant-select-item-option-content').filter({ hasText: 'customer-service-agent' }).first().click()
      await page.waitForTimeout(1800)
      evidence.selected = await selector.innerText()
      assert.ok(evidence.selected.includes('customer-service-agent'))
      await page.screenshot({ path: path.join(dir, 'connected.png') })
    } else {
      for (const lang of ['zh-CN', 'en-US']) {
        const title = lang === 'zh-CN' ? '暂未接入业务 Agent 系统' : 'No agent systems connected'
        for (const route of ['dashboard', 'insight', 'trace', 'session', 'catalog', 'settings']) {
          const start = requests.length
          await page.goto(BASE + '/' + route + '?lang=' + lang)
          const heading = page.locator('#first-system-title')
          await heading.waitFor()
          // Keep observing after first paint to catch repeated scope refreshes.
          await page.waitForTimeout(1300)
          assert.equal(await heading.innerText(), title)
          assert.equal(await selector.innerText(), title)
          assert.doesNotMatch(await page.locator('body').innerText(), /手机银行|mobile[- ]bank|页面渲染失败/i)
          assert.equal(new URL(page.url()).pathname, '/' + route)
          const calls = requests.slice(start)
          assert.ok(calls.filter(p => p.endsWith('/settings/systems')).length <= 2 && calls.length < 18)
          await page.screenshot({ path: path.join(dir, route + '-' + lang + '.png') })
          results.push({ route, lang, title, calls })
        }
      }
    }
    assert.deepEqual(errors, [])
    assert.deepEqual(failed, [])
  } finally {
    fs.writeFileSync(path.join(dir, 'ui.json'), JSON.stringify(evidence, null, 2))
    await browser.close()
  }
}

verify(...process.argv.slice(2)).catch(error => {
  console.error(error.message)
  process.exitCode = 1
})
