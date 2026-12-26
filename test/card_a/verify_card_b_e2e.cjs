const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { execFileSync } = require('node:child_process');
const { chromium } = require(process.env.PW_CORE);

const work = process.env.CARD_WORK;
if (!work) throw new Error('Set CARD_WORK to an isolated run directory');
const outDir = process.argv[3] || path.join(work, 'evidence-e2e');
const mode = process.argv[2] || 'all';
const phoneBase = 'http://127.0.0.1:29615';
const obsBase = 'http://127.0.0.1:29605';
const system = 'credit-card-jiuwen-java';

fs.mkdirSync(outDir, { recursive: true });

function floor5mIso(date) {
  const ms = Math.floor(date.getTime() / 300000) * 300000;
  return new Date(ms).toISOString().replace(/\.\d{3}Z$/, 'Z');
}

function ceil5mIso(date) {
  const ms = Math.ceil((date.getTime() + 1000) / 300000) * 300000;
  return new Date(ms).toISOString().replace(/\.\d{3}Z$/, 'Z');
}

function snapshotMetrics(fromIso, toIso, outFile) {
  const pyOut = execFileSync(
    'python',
    ['-B', path.join(__dirname, 'verify_card_b_metrics.py'), fromIso, toIso, '--feedback-only', '--out', outFile],
    { env: { ...process.env, CARD_WORK: work, PYTHONUTF8: '1' }, encoding: 'utf8' }
  );
  console.log(pyOut.trim());
  return JSON.parse(fs.readFileSync(outFile, 'utf8'));
}

async function sendPhoneQuery(page, question, { typed = false, trackLog }) {
  const chatPromise = page.waitForResponse(
    (r) => r.request().method() === 'POST' && r.url().includes('/api/bank/chat?'),
    { timeout: 165000 }
  );
  const timingPromise = page.waitForResponse(
    (r) => {
      if (!r.url().endsWith('/api/bank/track') || r.request().method() !== 'POST') return false;
      try {
        return r.request().postDataJSON()?.eventType === 'mbank_turn_client_timing';
      } catch {
        return false;
      }
    },
    { timeout: 170000 }
  );
  const presentedPromise = page.waitForResponse(
    (r) => {
      if (!r.url().endsWith('/api/bank/track') || r.request().method() !== 'POST') return false;
      try {
        return r.request().postDataJSON()?.eventType === 'mbank_answer_presented';
      } catch {
        return false;
      }
    },
    { timeout: 30000 }
  ).catch(() => null);

  if (typed) {
    const input = page.locator('textarea').first();
    await input.fill(question);
    await input.press('Enter');
  } else {
    const chip = page.getByText(question, { exact: true }).last();
    if (await chip.isVisible().catch(() => false)) {
      await chip.click({ timeout: 10000 });
    } else {
      const input = page.locator('textarea').first();
      await input.fill(question);
      await input.press('Enter');
    }
  }

  const [chatResp, timingResp] = await Promise.all([chatPromise, timingPromise]);
  assert.equal(chatResp.status(), 200, `chat status for ${question}`);
  assert.equal(timingResp.status(), 204, `timing track status for ${question}`);
  const traceId = chatResp.headers()['x-trace-id'];
  const sessionId = new URL(chatResp.url()).searchParams.get('sessionId');
  const timingPayload = timingResp.request().postDataJSON();
  assert.match(traceId, /^[0-9a-f]{32}$/);
  assert.equal(timingPayload.result, 'completed', `turn completed for ${question}`);

  const presentedResp = await presentedPromise;
  // Wait briefly for assistant bubble feedback buttons & impression observer to settle
  await page.waitForTimeout(1200);
  if (trackLog) {
    trackLog.push({
      question,
      traceId,
      sessionId,
      presentedStatus: presentedResp ? presentedResp.status() : null,
      at: new Date().toISOString(),
    });
  }
  return { traceId, sessionId, presentedStatus: presentedResp ? presentedResp.status() : null };
}

