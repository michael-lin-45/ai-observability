import { test, expect } from './legacy.auth.setup.mjs';
import fs from 'node:fs';
import path from 'node:path';

const MOBILE_URL = process.env.MOBILE_URL || 'http://127.0.0.1:5173/';
const OBS_URL = process.env.OBS_URL || 'http://127.0.0.1:9090';
const METRIC_IDS = ['BUS-009', 'BUS-012', 'BUS-017', 'BUS-018', 'QLT-027'];

function eventBody(response) {
  if (!response.url().includes('/business-events')) return null;
  try {
    return response.request().postDataJSON();
  } catch {
    return null;
  }
}

function lastValue(metric) {
  const points = metric?.points || [];
  return points.length ? Number(points[points.length - 1].value) : Number.NaN;
}

function sse(events) {
  return `${events.map(event => `data: ${JSON.stringify(event)}\n\n`).join('')}data: [DONE]\n\n`;
}

async function queryMetrics(request, from, to) {
  const response = await request.post(`${OBS_URL}/api/v1/metrics/query/batch`, {
    data: { metricIds: METRIC_IDS, from, to, step: '5m' },
  });
  if (response.status() !== 200) return null;
  const envelope = await response.json();
  return envelope.code === 0 ? envelope.data : null;
}

test('search-card funnel and structured fallback reach governed metrics', async ({ page, request }, testInfo) => {
  test.setTimeout(240_000);
  const startedAt = new Date(Date.now() - 5 * 60_000);
  const delivered = [];
  page.on('response', response => {
    const body = eventBody(response);
    if (body) delivered.push({ status: response.status(), body });
  });

  // Upstream LLM output is intentionally deterministic in this E2E. The browser,
  // event API, SQL materializer, governed query and dashboard remain real; agent
  // unit/contract tests cover the production graph's ACCEPTED propagation.
  await page.route('**/api/bank/chat*', async route => {
    const requestBody = route.request().postDataJSON();
    const message = String(requestBody?.message || '');
    let events;
    if (message.includes('看看有什么理财产品')) {
      events = [{
        type: 'COMPLETE',
        intent: 'WEALTH_FILTER',
        outcome: 'completed',
        content: '根据您的风险偏好，为您推荐以下产品：',
        cards: [{
          kind: 'products',
          title: '为您找到 1 款产品',
          subtitle: '点击「买入」直接下单',
          products: [{
            name: '稳利宝稳健版',
            code: 'WLB-WJ',
            type: '理财',
            riskLevel: 'R2',
            riskLabel: '中低风险',
            yieldText: '3.5%',
            yieldLabel: '年化收益',
            term: '灵活申赎',
            tags: ['国债', '金融债'],
            onSale: true,
          }],
        }],
      }];
    } else if (message.includes('我要购买稳利宝稳健版')) {
      events = [{
        type: 'COMPLETE',
        intent: 'WEALTH_PURCHASE',
        outcome: 'completed',
        content: '请选择扣款账户',
        cards: [{
          kind: 'option',
          title: '请选择扣款账户',
          subtitle: '点击卡片直接选定，无需手动输入',
          options: [{
            index: 0,
            label: '尾号****1234 储蓄卡',
            sublabel: '可用余额 ¥85,300.50',
            badge: '默认',
            icon: '卡',
            value: '尾号****1234 储蓄卡',
          }],
        }],
      }];
    } else if (message.includes('尾号****1234')) {
      events = [{
        type: 'COMPLETE',
        intent: 'WEALTH_PURCHASE',
        outcome: 'completed',
        content: '请确认交易信息',
        cards: [{
          kind: 'spec',
          title: '请确认交易信息',
          subtitle: '请完整复述基金名称、购买金额和扣款账户尾号以完成确认',
          fields: [
            { label: '基金名称', value: '稳利宝稳健版' },
            { label: '购买金额', value: '10000 元' },
            { label: '扣款账户', value: '尾号****1234 储蓄卡' },
          ],
          actions: [{ label: '确认无误，提交', send: '确认无误，提交' }],
        }],
      }];
    } else if (message.includes('确认无误，提交')) {
      events = [{
        type: 'COMPLETE',
        intent: 'WEALTH_PURCHASE',
        outcome: 'completed',
        businessType: 'WEALTH_PURCHASE',
        businessResultCode: 'ACCEPTED',
        content: '交易已受理，订单状态：ACCEPTED',
      }];
    } else if (message.includes('天气')) {
      events = [{
        type: 'COMPLETE',
        intent: 'CHAT',
        outcome: 'fallback',
        outcomeReason: 'DEPENDENCY_UNAVAILABLE',
        content: '抱歉，天气服务暂未接入。',
      }];
    } else {
      events = [{ type: 'COMPLETE', intent: 'CHAT', outcome: 'completed', content: '已完成' }];
    }
    await route.fulfill({
      status: 200,
      headers: { 'content-type': 'text/event-stream; charset=utf-8' },
      body: sse(events),
    });
  });

  await page.setViewportSize({ width: 430, height: 932 });
  await page.goto(MOBILE_URL, { waitUntil: 'domcontentloaded' });

  await page.getByRole('button', { name: '看看有什么理财产品', exact: true }).click();
  const resultCard = page.locator('[data-result-card]').first();
  await expect(resultCard).toBeVisible({ timeout: 90_000 });
  await expect.poll(
    () => delivered.some(item => item.body.eventType === 'mbank_result_card_impression'),
    { timeout: 20_000 },
  ).toBe(true);

  await page.getByRole('button', { name: '买入', exact: true }).first().click();
  await page.getByRole('button', { name: '¥10,000', exact: true }).click();
  const debitAccount = page.getByRole('button', { name: /尾号.*1234/ });
  await expect(debitAccount).toBeVisible({ timeout: 90_000 });
  await debitAccount.click();

  const confirm = page.getByRole('button', { name: '确认无误，提交', exact: true });
  await expect(confirm).toBeVisible({ timeout: 90_000 });
  const completedResponse = page.waitForResponse(response => {
    const body = eventBody(response);
    return body?.eventType === 'mbank_business_flow_completed';
  }, { timeout: 90_000 });
  await confirm.click();
  const completedHttpResponse = await completedResponse;
  expect(completedHttpResponse.status()).toBe(200);

  const impression = delivered.find(item => item.body.eventType === 'mbank_result_card_impression')?.body;
  const click = delivered.find(item => item.body.eventType === 'mbank_result_card_click')?.body;
  const started = delivered.find(item => item.body.eventType === 'mbank_business_flow_started')?.body;
  const completed = delivered.find(item => item.body.eventType === 'mbank_business_flow_completed')?.body;
  expect(impression).toBeTruthy();
  expect(click).toMatchObject({
    searchId: impression.searchId,
    cardId: impression.cardId,
    exposureId: impression.exposureId,
    actionType: 'primary_action',
  });
  expect(started).toMatchObject({
    searchId: impression.searchId,
    cardId: impression.cardId,
    businessType: 'WEALTH_PURCHASE',
  });
  expect(completed).toMatchObject({
    flowId: started.flowId,
    businessType: 'WEALTH_PURCHASE',
    result: 'ACCEPTED',
  });

  const fallbackResponse = page.waitForResponse(response => {
    const body = eventBody(response);
    return body?.eventType === 'mbank_turn_outcome'
      && body?.outcomeReason === 'DEPENDENCY_UNAVAILABLE';
  }, { timeout: 90_000 });
  const input = page.locator('textarea').last();
  await input.fill('天气');
  await page.getByRole('button', { name: '发送', exact: true }).click();
  expect((await fallbackResponse).status()).toBe(200);

  const fallback = delivered.find(item => item.body.eventType === 'mbank_turn_outcome'
    && item.body.outcomeReason === 'DEPENDENCY_UNAVAILABLE')?.body;
  expect(fallback).toMatchObject({ result: 'fallback', outcomeReason: 'DEPENDENCY_UNAVAILABLE' });
  await expect.poll(
    () => page.evaluate(() => {
      const diagnostics = window.__mbankTrackDiagnostics;
      return Boolean(diagnostics)
        && diagnostics.attempted === diagnostics.delivered + diagnostics.failed
        && diagnostics.failed === 0
        && diagnostics.lastStatus !== 'sending';
    }),
    { timeout: 30_000, intervals: [250, 500, 1_000] },
  ).toBe(true);
  expect(delivered.filter(item => item.status !== 200), 'all event writes should be accepted').toEqual([]);

  // 派生指标按 5 分钟步长求值；把查询上界推进一个完整步长，
  // 确保刚写入的事件落入下一个评估点，而不是因 +1 分钟等满轮询超时。
  const to = new Date(Date.now() + 6 * 60_000);
  let metrics;
  await expect.poll(async () => {
    metrics = await queryMetrics(request, startedAt.toISOString(), to.toISOString());
    return METRIC_IDS.every(metricId => metrics?.[metricId]?.status === 'FRESH');
  }, { timeout: 90_000, intervals: [500, 1_000, 2_000] }).toBe(true);
  for (const metricId of METRIC_IDS) {
    expect(metrics[metricId]?.status, metricId).toBe('FRESH');
    expect(metrics[metricId]?.source, metricId).toBe('business-event');
  }
  expect(lastValue(metrics['BUS-009'])).toBeGreaterThanOrEqual(1);
  expect(lastValue(metrics['BUS-012'])).toBeGreaterThan(0);
  expect(lastValue(metrics['BUS-017'])).toBeGreaterThan(0);
  expect(lastValue(metrics['BUS-018'])).toBeGreaterThanOrEqual(1);
  expect(lastValue(metrics['QLT-027'])).toBeGreaterThan(0);

  const evidenceDir = path.resolve('docs/tests/observability/evidence');
  const rawDir = path.resolve('tmp/test/search-card-funnel-20260912');
  fs.mkdirSync(evidenceDir, { recursive: true });
  fs.mkdirSync(rawDir, { recursive: true });
  // Write through Playwright's per-test output first. Directly overwriting
  // the curated evidence PNG can fail on Windows when an image viewer still
  // holds that file; the business/metric assertions must not be coupled to
  // that optional evidence copy.
  const shot = testInfo.outputPath('search-card-funnel-20260912.png');
  await page.screenshot({ path: shot, fullPage: true });
  try {
    fs.copyFileSync(shot, path.join(evidenceDir, '20260912-search-card-funnel-e2e.png'));
  } catch (error) {
    console.warn(`[evidence] curated screenshot copy skipped: ${error?.code || error}`);
  }
  fs.writeFileSync(
    path.join(rawDir, 'e2e-search-card-funnel.json'),
    JSON.stringify({ delivered, metrics }, null, 2),
    'utf8',
  );
});
