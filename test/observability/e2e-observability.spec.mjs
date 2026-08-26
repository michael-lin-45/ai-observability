import { test, expect } from '@playwright/test';

const base = process.env.OBS_UI_BASE_URL || 'http://127.0.0.1:8765';

test.describe('observability live smoke', () => {
  test('core pages expose business observability surfaces', async ({ page }) => {
    // 遍历 7 个页面，容忍 vite dev 首次编译（如 /catalog）较慢
    test.setTimeout(120000);
    for (const [path, marker] of [
      ['/dashboard', '总览大屏'],
      ['/session', '会话回放'],
      ['/trace', '链路追踪'],
      ['/catalog', '指标实时监控'],
      ['/insight', 'AI 洞察'],
      ['/logs', '日志查询'],
      ['/alerts', '告警规则'],
    ]) {
      // domcontentloaded + 长超时：容忍 vite dev 首次编译新页面（如 /catalog）较慢
      await page.goto(`${base}${path}`, { waitUntil: 'domcontentloaded', timeout: 90000 });
      await expect(page.getByText(marker, { exact: true }).first()).toBeVisible({ timeout: 20000 });
    }
  });

  test('mobile viewport does not introduce horizontal overflow', async ({ page }) => {
    await page.setViewportSize({ width: 390, height: 844 });
    await page.goto(`${base}/insight`);
    const widths = await page.evaluate(() => ({ scrollWidth: document.documentElement.scrollWidth, innerWidth: window.innerWidth }));
    expect(widths.scrollWidth).toBeLessThanOrEqual(widths.innerWidth);
  });
});
