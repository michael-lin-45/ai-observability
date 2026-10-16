import { test, expect } from './legacy.auth.setup.mjs';

const base = process.env.OBS_UI_BASE_URL || 'http://127.0.0.1:8765';

test.describe('observability live smoke', () => {
  test('core pages expose business observability surfaces', async ({ page }) => {
    // 遍历 7 个页面，容忍 vite dev 首次编译（如 /catalog）较慢
    test.setTimeout(120000);
    for (const [path, marker] of [
      ['/dashboard', '总览大屏'],
      ['/session', '会话回放'],
      ['/trace', '链路追踪'],
      ['/catalog', '指标全景'],
      ['/insight', 'AI 洞察'],
      ['/logs', '日志查询'],
      ['/alerts', '告警规则'],
    ]) {
      // domcontentloaded + 长超时：容忍 vite dev 首次编译新页面（如 /catalog）较慢
      await page.goto(`${base}${path}`, { waitUntil: 'domcontentloaded', timeout: 90000 });
      if (path === '/insight') {
        // AI 洞察是可配置的（★ 0915 起**缺省关闭**，服务重启后自动关）。
        // /insight 有两种合法终态：① 开关开着 ⇒ 渲染洞察页；② 开关关着 ⇒ <Navigate> 回落 /dashboard。
        // ★ 这里不能写「先 count() 再 toBeVisible()」的两步判断 —— 它跨了重定向时刻，是竞态：
        //   首帧侧栏会因 lib/obsSettings.js 的模块缺省（fail-open = true）**短暂渲染出「AI 洞察」**，
        //   于是 count() > 0；但等 20s 后重定向早已完成、该项已消失 ⇒ 报 "element(s) not found"。
        //   （0915 实测：本 spec 因此在缺省关闭后稳定变红。）
        //   改为只认**顶栏标题**（由 ROUTE_META 驱动，不受侧栏 fail-open 影响），并轮询等它落定。
        await expect.poll(
          () => page.locator('.app-topbar').first().innerText().catch(() => ''),
          { timeout: 30000 },
        ).toMatch(/AI 洞察|AI 业务可观测总览/);
        continue;
      }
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
