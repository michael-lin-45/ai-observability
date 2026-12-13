import React from 'react';
import ConfigProvider from 'antd/es/config-provider';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { SystemScopeContext } from '../../context/SystemScopeContext';
import { I18nProvider } from '../../i18n/I18nProvider';
import { setActiveLocale } from '../../i18n/locale';
import { GLOBAL_REFRESH_EVENT } from '../../lib/pageRefresh';

const api = vi.hoisted(() => ({
  fetchAlertRules: vi.fn(),
  fetchAlertEvents: vi.fn(),
  createAlertRule: vi.fn(),
  updateAlertRule: vi.fn(),
  updateAlertRuleSyncMode: vi.fn(),
  deleteAlertRule: vi.fn(),
  syncAlertRulesFromCatalog: vi.fn(),
  evaluateAlertRulesNow: vi.fn(),
  ackAlertEvent: vi.fn(),
  resolveAlertEvent: vi.fn(),
}));

const auth = vi.hoisted(() => ({
  hasPermission: vi.fn(() => true),
}));

vi.mock('../../api/client', () => api);
vi.mock('../../security/AuthContext', () => ({ useAuth: () => auth }));

// eslint-disable-next-line import/first
import AlertRulesPage from '../AlertRulesPage';

const RULES = [
  {
    id: 1,
    name: '服务端返回首个可见内容耗时',
    metricId: 'RUN-003',
    catalogMetricId: 'RUN-003',
    source: 'CATALOG_SYNC',
    operator: '>',
    threshold: 5000,
    status: 'active',
    notify: 'log-only',
  },
  {
    id: 2,
    name: '自定义延迟规则',
    metricId: 'RUN-001',
    source: 'CUSTOM',
    operator: '>',
    threshold: 2500,
    status: 'active',
    notify: '企微',
  },
];

const EVENTS = [
  {
    id: 10,
    ruleId: 1,
    ruleName: '服务端返回首个可见内容耗时',
    systemKey: 'mobile-bank-jiuwen-java',
    metricId: 'RUN-003',
    severity: 'WARNING',
    status: 'FIRING',
    observedValue: 6200,
    threshold: 5000,
    sourceStatus: 'FRESH',
    source: 'sql',
    sampleSize: 12,
    firedAt: '2026-11-29T02:00:00Z',
    message: '[mobile-bank-jiuwen-java] [WARNING] RUN-003 > 5000 (current=6200)',
  },
];

const PREVIEW_REVISION = 'a'.repeat(64);

// 目录同步弹窗的确定按钮：文字切换后，加载态会稍晚一步才解除，此时点击会被忽略。
// 每次点它之前都先等加载态结束；默认的 1 秒等待在机器卡顿时不够，统一给 6 秒。
const clickWhenIdle = async (button) => {
  await waitFor(() => expect(button).not.toHaveClass('ant-btn-loading'), { timeout: 6000 });
  return button;
};

beforeEach(() => {
  vi.clearAllMocks();
  localStorage.clear();
  localStorage.setItem('obs.locale', 'zh-CN');
  setActiveLocale('zh-CN');
  auth.hasPermission.mockReturnValue(true);
  api.fetchAlertRules.mockResolvedValue(RULES);
  api.fetchAlertEvents.mockResolvedValue({ content: EVENTS });
  api.syncAlertRulesFromCatalog.mockImplementation(async ({ dryRun }) => ({
    dryRun,
    previewRevision: dryRun ? PREVIEW_REVISION : null,
    catalogVersion: '2026-10-31.4',
    createdCount: 3,
    updatedCount: 1,
    skippedCustomCount: 1,
    skippedLockedCount: 2,
    deactivatedCount: 0,
    unchangedCount: 5,
  }));
  api.evaluateAlertRulesNow.mockResolvedValue({
    evaluatedRules: 2,
    evaluatedSystems: 2,
    firedEvents: 1,
    resolvedEvents: 0,
  });
  api.ackAlertEvent.mockResolvedValue({ ...EVENTS[0], status: 'ACKED' });
  api.resolveAlertEvent.mockResolvedValue({ ...EVENTS[0], status: 'RESOLVED' });
});

afterEach(() => {
  cleanup();
  localStorage.clear();
  setActiveLocale('zh-CN');
});

