import React from 'react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { I18nProvider } from '../../i18n/I18nProvider';
import { setActiveLocale } from '../../i18n/locale';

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
  fireEvent.click(screen.getByRole('button', { name: '确认同步' }));
  await waitFor(() => expect(api.syncAlertRulesFromCatalog.mock.calls).toEqual([
    [{ dryRun: true }], [{ dryRun: true }], [{ dryRun: false }],
  ]));

  fireEvent.click(screen.getByRole('button', { name: /立即评估/ }));
  await waitFor(() => expect(api.evaluateAlertRulesNow).toHaveBeenCalledTimes(1));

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
    10, { systemKey: 'mobile-bank-jiuwen-java' }, '检查中'));
  expect(await screen.findByText('ACKED')).toBeInTheDocument();
  expect(screen.getByText('确认人 operator')).toBeInTheDocument();
  expect(screen.getByText(/确认时间/)).toBeInTheDocument();
  expect(screen.getByText('检查中', { selector: 'span' })).toBeInTheDocument();
  await waitFor(() => expect(screen.getByRole('button', { name: /解决告警/ })).not.toHaveClass('ant-btn-loading'));

  fireEvent.click(screen.getByRole('button', { name: /解决告警/ }));
  await waitFor(() => expect(api.resolveAlertEvent).toHaveBeenCalledWith(10, { systemKey: 'mobile-bank-jiuwen-java' }));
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
});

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
