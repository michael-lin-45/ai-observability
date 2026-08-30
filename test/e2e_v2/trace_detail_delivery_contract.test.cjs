const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const { JSDOM, VirtualConsole } = require(path.resolve(
  __dirname,
  '../../observability/frontend/node_modules/jsdom'
));

const repoRoot = path.resolve(__dirname, '../..');
const fragmentPath = path.resolve(
  repoRoot,
  process.env.TRACE_FRAGMENT || 'docs/specs/trace-detail-v3.fragment.html'
);
const hostPath = path.resolve(
  repoRoot,
  process.env.TRACE_HOST || 'docs/specs/可观测DEMO-v25.7-WorkBuddy-0828.html'
);

function click(window, element) {
  assert.ok(element, 'click target must exist');
  element.dispatchEvent(new window.MouseEvent('click', { bubbles: true }));
}

function key(window, element, value) {
  element.dispatchEvent(new window.KeyboardEvent('keydown', {
    key: value,
    bubbles: true,
  }));
}

function loadFragment() {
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

test('integrated host preserves the complete eight-page demo shell', () => {
  const source = fs.readFileSync(hostPath, 'utf8');
  const dom = new JSDOM(source);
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
  dom.window.close();
});

test('opening honors the requested trace id and lands on a useful summary selection', () => {
  const { dom, window, document } = loadFragment();
  document.getElementById('origin').focus();
  window.TVD.open('custom-1842');
  assert.equal(document.getElementById('traceDrawerV2').hidden, false);
  assert.match(document.getElementById('tvd-trace-id').textContent, /custom-1842/);
  assert.ok(document.getElementById('tvd-summary'), 'request summary must exist');
  assert.ok(document.querySelector('#tvd-rows .tvd-row.selrow'), 'a span must be selected by default');
  assert.match(window.location.hash, /trace=custom-1842/);
  dom.window.close();
});

test('E2E first-response marker is positioned inside the visible time rail', () => {
  const { dom, window, document } = loadFragment();
  window.TVD.open('c3d4e5f6');
  const left = document.getElementById('tvd-e2eline').style.left;
  assert.match(left, /^\d+(?:\.\d+)?%$/);
  const percent = Number.parseFloat(left);
  assert.ok(percent > 88 && percent < 96, `unexpected E2E marker at ${left}`);
  dom.window.close();
});

test('error-only filter keeps the error branch and dims unrelated branches without throwing', () => {
  const { dom, window, document, errors } = loadFragment();
  window.TVD.open('c3d4e5f6');
  click(window, document.getElementById('tvd-err'));
  const errorBranch = document.querySelector('.tvd-row[data-id="s7"]');
  const unrelatedBranch = document.querySelector('.tvd-row[data-id="s4"]');
  assert.ok(!errorBranch.classList.contains('dim'), 'ancestor of an error must remain active');
  assert.ok(unrelatedBranch.classList.contains('dim'), 'unrelated branch must be de-emphasized');
  assert.equal(errors.length, 0, errors.map((error) => error.message).join('\n'));
  dom.window.close();
});

test('search indexes collapsed descendants and expands their ancestors on Enter', async () => {
  const { dom, window, document } = loadFragment();
  window.TVD.open('c3d4e5f6');
  const input = document.getElementById('tvd-search');
  input.value = 'generate_answer';
  input.dispatchEvent(new window.Event('input', { bubbles: true }));
  key(window, input, 'Enter');
  await new Promise((resolve) => window.setTimeout(resolve, 10));
  assert.ok(document.querySelector('.tvd-row[data-id="s20"]'), 'collapsed search hit must be rendered');
  assert.ok(document.querySelector('.tvd-row[data-id="s20"].flash'), 'search hit must be located');
  dom.window.close();
});

test('critical-path mode preserves the ancestors of a critical leaf', () => {
  const { dom, window, document } = loadFragment();
  window.TVD.open('c3d4e5f6');
  click(window, document.getElementById('tvd-cp'));
  assert.ok(!document.querySelector('.tvd-row[data-id="s4"]').classList.contains('half'));
  assert.ok(!document.querySelector('.tvd-row[data-id="s5"]').classList.contains('half'));
  dom.window.close();
});

test('pure-tree mode changes the internal rail instead of collapsing the outer pane', () => {
  const { dom, window, document } = loadFragment();
  window.TVD.open('c3d4e5f6');
  click(window, document.getElementById('tvd-notl'));
  const drawer = document.getElementById('traceDrawerV2');
  assert.ok(drawer.classList.contains('tree-only'));
  assert.notEqual(drawer.style.getPropertyValue('--tvd-pane'), '0px');
  dom.window.close();
});

test('leaf span selection highlights its owning Graph node and persists URL view/selection', () => {
  const { dom, window, document } = loadFragment();
  window.TVD.open('c3d4e5f6');
  click(window, document.querySelector('.tvd-row[data-id="s8"]'));
  click(window, document.getElementById('tvd-tabgraph'));
  const graphNode = document.querySelector('#tvd-gsvg .gnodedata[data-k="fetch_market_data"]');
  assert.ok(graphNode.classList.contains('selg'));
  assert.match(window.location.hash, /view=graph/);
  assert.match(window.location.hash, /sel=s8/);
  dom.window.close();
});

test('detail semantics separate parent offset from span duration and avoid bare TTFT wording', () => {
  const { dom, window, document } = loadFragment();
  window.TVD.open('c3d4e5f6');
  click(window, document.querySelector('.tvd-row[data-id="s3"]'));
  click(window, document.querySelector('[data-tab="mt"]'));
  assert.match(document.getElementById('tvd-body').textContent, /父级偏移/);
  assert.doesNotMatch(document.getElementById('tvd-body').textContent, /等待 40ms/);

  click(window, document.querySelector('.tvd-twisty[data-tw="s19"]'));
  click(window, document.querySelector('.tvd-row[data-id="s20"]'));
  click(window, document.querySelector('[data-tab="out"]'));
  assert.doesNotMatch(document.getElementById('tvd-detail').textContent, /TTFT/);
  dom.window.close();
});

test('drawer and detail tabs expose keyboard-accessible dialog/tab semantics', () => {
  const { dom, window, document } = loadFragment();
  window.TVD.open('c3d4e5f6');
  const drawer = document.getElementById('traceDrawerV2');
  assert.equal(drawer.getAttribute('role'), 'dialog');
  assert.equal(drawer.getAttribute('aria-modal'), 'true');
  assert.ok([...document.querySelectorAll('.tvd-dtab')].every((tab) => tab.tagName === 'BUTTON'));
  assert.ok([...document.querySelectorAll('.tvd-dtab')].every((tab) => tab.getAttribute('role') === 'tab'));
  dom.window.close();
});

test('new-tab control is a real shareable deep link rather than a popup-only button', () => {
  const { dom, window, document } = loadFragment();
  window.TVD.open('c3d4e5f6');
  click(window, document.querySelector('.tvd-row[data-id="s8"]'));
  click(window, document.getElementById('tvd-tabgraph'));
  const link = document.getElementById('tvd-newtab');
  assert.equal(link.tagName, 'A');
  assert.equal(link.getAttribute('target'), '_blank');
  assert.match(link.href, /trace-detail-standalone-v3\.html#trace=c3d4e5f6&view=graph&sel=s8$/);
  assert.ok(fs.existsSync(path.resolve(repoRoot, 'docs/specs/trace-detail-standalone-v3.html')));
  dom.window.close();
});

test('Graph semantic legend can highlight one node kind without filtering the execution graph', () => {
  const { dom, window, document } = loadFragment();
  window.TVD.open('c3d4e5f6');
  click(window, document.getElementById('tvd-tabgraph'));
  const mcpLegend = document.querySelector('#tvd-glegend [data-kind="mcp"]');
  assert.ok(mcpLegend, 'Graph must expose an MCP semantic legend item');
  click(window, mcpLegend);
  assert.ok(!document.querySelector('.gnodedata[data-k="fetch_market_data"]').classList.contains('legend-dim'));
  assert.ok(document.querySelector('.gnodedata[data-k="compose_reply"]').classList.contains('legend-dim'));
  assert.match(document.querySelector('.gnodedata[data-k="fetch_market_data"]').textContent, /MCP 工具/);
  dom.window.close();
});

test('integrated demo does not expose bare TTFT wording to users', () => {
  const source = fs.readFileSync(hostPath, 'utf8');
  const dom = new JSDOM(source);
  dom.window.document.querySelectorAll('script,style').forEach((node) => node.remove());
  assert.doesNotMatch(dom.window.document.body.textContent, /\bTTFT\b/);
  dom.window.close();
});
