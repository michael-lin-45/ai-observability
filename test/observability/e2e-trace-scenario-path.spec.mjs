import { test, expect } from './legacy.auth.setup.mjs';
import fs from 'node:fs';
import path from 'node:path';

/**
 * E2E — 四场景运行路径对照（0907）
 * 设计：《12-场景代码流与运行视图对照-0907.md》
 * 方案：《AI业务可观测测试方案-Trace场景路径对照-0907.md》
 * 前置：全栈重启 + business_seed.py --ids T01,W01,C02,H01（及「转账1000元」+ 续跑「李白」）
 */
const base = process.env.OBS_UI_BASE_URL || 'http://127.0.0.1:8765';
const api = process.env.OBS_API_BASE_URL || 'http://127.0.0.1:9090/api/v1';
const evidenceDir = path.join('tmp', 'test', 'scene-paths');

function walk(nodes, out) {
  (nodes || []).forEach((n) => {
    out.push(n);
    walk(n.children, out);
  });
}

function ioText(detail) {
  const io = detail?.ioInput;
  if (!io) return '';
  if (typeof io === 'string') return io;
  return String(io.content || io.text || '');
}

function flatten(detail) {
  const out = [];
  walk(detail?.spanTree || [], out);
  return out;
}

function occ(detail) {
  const flat = flatten(detail);
  const wf = new Map((detail.waterfallSpans || []).map((w) => [w.spanId, w.startOffsetMs ?? 0]));
  return flat
    .filter((s) => String(s.spanKind || '').toUpperCase() === 'GRAPH_NODE')
    .sort((a, b) => (wf.get(a.spanId) ?? 0) - (wf.get(b.spanId) ?? 0))
    .map((s) => s.nodeId)
    .filter(Boolean);
}

function ops(detail) {
  return flatten(detail).map((s) => String(s.operationName || ''));
}

function hasOp(detail, re) {
  return ops(detail).some((n) => re.test(n));
}

function classify(detail) {
  const text = ioText(detail);
  const names = ops(detail).join('\n');
  const nodes = occ(detail);
  const transfer = /TransferGraph/.test(names) || /executeTransfer/.test(names) || nodes.includes('executeTransfer');
  if (/转人工/.test(text) || /转人工/.test(names)) {
    return { id: 'H', nodes, text };
  }
  if (/WealthFilterGraph|executeWealthFilter|wealthFilter/i.test(names) || nodes.includes('executeWealthFilter')) {
    return { id: 'W', nodes, text };
  }
  if (transfer) {
    if (nodes.includes('planNode')) return { id: '?', nodes, text };
    if (nodes.includes('askReceiver') && !nodes.includes('extractParams')) return { id: 'T-C', nodes, text };
    if (nodes.includes('extractParams') && !nodes.includes('executeTransfer')) return { id: 'T-B', nodes, text };
    return { id: 'T-A', nodes, text };
  }
  if (/L1-ChatService/.test(names)) return { id: 'C', nodes, text };
  return { id: '?', nodes, text };
}

async function loadRecent(request, size = 200) {
  const list = await (await request.get(`${api}/traces?size=${size}`)).json();
  const items = list?.data?.content || [];
  const details = [];
  for (const item of items) {
    const resp = await (await request.get(`${api}/traces/${item.traceId}`)).json();
    if (resp?.data?.traceId) details.push(resp.data);
  }
  return details;
}

async function openGraph(page, traceId) {
  await page.goto(`${base}/trace#trace=${traceId}&view=graph`, { waitUntil: 'domcontentloaded' });
  await expect(page.getByTestId('trace-drawer')).toBeVisible({ timeout: 25000 });
  const tab = page.getByTestId('tvd-tabgraph');
  if (await tab.count()) await tab.click();
  await expect(page.getByTestId('tvd-gsvg')).toBeVisible({ timeout: 15000 });
  return page.getByTestId('tvd-gsvg');
}

async function shot(page, name) {
  fs.mkdirSync(evidenceDir, { recursive: true });
  await page.getByTestId('tvd-gsvg').screenshot({ path: path.join(evidenceDir, name) });
}

async function edgePairs(svg) {
  return svg.locator('path[data-edge]').evaluateAll((els) =>
    els.map((e) => ({
      from: e.getAttribute('data-from'),
      to: e.getAttribute('data-to'),
      skip: e.hasAttribute('data-skip'),
      back: e.hasAttribute('data-backedge'),
      unused: (e.getAttribute('class') || '').includes('unused'),
      marker: e.getAttribute('marker-end') || '',
    })),
  );
}

