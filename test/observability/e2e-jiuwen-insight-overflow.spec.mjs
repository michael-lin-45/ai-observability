import fs from 'node:fs';
import { test, expect, absoluteAppUrl } from './auth.setup.mjs';

test('R13-NARROW: real center clicks and keyboard overflow reach all seven scoped insight tabs', async ({ page }) => {
  test.setTimeout(180000);
  await page.setViewportSize({ width: 900, height: 900 });
  const errors = [], slices = [];
  page.on('pageerror', error => errors.push(error.message));
  page.on('response', response => {
    const url = new URL(response.url());
    if (url.pathname.includes('/ai/insights/v2/tabs/') && url.searchParams.get('systemKey') === 'native-jiuwen') {
      slices.push(response.json().then(body => ({ status: response.status(), path: url.pathname, data: body.data })));
    }
  });
  await page.goto(absoluteAppUrl('/insight'), { waitUntil: 'domcontentloaded' });
  await page.getByTestId('system-scope-selector').locator('.ant-select-selector').click();
  await page.getByRole('option', { name: 'native-jiuwen', exact: true }).click();
  const tabs = ['智能诊断', '准确率分析', 'Agent 性能', 'Token 用量', '外部调用', '业务转化漏斗', '用户满意度'];
  const more = page.locator('.ant-tabs-nav-more');
  await expect(more).toBeVisible();
  // Actual keyboard activation, not force click or direct JavaScript invocation.
  await more.focus();
  await page.keyboard.press('Enter');
  const dropdown = page.getByRole('listbox', { name: 'expanded dropdown' });
  await expect(dropdown).toBeVisible();
  await page.keyboard.press('Escape');
  const interactions = [];
  for (const label of tabs) {
    const tab = page.getByRole('tab', { name: new RegExp(label) });
    const bounds = await tab.boundingBox(), overflow = await more.boundingBox();
    let method;
    if (bounds && overflow && bounds.x >= 0 && bounds.x + bounds.width <= overflow.x) {
      await tab.click(); // deliberately use the ordinary center click
      method = 'CENTER_CLICK';
    } else {
      await more.hover();
      const item = dropdown.getByRole('option', { name: new RegExp(label) });
      await expect(item).toBeVisible();
      await item.click();
      method = 'VISIBLE_OVERFLOW_MENU';
    }
    await expect(tab).toHaveAttribute('aria-selected', 'true');
    await expect(page.getByTestId('system-scope-selector')).toContainText('native-jiuwen');
    const pane = page.locator('.ant-tabs-tabpane-active');
    await expect(pane).toBeVisible();
    await expect(pane.locator('.ant-spin-spinning')).toHaveCount(0, { timeout: 30000 });
    await expect.poll(async () => (await pane.innerText()).trim().length).toBeGreaterThan(0);
    await page.keyboard.press('Escape');
    await page.mouse.move(20, 20);
    interactions.push({ label, method });
    await page.screenshot({ path: test.info().outputPath(`narrow-tab-${interactions.length}.png`) });
  }
  const width = await page.evaluate(() => ({ viewport: innerWidth, document: document.documentElement.scrollWidth }));
  const responses = await Promise.all(slices);
  fs.writeFileSync(test.info().outputPath('narrow-tab-matrix.json'), JSON.stringify({ interactions, width, errors, responses }, null, 2));
  expect(width.document).toBeLessThanOrEqual(width.viewport);
  expect(interactions.some(row => row.method === 'CENTER_CLICK')).toBe(true);
  expect(interactions.some(row => row.method === 'VISIBLE_OVERFLOW_MENU')).toBe(true);
  expect(responses.length).toBeGreaterThan(0);
  for (const response of responses) {
    expect(response.status).toBe(200);
    expect(response.data.appliedSystems).toEqual(['native-jiuwen']);
  }
  expect(errors).toEqual([]);
});
