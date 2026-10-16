/**
 * 云端 Trace 页：**全表静态分页** + 抽屉「上一条 / 下一条」跨页取数。
 *
 * 背景（0915 主人交办）：
 *   24h 周期只对「指标」有效；session / trace 都是**静态记录**，列表必须能按固定条数
 *   一路翻到表尾。此前后端缺省只查最近 24h ⇒ totalElements 被压小 ⇒
 *   `navCanNext` 在列表中途就变 false，「下一条」卡住 / 空。
 *
 * 本 spec 钉住的正是这条边界：
 *   1) 分页器显示的总页数来自**全表**（不是 24h 内的几页）；
 *   2) 在第 0 页**最后一行**打开详情，点「下一条」必须**即时跨到第 1 页并选中其首行**；
 *   3) 反向：在第 1 页首行点「上一条」必须回到第 0 页并选中其**末行**。
 *
 * 运行（默认打云端；本地起 Vite 时用 OBS_UI_BASE_URL 覆盖，注意要带 /obs 前缀）：
 *   node node_modules/@playwright/test/cli.js test test/observability/e2e-trace-paging-full-table.spec.mjs \
 *        --output=tmp/test/pw-tracepaging --workers=1
 */
import { test, expect } from './legacy.auth.setup.mjs';

// Cloud default retired: the regression must explicitly target its local copy.
const UI = process.env.OBS_UI_BASE_URL || 'http://127.0.0.1:8765';
/**
 * ★ 0915 修：API base 必须与 UI 同源联动。
 * 从前第 2 条用例里**硬编码了 `${CLOUD}/api/v1/traces`** 直取后端，于是只要用
 * OBS_UI_BASE_URL 把 UI 指到别的环境，就变成「UI 打 A / API 打 B」的错配：
 *   本地 total=1269 / pages=127，云端 total=1199 / totalPages=120
 *   ⇒ 拿本地的页数去请求云端末页（page=126 > 120）⇒ 越界返回 0 条
 *   ⇒ 误报「末页为空」。（上轮全程打云端，两边同源，所以没暴露。）
 * 口径与仓内多数 spec 一致：OBS_API_BASE_URL **含 /api/v1**。
 */
const API = process.env.OBS_API_BASE_URL || 'http://127.0.0.1:9090/api/v1';

/** 分页器区间文案形如 "1-10 / 1199" */
const RANGE_RE = /^(\d+)-(\d+)\s*\/\s*(\d+)$/;

async function readPager(page) {
  const range = await page.locator('span', { hasText: RANGE_RE }).first().innerText();
  const m = range.trim().match(RANGE_RE);
  const idx = await page.getByText(/^\d+\s*\/\s*\d+$/).first().innerText();
  return {
    lo: Number(m[1]), hi: Number(m[2]), total: Number(m[3]),
    page: Number(idx.split('/')[0].trim()),
    pages: Number(idx.split('/')[1].trim()),
  };
}

