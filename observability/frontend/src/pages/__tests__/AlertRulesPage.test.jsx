import React from 'react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { I18nProvider } from '../../i18n/I18nProvider';
import { setActiveLocale } from '../../i18n/locale';

const api = vi.hoisted(() => ({
  fetchAlertRules: vi.fn(),
  fetchAlertEvents: vi.fn(),
  createAlertRule: vi.fn(),
  updateAlertRule: vi.fn(),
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
  api.syncAlertRulesFromCatalog.mockResolvedValue({
    createdCount: 3,
    updatedCount: 1,
    skippedCustomCount: 1,
  });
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
  expect(screen.getByText('自定义')).toBeInTheDocument();
  expect(screen.getByText(/系统 mobile-bank-jiuwen-java/)).toBeInTheDocument();

  fireEvent.click(screen.getByRole('button', { name: /从指标字典同步/ }));
  await waitFor(() => expect(api.syncAlertRulesFromCatalog).toHaveBeenCalledTimes(1));

  fireEvent.click(screen.getByRole('button', { name: /立即评估/ }));
  await waitFor(() => expect(api.evaluateAlertRulesNow).toHaveBeenCalledTimes(1));

  fireEvent.click(screen.getByRole('button', { name: /确认告警/ }));
  await waitFor(() => expect(api.ackAlertEvent).toHaveBeenCalledWith(10, { systemKey: 'mobile-bank-jiuwen-java' }));
  await waitFor(() => expect(screen.getByRole('button', { name: /解决告警/ })).not.toHaveClass('ant-btn-loading'));

  fireEvent.click(screen.getByRole('button', { name: /解决告警/ }));
  await waitFor(() => expect(api.resolveAlertEvent).toHaveBeenCalledWith(10, { systemKey: 'mobile-bank-jiuwen-java' }));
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
  expect(screen.getByText('Custom')).toBeInTheDocument();
  expect(screen.getByRole('button', { name: /Acknowledge/ })).toBeInTheDocument();
  expect(screen.getByRole('button', { name: /Resolve/ })).toBeInTheDocument();
});