async function runFeedbackAndCtr(browser) {
  const result = {
    startedAt: new Date().toISOString(),
    windowFrom: floor5mIso(new Date()),
    turns: [],
    trackEvents: [],
    feedbackRequests: [],
    f01: null,
    f02: null,
    f02AfterReload: null,
    ctr: {},
  };

  const page = await browser.newPage({ viewport: { width: 430, height: 900 }, locale: 'zh-CN' });
  page.on('request', (req) => {
    if (req.method() !== 'POST') return;
    if (req.url().endsWith('/api/bank/track')) {
      try {
        const body = req.postDataJSON();
        if (['mbank_result_card_impression', 'mbank_result_card_click', 'mbank_answer_presented'].includes(body?.eventType)) {
          result.trackEvents.push({ ...body, capturedAt: new Date().toISOString() });
        }
      } catch {
        // ignore non-json
      }
    }
  });
  page.on('response', async (resp) => {
    if (resp.request().method() !== 'POST') return;
    if (resp.url().endsWith('/api/bank/answer-feedback')) {
      let reqBody = null;
      try { reqBody = resp.request().postDataJSON(); } catch {}
      result.feedbackRequests.push({
        status: resp.status(),
        messageId: reqBody?.messageId,
        rating: reqBody?.rating,
        at: new Date().toISOString(),
      });
    }
  });

  await page.goto(phoneBase, { waitUntil: 'networkidle' });

  // 4 completed domain queries for F01/F02 + C01/C02
  const queries = [
    { key: 'card_rights', question: '我的信用卡有哪些权益？', typed: false },
    { key: 'local_deal', question: '附近有什么咖啡优惠券？', typed: false },
    { key: 'marketing', question: '最近有哪些信用卡营销活动可以参加？', typed: false },
    { key: 'points_browse', question: '带我逛逛积分商城', typed: false },
  ];

  for (const q of queries) {
    const info = await sendPhoneQuery(page, q.question, { typed: q.typed, trackLog: result.turns });
    console.log('[phone]', q.key, info.traceId, 'presented=', info.presentedStatus);
    result.turns[result.turns.length - 1].key = q.key;
  }

  // Wait for IntersectionObserver impressions on visible cards
  await page.waitForTimeout(1500);
  await page.screenshot({ path: path.join(outDir, 'phone-f-c-before-clicks.png'), fullPage: false });

  // Verify C01/C02: collapse & re-expand <details> groups and verify zero extra card clicks
  const clicksBeforeToggle = result.trackEvents.filter((e) => e.eventType === 'mbank_result_card_click').length;
  const summaries = page.locator('details summary');
  const summaryCount = await summaries.count();
  if (summaryCount > 0) {
    const lastSummary = summaries.last();
    await lastSummary.scrollIntoViewIfNeeded();
    await lastSummary.click();
    await page.waitForTimeout(300);
    await lastSummary.click();
    await page.waitForTimeout(500);
  }
  const clicksAfterToggle = result.trackEvents.filter((e) => e.eventType === 'mbank_result_card_click').length;
  result.ctr.clicksBeforeToggle = clicksBeforeToggle;
  result.ctr.clicksAfterToggle = clicksAfterToggle;
  assert.equal(clicksAfterToggle, clicksBeforeToggle, 'collapse/expand <details> must not emit result_card_click');

  // Verify C01/C02: find a qualified card with "查看详情", scroll into view, wait for impression, click twice!
  const detailButtons = page.locator('button[aria-label^="查看详情 "]');
  const detailBtnCount = await detailButtons.count();
  result.ctr.detailButtonCount = detailBtnCount;
  assert.ok(detailBtnCount > 0, 'Expected at least one qualified card with 查看详情 button');

  const targetBtn = detailButtons.last();
  await targetBtn.scrollIntoViewIfNeeded();
  await page.waitForTimeout(1200); // allow >=50% visibility IntersectionObserver to emit impression
  const targetLabel = await targetBtn.getAttribute('aria-label');
  result.ctr.clickedCardLabel = targetLabel;

  const impressionsBeforeClick = result.trackEvents.filter((e) => e.eventType === 'mbank_result_card_impression');
  result.ctr.impressionsBeforeClick = impressionsBeforeClick.length;

  // Click #1
  const click1RespPromise = page.waitForResponse(
    (r) => {
      if (!r.url().endsWith('/api/bank/track') || r.request().method() !== 'POST') return false;
      try { return r.request().postDataJSON()?.eventType === 'mbank_result_card_click'; } catch { return false; }
    },
    { timeout: 10000 }
  ).catch(() => null);
  await targetBtn.click();
  const modal = page.getByTestId('card-result-detail-modal');
  await modal.waitFor({ timeout: 5000 });
  const modalText = await modal.innerText();
  const modalButtons = await modal.locator('button').allInnerTexts();
  const forbiddenTxButtons = modalButtons.filter((b) => /(购买|立即兑换|兑换商品|立即报名|立即申请|下单|支付)/.test(b));
  assert.equal(forbiddenTxButtons.length, 0, `Read-only modal must not have tx buttons: ${forbiddenTxButtons.join(',')}`);
  const click1Resp = await click1RespPromise;
  result.ctr.modalReadOnlyChecked = true;
  result.ctr.modalButtons = modalButtons;
  result.ctr.modalTextLength = modalText.length;
  result.ctr.click1Status = click1Resp ? click1Resp.status() : null;
  await page.screenshot({ path: path.join(outDir, 'phone-card-detail-modal.png') });

  // Close modal and click #2 on the SAME card (dedupe check)
  await modal.locator('button').last().click();
  await modal.waitFor({ state: 'hidden', timeout: 5000 });
  await targetBtn.click();
  await modal.waitFor({ timeout: 5000 });
  await page.waitForTimeout(800);
  await modal.locator('button').last().click();
  await modal.waitFor({ state: 'hidden', timeout: 5000 });

  // Verify C04: Points Balance card has NO 查看详情 button and emits 0 card events
  const impBeforeBal = result.trackEvents.filter((e) => e.eventType === 'mbank_result_card_impression').length;
  const clkBeforeBal = result.trackEvents.filter((e) => e.eventType === 'mbank_result_card_click').length;
  const balInfo = await sendPhoneQuery(page, '帮我查一下信用卡积分余额', { typed: true, trackLog: result.turns });
  result.turns[result.turns.length - 1].key = 'points_balance';
  const balGroup = page.locator('details').filter({ has: page.locator('summary').filter({ hasText: /积分余额/ }) }).last();
  await balGroup.waitFor({ timeout: 10000 });
  await balGroup.scrollIntoViewIfNeeded();
  await page.waitForTimeout(1000);
  const balDetailBtns = await balGroup.locator('button[aria-label^="查看详情 "]').count();
  assert.equal(balDetailBtns, 0, 'POINTS_MALL_BALANCE must have NO 查看详情 button');
  result.ctr.balanceDetailButtons = balDetailBtns;
  result.ctr.balanceEventsAdded = {
    impressions: result.trackEvents.filter((e) => e.eventType === 'mbank_result_card_impression').length - impBeforeBal,
    clicks: result.trackEvents.filter((e) => e.eventType === 'mbank_result_card_click').length - clkBeforeBal,
  };
  await page.screenshot({ path: path.join(outDir, 'phone-balance-no-detail.png') });

  // Scroll back up to first 4 assistant answers for F01/F02 (NOT the 5th balance turn!)
  const likeButtons = page.locator('button[aria-pressed]').filter({ hasText: '👍' });
  const dislikeButtons = page.locator('button[aria-pressed]').filter({ hasText: '👎' });
  const totalFeedbackRows = await likeButtons.count();
  assert.ok(totalFeedbackRows >= 4, `Expected >=4 feedback button rows, got ${totalFeedbackRows}`);
  result.feedbackButtonRows = totalFeedbackRows;

  // F01: Wait briefly so all 4 answer_presented settle cleanly, then:
  // Like #0, Like #1, Dislike #2, leave #3 unrated (leave #4 balance unrated too; note denominator is total COMPLETED answers in window!)
  // Wait: let's click feedback carefully and wait for each POST response 200!
  async function clickFeedback(locator, expectedLabel) {
    await locator.scrollIntoViewIfNeeded();
    const respP = page.waitForResponse(
      (r) => r.request().method() === 'POST' && r.url().endsWith('/api/bank/answer-feedback'),
      { timeout: 25000 }
    );
    await locator.click();
    const resp = await respP;
    assert.equal(resp.status(), 200, `feedback POST status for ${expectedLabel}`);
    await page.waitForTimeout(300);
    assert.equal(await locator.getAttribute('aria-pressed'), 'true', `aria-pressed true for ${expectedLabel}`);
    return resp.request().postDataJSON();
  }

  result.f01Actions = [];
  result.f01Actions.push(await clickFeedback(likeButtons.nth(0), 'F01 #1 like'));
  result.f01Actions.push(await clickFeedback(likeButtons.nth(1), 'F01 #2 like'));
  result.f01Actions.push(await clickFeedback(dislikeButtons.nth(2), 'F01 #3 dislike'));

  await page.waitForTimeout(1000);
  const midEnd = ceil5mIso(new Date());
  result.f01 = snapshotMetrics(result.windowFrom, midEnd, path.join(outDir, 'f01-feedback-snapshot.json'));
  await page.screenshot({ path: path.join(outDir, 'phone-f01-feedback.png') });

  // F02: Repeat-click Like on #0 (idempotent), switch #1 from Like to Dislike
  result.f02Actions = [];
  result.f02Actions.push(await clickFeedback(likeButtons.nth(0), 'F02 #1 repeat like'));
  result.f02Actions.push(await clickFeedback(dislikeButtons.nth(1), 'F02 #2 switch dislike'));

  await page.waitForTimeout(1000);
  const end2 = ceil5mIso(new Date());
  result.f02 = snapshotMetrics(result.windowFrom, end2, path.join(outDir, 'f02-feedback-snapshot.json'));
  await page.screenshot({ path: path.join(outDir, 'phone-f02-feedback.png') });

  // Reload page & verify server-side feedback persists
  await page.reload({ waitUntil: 'networkidle' });
  result.f02AfterReload = snapshotMetrics(result.windowFrom, ceil5mIso(new Date()), path.join(outDir, 'f02-after-reload-snapshot.json'));
  result.reloadChatPersistedInUi = (await page.locator('button[aria-pressed="true"]').count()) > 0;

  // Summarize deduped card CTR events
  const imps = result.trackEvents.filter((e) => e.eventType === 'mbank_result_card_impression');
  const clks = result.trackEvents.filter((e) => e.eventType === 'mbank_result_card_click');
  result.ctr.uniqueImpressionExposureIds = [...new Set(imps.map((e) => e.exposureId))];
  result.ctr.uniqueClickExposureIds = [...new Set(clks.map((e) => e.exposureId))];
  result.ctr.rawImpressionEvents = imps.length;
  result.ctr.rawClickEvents = clks.length;
  result.ctr.clickActionTypes = [...new Set(clks.map((e) => e.actionType))];

  result.finishedAt = new Date().toISOString();
  fs.writeFileSync(path.join(outDir, 'phone-f-c-e2e.json'), JSON.stringify(result, null, 2) + '\n');
  await page.close();
  return result;
}

