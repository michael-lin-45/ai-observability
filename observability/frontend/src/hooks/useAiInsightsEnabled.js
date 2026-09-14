import { useEffect, useState } from 'react';
import { AI_INSIGHTS_CHANGED, getObsAiInsightsEnabled } from '../lib/obsSettings';

/**
 * useAiInsightsEnabled — 订阅「AI 洞察」显隐开关。
 *
 * 默认从 lib/obsSettings 的镜像值起手：
 *   - 未取到后端设置时恒为 true（保持现状，不会误隐藏）；
 *   - AppContext 启动拉取 / 系统设置页切换 都会广播事件，订阅者随之重渲染。
 *
 * 刻意不依赖 AppContext：这样独立渲染的组件（如 DiagnosisInsightStrip 的单测）
 * 无需包 Provider 即可拿到默认值 true。
 */
export default function useAiInsightsEnabled() {
  const [enabled, setEnabled] = useState(getObsAiInsightsEnabled);

  useEffect(() => {
    if (typeof window === 'undefined') return undefined;
    // 值相同时返回 prev，让 React 直接 bail out（避免 mount 时空转一次 setState）。
    const sync = () => {
      const next = getObsAiInsightsEnabled();
      setEnabled((prev) => (prev === next ? prev : next));
    };
    // 挂载时对齐一次，避免"事件早于订阅"造成状态滞后。
    sync();
    window.addEventListener(AI_INSIGHTS_CHANGED, sync);
    return () => window.removeEventListener(AI_INSIGHTS_CHANGED, sync);
  }, []);

  return enabled;
}
