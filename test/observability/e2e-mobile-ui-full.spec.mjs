import { test, expect } from './legacy.auth.setup.mjs';
import { installMobileRoutes, messages, SCENE_CASES } from './mobile-ui-fixtures.mjs';

const MOBILE_URL = process.env.MOBILE_URL || 'http://127.0.0.1:5173/';

async function waitForSettledTracking(page) {
  await expect.poll(
    () => page.evaluate(() => {
      const state = window.__mbankTrackDiagnostics;
      return Boolean(state)
        && state.attempted === state.delivered + state.failed
        && state.lastStatus !== 'sending';
    }),
    { timeout: 20_000, intervals: [100, 250, 500] },
  ).toBe(true);
}

function watchConsole(page) {
  const errors = [];
  page.on('console', message => {
    if (message.type() === 'error') errors.push(message.text());
  });
  page.on('pageerror', error => errors.push(error.message));
  return errors;
}

for (const scene of SCENE_CASES) {
  test(`required scene ${scene.name} sends and renders ${scene.intent}`, async ({ page }) => {
    const captured = await installMobileRoutes(page);
    const errors = watchConsole(page);
    await page.setViewportSize({ width: 430, height: 932 });
    await page.goto(MOBILE_URL, { waitUntil: 'domcontentloaded' });
    const phone = page.locator('[data-phone]');
    await phone.locator('textarea').fill(scene.message);
    await phone.getByRole('button', { name: '发送', exact: true }).click();

    await expect.poll(() => messages(captured)).toContain(scene.message);
    await expect(phone.getByText(`场景已处理：${scene.name}`, { exact: true })).toBeVisible();
    await expect(phone.getByText(scene.displayIntent || scene.intent, { exact: true }).first()).toBeVisible();
    await expect.poll(() => captured.events.some(event => event.eventType === 'mbank_turn_outcome'
      && event.intent === scene.intent
      && event.result === scene.outcome
      && (!scene.outcomeReason || event.outcomeReason === scene.outcomeReason))).toBe(true);

    await waitForSettledTracking(page);
    expect(errors).toEqual([]);
  });
}

test('four tabs expose latest AI entrances and send their exact prompts', async ({ page }) => {
  const captured = await installMobileRoutes(page);
  const errors = watchConsole(page);
  await page.setViewportSize({ width: 1024, height: 768 });
  await page.goto(MOBILE_URL, { waitUntil: 'domcontentloaded' });
  const phone = page.locator('[data-phone]');

  for (const tab of ['对话', '转账', '理财', '账户']) {
    await expect(phone.getByRole('button', { name: tab, exact: true })).toBeVisible();
  }

  await phone.getByRole('button', { name: '转账', exact: true }).click();
  await expect(phone.getByText('让 AI 帮你转账', { exact: true })).toBeVisible();
  await expect(phone.getByRole('button', { name: /转给朋友/ })).toBeVisible();
  await phone.getByRole('button', { name: /转给朋友/ }).click();
  await expect.poll(() => messages(captured)).toContain('我要转账给朋友');

  await phone.getByRole('button', { name: '理财', exact: true }).click();
  await expect(phone.getByText('让 AI 解读我的理财', { exact: true })).toBeVisible();
  await phone.getByRole('button', { name: '看看全部产品', exact: true }).click();
  await expect.poll(() => messages(captured)).toContain('看看有什么理财产品');

  await phone.getByRole('button', { name: '账户', exact: true }).click();
  await expect(phone.getByText('让 AI 查我的账户', { exact: true })).toBeVisible();
  await phone.getByRole('button', { name: '资产配置分析', exact: true }).click();
  await expect.poll(() => messages(captured)).toContain('分析一下我的资产配置');

  await waitForSettledTracking(page);
  expect(errors).toEqual([]);
});

test('home and post-answer prompts emit separated exposure and click facts', async ({ page }) => {
  const captured = await installMobileRoutes(page);
  const errors = watchConsole(page);
  await page.setViewportSize({ width: 430, height: 932 });
  await page.goto(MOBILE_URL, { waitUntil: 'domcontentloaded' });
  const phone = page.locator('[data-phone]');

  await expect.poll(
    () => captured.events.filter(event => event.eventType === 'mbank_suggestion_impression'
      && event.page === 'home').length,
  ).toBe(4);
  await phone.getByRole('button', { name: '查一下我的账户余额', exact: true }).click();
  await expect(phone.getByText('已处理：查一下我的账户余额', { exact: true })).toBeVisible();
  await expect.poll(
    () => captured.events.filter(event => event.eventType === 'mbank_suggestion_impression'
      && event.page === 'post-answer').length,
  ).toBe(3);
  await phone.getByRole('button', { name: '我的理财收益怎么样', exact: true }).scrollIntoViewIfNeeded();
  await expect.poll(
    () => captured.events.filter(event => event.eventType === 'mbank_suggestion_impression'
      && event.page === 'post-answer').length,
  ).toBe(4);

  const samePrompt = phone.getByRole('button', { name: '查一下我的账户余额', exact: true });
  await expect(samePrompt).toBeVisible();
  await samePrompt.click();
  await expect.poll(
    () => captured.events.filter(event => event.eventType === 'mbank_suggestion_click').length,
  ).toBe(2);

  const homeClick = captured.events.find(event => event.eventType === 'mbank_suggestion_click'
    && event.page === 'home');
  const postClick = captured.events.find(event => event.eventType === 'mbank_suggestion_click'
    && event.page === 'post-answer');
  expect(homeClick).toMatchObject({ suggestionId: 'prompt-home-0', position: 0 });
  expect(postClick).toMatchObject({ suggestionId: 'prompt-post-answer-0', position: 0 });
  expect(homeClick.exposureId).not.toBe(postClick.exposureId);

  await waitForSettledTracking(page);
  expect(errors).toEqual([]);
});