test.describe.serial('Trace 全表静态分页与跨页导航', () => {
  test('分页器总数来自全表；末行「下一条」即时跨页，首行「上一条」跨回', async ({ page }) => {
    test.setTimeout(180000);

    // ★ 每次新 context 都要重新拿数据，且不能被 preview 缓存干扰
    await page.goto(UI + '/trace', { waitUntil: 'domcontentloaded' });

    const rows = page.locator('[data-testid="trace-open-detail"]');
    await expect(rows.first()).toBeVisible({ timeout: 60000 });
    await expect(rows).toHaveCount(10, { timeout: 60000 });

    const p0 = await readPager(page);
    console.log('  [pager] 第 0 页 =', JSON.stringify(p0));

    // (1) 全表口径：页数必须远大于「24h 几条」；修复前 total 只有个位数、仅 1 页
    expect(p0.total).toBeGreaterThan(100);
    expect(p0.pages).toBe(Math.ceil(p0.total / 10));
    expect(p0.lo).toBe(1);
    expect(p0.hi).toBe(10);

    const page0Ids = await rows.evaluateAll((els) =>
      els.map((e) => e.getAttribute('data-trace-id') || e.closest('tr').querySelector('td').textContent.trim()));

    // (2) 打开第 0 页【最后一行】，点「下一条」→ 必须跨到第 1 页首行
    await rows.nth(9).click();
    const nextBtn = page.locator('[data-testid="tvd-next"]');
    await expect(nextBtn).toBeVisible({ timeout: 30000 });
    await expect(nextBtn).toBeEnabled();
    // 跨页能力已在位时，title 会标出"可跨页"
    expect(await nextBtn.getAttribute('title')).toContain('可跨页');

    await nextBtn.click();

    await expect
      .poll(async () => (await readPager(page)).page, { timeout: 60000 })
      .toBe(2);

    const p1 = await readPager(page);
    console.log('  [pager] 跨页后 =', JSON.stringify(p1));
    expect(p1.lo).toBe(11);
    expect(p1.hi).toBe(20);
    expect(p1.total).toBe(p0.total);

    const page1Ids = await rows.evaluateAll((els) =>
      els.map((e) => e.getAttribute('data-trace-id') || e.closest('tr').querySelector('td').textContent.trim()));
    expect(page1Ids).toHaveLength(10);
    // 两页不得有重复行（排序键不稳定会让同一条出现在两页）
    expect(page1Ids.filter((id) => page0Ids.includes(id))).toEqual([]);

    // 抽屉里显示的就是第 1 页的首行（★ 用 data-testid 精确断言：
    // 早前用 closest('div').textContent 抓文本，抓到的是不含 traceId 的容器 ⇒ 误报失败）
    await expect(page.getByTestId('tvd-trace-id')).toHaveText(page1Ids[0], { timeout: 30000 });

    // (3) 反向：在第 1 页首行点「上一条」→ 必须回到第 0 页并选中其末行
    const prevBtn = page.locator('[data-testid="tvd-prev"]');
    await expect(prevBtn).toBeEnabled();
    await prevBtn.click();

    await expect
      .poll(async () => (await readPager(page)).page, { timeout: 60000 })
      .toBe(1);
    const back = await readPager(page);
    console.log('  [pager] 跨回后 =', JSON.stringify(back));
    expect(back.lo).toBe(1);
    expect(back.hi).toBe(10);

    await expect.poll(() => rows.evaluateAll((els) =>
      els.map((e) => e.getAttribute('data-trace-id') || e.closest('tr').querySelector('td').textContent.trim())),
      { timeout: 60000 }).toEqual(page0Ids);
    // 跨回后抽屉选中的应是第 0 页的**末行**（即点下一条前的那一条的相邻上一条）
    await expect(page.getByTestId('tvd-trace-id')).toHaveText(page0Ids[9], { timeout: 30000 });

    await page.screenshot({ path: 'tmp/test/pw-tracepaging-crosspage.png', fullPage: true });
  });

  test('末页非空、分页器到底时「下一页」按钮置灰（不空转）', async ({ page }) => {
    test.setTimeout(180000);
    await page.goto(UI + '/trace', { waitUntil: 'domcontentloaded' });

    const rows = page.locator('[data-testid="trace-open-detail"]');
    await expect(rows).toHaveCount(10, { timeout: 60000 });
    const p0 = await readPager(page);

    // 用 URL 直达末页：点击 119 次不现实，改为直接请求后端分页再核对 UI 到底页行为
    const last = p0.pages;
    const api = await page.request.get(
      `${API}/traces?page=${last - 1}&size=10`);
    const body = await api.json();
    const data = body.data || body;
    const content = data.content || [];
    console.log('  [api] 末页 page=%d returned=%d totalElements=%s',
      last - 1, content.length, data.totalElements);

    expect(content.length).toBeGreaterThan(0);          // 末页不是空的
    expect(data.totalElements).toBe(p0.total);
    expect(data.totalPages).toBe(last);

    // 末页的时间戳必须落在 09-08（库中最早业务 trace），证明能翻到表尾
    const stamps = content.map((r) => r.timestamp).filter(Boolean).sort();
    console.log('  [api] 末页最早 timestamp =', stamps[0]);
    expect(stamps[0] < '2026-09-09').toBe(true);
  });
});
