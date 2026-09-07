import { useEffect, useRef, useCallback } from 'react';

/**
 * usePolling — 轮询 Hook
 *
 * 定时执行回调函数，支持开关控制、动态间隔
 *
 * @param {Function} callback       - 轮询回调函数
 * @param {number}   [intervalMs=3000] - 轮询间隔（毫秒）
 * @param {boolean}  [enabled=true]    - 是否启用轮询
 *
 * 0905 修复：回调为异步且耗时超过间隔时（如后端降速 / 实时接口 4s+），
 * 固定 interval 会无限重叠堆积请求 → 连接池打满 → 全站请求 30s 超时。
 * 现内置飞行中护栏：上一轮未完成则跳过本轮 tick。
 */
export default function usePolling(callback, intervalMs = 3000, enabled = true) {
  const savedCallback = useRef(callback);
  const runningRef = useRef(false);

  // 始终保持最新的 callback 引用
  useEffect(() => {
    savedCallback.current = callback;
  }, [callback]);

  useEffect(() => {
    if (!enabled) return;

    const tick = () => {
      if (runningRef.current) return;
      runningRef.current = true;
      try {
        const result = savedCallback.current();
        // 兼容同步回调与 Promise 回调
        Promise.resolve(result).catch(() => {}).finally(() => {
          runningRef.current = false;
        });
      } catch (e) {
        runningRef.current = false;
      }
    };

    // 立即执行一次
    tick();

    const timer = setInterval(tick, intervalMs);

    return () => {
      clearInterval(timer);
      runningRef.current = false;
    };
  }, [intervalMs, enabled, callback]);
}