test('renders catalog sync and custom provenance tags and triggers sync/evaluate/event actions', async () => {
  render(
    <I18nProvider>
      <AlertRulesPage />
    </I18nProvider>,
  );

  await screen.findAllByText('服务端返回首个可见内容耗时');
  expect(screen.getByText('字典同步')).toBeInTheDocument();
  expect(screen.getByText('手工规则')).toBeInTheDocument();
  expect(screen.getByText(/系统 mobile-bank-jiuwen-java/)).toBeInTheDocument();

  const previewButton = screen.getByRole('button', { name: /从指标字典同步/ });
  fireEvent.click(previewButton);
  const confirmSync = await screen.findByRole('button', { name: '确认同步' }, { timeout: 10000 });
  const previewDialog = confirmSync.closest('[role="dialog"]');
  const preview = within(previewDialog);
  expect(preview.getByText('2026-10-31.4')).toBeInTheDocument();
  expect(preview.getByText('新增规则').closest('tr')).toHaveTextContent('3');
  expect(preview.getByText('停用规则').closest('tr')).toHaveTextContent('0');
  expect(preview.getByText('跳过锁定规则').closest('tr')).toHaveTextContent('2');
  expect(api.syncAlertRulesFromCatalog.mock.calls).toEqual([[{ dryRun: true }]]);
  fireEvent.click(preview.getByRole('button', { name: /取\s*消/ }));
  expect(api.syncAlertRulesFromCatalog.mock.calls).toEqual([[{ dryRun: true }]]);

  // The browser replay also verifies that closing the preview does not write to the database.
  cleanup();
  render(<I18nProvider><AlertRulesPage /></I18nProvider>);
  fireEvent.click(await screen.findByRole('button', { name: /从指标字典同步/ }));
  await screen.findByText('2026-10-31.4', {}, { timeout: 10000 });
  fireEvent.click(await clickWhenIdle(screen.getByRole('button', { name: '确认同步' })));
  await waitFor(() => expect(api.syncAlertRulesFromCatalog.mock.calls).toEqual([
    [{ dryRun: true }], [{ dryRun: true }], [{ dryRun: false, previewRevision: PREVIEW_REVISION }],
  ]), { timeout: 10000 });

  fireEvent.click(screen.getByRole('button', { name: /立即评估/ }));
  await waitFor(() => expect(api.evaluateAlertRulesNow).toHaveBeenCalledTimes(1), { timeout: 10000 });

  fireEvent.click(screen.getByRole('button', { name: /确认告警/ }));
  const note = await screen.findByRole('textbox', { name: /确认备注/ }, { timeout: 10000 });
  const ackDialog = note.closest('[role="dialog"]');
  const submitAck = within(ackDialog).getByRole('button', { name: '确认告警' });
  expect(submitAck).toBeEnabled();
  expect(note).toHaveAttribute('maxlength', '512');
  expect(api.ackAlertEvent).not.toHaveBeenCalled();
  fireEvent.change(note, { target: { value: '检查中' } });
  api.fetchAlertEvents.mockResolvedValue({ content: [{ ...EVENTS[0], status: 'ACKED',
    acknowledgedBy: 'operator', acknowledgedAt: '2026-12-03T01:45:00Z', acknowledgmentNote: '检查中' }] });
  fireEvent.click(submitAck);
  await waitFor(() => expect(api.ackAlertEvent).toHaveBeenCalledWith(
    10, { systemKey: 'mobile-bank-jiuwen-java' }, '检查中'), { timeout: 10000 });
  expect(await screen.findByText('ACKED', {}, { timeout: 10000 })).toBeInTheDocument();
  expect(screen.getByText('确认人 operator')).toBeInTheDocument();
  expect(screen.getByText(/确认时间/)).toBeInTheDocument();
  expect(screen.getByText('检查中', { selector: 'span' })).toBeInTheDocument();
  await waitFor(() => expect(screen.getByRole('button', { name: /解决告警/ })).not.toHaveClass('ant-btn-loading'), { timeout: 10000 });

  fireEvent.click(screen.getByRole('button', { name: /解决告警/ }));
  await waitFor(() => expect(api.resolveAlertEvent).toHaveBeenCalledWith(10, { systemKey: 'mobile-bank-jiuwen-java' }), { timeout: 10000 });
  // 这条流程最长：空闲机器约 11 秒，16 个 worker 满载时 40–50 秒。总超时给足，是因为用例一旦被总超时打断，
  // 它挂起的后续步骤不会停止，会继续在本文件下一条用例的页面上点击（实测会点下「确认同步」）。
}, 120000);

