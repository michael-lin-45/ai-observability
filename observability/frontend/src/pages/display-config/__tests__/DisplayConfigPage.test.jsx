import React from 'react';
import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, test, vi } from 'vitest';
import DisplayConfigPage from '../DisplayConfigPage';
import { setActiveLocale } from '../../../i18n/locale';
import { metricPresentationResources } from '../../../i18n/metricPresentation';

afterEach(() => setActiveLocale('zh-CN'));

const { fetchMetricCatalog, save } = vi.hoisted(() => ({
  fetchMetricCatalog: vi.fn(),
  save: vi.fn(),
}));

const configState = vi.hoisted(() => ({ current: null }));

const CONFIG = {
  schemaVersion: 1,
  version: 3,
  dashboard: {
    zones: [
      {
        id: 'diagnosis', kind: 'diagnosis', name: '诊断摘要', letter: null, hidden: false,
        cards: [],
      },
      {
        id: 'A', kind: 'kpi', name: '系统健康', letter: 'A', hidden: false,
        cards: [
          {
            id: 'a-uv',
            title: '访问用户量',
            primary: { expr: 'USG-001' },
            secondary: [{ expr: 'USG-003', label: '提问次数' }],
          },
          { id: 'a-load', title: '请求负载', primary: { expr: 'REL-016' }, secondary: [] },
        ],
      },
    ],
  },
  monitor: { hiddenMetricIds: [], moduleOrderByDimension: {}, metricOrderByModule: {} },
};

const CATALOG = [
  { metricId: 'USG-001', displayName: '访问用户', dimension: 'D1', dimensionName: '使用', subDimension: '访问', status: 'AVAILABLE' },
  { metricId: 'USG-002', displayName: '页面访问', dimension: 'D1', dimensionName: '使用', subDimension: '访问', status: 'AVAILABLE' },
  { metricId: 'USG-009', displayName: '七日留存', dimension: 'D1', dimensionName: '使用', subDimension: '留存', status: 'WAITING_SOURCE' },
];

vi.mock('../../../api/client', () => ({ fetchMetricCatalog }));
vi.mock('../DisplayConfigContext', () => ({
  useDisplayConfig: () => ({ config: configState.current, save }),
}));

beforeEach(() => {
  vi.clearAllMocks();
  configState.current = CONFIG;
  fetchMetricCatalog.mockResolvedValue({ metrics: CATALOG });
});

test('English monitor settings translate catalog rows and filter labels without saving configuration', async () => {
  const row = metricPresentationResources.metrics['USG-001'];
  const entry = { ...CATALOG[0], displayName: row.displayNameZh, subDimension: row.subDimensionZh };
  fetchMetricCatalog.mockResolvedValue({ metrics: [entry] });
  setActiveLocale('en-US');
  const before = JSON.stringify(CONFIG);
  render(<DisplayConfigPage />);
  fireEvent.click(await screen.findByRole('tab', { name: 'Metric catalog' }));
  const panel = within(screen.getByRole('tabpanel', { name: 'Metric catalog' }));
  expect(await panel.findByText('Agent visitors (UV)')).toBeTruthy();
  expect(screen.getByRole('button', { name: 'All dimensions', exact: true })).toBeTruthy();
  expect(screen.getByRole('button', { name: 'All statuses', exact: true })).toBeTruthy();
  expect(screen.getByText('Usage and interaction', { exact: true })).toBeTruthy();
  expect(screen.getByText('Visits and activation', { exact: true })).toBeTruthy();
  fireEvent.change(screen.getByPlaceholderText('Search ID or name'), { target: { value: 'Agent visitors' } });
  expect(panel.getByText('Agent visitors (UV)')).toBeTruthy();
  expect(JSON.stringify(CONFIG)).toBe(before);
  expect(save).not.toHaveBeenCalled();
});

describe('dashboard diagnosis scope copy', () => {
  test('names the zones the diagnosis strip really scans and never advertises a fixed A–E range', async () => {
    // E 区隐藏后，真实扫描范围只有 A；文案若写死 A–E 就是在骗人。
    configState.current = {
      ...CONFIG,
      dashboard: {
        zones: [
          ...CONFIG.dashboard.zones,
          { id: 'E', kind: 'kpi', name: '知识检索', letter: 'E', hidden: true, cards: [] },
        ],
      },
    };
    render(<DisplayConfigPage />);

    expect(await screen.findByText(
      '诊断摘要只读取未隐藏展示区（A）的主/副指标；可配置名称与显隐，判定规则由系统维护。',
    )).toBeTruthy();
    expect(screen.getAllByText('扫描未隐藏展示区（A）').length).toBeGreaterThan(0);
    expect(screen.queryByText(/A–E/)).toBeNull();
  });

  test('falls back to a neutral scope when every kpi zone is hidden', async () => {
    configState.current = {
      ...CONFIG,
      dashboard: {
        zones: CONFIG.dashboard.zones.map((zone) => (
          zone.kind === 'kpi' ? { ...zone, hidden: true } : zone
        )),
      },
    };
    render(<DisplayConfigPage />);

    expect(await screen.findByText(
      '诊断摘要只读取未隐藏展示区的主/副指标；可配置名称与显隐，判定规则由系统维护。',
    )).toBeTruthy();
  });
});

