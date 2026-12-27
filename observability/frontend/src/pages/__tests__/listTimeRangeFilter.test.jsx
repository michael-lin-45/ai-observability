import React from 'react';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import SessionViewerPage from '../SessionViewerPage';
import TraceExplorerPage from '../TraceExplorerPage';
import { setActiveLocale } from '../../i18n/locale';
import { LIST_TIME_RANGE_OPTIONS, resolveTimeRangeFrom } from '../../utils/timeRange';

const fetchSessions = vi.hoisted(() => vi.fn());
const fetchSessionDetail = vi.hoisted(() => vi.fn());
const fetchTraces = vi.hoisted(() => vi.fn());
const fetchTraceDetail = vi.hoisted(() => vi.fn());

vi.mock('../../api/client', () => ({
  fetchSessions,
  fetchSessionDetail,
  fetchTraces,
  fetchTraceDetail,
}));

vi.mock('../../hooks/useGlobalRefresh', () => ({ default: () => {} }));

beforeEach(() => {
  setActiveLocale('zh-CN');
  fetchSessions.mockReset().mockResolvedValue({ content: [], totalElements: 0 });
  fetchSessionDetail.mockReset();
  fetchTraces.mockReset().mockResolvedValue({ content: [], totalElements: 0 });
  fetchTraceDetail.mockReset();
  window.history.replaceState(null, '', '/');
});

afterEach(() => {
  setActiveLocale('zh-CN');
});

test('resolveTimeRangeFrom maps all 8 options accurately and omits from for default all', () => {
  const fixedNow = Date.parse('2026-12-10T00:00:00.000Z');
  expect(LIST_TIME_RANGE_OPTIONS.map((o) => o.value)).toEqual([
    '', '1h', '6h', '12h', '1d', '7d', '30d', '90d',
  ]);
  expect(resolveTimeRangeFrom('', fixedNow)).toBeUndefined();
  expect(resolveTimeRangeFrom('1h', fixedNow)).toBe('2026-12-09T23:00:00.000Z');
  expect(resolveTimeRangeFrom('6h', fixedNow)).toBe('2026-12-09T18:00:00.000Z');
  expect(resolveTimeRangeFrom('12h', fixedNow)).toBe('2026-12-09T12:00:00.000Z');
  expect(resolveTimeRangeFrom('1d', fixedNow)).toBe('2026-12-09T00:00:00.000Z');
  expect(resolveTimeRangeFrom('7d', fixedNow)).toBe('2026-12-03T00:00:00.000Z');
  expect(resolveTimeRangeFrom('30d', fixedNow)).toBe('2026-11-10T00:00:00.000Z');
  expect(resolveTimeRangeFrom('90d', fixedNow)).toBe('2026-09-11T00:00:00.000Z');
});

test('SessionViewerPage defaults to All (no from) and passes ISO from when a time range is selected', async () => {
  render(<SessionViewerPage />);

  await waitFor(() => expect(fetchSessions).toHaveBeenCalledTimes(1));
  expect(fetchSessions.mock.calls[0][0].from).toBeUndefined();
  expect(fetchSessions.mock.calls[0][0].timeRange).toBeUndefined();

  const select = screen.getByTestId('session-time-range');
  expect(select.value).toBe('');
  expect(Array.from(select.options).map((o) => o.textContent)).toEqual([
    '全部', '1小时内', '6小时内', '12小时内', '1天内', '7天内', '30天内', '90天内', '自定义日期（北京时间）',
  ]);

  fireEvent.change(select, { target: { value: '7d' } });
  fireEvent.click(screen.getByRole('button', { name: '查询' }));

  await waitFor(() => expect(fetchSessions).toHaveBeenCalledTimes(2));
  const secondArg = fetchSessions.mock.calls[1][0];
  expect(secondArg.timeRange).toBeUndefined();
  expect(typeof secondArg.from).toBe('string');
  const diffHours = (Date.now() - Date.parse(secondArg.from)) / (3600 * 1000);
  expect(diffHours).toBeGreaterThan(167.9);
  expect(diffHours).toBeLessThan(168.1);
});

test('TraceExplorerPage renders English time range options when locale is en-US and sends from', async () => {
  setActiveLocale('en-US');
  render(<TraceExplorerPage />);

  await waitFor(() => expect(fetchTraces).toHaveBeenCalledTimes(1));
  expect(fetchTraces.mock.calls[0][0].from).toBeUndefined();

  const select = screen.getByTestId('trace-time-range');
  expect(select.getAttribute('aria-label')).toBe('Time range');
  expect(Array.from(select.options).map((o) => o.textContent)).toEqual([
    'All',
    'Last 1 hour',
    'Last 6 hours',
    'Last 12 hours',
    'Last 1 day',
    'Last 7 days',
    'Last 30 days',
    'Last 90 days',
  ]);

  fireEvent.change(select, { target: { value: '1h' } });
  fireEvent.click(screen.getByRole('button', { name: 'Search' }));

  await waitFor(() => expect(fetchTraces).toHaveBeenCalledTimes(2));
  const secondArg = fetchTraces.mock.calls[1][0];
  expect(secondArg.timeRange).toBeUndefined();
  expect(typeof secondArg.from).toBe('string');
  const diffMinutes = (Date.now() - Date.parse(secondArg.from)) / (60 * 1000);
  expect(diffMinutes).toBeGreaterThan(59.5);
  expect(diffMinutes).toBeLessThan(60.5);
});
