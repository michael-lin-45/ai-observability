const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { chromium } = require(process.env.PW_CORE);

const work = process.env.CARD_WORK;
const output = process.argv[2] || work;
const report = JSON.parse(fs.readFileSync(path.join(output, 'domain-runs-verified.json'), 'utf8'));
const base = 'http://127.0.0.1:29605';

async function inspect(page, turn) {
  await page.goto(base + '/trace?systemKey=' + report.system + '#trace=' + turn.traceId + '&view=graph');
  const el = key => page.getByTestId('tvd-' + key);
  await el('tabgraph').click();
  await el('mode-business').waitFor();
  const svg = el('gsvg');
  for (const step of turn.steps) {
    await svg.locator('.g-node[data-nodeid="' + step + '"]').waitFor();
  }
  const displayed = await svg.locator('.g-node[data-nodeid]').evaluateAll(
    nodes => nodes.map(node => node.dataset.nodeid).sort());
  assert.deepEqual(displayed, [...turn.steps].sort());
  assert.equal(await svg.locator('[data-edge-state="OBSERVED"]').count(), turn.steps.length - 1);
  assert.equal(await svg.locator('[data-llm][data-kind="llm"]').count(), turn.modelCalls);
  await el('graphview').screenshot({path:path.join(output, turn.intent + '-graph.png')});
  if (turn.intent === 'POINTS_MALL_BALANCE') {
    await el('gexecuted-only').click();
    await el('gfold-branches').click();
    const alternate = svg.locator('[data-nodeid="extract_retrieve"]');
    await alternate.waitFor();
    assert.notEqual(await alternate.getAttribute('data-unknown'), null);
    await el('graphview').screenshot({path:path.join(output, turn.intent + '-definition.png')});
  }
  console.log(turn.intent, displayed.length, turn.modelCalls);
}

(async () => {
  const browser = await chromium.launch({headless:true, executablePath:process.env.CARD_CHROME});
  try {
    const page = await browser.newPage({viewport:{width:1536,height:960},locale:'zh-CN'});
    await page.goto(base + '/login');
    await page.locator('#login-username').fill('cardadmin');
    await page.locator('#login-password').fill(fs.readFileSync(path.join(work,'private','admin'),'utf8').trim());
    await page.locator('#login-password').press('Enter');
    await page.waitForURL(url => url.pathname !== '/login');
    for (const turn of report.turns) await inspect(page, turn);
    await page.goto(base + '/session?systemKey=' + report.system + '&producer=card-gateway&sessionId=' + report.session);
    const modal = page.getByRole('dialog');
    await modal.getByText('帮我查一下信用卡积分余额',{exact:true}).first().waitFor();
    for (const [index, turn] of report.turns.entries()) {
      const logged = modal.getByTestId('evidence-turn.tokens.' + index);
      await logged.waitFor();
      if (turn.tokens === null) assert.notEqual(await logged.getAttribute('data-evidence-state'), null);
      else assert.equal(await logged.innerText(), turn.tokens + ' tokens');
    }
    await modal.screenshot({path:path.join(output,'session-token-details.png')});
  } finally {
    await browser.close();
  }
})().catch(error=>{console.error(error);process.exitCode=1;});
