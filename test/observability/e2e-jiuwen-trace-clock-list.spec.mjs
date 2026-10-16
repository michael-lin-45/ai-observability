import fs from 'node:fs';
import { test, expect, absoluteAppUrl } from './auth.setup.mjs';

test('retained native Java cancellation: raw positive root stays intact while list/detail/page E2E are unavailable', async ({ page, request }) => {
  test.skip(!process.env.JIUWEN_CLOCK_REGRESSION_TRACE, 'Requires an actually observed retained clock-marked native trace, not a synthetic substitute.');
  test.setTimeout(90000);
  const id = process.env.JIUWEN_CLOCK_REGRESSION_TRACE;
  expect(id).toMatch(/^[a-f0-9]{32}$/);
  const detailResponse = await request.get('/api/v1/traces/' + id);
  expect(detailResponse.status()).toBe(200);
  const detail = (await detailResponse.json()).data;
  const roots = detail.spanTree.filter(s => !s.parentSpanId && s.spanKind === 'HTTP');
  expect(roots).toHaveLength(1);
  expect(roots[0].durationMs).toBeGreaterThan(0);
  expect(roots[0].clockSkewReason).toContain('CLOCK_SKEW_OUT_OF_ORDER');
  expect(detail).toMatchObject({ durationMs: null, durationStatus: 'UNAVAILABLE', durationReason: 'CLOCK_SKEW' });
  const listResponse = await request.get('/api/v1/traces', { params: { systemKey: 'java-jiuwen', traceId: id } });
  expect(listResponse.status()).toBe(200);
  const list = (await listResponse.json()).data;
  expect(list.content).toHaveLength(1);
  expect(list.content[0]).toMatchObject({ traceId: id, durationMs: null, durationStatus: 'UNAVAILABLE', durationReason: 'CLOCK_SKEW' });
  await page.goto(absoluteAppUrl('/trace'), { waitUntil: 'domcontentloaded' });
  await page.getByPlaceholder('trace.id', { exact: true }).fill(id);
  await page.getByRole('button', { name: '查询', exact: true }).click();
  const row = page.locator('tbody tr').filter({ hasText: id.slice(0, 8) });
  await expect(row).toHaveCount(1);
  await expect(row.getByText('不可用', { exact: true })).toHaveAttribute('title', 'CLOCK_SKEW');
  await page.screenshot({ path: test.info().outputPath('java-retained-clock-list.png') });
  await row.getByText('查看', { exact: true }).click();
  await expect(page.getByTestId('tvd-trace-id')).toHaveText(id);
  await expect(page.locator('b[title="CLOCK_SKEW"]')).toHaveText('不可用');
  await expect(page.locator('#tvd-axis')).toContainText('无可信时间尺度');
  await expect(page.locator('#tvd-axis .tick, #tvd-wfview .tvd-bar')).toHaveCount(0);
  await expect(page.getByTestId('tvd-e2eline')).toHaveCount(0);
  await page.screenshot({ path: test.info().outputPath('java-retained-clock-detail.png') });
  fs.writeFileSync(test.info().outputPath('java-retained-clock-proof.json'), JSON.stringify({
    kind: 'retained-actual-native-java-trace', traceId: id, detail, list,
  }, null, 2));
});