test('invalidates a conflicting catalog sync preview and requires a new confirmation', async () => {
  const nextRevision = 'b'.repeat(64);
  api.fetchAlertRules.mockResolvedValue([]);
  api.fetchAlertEvents.mockResolvedValue({ content: [] });
  api.syncAlertRulesFromCatalog
    .mockResolvedValueOnce({ dryRun: true, previewRevision: PREVIEW_REVISION })
    .mockRejectedValueOnce({ response: { status: 409 } })
    .mockResolvedValueOnce({ dryRun: true, previewRevision: nextRevision });
  render(<ConfigProvider theme={{ token: { motion: false } }}><I18nProvider><AlertRulesPage /></I18nProvider></ConfigProvider>);

  const openPreview = screen.getByRole('button', { name: /从指标字典同步/ });
  fireEvent.click(openPreview);
  fireEvent.click(await clickWhenIdle(await screen.findByRole('button', { name: '确认同步' }, { timeout: 6000 })));
  const reloadPreview = (await screen.findByText('重新预览', { selector: 'button span' }, { timeout: 6000 })).closest('button');
  const conflictDialog = within(reloadPreview.closest('[role="dialog"]'));
  expect(conflictDialog.getByText('目录或告警规则已变化，请重新预览后再确认。')).toBeInTheDocument();
  expect(screen.queryByRole('button', { name: '确认同步' })).toBeNull();
  expect(api.syncAlertRulesFromCatalog).toHaveBeenCalledTimes(2);

  fireEvent.click(await clickWhenIdle(reloadPreview));
  const renewedConfirm = (await screen.findByText('确认同步', { selector: 'button span' }, { timeout: 6000 })).closest('button');
  expect(screen.queryByText('目录或告警规则已变化，请重新预览后再确认。')).toBeNull();
  expect(api.syncAlertRulesFromCatalog).toHaveBeenLastCalledWith({ dryRun: true });
  fireEvent.click(await clickWhenIdle(renewedConfirm));
  await waitFor(() => expect(api.syncAlertRulesFromCatalog).toHaveBeenLastCalledWith({ dryRun: false, previewRevision: nextRevision }), { timeout: 6000 });
}, 30000);

test('changes managed-rule sync mode only after confirmation through its dedicated API', async () => {
  let syncMode = 'AUTO';
  api.fetchAlertRules.mockImplementation(async () => [{ ...RULES[0], syncMode }, RULES[1]]);
  api.updateAlertRuleSyncMode.mockImplementation(async (_id, mode) => { syncMode = mode; });

  render(<I18nProvider><AlertRulesPage /></I18nProvider>);
  const managedRow = within(await screen.findByRole('row', { name: /RUN-003/ }));
  const customRow = within(screen.getByRole('row', { name: /RUN-001/ }));
  expect(customRow.queryByRole('button', { name: '锁定阈值' })).toBeNull();
  fireEvent.click(managedRow.getByRole('button', { name: '锁定阈值' }));
  expect(api.updateAlertRuleSyncMode).not.toHaveBeenCalled();
  fireEvent.click(await screen.findByRole('button', { name: /取\s*消/ }));
  expect(api.updateAlertRuleSyncMode).not.toHaveBeenCalled();
  fireEvent.click(managedRow.getByRole('button', { name: '锁定阈值' }));
  const confirmLock = (await screen.findByText(/锁定后，字典同步会保留/)).closest('.ant-popover');
  fireEvent.click(within(confirmLock).getByRole('button', { name: '锁定阈值' }));
  await waitFor(() => expect(api.updateAlertRuleSyncMode).toHaveBeenCalledWith(1, 'LOCKED'));
  expect(await managedRow.findByText('已锁定')).toBeVisible();

  const resume = await managedRow.findByRole('button', { name: /恢复自动同步/ });
  await waitFor(() => expect(resume).toBeEnabled());
  fireEvent.click(resume);
  const confirmAuto = (await screen.findByText(/解除锁定后，下一次字典同步/)).closest('.ant-popover');
  fireEvent.click(within(confirmAuto).getByRole('button', { name: /恢复自动同步/ }));
  await waitFor(() => expect(api.updateAlertRuleSyncMode).toHaveBeenCalledWith(1, 'AUTO'));
  await waitFor(() => expect(managedRow.queryByText('已锁定')).toBeNull());
  expect(api.updateAlertRuleSyncMode).toHaveBeenCalledTimes(2);
  expect(api.updateAlertRule).not.toHaveBeenCalled();
}, 30000);

