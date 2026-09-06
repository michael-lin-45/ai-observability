import { test, expect } from '@playwright/test';

// Observability Vite is :8765. :5173 is bank-ui and will fail these markers.
test.describe('v3 remediation E2E', () => {
  test('E2E-001 sidebar session and insight routes render', async ({ page }) => {
    test.setTimeout(60000);
    await page.goto('/session', { waitUntil: 'domcontentloaded' });
    await expect(page).toHaveURL(/\/session/);
    await expect(page.getByText('会话回放', { exact: true }).first()).toBeVisible({ timeout: 20000 });
    await page.goto('/insight', { waitUntil: 'domcontentloaded' });
    await expect(page).toHaveURL(/\/insight/);
    await expect(page.getByText('AI 洞察', { exact: true }).first()).toBeVisible({ timeout: 20000 });
  });

  test('E2E-004 dashboard polling skips /metrics/realtime', async ({ page }) => {
    test.setTimeout(45000);
    const realtimeHits = [];
    const batchHits = [];
    page.on('request', (req) => {
      const url = req.url();
      if (url.includes('/metrics/realtime')) {
        realtimeHits.push(url);
      }
      if (url.includes('/metrics/query/batch') || url.includes('/metrics/batch')) {
        batchHits.push(url);
      }
    });
    await page.goto('/dashboard', { waitUntil: 'domcontentloaded' });
    await page.waitForTimeout(5000);
    expect(realtimeHits, realtimeHits.join('\n')).toEqual([]);
  });
});
