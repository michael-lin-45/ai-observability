const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { execFileSync } = require('node:child_process');

const { JSDOM, VirtualConsole } = require(path.resolve(
  __dirname,
  '../../observability/frontend/node_modules/jsdom'
));

const repoRoot = path.resolve(__dirname, '../..');
const fragmentPath = path.resolve(repoRoot, 'docs/specs/trace-detail-v4.fragment.html');
const hostPath = path.resolve(repoRoot, 'docs/specs/可观测DEMO-v25.8-WorkBuddy-0829.html');

test.before(() => {
  const output = execFileSync(process.execPath, ['scripts/generate-trace-v25-8.mjs'], {
    cwd: repoRoot,
    encoding: 'utf8',
  });
  assert.match(output, /trace-detail-v4\.fragment\.html/);
});

function click(window, element) {
  assert.ok(element, 'click target must exist');
  element.dispatchEvent(new window.MouseEvent('click', { bubbles: true }));
}

function loadFragment() {
  assert.ok(fs.existsSync(fragmentPath), 'TraceDetailV4 fragment must be generated');
  const errors = [];
  const virtualConsole = new VirtualConsole();
  virtualConsole.on('jsdomError', (error) => errors.push(error));
  virtualConsole.on('error', (...args) => errors.push(new Error(args.join(' '))));
  const fragment = fs.readFileSync(fragmentPath, 'utf8');
  const dom = new JSDOM(
    `<!doctype html><html><body><button id="origin">查看</button>${fragment}</body></html>`,
    {
      url: 'http://trace.test/demo.html',
      runScripts: 'dangerously',
      pretendToBeVisual: true,
      virtualConsole,
      beforeParse(window) {
        window.requestAnimationFrame = (callback) => window.setTimeout(callback, 0);
        window.cancelAnimationFrame = (id) => window.clearTimeout(id);
        window.open = () => null;
        window.navigator.clipboard = { writeText: async () => {} };
        window.HTMLElement.prototype.scrollIntoView = function scrollIntoView() {};
        window.HTMLElement.prototype.setPointerCapture = function setPointerCapture() {};
        window.addEventListener('error', (event) => {
          errors.push(event.error || new Error(event.message));
        });
      },
    }
  );
  return { dom, window: dom.window, document: dom.window.document, errors };
}

test('V25.8 keeps the complete host shell and uses the V4 deep link', () => {
  assert.ok(fs.existsSync(hostPath), 'V25.8 host must be generated');
  const dom = new JSDOM(fs.readFileSync(hostPath, 'utf8'));
  const pageIds = [...dom.window.document.querySelectorAll('.page[id]')].map((node) => node.id);
  assert.deepEqual(pageIds.sort(), [
    'p-alerts',
    'p-catalog',
    'p-insight',
    'p-logs',
    'p-overview',
    'p-session',
    'p-settings',
    'p-trace',
  ]);
  assert.match(dom.window.document.getElementById('traceDrawerV2').dataset.standaloneUrl, /standalone-v4/);
  dom.window.close();
});

test('opening focuses on the workspace without a duplicated request summary or inline IO', () => {
  const { dom, window, document, errors } = loadFragment();
  window.TVD.open('c3d4e5f6');
  assert.equal(document.querySelector('#tvd-summary'), null);
  assert.equal(document.querySelectorAll('.tvd-preview-btn,.tvd-inline').length, 0);
  assert.equal(document.querySelectorAll('.tvd-primary-fact').length, 2);
  assert.ok(document.querySelector('#tvd-rows .tvd-row.selrow'));
  assert.equal(errors.length, 0, errors.map((error) => error.message).join('\n'));
  dom.window.close();
});

test('waterfall exposes separate structure and duration regions on every row', () => {
  const { dom, window, document } = loadFragment();
  window.TVD.open('c3d4e5f6');
  assert.equal(document.getElementById('tvd-structure-head').getAttribute('role'), 'columnheader');
  assert.equal(document.getElementById('tvd-time-head').getAttribute('role'), 'columnheader');
  const rows = [...document.querySelectorAll('#tvd-rows .tvd-row')];
  assert.ok(rows.length > 8);
  assert.ok(rows.every((row) => row.querySelector('.tvd-structure-cell')));
  assert.ok(rows.every((row) => row.querySelector('.tvd-time-cell')));
  assert.ok([...document.querySelectorAll('.tvd-bar:not(.errbar)')].every((bar) => !bar.style.backgroundColor));
  dom.window.close();
});