test('renders bilingual English labels when locale is en-US', async () => {
  localStorage.setItem('obs.locale', 'en-US');
  setActiveLocale('en-US');

  render(
    <I18nProvider>
      <AlertRulesPage />
    </I18nProvider>,
  );

  await screen.findAllByText('服务端返回首个可见内容耗时');
  expect(screen.getByRole('button', { name: /Sync from catalog/ })).toBeInTheDocument();
  expect(screen.getByRole('button', { name: /Evaluate now/ })).toBeInTheDocument();
  expect(screen.getByText('Catalog sync')).toBeInTheDocument();
  expect(screen.getByText('Manual rule')).toBeInTheDocument();
  expect(screen.getByRole('button', { name: /Acknowledge/ })).toBeInTheDocument();
  expect(screen.getByRole('button', { name: /Resolve/ })).toBeInTheDocument();
});

test.each([
  ['zh-CN', '字典同步', '手工规则', '已锁定', '字典已更新', '绑定目录'],
  ['en-US', 'Catalog sync', 'Manual rule', 'Locked', 'Catalog changed', 'Bound catalog'],
])('renders read-only lock and drift cues from the rule list in %s', async (locale, synced, custom, locked, drift, version) => {
  localStorage.setItem('obs.locale', locale);
  setActiveLocale(locale);
  auth.hasPermission.mockImplementation((code) => code === 'OBS_ALERT_READ');
  const makeRule = (id, metricId, overrides = {}) => ({ ...RULES[0], id, metricId, ...overrides });
  api.fetchAlertRules.mockResolvedValue([
    makeRule(10, 'QLT-011', { syncMode: 'LOCKED', catalogDrift: true, catalogVersion: '2026-10-31.3', threshold: 0.08 }),
    makeRule(11, 'QLT-012', { syncMode: 'LOCKED', catalogDrift: false, catalogVersion: '2026-10-31.4' }),
    makeRule(12, 'QLT-013', { syncMode: 'AUTO', catalogDrift: false, catalogVersion: '2026-10-31.4' }),
    makeRule(13, 'QLT-014', { source: 'CUSTOM', syncMode: 'LOCKED', catalogDrift: true, catalogVersion: '2026-10-31.4' }),
    makeRule(14, 'QLT-015'),
    makeRule(15, 'QLT-016', { syncMode: 'LOCKED' }),
  ]);
  api.fetchAlertEvents.mockResolvedValue({ content: [] });

  render(<I18nProvider><AlertRulesPage /></I18nProvider>);
  await screen.findByText('QLT-011');
  const row = (metricId) => within(screen.getByText(metricId).closest('tr'));

  expect(row('QLT-011').getByText(synced)).toBeVisible();
  expect(row('QLT-011').getByText(locked)).toBeVisible();
  expect(row('QLT-011').queryByRole('button', { name: /恢复自动同步|Resume auto sync/ })).toBeNull();
  expect(row('QLT-013').queryByRole('button', { name: /锁定阈值|Lock threshold/ })).toBeNull();
  expect(api.updateAlertRuleSyncMode).not.toHaveBeenCalled();
  expect(row('QLT-011').getByText(drift)).toBeVisible();
  expect(row('QLT-011').getByText(version + ' 2026-10-31.3')).toBeVisible();
  expect(row('QLT-011').getByText('> 0.08')).toBeVisible();
  row('QLT-011').getAllByRole('button').forEach((button) => expect(button).toBeDisabled());

  expect(row('QLT-012').getByText(locked)).toBeVisible();
  expect(row('QLT-012').getByText(version + ' 2026-10-31.4')).toBeVisible();
  expect(row('QLT-012').queryByText(drift)).toBeNull();
  expect(row('QLT-013').getByText(synced)).toBeVisible();
  expect(row('QLT-014').getByText(custom)).toBeVisible();
  for (const metricId of ['QLT-013', 'QLT-014', 'QLT-015']) {
    expect(row(metricId).queryByText(locked)).toBeNull();
    expect(row(metricId).queryByText(drift)).toBeNull();
    expect(row(metricId).queryByText(new RegExp(version))).toBeNull();
  }
  expect(row('QLT-016').getByText(locked)).toBeVisible();
  expect(row('QLT-016').queryByText(drift)).toBeNull();
  expect(row('QLT-016').queryByText(new RegExp(version))).toBeNull();

  expect(api.fetchAlertRules).toHaveBeenCalledTimes(1);
  expect(api.fetchAlertEvents).toHaveBeenCalledTimes(1);
  for (const [name, operation] of Object.entries(api)) {
    if (!name.startsWith('fetch')) expect(operation).not.toHaveBeenCalled();
  }
});


