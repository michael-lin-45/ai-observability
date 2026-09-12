import { renderHook } from '@testing-library/react';
import { afterEach, expect, test, vi } from 'vitest';
import useRouteAutoRefresh from '../useRouteAutoRefresh';

function listen() {
  const spy = vi.fn();
  window.addEventListener('global-refresh', spy);
  return spy;
}

afterEach(() => {
  vi.useRealTimers();
  Object.defineProperty(document, 'hidden', { configurable: true, value: false });
});

test('dispatches global-refresh every 30s on /logs when the tab is visible', () => {
  vi.useFakeTimers();
  const spy = listen();
  renderHook(() => useRouteAutoRefresh('/logs'));

  expect(spy).not.toHaveBeenCalled();
  vi.advanceTimersByTime(29_000);
  expect(spy).not.toHaveBeenCalled();
  vi.advanceTimersByTime(1_000);
  expect(spy).toHaveBeenCalledTimes(1);
  vi.advanceTimersByTime(30_000);
  expect(spy).toHaveBeenCalledTimes(2);
});

test('skips ticks while the document is hidden', () => {
  vi.useFakeTimers();
  Object.defineProperty(document, 'hidden', { configurable: true, value: true });
  const spy = listen();
  renderHook(() => useRouteAutoRefresh('/logs'));

  vi.advanceTimersByTime(60_000);
  expect(spy).not.toHaveBeenCalled();
});

test('dispatches once when the tab becomes visible again', () => {
  vi.useFakeTimers();
  Object.defineProperty(document, 'hidden', { configurable: true, value: true });
  const spy = listen();
  renderHook(() => useRouteAutoRefresh('/logs'));

  Object.defineProperty(document, 'hidden', { configurable: true, value: false });
  document.dispatchEvent(new Event('visibilitychange'));

  expect(spy).toHaveBeenCalledTimes(1);
});

test('does not auto-refresh configuration pages', () => {
  vi.useFakeTimers();
  const spy = listen();
  renderHook(() => useRouteAutoRefresh('/settings'));

  vi.advanceTimersByTime(120_000);
  expect(spy).not.toHaveBeenCalled();
});

test('uses 60s on /catalog', () => {
  vi.useFakeTimers();
  const spy = listen();
  renderHook(() => useRouteAutoRefresh('/catalog'));

  vi.advanceTimersByTime(59_000);
  expect(spy).not.toHaveBeenCalled();
  vi.advanceTimersByTime(1_000);
  expect(spy).toHaveBeenCalledTimes(1);
});
