const { chromium } = require('D:/GitHub/ai-observability/observability/frontend/node_modules/playwright');
const fs = require('fs');
const http = require('http');
const path = require('path');
const crypto = require('crypto');

const [outJson, exportDir, uiRootDir, backendPortStr, uiPortStr] = process.argv.slice(2);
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
  fs.mkdirSync(exportDir, { recursive: true });
  await new Promise((r) => server.listen(uiPort, '127.0.0.1', r));
  const browser = await chromium.launch({ headless: true });
  const out = { servedCount: 0, served: {}, traces: [], exports: {}, errors: 0 };
  try {
    const ctx = await browser.newContext({
      acceptDownloads: true,
      timezoneId: 'Asia/Shanghai',
      viewport: { width: 1536, height: 960 },
    });
    const csrf = (await (await ctx.request.get(base + '/api/v1/auth/csrf')).json()).data;
    const login = await ctx.request.post(base + '/api/v1/auth/login', {
      form: { username: cfg.user[0], password: cfg.user[1] },
      headers: { [csrf.headerName]: csrf.token },
    });
    if (!login.ok()) throw new Error(`login failed: ${login.status()}`);
    const page = await ctx.newPage();
    page.setDefaultTimeout(12000);
    await page.addInitScript(() => {
      const serialize = XMLSerializer.prototype.serializeToString;
      XMLSerializer.prototype.serializeToString = function (node) {
        const xml = serialize.call(this, node);
        window.lastExport = xml;
        return xml;
      };
    });

    for (const locale of ['zh-CN', 'en-US']) {
      await page.addInitScript((lang) => localStorage.setItem('obs.locale', lang), locale);
      for (const item of cfg.traces) {
        const urlStr = `${base}/trace?systemKey=${cfg.systemKey}&lang=${locale}#trace=${item.traceId}`;
        await page.goto(urlStr, { waitUntil: 'domcontentloaded' });
        const techEl = page.getByTestId('tvd-technical-status');
        await techEl.waitFor({ timeout: 12000 });
        const headerTech = await techEl.innerText();
        const allChips = await page.locator('.tvd-chip').allInnerTexts();
        const detailTitle = await page.getByTestId('tvd-dtitle').innerText();
        const detailMeta = await page.getByTestId('tvd-dmeta').innerText();
        const rec = {
          locale,
          idx: item.idx,
          traceId: item.traceId,
          headerTech,
          allChips,
          selectedRootTitle: detailTitle,
          selectedRootMeta: detailMeta,
        };
        if (item.hasChildTool) {
          const childRow = page.locator('.tvd-wrow, .tvd-row, [data-testid*="span"]').filter({ hasText: 'tool' }).first();
          if (await childRow.count()) {
            await childRow.click();
            await page.waitForTimeout(400);
            rec.selectedChildTitle = await page.getByTestId('tvd-dtitle').innerText();
            rec.selectedChildMeta = await page.getByTestId('tvd-dmeta').innerText();
          }
        }
        out.traces.push(rec);
        console.log(`R2_B4_UI ${locale} #${item.idx} tech="${headerTech}" rootMeta="${detailMeta.replace(/\s+/g, ' ')}"`);
      }
    }

    // Export SVG + PNG + JPEG on #1, #5, #11, #12 (save sanitized SVG file + node texts!)
    await page.addInitScript(() => localStorage.setItem('obs.locale', 'zh-CN'));
    for (const idx of [1, 5, 11, 12]) {
      const item = cfg.traces.find((t) => t.idx === idx);
      if (!item) continue;
      await page.goto(`${base}/trace?systemKey=${cfg.systemKey}&lang=zh-CN#trace=${item.traceId}`, { waitUntil: 'domcontentloaded' });
      await page.getByTestId('tvd-technical-status').waitFor({ timeout: 12000 });
      await page.getByTestId('tvd-tabgraph').click();
      await page.waitForTimeout(800);
      const exp = { traceId: item.traceId, hasSaveBtn: (await page.getByTestId('tvd-gsave').count()) > 0 };
      if (exp.hasSaveBtn) {
        for (const fmt of ['png', 'jpeg']) {
          await page.getByTestId('tvd-gsave').click();
          const [dl] = await Promise.all([
            page.waitForEvent('download'),
            page.locator(`[data-save-fmt="${fmt}"]`).click(),
          ]);
          const dlPath = await dl.path();
          const buf = fs.readFileSync(dlPath);
          const xml = await page.evaluate(() => window.lastExport || '');
          const savePath = path.join(exportDir, `b4-trace-${idx}.${fmt}`);
          fs.writeFileSync(savePath, buf);
          const svgPath = path.join(exportDir, `b4-trace-${idx}.svg`);
          if (fmt === 'png' && xml) {
            fs.writeFileSync(svgPath, xml, 'utf8');
          }
          // Extract <text> elements from SVG for object attribution
          const svgTexts = [...xml.matchAll(/<text[^>]*>([^<]+)<\/text>/g)].map((m) => m[1].trim()).filter(Boolean);
          exp[fmt] = {
            file: savePath,
            size: buf.length,
            sha256: sha(buf),
            svgFile: svgPath,
            svgSha256: sha(Buffer.from(xml, 'utf8')),
            svgLength: xml.length,
            svgTextLabels: svgTexts,
            svgStatusTokens: xml.match(/UNSET|ERROR|未知|未确认|正常|成功|WAITING_USER|等待|已完成|CANCELLED|已取消|失败|OK/g) || [],
          };
        }
      }
      out.exports[`trace_${idx}`] = exp;
    }
    await ctx.close();
  } catch (e) {
    out.errors++;
    out.errorMessage = e.message;
    console.error('R2_B4_UI_ERR', e.message);
  } finally {
    out.servedCount = Object.keys(served).length;
    out.served = served;
    fs.writeFileSync(outJson, JSON.stringify(out, null, 2));
    await browser.close();
    if (out.errors) process.exitCode = 1;
  }
}

run().finally(() => server.close());