test('object filter is a checkbox menu that changes visible span kinds', () => {
  const { dom, window, document } = loadFragment();
  window.TVD.open('c3d4e5f6');
  const button = document.getElementById('tvd-object-menu-button');
  click(window, button);
  const menu = document.getElementById('tvd-object-menu');
  assert.equal(button.getAttribute('aria-expanded'), 'true');
  assert.equal(menu.hidden, false);
  assert.equal(menu.getAttribute('role'), 'dialog');
  const llm = menu.querySelector('input[data-kind="llm"]');
  llm.checked = false;
  llm.dispatchEvent(new window.Event('change', { bubbles: true }));
  assert.ok([...document.querySelectorAll('.tvd-row[data-type="llm"]')].every((row) => row.classList.contains('kind-hidden')));
  assert.match(button.textContent, /已选\s+\d+\s+类/);
  click(window, document.getElementById('tvd-tabgraph'));
  assert.ok([...document.querySelectorAll('#tvd-gsvg .gnodedata[data-kind="llm"]')].every((node) => node.classList.contains('object-hidden')));
  dom.window.close();
});

test('display menu consolidates diagnosis and layout modes', () => {
  const { dom, window, document } = loadFragment();
  window.TVD.open('c3d4e5f6');
  click(window, document.getElementById('tvd-display-menu-button'));
  const menu = document.getElementById('tvd-display-menu');
  assert.equal(menu.hidden, false);
  for (const id of ['tvd-mode-errors', 'tvd-mode-critical', 'tvd-mode-slow', 'tvd-mode-tree']) {
    assert.ok(document.getElementById(id), `${id} must be available inside display mode`);
  }
  const treeOnly = document.getElementById('tvd-mode-tree');
  treeOnly.checked = true;
  treeOnly.dispatchEvent(new window.Event('change', { bubbles: true }));
  assert.ok(document.getElementById('traceDrawerV2').classList.contains('tree-only'));
  const detailLayout = menu.querySelector('input[name="tvd-layout"][value="detail"]');
  detailLayout.checked = true;
  detailLayout.dispatchEvent(new window.Event('change', { bubbles: true }));
  assert.equal(document.getElementById('traceDrawerV2').dataset.layout, 'detail');
  dom.window.close();
});

test('attribute inspector renders grouped, labeled tables with field actions', () => {
  const { dom, window, document } = loadFragment();
  window.TVD.open('c3d4e5f6');
  click(window, document.querySelector('[data-tab="at"]'));
  const groups = [...document.querySelectorAll('.tvd-attribute-group')];
  assert.ok(groups.length >= 2);
  assert.ok(groups.every((group) => group.querySelector('table.tvd-attribute-table')));
  assert.ok(groups.every((group) => group.querySelectorAll('th').length === 3));
  assert.ok(document.querySelector('.tvd-attribute-copy[data-copy-value]'));
  dom.window.close();
});

test('Graph remains dynamic and selection continues to synchronize with the inspector', () => {
  const { dom, window, document, errors } = loadFragment();
  window.TVD.open('c3d4e5f6');
  click(window, document.getElementById('tvd-tabgraph'));
  assert.ok(document.querySelector('#tvd-gsvg .gnodedata[data-k="fetch_market_data"]'));
  assert.ok(document.getElementById('tvd-replay'));
  click(window, document.querySelector('#tvd-gsvg .gnodedata[data-k="fetch_market_data"]'));
  assert.match(document.getElementById('tvd-detail').textContent, /fetch_market_data|mcp\.market_data/);
  assert.match(window.location.hash, /view=graph/);
  const keyboardNode = document.querySelector('#tvd-gsvg .gnodedata[data-k="retrieve_knowledge"]');
  assert.equal(keyboardNode.getAttribute('role'), 'button');
  assert.equal(keyboardNode.getAttribute('tabindex'), '0');
  keyboardNode.dispatchEvent(new window.KeyboardEvent('keydown', { key: 'Enter', bubbles: true }));
  assert.match(window.location.hash, /sel=s4/);
  assert.equal(errors.length, 0, errors.map((error) => error.message).join('\n'));
  dom.window.close();
});

test('aggregated menus expose accessible popup semantics', () => {
  const { dom, window, document } = loadFragment();
  window.TVD.open('c3d4e5f6');
  for (const id of ['tvd-object-menu-button', 'tvd-display-menu-button']) {
    const button = document.getElementById(id);
    assert.equal(button.tagName, 'BUTTON');
    assert.equal(button.getAttribute('aria-haspopup'), 'dialog');
    assert.equal(button.getAttribute('aria-expanded'), 'false');
  }
  assert.ok([...document.querySelectorAll('.tvd-menu input')].every((input) => input.closest('label')));
  const objectButton = document.getElementById('tvd-object-menu-button');
  click(window, objectButton);
  document.dispatchEvent(new window.KeyboardEvent('keydown', { key: 'Escape', bubbles: true }));
  assert.equal(document.activeElement, objectButton);
  assert.equal(objectButton.getAttribute('aria-expanded'), 'false');
  dom.window.close();
});