const SPRING_SYSTEM = 'mbank-demo';
const JIUWEN_SYSTEM = 'mobile-bank-jiuwen-java';

function scopedPage(mode, generation, selectedSystemKey = null, readableSystemKeys = [SPRING_SYSTEM, JIUWEN_SYSTEM]) {
  return (
    <SystemScopeContext.Provider value={{ mode, generation, selectedSystemKey, readableSystemKeys }}>
      <I18nProvider><AlertRulesPage /></I18nProvider>
    </SystemScopeContext.Provider>
  );
}

function observedState(systemKey, currentValue, dataSourceStatus, activeEventStatus = null) {
  return { systemKey, currentValue, dataSourceStatus, activeEventStatus, lastEvaluatedAt: '2026-12-03T01:45:00Z' };
}

test.each([
  { read: 'fetchAlertRules', other: 'fetchAlertEvents', error: '告警规则加载失败', empty: '暂无告警规则', recovered: [], unaffected: EVENTS[0].message },
  { read: 'fetchAlertEvents', other: 'fetchAlertRules', error: '告警事件加载失败', empty: '暂无告警事件', recovered: { content: [] }, unaffected: RULES[1].name },
])('retries $read independently and shows an empty state only after a successful read', async ({ read, other, error, empty, recovered, unaffected }) => {
  api[read].mockRejectedValueOnce(new Error('read failed')).mockResolvedValueOnce(recovered);
  render(scopedPage('single', 1, JIUWEN_SYSTEM));

  const notice = await screen.findByRole('alert');
  expect(within(notice).getByText(error)).toBeVisible();
  expect(screen.queryByText(empty)).toBeNull();
  expect(await screen.findByText(unaffected)).toBeVisible();

  fireEvent.click(within(notice).getByRole('button', { name: /重\s*试/ }));

  expect(await screen.findByText(empty)).toBeVisible();
  expect(screen.queryByRole('alert')).toBeNull();
  expect(api[read]).toHaveBeenCalledTimes(2);
  expect(api[read]).toHaveBeenLastCalledWith({ systemKey: JIUWEN_SYSTEM });
  expect(api[other]).toHaveBeenCalledTimes(1);
});

test('keeps previous results while a refresh fails only in the current authorization scope', async () => {
  const view = render(scopedPage('single', 1, JIUWEN_SYSTEM));
  expect(await screen.findByText(RULES[1].name)).toBeVisible();
  expect(await screen.findByText(EVENTS[0].message)).toBeVisible();

  api.fetchAlertRules.mockRejectedValue(new Error('rules unavailable'));
  api.fetchAlertEvents.mockRejectedValue(new Error('events unavailable'));
  await act(async () => window.dispatchEvent(new Event(GLOBAL_REFRESH_EVENT)));

  expect(screen.getAllByText('当前显示上次成功加载的数据。')).toHaveLength(2);
  expect(screen.getByText(RULES[1].name)).toBeVisible();
  expect(screen.getByText(EVENTS[0].message)).toBeVisible();

  view.rerender(scopedPage('single', 2, SPRING_SYSTEM));
  expect(await screen.findByText('告警规则加载失败')).toBeVisible();
  expect(await screen.findByText('告警事件加载失败')).toBeVisible();
  expect(screen.queryByText('当前显示上次成功加载的数据。')).toBeNull();
  expect(screen.queryByText(RULES[1].name)).toBeNull();
  expect(screen.queryByText(EVENTS[0].message)).toBeNull();
  expect(api.fetchAlertRules).toHaveBeenLastCalledWith({ systemKey: SPRING_SYSTEM });
  expect(api.fetchAlertEvents).toHaveBeenLastCalledWith({ systemKey: SPRING_SYSTEM });
});

