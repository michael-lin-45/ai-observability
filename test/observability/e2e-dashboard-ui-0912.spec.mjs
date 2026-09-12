import { test, expect } from '@playwright/test';
import { mkdirSync, copyFileSync } from 'node:fs';
import { dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const base = process.env.OBS_UI_BASE_URL || 'http://127.0.0.1:8765';
const evidenceDir = resolve(fileURLToPath(dirname(import.meta.url)), '../../docs/tests/observability/evidence');

test.describe('dashboard UI 0912', () => {
  test('shows short names, spark, and diagnosis strip without demo counts', async ({ page }, testInfo) => {
    test.setTimeout(90000);
    await page.goto(`${base}/dashboard`, { waitUntil: 'domcontentloaded', timeout: 90000 });
    await expect(page.getByText('总览大屏').first()).toBeVisible({ timeout: 20000 });
    await expect(page.getByText('Token 消耗').first()).toBeVisible({ timeout: 20000 });
    await expect(page.getByText('访问用户量').first()).toBeVisible();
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
