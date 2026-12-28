import React from 'react';
import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import MetricsMonitorPage from '../MetricsMonitorPage';
import { I18nProvider } from '../../i18n/I18nProvider';
import { setActiveLocale } from '../../i18n/locale';
import { metricPresentationResources } from '../../i18n/metricPresentation';

afterEach(() => {
  setActiveLocale('zh-CN');
  localStorage.removeItem('obs.locale');
  demoFeature.enabled = false;
});

const displayConfigState = vi.hoisted(() => ({ config: null }));
// 显示周期现由顶栏全局控件驱动（AppContext.timeRange）；改写此镜像即模拟顶栏切换
const appState = vi.hoisted(() => ({ timeRange: '24h' }));
const demoFeature = vi.hoisted(() => ({ enabled: false }));

vi.mock('../../security/AuthContext', async (importOriginal) => ({
  ...await importOriginal(),
  useAuth: () => ({ featureFlags: { demoMetricWindow7d: demoFeature.enabled } }),
}));

vi.mock('../../api/client', () => ({
  fetchMetricCatalog: vi.fn(),
  fetchMetricBatch: vi.fn(),
}));
vi.mock('../display-config/DisplayConfigContext', () => ({
  useDisplayConfig: () => displayConfigState,
}));
vi.mock('../../context/AppContext', () => ({
  useAppContext: () => ({ state: appState, dispatch: () => {} }),
}));

import { fetchMetricBatch, fetchMetricCatalog } from '../../api/client';

const SAMPLE_CATALOG = [
  {
    metricId: 'USG-002', canonicalMetricId: 'USG-002', displayName: '智能体页面访问次数 PV',
    canonicalName: 'ai.agent.access.page.count', dimension: 'D1', subDimension: '访问与激活',
    semanticType: 'COUNT', instrument: 'COUNTER', unit: '1', displayUnit: '次', status: 'AVAILABLE',
    implementationPriority: 'STANDARD', businessPriority: 'HIGH', definition: '按页面打开/切换事件计数。',
    target: '>= 100', targetStatus: 'ACTIVE', direction: '↑越高越好',
  },
  {
    metricId: 'RUN-002', canonicalMetricId: 'RUN-002', displayName: '单轮交互全链路平均耗时',
    canonicalName: 'ai.agent.turn.server.duration', dimension: 'D2', subDimension: '端到端体验',
    semanticType: 'DURATION', instrument: 'TIMER', unit: 'ms', displayUnit: '毫秒', status: 'AVAILABLE',
    implementationPriority: 'STANDARD', businessPriority: 'HIGH', definition: '服务收到请求到服务端最终响应完成。',
    target: '< 1000', targetStatus: 'ACTIVE', direction: '↓越低越好',
  },
  {
    metricId: 'QLT-003', canonicalMetricId: 'QLT-003', displayName: '意图识别准确率',
    canonicalName: 'ai.agent.intent.accuracy', dimension: 'D5', subDimension: '意图与输入理解',
    semanticType: 'RATIO', instrument: 'GAUGE', unit: '1', displayUnit: '%', status: 'WAITING_EVALUATION',
    implementationPriority: 'STANDARD', businessPriority: 'HIGH', definition: '需评测系统输出后计算。',
    target: '候选阈值', targetStatus: 'WAITING_SOURCE', direction: '↑越高越好',
  },
];

function fresh(metricId, values, thresholdStatus = 'OK') {
  return {
    metricId,
    points: values.map((value, index) => ({
      timestamp: new Date(Date.now() - ((values.length - index) * 300_000)).toISOString(),
      value,
      tags: {},
    })),
    status: 'FRESH',
    source: 'prometheus',
    sourceUpdatedAt: new Date().toISOString(),
    freshnessSeconds: 1,
    thresholdStatus,
  };
}

