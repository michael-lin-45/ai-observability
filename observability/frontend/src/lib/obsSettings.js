/**
 * 观测台全局运行期开关。
 *
 * 这里是「后端 /api/v1/settings 内存态」在前端的单一镜像：
 *   - redactUserData   ：查询侧脱敏（默认关），与 prompt 采集开关解耦。
 *   - aiInsightsEnabled：AI 洞察显隐（默认开，保持现状）。关闭后侧边栏菜单项、
 *                        /insight 路由与总览大屏上的智能诊断下钻入口一并隐藏。
 *
 * 组件不要直接读模块变量，统一走 hooks/useAiInsightsEnabled.js 订阅变更。
 */

let redactUserData = false;
let aiInsightsEnabled = true;

/** AI 洞察显隐变更事件名（AppContext 同步 / 设置页切换后广播）。 */
export const AI_INSIGHTS_CHANGED = 'obs-ai-insights-changed';
/** 脱敏开关变更事件名：只是"请回读 /auth/me"的提示，真值始终在服务端 me 投影里。 */
export const OBS_REDACT_CHANGED = 'obs-redact-changed';

function broadcast(name) {
  if (typeof window !== 'undefined' && typeof window.dispatchEvent === 'function') {
    window.dispatchEvent(new Event(name));
  }
}

export function getObsRedactUserData() {
  return redactUserData;
}

export function setObsRedactUserData(value) {
  redactUserData = !!value;
  broadcast('obs-redact-changed');
}

export function getObsAiInsightsEnabled() {
  return aiInsightsEnabled;
}

export function setObsAiInsightsEnabled(value) {
  aiInsightsEnabled = !!value;
  broadcast(AI_INSIGHTS_CHANGED);
}
