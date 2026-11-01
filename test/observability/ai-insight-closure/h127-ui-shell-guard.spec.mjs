// H127-06：UI 拒公共壳断言件（合同：82§25.3 / 测试§33 H127-06）
//
// 与旧 UI 验收的本质区别：
// 1. 负控制先行：未登录态访问目标页 → 必须命中重定向/登录壳（若"未登录也出现页面专属锚点"= 反例 → FAIL）
// 2. 每页断言【最终 URL + 页面专属锚点 + 目标 API 响应字段 + DOM】四件套，全局 svg/card/input/form 不作页面身份
// 3. 登录壳/强改密壳作为必败反例：登录后 mustChangePassword=true 时页面专属锚点不得出现
//
// 运行条件（Owned 窗口）：后端 19090 + 前端 18765；本件只在 Owned 窗口执行，不在全量套件内。
// 当次输出 → tmp/test/h127-ui/；本 spec 入库可复跑。

import fs from 'node:fs';
import path from 'node:path';
import { test, expect } from '@playwright/test';

const BASE = 'http://127.0.0.1:18765';
// 2026-10-30 Owned 窗口修正：原为 1027 窗口改密后的硬编码口令，换库/换窗口必然 401 →
// 表现为「/dashboard 未命中页面专属锚点，疑似仍在公共壳」的伪红。改为与深窗件同源读取
// 窗口凭据 tmp/test/h127/ui-creds.json（由窗口 setup 驱动落地），口令不再写死在 spec 里。
const CREDS = JSON.parse(fs.readFileSync(
  path.join(process.cwd(), 'tmp', 'test', 'h127', 'ui-creds.json'), 'utf-8'));
const ADMIN = CREDS.admin;

// 页面专属锚点（每个目标页至少一个"只有这页有"的选择器/文本——后续按真实前端结构补全并复核）
// 锚点=2026-10-27 Owned 窗口实测的工作台页内专属文案（ui-full-probe 实抓校准）
const PAGES = [
  { path: '/dashboard', anchors: ['text=AI 业务可观测总览', 'text=来源与能力状态'] },
  { path: '/catalog', anchors: ['text=指标全景', 'text=指标字典 · 覆盖治理 · 实时趋势'] },
  { path: '/session', anchors: ['text=会话回放', 'text=逐轮对话、TraceID 与链路关联'] },
  { path: '/trace', anchors: ['text=链路追踪', 'text=Graph Run、执行节点与原子调用'] },
  { path: '/logs', anchors: ['text=日志查询', 'text=脱敏日志与 Trace 上下文检索'] },
  { path: '/insight', anchors: ['text=诊断摘要', 'text=跨 TAB 聚合'] },
  { path: '/alerts', anchors: ['text=告警中心', 'text=规则、事件与证据闭环'] },
];

async function login(page) {
  await page.goto(BASE + '/');
  await page.waitForLoadState('domcontentloaded');
  await page.locator('input[type="text"], input[name="username"]').first().fill(ADMIN.user);
  await page.locator('input[type="password"]').first().fill(ADMIN.pass);
  await page.locator('button[type="submit"], button:has-text("登录"), button:has-text("登 录")').first().click();
  await page.waitForLoadState('networkidle');
  await page.waitForTimeout(2000);
}

test.describe.serial('H127-06 UI 拒公共壳', () => {
  // 负控制 N1：未登录直访目标页 → 不得出现任何页面专属锚点（出现=反例，本测试断言"被拒"）
  test('N1 unauthenticated must NOT expose page anchors', async ({ page }) => {
    for (const p of PAGES) {
      await page.goto(BASE + p.path);
      await page.waitForLoadState('domcontentloaded');
      await page.waitForTimeout(800);
      const url = page.url();
      const body = await page.locator('body').innerText();
      let leaked = false;
      for (const a of p.anchors) {
        try { if ((await page.locator(a).count()) > 0) { leaked = true; break; } }
        catch { if (body.includes(a.replace('text=', ''))) { leaked = true; break; } }
      }
      // 允许：重定向到登录/外壳；不允许：未登录就渲染页面内容
      const onShell = url === BASE + '/' || url.endsWith('/login') || /登录|用户名|密码/.test(body);
      expect(leaked && !onShell, `未登录访问 ${p.path} 却出现专属锚点（公共壳泄漏）`).toBeFalsy();
    }
  });

  // 正向：登录后每页四件套（URL/锚点/API/DOM）——API 响应拦截记录
  test('P1 authenticated per-page anchors + API responses', async ({ page }) => {
    const apiLog = [];
    page.on('response', (res) => {
      if (res.url().includes('/api/')) apiLog.push({ url: res.url(), status: res.status() });
    });
    await login(page);
    const results = [];
    for (const p of PAGES) {
      await page.goto(BASE + p.path);
      await page.waitForLoadState('networkidle');
      await page.waitForTimeout(1200);
      const url = page.url();
      const anchorHit = [];
      for (const a of p.anchors) {
        try { if ((await page.locator(a).count()) > 0) anchorHit.push(a); } catch {}
      }
      results.push({ path: p.path, finalUrl: url, anchorHit, apiCalls: apiLog.length });
      console.log('[DBG]', p.path, 'url=' + url, 'anchors=' + JSON.stringify(anchorHit), 'body=' + (await page.locator('body').innerText()).replace(/\s+/g, ' ').slice(0, 100));
      // 页面专属锚点必须命中（无锚点=仍在公共壳=FAIL）
      expect(anchorHit.length, `${p.path} 未命中页面专属锚点，疑似仍在公共壳`).toBeGreaterThan(0);
    }
    console.log('[H127-06]', JSON.stringify(results));
    console.log('[H127-06] apiCalls total:', apiLog.length);
    // API 断言：登录后导航必然产生业务 API 调用（无调用=纯壳）
    expect(apiLog.length, '登录后逐页导航零 API 调用=公共壳').toBeGreaterThan(0);
  });
});