function batchFor(catalog = SAMPLE_CATALOG) {
  return Object.fromEntries(catalog.map((entry) => [entry.metricId,
    entry.metricId === 'USG-002' ? fresh(entry.metricId, [1190, 1200])
      : entry.metricId === 'RUN-002' ? fresh(entry.metricId, [100, 120, 110])
        : {
          metricId: entry.metricId,
          points: [],
          status: entry.status === 'WAITING_EVALUATION' ? 'WAITING_EVALUATION' : 'NO_DATA',
          source: 'catalog',
          sourceUpdatedAt: null,
          freshnessSeconds: -1,
          thresholdStatus: 'UNKNOWN',
        },
  ]));
}

function mockOk(catalog = SAMPLE_CATALOG) {
  fetchMetricCatalog.mockResolvedValue({ catalogVersion: '0830V10', sourceSha256: 'abc', metrics: catalog });
  fetchMetricBatch.mockResolvedValue(batchFor(catalog));
}

test('English metric card footer localizes system target and source dimension without mutating query fields', async () => {
  const entry = Object.freeze({ ...SAMPLE_CATALOG[0], metricId: 'USG-001', displayName: '智能体访问用户数 UV',
    target: '待按业务SLO/评估基线设定', sourceSheet: 'D1_用户交互', targetStatus: 'WAITING_SOURCE' });
  mockOk([entry]);
  localStorage.setItem('obs.locale', 'en-US');
  render(<I18nProvider><MetricsMonitorPage /></I18nProvider>);
  await screen.findByRole('button', { name: 'View USG-001 Agent visitors (UV)' });
  expect(screen.getByTitle('Pending business SLO / evaluation baseline')).toBeInTheDocument();
  expect(screen.getAllByText('D1 Usage and interaction').length).toBeGreaterThan(0);
  expect(entry.target).toBe('待按业务SLO/评估基线设定');
  expect(entry.sourceSheet).toBe('D1_用户交互');
});

test('English metric details project dimension, definition and responsibility from the same system row', async () => {
  const row = metricPresentationResources.metrics['USG-001'];
  const entry = Object.freeze({ ...SAMPLE_CATALOG[0], metricId: 'USG-001', displayName: row.displayNameZh,
    definition: row.definitionZh, responsibilityDomain: row.responsibilityDomainZh });
  mockOk([entry]);
  localStorage.setItem('obs.locale', 'en-US');
  render(<I18nProvider><MetricsMonitorPage /></I18nProvider>);
  fireEvent.click(await screen.findByRole('button', { name: 'View USG-001 Agent visitors (UV)' }));
  const body = await screen.findByTestId('detail-modal-body');
  expect(body.textContent).toContain('D1 Usage and interaction');
  expect(body.textContent).toContain(row.definitionEn);
  expect(body.textContent).toContain(row.responsibilityDomainEn);
  expect(body.textContent).not.toContain(row.definitionZh);
  expect(entry.definition).toBe(row.definitionZh);
});

test.each([
  ['en-US', 'QLT-022', '条回答', '条回答', 'answers', 'answers'],
  ['en-US', 'QLT-021', '条回答', '条回答', 'answers', 'answers'],
  ['zh-CN', 'QLT-022', '条回答', '条回答', '条回答', '条回答'],
  ['en-US', 'BUS-002', '轮', '轮', 'turns', 'turns'],
  ['en-US', 'QLT-023', '1', '%', '1', '%'],
])('%s %s localizes canonical and display units independently', async (locale, metricId, unit, displayUnit, canonical, display) => {
  const row = metricPresentationResources.metrics[metricId];
  const entry = Object.freeze({ ...SAMPLE_CATALOG[0], metricId, canonicalMetricId: metricId,
    dimension: 'D5', displayName: row.displayNameZh, unit, displayUnit });
  mockOk([entry]);
  localStorage.setItem('obs.locale', locale);
  render(<I18nProvider><MetricsMonitorPage /></I18nProvider>);
  fireEvent.click(await screen.findByRole('button', { name: new RegExp(metricId) }));
  const detail = within(await screen.findByTestId('detail-modal-body'));
  const english = locale === 'en-US';
  expect(detail.getByText(english ? 'Canonical unit' : '规范单位').nextElementSibling.textContent).toBe(canonical);
  expect(detail.getByText(english ? 'Display unit' : '展示单位').nextElementSibling.textContent).toBe(display);
  expect(entry).toMatchObject({ unit, displayUnit });
});

