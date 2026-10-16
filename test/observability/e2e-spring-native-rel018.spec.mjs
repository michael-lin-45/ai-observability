import fs from 'node:fs';
import { execFileSync } from 'node:child_process';
import { test, expect } from './legacy.auth.setup.mjs';
import { parseH2List } from './fixtures/h2_fact_reader.mjs';

const mobile = process.env.SPRING_NATIVE_MOBILE_URL;
const agent = process.env.SPRING_NATIVE_AGENT_URL;
const errorModel = 'codex-rel018-nonexistent-model';
const successSourcePath = process.env.SPRING_NATIVE_SUCCESS_SOURCE;
const controlCapturePath = process.env.SPRING_NATIVE_CONTROL_CAPTURE;
const failureCapturePath = process.env.SPRING_NATIVE_FAILURE_CAPTURE;
for (const value of [mobile, agent]) {
  const url = new URL(value);
  if (url.hostname !== '127.0.0.1' || !['18880', '18882'].includes(url.port)) {
    throw new Error('Explicit owned native origins required');
  }
}

const flatten = (nodes, output = []) => {
  for (const node of nodes || []) {
    output.push(node);
    flatten(node.children, output);
  }
  return output;
};

function isModelCall(span) {
  return String(span?.operationName || '').includes('-LLM:');
}

function isModelFailure(span) {
  return span?.statusCode === 'ERROR' && Boolean(span?.attributes?.['error.type']);
}

async function nativeTraceSpans(request, sessionId) {
  const list = await request.get('/api/v1/traces?size=100&systemKey=mbank-demo');
  if (!list.ok()) return [];
  const rows = (await list.json()).data?.content || [];
  const matching = rows.filter((row) => (
    row.systemKey === 'mbank-demo' && row.sessionId === sessionId
  ));
  const spans = [];
  for (const row of matching) {
    const detailResponse = await request.get(
      `/api/v1/traces/${encodeURIComponent(row.traceId)}?systemKey=mbank-demo`,
    );
    if (!detailResponse.ok()) continue;
    const detail = (await detailResponse.json()).data;
    if (detail?.systemKey === 'mbank-demo' && detail?.sessionId === sessionId) {
      spans.push(...flatten(detail.spanTree));
    }
  }
  return spans;
}

function rawCounterFacts(startedAt) {
  const jar = process.env.JIUWEN_NATIVE_H2_JAR;
  const databaseUrl = process.env.SPRING_DATASOURCE_URL;
  if (!jar || !databaseUrl) throw new Error('REL-018 native acceptance requires read-only H2 fact evidence');
  const from = new Date(startedAt - 120_000).toISOString().replace('T', ' ').replace('Z', '+00:00');
  const sql = `SELECT metric_id,canonical_name,metric_value,instrument_type,temporality,tags_json,source,source_series_key,window_start,window_end,system_key `
    + `FROM metric_fact WHERE system_key='mbank-demo' `
    + `AND metric_id IN ('__raw_llm_call_started','__raw_llm_call_failed') `
    + `AND source LIKE 'otlp-map-%' AND window_end >= TIMESTAMP WITH TIME ZONE '${from}' `
    + 'ORDER BY window_end DESC LIMIT 100';
  const output = execFileSync('java', ['-cp', jar, 'org.h2.tools.Shell',
    '-url', databaseUrl, '-user', 'sa', '-sql', sql, '-list'], { encoding: 'utf8' });
  return parseH2List(output, { requireEventId: false });
}