test('all six rich-card kinds render and interactive cards send exact next turns', async ({ page }) => {
  const captured = await installMobileRoutes(page);
  const errors = watchConsole(page);
  await page.setViewportSize({ width: 430, height: 932 });
  await page.goto(MOBILE_URL, { waitUntil: 'domcontentloaded' });
  const phone = page.locator('[data-phone]');
  const input = phone.locator('textarea');
  await input.fill('展示全部卡片');
  await phone.getByRole('button', { name: '发送', exact: true }).click();

  for (const text of ['为您找到 1 款产品', '请选择扣款账户', '填写转账金额', '产品对比', '交易确认']) {
    await expect(phone.getByText(text, { exact: true }).first()).toBeVisible({ timeout: 20_000 });
  }
  await expect(phone.getByText('总资产 (元)', { exact: true })).toBeVisible();
  await expect(phone.getByText('385,300.50', { exact: true })).toBeVisible();
  await expect(phone.getByText('3.50%', { exact: true })).toBeVisible();
  await expect(phone.getByText('R3', { exact: true })).toBeVisible();

  const submit = phone.getByRole('button', { name: '确认转账', exact: true });
  await expect(submit).toBeDisabled();
  await phone.getByPlaceholder('请输入转账金额').fill('88');
  await phone.getByPlaceholder('备注（选填）').fill('红包');
  await expect(submit).toBeEnabled();
  await submit.click();
  await expect.poll(() => messages(captured)).toContain('转账88元，备注：红包');

  await waitForSettledTracking(page);
  expect(errors).toEqual([]);
});

test('product body emits open click, and feedback keeps only the latest successful state', async ({ page }) => {
  const captured = await installMobileRoutes(page);
  const errors = watchConsole(page);
  await page.setViewportSize({ width: 430, height: 932 });
  await page.goto(MOBILE_URL, { waitUntil: 'domcontentloaded' });
  const phone = page.locator('[data-phone]');
  await phone.locator('textarea').fill('展示产品卡');
  await phone.getByRole('button', { name: '发送', exact: true }).click();

  const resultCard = phone.locator('[data-result-card]').first();
  await expect(resultCard).toBeVisible();
  await resultCard.locator('button').first().click();
  await expect.poll(() => messages(captured)).toContain('解读一下稳利宝稳健版');
  const openClick = captured.events.find(event => event.eventType === 'mbank_result_card_click'
    && event.actionType === 'open');
  expect(openClick).toMatchObject({
    cardType: 'WEALTH_PRODUCT',
    searchId: expect.any(String),
    cardId: expect.any(String),
    exposureId: expect.any(String),
  });

  const answerBubble = phone.getByText('已处理：解读一下稳利宝稳健版', { exact: true })
    .locator('..')
    .locator('..');
  const like = answerBubble.getByRole('button', { name: /点赞/ });
  await like.click();
  await expect(answerBubble.getByRole('button', { name: /已赞/ })).toBeVisible();
  await answerBubble.getByRole('button', { name: /点踩/ }).click();
  await expect(answerBubble.getByRole('button', { name: /已踩/ })).toBeVisible();
  await expect.poll(() => captured.satisfaction.length).toBe(2);
  expect(captured.satisfaction.map(item => item.rating)).toEqual(['satisfied', 'unsatisfied']);
  expect(captured.satisfaction[0].messageId).toBe(captured.satisfaction[1].messageId);

  await waitForSettledTracking(page);
  expect(errors).toEqual([]);
});

for (const viewport of [
  { width: 390, height: 844 },
  { width: 430, height: 932 },
  { width: 1024, height: 768 },
]) {
  test(`viewport ${viewport.width}x${viewport.height} has no document overflow`, async ({ page }) => {
    await installMobileRoutes(page);
    const errors = watchConsole(page);
    await page.setViewportSize(viewport);
    await page.goto(MOBILE_URL, { waitUntil: 'domcontentloaded' });
    await expect(page.locator('[data-phone]')).toBeVisible();
    const widths = await page.evaluate(() => ({
      client: document.documentElement.clientWidth,
      scroll: document.documentElement.scrollWidth,
    }));
    expect(widths.scroll).toBeLessThanOrEqual(widths.client);
    expect(errors).toEqual([]);
  });
}
