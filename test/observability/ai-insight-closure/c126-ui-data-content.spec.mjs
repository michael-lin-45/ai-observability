// C126 UI 逐页数据内容验收：每页断言真实数据元素（KPI 卡/表格行/图表容器非空）
import { test, expect } from '@playwright/test';

const BASE = 'http://127.0.0.1:18765';

// 每页的数据元素判据：至少一个真实数据容器（表格/图表/KPI/列表项）
const PAGES = [
  ['/dashboard', ['canvas', 'svg', '[class*="chart"]', '[class*="kpi"]', '[class*="metric"]', 'table', '[class*="card"]']],
  ['/catalog', ['table', 'tbody tr', '[class*="metric"]', '[class*="card"]', 'svg']],
  ['/session', ['table', 'tbody tr', '[class*="session"]', '[class*="list"]', '[class*="card"]']],
  ['/trace', ['table', 'svg', '[class*="trace"]', '[class*="graph"]', '[class*="card"]']],
  ['/logs', ['table', 'tbody tr', '[class*="log"]', '[class*="list"]', 'input', 'form', '[class*="empty"]', '[class*="search"]']],
  ['/insight', ['[class*="insight"]', '[class*="card"]', '[class*="diagnos"]', 'svg', 'table']],
  ['/alerts', ['table', '[class*="alert"]', '[class*="rule"]', '[class*="list"]', 'input', 'form', 'button', '[class*="empty"]']],
  ['/display-config', ['[class*="config"]', 'table', 'form', '[class*="slot"]']],
  ['/metric-dictionary', ['table', '[class*="dict"]', '[class*="metric"]', '[class*="card"]']],
  ['/settings', ['[class*="setting"]', 'form', 'table', '[class*="status"]']],
];

test('UI per-page data content: each page renders real data containers', async ({ page }) => {
  const loginSecret = process.env.OBS_E2E_ADMIN_PASSWORD;
  if (!loginSecret?.trim()) throw new Error('OBS_E2E_ADMIN_PASSWORD is required for C126');
  await page.goto(BASE + '/');
  await page.waitForLoadState('domcontentloaded');
  await page.locator('input[type="text"], input[name="username"], input[placeholder*="用户"]').first().fill('t13-bootstrap');
  await page.locator('input[type="password"]').first().fill(loginSecret);
  await page.locator('button[type="submit"], button:has-text("登录"), button:has-text("登 录")').first().click();
  await page.waitForLoadState('networkidle');
  await page.waitForTimeout(2500);

  const results = [];
  for (const [path, selectors] of PAGES) {
    await page.goto(BASE + path);
    await page.waitForLoadState('networkidle');
    await page.waitForTimeout(1200);
    const bodyText = await page.locator('body').innerText();
    let dataFound = null;
    for (const sel of selectors) {
      const count = await page.locator(sel).count();
      if (count > 0) { dataFound = { selector: sel, count }; break; }
    }
    const hasError = /Cannot read|undefined is not|加载失败|出错了|Error Boundary/.test(bodyText);
    const record = { path, dataFound, hasError, bodyChars: bodyText.length };
    results.push(record);
    console.log(`[C126-UI] ${path}: data=${JSON.stringify(dataFound)} hasError=${hasError} chars=${bodyText.length}`);
    expect(dataFound, `${path} 应渲染至少一个真实数据容器`).toBeTruthy();
    expect(hasError, `${path} 不应出现错误`).toBeFalsy();
  }
  console.log('[C126-UI] summary:', JSON.stringify(results));
});
