import { createHash } from 'node:crypto'
import { createServer, request } from 'node:http'
import { readFile, realpath, rename, writeFile } from 'node:fs/promises'
import { extname, join, resolve, sep } from 'node:path'
import { pathToFileURL } from 'node:url'

const [controlPath, playwrightPath] = process.argv.slice(2)
const control = JSON.parse(await readFile(controlPath, 'utf8'))
const { run_id, trace, username, password, expected_rows, evidence } = control
const backend = new URL(control.backend)
if (backend.protocol !== 'http:' || backend.hostname !== '127.0.0.1' || !backend.port
    || backend.username || backend.password || backend.pathname !== '/' || backend.search || backend.hash
    || !/^[a-f0-9]{32}$/.test(trace) || control.system_key !== 'mbank-demo' || !expected_rows?.length) {
  throw new Error('Invalid D02 browser handoff')
}
const root = await realpath(control.frontend_root)
const mime = { '.html': 'text/html', '.js': 'text/javascript', '.css': 'text/css',
  '.svg': 'image/svg+xml', '.png': 'image/png', '.woff2': 'font/woff2' }

const siteServer = createServer(async (req, res) => {
  try {
    const url = new URL(req.url, 'http://localhost')
    if (url.pathname.startsWith('/api/v1/')) {
      const upstream = request({ hostname: backend.hostname, port: backend.port, path: url.pathname + url.search,
        method: req.method, headers: req.headers }, response => {
        res.writeHead(response.statusCode, response.headers)
        response.pipe(res)
      })
      upstream.on('error', () => res.destroy())
      req.pipe(upstream)
      return
    }
    const asset = url.pathname.startsWith('/assets/') ? url.pathname.slice(1) : 'index.html'
    const candidate = resolve(root, decodeURIComponent(asset))
    const file = await realpath(candidate)
    if (!file.startsWith(root + sep)) throw new Error('Outside frozen frontend')
    res.setHeader('Content-Type', mime[extname(file)] ?? 'application/octet-stream')
    res.end(await readFile(file))
  } catch {
    res.writeHead(404).end()
  }
})
await new Promise((ready, reject) => {
  siteServer.once('error', reject)
  siteServer.listen(0, '127.0.0.1', ready)
})
const site = 'http://127.0.0.1:' + siteServer.address().port
const result = { run_id, trace, status: 'FAIL' }
let browser
const hash = bytes => createHash('sha256').update(bytes).digest('hex')
try {
  const { chromium } = await import(pathToFileURL(resolve(playwrightPath)))
  browser = await chromium.launch({ channel: 'msedge', headless: true })
  result.browser = browser.version()
  const page = await browser.newPage({ viewport: { width: 1640, height: 1020 } })
  await page.route('**/*', route => new URL(route.request().url()).origin === site ? route.continue() : route.abort())
  await page.goto(site + '/login')
  await page.locator('#login-username').fill(username)
  await page.locator('#login-password').fill(password)
  const login = page.waitForResponse(r => r.url().endsWith('/api/v1/auth/login') && r.request().method() === 'POST')
  await page.locator('form button[type=submit]').click()
  result.login_http = (await login).status()
  if (result.login_http !== 200) throw new Error('Login refused')
  await page.waitForURL(url => url.pathname !== '/login')
  const processResponse = page.waitForResponse(r => {
    const url = new URL(r.url())
    return url.pathname === '/api/v1/traces/' + trace && url.searchParams.get('includeProcess') === 'true'
  })
  await page.goto(site + '/trace?traceId=' + trace + '&systemKey=mbank-demo')
  const dialog = page.getByRole('dialog').filter({ hasText: trace })
  await dialog.getByRole('tab', { name: '推理过程' }).click()
  const response = await processResponse
  result.authenticated_process_http = response.status()
  result.no_store = response.headers()['cache-control']?.includes('no-store') ?? false
  const detail = (await response.json()).data
  if (result.authenticated_process_http !== 200 || !result.no_store || detail?.traceId !== trace
      || detail.systemKey !== 'mbank-demo' || detail.processEvidence?.captureState !== 'CAPTURED') {
    throw new Error('Trace API mismatch')
  }
  const rules = dialog.getByTestId('tvd-process-wealth-risk')
  await rules.first().waitFor()
  result.rows = (await rules.allTextContents()).map(text => {
    const match = text.match(/命中「([^」]+)」风险分支，实际追加 (\d+) 条产品/u)
    if (!match) throw new Error('Risk row mismatch')
    return match[1] + ':' + match[2]
  }).sort()
  if (result.rows.join('|') !== [...expected_rows].sort().join('|')) throw new Error('API and DOM risk rows differ')
  const dom = await dialog.getByTestId('tvd-tab-pr').ariaSnapshot()
  const screenshot = await page.screenshot()
  await writeFile(join(evidence, 'browser-aria.yml'), dom, { flag: 'wx' })
  await writeFile(join(evidence, 'browser-trace.png'), screenshot, { flag: 'wx' })
  result.dom_sha256 = hash(dom)
  result.screenshot_sha256 = hash(screenshot)
  result.status = 'PASS'
} catch (error) {
  result.error_type = error.name
  process.exitCode = 1
} finally {
  try {
    await browser?.close()
  } finally {
    siteServer.closeAllConnections()
    await new Promise(ready => siteServer.close(ready))
  }
  const temporary = join(evidence, 'browser-result.pending.json')
  await writeFile(temporary, JSON.stringify(result, null, 2) + '\n', { flag: 'wx' })
  await rename(temporary, join(evidence, 'browser-result.json'))
}
