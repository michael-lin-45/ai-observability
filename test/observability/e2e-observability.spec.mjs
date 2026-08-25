import { test, expect } from '@playwright/test';

const base = process.env.OBS_UI_BASE_URL || 'http://127.0.0.1:8765';

test.describe('observability live smoke', () => {
  test('core pages expose business observability surfaces', async ({ page }) => {
    for (const [path, marker] of [
      ['/dashboard', '总览大屏'],
      ['/sessions', '会话回放'],
      ['/traces', '链路追踪'],
      ['/insight', 'AI 洞察'],
      ['/logs', '日志查询'],
      ['/alerts', '告警规则'],
    ]) {
      await page.goto(`${base}${path}`);
      await expect(page.getByText(marker, { exact: true }).first()).toBeVisible();
    }
  });

  test('mobile viewport does not introduce horizontal overflow', async ({ page }) => {
    await page.setViewportSize({ width: 390, height: 844 });
    await page.goto(`${base}/insight`);
    const widths = await page.evaluate(() => ({ scrollWidth: document.documentElement.scrollWidth, innerWidth: window.innerWidth }));
    expect(widths.scrollWidth).toBeLessThanOrEqual(widths.innerWidth);
  });
});
