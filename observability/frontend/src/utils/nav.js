/**
 * SPA 导航函数统一收口（任务分解 §7.4）。
 *
 * 禁止在各组件内散写 window.location / react-router 直跳。
 * 提供：itab（切 AI 洞察 TAB）/ sw（跨页路由）/ openTraceDetail（链路详情弹窗）/ openSessionReplay（会话回放）。
 *
 * 实现：基于 EventTarget 的轻量总线 + 可选 react-router navigate 注册。
 * 组件通过 on(name, handler) 订阅对应事件。
 */

import { getObsAiInsightsEnabled } from '../lib/obsSettings';

const bus = new EventTarget();

/** 内部：派发命名事件 */
export function emit(name, detail) {
  bus.dispatchEvent(new CustomEvent(name, { detail }));
}

/** 内部：订阅命名事件，返回取消订阅函数 */
export function on(name, handler) {
  bus.addEventListener(name, handler);
  return () => bus.removeEventListener(name, handler);
}

// 由 App 根组件注册 react-router 的 navigate（一次）
let _navigate = null;
export function registerNavigate(navigate) {
  _navigate = navigate;
}

/** 跨页 SPA 路由切换：sw('dashboard') / sw('insights') */
export function sw(target, options = {}) {
  if (_navigate) {
    if (Object.keys(options).length > 0) {
      _navigate(target, options);
    } else {
      _navigate(target);
    }
  } else if (typeof window !== 'undefined') {
    if (options.replace) {
      window.history.replaceState(window.history.state, '', target);
    } else {
      window.location.hash = '#' + target;
    }
  }
}

/**
 * 切换 AI 洞察 TAB（如 'diagnosis'），并跳转到洞察页。
 *
 * 系统设置关闭「AI 洞察」时该深链整体失效（不广播 TAB、不跳路由）——
 * 这是兜底拦截：可见入口已由各组件自行隐藏，此处防漏网调用把用户送到不存在的页面。
 */
export function itab(tabKey) {
  if (!getObsAiInsightsEnabled()) {
    return;
  }
  emit('ai-insights:tab', { tabKey });
  sw('/insight');
}

/**
 * 打开链路详情（TVD 抽屉）：切到链路追踪页并广播 trace:open（由页面监听打开抽屉）。
 * returnContext 只描述可恢复的来源上下文，不参与 Trace 列表筛选。
 */
export function openTraceDetail(traceId, returnContext = null) {
  const params = new URLSearchParams();
  params.set('traceId', traceId || '');
  if (returnContext?.returnTo === 'session' && returnContext.sessionId) {
    params.set('returnTo', 'session');
    params.set('returnSessionId', returnContext.sessionId);
  }
  emit('trace:open', { traceId, returnContext });
  sw(`/trace?${params.toString()}`);
}

/** 打开会话回放 */
export function openSessionReplay(sessionId) {
  emit('session:replay', { sessionId });
  sw('/session');
}

export default {
  sw,
  itab,
  openTraceDetail,
  openSessionReplay,
  registerNavigate,
  on,
  emit,
};
