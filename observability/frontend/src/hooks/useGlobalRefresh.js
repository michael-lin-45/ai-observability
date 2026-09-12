import { useEffect, useRef } from 'react';
import { GLOBAL_REFRESH_EVENT } from '../lib/pageRefresh';

/**
 * 订阅顶栏/路由定时器派发的 global-refresh。
 * 上一轮回调未完成时跳过本轮，避免请求堆积。
 */
export default function useGlobalRefresh(callback, { enabled = true } = {}) {
  const savedCallback = useRef(callback);
  const runningRef = useRef(false);

  useEffect(() => {
    savedCallback.current = callback;
  }, [callback]);

  useEffect(() => {
    if (!enabled) return undefined;

    const onRefresh = () => {
      if (runningRef.current) return;
      runningRef.current = true;
      try {
        Promise.resolve(savedCallback.current()).catch(() => {}).finally(() => {
          runningRef.current = false;
        });
      } catch {
        runningRef.current = false;
      }
    };

    window.addEventListener(GLOBAL_REFRESH_EVENT, onRefresh);
    return () => window.removeEventListener(GLOBAL_REFRESH_EVENT, onRefresh);
  }, [enabled]);
}