function tieredCatalog() {
  const entries = [];
  const d7Tiers = [
    ...Array(8).fill('TOP_KPI'),
    ...Array(3).fill('RISK_CHILD'),
    ...Array(4).fill('GOVERNANCE_DRAWER'),
    'DERIVED_HIDDEN',
  ];
  d7Tiers.forEach((displayTier, index) => {
    const metricId = `GOV-${String(index + 1).padStart(3, '0')}`;
    entries.push({
      ...SAMPLE_CATALOG[0],
      metricId,
      canonicalMetricId: metricId,
      displayName: `安全治理指标 ${index + 1}`,
      dimension: 'D7',
      displayTier,
    });
  });
  for (let index = 0; index < 6; index += 1) {
    entries.push({
      ...SAMPLE_CATALOG[0],
      metricId: `LOW-${String(index + 1).padStart(3, '0')}`,
      canonicalMetricId: `LOW-${String(index + 1).padStart(3, '0')}`,
      displayName: `低优先级指标 ${index + 1}`,
      implementationPriority: 'LOW',
    });
  }
  while (entries.length < 95) {
    const metricId = `STD-${String(entries.length - 15).padStart(3, '0')}`;
    entries.push({
      ...SAMPLE_CATALOG[0],
      metricId,
      canonicalMetricId: metricId,
      displayName: `常规指标 ${entries.length}`,
    });
  }
  return entries;
}

beforeEach(() => {
  vi.clearAllMocks();
  displayConfigState.config = null;
});


test('sorts finite change magnitudes before missing or non-finite changes and keeps real zero', async () => {
  const entries = ['USG-007', 'USG-010', 'USG-005', 'USG-004', 'USG-002'].map(metricId => ({
    ...SAMPLE_CATALOG[0], metricId, canonicalMetricId: metricId, displayName: metricId + ' sample',
  }));
  mockOk(entries);
  fetchMetricBatch.mockResolvedValue({
    'USG-007': { ...fresh('USG-007', []), status: 'NO_DATA' },
    'USG-010': fresh('USG-010', [1, 1e308]),
    'USG-005': fresh('USG-005', [10, 10]),
    'USG-004': fresh('USG-004', [100, 75]),
    'USG-002': fresh('USG-002', [10, 15]),
  });

  render(<MetricsMonitorPage />);
  await screen.findByText(/50\.0%/);
  fireEvent.click(screen.getByRole('radio', { name: '按变化幅度' }));

  const ordered = [...entries]
    .sort((left, right) => (
      screen.getByText(left.metricId, { exact: true }).compareDocumentPosition(
        screen.getByText(right.metricId, { exact: true }),
      ) & Node.DOCUMENT_POSITION_FOLLOWING ? -1 : 1
    ))
    .map(entry => entry.metricId);
  expect(ordered).toEqual(['USG-002', 'USG-004', 'USG-005', 'USG-007', 'USG-010']);
});


