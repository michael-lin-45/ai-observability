// Browser regression for a signed card rendered without optional search metadata.
const { chromium } = require('../../observability/frontend/node_modules/playwright')
const path = require('node:path')
const assert = require('node:assert/strict')
const ui = path.resolve(process.argv[2] || 'demo/mobile-bank-ui')
const { buildSync } = require(path.join(ui, 'node_modules/esbuild'))
const { outputFiles } = buildSync({
  stdin: { loader: 'tsx', resolveDir: ui, contents: `
    import { createRoot } from 'react-dom/client'
    import { ProductCardList } from './src/components/cards/ProductCardList'
    import { I18nProvider } from './src/lib/i18n'
    const product = { name:'稳利宝稳健版', code:'WLB-WJ', interaction:'OBS_INTERACTION_BINDING_V2.fixture' }
    createRoot(document.getElementById('app')).render(
      <I18nProvider><ProductCardList products={[product]} /></I18nProvider>)
  ` },
  define: { 'import.meta.env': '{}', 'process.env.NODE_ENV': '"production"' },
  bundle: true, jsx: 'automatic', write: false,
})
async function main () {
  const browser = await chromium.launch({ channel: 'chrome', headless: true })
  try {
    const page = await browser.newPage()
    const calls = []
    await page.route('**/*', route => {
      if (route.request().isNavigationRequest()) {
        return route.fulfill({ contentType: 'text/html', body: '<div id="app" style="margin-top:200vh"></div>' })
      }
      if (route.request().method() === 'POST') {
        calls.push([new URL(route.request().url()).pathname, route.request().postDataJSON().action])
      }
      return route.fulfill({ status: 200, body: '{}' })
    })
    await page.goto('http://127.0.0.1/')
    await page.addScriptTag({ content: outputFiles[0].text })
    const title = page.getByText('稳利宝稳健版', { exact: true })
    await title.waitFor()
    await page.waitForTimeout(250)
    assert.deepEqual(calls, [])
    const next = () => page.waitForRequest('**/bound-business-events', {timeout: 5000})
    await Promise.all([next(), title.scrollIntoViewIfNeeded()])
    await Promise.all([next(), title.click()])
    await title.click()
    await page.waitForTimeout(250)
    const endpoint = '/obs-api/api/v1/ingest/bound-business-events'
    assert.deepEqual(calls, [[endpoint, 'shown'], [endpoint, 'clicked']])
    console.log('PASS offscreen, visible, repeated title click without search tracking')
  } finally { await browser.close() }
}
main().catch(error => { console.error(error); process.exitCode = 1 })