describe('dashboard ordering controls', () => {
  test('moves modules and cards while disabling boundary actions', async () => {
    fetchMetricCatalog.mockReturnValue(new Promise(() => {}));
    render(<DisplayConfigPage />);

    expect(screen.getByRole('button', { name: '上移模块 诊断摘要' })).toBeDisabled();
    fireEvent.click(screen.getByRole('button', { name: '上移模块 系统健康' }));
    expect(screen.getByTestId('dashboard-zone-A').compareDocumentPosition(
      screen.getByTestId('dashboard-zone-diagnosis'),
    ) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();

    fireEvent.click(screen.getByRole('button', { name: '下移指标 访问用户量' }));
    expect(screen.getByTestId('dashboard-card-a-load').compareDocumentPosition(
      screen.getByTestId('dashboard-card-a-uv'),
    ) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    expect(screen.getByRole('button', { name: '下移指标 访问用户量' })).toBeDisabled();
    expect(screen.getByTestId('dashboard-card-a-uv')).toHaveTextContent('提问次数');
  });

  test('keeps bilingual aliases independent from the advanced expression in the card modal', async () => {
    render(<DisplayConfigPage />);
    fireEvent.click(await screen.findByTestId('edit-card-a-uv'));
    fireEvent.change(screen.getByTestId('secondary-0-expr'), { target: { value: 'USG-017' } });
    fireEvent.change(screen.getByTestId('secondary-0-alias-zh'), { target: { value: '人均提问' } });
    expect(screen.getByTestId('secondary-0-alias-zh')).toHaveValue('人均提问');
    expect(screen.getByTestId('secondary-0-expr')).toHaveValue('USG-017');
    expect(screen.getByTestId('secondary-0-alias-en')).toBeTruthy();
  });
});

describe('unified primary alias', () => {
  test('retains the configured title in one alias input while the expression is changed', async () => {
    render(<DisplayConfigPage />);
    fireEvent.click(await screen.findByTestId('edit-card-a-uv'));
    fireEvent.change(screen.getByTestId('primary-alias-zh'), { target: { value: 'UV' } });
    fireEvent.change(screen.getByTestId('primary-expr'), { target: { value: 'USG-002' } });
    expect(screen.getByTestId('primary-alias-zh')).toHaveValue('UV');
  });

  test('preserves conflicting legacy names and requires an explicit merge choice', async () => {
    configState.current = structuredClone(CONFIG);
    configState.current.dashboard.zones[1].cards[0].primary.label = '旧标签';
    render(<DisplayConfigPage />);
    fireEvent.click(await screen.findByTestId('edit-card-a-uv'));
    expect(screen.getByText('原值将保留备查，之后只使用一套双语别名。')).toBeTruthy();
    fireEvent.click(screen.getByTestId('card-apply'));
    expect(screen.getByRole('alert')).toHaveTextContent('请确认');
    fireEvent.click(screen.getByRole('button', { name: '使用旧标签：旧标签' }));
    expect(screen.getByTestId('primary-alias-zh')).toHaveValue('旧标签');
    expect(configState.current.dashboard.zones[1].cards[0].title).toBe('访问用户量');
    expect(configState.current.dashboard.zones[1].cards[0].primary.label).toBe('旧标签');
  });
});

describe('metric monitor ordering controls', () => {
  test('keeps multiple status pills active and bulk edits only the visible selection', async () => {
    fetchMetricCatalog.mockResolvedValue({ metrics: [
      ...CATALOG,
      { metricId: 'BUS-015', displayName: '满意度', dimension: 'D6', status: 'WAITING_EXTERNAL' },
    ] });
    render(<DisplayConfigPage />);
    fireEvent.click(screen.getByRole('tab', { name: '指标全景' }));
    await screen.findByRole('checkbox', { name: /USG-009/ });
    fireEvent.click(screen.getByRole('button', { name: '待数据源', exact: true }));
    fireEvent.click(screen.getByRole('button', { name: '需外部', exact: true }));
    expect(screen.getByRole('button', { name: '待数据源', pressed: true })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '需外部', pressed: true })).toBeInTheDocument();
    expect(screen.queryByRole('checkbox', { name: /USG-001/ })).not.toBeInTheDocument();

    fireEvent.click(screen.getByRole('button', { name: '全不选', exact: true }));
    fireEvent.click(screen.getByRole('button', { name: '全部状态', exact: true }));
    expect(screen.getByRole('checkbox', { name: /USG-001/ })).toBeChecked();
    expect(screen.getByRole('checkbox', { name: /USG-009/ })).not.toBeChecked();
    expect(screen.getByRole('checkbox', { name: /BUS-015/ })).not.toBeChecked();
  });

  test('moving a metric does not toggle its visibility checkbox', async () => {
    render(<DisplayConfigPage />);
    fireEvent.click(screen.getByRole('tab', { name: '指标全景' }));

    const checkbox = await screen.findByRole('checkbox', { name: /USG-001/ });
    expect(checkbox).toBeChecked();
    fireEvent.click(screen.getByRole('button', { name: '下移指标 USG-001' }));

    expect(checkbox).toBeChecked();
  });

  test('moves second-level modules and disables ordering while search filters siblings', async () => {
    render(<DisplayConfigPage />);
    fireEvent.click(screen.getByRole('tab', { name: '指标全景' }));

    await screen.findByText('七日留存');
    fireEvent.click(screen.getByRole('button', { name: '上移二级模块 D1 留存' }));
    expect(screen.getByTestId('monitor-module-D1::留存').compareDocumentPosition(
      screen.getByTestId('monitor-module-D1::访问'),
    ) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();

    fireEvent.change(screen.getByPlaceholderText('搜索 ID / 名称'), { target: { value: '访问' } });
    await waitFor(() => expect(screen.getByRole('button', { name: '下移指标 USG-001' })).toBeDisabled());
    expect(screen.getByRole('button', { name: '下移二级模块 D1 访问' })).toBeDisabled();
  });
});