test('dimension sort consumes configured module and in-module metric order', async () => {
  const orderedCatalog = [
    { ...SAMPLE_CATALOG[0], metricId: 'USG-001', canonicalMetricId: 'USG-001', displayName: '访问用户', subDimension: '访问' },
    { ...SAMPLE_CATALOG[0], metricId: 'USG-002', canonicalMetricId: 'USG-002', displayName: '页面访问', subDimension: '访问' },
    { ...SAMPLE_CATALOG[0], metricId: 'USG-009', canonicalMetricId: 'USG-009', displayName: '七日留存', subDimension: '留存' },
  ];
  displayConfigState.config = {
    monitor: {
      hiddenMetricIds: [],
      moduleOrderByDimension: { D1: ['留存', '访问'] },
      metricOrderByModule: { 'D1::访问': ['USG-002', 'USG-001'] },
    },
  };
  mockOk(orderedCatalog);

  render(<MetricsMonitorPage />);

  const retained = await screen.findByText('USG-009');
  const pageViews = screen.getByText('USG-002');
  const visitors = screen.getByText('USG-001');
  expect(retained.compareDocumentPosition(pageViews) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
  expect(pageViews.compareDocumentPosition(visitors) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();

  fireEvent.click(screen.getByRole('radio', { name: 'D1 用户交互' }));
  const retainedShortcut = screen.getByRole('button', { name: '留存' });
  const accessShortcut = screen.getByRole('button', { name: '访问' });
  expect(retainedShortcut.compareDocumentPosition(accessShortcut) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
});

test('renders catalog values and honest waiting states from one batch', async () => {
  mockOk();
  render(<MetricsMonitorPage />);

  await waitFor(() => expect(screen.getByText('USG-002')).toBeInTheDocument());
  expect(screen.getByText('RUN-002')).toBeInTheDocument();
  const qltTile = screen.getByText('QLT-003').closest('[data-testid="metric-tile"]');
  expect(qltTile).toHaveTextContent('待评测');
  expect(qltTile).not.toHaveTextContent('正常');
  expect(screen.getByTestId('hit-count')).toHaveTextContent('3');
  await waitFor(() => expect(fetchMetricBatch).toHaveBeenCalledWith(expect.objectContaining({
    metricIds: ['USG-002', 'RUN-002', 'QLT-003'],
    step: '5m',
  })));
});

test('loads and queries every one of the 95 catalog entries', async () => {
  const catalog = Array.from({ length: 95 }, (_, index) => ({
    ...SAMPLE_CATALOG[0],
    metricId: `USG-${String(index + 1).padStart(3, '0')}`,
    canonicalMetricId: `USG-${String(index + 1).padStart(3, '0')}`,
    displayName: `指标 ${index + 1}`,
  }));
  mockOk(catalog);
  render(<MetricsMonitorPage />);

  await waitFor(() => expect(screen.getByTestId('hit-count')).toHaveTextContent('95'));
  await waitFor(() => expect(fetchMetricBatch).toHaveBeenCalled());
  expect(fetchMetricCatalog).toHaveBeenCalledWith(expect.objectContaining({ includeLow: true, envelope: true }));
  expect(fetchMetricBatch.mock.calls[0][0].metricIds).toHaveLength(95);
});

test('DEMO shows the stale retained sample with its source time and keeps missing sources empty', async () => {
  demoFeature.enabled = true;
  const day = 24 * 3600_000;
  const sourceUpdatedAt = new Date(Date.now() - 3 * day).toISOString();
  mockOk();
  fetchMetricBatch.mockResolvedValue({
    ...batchFor(),
    'USG-002': {
      metricId: 'USG-002', status: 'STALE', thresholdStatus: 'OK', sourceUpdatedAt,
      points: [{ timestamp: sourceUpdatedAt, value: 42, tags: {} }],
    },
  });
  render(<MetricsMonitorPage />);

  const label = '近 7d';
  expect(await screen.findByText(label, { exact: false })).toBeInTheDocument();
  const tile = await screen.findByRole('button', { name: /查看 USG-002/ });
  await waitFor(() => expect(within(tile).getByTestId('metric-value')).toHaveTextContent('42'));
  expect(within(tile).getByText('数据陈旧')).toBeInTheDocument();
  expect(tile.querySelector('time')).toHaveAttribute('datetime', sourceUpdatedAt);
  const waiting = screen.getByRole('button', { name: /查看 QLT-003/ });
  expect(within(waiting).getByTestId('metric-value')).toHaveTextContent('—');
  expect(waiting.querySelector('time')).toBeNull();

  const weekly = fetchMetricBatch.mock.calls.at(-1)[0];
  expect(weekly).toEqual(expect.objectContaining({ step: '1h' }));
  expect(weekly).not.toHaveProperty('displayWindow');
  expect(Date.parse(weekly.to) - Date.parse(weekly.from)).toBe(7 * day);
  expect(Date.parse(weekly.to) - Date.parse(sourceUpdatedAt)).toBeGreaterThan(day);
});

test.each(['2026-10-07T10:10:00.000Z', '2026-10-07T11:00:00.000Z'])(
  'DEMO preserves the fixed Insights evidence window ending %s without the weekly discriminator',
  async (evidenceTo) => {
    demoFeature.enabled = true;
    mockOk();
    const evidenceFrom = '2026-10-07T10:00:00.000Z';
    const params = new URLSearchParams({ metricId: 'USG-002', evidenceFrom, evidenceTo, evidenceStep: '5m' });
    const originalUrl = window.location.href;
    window.history.replaceState(null, '', '/catalog?' + params);
    try {
      render(<MetricsMonitorPage />);
      expect(await screen.findByTestId('metric-evidence-window')).toHaveTextContent('洞察证据窗');
      await waitFor(() => expect(fetchMetricBatch).toHaveBeenCalled());
      const fixed = fetchMetricBatch.mock.calls.at(-1)[0];
      expect(fixed).toEqual(expect.objectContaining({ from: evidenceFrom, to: evidenceTo, step: '5m' }));
      expect(fixed).not.toHaveProperty('displayWindow');
    } finally {
      window.history.replaceState(null, '', originalUrl);
    }
  },
);

test('uses the shared global range: defaults to 24h and follows topbar changes', async () => {
  appState.timeRange = '24h';
  mockOk();
  // 每次 render 都必须接管自己的 unmount：否则上一次的树仍挂在 body 上，
  // 同页会出现两个 metrics-monitor-page，后续断言报 multiple elements。
  let view = render(<MetricsMonitorPage />);
  await waitFor(() => expect(fetchMetricBatch).toHaveBeenCalledTimes(1));
  const initial = fetchMetricBatch.mock.calls.at(-1)[0];

  // 默认周期 = 24h：首屏即按 24h 窗口取数，页头同步标注近 24h（不得再是 6h）
  expect(new Date(initial.to).getTime() - new Date(initial.from).getTime()).toBe(24 * 3600_000);
  expect(screen.getByTestId('metrics-monitor-page')).toHaveTextContent('批量取数 · 近 24h');
  expect(screen.getByTestId('metrics-monitor-page')).not.toHaveTextContent('批量取数 · 近 6h');
  // 页内不再自建周期控件：两套控件会互相矛盾，周期只认顶栏那一个
  expect(screen.queryByText('近 6h', { exact: true })).not.toBeInTheDocument();

  // 顶栏切到 1h ⇒ 本页跟随同一参数，发出精确 1h 窗口的请求
  view.unmount();
  appState.timeRange = '1h';
  view = render(<MetricsMonitorPage />);
  await waitFor(() => {
    const last = fetchMetricBatch.mock.calls.at(-1)[0];
    expect(new Date(last.to).getTime() - new Date(last.from).getTime()).toBe(3600_000);
  });
  expect(screen.getByTestId('metrics-monitor-page')).toHaveTextContent('批量取数 · 近 1h');

  // 顶栏支持的 30m 档位同样可用
  view.unmount();
  appState.timeRange = '30m';
  view = render(<MetricsMonitorPage />);
  await waitFor(() => {
    const last = fetchMetricBatch.mock.calls.at(-1)[0];
    expect(new Date(last.to).getTime() - new Date(last.from).getTime()).toBe(30 * 60_000);
  });

  // 顶栏已支持 7 天；非法持久化值仍回落默认 24h
  view.unmount();
  appState.timeRange = '7d';
  view = render(<MetricsMonitorPage />);
  await waitFor(() => {
    const last = fetchMetricBatch.mock.calls.at(-1)[0];
    expect(new Date(last.to).getTime() - new Date(last.from).getTime()).toBe(7 * 24 * 3600_000);
  });
  expect(screen.getByTestId('metrics-monitor-page')).toHaveTextContent('批量取数 · 近 7d');

  view.unmount();
  appState.timeRange = '14d';
  view = render(<MetricsMonitorPage />);
  await waitFor(() => {
    const last = fetchMetricBatch.mock.calls.at(-1)[0];
    expect(new Date(last.to).getTime() - new Date(last.from).getTime()).toBe(24 * 3600_000);
  });
  expect(screen.getByTestId('metrics-monitor-page')).toHaveTextContent('批量取数 · 近 24h');
});

test('page header no longer duplicates the global refresh control', async () => {
  mockOk();
  render(<MetricsMonitorPage />);
  await screen.findByText('USG-002');

  // 刷新动作已由顶栏全局按钮 + 路由自动刷新承担，页内不再放第二个刷新入口（0915）
  expect(screen.queryByRole('button', { name: '刷新指标' })).not.toBeInTheDocument();
  // 但数据新鲜度时间必须保留：E2E 以「刷新于 HH:mm:ss」为契约断言
  expect(screen.getByText(/刷新于 \d{2}:\d{2}:\d{2}/)).toBeInTheDocument();
});

test('no-data is excluded from normal health and never shown as green normal', async () => {
  fetchMetricCatalog.mockResolvedValue({ metrics: [SAMPLE_CATALOG[0]] });
  fetchMetricBatch.mockResolvedValue({
    'USG-002': { metricId: 'USG-002', status: 'NO_DATA', points: [], thresholdStatus: 'OK' },
  });
  render(<MetricsMonitorPage />);

  const tile = await screen.findByText('USG-002');
  expect(tile.closest('[data-testid="metric-tile"]')).toHaveTextContent('暂无数据');
  expect(tile.closest('[data-testid="metric-tile"]')).not.toHaveTextContent('正常');
  expect(screen.getByTestId('threshold-chip-OK')).toHaveTextContent('0');
});

test('batch API failure renders unavailable state without seeded values', async () => {
  fetchMetricCatalog.mockResolvedValue({ metrics: SAMPLE_CATALOG });
  fetchMetricBatch.mockRejectedValue(new Error('ECONNREFUSED'));
  render(<MetricsMonitorPage />);

  await waitFor(() => expect(screen.getByText('数据加载失败')).toBeInTheDocument());
  expect(screen.getAllByText('查询不可用')).toHaveLength(SAMPLE_CATALOG.length);
  screen.getAllByTestId('metric-value').forEach((value) => expect(value).toHaveTextContent('—'));
  expect(screen.queryByText(/模拟数据/)).not.toBeInTheDocument();
});

test('dimension/search filters remain catalog-driven', async () => {
  mockOk();
  render(<MetricsMonitorPage />);
  await screen.findByText('USG-002');

  fireEvent.click(screen.getAllByText('D2 运行性能')[0]);
  await waitFor(() => expect(screen.getByTestId('hit-count')).toHaveTextContent('1'));
  expect(screen.queryByText('USG-002')).not.toBeInTheDocument();

  fireEvent.click(screen.getAllByText('全部')[0]);
  fireEvent.change(screen.getByPlaceholderText('搜索指标名称 / ID / 口径'), { target: { value: '评测系统' } });
  await waitFor(() => expect(screen.getByTestId('hit-count')).toHaveTextContent('1'));
  expect(screen.getByText('QLT-003')).toBeInTheDocument();
});

test('catalog direction keeps latency increase red', async () => {
  mockOk();
  render(<MetricsMonitorPage />);
  const tile = (await screen.findByText('RUN-002')).closest('[data-testid="metric-tile"]');
  const delta = tile.querySelector('[data-testid="metric-delta"]');
  await waitFor(() => {
    expect(delta.style.color).toBe('rgb(207, 19, 34)');
    expect(delta).toHaveTextContent('↑');
  });
});

test('Space opens metric detail and closing returns focus to the tile', async () => {
  mockOk();
  render(<MetricsMonitorPage />);
  const tile = (await screen.findByText('RUN-002')).closest('[data-testid="metric-tile"]');
  tile.focus();

  fireEvent.keyDown(tile, { key: ' ' });
  await screen.findByTestId('detail-modal-body');
  fireEvent.click(screen.getByRole('button', { name: 'Close' }));

  await waitFor(() => expect(tile).toHaveFocus());
});

test('default production view hides LOW and derived hidden while querying all 95', async () => {
  mockOk(tieredCatalog());
  render(<MetricsMonitorPage />);

  await screen.findByText('GOV-001');
  expect(fetchMetricBatch.mock.calls[0][0].metricIds).toHaveLength(95);
  expect(screen.getByTestId('query-count')).toHaveTextContent('95/95');
  expect(screen.getByTestId('display-count')).toHaveTextContent('88');
  expect(screen.queryByText('LOW-001')).not.toBeInTheDocument();
  expect(screen.queryByText('GOV-016')).not.toBeInTheDocument();
  expect(screen.queryByText('GOV-012')).not.toBeInTheDocument();
});

test('governance drawer stays reachable from the collapsed governance section', async () => {
  mockOk(tieredCatalog());
  render(<MetricsMonitorPage />);

  await screen.findByText('GOV-001');
  expect(screen.queryByText('GOV-012')).not.toBeInTheDocument();
  fireEvent.click(screen.getByTestId('governance-toggle'));
  expect(await screen.findByText('GOV-012')).toBeInTheDocument();
  expect(screen.getByText('GOV-015')).toBeInTheDocument();
});

test('full catalog mode exposes LOW and derived hidden without extra requests', async () => {
  mockOk(tieredCatalog());
  render(<MetricsMonitorPage />);
  await screen.findByText('GOV-001');
  expect(fetchMetricBatch).toHaveBeenCalledTimes(1);

  fireEvent.click(screen.getByText('全量字典'));

  expect(await screen.findByText('LOW-001')).toBeInTheDocument();
  expect(screen.getByText('GOV-016')).toBeInTheDocument();
  expect(screen.getByTestId('display-count')).toHaveTextContent('95');
  expect(fetchMetricBatch).toHaveBeenCalledTimes(1);
});

test('D7 view promotes 8 KPI metrics and keeps the governance drawer collapsed', async () => {
  mockOk(tieredCatalog());
  render(<MetricsMonitorPage />);
  await screen.findByText('GOV-001');

  fireEvent.click(screen.getAllByText('D7 安全观测')[0]);

  expect(await waitFor(() => expect(screen.getByTestId('hit-count')).toHaveTextContent('15')));
  expect(screen.getAllByTestId('metric-tile').length).toBe(11);
  expect(screen.queryByText('GOV-016')).not.toBeInTheDocument();
  expect(screen.queryByText('GOV-012')).not.toBeInTheDocument();
});


test('missing cumulative baseline is a specific diagnosis with no fabricated partial value', async () => {
  const catalog=[{ ...SAMPLE_CATALOG[1], metricId:'RUN-005', canonicalMetricId:'RUN-005', displayName:'大模型调用平均耗时' }];
  mockOk(catalog);
  fetchMetricBatch.mockResolvedValue({ 'RUN-005': { metricId:'RUN-005', points:[], status:'UNAVAILABLE', source:'sql-cumulative-timer-baseline-missing', sourceUpdatedAt:'2026-11-07T17:05:23.057598Z', freshnessSeconds:30 } });
  render(<MetricsMonitorPage />);
  const tile=(await screen.findByText('RUN-005')).closest('[data-testid="metric-tile"]');
  fireEvent.keyDown(tile, {key:'Enter'});
  expect(await screen.findByText('累计指标基线不完整')).toBeInTheDocument();
  expect(screen.getByText('当前时间窗缺少可核对的累计起点，暂不展示不完整的次数或均值。')).toBeInTheDocument();
  expect(screen.queryByText('查询源不可用')).not.toBeInTheDocument();
  expect(screen.queryByText('1631.1')).not.toBeInTheDocument();
});
