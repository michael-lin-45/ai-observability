import fs from 'node:fs';
import path from 'node:path';
import { test, expect, postJson } from './legacy.auth.setup.mjs';

const ui = process.env.OBS_UI_BASE_URL || 'http://127.0.0.1:8765';
const api = process.env.OBS_API_BASE_URL || 'http://127.0.0.1:9090/api/v1';
const artifacts = path.resolve(process.env.OBS_E2E_ARTIFACTS_DIR || 'tmp/test/metric-dictionary-20260911');

test.describe.configure({ mode: 'serial' });

function data(body) {
  return body?.data ?? body;
}

async function currentDraftCount(request) {
  const response = await request.get(`${api}/metric-dictionary/entries?page=0&size=1`);
  expect(response.ok()).toBeTruthy();
  const body = data(await response.json());
  return Number(body?.total || 0);
}

async function openDictionary(page, request) {
  await page.goto(`${ui}/metric-dictionary`, { waitUntil: 'domcontentloaded', timeout: 90_000 });
  await expect(page.getByTestId('metric-dictionary-page')).toBeVisible({ timeout: 30_000 });
  // The catalog is versioned and may grow (RUN-008 was added after the original
  // 95-item baseline). Compare the summary with the live draft envelope instead
  // of freezing an obsolete count in the browser contract.
  const expected = await currentDraftCount(request);
  await expect(page.getByTestId('dictionary-total')).toHaveText(String(expected), { timeout: 30_000 });
  return expected;
}

async function closeImport(page) {
  const close = page.getByRole('button', { name: '关闭导入' });
  if (await close.isVisible().catch(() => false)) await close.click();
}

test.beforeAll(() => fs.mkdirSync(artifacts, { recursive: true }));

