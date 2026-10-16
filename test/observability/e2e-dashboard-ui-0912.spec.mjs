import { test, expect, postJson } from './legacy.auth.setup.mjs';
import { mkdirSync, copyFileSync } from 'node:fs';
import { dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const base = process.env.OBS_UI_BASE_URL || 'http://127.0.0.1:8765';
const api = process.env.OBS_API_BASE_URL || 'http://127.0.0.1:9090/api/v1';
const evidenceDir = process.env.OBS_E2E_EVIDENCE_DIR
  ? resolve(process.env.OBS_E2E_EVIDENCE_DIR)
  : resolve(fileURLToPath(dirname(import.meta.url)), '../../docs/tests/observability/evidence');

function unwrapList(body) {
  const data = body?.data;
  if (Array.isArray(data)) return data;
  if (Array.isArray(data?.metrics)) return data.metrics;
  return [];
}

function cardLabel(card, catalog) {
  const configured = String(card?.title || '').trim();
  if (configured) return configured;
  const expression = String(card?.primary?.expr || '');
  const metricId = expression.match(/[A-Z]{2,8}-\d{3}/)?.[0];
  return catalog.find((entry) => entry?.metricId === metricId)?.displayName || '';
}

test.describe('dashboard UI 0912', () => {
  test('shows short names, spark, and diagnosis strip without demo counts', async ({ page }, testInfo) => {
    test.setTimeout(90000);
    const [configResponse, catalogResponse] = await Promise.all([
      page.request.get(`${api}/display-config`),
      page.request.get(`${api}/metrics/catalog?includeLow=true`),
    ]);
    expect(configResponse.ok()).toBeTruthy();
    expect(catalogResponse.ok()).toBeTruthy();
    const configBody = await configResponse.json();
    const catalog = unwrapList(await catalogResponse.json());
    const zones = configBody.data?.dashboard?.zones || [];
    const visibleCards = zones
      .filter((zone) => !zone.hidden && zone.kind !== 'diagnosis')
      .flatMap((zone) => zone.cards || []);
    const expectedLabels = [...new Set(visibleCards.map((card) => cardLabel(card, catalog)).filter(Boolean))];
    expect(expectedLabels.length).toBeGreaterThan(0);

    const regressionMetricIds = ['QLT-011', 'AGT-002', 'RUN-024'];
    const configuredRegressionIds = regressionMetricIds.filter((metricId) => visibleCards.some((card) => {
      const expression = String(card?.primary?.expr || '');
      return expression === metricId || expression.includes(`(${metricId})`);
    }));
    expect(configuredRegressionIds.length).toBeGreaterThan(0);
    const batchResponsePromise = page.waitForResponse((response) => {
      if (new URL(response.url()).pathname !== '/api/v1/metrics/query/batch'
          || response.request().method() !== 'POST') return false;
      const ids = response.request().postDataJSON()?.metricIds || [];
      // The header also queries AGT-001; it is not the dashboard card batch.
      return configuredRegressionIds.every((id) => ids.includes(id));
    }, { timeout: 60000 });
    await page.goto(`${base}/dashboard`, { waitUntil: 'domcontentloaded', timeout: 90000 });
    await expect(page.getByText('总览大屏').first()).toBeVisible({ timeout: 20000 });
    // 展示配置允许用户将 AI 性能卡改为 RUN-024、知识库检索耗时或其它指标；
    // 这里以 live config + catalog 的当前标签为准，不把历史“Token 消耗”写死。
    for (const label of expectedLabels.slice(0, 2)) {
      await expect(page.getByText(label, { exact: true }).first()).toBeVisible({ timeout: 20000 });
    }
    // 这三张卡是当前回归重点。等批量查询真正收敛后再截图，否则页面标题虽已出现，
    // 指标请求仍可能在异步加载，旧用例会把一张全是“暂无数据”的截图误判为通过。
    const pageBatchResponse = await batchResponsePromise;
    expect(pageBatchResponse.ok()).toBeTruthy();
    const pageQuery = pageBatchResponse.request().postDataJSON();
    expect(Number.isFinite(Date.parse(pageQuery.from))).toBeTruthy();
    expect(Number.isFinite(Date.parse(pageQuery.to))).toBeTruthy();
    // Requery the exact page window and scope, not an unrelated rolling 6h.
    const regressionQuery = await postJson(page.request, `${api}/metrics/query/batch`, {
        ...pageQuery,
        metricIds: regressionMetricIds,
    });
    expect(regressionQuery.ok()).toBeTruthy();
    const regressionBody = await regressionQuery.json();
    for (const metricId of regressionMetricIds) {
      const configuredCard = visibleCards.find((card) => {
        const expression = String(card?.primary?.expr || '');
        return expression === metricId || expression.includes(`(${metricId})`);
      });
      if (!configuredCard) continue;
      expect(pageQuery.metricIds).toContain(metricId);
      const label = cardLabel(configuredCard, catalog);
      // The same label may also appear in the diagnosis strip. MetricCard's
      // root carries the catalog hint in a title attribute, so scope to that
      // root instead of relying on fragile parent depth.
      const card = page.locator('div[title]').filter({ hasText: label }).first();
      await expect(card).toBeVisible({ timeout: 20000 });
      // Only a FRESH/STALE result with a finite point is required to render a
      // spark.  NO_DATA and WAITING_* are legitimate governed states (for
      // example QLT-011 before any RAG retrieval) and must remain an honest
      // empty card instead of making the E2E test demand a fake curve.
      const item = regressionBody.data?.[metricId] || {};
      const points = Array.isArray(item.points) ? item.points : [];
      const hasFinitePoint = points.some((point) => Number.isFinite(Number(point?.value)));
      const hasAuthoritativeSeries = ['FRESH', 'STALE'].includes(item.status) && hasFinitePoint;
      if (hasAuthoritativeSeries) {
        // Catalog and batch requests resolve independently. Wait for the
        // spark itself (the authoritative non-empty rendering) before checking
        // its text; otherwise a transient first render can look missing.
        await expect(card.getByTestId('card-spark')).toHaveCount(1, { timeout: 30000 });
        await expect(card).not.toContainText('暂无数据', { timeout: 5000 });
      } else {
        await expect(card.getByTestId('card-spark')).toHaveCount(0, { timeout: 30000 });
        await expect(card).toContainText(/暂无数据|待数据源|需外部输入|待评测/, { timeout: 10000 });
      }
    }
    await expect(page.getByText('周期总输入Token 量 + 周期总输出Token 量')).toHaveCount(0);
    await expect(page.getByTestId('diagnosis-insight-strip')).toBeVisible();
    await expect(page.getByText('性能瓶颈')).toHaveCount(0);
    await expect(page.getByText('理财咨询 P95 超标')).toHaveCount(0);
    await expect(page.getByText('环比')).toHaveCount(0);
    await expect(page.getByText('较昨日')).toHaveCount(0);

    const shot = testInfo.outputPath('dashboard-ui-0912.png');
    await page.screenshot({ path: shot, fullPage: true });
    mkdirSync(evidenceDir, { recursive: true });
    copyFileSync(shot, resolve(evidenceDir, 'e2e-20260912-dashboard-ui.png'));
  });
});
