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

async function waitValuesPopulated(panel, timeoutMs = 15000) {
  const start = Date.now();
  while (Date.now() - start < timeoutMs) {
    const vals = await panel.locator('dd').evaluateAll((els) => els.map((el) => el.innerText.trim()));
    if (vals.length === 6 && vals.every((v) => v.length > 0)) {
      return vals;
    }
    await new Promise((r) => setTimeout(r, 250));
  }
  const vals = await panel.locator('dd').evaluateAll((els) => els.map((el) => el.innerText.trim()));
  throw new Error(`Expected 6 non-empty dd values, got ${vals.length}: ${JSON.stringify(vals)}`);
}

async function waitNetworkPopulated(arrRef, timeoutMs = 15000) {
  const start = Date.now();
  while (Date.now() - start < timeoutMs) {
    if (arrRef.length > 0) return;
    await new Promise((r) => setTimeout(r, 200));
  }
  throw new Error('Timed out waiting for /metrics/query/batch network response');
}

async function run() {
  if (fs.existsSync(outJson)) {
    throw new Error(`Refusing to overwrite existing UI output: ${outJson}`);
  }
  await new Promise((r) => server.listen(uiPort, '127.0.0.1', r));
  const browser = await chromium.launch({ headless: true });
  const results = [];
  let errors = 0;
  try {
    for (const [key, cfg] of Object.entries(inputs)) {
      const {
        user,
        window: w,
        tzList = [cfg.tz || 'Asia/Shanghai'],
        routes = [
          ['/catalog?metricId=RUN-014', 'zh-CN'],
          ['/insight?tab=token', 'en-US'],
        ],
        checkReload = true,
        expectNoFixedBatch = false,
      } = cfg;
      for (const tz of tzList) {
        const ctx = await browser.newContext({ timezoneId: tz, viewport: { width: 1536, height: 960 } });
        const csrf = (await (await ctx.request.get(base + '/api/v1/auth/csrf')).json()).data;
        const login = await ctx.request.post(base + '/api/v1/auth/login', {
          form: { username: user[0], password: user[1] },
          headers: { [csrf.headerName]: csrf.token },
        });
        if (!login.ok()) throw new Error(`login failed for ${key}: ${login.status()}`);
        const page = await ctx.newPage();
        if (cfg.reverse) {
          await page.route(base + '/api/v1/metrics/query/batch', async (route) => {
            const req = route.request();
            const q = req.postDataJSON();
            const ids = Object.keys(cfg.reverse);
            if (!ids.every(id => q.metricIds.includes(id)) ||
                Date.parse(q.from) !== Date.parse(w.from) || Date.parse(q.to) !== Date.parse(w.to) ||
                q.step !== w.step || (q.systemKey && q.systemKey !== key)) return route.continue();
            const res = await route.fetch({maxRedirects: 0});
            const body = await res.json();
            if (res.status() !== 200 || body.code !== 0 || req.method() !== 'POST' ||
                JSON.stringify(body.meta.applied_systems) !== JSON.stringify([key]) ||
                body.meta.catalog_version !== '2026-12-12.1' ||
                !ids.every(id => body.data[id])) return route.abort();
            for (const id of ids) {
              const item = cfg.reverse[id];
              body.data[id] = {...item, points: [...item.points].reverse()};
            }
            await route.fulfill({status: 200, contentType: 'application/json', body: JSON.stringify(body)});
          });
        }
        let activeBucket = [];
        let currentNavId = 0;
        let nextReqSeq = 0;
        const reqMeta = new WeakMap();
        page.on('request', (req) => {
          if (req.url().endsWith('/metrics/query/batch')) {
            nextReqSeq += 1;
            reqMeta.set(req, {
              navId: currentNavId,
              requestId: `req-${currentNavId}-${nextReqSeq}`,
              requestPageUrl: page.url(),
              requestTs: Date.now(),
              bucket: activeBucket,
            });
          }
        });
        page.on('response', async (r) => {
          if (r.url().endsWith('/metrics/query/batch')) {
            try {
              const bound = reqMeta.get(r.request());
              if (!bound || bound.navId !== currentNavId) {
                return;
              }
              let reqBody = null;
              try {
                const postRaw = r.request().postData();
                if (postRaw) reqBody = JSON.parse(postRaw);
              } catch {}
              const jsonBody = await r.json();
              if (bound.navId !== currentNavId) {
                return;
              }
              const data = jsonBody.data;
              const meta = jsonBody.meta || {};
              bound.bucket.push({
                ...(cfg.reverse ? {request: reqBody, envelopeCode: jsonBody.code,
                  delivered: Object.fromEntries(Object.entries(data).filter(([k]) => Object.hasOwn(cfg.reverse, k)))} : {}),
                code: r.status(),
                ts: Date.now(),
                requestTs: bound.requestTs,
                navId: bound.navId,
                requestId: bound.requestId,
                url: r.url(),
                pageUrl: bound.requestPageUrl,
                responsePageUrl: page.url(),
                systemKey: reqBody ? (reqBody.systemKey || null) : null,
                requestedMetricIds: reqBody && Array.isArray(reqBody.metricIds) ? reqBody.metricIds : null,
                window: reqBody ? { from: reqBody.from, to: reqBody.to, step: reqBody.step } : null,
                appliedSystems: meta.applied_systems || null,
                catalogVersion: meta.catalog_version || null,
                items: Object.entries(data)
                  .filter(([id]) => ['RUN-011', 'RUN-012', 'RUN-014', 'RUN-024', 'REL-016', 'REL-001'].includes(id))
                  .map(([id, x]) => ({
                    id,
                    source: x.source,
                    status: x.status,
                    value: x.rangeSummary ? x.rangeSummary.value : null,
                    ...(cfg.emptyStatus ? {
                      pointCount: Array.isArray(x.points) ? x.points.length : null,
                      hasSummary: x.rangeSummary != null,
                      envelopeCode: jsonBody.code,
                    } : {}),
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
        for (const [route, locale] of routes) {
          const preNetwork = [];
          currentNavId += 1;
          activeBucket = preNetwork;
          await page.addInitScript((lang) => localStorage.setItem('obs.locale', lang), locale);
          await page.goto(`${base}${route}&lang=${locale}&${qs}`, { waitUntil: 'domcontentloaded' });
          try {
            if (cfg.emptyStatus) {
              const capture = async (network) => {
                const status = page.getByRole('status').filter({ hasText: cfg.emptyStatus[locale] });
                await status.waitFor({ state: 'visible', timeout: 18000 });
                await waitNetworkPopulated(network, 10000);
                return {
                  panel: await page.getByTestId('fixed-batch').count(),
                  text: (await status.innerText()).trim(), network: [...network],
                };
              };
              const before = await capture(preNetwork);
              currentNavId += 1;
              activeBucket = [];
              await page.reload({ waitUntil: 'domcontentloaded' });
              const after = await capture(activeBucket);
              results.push({
                key, route, locale, tz, network: before.network, networkAfterReload: after.network,
                fixedBatchPanelCount: before.panel, fixedBatchPanelCountAfterReload: after.panel,
                statusText: before.text, statusTextAfterReload: after.text,
                refreshedMatch: before.text === after.text && before.panel === after.panel,
              });
              console.log(`UI_EMPTY ${key} ${tz} ${locale} ${route} panels=${before.panel}/${after.panel}`);
              continue;
            }
            if (expectNoFixedBatch) {
              await waitNetworkPopulated(preNetwork, 15000);
              await new Promise((r) => setTimeout(r, 1500));
              const fixedCount = await page.getByTestId('fixed-batch').count();
              const bodyText = await page.locator('body').innerText();
              const rec = {
                key,
                route,
                locale,
                tz,
                fixedBatchPanelCount: fixedCount,
                bodySnippet: bodyText.slice(0, 1200),
                network: [...preNetwork],
              };
              if (checkReload) {
                const postNetwork = [];
                currentNavId += 1;
                activeBucket = postNetwork;
                await page.reload({ waitUntil: 'domcontentloaded' });
                await waitNetworkPopulated(postNetwork, 15000);
                await new Promise((r) => setTimeout(r, 1000));
                const fixedCountAfter = await page.getByTestId('fixed-batch').count();
                rec.fixedBatchPanelCountAfterReload = fixedCountAfter;
                rec.networkAfterReload = [...postNetwork];
                rec.refreshedMatch = (fixedCountAfter === fixedCount) && (postNetwork.length > 0);
              }
              results.push(rec);
              console.log(`UI_ROLLBACK_OK ${key} ${tz} ${locale} ${route} fixedPanel=${fixedCount} reload=${rec.refreshedMatch}`);
              continue;
            }
            const panel = page.getByTestId('fixed-batch');
            await panel.waitFor({ timeout: 18000 });
            const values = await waitValuesPopulated(panel, 15000);
            await waitNetworkPopulated(preNetwork, 10000);
            const dom = await panel.innerText();
            const rec = { key, route, locale, tz, dom, values, network: [...preNetwork] };
            if (checkReload) {
              const postNetwork = [];
              currentNavId += 1;
              activeBucket = postNetwork;
              await page.reload({ waitUntil: 'domcontentloaded' });
              await panel.waitFor({ timeout: 15000 });
              const valuesAfter = await waitValuesPopulated(panel, 15000);
              await waitNetworkPopulated(postNetwork, 12000);
              const domAfter = await panel.innerText();
              rec.valuesAfterReload = valuesAfter;
              rec.networkAfterReload = [...postNetwork];
              rec.refreshedMatch = (domAfter === dom) && (JSON.stringify(valuesAfter) === JSON.stringify(values)) && (postNetwork.length > 0);
              if (!rec.refreshedMatch) {
                throw new Error(`Reload mismatch for ${key} ${locale} ${tz}`);
              }
            }
            results.push(rec);
            console.log(`UI_OK ${key} ${tz} ${locale} ${route} values=${values.join('|')} reload=${rec.refreshedMatch} postNet=${(rec.networkAfterReload || []).length}`);
          } catch (e) {
            errors++;
            console.error(`UI_ERR ${key} ${tz} ${locale} ${route} ${e.message}`);
          }
        }
        await ctx.close();
      }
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
