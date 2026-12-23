const { chromium } = require('D:/GitHub/ai-observability/observability/frontend/node_modules/playwright');
const fs = require('fs');
const http = require('http');
const path = require('path');
const crypto = require('crypto');

const [outJson, uiRootDir, backendPortStr, uiPortStr] = process.argv.slice(2);
const backendPort = Number(backendPortStr);
const uiPort = Number(uiPortStr);
const inputs = JSON.parse(fs.readFileSync(0, 'utf8'));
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
  await new Promise((r) => server.listen(uiPort, '127.0.0.1', r));
  const browser = await chromium.launch({ headless: true });
  const results = [];
  let errors = 0;
  try {
    for (const [key, cfg] of Object.entries(inputs)) {
      const { user, window: w, tz = 'Asia/Shanghai', checkReload = false } = cfg;
      const ctx = await browser.newContext({ timezoneId: tz, viewport: { width: 1536, height: 960 } });
      const csrf = (await (await ctx.request.get(base + '/api/v1/auth/csrf')).json()).data;
      const login = await ctx.request.post(base + '/api/v1/auth/login', {
        form: { username: user[0], password: user[1] },
        headers: { [csrf.headerName]: csrf.token },
      });
      if (!login.ok()) throw new Error(`login failed for ${key}: ${login.status()}`);
      const page = await ctx.newPage();
      let network = [];
      page.on('response', async (r) => {
        if (r.url().endsWith('/metrics/query/batch')) {
          try {
            const data = (await r.json()).data;
            network.push({
              code: r.status(),
              items: Object.entries(data)
                .filter(([id]) => ['RUN-011', 'RUN-012', 'RUN-014', 'RUN-024', 'REL-016', 'REL-001'].includes(id))
                .map(([id, x]) => ({
                  id,
                  source: x.source,
                  status: x.status,
                  value: x.rangeSummary ? x.rangeSummary.value : null,
                })),
            });
          } catch {}
        }
      });
      const qs = new URLSearchParams({
        evidenceFrom: w.from,
        evidenceTo: w.to,
        evidenceStep: w.step || '5m',
      });
      for (const [route, locale] of [
        ['/catalog?metricId=RUN-014', 'zh-CN'],
        ['/insight?tab=token', 'en-US'],
      ]) {
        await page.addInitScript((lang) => localStorage.setItem('obs.locale', lang), locale);
        await page.goto(`${base}${route}&lang=${locale}&${qs}`, { waitUntil: 'domcontentloaded' });
        try {
          const panel = page.getByTestId('fixed-batch');
          await panel.waitFor({ timeout: 18000 });
          const dom = await panel.innerText();
          const values = await panel.locator('dd').evaluateAll((els) => els.map((el) => el.innerText));
          const rec = { key, route, locale, tz, dom, values, network: [...network] };
          if (checkReload) {
            await page.reload({ waitUntil: 'domcontentloaded' });
            await panel.waitFor({ timeout: 15000 });
            rec.refreshedMatch = (await panel.innerText()) === dom;
          }
          results.push(rec);
          console.log(`UI_OK ${key} ${locale} ${route} values=${values.join('|')}`);
        } catch (e) {
          errors++;
          console.log(`UI_ERR ${key} ${locale} ${route} ${e.message}`);
        }
        network = [];
      }
      await ctx.close();
    }
  } finally {
    fs.writeFileSync(outJson, JSON.stringify({ servedCount: Object.keys(served).length, served, results, errors }, null, 2));
    await browser.close();
    if (errors) process.exitCode = 1;
  }
}

run().catch((e) => {
  console.error(e.message);
  process.exitCode = 1;
}).finally(() => server.close());
