import { renderHook } from '@testing-library/react';
import { afterEach, expect, test, vi } from 'vitest';
import useGlobalRefresh from '../useGlobalRefresh';

afterEach(() => {
  vi.useRealTimers();
});

test('invokes callback when global-refresh is dispatched', () => {
  const callback = vi.fn();
  renderHook(() => useGlobalRefresh(callback));

  window.dispatchEvent(new CustomEvent('global-refresh'));

  expect(callback).toHaveBeenCalledTimes(1);
});

test('does not invoke callback after unmount', () => {
  const callback = vi.fn();
  const { unmount } = renderHook(() => useGlobalRefresh(callback));
  unmount();

  window.dispatchEvent(new CustomEvent('global-refresh'));

  expect(callback).not.toHaveBeenCalled();
});

test('skips a second event while the previous callback is still in flight', async () => {
  let resolveFirst;
  const callback = vi.fn(() => new Promise((resolve) => {
    resolveFirst = resolve;
  }));
  renderHook(() => useGlobalRefresh(callback));

  window.dispatchEvent(new CustomEvent('global-refresh'));
  window.dispatchEvent(new CustomEvent('global-refresh'));

  expect(callback).toHaveBeenCalledTimes(1);
  resolveFirst();
  await Promise.resolve();
});

test('does not subscribe when enabled is false', () => {
  const callback = vi.fn();
  renderHook(() => useGlobalRefresh(callback, { enabled: false }));

  window.dispatchEvent(new CustomEvent('global-refresh'));

  expect(callback).not.toHaveBeenCalled();
});