test.describe.serial('Native real provider evidence for REL-018', () => {
  test('real provider error is scoped, exported, derived, and visible without controller error injection', async ({ browser, request, page }, info) => {
    test.setTimeout(180000);
    const started = Date.now();
    const context = await browser.newContext({
      storageState: { cookies: [], origins: [] },
      viewport: { width: 430, height: 932 },
    });
    const mobilePage = await context.newPage();
    let native;
    let spans = [];
    try {
      await mobilePage.goto(mobile, { waitUntil: 'domcontentloaded' });
      const phone = mobilePage.locator('[data-phone]');
      await expect(phone).toBeVisible();
      const chatResponse = mobilePage.waitForResponse((response) => (
        new URL(response.url()).pathname === '/api/bank/chat'
        && response.request().method() === 'POST'
      ), { timeout: 120000 });
      await phone.locator('textarea').fill('解读一下朝朝盈这款产品');
      await phone.getByRole('button', { name: '发送', exact: true }).click();
      const chat = await chatResponse;
      native = {
        systemKey: 'mbank-demo',
        producer: 'mobile-ai-bank-agent',
        sessionId: new URL(chat.url()).searchParams.get('sessionId'),
        started,
        chatHttp: chat.status(),
        contentType: await chat.headerValue('content-type'),
      };
      expect(native.sessionId).toBeTruthy();
      fs.writeFileSync(info.outputPath('native-source.json'), JSON.stringify(native, null, 2));

      await expect.poll(async () => {
        spans = await nativeTraceSpans(request, native.sessionId);
        return spans.some((span) => isModelCall(span));
      }, { timeout: 45_000, intervals: [1000, 2000, 5000] }).toBe(true);

      const modelSpans = spans.filter(isModelCall);
      const matchingError = modelSpans.find((span) => (
        String(span.operationName).includes(errorModel) && isModelFailure(span)
      ));
      const successSpans = modelSpans.filter((span) => !isModelFailure(span));
      const safeSummary = {
        native,
        modelSpans: modelSpans.map((span) => ({
          operationName: span.operationName,
          statusCode: span.statusCode,
          errorType: span.attributes?.['error.type'] || null,
        })),
        matchingError: Boolean(matchingError),
      };
      fs.writeFileSync(info.outputPath('native-model-spans.json'), JSON.stringify(safeSummary, null, 2));
      if (successSpans.length && controlCapturePath) {
        fs.writeFileSync(controlCapturePath, JSON.stringify({
          ...native,
          successfulModelSpanCount: successSpans.length,
          systemKey: 'mbank-demo',
          providerProfile: 'models.wealth-interpret',
        }, null, 2));
      }
      if (failureCapturePath) {
        fs.writeFileSync(failureCapturePath, JSON.stringify(safeSummary, null, 2));
      }

      // A valid model call against the normal configuration must fail this exact
      // assertion; the invalid model phase must produce a real named ERROR span.
      expect(matchingError, `provider ERROR span for ${errorModel}`).toBeTruthy();

      expect(successSourcePath, 'a same-provider successful control is required').toBeTruthy();
      const success = JSON.parse(fs.readFileSync(successSourcePath, 'utf8'));
      expect(success.providerProfile).toBe('models.wealth-interpret');
      const controlSpans = await nativeTraceSpans(request, success.sessionId);
      expect(controlSpans.some((span) => (
        isModelCall(span) && !isModelFailure(span)
      )), 'real successful provider control span').toBe(true);

      let rawFacts = [];
      await expect.poll(() => {
        rawFacts = rawCounterFacts(native.started);
        return rawFacts.some((fact) => fact.metric_id === '__raw_llm_call_started'
            && Number(fact.metric_value) > 0)
          && rawFacts.some((fact) => fact.metric_id === '__raw_llm_call_failed'
            && Number(fact.metric_value) > 0);
      }, { timeout: 30_000, intervals: [1000, 2000, 5000] }).toBe(true);
      const startedFacts = rawFacts.filter((fact) => fact.metric_id === '__raw_llm_call_started'
        && Number(fact.metric_value) > 0);
      const failedFacts = rawFacts.filter((fact) => fact.metric_id === '__raw_llm_call_failed'
        && Number(fact.metric_value) > 0);
      for (const fact of [...startedFacts, ...failedFacts]) {
        expect(fact.system_key).toBe('mbank-demo');
        expect(fact.instrument_type).toBe('COUNTER');
        expect(['DELTA', 'CUMULATIVE']).toContain(fact.temporality);
        expect(fact.source).toBe('otlp-map-2026-10-15.1');
        expect(fact.source_series_key).toMatch(/^[a-f0-9]{64}$/);
        const tags = JSON.parse(fact.tags_json);
        expect(tags.model).toBeTruthy();
        expect(Object.keys(tags).sort()).toEqual(fact.metric_id === '__raw_llm_call_failed'
          ? ['error_type', 'model'] : ['model']);
      }

      const from = Math.min(success.started, native.started) - 5 * 60_000;
      const to = Date.now() + 60_000;
      const recentWindowStart = Math.floor(native.started / 300_000) * 300_000;
      let metricResponse;
      let metricBody;
      let rel018;
      let recentFailurePoint;
      await expect.poll(async () => {
        metricResponse = await request.post('/api/v1/metrics/query/batch', {
          data: {
            metricIds: ['REL-018'],
            from: new Date(from).toISOString(),
            to: new Date(to).toISOString(),
            step: '5m',
            systemKey: 'mbank-demo',
          },
        });
        if (!metricResponse.ok()) return false;
        metricBody = await metricResponse.json();
        rel018 = metricBody.data?.['REL-018'];
        recentFailurePoint = rel018?.points?.find((point) => (
          Date.parse(point.timestamp) >= recentWindowStart && Number(point.value) > 0
        ));
        return Boolean(recentFailurePoint);
      }, { timeout: 90_000, intervals: [2000, 5000, 10_000] })
        .toBe(true);
      expect(metricResponse.status()).toBe(200);
      expect(metricBody.meta?.applied_systems).toContain('mbank-demo');
      expect(rel018?.status).toBe('FRESH');
      fs.writeFileSync(info.outputPath('rel018-query.json'), JSON.stringify({
        status: rel018.status,
        source: rel018.source,
        latestObservedAt: rel018.latestObservedAt,
        points: rel018.points?.map((point) => ({
          timestamp: point.timestamp, value: point.value, count: point.count,
        })),
        recentFailurePoint: { timestamp: recentFailurePoint.timestamp, value: recentFailurePoint.value },
        appliedSystems: metricBody.meta?.applied_systems,
        internalOperandsHiddenFromPublicCatalog: true,
        rawStartedFactCount: startedFacts.length,
        rawFailedFactCount: failedFacts.length,
        rawStartedLatest: startedFacts[0],
        rawFailedLatest: failedFacts[0],
      }, null, 2));

      await page.goto(`${process.env.OBS_UI_BASE_URL}/catalog`, { waitUntil: 'domcontentloaded' });
      await expect(page.getByTestId('metrics-monitor-page')).toBeVisible({ timeout: 30_000 });
      const scopeSelector = page.getByTestId('system-scope-selector');
      const pageBatchPromise = page.waitForResponse((response) => {
        if (new URL(response.url()).pathname !== '/api/v1/metrics/query/batch'
            || response.request().method() !== 'POST') return false;
        try {
          const body = JSON.parse(response.request().postData() || '{}');
          return body.systemKey === 'mbank-demo' && body.metricIds?.includes('REL-018');
        } catch {
          return false;
        }
      }, { timeout: 30_000 });
      await scopeSelector.locator('.ant-select-selector').click();
      await page.getByRole('option', { name: 'mbank-demo', exact: true }).click();
      await expect(scopeSelector).toContainText('mbank-demo');
      const pageBatchResponse = await pageBatchPromise;
      expect(pageBatchResponse.status()).toBe(200);
      const pageBatchBody = await pageBatchResponse.json();
      const pageMetric = pageBatchBody.data?.['REL-018'];
      expect(pageBatchBody.meta?.applied_systems).toEqual(['mbank-demo']);
      expect(pageMetric?.status).toBe('FRESH');
      const pagePoints = pageMetric?.points || [];
      const weightedPagePoints = pagePoints.filter((point) => (
        Number.isFinite(Number(point.value)) && Number.isFinite(Number(point.count)) && Number(point.count) > 0
      ));
      const pageCount = weightedPagePoints.reduce((total, point) => total + Number(point.count), 0);
      expect(pageCount).toBeGreaterThan(0);
      const pageWeightedRatio = weightedPagePoints.reduce(
        (total, point) => total + Number(point.value) * Number(point.count), 0,
      ) / pageCount;
      fs.writeFileSync(info.outputPath('rel018-page-query.json'), JSON.stringify({
        appliedSystems: pageBatchBody.meta.applied_systems,
        status: pageMetric.status,
        source: pageMetric.source,
        latestObservedAt: pageMetric.latestObservedAt,
        weightedRatio: pageWeightedRatio,
        weightedPercent: pageWeightedRatio * 100,
        points: pagePoints.map((point) => ({ timestamp: point.timestamp, value: point.value, count: point.count })),
      }, null, 2));
      const search = page.getByPlaceholder('搜索指标名称 / ID / 口径');
      await search.fill('REL-018');
      const tile = page.getByTestId('metric-tile').filter({ hasText: 'REL-018' }).first();
      await expect(tile).toBeVisible({ timeout: 30_000 });
      await expect(tile.getByTestId('metric-value')).not.toHaveText('—', { timeout: 30_000 });
      await expect(tile.locator('canvas')).toHaveCount(1, { timeout: 30_000 });
      const displayedValueText = await tile.getByTestId('metric-value').textContent();
      const displayedValue = Number(String(displayedValueText || '').replace(/,/g, ''));
      expect(Number.isFinite(displayedValue)).toBe(true);
      expect(Math.abs(displayedValue - pageWeightedRatio * 100)).toBeLessThan(0.02);
      await page.screenshot({ path: info.outputPath('rel018-catalog.png'), fullPage: true });
      expect(startedFacts.length, 'persisted private started-counter facts').toBeGreaterThan(0);
      expect(failedFacts.length, 'persisted private failed-counter facts').toBeGreaterThan(0);
    } finally {
      await context.close();
    }
  });
});
