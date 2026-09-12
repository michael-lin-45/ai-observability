import { useEffect } from 'react';
import { dispatchGlobalRefresh, refreshIntervalForPath } from '../lib/pageRefresh';

/**
 * 按当前路由间隔派发 global-refresh。
 * 标签页隐藏时跳过 tick；重新可见时立刻补一次。
 */
export default function useRouteAutoRefresh(pathname) {
  const intervalMs = refreshIntervalForPath(pathname);

  useEffect(() => {
    if (!intervalMs) return undefined;

    const tick = () => {
      if (typeof document !== 'undefined' && document.hidden) return;
      dispatchGlobalRefresh();
    };

    const onVisibility = () => {
      if (!document.hidden) dispatchGlobalRefresh();
    };

    const timer = window.setInterval(tick, intervalMs);
    document.addEventListener('visibilitychange', onVisibility);
    return () => {
      window.clearInterval(timer);
      document.removeEventListener('visibilitychange', onVisibility);
    };
  }, [intervalMs, pathname]);
}
