const { chromium } = require('D:/GitHub/ai-observability/observability/frontend/node_modules/playwright');
const fs = require('fs');
const http = require('http');
const path = require('path');
const crypto = require('crypto');

const [outJson, uiRootDir, backendPortStr, uiPortStr] = process.argv.slice(2);
const backendPort = Number(backendPortStr);
const uiPort = Number(uiPortStr);
const cfg = JSON.parse(fs.readFileSync(0, 'utf8'));
const base = `http://127.0.0.1:${uiPort}`;
const root = path.resolve(uiRootDir);
const sha = (b) => crypto.createHash('sha256').update(b).digest('hex');
const served = {};

const server = http.createServer((req, res) => {
  if (req.url.startsWith('/api/')) {
    const p = http.request(
      {
        hostname: '127.0.0.1',
        port: backendPort,
        method: req.method,
        path: req.url,
        headers: { ...req.headers, host: `127.0.0.1:${backendPort}` },
      },
      (r) => {
        res.writeHead(r.statusCode, r.headers);
        r.pipe(res);
      }
    );
    p.on('error', () => {
      res.writeHead(502);
      res.end();
    });
    req.pipe(p);
    return;
  }
  const url = new URL(req.url, base);
  const file = path.resolve(root, '.' + (url.pathname.startsWith('/assets/') ? url.pathname : '/index.html'));
  if (!file.startsWith(root + path.sep) || !fs.existsSync(file)) {
    res.writeHead(404);
    res.end();
    return;
  }
  const b = fs.readFileSync(file);
  served[path.relative(root, file).replace(/\\/g, '/')] = sha(b);
  const ct = { '.js': 'application/javascript', '.css': 'text/css', '.html': 'text/html' }[path.extname(file)] || 'application/octet-stream';
  res.writeHead(200, { 'Content-Type': ct });
  res.end(b);
});

async function run() {
  if (fs.existsSync(outJson)) throw new Error(`Refusing to overwrite ${outJson}`);
  await new Promise((r) => server.listen(uiPort, '127.0.0.1', r));
  const browser = await chromium.launch({ headless: true });
  const out = { servedCount: 0, served: {}, locales: {}, errors: 0 };
  try {
    const ctx = await browser.newContext({ timezoneId: 'Asia/Shanghai', viewport: { width: 1536, height: 960 } });
    const csrf = (await (await ctx.request.get(base + '/api/v1/auth/csrf')).json()).data;
    const login = await ctx.request.post(base + '/api/v1/auth/login', {
      form: { username: cfg.user[0], password: cfg.user[1] },
      headers: { [csrf.headerName]: csrf.token },
    });
    if (!login.ok()) throw new Error(`login failed: ${login.status()}`);
    const page = await ctx.newPage();
    page.setDefaultTimeout(15000);

    for (const locale of ['zh-CN', 'en-US']) {
      let listNet = [];
      page.removeAllListeners('response');
      page.on('response', async (r) => {
        if (r.url().includes('/api/v1/traces?') || r.url().endsWith('/api/v1/traces')) {
          try {
            const j = await r.json();
            if (j && j.data && Array.isArray(j.data.content)) {
              listNet.push({
                code: r.status(),
                count: j.data.content.length,
                items: j.data.content.map((x) => ({
                  traceId: x.traceId,
                  statusCode: x.statusCode,
                  retryRecovered: x.retryRecovered,
                  sessionId: x.sessionId,
                })),
              });
            }
          } catch {}
        }
      });

      await page.addInitScript((lang) => localStorage.setItem('obs.locale', lang), locale);
      await page.goto(`${base}/trace?systemKey=${cfg.systemKey}&lang=${locale}`, { waitUntil: 'domcontentloaded' });
      await page.locator('table tbody tr').first().waitFor({ timeout: 15000 });
      await page.waitForTimeout(1000);

      const rows = await page.locator('table tbody tr').evaluateAll((trs) =>
        trs.map((tr) => {
          const retryEl = tr.querySelector('span[aria-label]');
          const badgeEl = retryEl ? retryEl.parentElement : null;
          return {
            text: tr.innerText.replace(/\s+/g, ' ').trim(),
            hasRetrySymbol: tr.innerText.includes('↻'),
            retryAriaLabel: retryEl ? retryEl.getAttribute('aria-label') : null,
            badgeTitle: badgeEl ? badgeEl.getAttribute('title') : null,
          };
        })
      );

      out.locales[locale] = { rowCount: rows.length, rows, network: listNet };
      console.log(`G5_LIST_UI ${locale} rows=${rows.length} retryRows=${rows.filter((r) => r.hasRetrySymbol).length}`);
    }
    await ctx.close();
  } catch (e) {
    out.errors++;
    console.error(`G5_LIST_ERR ${e.message}`);
  } finally {
    out.servedCount = Object.keys(served).length;
    out.served = served;
    fs.writeFileSync(outJson, JSON.stringify(out, null, 2));
    await browser.close();
    if (out.errors) process.exitCode = 1;
  }
}

run().catch((e) => {
  console.error(e.message);
  process.exitCode = 1;
}).finally(() => server.close());
