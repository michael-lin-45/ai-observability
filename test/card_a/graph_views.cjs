// Browser acceptance for the isolated normal-benefits sample. Does not send model requests.
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { chromium } = require(process.env.PW_CORE);
const work = process.env.CARD_WORK;
const base = 'http://127.0.0.1:29605';

async function inspect(page, id, defined) {
  assert.match(id, /^[0-9a-f]{32}$/);
  await page.goto(base + '/trace?systemKey=credit-card-jiuwen-java#trace=' + id + '&view=graph');
  const el = key => page.getByTestId('tvd-' + key);
  await el('tabgraph').click();
  await el('mode-business').waitFor();
  const svg = page.locator('#tvd-gsvg');
  const edge = state => svg.locator('[data-edge-state="' + state + '"]');
  const nodes = svg.locator('g.g-node');
  async function capture(name) {
    await page.waitForTimeout(500);
    const size = await el('gscroll').evaluate(e => [e.clientWidth, e.clientHeight, e.scrollWidth, e.scrollHeight]);
    if (name !== 'definition') assert.equal(size[0], size[2]);
    console.log(id, name, await nodes.count(), size, await el('gzoom-pct').innerText());
    await el('graphview').screenshot({path:path.join(work, id + '-' + name + '.png')});
  }

  assert.equal(await el('gkind-http').count(), 0);
  await capture('business');
  if (defined) {
    assert.equal(await edge('OBSERVED').count(),14);
    assert.equal(await nodes.count(),17);
    assert.equal(await svg.locator('[data-llm]').count(),2);
    const steps = [];
    for (let n=0; n<31; n++) {
      await el('gstep').click();
      const lit = svg.locator('g.pulse, path[data-edge].runedge');
      assert.equal(await lit.count(),1);
      steps.push(await lit.evaluate(e=>e.dataset.nodeid || e.dataset.edgeState || 'model'));
    }
    assert.equal(steps[0],'query_cards');
    assert.equal(steps[30],'benefit_reply');
    assert.equal(steps.filter(x=>x==='OBSERVED').length,14);
    assert.equal(steps.filter(x=>x==='model').length,2);
    await svg.locator('[data-llm]').first().click();
    await el('dtab-in').click();
    assert.ok((await el('dbody').innerText()).length > 8);
    await el('dtab-out').click();
    assert.ok((await el('dbody').innerText()).length > 8);
    await el('gexecuted-only').click();
    await el('gfold-branches').click();
    await capture('definition');
    await el('gsave').click();
    const exported = page.waitForEvent('download');
    await page.locator('[data-save-fmt="png"]').click();
    await (await exported).saveAs(path.join(work, id + '-topology.png'));
    assert.equal(await edge('OBSERVED').count(),14);
    assert.equal(await svg.locator('[data-unknown]').count(),9);
    await el('gexecuted-only').click();
  } else {
    assert.equal(await nodes.count(),19);
    assert.equal(await edge('COLLECTED_ANCESTOR').count(),1);
    assert.equal(await el('replay').count(),0);
  }
  for (const [mode,count] of [['compact',23],['full',31]]) {
    await el('mode-'+mode).click();
    await capture(mode);
    assert.equal(await nodes.count(),count);
    assert.equal(await edge('COLLECTED_PARENT').count(),count-1);
    assert.equal(await el('replay').count(),0);
  }
  await el('mode-business').click();
  await page.setViewportSize({width:1150,height:900});
  await capture('narrow');
}

(async () => {
  const browser = await chromium.launch({headless:true,executablePath:process.env.CARD_CHROME});
  try {
    const page = await browser.newPage({viewport:{width:1536,height:960},locale:'zh-CN'});
    page.setDefaultTimeout(30000);
    const errors = [];
    page.on('pageerror',e=>errors.push(e.message));
    await page.goto(base+'/login');
    await page.locator('#login-username').fill('cardadmin');
    await page.locator('#login-password').fill(fs.readFileSync(path.join(work,'private','admin'),'utf8').trim());
    await page.locator('#login-password').press('Enter');
    await page.waitForURL(u=>u.pathname!='/login');
    await inspect(page, process.argv[2], true);
    if (process.argv[3]) {
      await page.setViewportSize({width:1536,height:960});
      await inspect(page, process.argv[3], false);
    }
    assert.deepEqual(errors,[]);
  } finally { await browser.close(); }
})().catch(error=>{console.error(error);process.exitCode=1;});