async function loginObs(page) {
  await page.goto(obsBase + '/login', { waitUntil: 'networkidle' });
  await page.locator('#login-username').fill('cardadmin');
  await page.locator('#login-password').fill(fs.readFileSync(path.join(work, 'private', 'admin'), 'utf8').trim());
  await page.locator('#login-password').press('Enter');
  await page.waitForURL((u) => u.pathname !== '/login', { timeout: 20000 });
}

async function runPlatformViews(browser, targetInfo) {
  const report = {
    startedAt: new Date().toISOString(),
    viewports: {},
  };

  for (const vp of [{ width: 1536, height: 960, tag: '1536x960' }, { width: 1150, height: 900, tag: '1150x900' }]) {
    const page = await browser.newPage({ viewport: { width: vp.width, height: vp.height }, locale: 'zh-CN' });
    const vpReport = { subflow: null, auxTrace: null, insightsPerf: null, insightsToken: null, auxApiCalls: [] };
    page.on('response', (resp) => {
      if (resp.url().includes('/api/v1/ai/model-calls/summary')) {
        vpReport.auxApiCalls.push({ url: resp.url(), status: resp.status() });
      }
    });

    await loginObs(page);

    // 1. Subgraph drilldown (G09)
    const subTraceId = targetInfo.subgraphTraceId;
    if (subTraceId) {
      await page.goto(`${obsBase}/trace?systemKey=${system}#trace=${subTraceId}&view=graph`, { waitUntil: 'networkidle' });
      await page.getByTestId('tvd-tabgraph').click();
      await page.getByTestId('tvd-mode-business').waitFor({ timeout: 20000 });
      await page.waitForTimeout(800);
      await page.screenshot({ path: path.join(outDir, `subgraph-root-${vp.tag}.png`) });

      const trigger = page.getByTestId('tvd-subflow-trigger').first();
      const triggerCount = await page.getByTestId('tvd-subflow-trigger').count();
      const subInfo = { traceId: subTraceId, triggerCount, drilled: false, returned: false, modes: {}, exportMenuOpened: false };
      if (triggerCount > 0) {
        const triggerText = await trigger.innerText().catch(() => '');
        subInfo.triggerText = triggerText;
        await trigger.click({ force: true });
        await page.waitForTimeout(800);
        // If multiple selector menu opened, pick the first option inside tvd-subflow-menu
        const menuOption = page.locator('[data-testid="tvd-subflow-menu"] [role="menuitem"]').first();
        if (await menuOption.isVisible().catch(() => false)) {
          await menuOption.click();
          await page.waitForTimeout(800);
        }
        const crumbsCount = await page.locator('[data-testid^="tvd-gcrumb-"]').count();
        subInfo.crumbsCountAfterDrill = crumbsCount;
        subInfo.childDefVersion = await page.getByTestId('tvd-g-def-version').innerText().catch(() => null);
        subInfo.drilled = crumbsCount >= 2;
        await page.screenshot({ path: path.join(outDir, `subgraph-child-${vp.tag}.png`) });

        // Test view modes
        for (const modeKey of ['compact', 'full', 'business']) {
          const btn = page.getByTestId(`tvd-mode-${modeKey}`);
          if (await btn.isVisible().catch(() => false)) {
            await btn.click();
            await page.waitForTimeout(400);
            subInfo.modes[modeKey] = true;
          }
        }
        await page.screenshot({ path: path.join(outDir, `subgraph-child-modes-${vp.tag}.png`) });

        // Export menu check (PNG)
        const saveBtn = page.getByTestId('tvd-gsave');
        if (await saveBtn.isVisible().catch(() => false)) {
          await saveBtn.click();
          await page.waitForTimeout(300);
          subInfo.exportMenuOpened = await page.locator('#tvd-save-menu').isVisible().catch(() => false);
          await page.screenshot({ path: path.join(outDir, `subgraph-export-menu-${vp.tag}.png`) });
          await saveBtn.click();
        }

        // Return via breadcrumb
        if (crumbsCount >= 2) {
          await page.getByTestId('tvd-gcrumb-0').click();
          await page.waitForTimeout(600);
          subInfo.returned = (await page.locator('[data-testid^="tvd-gcrumb-"]').count()) <= 1;
        }
      }
      vpReport.subflow = subInfo;
    }

    // 2. Aux Model Trace Drawer (A06)
    const auxTraceId = targetInfo.auxTraceId;
    if (auxTraceId) {
      await page.goto(`${obsBase}/trace?systemKey=${system}#trace=${auxTraceId}`, { waitUntil: 'networkidle' });
      await page.getByTestId('trace-drawer').waitFor({ timeout: 20000 });
      await page.waitForTimeout(1000);
      const auxSection = page.getByTestId('tvd-aux-section');
      const visible = await auxSection.isVisible().catch(() => false);
      const auxInfo = { traceId: auxTraceId, auxSectionVisible: visible };
      if (visible) {
        auxInfo.scopeText = await page.getByTestId('tvd-aux-scope').innerText();
        await page.getByTestId('tvd-aux-toggle').click();
        await page.waitForTimeout(500);
        auxInfo.expandedText = (await auxSection.innerText()).slice(0, 600);
      }
      await page.screenshot({ path: path.join(outDir, `trace-aux-${vp.tag}.png`) });
      vpReport.auxTrace = auxInfo;
    }

    // 3. Insights — Agent 性能 & Token 用量 (A05/A08/X05)
    await page.goto(`${obsBase}/insight?systemKey=${system}`, { waitUntil: 'networkidle' });
    await page.getByText('Agent 性能', { exact: true }).first().click({ timeout: 15000 });
    await page.getByTestId('agent-perf-tab').waitFor({ timeout: 20000 });
    await page.waitForTimeout(1000);
    const defaultActive = await page.getByTestId('perf-model-tab-generation').getAttribute('aria-pressed')
      || await page.getByTestId('perf-model-tab-generation').getAttribute('data-active')
      || await page.getByTestId('perf-model-tab-generation').getAttribute('aria-selected');
    const perfInfo = { defaultGenAttr: defaultActive, tabs: {} };
    await page.screenshot({ path: path.join(outDir, `insight-perf-gen-${vp.tag}.png`) });

    for (const tabKey of ['aux', 'embedding', 'recommendation', 'all']) {
      const tab = page.getByTestId(`perf-model-tab-${tabKey}`);
      if (await tab.isVisible().catch(() => false)) {
        await tab.click();
        await page.waitForTimeout(1000);
        const badge = await page.getByTestId('aux-data-scope-badge').first().innerText().catch(() => null);
        perfInfo.tabs[tabKey] = {
          badge,
          hasEmpty: await page.getByTestId('aux-perf-empty').isVisible().catch(() => false),
          hasTable: await page.getByTestId('aux-perf-groups-table').isVisible().catch(() => false),
        };
        await page.screenshot({ path: path.join(outDir, `insight-perf-${tabKey}-${vp.tag}.png`) });
      }
    }
    vpReport.insightsPerf = perfInfo;

    await page.getByText('Token 用量', { exact: true }).first().click({ timeout: 15000 });
    await page.getByTestId('token-cost-tab').waitFor({ timeout: 20000 });
    await page.waitForTimeout(1200);
    const auxTokenPanel = page.getByTestId('aux-token-panel');
    vpReport.insightsToken = {
      panelVisible: await auxTokenPanel.isVisible().catch(() => false),
      scopeBadge: await auxTokenPanel.getByTestId('aux-data-scope-badge').innerText().catch(() => null),
      hybridNullNote: await page.getByTestId('aux-hybrid-null-note').innerText().catch(() => null),
      hasTable: await page.getByTestId('aux-token-table').isVisible().catch(() => false),
    };
    await auxTokenPanel.scrollIntoViewIfNeeded().catch(() => {});
    await page.waitForTimeout(400);
    await page.screenshot({ path: path.join(outDir, `insight-token-aux-${vp.tag}.png`) });

    report.viewports[vp.tag] = vpReport;
    await page.close();
  }

  report.finishedAt = new Date().toISOString();
  fs.writeFileSync(path.join(outDir, 'platform-ui-e2e.json'), JSON.stringify(report, null, 2) + '\n');
  return report;
}

(async () => {
  const browser = await chromium.launch({
    headless: true,
    executablePath: process.env.CARD_CHROME || undefined,
  });
  try {
    if (mode === 'feedback-ctr') {
      await runFeedbackAndCtr(browser);
    } else if (mode === 'platform-ui') {
      const targetFile = process.argv[4];
      assert.ok(targetFile, 'platform-ui mode requires target JSON file');
      const targetInfo = JSON.parse(fs.readFileSync(targetFile, 'utf8'));
      await runPlatformViews(browser, targetInfo);
    } else {
      throw new Error(`Unknown mode: ${mode}`);
    }
  } finally {
    await browser.close();
  }
})().catch((err) => {
  console.error(err);
  process.exitCode = 1;
});
