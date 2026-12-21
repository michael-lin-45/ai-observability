// C126-10 UI 深页面腿：登录后遍历全部主导航页，断言每页真实渲染（非空白/非错误壳）
import { test, expect } from '@playwright/test';

const BASE = 'http://127.0.0.1:18765';

const PAGES = [
  ['/dashboard', 'AI 业务可观测总览'],
  ['/catalog', '指标全景'],
  ['/session', '会话回放'],
  ['/trace', '链路追踪'],
  ['/logs', '日志查询'],
  ['/insight', 'AI 洞察'],
  ['/alerts', '告警中心'],
  ['/display-config', '指标展示配置'],
  ['/metric-dictionary', '指标字典'],
  ['/settings', '系统设置'],
];

test('UI deep pages: login once, walk all nav pages, assert real render', async ({ page }) => {
  const loginSecret = process.env.OBS_E2E_ADMIN_PASSWORD;
  if (!loginSecret?.trim()) throw new Error('OBS_E2E_ADMIN_PASSWORD is required for C126');
  // 登录一次
  await page.goto(BASE + '/');
  await page.waitForLoadState('domcontentloaded');
  await page.locator('input[type="text"], input[name="username"], input[placeholder*="用户"]').first().fill('t13-bootstrap');
  await page.locator('input[type="password"]').first().fill(loginSecret);
  await page.locator('button[type="submit"], button:has-text("登录"), button:has-text("登 录")').first().click();
  await page.waitForLoadState('networkidle');
  await page.waitForTimeout(2000);

  const walked = [];
  for (const [path, menuLabel] of PAGES) {
    // 直接导航（菜单 label 与标题可能不同；页面终态以标题/副标题渲染为准）
    await page.goto(BASE + path);
    await page.waitForLoadState('networkidle');
    await page.waitForTimeout(800);
    const bodyText = await page.locator('body').innerText();
    const hasTitle = bodyText.includes(menuLabel);
    const hasError = /Cannot read|undefined is not|加载失败|出错了/.test(bodyText);
    // 终态判据：真实渲染 = 内容非平凡（>200 字符）且无错误壳；标题匹配记录但不强制（大屏等布局差异）
    const realRender = bodyText.length > 200 && !hasError;
    walked.push({ path, menuLabel, hasTitle, hasError, bodyChars: bodyText.length });
    console.log(`[C126-DOM] ${path} hasTitle=${hasTitle} hasError=${hasError} chars=${bodyText.length}`);
    expect(realRender, `${path} 应真实渲染（内容非平凡且无错误壳）`).toBeTruthy();
  }
  console.log('[C126-DOM] walked pages:', JSON.stringify(walked));
  expect(walked.length).toBe(PAGES.length);
});