function hasEdge(pairs, from, to, extra = {}) {
  return pairs.some((p) => {
    const fromOk = p.from === from || (p.from && String(p.from).includes(from));
    const toOk = p.to === to || (p.to && String(p.to).includes(to));
    if (!fromOk || !toOk) return false;
    if (extra.skip != null && p.skip !== extra.skip) return false;
    if (extra.back != null && p.back !== extra.back) return false;
    return true;
  });
}

test.describe('E2E 场景路径对照（重启+种子后）', () => {
  let bagPromise;

  async function getBag(request) {
    if (!bagPromise) {
      bagPromise = (async () => {
        const details = await loadRecent(request);
        const by = {};
        const summary = [];
        for (const d of details) {
          const c = classify(d);
          summary.push(`${d.traceId.slice(0, 8)} ${c.id} occ=${c.nodes.join('>')} io=${c.text.slice(0, 24)}`);
          if (c.id === '?') continue;
          const names = ops(d).join('\n');
          const prefer = {
            'T-A': /转账2000给李四/,
            'T-B': /转账1000元|我要转账/,
            'T-C': /李白/,
            W: /稳健型/,
            C: /天气真不错/,
            H: /转人工/,
          }[c.id];
          const firstRound = c.id === 'T-A' && /L1-SubGraphRouter/.test(names) && !/L1-ContextRouter/.test(names);
          const score = (prefer && prefer.test(c.text) ? 100 : 0)
            + (firstRound ? 50 : 0)
            + (c.id === 'T-A' && c.nodes.join(',') === 'extractParams,paramRouter,executeTransfer' ? 10 : 0)
            + (c.id === 'T-B' && c.nodes.join(',') === 'extractParams,paramRouter' ? 10 : 0);
          const prev = by[c.id];
          const prevNames = prev ? ops(prev.detail).join('\n') : '';
          const prevFirst = prev && prev.id === 'T-A' && /L1-SubGraphRouter/.test(prevNames) && !/L1-ContextRouter/.test(prevNames);
          const prevScore = prev
            ? ((prefer && prefer.test(prev.text) ? 100 : 0)
              + (prevFirst ? 50 : 0)
              + (c.id === 'T-A' && prev.nodes.join(',') === 'extractParams,paramRouter,executeTransfer' ? 10 : 0)
              + (c.id === 'T-B' && prev.nodes.join(',') === 'extractParams,paramRouter' ? 10 : 0))
            : -1;
          if (!prev || score > prevScore) {
            by[c.id] = { detail: d, ...c };
          }
        }
        console.log('[scenario-path] classified:\n' + summary.slice(0, 24).join('\n'));
        return { details, by };
      })();
    }
    return bagPromise;
  }

  test('E2E-SC-T 转账一次完成：对象、连线、occ=extractParams→paramRouter→executeTransfer', async ({ page, request }) => {
    test.setTimeout(120000);
    const bag = await getBag(request);
    const hit = bag.by['T-A'];
    if (!hit) test.skip(true, '本轮种子无 SC-T-A 转账完成 trace');
    expect(hit.nodes).toEqual(['extractParams', 'paramRouter', 'executeTransfer']);
    expect(hasOp(hit.detail, /L0-DomainRouter/)).toBe(true);
    expect(hasOp(hit.detail, /L1-SubGraphRouter/)).toBe(true);
    expect(hasOp(hit.detail, /TransferGraph/)).toBe(true);
    expect(hit.nodes.includes('askReceiver')).toBe(false);
    const svg = await openGraph(page, hit.detail.traceId);
    await expect(page.getByTestId('tvd-g-cluster')).toBeVisible();
    await expect(page.getByTestId('tvd-g-cluster')).toContainText(/TransferGraph/);
    const ids = await svg.locator('[data-nodeid]').evaluateAll((els) => els.map((e) => e.getAttribute('data-nodeid')));
    expect(ids).toEqual(expect.arrayContaining([
      'L0-DomainRouter',
      'L1-SubGraphRouter',
      'extractParams',
      'paramRouter',
      'executeTransfer',
      'askReceiver',
    ]));
    await expect(svg.locator('[data-nodeid="askReceiver"]')).toHaveAttribute('data-unexecuted', /.*/);
    await expect(svg.locator('[data-nodeid="extractParams"]')).not.toHaveAttribute('data-unexecuted');
    const pairs = await edgePairs(svg);
    expect(pairs.every((p) => p.marker.includes('tvdarr'))).toBe(true);
    const layerToExtract = hasEdge(pairs, 'L1-SubGraphRouter', 'extractParams', { skip: false });
    expect(layerToExtract).toBe(true);
    const l0Direct = hasEdge(pairs, 'L0-DomainRouter', 'L1-SubGraphRouter');
    const l0ViaContext = hasEdge(pairs, 'L0-DomainRouter', 'L1-ContextRouter')
      && hasEdge(pairs, 'L1-ContextRouter', 'L1-SubGraphRouter');
    expect(l0Direct || l0ViaContext).toBe(true);
    expect(hasEdge(pairs, 'extractParams', 'paramRouter')).toBe(true);
    expect(hasEdge(pairs, 'paramRouter', 'executeTransfer')).toBe(true);
    expect(hasEdge(pairs, 'askReceiver', 'paramRouter', { back: true })).toBe(true);
    expect(hasEdge(pairs, 'L1-SubGraphRouter', 'paramRouter')).toBe(false);
    expect(hasEdge(pairs, 'askReceiver', 'executeTransfer')).toBe(false);
    const text = await svg.textContent();
    expect(text || '').not.toMatch(/已触发|未触发/);
    await shot(page, 'SC-T-A.png');
  });

  test('E2E-SC-T-B 转账缺参：extractParams 已跑、askReceiver 灰、无 executeTransfer', async ({ page, request }) => {
    test.setTimeout(120000);
    const bag = await getBag(request);
    const hit = bag.by['T-B'];
    if (!hit) test.skip(true, '本轮无 SC-T-B 转账1000元 INTERRUPT');
    expect(hit.nodes).toEqual(['extractParams', 'paramRouter']);
    expect(hasOp(hit.detail, /L1-SubGraphRouter/)).toBe(true);
    expect(hasOp(hit.detail, /executeTransfer/)).toBe(false);
    const svg = await openGraph(page, hit.detail.traceId);
    await expect(page.getByTestId('tvd-g-cluster')).toContainText(/TransferGraph/);
    await expect(svg.locator('[data-nodeid="extractParams"]')).not.toHaveAttribute('data-unexecuted');
    await expect(svg.locator('[data-nodeid="askReceiver"]')).toHaveAttribute('data-unexecuted', /.*/);
    await expect(svg.locator('[data-nodeid="executeTransfer"]')).toHaveAttribute('data-unexecuted', /.*/);
    const pairs = await edgePairs(svg);
    const directToExtract = hasEdge(pairs, 'L1-SubGraphRouter', 'extractParams');
    const viaContextToExtract = hasEdge(pairs, 'L1-SubGraphRouter', 'L1-ContextRouter')
      && hasEdge(pairs, 'L1-ContextRouter', 'extractParams');
    expect(directToExtract || viaContextToExtract).toBe(true);
    expect(hasEdge(pairs, 'extractParams', 'paramRouter')).toBe(true);
    expect(hasEdge(pairs, 'paramRouter', 'executeTransfer')).toBe(true);
    await shot(page, 'SC-T-B.png');
  });

  test('E2E-SC-T-C 转账续跑：灰 extract 对接 L1、skip 到 askReceiver、回边顶角', async ({ page, request }) => {
    test.setTimeout(120000);
    const bag = await getBag(request);
    const hit = bag.by['T-C'];
    if (!hit) test.skip(true, '本轮无 SC-T-C 续跑（李白）');
    expect(hit.nodes[0]).toBe('askReceiver');
    expect(hit.nodes).toEqual(expect.arrayContaining(['askReceiver', 'paramRouter']));
    expect(hasOp(hit.detail, /L1-ContextRouter/)).toBe(true);
    expect(hasOp(hit.detail, /L1-SubGraphRouter/)).toBe(false);
    expect(hit.nodes.includes('extractParams')).toBe(false);
    const svg = await openGraph(page, hit.detail.traceId);
    await expect(svg.locator('[data-nodeid="extractParams"]')).toHaveAttribute('data-unexecuted', /.*/);
    const pairs = await edgePairs(svg);
    expect(hasEdge(pairs, 'L1-ContextRouter', 'extractParams', { skip: false })).toBe(true);
    expect(hasEdge(pairs, 'L1-ContextRouter', 'askReceiver', { skip: true })).toBe(true);
    expect(hasEdge(pairs, 'askReceiver', 'paramRouter', { back: true })).toBe(true);
    const back = pairs.find((p) => p.from === 'askReceiver' && p.to === 'paramRouter' && p.back);
    expect(back).toBeTruthy();
    const d = await svg.locator('path[data-from="askReceiver"][data-to="paramRouter"][data-backedge]').getAttribute('d');
    const router = svg.locator('[data-nodeid="paramRouter"]');
    const box = await router.boundingBox();
    expect(d).toBeTruthy();
    expect(box).toBeTruthy();
    await shot(page, 'SC-T-C.png');
  });

  test('E2E-SC-W 理财筛选：WealthFilterGraph 虚线框与 executeWealthFilter', async ({ page, request }) => {
    test.setTimeout(120000);
    const bag = await getBag(request);
    const hit = bag.by.W;
    if (!hit) test.skip(true, '本轮种子无 W01 理财筛选 trace');
    expect(hit.nodes).toEqual(['extractParams', 'paramRouter', 'executeWealthFilter']);
    expect(hasOp(hit.detail, /L0-DomainRouter/)).toBe(true);
    expect(hasOp(hit.detail, /L1-SubGraphRouter/)).toBe(true);
    expect(hasOp(hit.detail, /L0-DomainRouter-LLM|DomainRouter-LLM/)).toBe(false);
    const svg = await openGraph(page, hit.detail.traceId);
    await expect(page.getByTestId('tvd-g-cluster')).toBeVisible();
    await expect(page.getByTestId('tvd-g-cluster')).toContainText(/WealthFilterGraph/);
    const ids = await svg.locator('[data-nodeid]').evaluateAll((els) => els.map((e) => e.getAttribute('data-nodeid')));
    expect(ids).toEqual(expect.arrayContaining(['extractParams', 'paramRouter', 'executeWealthFilter', 'askClarify']));
    await expect(svg.locator('[data-nodeid="askClarify"]')).toHaveAttribute('data-unexecuted', /.*/);
    const pairs = await edgePairs(svg);
    expect(hasEdge(pairs, 'L1-SubGraphRouter', 'extractParams')).toBe(true);
    expect(hasEdge(pairs, 'extractParams', 'paramRouter')).toBe(true);
    expect(hasEdge(pairs, 'paramRouter', 'executeWealthFilter')).toBe(true);
    await shot(page, 'SC-W.png');
  });

  test('E2E-SC-C CHAT：L1-ChatService、无图集群', async ({ page, request }) => {
    test.setTimeout(120000);
    const bag = await getBag(request);
    const hit = bag.by.C;
    if (!hit) test.skip(true, '本轮种子无 C02 闲聊 trace');
    expect(hasOp(hit.detail, /L0-DomainRouter/)).toBe(true);
    expect(hasOp(hit.detail, /L1-ChatService/)).toBe(true);
    expect(hasOp(hit.detail, /GRAPH_RUN|agent\.graph\.run/)).toBe(false);
    expect(hit.nodes).toHaveLength(0);
    const svg = await openGraph(page, hit.detail.traceId);
    await expect(page.getByTestId('tvd-g-cluster')).toHaveCount(0);
    const text = await svg.textContent();
    expect(text || '').toMatch(/L0-DomainRouter/);
    expect(text || '').toMatch(/L1-ChatService/);
    const pairs = await edgePairs(svg);
    expect(hasEdge(pairs, 'L0-DomainRouter', 'L1-ChatService')).toBe(true);
    await shot(page, 'SC-C.png');
  });

  test('E2E-SC-H 转人工：L1-ChatService 返回客服提示、无 GRAPH_RUN', async ({ page, request }) => {
    test.setTimeout(120000);
    const bag = await getBag(request);
    const hit = bag.by.H;
    if (!hit) test.skip(true, '本轮种子无 H01 转人工 trace');
    expect(hit.text).toMatch(/转人工/);
    expect(hasOp(hit.detail, /L1-ChatService/)).toBe(true);
    expect(hasOp(hit.detail, /agent\.graph\.run/)).toBe(false);
    await page.goto(`${base}/trace#trace=${hit.detail.traceId}&view=wf`, { waitUntil: 'domcontentloaded' });
    await expect(page.getByTestId('trace-drawer')).toBeVisible({ timeout: 25000 });
    const joined = (await page.locator('.tvd-row').allTextContents()).join('\n');
    expect(joined).toMatch(/L0-DomainRouter/);
    expect(joined).toMatch(/L1-ChatService/);
    expect(joined).not.toMatch(/图运行/);
    const svg = await openGraph(page, hit.detail.traceId);
    await expect(page.getByTestId('tvd-g-cluster')).toHaveCount(0);
    await shot(page, 'SC-H.png');
  });
});