test('页面、菜单顺序、组合筛选和多种视口布局无整页横向溢出', async ({ page, request }) => {
  const unexpectedConsoleErrors = [];
  page.on('console', (entry) => { if (entry.type() === 'error') unexpectedConsoleErrors.push(entry.text()); });
  await openDictionary(page, request);

  const displayConfig = page.getByText('指标展示配置', { exact: true });
  const dictionary = page.getByText('指标字典', { exact: true }).first();
  const settings = page.getByText('系统设置', { exact: true });
  expect(await displayConfig.evaluate((node, next) => Boolean(node.compareDocumentPosition(next) & Node.DOCUMENT_POSITION_FOLLOWING), await dictionary.elementHandle())).toBeTruthy();
  expect(await dictionary.evaluate((node, next) => Boolean(node.compareDocumentPosition(next) & Node.DOCUMENT_POSITION_FOLLOWING), await settings.elementHandle())).toBeTruthy();

  const toolbar = page.locator('.metric-dictionary-toolbar');
  const topRow = toolbar.locator('.metric-dictionary-toolbar-top');
  const filterBar = toolbar.locator('.metric-dictionary-filters');
  await expect(topRow.locator('[aria-label="搜索指标"]')).toBeVisible();
  await expect(topRow.getByRole('button', { name: '新建指标' })).toBeVisible();
  expect(await topRow.evaluate((element) => element.nextElementSibling?.classList.contains('metric-dictionary-filters'))).toBeTruthy();
  const defaultFilterLabels = await filterBar.locator('.ant-select-selection-item').allTextContents();
  expect(defaultFilterLabels).toEqual(['一级维度', '二级维度', '数据来源', '实现方式', '业务优先级', '实现状态']);
  expect(defaultFilterLabels.some((label) => label.includes('全部'))).toBeFalsy();

  // Ant Select 的可见 selection-item 会覆盖内部 search input，使用 force 点击其可交互入口。
  const dimensionSelect = page.getByRole('combobox', { name: '一级维度' });
  await dimensionSelect.click({ force: true });
  // 一级维度只有 7 项且禁用虚拟化，直接按标签选择，不依赖 facet 返回顺序。
  await page.getByRole('option', { name: /^D6 \(/ }).click();
  await page.getByLabel('搜索指标').fill('BUS-001');
  await expect(page.getByText('BUS-001', { exact: true })).toBeVisible();

  for (const viewport of [
    { width: 594, height: 442 }, { width: 1024, height: 768 }, { width: 1366, height: 768 }, { width: 1557, height: 900 },
  ]) {
    await page.setViewportSize(viewport);
    const filterLayout = await filterBar.evaluate((element) => ({
      display: getComputedStyle(element).display,
      flexWrap: getComputedStyle(element).flexWrap,
      childTops: Array.from(element.children).map((child) => Math.round(child.getBoundingClientRect().top)),
    }));
    expect(filterLayout.display, `${viewport.width}px filter display`).toBe('flex');
    expect(filterLayout.flexWrap, `${viewport.width}px filter wrapping`).toBe('nowrap');
    expect(new Set(filterLayout.childTops).size, `${viewport.width}px filter row count`).toBe(1);
    const dimensions = await page.evaluate(() => ({
      clientWidth: document.documentElement.clientWidth,
      scrollWidth: document.documentElement.scrollWidth,
    }));
    expect(dimensions.scrollWidth, `${viewport.width}px root overflow`).toBeLessThanOrEqual(dimensions.clientWidth);
  }
  await page.screenshot({ path: path.join(artifacts, 'metric-dictionary-main-1557.png'), fullPage: true });
  expect(unexpectedConsoleErrors).toEqual([]);
});

test('草稿新建删除、编辑发布，并从历史版本恢复原定义', async ({ page, request }) => {
  await openDictionary(page, request);

  // 用例末尾要把字典恢复到「进入本用例之前」的状态，所以基线必须在动手改动之前抓取。
  // 禁止硬编码 2026-09-11.1（功能发布基线）——那会把功能基线之后入库的内容（如 SLO 阈值回灌）
  // 一起回滚掉，等于每次跑 E2E 都静默销毁一版字典数据。见设计 28 §问题处理及跟踪记录 Q13。
  const versionsBefore = data(await (await request.get(`${api}/metric-dictionary/versions`)).json());
  const baseline = versionsBefore.find((version) => version.state === 'ACTIVE');
  expect(baseline, '字典必须存在 ACTIVE 版本，否则用例无法回滚到测试前状态').toBeTruthy();

  await page.getByRole('button', { name: '新建指标' }).click();
  await page.getByLabel('指标 ID').fill('TST-001');
  await page.getByLabel('指标名称').fill('E2E 临时指标');
  await page.getByLabel('编辑一级维度').fill('D7');
  await page.getByLabel('编辑二级维度').fill('自动化测试');
  await page.getByLabel('待补契约').fill('E2E 临时记录，不接入生产数据源');
  await page.getByRole('button', { name: '保存到草稿' }).click();
  await expect(page.getByText('已保存到草稿')).toBeVisible();
  await page.getByLabel('搜索指标').fill('TST-001');
  await expect(page.getByText('TST-001', { exact: true })).toBeVisible();
  await page.getByRole('button', { name: '删除 TST-001' }).click();
  await page.getByRole('button', { name: '删除草稿项' }).click();
  await expect(page.getByText('已从草稿删除')).toBeVisible();

  await page.getByLabel('搜索指标').fill('RUN-024');
  await expect(page.getByText('RUN-024', { exact: true })).toBeVisible();
  await page.getByRole('button', { name: '编辑 RUN-024' }).click();
  const metricId = page.getByLabel('指标 ID');
  await expect(metricId).toBeDisabled();
  await page.getByLabel('指标名称').fill('单轮交互平均总Token（E2E）');
  await page.getByRole('button', { name: '保存到草稿' }).click();
  await expect(page.getByText('单轮交互平均总Token（E2E）')).toBeVisible();

  await page.getByRole('button', { name: '发布草稿' }).click();
  await page.getByLabel('变更摘要').fill('E2E 验证原子发布与版本切换');
  await page.getByRole('button', { name: '确认发布' }).click();
  await expect(page.getByText('指标字典已发布')).toBeVisible({ timeout: 30_000 });
  const activeAfterPublish = data(await (await request.get(`${api}/metrics/catalog?includeLow=true`)).json());
  const publishedRows = Array.isArray(activeAfterPublish) ? activeAfterPublish : activeAfterPublish.metrics;
  expect(publishedRows.find((row) => row.metricId === 'RUN-024')?.displayName).toBe('单轮交互平均总Token（E2E）');

  const draft = data(await (await request.get(`${api}/metric-dictionary/entries?page=0&size=1`)).json());
  let response = await postJson(request, `${api}/metric-dictionary/restore`, {
    versionId: baseline.id, revision: draft.revision,
  });
  expect(response.ok(), await response.text()).toBeTruthy();
  const restoredDraft = data(await (await request.get(`${api}/metric-dictionary/entries?page=0&size=1`)).json());
  response = await postJson(request, `${api}/metric-dictionary/publish`, {
    revision: restoredDraft.revision, changeSummary: `E2E 恢复进入用例前的 ACTIVE 基线 ${baseline.versionCode}`,
  });
  expect(response.ok(), await response.text()).toBeTruthy();
  const activeAfterRestore = data(await (await request.get(`${api}/metrics/catalog?includeLow=true`)).json());
  const restoredRows = Array.isArray(activeAfterRestore) ? activeAfterRestore : activeAfterRestore.metrics;
  expect(restoredRows.find((row) => row.metricId === 'RUN-024')?.displayName).toBe('单轮交互平均总Token');
});

test('导出 XLSX 后整表预检和提交保持零差异', async ({ page, request }) => {
  await openDictionary(page, request);
  const releaseCheck = data(await (await request.get(`${api}/metric-dictionary/release-check`)).json());
  expect(releaseCheck.status).toBe('READY');
  const downloadPromise = page.waitForEvent('download');
  await page.getByRole('button', { name: '导出 ACTIVE' }).click();
  const download = await downloadPromise;
  const exportPath = path.join(artifacts, 'export.xlsx');
  await download.saveAs(exportPath);
  expect(fs.statSync(exportPath).size).toBeGreaterThan(1_000);

  await page.getByRole('button', { name: '导入整表' }).click();
  await page.locator('input[type=file]').setInputFiles(exportPath);
  await page.getByRole('button', { name: '预检文件' }).click();
  await expect(page.getByText('错误').locator('..').getByText('0', { exact: true })).toBeVisible({ timeout: 30_000 });
  await page.getByRole('button', { name: '提交到草稿' }).click();
  await expect(page.getByText('整表已导入草稿')).toBeVisible({ timeout: 30_000 });
  await page.screenshot({ path: path.join(artifacts, 'metric-dictionary-after-import.png'), fullPage: true });
  await closeImport(page);
});

test('技术契约变更在发布前被闸门拦截并可安全重置', async ({ page, request }) => {
  await openDictionary(page, request);
  await page.getByLabel('搜索指标').fill('RUN-024');
  await expect(page.getByText('RUN-024', { exact: true })).toBeVisible();
  await page.getByRole('button', { name: '编辑 RUN-024' }).click();
  await page.getByLabel('规范名称').fill('ai.agent.token.total.e2e.changed');
  await page.getByRole('button', { name: '保存到草稿' }).click();
  await expect(page.getByText('已保存到草稿')).toBeVisible();

  const gate = data(await (await request.get(`${api}/metric-dictionary/release-check`)).json());
  expect(gate.status).toBe('REQUIRES_DEPLOYMENT');
  expect(gate.changes.some((change) => change.metricId === 'RUN-024' && change.field === 'canonicalName')).toBeTruthy();

  await page.getByRole('button', { name: '发布草稿' }).click();
  await expect(page.getByText(/技术契约变更需要先部署/)).toBeVisible();
  await page.getByLabel('变更摘要').fill('E2E 应拒绝技术契约热发布');
  await expect(page.getByRole('button', { name: '确认发布' })).toBeDisabled();
  await page.getByRole('button', { name: /取\s*消/ }).last().click();

  const draft = data(await (await request.get(`${api}/metric-dictionary/entries?page=0&size=1`)).json());
  const reset = await postJson(request, `${api}/metric-dictionary/reset`, { revision: draft.revision });
  expect(reset.ok(), await reset.text()).toBeTruthy();
});

test('损坏的 XLSX 被拒绝且草稿仍为当前项数', async ({ page, request }) => {
  const invalidPath = path.join(artifacts, 'invalid.xlsx');
  fs.writeFileSync(invalidPath, 'not-an-xlsx');
  const expected = await openDictionary(page, request);
  await page.getByRole('button', { name: '导入整表' }).click();
  await page.locator('input[type=file]').setInputFiles(invalidPath);
  await page.getByRole('button', { name: '预检文件' }).click();
  await expect(page.getByText(/请求失败|failed|指标字典|workbook/i).last()).toBeVisible({ timeout: 30_000 });
  await closeImport(page);
  await expect(page.getByTestId('dictionary-total')).toHaveText(String(expected));
});