test('shows assigned observations, including a measured zero, without using global values or filling missing ones', async () => {
  api.fetchAlertRules.mockResolvedValue([
    {
      ...RULES[0],
      currentValue: 999,
      systemStates: [
        observedState(SPRING_SYSTEM, 0, 'FRESH', 'FIRING'),
        observedState(JIUWEN_SYSTEM, 0, 'NO_DATA'),
        observedState('unassigned-fixture', 777, 'FRESH'),
      ],
    },
    { ...RULES[1], currentValue: 444 },
  ]);

  render(scopedPage('all', 0));
  const row = within(await screen.findByRole('row', { name: /RUN-003/ }));
  const spring = within(row.getByText(SPRING_SYSTEM).closest('[role="listitem"]'));
  expect(spring.getByText('0', { exact: true })).toBeVisible();
  expect(spring.getByText('实时')).toBeVisible();
  expect(spring.getByText('告警中')).toBeVisible();
  const jiuwen = within(row.getByText(JIUWEN_SYSTEM).closest('[role="listitem"]'));
  expect(jiuwen.getByText('暂无数据')).toBeVisible();
  expect(jiuwen.getByText('—')).toBeVisible();
  expect(jiuwen.queryByText('0', { exact: true })).toBeNull();
  expect(row.queryByText('unassigned-fixture')).toBeNull();
  expect(screen.queryByText('999', { exact: true })).toBeNull();
  expect(screen.queryByText('444', { exact: true })).toBeNull();
  expect(screen.getByText('暂无系统观测')).toBeVisible();
  expect(api.fetchAlertRules).toHaveBeenCalledWith({});
  expect(api.fetchAlertEvents).toHaveBeenCalledWith({});
});

test('narrows both reads on system selection and discards an older response that finishes afterward', async () => {
  let resolveSpring;
  api.fetchAlertRules.mockImplementation(({ systemKey }) => {
    if (systemKey === SPRING_SYSTEM) {
      return new Promise((resolve) => { resolveSpring = resolve; });
    }
    return Promise.resolve([{ ...RULES[0], systemStates: [
      observedState(JIUWEN_SYSTEM, 2000, 'FRESH'),
      observedState(SPRING_SYSTEM, 3000, 'FRESH'),
    ] }]);
  });
  api.fetchAlertEvents.mockResolvedValue({ content: [] });

  const view = render(scopedPage('single', 1, SPRING_SYSTEM));
  await waitFor(() => expect(api.fetchAlertRules).toHaveBeenCalledWith({ systemKey: SPRING_SYSTEM }));
  view.rerender(scopedPage('single', 2, JIUWEN_SYSTEM));
  await screen.findByText('2000', { exact: true });
  expect(api.fetchAlertRules).toHaveBeenLastCalledWith({ systemKey: JIUWEN_SYSTEM });
  expect(api.fetchAlertEvents).toHaveBeenLastCalledWith({ systemKey: JIUWEN_SYSTEM });

  await act(async () => {
    resolveSpring([{ ...RULES[0], systemStates: [observedState(SPRING_SYSTEM, 1000, 'FRESH')] }]);
  });
  const row = within(screen.getByRole('row', { name: /RUN-003/ }));
  expect(row.getByText(JIUWEN_SYSTEM)).toBeVisible();
  expect(row.queryByText(SPRING_SYSTEM)).toBeNull();
  expect(row.queryByText('1000', { exact: true })).toBeNull();
  expect(row.queryByText('3000', { exact: true })).toBeNull();

  const calls = [api.fetchAlertRules.mock.calls.length, api.fetchAlertEvents.mock.calls.length];
  view.rerender(scopedPage('none', 3, null, []));
  expect(screen.queryByText('2000', { exact: true })).toBeNull();
  expect([api.fetchAlertRules.mock.calls.length, api.fetchAlertEvents.mock.calls.length]).toEqual(calls);
});
